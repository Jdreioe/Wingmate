#include "WingmateController.h"
#include "AudioExport.h"
#include "DesktopIntegration.h"
#include "PdfExporter.h"

#include <KLocalizedString>
#include <QHash>
#include <algorithm>
#include <limits>

#include <QApplication>
#include <QBuffer>
#include <QImageReader>
#include <QPainter>
#include <QCoreApplication>
#include <QDateTime>
#include <QDir>
#include <QGuiApplication>
#include <QMetaObject>
#include <QProcess>
#include <QRegularExpression>
#include <QRunnable>
#include <QScreen>
#include <QStandardPaths>
#include <QThreadPool>
#include <QTemporaryFile>
#include <QUrl>
#include <QWindow>

namespace {
class LambdaTask : public QRunnable {
public:
    explicit LambdaTask(std::function<void()> fn) : m_fn(std::move(fn)) {}
    void run() override { m_fn(); }
private:
    std::function<void()> m_fn;
};
}

WingmateController::WingmateController(const QString& dataDir, QObject* parent, bool isPrimaryInstance)
    : QObject(parent)
    , m_dataDir(dataDir)
    , m_audio(this, isPrimaryInstance)
    , m_core(dataDir, &m_audio)
    , m_krunnerInstalled(DesktopIntegration::isKRunnerInstalled()) {
    // Separate pools so network HTTP calls and cloud TTS NEVER block local AAC composition/navigation
    m_corePool.setMaxThreadCount(1);      // Strictly FIFO local state/session/editing queue
    m_speechPool.setMaxThreadCount(2);    // Speech synthesis & playback (guarded by monotonic request IDs)
    m_networkPool.setMaxThreadCount(4);   // Symbols, voice catalogs, starter previews, KRunner
    m_callAudioPool.setMaxThreadCount(1); // Serialized PipeWire Virtual Mic setup/teardown
    m_availableMicrophones = {
        QVariantMap{
            {QStringLiteral("name"), QString{}},
            {QStringLiteral("description"), i18n("Default system microphone")}
        }
    };

    m_editingExpiryTimer.setSingleShot(true);
    connect(&m_editingExpiryTimer, &QTimer::timeout, this, &WingmateController::refreshEditingAccess);

    m_undoClearTimer.setSingleShot(true);
    m_undoClearTimer.setInterval(12000);
    connect(&m_undoClearTimer, &QTimer::timeout, this, [this]() {
        if (!m_lastClearedText.isEmpty()) {
            m_lastClearedText.clear();
            emit canUndoClearChanged();
        }
    });
    connect(&m_audio, &AudioSpeechEngine::callAudioChanged, this, [this](bool, const QString&) {
        emit callAudioChanged();
    }, Qt::QueuedConnection);
    connect(&m_audio, &AudioSpeechEngine::playbackStateChanged, this, [this](bool playing, bool paused) {
        m_session[QStringLiteral("playback")] = paused ? QStringLiteral("Paused")
                                              : playing ? QStringLiteral("Playing")
                                              : QStringLiteral("Idle");
        emit sessionChanged();
    }, Qt::QueuedConnection);

    m_predictionTimer.setSingleShot(true);
    connect(&m_predictionTimer, &QTimer::timeout, this, [this]() {
        const QString ctx = m_pendingPredictionContext;
        runAsync(QStringLiteral("predictions.get"), {{QStringLiteral("context"), ctx}, {QStringLiteral("maxWords"), 6}}, [this, rev = m_predictionRev](const CoreReply& r) {
            if (r.ok && rev == m_predictionRev) {
                if (r.data.toObject().value(QStringLiteral("loading")).toBool()) {
                    m_predictionTimer.start(250);
                    return;
                }
                m_predictions = r.data.toObject().toVariantMap();
                emit predictionsChanged();
            }
        });
    });

    if (qGuiApp) {
        connect(qGuiApp, &QGuiApplication::screenAdded, this, [this](QScreen*) { emit availableScreensChanged(); });
        connect(qGuiApp, &QGuiApplication::screenRemoved, this, [this](QScreen*) { emit availableScreensChanged(); });
    }
}

QVariantList WingmateController::availableScreens() const {
    QVariantList out;
    const auto screenList = QGuiApplication::screens();
    for (int i = 0; i < screenList.size(); ++i) {
        QScreen* s = screenList.at(i);
        if (!s) continue;
        QString label = s->name();
        if (label.isEmpty()) label = i18n("Display %1", i + 1);
        const QSize sz = s->size();
        if (sz.isValid()) {
            label = i18nc("Monitor name and resolution", "%1 (%2×%3)", label, sz.width(), sz.height());
        }
        out.append(QVariantMap{
            {QStringLiteral("index"), i},
            {QStringLiteral("name"), label},
        });
    }
    return out;
}

void WingmateController::moveWindowToScreen(QObject* windowObj, int screenIndex) {
    auto* win = qobject_cast<QWindow*>(windowObj);
    if (!win) return;
    const auto screenList = QGuiApplication::screens();
    if (screenIndex < 0 || screenIndex >= screenList.size()) return;
    QScreen* target = screenList.at(screenIndex);
    if (!target) return;
    const bool wasVisible = win->isVisible();
    const bool wasFullScreen = (win->visibility() == QWindow::FullScreen);
    // On Wayland, moving a window across outputs requires hide -> setScreen -> show
    if (wasVisible) {
        win->hide();
    }
    win->setScreen(target);
    const QRect avail = target->availableGeometry();
    if (avail.isValid()) {
        const int x = avail.x() + qMax(0, (avail.width() - win->width()) / 2);
        const int y = avail.y() + qMax(0, (avail.height() - win->height()) / 2);
        win->setPosition(x, y);
    }
    if (wasVisible) {
        if (wasFullScreen) win->showFullScreen();
        else win->showNormal();
    }
}

QString WingmateController::normalizedScanSelectKey() const {
    const QString raw = m_settings.value(QStringLiteral("selectKeyBinding")).toString();
    if (raw == QLatin1String("Space") || raw == QLatin1String("Return") || raw == QLatin1String("F8")) {
        return raw;
    }
    return QStringLiteral("Space");
}

void WingmateController::notifyWindowHiddenToTray() {
    emit windowHiddenToTray();
}

void WingmateController::requestQuit() {
    if (!m_quitting) {
        m_quitting = true;
        emit quittingChanged();
    }
    QCoreApplication::quit();
}

void WingmateController::announceScanCue(const QString& text) {
    if (!m_auditoryScanningEnabled) return;
    const QString lang = m_settings.value(QStringLiteral("primaryLanguage"), QStringLiteral("en")).toString();
    m_audio.speakLocalCue(text, lang);
}

QVariantList WingmateController::buildMessageBarScanItems(bool showSpeakButton) const {
    QVariantList barItems;
    const QString activeText = m_session.value(QStringLiteral("activeText")).toString();
    const QString heldText = m_session.value(QStringLiteral("heldText")).toString();
    const QString playback = m_session.value(QStringLiteral("playback"), QStringLiteral("Idle")).toString();
    const bool hasMsg = !activeText.isEmpty();
    const bool hasHeld = !heldText.isEmpty();
    const bool isBusy = (playback != QLatin1String("Idle"));
    if (showSpeakButton && (hasMsg || isBusy)) {
        barItems.append(QVariantMap{
            {QStringLiteral("key"), QStringLiteral("bar:speak")},
            {QStringLiteral("kind"), QStringLiteral("bar")},
            {QStringLiteral("action"), QStringLiteral("speak")},
            {QStringLiteral("label"), isBusy ? i18n("Stop") : i18n("Speak")}
        });
    }
    if (isBusy) {
        barItems.append(QVariantMap{
            {QStringLiteral("key"), QStringLiteral("bar:pause")},
            {QStringLiteral("kind"), QStringLiteral("bar")},
            {QStringLiteral("action"), QStringLiteral("pause")},
            {QStringLiteral("label"), playback == QLatin1String("Paused") ? i18n("Resume") : i18n("Pause")}
        });
    }
    if (hasMsg) {
        barItems.append(QVariantMap{
            {QStringLiteral("key"), QStringLiteral("bar:back")},
            {QStringLiteral("kind"), QStringLiteral("bar")},
            {QStringLiteral("action"), QStringLiteral("back")},
            {QStringLiteral("label"), i18n("Back")}
        });
    }
    if (hasMsg || canUndoClear()) {
        barItems.append(QVariantMap{
            {QStringLiteral("key"), QStringLiteral("bar:clear")},
            {QStringLiteral("kind"), QStringLiteral("bar")},
            {QStringLiteral("action"), QStringLiteral("clear")},
            {QStringLiteral("label"), hasMsg ? i18n("Clear") : i18n("Undo")}
        });
    }
    if (hasMsg || hasHeld) {
        barItems.append(QVariantMap{
            {QStringLiteral("key"), QStringLiteral("bar:hold")},
            {QStringLiteral("kind"), QStringLiteral("bar")},
            {QStringLiteral("action"), QStringLiteral("hold")},
            {QStringLiteral("label"), hasHeld ? i18n("Swap") : i18n("Hold")}
        });
    }
    const QVariantList predWords = m_predictions.value(QStringLiteral("words")).toList();
    for (int i = 0; i < predWords.size(); ++i) {
        const QString w = predWords.at(i).toString();
        if (w.isEmpty()) continue;
        barItems.append(QVariantMap{
            {QStringLiteral("key"), QStringLiteral("bar:pred:%1").arg(w)},
            {QStringLiteral("kind"), QStringLiteral("bar")},
            {QStringLiteral("action"), QStringLiteral("pred:%1").arg(i)},
            {QStringLiteral("label"), w}
        });
    }
    return barItems;
}

QVariantList WingmateController::buildTypingScanGroups(const QVariantList& pageNavItems, const QVariantList& displayedPhrases, int gridCols, const QVariantList& stripActions) const {
    QVariantList groups;
    const int cols = qMax(1, gridCols);

    // Group 1: Message Bar (actions + live word predictions from m_predictions.words)
    const QVariantList barItems = buildMessageBarScanItems(true);
    if (!barItems.isEmpty()) {
        groups.append(QVariantMap{
            {QStringLiteral("key"), QStringLiteral("bar")},
            {QStringLiteral("label"), i18n("Message Bar")},
            {QStringLiteral("items"), barItems}
        });
    }

    // Action strip: usable Buttons only, so a switch never lands on a disabled control
    QVariantList actionItems;
    for (const auto& value : stripActions) {
        const QVariantMap action = value.toMap();
        if (!action.value(QStringLiteral("enabled")).toBool()) continue;
        actionItems.append(QVariantMap{
            {QStringLiteral("key"), QStringLiteral("action:%1").arg(action.value(QStringLiteral("id")).toString())},
            {QStringLiteral("kind"), QStringLiteral("action")},
            {QStringLiteral("action"), action},
            {QStringLiteral("label"), action.value(QStringLiteral("label"))}
        });
    }
    if (!actionItems.isEmpty()) {
        groups.append(QVariantMap{
            {QStringLiteral("key"), QStringLiteral("actions")},
            {QStringLiteral("label"), i18n("Speech controls")},
            {QStringLiteral("items"), actionItems}
        });
    }

    // Group 2: Navigation (Screens switcher + Page chips)
    QVariantList navItems;
    navItems.append(QVariantMap{
        {QStringLiteral("key"), QStringLiteral("ws:screens")},
        {QStringLiteral("kind"), QStringLiteral("workspace")},
        {QStringLiteral("workspace"), QStringLiteral("screens")},
        {QStringLiteral("label"), i18n("Screens")}
    });
    for (int i = 0; i < pageNavItems.size(); ++i) {
        const QVariantMap item = pageNavItems.at(i).toMap();
        const QString navId = item.value(QStringLiteral("id")).toString();
        const QString navLabel = item.value(QStringLiteral("label")).toString();
        navItems.append(QVariantMap{
            {QStringLiteral("key"), QStringLiteral("nav:%1").arg(navId)},
            {QStringLiteral("kind"), QStringLiteral("nav")},
            {QStringLiteral("id"), navId},
            {QStringLiteral("navIndex"), i},
            {QStringLiteral("label"), navLabel}
        });
    }
    groups.append(QVariantMap{
        {QStringLiteral("key"), QStringLiteral("nav")},
        {QStringLiteral("label"), i18n("Pages & Categories")},
        {QStringLiteral("items"), navItems}
    });

    // Groups 3..N: Phrase grid rows (row-then-item scanning)
    const int totalPhrases = displayedPhrases.size();
    for (int r = 0; r * cols < totalPhrases; ++r) {
        QVariantList rowItems;
        const int start = r * cols;
        const int end = qMin(totalPhrases, start + cols);
        for (int i = start; i < end; ++i) {
            const QVariantMap ph = displayedPhrases.at(i).toMap();
            const QString id = ph.value(QStringLiteral("id")).toString();
            const QString text = ph.value(QStringLiteral("text")).toString();
            rowItems.append(QVariantMap{
                {QStringLiteral("key"), QStringLiteral("phrase:%1").arg(id.isEmpty() ? QString::number(i) : id)},
                {QStringLiteral("kind"), QStringLiteral("phrase")},
                {QStringLiteral("phraseIndex"), i},
                {QStringLiteral("phraseId"), id},
                {QStringLiteral("label"), text}
            });
        }
        if (!rowItems.isEmpty()) {
            groups.append(QVariantMap{
                {QStringLiteral("key"), QStringLiteral("row:%1").arg(r)},
                {QStringLiteral("rowIndex"), r},
                {QStringLiteral("label"), i18n("Row %1", r + 1)},
                {QStringLiteral("items"), rowItems}
            });
        }
    }
    return groups;
}

namespace {
// Localized labels for the default Typing Screen Buttons, keyed by their shared label key.
QString defaultTypingActionLabel(const QString& key) {
    static const QHash<QString, KLocalizedString> labels{
        {QStringLiteral("typing:ssml:pause-05"), ki18nc("@action:button pause length", "0.5 s")},
        {QStringLiteral("typing:ssml:pause-10"), ki18nc("@action:button pause length", "1.0 s")},
        {QStringLiteral("typing:ssml:pause-20"), ki18nc("@action:button pause length", "2.0 s")},
        {QStringLiteral("typing:ssml:emphasis-reduced"), ki18nc("@action:button emphasis level", "Reduced")},
        {QStringLiteral("typing:ssml:emphasis-moderate"), ki18nc("@action:button emphasis level", "Moderate")},
        {QStringLiteral("typing:ssml:emphasis-strong"), ki18nc("@action:button emphasis level", "Strong")},
        {QStringLiteral("typing:ssml:spell"), ki18nc("@action:button read as", "Spell")},
        {QStringLiteral("typing:ssml:number"), ki18nc("@action:button read as", "Number")},
        {QStringLiteral("typing:ssml:date"), ki18nc("@action:button read as", "Date")},
        {QStringLiteral("typing:ssml:time"), ki18nc("@action:button read as", "Time")},
        {QStringLiteral("typing:ssml:telephone"), ki18nc("@action:button read as", "Telephone")},
        {QStringLiteral("typing:ssml:currency"), ki18nc("@action:button read as", "Currency")},
        {QStringLiteral("typing:tag:whispers"), ki18nc("@action:button expression", "Whisper")},
        {QStringLiteral("typing:tag:laughs"), ki18nc("@action:button expression", "Laugh")},
        {QStringLiteral("typing:tag:sighs"), ki18nc("@action:button expression", "Sigh")},
        {QStringLiteral("typing:tag:happy"), ki18nc("@action:button expression", "Happy")},
        {QStringLiteral("typing:tag:sad"), ki18nc("@action:button expression", "Sad")},
        {QStringLiteral("typing:tag:excited"), ki18nc("@action:button expression", "Excited")},
        {QStringLiteral("typing:tag:angry"), ki18nc("@action:button expression", "Angry")},
        {QStringLiteral("typing:tag:sarcastic"), ki18nc("@action:button expression", "Sarcastic")},
    };
    const auto it = labels.constFind(key);
    return it == labels.constEnd() ? QString() : it->toString();
}

bool isTextEffect(const QString& kind) {
    return kind == QLatin1String("InsertText") || kind == QLatin1String("WrapSelection") || kind == QLatin1String("Backspace");
}
} // namespace

QVariantList WingmateController::typingStripActions() const {
    const QString engine = m_settings.value(QStringLiteral("ttsEngine"), QStringLiteral("SYSTEM")).toString();
    QVariantList visible;
    for (const auto& value : m_typing.value(QStringLiteral("actions")).toList()) {
        QVariantMap action = value.toMap();
        if (!action.value(QStringLiteral("engines")).toStringList().contains(engine)) continue;
        const QString translated = defaultTypingActionLabel(action.value(QStringLiteral("labelKey")).toString());
        if (!translated.isEmpty()) action[QStringLiteral("label")] = translated;
        const QVariantList effects = action.value(QStringLiteral("effects")).toList();
        const bool textOnly = !effects.isEmpty() && std::all_of(effects.cbegin(), effects.cend(), [](const QVariant& e) {
            const QString kind = e.toMap().value(QStringLiteral("kind")).toString();
            return kind == QLatin1String("InsertText") || kind == QLatin1String("WrapSelection");
        });
        // Markup Buttons explain where they apply; the selection rule is not visible otherwise.
        if (textOnly) {
            const bool wraps = std::any_of(effects.cbegin(), effects.cend(), [](const QVariant& e) {
                return e.toMap().value(QStringLiteral("kind")).toString() == QLatin1String("WrapSelection");
            });
            action[QStringLiteral("description")] = wraps
                ? i18n("Applies to the selected text, or inserts at the cursor")
                : i18n("Inserts at the cursor");
        }
        action[QStringLiteral("markup")] = textOnly;
        action[QStringLiteral("enabled")] = typingActionEnabled(action);
        visible.append(action);
    }
    return visible;
}

bool WingmateController::typingActionEnabled(const QVariantMap& action) const {
    const QVariantList effects = action.value(QStringLiteral("effects")).toList();
    if (effects.isEmpty()) return false;
    const QString playback = m_session.value(QStringLiteral("playback"), QStringLiteral("Idle")).toString();
    const bool hasText = !m_session.value(QStringLiteral("activeText")).toString().isEmpty();
    const bool hasSecondary = !m_settings.value(QStringLiteral("secondaryLanguage")).toString().trimmed().isEmpty();
    return std::all_of(effects.cbegin(), effects.cend(), [&](const QVariant& value) {
        const QString kind = value.toMap().value(QStringLiteral("kind")).toString();
        if (kind == QLatin1String("Unsupported")) return false;
        if (kind == QLatin1String("Pause")) return playback == QLatin1String("Playing") || playback == QLatin1String("Preparing");
        if (kind == QLatin1String("Resume")) return playback == QLatin1String("Paused");
        if (kind == QLatin1String("Stop")) return playback != QLatin1String("Idle");
        if (kind == QLatin1String("SecondaryLanguage")) return hasSecondary && hasText;
        return true;
    });
}

void WingmateController::runTypingAction(const QVariantMap& action, int start, int end) {
    if (!typingActionEnabled(action)) return;
    runTypingEffects(action.value(QStringLiteral("effects")).toList(), 0, start, end, nullptr);
}

// Text edits wait for the core's reply so the next effect starts at the new cursor.
// Speaks share one audio request, as on Screen Buttons.
void WingmateController::runTypingEffects(const QVariantList& effects, int index, int start, int end, std::shared_ptr<MessageSpeech> speech) {
    for (; index < effects.size(); ++index) {
        const QVariantMap effect = effects.at(index).toMap();
        const QString kind = effect.value(QStringLiteral("kind")).toString();
        if (isTextEffect(kind)) {
            clearPartnerOverrideText();
            invalidatePredictions();
            const quint64 rev = ++m_sessionRev;
            runAsync(QStringLiteral("session.typingEdit"), {
                {QStringLiteral("kind"), kind},
                {QStringLiteral("start"), start},
                {QStringLiteral("end"), end},
                {QStringLiteral("prefix"), effect.value(QStringLiteral("prefix")).toString()},
                {QStringLiteral("suffix"), effect.value(QStringLiteral("suffix")).toString()}
            }, [this, rev, effects, index, speech](const CoreReply& r) {
                if (rev != m_sessionRev) return; // A newer edit owns the Message now.
                if (!r.ok) {
                    showBanner(i18n("Could not change the message."), true);
                    return;
                }
                const QJsonObject reply = r.data.toObject();
                applySession(reply.value(QStringLiteral("session")));
                const int cursor = reply.value(QStringLiteral("cursor")).toInt();
                emit composerFocusRequested(cursor);
                requestPredictions(m_session.value(QStringLiteral("activeText")).toString());
                runTypingEffects(effects, index + 1, cursor, cursor, speech);
            });
            return;
        }
        if (kind == QLatin1String("Speak")) queueMessageSpeech(speech);
        else if (kind == QLatin1String("Pause")) pauseSpeech();
        else if (kind == QLatin1String("Resume")) resumeSpeech();
        else if (kind == QLatin1String("Stop")) {
            stopSpeech();
            speech.reset();
        } else if (kind == QLatin1String("Keyboard")) emit composerFocusRequested(-1);
        else if (kind == QLatin1String("SecondaryLanguage")) {
            if (end > start) toggleSecondaryLanguage(start, end);
            else toggleSecondaryLanguage(0, m_session.value(QStringLiteral("activeText")).toString().size());
        } else if (kind == QLatin1String("Clear") || kind == QLatin1String("HoldMessage")) {
            invalidatePredictions();
            if (kind == QLatin1String("Clear")) clearMessage();
            else holdOrSwapMessage();
            // The core clamps this to the end of whichever Message is active next.
            start = end = std::numeric_limits<int>::max();
        }
        // Ignored effects (Home, Predictions) do nothing in the Typing Screen.
    }
}

QVariantList WingmateController::buildScreenScanGroups(const QVariantList& fields, const QVariantList& cells, const QVariantMap& snapSettings, int pageCount) const {
    QVariantList groups;

    // Group 1: Message Bar (when visible)
    if (snapSettings.value(QStringLiteral("showMessageBar"), true).toBool()) {
        const QVariantList barItems = buildMessageBarScanItems(snapSettings.value(QStringLiteral("showSpeakButton"), true).toBool());
        if (!barItems.isEmpty()) {
            groups.append(QVariantMap{
                {QStringLiteral("key"), QStringLiteral("bar")},
                {QStringLiteral("label"), i18n("Message Bar")},
                {QStringLiteral("items"), barItems}
            });
        }
    }

    // Group 2: In-Screen navigation
    QVariantList navItems;
    navItems.append(QVariantMap{
        {QStringLiteral("key"), QStringLiteral("nav:allScreens")},
        {QStringLiteral("kind"), QStringLiteral("nav")},
        {QStringLiteral("action"), QStringLiteral("allScreens")},
        {QStringLiteral("label"), i18n("All Screens")}
    });
    if (pageCount > 1) {
        navItems.append(QVariantMap{
            {QStringLiteral("key"), QStringLiteral("nav:homePage")},
            {QStringLiteral("kind"), QStringLiteral("nav")},
            {QStringLiteral("action"), QStringLiteral("homePage")},
            {QStringLiteral("label"), i18n("Starting Page")}
        });
        if (!m_boardStack.isEmpty()) {
            navItems.append(QVariantMap{
                {QStringLiteral("key"), QStringLiteral("nav:prevPage")},
                {QStringLiteral("kind"), QStringLiteral("nav")},
                {QStringLiteral("action"), QStringLiteral("prevPage")},
                {QStringLiteral("label"), i18n("Previous Page")}
            });
        }
    }
    groups.append(QVariantMap{
        {QStringLiteral("key"), QStringLiteral("nav")},
        {QStringLiteral("label"), i18n("Screen Navigation")},
        {QStringLiteral("items"), navItems}
    });

    // Build cell lookup map (row, col) -> cell
    QHash<QPair<int, int>, QVariantMap> cellMap;
    for (const auto& cv : cells) {
        const QVariantMap cm = cv.toMap();
        cellMap.insert({cm.value(QStringLiteral("row")).toInt(), cm.value(QStringLiteral("col")).toInt()}, cm);
    }

    // Group visible Screen buttons by row (sorted left-to-right within each row)
    QMap<int, QList<QPair<int, QVariantMap>>> byRow;
    for (int i = 0; i < fields.size(); ++i) {
        const QVariantMap f = fields.at(i).toMap();
        const int r = f.value(QStringLiteral("row")).toInt();
        const int c = f.value(QStringLiteral("column")).toInt();
        const auto it = cellMap.constFind({r, c});
        if (it == cellMap.constEnd() || it.value().value(QStringLiteral("hidden"), false).toBool()) continue;
        const QString lbl = it.value().value(QStringLiteral("label")).toString();
        const QString voc = it.value().value(QStringLiteral("vocalization")).toString();
        byRow[r].append({c, QVariantMap{
            {QStringLiteral("key"), QStringLiteral("cell:%1:%2").arg(r).arg(c)},
            {QStringLiteral("kind"), QStringLiteral("field")},
            {QStringLiteral("fieldIndex"), i},
            {QStringLiteral("row"), r},
            {QStringLiteral("col"), c},
            {QStringLiteral("label"), lbl.isEmpty() ? voc : lbl}
        }});
    }

    for (auto it = byRow.begin(); it != byRow.end(); ++it) {
        auto& list = it.value();
        std::sort(list.begin(), list.end(), [](const auto& a, const auto& b) { return a.first < b.first; });
        QVariantList rowItems;
        for (const auto& entry : list) rowItems.append(entry.second);
        if (!rowItems.isEmpty()) {
            groups.append(QVariantMap{
                {QStringLiteral("key"), QStringLiteral("row:%1").arg(it.key())},
                {QStringLiteral("rowIndex"), it.key()},
                {QStringLiteral("label"), i18n("Row %1", it.key() + 1)},
                {QStringLiteral("items"), rowItems}
            });
        }
    }
    return groups;
}

void WingmateController::acknowledgeCorruptStorage() {
    runAsync(QStringLiteral("app.acknowledgeCorruptStorage"), {}, [this](const CoreReply& r) {
        if (r.ok) {
            applyBootstrap(r.data.toObject());
            showBanner(i18n("Started a fresh workspace. Your unreadable data file was kept as a backup."));
        }
    }, true);
}

WingmateController::~WingmateController() {
    cancelAudioExport();
    m_audio.stop();
    m_core.cancelNetwork();
    m_speechPool.clear();
    m_networkPool.clear();
    m_callAudioPool.clear();
    m_corePool.clear();
    m_speechPool.waitForDone(3000);
    m_networkPool.waitForDone(3000);
    m_callAudioPool.waitForDone(3000);
    m_corePool.waitForDone(3000);
}

void WingmateController::setBusy(bool b) {
    if (b) {
        ++m_busyCount;
    } else {
        m_busyCount = qMax(0, m_busyCount - 1);
    }
    const bool nowBusy = m_busyCount > 0;
    if (m_busy == nowBusy) return;
    m_busy = nowBusy;
    emit busyChanged();
}

void WingmateController::latchDwell(double sceneX, double sceneY, const QString& targetId) {
    m_dwellLatched = true;
    m_dwellLatchX = sceneX;
    m_dwellLatchY = sceneY;
    m_dwellLatchTargetId = targetId;
}

bool WingmateController::isDwellAllowed(double sceneX, double sceneY, double moveThreshold, const QString& targetId) {
    if (!m_dwellLatched) return true;
    // If pointer is still inside the exact same control (e.g. Speak button that turned into Stop),
    // never re-trigger dwell from hand tremor until the pointer leaves that target.
    if (!m_dwellLatchTargetId.isEmpty() && targetId == m_dwellLatchTargetId) {
        return false;
    }
    const double dx = sceneX - m_dwellLatchX;
    const double dy = sceneY - m_dwellLatchY;
    if ((dx * dx + dy * dy) >= (moveThreshold * moveThreshold)) {
        m_dwellLatched = false;
        m_dwellLatchTargetId.clear();
        return true;
    }
    return false;
}

void WingmateController::releaseDwellTarget(const QString& targetId) {
    if (m_dwellLatched && !targetId.isEmpty() && m_dwellLatchTargetId == targetId) {
        m_dwellLatched = false;
        m_dwellLatchTargetId.clear();
    }
}

void WingmateController::clearDwellLatch() {
    m_dwellLatched = false;
    m_dwellLatchTargetId.clear();
}

QString WingmateController::localizeCoreError(const QString& kind, const QString& rawMessage) const {
    if (rawMessage == QLatin1String("storage_corrupt_blocked")) {
        return i18n("Local data file could not be read and was preserved as a backup. Restore a backup or start fresh before saving changes.");
    }
    if (rawMessage == QLatin1String("editing_locked")) {
        return i18n("Editing is locked. Unlock Editing Access first.");
    }
    if (rawMessage == QLatin1String("Incorrect editing access code")) {
        return i18n("Incorrect editing access PIN.");
    }
    if (rawMessage.contains(QLatin1String("Current editing access PIN is required"))) {
        return i18n("Enter your current editing access PIN to remove PIN protection.");
    }
    if (rawMessage.contains(QLatin1String("A held message already exists"))) {
        return i18n("A held message already exists. Swap or clear it before holding another.");
    }
    if (rawMessage == QLatin1String("azure_invalid_endpoint")) {
        return i18n("Enter a valid Azure Speech endpoint URL (for example, https://westeurope.api.cognitive.microsoft.com/).");
    }
    if (rawMessage == QLatin1String("azure_invalid_credentials")) {
        return i18n("Azure Speech rejected these credentials. Check your endpoint and subscription key.");
    }
    if (rawMessage == QLatin1String("google_invalid_credentials")) {
        return i18n("Google Cloud rejected this API key. Check the key and ensure the Cloud Text-to-Speech API is enabled.");
    }
    if (rawMessage == QLatin1String("elevenlabs_invalid_credentials")) {
        return i18n("ElevenLabs rejected this API key. Check the key and its Voices and Text-to-Speech permissions.");
    }
    if (rawMessage == QLatin1String("Azure Speech is not configured")) {
        return i18n("Azure Speech is not configured yet.");
    }
    if (rawMessage == QLatin1String("Google Cloud TTS is not configured")) {
        return i18n("Google Cloud TTS is not configured yet.");
    }
    if (rawMessage == QLatin1String("ElevenLabs is not configured")) {
        return i18n("ElevenLabs is not configured yet.");
    }
    if (rawMessage == QLatin1String("Select an Azure voice first")) {
        return i18n("Select an Azure Speech voice first.");
    }
    if (rawMessage == QLatin1String("Select a Google Cloud voice first")) {
        return i18n("Select a Google Cloud voice first.");
    }
    if (rawMessage == QLatin1String("Select an ElevenLabs voice first")) {
        return i18n("Select an ElevenLabs voice first.");
    }
    if (rawMessage == QLatin1String("System speech synthesis failed") || rawMessage == QLatin1String("Audio playback failed")) {
        return i18n("Could not play speech audio. Check that espeak-ng and pw-play/ffplay are installed.");
    }
    if (rawMessage.contains(QLatin1String("Backup file does not exist"))
        || rawMessage.contains(QLatin1String("not a valid Wingmate backup"))) {
        return i18n("The selected file is not a valid Wingmate backup archive.");
    }
    if (rawMessage.contains(QLatin1String("Import failed"))) {
        return i18n("Could not import the selected Screen package.");
    }
    if (rawMessage.contains(QLatin1String("Restore failed"))) {
        return i18n("Could not restore the selected backup file.");
    }
    if (kind == QLatin1String("network")) {
        return i18n("Could not reach the network service.");
    }
    if (kind == QLatin1String("persistence")) {
        return i18n("Could not save local data.");
    }
    if (kind == QLatin1String("notfound")) {
        return i18n("The requested item was not found.");
    }
    if (kind == QLatin1String("validation")) {
        return i18n("Invalid input. Check the entered values and try again.");
    }
    if (kind == QLatin1String("cancelled")) {
        return i18n("The operation was cancelled.");
    }
    // Never expose raw English / serialization error fragments in the UI banner
    return i18n("Could not complete the request. Please try again.");
}

void WingmateController::showBanner(const QString& msg, bool isError) {
    m_statusBanner = msg;
    m_statusIsError = isError;
    emit statusBannerChanged();
}

void WingmateController::dismissBanner() {
    m_statusBanner.clear();
    m_statusIsError = false;
    emit statusBannerChanged();
}

QString WingmateController::stripFileUrl(const QString& urlOrPath) const {
    if (urlOrPath.startsWith(QStringLiteral("file://"))) {
        return QUrl(urlOrPath).toLocalFile();
    }
    return urlOrPath;
}

QUrl WingmateController::defaultExportFolderUrl() const {
    QString dir = QStandardPaths::writableLocation(QStandardPaths::DocumentsLocation);
    if (dir.isEmpty()) dir = QDir::homePath();
    return QUrl::fromLocalFile(dir);
}

QUrl WingmateController::defaultExportFileUrl(const QString& baseName, const QString& extension) const {
    QString dir = QStandardPaths::writableLocation(QStandardPaths::DocumentsLocation);
    if (dir.isEmpty()) dir = QDir::homePath();
    QString safe = baseName.trimmed();
    safe.replace(QRegularExpression(QStringLiteral("[\\\\/:*?\"<>|]+")), QStringLiteral("_"));
    if (safe.isEmpty()) safe = QStringLiteral("Wingmate");
    const QString cleanExt = extension.startsWith(QLatin1Char('.')) ? extension.mid(1) : extension;
    return QUrl::fromLocalFile(QDir(dir).filePath(safe + QLatin1Char('.') + cleanExt));
}

void WingmateController::runAsync(const QString& method, const QJsonObject& params, std::function<void(const CoreReply&)> onDone, bool showBusyFlag, Pool pool, quint64 speechReqId) {
    if (showBusyFlag) setBusy(true);
    QThreadPool* targetPool = &m_corePool;
    if (pool == Pool::Speech) targetPool = &m_speechPool;
    else if (pool == Pool::Network) targetPool = &m_networkPool;

    targetPool->start(new LambdaTask([this, method, params, onDone = std::move(onDone), showBusyFlag, speechReqId]() {
        if (speechReqId != 0) m_audio.setThreadSpeechRequestId(speechReqId);
        const CoreReply reply = m_core.call(method, params);
        if (speechReqId != 0) m_audio.setThreadSpeechRequestId(0);
        QMetaObject::invokeMethod(this, [this, reply, onDone, showBusyFlag]() {
            if (showBusyFlag) setBusy(false);
            if (!reply.ok && !reply.errorMessage.isEmpty()) {
                showBanner(localizeCoreError(reply.errorKind, reply.errorMessage), true);
            }
            if (onDone) onDone(reply);
        }, Qt::QueuedConnection);
    }));
}

QJsonArray WingmateController::queryKRunnerSync(const QString& query) const {
    const CoreReply reply = m_core.call(QStringLiteral("krunner.query"), {{QStringLiteral("query"), query}});
    return reply.ok ? reply.data.toArray() : QJsonArray{};
}

void WingmateController::queryKRunnerAsync(const QString& query, std::function<void(const QJsonArray&)> onDone) {
    runAsync(QStringLiteral("krunner.query"), {{QStringLiteral("query"), query}}, [onDone = std::move(onDone)](const CoreReply& reply) {
        if (onDone) onDone(reply.ok ? reply.data.toArray() : QJsonArray{});
    }, false, Pool::Network);
}

void WingmateController::bootstrap() {
    if (!m_core.isValid()) {
        showBanner(i18n("Could not initialize Wingmate local storage at %1. Basic offline system speech remains available.", m_dataDir), true);
        if (!m_bootstrapped) {
            m_bootstrapped = true;
            emit bootstrappedChanged();
        }
        return;
    }
    setBusy(true);
    m_corePool.start(new LambdaTask([this]() {
        const QJsonArray sysVoices = m_audio.discoverSystemVoices();
        m_core.call(QStringLiteral("speech.setSystemVoices"), {{QStringLiteral("voices"), sysVoices}});
        const CoreReply boot = m_core.call(QStringLiteral("app.bootstrap"));
        const CoreReply catalog = m_core.call(QStringLiteral("screens.starterCatalog"));
        QMetaObject::invokeMethod(this, [this, boot, catalog]() {
            setBusy(false);
            if (boot.ok) {
                applyBootstrap(boot.data.toObject());
            } else {
                showBanner(localizeCoreError(boot.errorKind, boot.errorMessage), true);
            }
            if (catalog.ok) {
                m_starterCatalog = catalog.data.toArray().toVariantList();
                emit starterCatalogChanged();
            }
            if (!m_bootstrapped) {
                m_bootstrapped = true;
                emit bootstrappedChanged();
            }
        }, Qt::QueuedConnection);
    }));
}

void WingmateController::applyBootstrap(const QJsonObject& obj) {
    applySession(obj.value(QStringLiteral("session")));
    m_settings = obj.value(QStringLiteral("settings")).toObject().toVariantMap();
    emit settingsChanged();
    applyTyping(obj.value(QStringLiteral("typing")));
    applyScreens(obj.value(QStringLiteral("screens")));
    m_voices = obj.value(QStringLiteral("voices")).toArray().toVariantList();
    m_selectedVoice = obj.value(QStringLiteral("selectedVoice")).toObject().toVariantMap();
    emit voicesChanged();
    m_speechConfigs = obj.value(QStringLiteral("speechConfigs")).toObject().toVariantMap();
    emit speechConfigsChanged();
    m_pronunciations = obj.value(QStringLiteral("pronunciations")).toArray().toVariantList();
    emit pronunciationsChanged();
    applyEditingAccess(obj.value(QStringLiteral("editingAccess")).toObject());

    const bool incHistory = obj.value(QStringLiteral("krunnerIncludeHistory")).toBool(false);
    if (m_krunnerIncludeHistory != incHistory) {
        m_krunnerIncludeHistory = incHistory;
        emit krunnerIncludeHistoryChanged();
    }

    const bool hideTray = obj.value(QStringLiteral("hideToTrayOnClose")).toBool(false);
    if (m_hideToTrayOnClose != hideTray) {
        m_hideToTrayOnClose = hideTray;
        emit hideToTrayOnCloseChanged();
    }

    const bool auditoryScan = obj.value(QStringLiteral("auditoryScanningEnabled")).toBool(false);
    if (m_auditoryScanningEnabled != auditoryScan) {
        m_auditoryScanningEnabled = auditoryScan;
        emit auditoryScanningEnabledChanged();
    }

    const bool extDbus = obj.value(QStringLiteral("dbusExternalControlEnabled")).toBool(true);
    if (m_dbusExternalControlEnabled != extDbus) {
        m_dbusExternalControlEnabled = extDbus;
        emit dbusExternalControlEnabledChanged();
    }

    const QString corruptState = obj.value(QStringLiteral("stateCorruptBackupPath")).toString();
    const QString corruptSecrets = obj.value(QStringLiteral("secretsCorruptBackupPath")).toString();
    const QString corruptPath = !corruptState.isEmpty() ? corruptState : corruptSecrets;
    if (m_corruptStoragePath != corruptPath) {
        m_corruptStoragePath = corruptPath;
        emit corruptStoragePathChanged();
    }

    // Reconcile any currently open Screen after restore / fresh-start bootstrap
    if (!m_activeScreenId.isEmpty()) {
        bool screenFound = false;
        bool boardFound = false;
        QString rootBoardId;
        for (const auto& sv : m_screens) {
            const QVariantMap sm = sv.toMap();
            const QVariantMap bs = sm.value(QStringLiteral("boardSet")).toMap();
            if (bs.value(QStringLiteral("id")).toString() == m_activeScreenId) {
                screenFound = true;
                rootBoardId = bs.value(QStringLiteral("rootBoardId")).toString();
                for (const auto& pv : sm.value(QStringLiteral("pages")).toList()) {
                    if (pv.toMap().value(QStringLiteral("id")).toString() == m_activeBoardId) {
                        boardFound = true;
                        break;
                    }
                }
                break;
            }
        }
        if (screenFound && boardFound) {
            navigateToBoard(m_activeBoardId, false);
        } else if (screenFound && !rootBoardId.isEmpty()) {
            openScreen(m_activeScreenId, rootBoardId);
        } else {
            closeActiveScreen();
            emit screenInvalidated();
        }
    }

    m_recentFiles.clear();
    for (const auto& v : obj.value(QStringLiteral("recentFiles")).toArray()) {
        m_recentFiles.append(v.toString());
    }
    emit screensChanged();

    const QString text = m_session.value(QStringLiteral("activeText")).toString();
    requestPredictions(text);
}

void WingmateController::applySession(const QJsonValue& val) {
    // AudioSpeechEngine is the single source of truth for playback state;
    // never let core replies overwrite playback with stale flags.
    const QVariant curPlayback = m_session.value(QStringLiteral("playback"), QStringLiteral("Idle"));
    m_session = val.toObject().toVariantMap();
    m_session[QStringLiteral("playback")] = curPlayback;
    emit sessionChanged();
}

void WingmateController::mergePlaybackAndNotice(const QJsonValue& val) {
    const QJsonObject obj = val.toObject();
    if (obj.contains(QStringLiteral("notice")) && !obj.value(QStringLiteral("notice")).isNull()) {
        m_session[QStringLiteral("notice")] = obj.value(QStringLiteral("notice")).toString();
    } else {
        m_session.remove(QStringLiteral("notice"));
    }
    emit sessionChanged();
}

void WingmateController::applyBoardSnapshotIfCurrent(const QJsonObject& snapObj, const QString& expectedBoardId) {
    if (m_activeBoardId.isEmpty() || m_activeBoardId != expectedBoardId) return;
    const QString replyBoardId = snapObj.value(QStringLiteral("board")).toObject().value(QStringLiteral("id")).toString();
    if (!replyBoardId.isEmpty() && replyBoardId != m_activeBoardId) return;
    m_activeBoardSnapshot = snapObj.toVariantMap();
    emit activeBoardChanged();
}

void WingmateController::applyEditingAccess(const QJsonObject& obj) {
    m_editingAccess = obj.toVariantMap();
    emit editingAccessChanged();

    m_editingExpiryTimer.stop();
    const bool enabled = obj.value(QStringLiteral("enabled")).toBool(false);
    const bool unlocked = obj.value(QStringLiteral("unlocked")).toBool(true);
    if (enabled && unlocked) {
        const qint64 expiresAt = static_cast<qint64>(obj.value(QStringLiteral("unlockedExpiresAtMillis")).toDouble(0.0));
        const qint64 now = QDateTime::currentMSecsSinceEpoch();
        qint64 delayMs = 30000;
        if (expiresAt > now) {
            delayMs = qMin<qint64>(expiresAt - now + 500, 600000);
        }
        m_editingExpiryTimer.start(static_cast<int>(qMax<qint64>(1000, delayMs)));
    }
}

void WingmateController::applyTyping(const QJsonValue& val) {
    m_typing = val.toObject().toVariantMap();
    emit typingChanged();
}

void WingmateController::applyScreens(const QJsonValue& val) {
    m_screens = val.toArray().toVariantList();
    emit screensChanged();
}

// --- Session (strictly in-order FIFO + numbered session revisions so late replies never overwrite typing) ---
void WingmateController::editMessageText(const QString& text) {
    clearPartnerOverrideText();
    if (!text.trimmed().isEmpty() && !m_lastClearedText.isEmpty()) {
        m_lastClearedText.clear();
        m_undoClearTimer.stop();
        emit canUndoClearChanged();
    }
    const quint64 rev = ++m_sessionRev;
    m_session[QStringLiteral("activeText")] = text;
    emit sessionChanged();
    requestPredictions(text);
    runAsync(QStringLiteral("session.editText"), {{QStringLiteral("text"), text}}, [this, rev](const CoreReply& rep) {
        if (rev != m_sessionRev) return;
        if (rep.ok) {
            applySession(rep.data);
        }
    });
}

void WingmateController::toggleSecondaryLanguage(int start, int end) {
    const quint64 rev = ++m_sessionRev;
    runAsync(QStringLiteral("session.toggleSecondaryLanguage"), {
        {QStringLiteral("start"), start}, {QStringLiteral("end"), end}
    }, [this, rev](const CoreReply& rep) {
        if (rev != m_sessionRev) return;
        if (rep.ok) applySession(rep.data);
    });
}

void WingmateController::activatePhrase(const QString& phraseId, const QString& behaviorOverride) {
    clearPartnerOverrideText();
    const quint64 rev = ++m_sessionRev;
    QJsonObject params{{QStringLiteral("phraseId"), phraseId}, {QStringLiteral("speakInline"), false}};
    if (!behaviorOverride.isEmpty()) params[QStringLiteral("behavior")] = behaviorOverride;
    runAsync(QStringLiteral("session.activatePhrase"), params, [this, rev](const CoreReply& r) {
        if (!r.ok) return;
        const QJsonObject obj = r.data.toObject();
        if (rev == m_sessionRev) {
            applySession(obj.value(QStringLiteral("session")));
            requestPredictions(m_session.value(QStringLiteral("activeText")).toString());
        }
        if (obj.value(QStringLiteral("shouldSpeak")).toBool(false)) {
            const QString spoken = obj.value(QStringLiteral("spokenText")).toString();
            const QString rec = obj.value(QStringLiteral("recordingPath")).toString();
            if (!spoken.isEmpty() || !rec.isEmpty()) {
                speakDirectText(spoken, true, rec);
            }
        }
    });
}

void WingmateController::appendScreenPart(const QString& text, const QString& screenId, const QString& pageId, const QString& buttonId, bool spellingMode, const QString& languageTag, bool mathMode) {
    clearPartnerOverrideText();
    const quint64 rev = ++m_sessionRev;
    QJsonObject params{
        {QStringLiteral("text"), text},
        {QStringLiteral("screenId"), screenId},
        {QStringLiteral("pageId"), pageId},
        {QStringLiteral("buttonId"), buttonId},
        {QStringLiteral("spellingMode"), spellingMode},
        {QStringLiteral("mathMode"), mathMode}
    };
    if (!languageTag.isEmpty()) params[QStringLiteral("languageTag")] = languageTag;
    runAsync(QStringLiteral("session.appendScreenPart"), params, [this, rev](const CoreReply& rep) {
        if (rev != m_sessionRev) return;
        if (rep.ok) {
            applySession(rep.data);
            requestPredictions(m_session.value(QStringLiteral("activeText")).toString());
        }
    });
}

void WingmateController::removeLastPart(bool spellingMode) {
    clearPartnerOverrideText();
    const quint64 rev = ++m_sessionRev;
    runAsync(QStringLiteral("session.removeLastPart"), {{QStringLiteral("spellingMode"), spellingMode}}, [this, rev](const CoreReply& rep) {
        if (rev != m_sessionRev) return;
        if (rep.ok) {
            applySession(rep.data);
            requestPredictions(m_session.value(QStringLiteral("activeText")).toString());
        }
    });
}

void WingmateController::clearMessage() {
    clearPartnerOverrideText();
    const quint64 rev = ++m_sessionRev;
    const QString prev = m_session.value(QStringLiteral("activeText")).toString();
    m_session[QStringLiteral("activeText")] = QString{};
    emit sessionChanged();
    runAsync(QStringLiteral("session.clear"), {}, [this, rev, prev](const CoreReply& rep) {
        if (rev != m_sessionRev) return;
        if (rep.ok) {
            applySession(rep.data);
            requestPredictions({});
            if (!prev.trimmed().isEmpty()) {
                m_lastClearedText = prev;
                m_undoClearTimer.start();
                emit canUndoClearChanged();
                emit messageCleared(prev);
            }
        }
    });
}

void WingmateController::undoClearMessage() {
    if (m_lastClearedText.isEmpty()) return;
    m_undoClearTimer.stop();
    if (!m_session.value(QStringLiteral("activeText")).toString().trimmed().isEmpty()) {
        m_lastClearedText.clear();
        emit canUndoClearChanged();
        return;
    }
    m_lastClearedText.clear();
    emit canUndoClearChanged();
    const quint64 rev = ++m_sessionRev;
    runAsync(QStringLiteral("session.undoClear"), {}, [this, rev](const CoreReply& rep) {
        if (rev != m_sessionRev) return;
        if (rep.ok) {
            applySession(rep.data);
            requestPredictions(m_session.value(QStringLiteral("activeText")).toString());
        }
    });
}

void WingmateController::holdOrSwapMessage() {
    clearPartnerOverrideText();
    const quint64 rev = ++m_sessionRev;
    runAsync(QStringLiteral("session.holdOrSwap"), {}, [this, rev](const CoreReply& rep) {
        if (rev != m_sessionRev) return;
        if (rep.ok) {
            applySession(rep.data);
            requestPredictions(m_session.value(QStringLiteral("activeText")).toString());
        }
    });
}

void WingmateController::holdExternalText(const QString& text) {
    if (text.trimmed().isEmpty()) return;
    const quint64 rev = ++m_sessionRev;
    runAsync(QStringLiteral("session.holdText"), {{QStringLiteral("text"), text}}, [this, rev](const CoreReply& rep) {
        if (rev != m_sessionRev) return;
        if (rep.ok) {
            applySession(rep.data);
        }
    });
}

void WingmateController::showOnPartnerDisplay(const QString& text) {
    if (m_partnerOverrideText != text) {
        m_partnerOverrideText = text;
        emit partnerOverrideTextChanged();
    }
    emit partnerDisplayRequested();
}

void WingmateController::clearPartnerOverrideText() {
    if (m_partnerOverrideText.isEmpty()) return;
    m_partnerOverrideText.clear();
    emit partnerOverrideTextChanged();
}

void WingmateController::prepareAudioExport() {
    if (exportingAudio()) return;
    m_exportParts = {};
    // FIFO with edits, before the file chooser or any cloud access.
    runAsync("session.prepareAudioExport", {}, [this](const CoreReply& reply) {
        if (!reply.ok) return;
        const auto parts = reply.data.toArray();
        if (parts.isEmpty()) {
            showBanner(i18n("There is no audio to save."), true);
            return;
        }
        QString provider;
        for (const auto& value : parts) {
            const auto part = value.toObject();
            if (part.value("type") != "speech") continue;
            const auto engine = part.value("engine").toString();
            if (engine == "SYSTEM") break;
            if (engine == "AZURE_USER_RESOURCE") provider = QStringLiteral("Azure Speech");
            else if (engine == "GOOGLE_CLOUD") provider = QStringLiteral("Google Cloud");
            else if (engine == "ELEVENLABS") provider = QStringLiteral("ElevenLabs");
            else {
                showBanner(i18n("This speech engine does not support audio export."), true);
                return;
            }
            if (part.value("voice").toObject().value("name").toString().isEmpty()) {
                showBanner(i18n("Select a voice before exporting audio."), true);
                return;
            }
            break;
        }
        m_exportParts = parts;
        emit audioExportReady(provider);
    });
}

void WingmateController::cancelAudioExport() {
    m_exportParts = {};
    if (m_exportCancelled) *m_exportCancelled = true;
}

void WingmateController::saveAudio(const QUrl& destination) {
    if (exportingAudio() || m_exportParts.isEmpty()) return;
    const auto parts = std::exchange(m_exportParts, QJsonArray{});
    if (!destination.isLocalFile() || !destination.toLocalFile().endsWith(".wav", Qt::CaseInsensitive)) {
        showBanner(i18n("Choose a local file ending in .wav."), true);
        return;
    }
    auto espeak = QStandardPaths::findExecutable("espeak-ng");
    if (espeak.isEmpty()) espeak = QStandardPaths::findExecutable("espeak");
    if (espeak.isEmpty()) {
        for (const auto& part : parts) {
            if (part.toObject().value("engine") == "SYSTEM") {
                showBanner(i18n("Install eSpeak NG to export system speech."), true);
                return;
            }
        }
    }
    m_exportCancelled = std::make_shared<std::atomic_bool>(false);
    emit exportingAudioChanged();
    m_networkPool.start([this, destination, parts, espeak, cancelled = m_exportCancelled] {
        auto synthesize = [&](const QJsonObject& part) -> QByteArray {
            if (part.value("engine") != "SYSTEM") {
                const auto reply = m_core.call("session.synthesizeExport", part);
                return reply.ok ? QByteArray::fromBase64(reply.data.toString().toLatin1()) : QByteArray{};
            }
            const auto voice = part.value("voice").toObject();
            const auto name = m_audio.resolveEspeakVoiceArg(voice.value("name").toString(), voice.value("selectedLanguage").toString());
            const int speed = qBound(80, int(170 * voice.value("rate").toDouble(1)), 360);
            const int pitch = qBound(0, int(50 * voice.value("pitch").toDouble(1)), 99);
            QProcess process;
            process.setStandardErrorFile(QProcess::nullDevice());
            QTemporaryFile wav;
            if (!wav.open()) return {};
            process.start(espeak, {"-v", name, "-s", QString::number(speed), "-p", QString::number(pitch), "-w", wav.fileName(), "--stdin"});
            if (!process.waitForStarted()) return {};
            process.write(part.value("text").toString().toUtf8());
            process.closeWriteChannel();
            if (!process.waitForFinished(60000) || process.exitStatus() != QProcess::NormalExit || process.exitCode()) return {};
            return wav.readAll();
        };
        const auto result = AudioExport::save(destination.toLocalFile(), parts, synthesize, *cancelled);
        QMetaObject::invokeMethod(this, [this, destination, result] {
            m_exportCancelled.reset();
            emit exportingAudioChanged();
            using enum AudioExport::Result;
            switch (result) {
            case Saved: emit audioSaved(destination); break;
            case Cancelled: showBanner(i18n("Audio export cancelled.")); break;
            case Unsupported: showBanner(i18n("Install FFmpeg to export audio."), true); break;
            case SynthesisFailed: showBanner(i18n("Speech synthesis failed. Check your voice and speech settings."), true); break;
            case DecodeFailed: showBanner(i18n("Could not decode a recording or synthesized audio."), true); break;
            case WriteFailed: showBanner(i18n("Could not write the WAV file. Check permissions and available space."), true); break;
            }
        }, Qt::QueuedConnection);
    });
}

void WingmateController::speakActiveMessage() {
    const QString curText = m_session.value(QStringLiteral("activeText")).toString();
    if (!m_core.isValid()) {
        if (curText.trimmed().isEmpty()) return;
        // Emergency fallback: communication is never blocked even if local storage failed to open
        const quint64 reqId = m_audio.nextSpeechRequestId();
        m_lastSpeechRequestId = reqId;
        m_speechPool.start(new LambdaTask([this, curText, reqId]() {
            m_audio.setThreadSpeechRequestId(reqId);
            m_audio.speakSystem(curText, {}, QStringLiteral("en"), 1.0, 1.0);
            m_audio.setThreadSpeechRequestId(0);
        }));
        return;
    }
    std::shared_ptr<MessageSpeech> speech;
    queueMessageSpeech(speech);
}

// Each Speak snapshots the Message at its own position in the FIFO edit queue.
// Speaks on one Button share an audio request so they cannot cancel each other.
void WingmateController::queueMessageSpeech(std::shared_ptr<MessageSpeech>& speech) {
    if (!speech) {
        m_lastSpeechRequestId = m_audio.nextSpeechRequestId();
        speech = std::make_shared<MessageSpeech>(++m_speakGen, m_lastSpeechRequestId);
        m_session[QStringLiteral("playback")] = QStringLiteral("Preparing");
        emit sessionChanged();
    }
    runAsync(QStringLiteral("session.prepareSpeak"), {}, [this, speech](const CoreReply& prep) {
        if (speech->generation != m_speakGen) return;
        const auto snapshot = prep.data.toObject();
        if (!prep.ok || snapshot.value(QStringLiteral("activeText")).toString().trimmed().isEmpty()) {
            if (speech->pending.isEmpty()) {
                m_session[QStringLiteral("playback")] = QStringLiteral("Idle");
                emit sessionChanged();
            }
            return;
        }
        speech->pending.append(snapshot);
        if (speech->pending.size() == 1) speakNextPrepared(speech);
    });
}

void WingmateController::speakNextPrepared(const std::shared_ptr<MessageSpeech>& speech) {
    runAsync(QStringLiteral("session.speakPrepared"), speech->pending.first(), [this, speech](const CoreReply& r) {
        if (speech->generation != m_speakGen) return;
        speech->pending.removeFirst();
        if (r.ok) {
            // The Message may already have changed again after the snapshot.
            mergePlaybackAndNotice(r.data);
            runAsync(QStringLiteral("typing.state"), {}, [this](const CoreReply& tr) {
                if (tr.ok) applyTyping(tr.data);
            });
        } else {
            m_session[QStringLiteral("playback")] = QStringLiteral("Idle");
            m_session[QStringLiteral("notice")] = QStringLiteral("PlaybackFailed");
            emit sessionChanged();
        }
        if (!speech->pending.isEmpty()) speakNextPrepared(speech);
    }, false, Pool::Speech, speech->requestId);
}

void WingmateController::speakDirectText(const QString& text, bool recordHistory, const QString& recordingPath, const QString& languageTag) {
    if (text.trimmed().isEmpty() && recordingPath.isEmpty()) return;
    const quint64 rev = m_sessionRev;
    const quint64 gen = ++m_speakGen;
    const quint64 reqId = m_audio.nextSpeechRequestId();
    m_lastSpeechRequestId = reqId;
    if (!m_core.isValid()) {
        m_speechPool.start(new LambdaTask([this, text, reqId]() {
            m_audio.setThreadSpeechRequestId(reqId);
            m_audio.speakSystem(text, {}, QStringLiteral("en"), 1.0, 1.0);
            m_audio.setThreadSpeechRequestId(0);
        }));
        return;
    }
    m_session[QStringLiteral("playback")] = QStringLiteral("Preparing");
    emit sessionChanged();

    QJsonObject params{
        {QStringLiteral("text"), text},
        {QStringLiteral("recordHistory"), recordHistory}
    };
    if (!languageTag.isEmpty()) params[QStringLiteral("languageTag")] = languageTag;
    if (!recordingPath.isEmpty()) params[QStringLiteral("recordingPath")] = recordingPath;
    runAsync(QStringLiteral("session.speakText"), params, [this, gen, rev, recordHistory](const CoreReply& r) {
        if (gen != m_speakGen) return;
        if (r.ok) {
            if (rev == m_sessionRev) applySession(r.data);
            else mergePlaybackAndNotice(r.data);
            if (!m_audio.isPlaying()) {
                m_session[QStringLiteral("playback")] = QStringLiteral("Idle");
                emit sessionChanged();
            }
            if (recordHistory) {
                runAsync(QStringLiteral("typing.state"), {}, [this](const CoreReply& tr) {
                    if (tr.ok) applyTyping(tr.data);
                });
            }
        } else {
            m_session[QStringLiteral("playback")] = QStringLiteral("Idle");
            m_session[QStringLiteral("notice")] = QStringLiteral("PlaybackFailed");
            emit sessionChanged();
        }
    }, false, Pool::Speech, reqId);
}

void WingmateController::speakExternalText(const QString& text) {
    if (!m_dbusExternalControlEnabled || text.trimmed().isEmpty()) return;
    showBanner(i18n("Spoken via KRunner / D-Bus"));
    speakDirectText(text, false);
}

void WingmateController::speakMessagePart(int index) {
    const quint64 rev = m_sessionRev;
    const quint64 gen = ++m_speakGen;
    const quint64 reqId = m_audio.nextSpeechRequestId();
    m_lastSpeechRequestId = reqId;
    m_session[QStringLiteral("playback")] = QStringLiteral("Preparing");
    emit sessionChanged();
    runAsync(QStringLiteral("session.speakPart"), {{QStringLiteral("index"), index}}, [this, gen, rev](const CoreReply& r) {
        if (gen != m_speakGen) return;
        if (r.ok) {
            if (rev == m_sessionRev) applySession(r.data);
            else mergePlaybackAndNotice(r.data);
            if (!m_audio.isPlaying()) {
                m_session[QStringLiteral("playback")] = QStringLiteral("Idle");
                emit sessionChanged();
            }
        } else {
            m_session[QStringLiteral("playback")] = QStringLiteral("Idle");
            m_session[QStringLiteral("notice")] = QStringLiteral("PlaybackFailed");
            emit sessionChanged();
        }
    }, false, Pool::Speech, reqId);
}

void WingmateController::pauseSpeech() {
    const quint64 rev = m_sessionRev;
    m_audio.pause();
    runAsync(QStringLiteral("session.pause"), {}, [this, rev](const CoreReply& r) {
        if (r.ok) {
            if (rev == m_sessionRev) applySession(r.data);
            else mergePlaybackAndNotice(r.data);
        }
    });
}

void WingmateController::resumeSpeech() {
    const quint64 rev = m_sessionRev;
    m_audio.resume();
    runAsync(QStringLiteral("session.resume"), {}, [this, rev](const CoreReply& r) {
        if (r.ok) {
            if (rev == m_sessionRev) applySession(r.data);
            else mergePlaybackAndNotice(r.data);
        }
    });
}

void WingmateController::stopSpeech() {
    ++m_speakGen;
    const quint64 rev = m_sessionRev;
    m_audio.cancelSpeechUpTo(m_lastSpeechRequestId);
    m_session[QStringLiteral("playback")] = QStringLiteral("Idle");
    emit sessionChanged();
    runAsync(QStringLiteral("session.stop"), {{QStringLiteral("skipHostStop"), true}}, [this, rev](const CoreReply& r) {
        if (r.ok) {
            if (rev == m_sessionRev) applySession(r.data);
            else mergePlaybackAndNotice(r.data);
        }
    });
}

void WingmateController::dismissNotice() {
    const quint64 rev = m_sessionRev;
    m_session.remove(QStringLiteral("notice"));
    emit sessionChanged();
    runAsync(QStringLiteral("session.dismissNotice"), {}, [this, rev](const CoreReply& r) {
        if (r.ok) {
            if (rev == m_sessionRev) applySession(r.data);
            else mergePlaybackAndNotice(r.data);
        }
    });
}

void WingmateController::retryStorage() {
    dismissNotice();
    const QString text = m_session.value(QStringLiteral("activeText")).toString();
    editMessageText(text);
}

void WingmateController::playSelectionSound() {
    const QString canberra = QStandardPaths::findExecutable(QStringLiteral("canberra-gtk-play"));
    if (!canberra.isEmpty()) {
        QProcess::startDetached(canberra, {QStringLiteral("-i"), QStringLiteral("button-pressed")});
    } else {
        QApplication::beep();
    }
}

// --- Typing & Phrases ---
void WingmateController::addPhrase(const QString& text, const QString& vocalization, const QString& categoryId, const QString& backgroundColor, const QString& imageUrl, bool isHidden) {
    runAsync(QStringLiteral("phrases.add"), {
        {QStringLiteral("text"), text},
        {QStringLiteral("vocalization"), vocalization},
        {QStringLiteral("categoryId"), categoryId},
        {QStringLiteral("backgroundColor"), backgroundColor},
        {QStringLiteral("imageUrl"), imageUrl},
        {QStringLiteral("isHidden"), isHidden}
    }, [this](const CoreReply& r) {
        if (r.ok) applyTyping(r.data.toObject().value(QStringLiteral("typing")));
    });
}

void WingmateController::updatePhrase(const QString& id, const QString& text, const QString& vocalization, const QString& categoryId, const QString& backgroundColor, const QString& imageUrl, bool isHidden) {
    runAsync(QStringLiteral("phrases.update"), {
        {QStringLiteral("id"), id},
        {QStringLiteral("text"), text},
        {QStringLiteral("vocalization"), vocalization},
        {QStringLiteral("categoryId"), categoryId},
        {QStringLiteral("backgroundColor"), backgroundColor},
        {QStringLiteral("imageUrl"), imageUrl},
        {QStringLiteral("isHidden"), isHidden}
    }, [this](const CoreReply& r) {
        if (r.ok) applyTyping(r.data);
    });
}

void WingmateController::deletePhrase(const QString& id) {
    runAsync(QStringLiteral("phrases.delete"), {{QStringLiteral("id"), id}}, [this](const CoreReply& r) {
        if (r.ok) applyTyping(r.data);
    });
}

void WingmateController::movePhraseById(const QString& id, const QString& targetId) {
    runAsync(QStringLiteral("phrases.moveById"), {
        {QStringLiteral("id"), id},
        {QStringLiteral("targetId"), targetId}
    }, [this](const CoreReply& r) {
        if (r.ok) applyTyping(r.data);
    });
}

void WingmateController::addCategory(const QString& name) {
    runAsync(QStringLiteral("categories.add"), {{QStringLiteral("name"), name}}, [this](const CoreReply& r) {
        if (r.ok) applyTyping(r.data);
    });
}

void WingmateController::renameCategory(const QString& id, const QString& name) {
    runAsync(QStringLiteral("categories.rename"), {{QStringLiteral("id"), id}, {QStringLiteral("name"), name}}, [this](const CoreReply& r) {
        if (r.ok) applyTyping(r.data);
    });
}

void WingmateController::deleteCategory(const QString& id) {
    runAsync(QStringLiteral("categories.delete"), {{QStringLiteral("id"), id}}, [this](const CoreReply& r) {
        if (r.ok) applyTyping(r.data);
    });
}

void WingmateController::clearHistory() {
    runAsync(QStringLiteral("history.clear"), {}, [this](const CoreReply& r) {
        if (r.ok) {
            applyTyping(r.data);
            showBanner(i18n("Spoken history cleared."));
        }
    });
}

void WingmateController::invalidatePredictions() {
    ++m_predictionRev;
    m_predictionTimer.stop();
    if (!m_predictions.isEmpty()) {
        m_predictions.clear();
        emit predictionsChanged();
    }
}

void WingmateController::requestPredictions(const QString& context) {
    if (context != m_pendingPredictionContext) invalidatePredictions();
    m_pendingPredictionContext = context;
    m_predictionTimer.start(45);
}

void WingmateController::applyPrediction(const QString& word) {
    if (word.trimmed().isEmpty()) return;
    applyButtonEdit({{QStringLiteral("kind"), QStringLiteral("prediction")}, {QStringLiteral("word"), word}});
}

void WingmateController::applyButtonEdit(const QJsonObject& edit) {
    clearPartnerOverrideText();
    invalidatePredictions();
    const quint64 rev = ++m_sessionRev;
    runAsync(QStringLiteral("session.buttonEdit"), edit, [this, rev](const CoreReply& rep) {
        if (rev != m_sessionRev) return;
        if (rep.ok) applySession(rep.data);
        requestPredictions(m_session.value(QStringLiteral("activeText")).toString());
    });
}

// --- Screens ---
void WingmateController::openScreen(const QString& screenId, const QString& boardId) {
    QString targetBoard = boardId;
    if (targetBoard.isEmpty()) {
        for (const auto& v : m_screens) {
            const QVariantMap sm = v.toMap();
            const QVariantMap bs = sm.value(QStringLiteral("boardSet")).toMap();
            if (bs.value(QStringLiteral("id")).toString() == screenId) {
                targetBoard = bs.value(QStringLiteral("rootBoardId")).toString();
                break;
            }
        }
    }
    if (targetBoard.isEmpty()) return;
    m_activeScreenId = screenId;
    m_boardStack.clear();
    navigateToBoard(targetBoard, false);
}

void WingmateController::closeActiveScreen(const QString& expectedScreenId) {
    if (!expectedScreenId.isEmpty() && m_activeScreenId != expectedScreenId) {
        return;
    }
    ++m_navGen;
    m_activeScreenId.clear();
    m_activeBoardId.clear();
    m_boardStack.clear();
    m_activeBoardSnapshot.clear();
    emit activeBoardChanged();
}

void WingmateController::navigateToBoard(const QString& boardId, bool pushToStack) {
    if (boardId.isEmpty()) return;
    const quint64 gen = ++m_navGen;
    const QString prevBoardId = m_activeBoardId;
    runAsync(QStringLiteral("screens.snapshot"), {{QStringLiteral("boardId"), boardId}}, [this, gen, boardId, prevBoardId, pushToStack](const CoreReply& r) {
        if (gen != m_navGen || !r.ok) return;
        if (pushToStack && !prevBoardId.isEmpty() && prevBoardId != boardId) {
            if (m_boardStack.isEmpty() || m_boardStack.last() != prevBoardId) {
                m_boardStack.append(prevBoardId);
            }
        }
        m_activeBoardId = boardId;
        m_activeBoardSnapshot = r.data.toObject().toVariantMap();
        emit activeBoardChanged();
    });
}

void WingmateController::navigateBackBoard() {
    if (m_boardStack.isEmpty()) return;
    const QString prev = m_boardStack.last();
    const quint64 gen = ++m_navGen;
    // Only pop the Page stack after the target snapshot loads cleanly (never lose history on a failed load)
    runAsync(QStringLiteral("screens.snapshot"), {{QStringLiteral("boardId"), prev}}, [this, gen, prev](const CoreReply& r) {
        if (gen != m_navGen || !r.ok) return;
        if (!m_boardStack.isEmpty() && m_boardStack.last() == prev) {
            m_boardStack.removeLast();
        }
        m_activeBoardId = prev;
        m_activeBoardSnapshot = r.data.toObject().toVariantMap();
        emit activeBoardChanged();
    });
}

void WingmateController::navigateHomeBoard() {
    if (m_activeScreenId.isEmpty()) return;
    openScreen(m_activeScreenId);
}

void WingmateController::createScreen(const QString& name, int rows, int columns, const QString& rootBoardName) {
    runAsync(QStringLiteral("screens.create"), {
        {QStringLiteral("name"), name},
        {QStringLiteral("rows"), rows},
        {QStringLiteral("columns"), columns},
        {QStringLiteral("rootBoardName"), rootBoardName}
    }, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject obj = r.data.toObject();
            applyScreens(obj.value(QStringLiteral("screens")));
            const QJsonObject bs = obj.value(QStringLiteral("boardSet")).toObject();
            emit screenCreated(bs.value(QStringLiteral("id")).toString(), bs.value(QStringLiteral("rootBoardId")).toString());
        }
    });
}

void WingmateController::createKeyboardScreen(const QString& name, const QString& preset) {
    runAsync(QStringLiteral("screens.createKeyboard"), {
        {QStringLiteral("name"), name},
        {QStringLiteral("preset"), preset}
    }, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject obj = r.data.toObject();
            applyScreens(obj.value(QStringLiteral("screens")));
            const QJsonObject bs = obj.value(QStringLiteral("boardSet")).toObject();
            emit screenCreated(bs.value(QStringLiteral("id")).toString(), bs.value(QStringLiteral("rootBoardId")).toString());
        }
    });
}

void WingmateController::createCalculatorScreen(const QString& name) {
    runAsync(QStringLiteral("screens.createCalculator"), {{QStringLiteral("name"), name}}, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject obj = r.data.toObject();
            applyScreens(obj.value(QStringLiteral("screens")));
            const QJsonObject bs = obj.value(QStringLiteral("boardSet")).toObject();
            emit screenCreated(bs.value(QStringLiteral("id")).toString(), bs.value(QStringLiteral("rootBoardId")).toString());
        }
    });
}

void WingmateController::renameScreen(const QString& screenId, const QString& name) {
    runAsync(QStringLiteral("screens.rename"), {{QStringLiteral("boardSetId"), screenId}, {QStringLiteral("name"), name}}, [this](const CoreReply& r) {
        if (r.ok) applyScreens(r.data);
    });
}

void WingmateController::deleteScreen(const QString& screenId) {
    runAsync(QStringLiteral("screens.delete"), {{QStringLiteral("boardSetId"), screenId}}, [this, screenId](const CoreReply& r) {
        if (r.ok) {
            applyScreens(r.data);
            if (m_activeScreenId == screenId) closeActiveScreen();
        }
    });
}

void WingmateController::duplicateScreen(const QString& screenId) {
    runAsync(QStringLiteral("screens.duplicate"), {{QStringLiteral("boardSetId"), screenId}}, [this](const CoreReply& r) {
        if (r.ok) applyScreens(r.data.toObject().value(QStringLiteral("screens")));
    });
}

void WingmateController::toggleScreenLock(const QString& screenId) {
    runAsync(QStringLiteral("screens.toggleLock"), {{QStringLiteral("boardSetId"), screenId}}, [this](const CoreReply& r) {
        if (r.ok) applyScreens(r.data.toObject().value(QStringLiteral("screens")));
    });
}

void WingmateController::addPage(const QString& screenId, const QString& name, int rows, int columns) {
    runAsync(QStringLiteral("screens.addPage"), {
        {QStringLiteral("boardSetId"), screenId},
        {QStringLiteral("name"), name},
        {QStringLiteral("rows"), rows},
        {QStringLiteral("columns"), columns}
    }, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject obj = r.data.toObject();
            applyScreens(obj.value(QStringLiteral("screens")));
            const QString id = obj.value(QStringLiteral("board")).toObject().value(QStringLiteral("id")).toString();
            if (!id.isEmpty()) navigateToBoard(id, true);
        }
    });
}

void WingmateController::renamePage(const QString& screenId, const QString& boardId, const QString& name) {
    runAsync(QStringLiteral("screens.renamePage"), {
        {QStringLiteral("boardSetId"), screenId},
        {QStringLiteral("boardId"), boardId},
        {QStringLiteral("name"), name}
    }, [this, boardId](const CoreReply& r) {
        if (r.ok) {
            applyScreens(r.data);
            if (m_activeBoardId == boardId) navigateToBoard(boardId, false);
        }
    });
}

void WingmateController::resizePage(const QString& screenId, const QString& boardId, int rows, int columns) {
    runAsync(QStringLiteral("screens.resizePage"), {
        {QStringLiteral("boardSetId"), screenId},
        {QStringLiteral("boardId"), boardId},
        {QStringLiteral("rows"), rows},
        {QStringLiteral("columns"), columns}
    }, [this, boardId](const CoreReply& r) {
        if (r.ok) {
            applyBoardSnapshotIfCurrent(r.data.toObject(), boardId);
        }
    });
}

void WingmateController::setButtonProperty(const QString& boardId, const QString& buttonId, const QString& field, const QString& value) {
    if (boardId.isEmpty() || boardId != m_activeBoardId || buttonId.isEmpty()) return;
    runAsync(QStringLiteral("screens.setButtonProperty"), {
        {QStringLiteral("boardId"), boardId},
        {QStringLiteral("buttonId"), buttonId},
        {QStringLiteral("field"), field},
        {QStringLiteral("value"), value}
    }, [this, boardId](const CoreReply& r) {
        if (r.ok) applyBoardSnapshotIfCurrent(r.data.toObject(), boardId);
    });
}

void WingmateController::upsertButtonMap(const QVariantMap& data) {
    const QString boardId = data.value(QStringLiteral("boardId"), m_activeBoardId).toString();
    const int row = data.value(QStringLiteral("row"), -1).toInt();
    const int col = data.value(QStringLiteral("col"), -1).toInt();
    if (boardId.isEmpty() || row < 0 || col < 0) return;

    const QString label = data.value(QStringLiteral("label")).toString();
    const QString vocalization = data.value(QStringLiteral("vocalization")).toString();
    const QString backgroundColor = data.value(QStringLiteral("backgroundColor")).toString();
    const QString borderColor = data.value(QStringLiteral("borderColor")).toString();
    const QString linkedBoardId = data.value(QStringLiteral("linkedBoardId")).toString();
    const QString imageUrl = data.value(QStringLiteral("imageUrl")).toString();
    const bool clearImage = data.value(QStringLiteral("clearImage"), imageUrl.trimmed().isEmpty()).toBool();
    const QStringList actions = data.value(QStringLiteral("actions")).toStringList();
    const QString wordType = data.value(QStringLiteral("wordType")).toString();
    const bool hidden = data.value(QStringLiteral("hidden"), false).toBool();
    const QString shape = data.value(QStringLiteral("shape")).toString();
    const QString language = data.value(QStringLiteral("language")).toString();
    const bool mathMode = data.value(QStringLiteral("mathMode"), false).toBool();
    const int rowSpan = qMax(1, data.value(QStringLiteral("rowSpan"), 1).toInt());
    const int colSpan = qMax(1, data.value(QStringLiteral("columnSpan"), 1).toInt());

    QJsonArray actArr;
    for (const auto& a : actions) actArr.append(a);

    // Atomic upsert + optional span resize in a single core call, guarded by boardId
    runAsync(QStringLiteral("screens.upsertButton"), {
        {QStringLiteral("boardId"), boardId},
        {QStringLiteral("row"), row},
        {QStringLiteral("col"), col},
        {QStringLiteral("label"), label},
        {QStringLiteral("vocalization"), vocalization},
        {QStringLiteral("backgroundColor"), backgroundColor},
        {QStringLiteral("borderColor"), borderColor},
        {QStringLiteral("linkedBoardId"), linkedBoardId},
        {QStringLiteral("imageUrl"), imageUrl},
        {QStringLiteral("clearImage"), clearImage},
        {QStringLiteral("actions"), actArr},
        {QStringLiteral("wordType"), wordType},
        {QStringLiteral("applyAppearance"), true},
        {QStringLiteral("hidden"), hidden},
        {QStringLiteral("shape"), shape},
        {QStringLiteral("language"), language},
        {QStringLiteral("mathMode"), mathMode},
        {QStringLiteral("rowSpan"), rowSpan},
        {QStringLiteral("columnSpan"), colSpan}
    }, [this, boardId](const CoreReply& r) {
        if (r.ok) {
            applyBoardSnapshotIfCurrent(r.data.toObject(), boardId);
        }
    });
}

bool WingmateController::canShrinkPageWithoutDataLoss(int newRows, int newCols) const {
    const QVariantList cells = m_activeBoardSnapshot.value(QStringLiteral("cells")).toList();
    const QVariantList fields = m_activeBoardSnapshot.value(QStringLiteral("fieldItems")).toList();
    for (const auto& v : cells) {
        const QVariantMap c = v.toMap();
        const int r = c.value(QStringLiteral("row"), 0).toInt();
        const int col = c.value(QStringLiteral("col"), 0).toInt();
        int rSpan = 1;
        int cSpan = 1;
        for (const auto& fv : fields) {
            const QVariantMap fm = fv.toMap();
            if (fm.value(QStringLiteral("row"), -1).toInt() == r && fm.value(QStringLiteral("column"), -1).toInt() == col) {
                rSpan = qMax(1, fm.value(QStringLiteral("rowSpan"), 1).toInt());
                cSpan = qMax(1, fm.value(QStringLiteral("columnSpan"), 1).toInt());
                break;
            }
        }
        if (r + rSpan > newRows || col + cSpan > newCols) {
            return false;
        }
    }
    return true;
}

void WingmateController::activateScreenButton(const QVariantMap& cell, int start, int end) {
    if (cell.isEmpty() || cell.value(QStringLiteral("hidden")).toBool()) return;
    const QVariantList effects = cell.value(QStringLiteral("effects")).toList();
    const int index = cell.value(QStringLiteral("predictionIndex"), -1).toInt();
    const QString word = m_predictions.value(QStringLiteral("words")).toList().value(index).toString();
    if (index >= 0 && word.trimmed().isEmpty()) return;

    std::shared_ptr<MessageSpeech> speech;
    for (const auto& value : effects) {
        auto edit = QJsonObject::fromVariantMap(value.toMap());
        const QString kind = edit.value(QStringLiteral("kind")).toString();
        if (kind == QLatin1String("speak")) queueMessageSpeech(speech);
        else if (kind == QLatin1String("pause")) pauseSpeech();
        else if (kind == QLatin1String("resume")) resumeSpeech();
        else if (kind == QLatin1String("stop")) {
            stopSpeech();
            speech.reset();
        } else if (kind == QLatin1String("home")) navigateHomeBoard();
        else if (kind == QLatin1String("typing")) emit typingWorkspaceRequested();
        else if (kind == QLatin1String("unsupported")) showBanner(i18n("This Button action is unsupported."));
        else if (kind == QLatin1String("clear") || kind == QLatin1String("swap")) {
            invalidatePredictions();
            if (kind == QLatin1String("clear")) clearMessage();
            else holdOrSwapMessage();
            start = end = 0;
        } else {
            edit.insert(QStringLiteral("start"), start);
            edit.insert(QStringLiteral("end"), end);
            edit.insert(QStringLiteral("word"), word);
            edit.insert(QStringLiteral("language"), QJsonValue::fromVariant(cell.value(QStringLiteral("language"))));
            edit.insert(QStringLiteral("mathMode"), cell.value(QStringLiteral("mathMode")).toBool());
            applyButtonEdit(edit);
            if (kind != QLatin1String("language")) start = end = 0;
        }
    }
    if (!effects.isEmpty()) return;

    const QString linked = cell.value(QStringLiteral("linkedBoardId")).toString();
    if (!linked.isEmpty()) {
        navigateToBoard(linked, true);
        return;
    }

    const QString label = cell.value(QStringLiteral("label")).toString();
    const QString voc = cell.value(QStringLiteral("vocalization")).toString();
    const QString spoken = voc.isEmpty() ? label : voc;
    const QVariantMap snapSettings = m_activeBoardSnapshot.value(QStringLiteral("settings")).toMap();
    const QString behavior = snapSettings.value(QStringLiteral("activationBehavior"), QStringLiteral("SpeakAndAdd")).toString();
    // Respect per-Screen speechPolicy if set, otherwise inherit global speechPolicy
    const QString screenSpeechPolicy = snapSettings.value(QStringLiteral("speechPolicy")).toString();
    const QString speechPolicy = screenSpeechPolicy.isEmpty()
        ? m_settings.value(QStringLiteral("speechPolicy"), QStringLiteral("Immediate")).toString()
        : screenSpeechPolicy;

    const bool shouldAdd = (behavior == QLatin1String("SpeakAndAdd") || behavior == QLatin1String("AddOnly"));
    const bool immediateAllowed = (speechPolicy != QLatin1String("SentenceOnly"));
    const bool shouldSpeak = (behavior == QLatin1String("SpeakOnly")) || (behavior == QLatin1String("SpeakAndAdd") && immediateAllowed);

    if (shouldAdd && !label.isEmpty()) {
        appendScreenPart(
            label,
            m_activeScreenId,
            m_activeBoardId,
            cell.value(QStringLiteral("buttonId")).toString(),
            false,
            cell.value(QStringLiteral("language")).toString(),
            cell.value(QStringLiteral("mathMode"), false).toBool()
        );
    }
    if (shouldSpeak && !spoken.isEmpty()) {
        speakDirectText(spoken, behavior == QLatin1String("SpeakOnly"), {}, cell.value(QStringLiteral("language")).toString());
    }

    // Honor per-Screen / per-Page returnBehavior after selection
    const QString returnBehavior = snapSettings.value(QStringLiteral("returnBehavior"), QStringLiteral("Stay")).toString();
    if (returnBehavior == QLatin1String("ReturnToRoot") || returnBehavior == QLatin1String("ReturnToHome") || returnBehavior == QLatin1String("Home")) {
        navigateHomeBoard();
    } else if (returnBehavior == QLatin1String("ReturnToPrevious") || returnBehavior == QLatin1String("ReturnOneLevel") || returnBehavior == QLatin1String("Back")) {
        navigateBackBoard();
    }
}

void WingmateController::setStartPage(const QString& screenId, const QString& boardId) {
    runAsync(QStringLiteral("screens.setStartPage"), {{QStringLiteral("boardSetId"), screenId}, {QStringLiteral("boardId"), boardId}}, [this](const CoreReply& r) {
        if (r.ok) applyScreens(r.data);
    });
}

void WingmateController::deletePage(const QString& screenId, const QString& boardId) {
    runAsync(QStringLiteral("screens.deletePage"), {{QStringLiteral("boardSetId"), screenId}, {QStringLiteral("boardId"), boardId}}, [this, screenId](const CoreReply& r) {
        if (r.ok) {
            applyScreens(r.data);
            if (m_activeScreenId == screenId) {
                openScreen(screenId);
            }
        }
    });
}

void WingmateController::upsertButton(const QString& boardId, int row, int col, const QString& label, const QString& vocalization, const QString& backgroundColor, const QString& borderColor, const QString& linkedBoardId, const QString& imageUrl, bool clearImage, const QStringList& actions, const QString& wordType, bool hidden, const QString& shape) {
    QJsonArray actArr;
    for (const auto& a : actions) actArr.append(a);
    runAsync(QStringLiteral("screens.upsertButton"), {
        {QStringLiteral("boardId"), boardId},
        {QStringLiteral("row"), row},
        {QStringLiteral("col"), col},
        {QStringLiteral("label"), label},
        {QStringLiteral("vocalization"), vocalization},
        {QStringLiteral("backgroundColor"), backgroundColor},
        {QStringLiteral("borderColor"), borderColor},
        {QStringLiteral("linkedBoardId"), linkedBoardId},
        {QStringLiteral("imageUrl"), imageUrl},
        {QStringLiteral("clearImage"), clearImage},
        {QStringLiteral("actions"), actArr},
        {QStringLiteral("wordType"), wordType},
        {QStringLiteral("applyAppearance"), true},
        {QStringLiteral("hidden"), hidden},
        {QStringLiteral("shape"), shape}
    }, [this, boardId](const CoreReply& r) {
        if (r.ok) applyBoardSnapshotIfCurrent(r.data.toObject(), boardId);
    });
}

void WingmateController::clearButton(const QString& boardId, int row, int col) {
    runAsync(QStringLiteral("screens.clearButton"), {
        {QStringLiteral("boardId"), boardId},
        {QStringLiteral("row"), row},
        {QStringLiteral("col"), col}
    }, [this, boardId](const CoreReply& r) {
        if (r.ok) applyBoardSnapshotIfCurrent(r.data.toObject(), boardId);
    });
}

void WingmateController::moveCell(const QString& boardId, int fromRow, int fromCol, int toRow, int toCol) {
    runAsync(QStringLiteral("screens.moveCell"), {
        {QStringLiteral("boardId"), boardId},
        {QStringLiteral("fromRow"), fromRow},
        {QStringLiteral("fromCol"), fromCol},
        {QStringLiteral("toRow"), toRow},
        {QStringLiteral("toCol"), toCol}
    }, [this, boardId](const CoreReply& r) {
        if (r.ok) {
            applyBoardSnapshotIfCurrent(r.data.toObject().value(QStringLiteral("snapshot")).toObject(), boardId);
        }
    });
}

void WingmateController::resizeCell(const QString& boardId, int row, int col, int rowSpan, int columnSpan) {
    runAsync(QStringLiteral("screens.resizeCell"), {
        {QStringLiteral("boardId"), boardId},
        {QStringLiteral("row"), row},
        {QStringLiteral("col"), col},
        {QStringLiteral("rowSpan"), rowSpan},
        {QStringLiteral("columnSpan"), columnSpan}
    }, [this, boardId](const CoreReply& r) {
        if (r.ok) applyBoardSnapshotIfCurrent(r.data.toObject(), boardId);
    });
}

void WingmateController::toggleButtonHidden(const QString& screenId, const QString& boardId, const QString& buttonId) {
    runAsync(QStringLiteral("screens.toggleButtonHidden"), {
        {QStringLiteral("boardSetId"), screenId},
        {QStringLiteral("boardId"), boardId},
        {QStringLiteral("buttonId"), buttonId}
    }, [this, boardId](const CoreReply& r) {
        if (r.ok) applyBoardSnapshotIfCurrent(r.data.toObject(), boardId);
    });
}

void WingmateController::runWordFinder(const QString& screenId, const QString& query, bool includeHidden) {
    if (query.trimmed().isEmpty()) {
        m_wordFinderResults.clear();
        emit wordFinderResultsChanged();
        return;
    }
    runAsync(QStringLiteral("screens.wordFinder"), {
        {QStringLiteral("boardSetId"), screenId},
        {QStringLiteral("query"), query},
        {QStringLiteral("currentBoardId"), m_activeBoardId},
        {QStringLiteral("includeHidden"), includeHidden}
    }, [this](const CoreReply& r) {
        if (r.ok) {
            m_wordFinderResults = r.data.toArray().toVariantList();
            emit wordFinderResultsChanged();
        }
    });
}

void WingmateController::importScreenFile(const QString& path) {
    const QString localPath = stripFileUrl(path);
    runAsync(QStringLiteral("screens.importFile"), {{QStringLiteral("path"), localPath}}, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject obj = r.data.toObject();
            applyScreens(obj.value(QStringLiteral("screens")));
            const QJsonObject bs = obj.value(QStringLiteral("boardSet")).toObject();
            showBanner(i18n("Imported Screen: %1", bs.value(QStringLiteral("name")).toString()));
            emit screenCreated(bs.value(QStringLiteral("id")).toString(), bs.value(QStringLiteral("rootBoardId")).toString());
        }
    }, true, Pool::Network);
}

void WingmateController::exportScreenObz(const QString& screenId, const QString& path) {
    const QString localPath = stripFileUrl(path);
    runAsync(QStringLiteral("screens.exportObz"), {{QStringLiteral("boardSetId"), screenId}, {QStringLiteral("path"), localPath}}, [this, localPath](const CoreReply& r) {
        if (r.ok) showBanner(i18n("Exported OBZ package to %1", localPath));
    }, true, Pool::Network);
}

void WingmateController::exportScreenGridset(const QString& screenId, const QString& path) {
    const QString localPath = stripFileUrl(path);
    runAsync(QStringLiteral("screens.exportGridset"), {{QStringLiteral("boardSetId"), screenId}, {QStringLiteral("path"), localPath}}, [this, localPath](const CoreReply& r) {
        if (r.ok) showBanner(i18n("Exported Gridset package to %1", localPath));
    }, true, Pool::Network);
}

void WingmateController::exportScreenPdf(const QString& screenId, const QString& screenName, const QString& path) {
    const QString localPath = stripFileUrl(path);
    runAsync(QStringLiteral("screens.printPages"), {{QStringLiteral("boardSetId"), screenId}}, [this, screenName, localPath](const CoreReply& r) {
        if (!r.ok) return;
        const QJsonArray pages = r.data.toArray();
        setBusy(true);
        // Render PDF off the GUI thread so large multi-page boards never stall the interface
        m_networkPool.start(new LambdaTask([this, screenName, pages, localPath]() {
            const bool ok = PdfExporter::exportScreenToPdf(screenName, pages, localPath);
            QMetaObject::invokeMethod(this, [this, ok, localPath]() {
                setBusy(false);
                if (ok) {
                    showBanner(i18n("Exported printable PDF to %1", localPath));
                } else {
                    showBanner(i18n("Could not write PDF file."), true);
                }
            }, Qt::QueuedConnection);
        }));
    }, true);
}

void WingmateController::previewSpeechImport(const QString& name, const QString& text, int paragraphsPerPage) {
    runAsync(QStringLiteral("screens.previewSpeech"), {
        {QStringLiteral("name"), name},
        {QStringLiteral("text"), text},
        {QStringLiteral("paragraphsPerPage"), paragraphsPerPage}
    }, [this](const CoreReply& r) {
        if (r.ok) {
            m_speechImportPreview = r.data.toArray().toVariantList();
            emit speechImportPreviewChanged();
        }
    });
}

void WingmateController::commitSpeechImport(const QString& name, const QString& text, int paragraphsPerPage) {
    runAsync(QStringLiteral("screens.importSpeech"), {
        {QStringLiteral("name"), name},
        {QStringLiteral("text"), text},
        {QStringLiteral("paragraphsPerPage"), paragraphsPerPage}
    }, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject obj = r.data.toObject();
            applyScreens(obj.value(QStringLiteral("screens")));
            const QJsonObject bs = obj.value(QStringLiteral("boardSet")).toObject();
            showBanner(i18n("Created speech Screen: %1", bs.value(QStringLiteral("name")).toString()));
            emit screenCreated(bs.value(QStringLiteral("id")).toString(), bs.value(QStringLiteral("rootBoardId")).toString());
        }
    }, true, Pool::Network);
}

void WingmateController::loadStarterCatalog() {
    runAsync(QStringLiteral("screens.starterCatalog"), {}, [this](const CoreReply& r) {
        if (r.ok) {
            m_starterCatalog = r.data.toArray().toVariantList();
            emit starterCatalogChanged();
        }
    });
}

void WingmateController::previewStarterScreen(int cells, const QString& languageCode) {
    const quint64 gen = ++m_starterPreviewGen;
    runAsync(QStringLiteral("screens.starterPreview"), {
        {QStringLiteral("cells"), cells},
        {QStringLiteral("languageCode"), languageCode}
    }, [this, gen](const CoreReply& r) {
        if (gen != m_starterPreviewGen) return;
        if (r.ok) {
            m_starterPreview = r.data.toObject().toVariantMap();
            emit starterPreviewChanged();
        }
    }, true, Pool::Network);
}

void WingmateController::installStarterScreen(int cells, const QString& languageCode) {
    runAsync(QStringLiteral("screens.starterInstall"), {
        {QStringLiteral("cells"), cells},
        {QStringLiteral("languageCode"), languageCode}
    }, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject obj = r.data.toObject();
            applyScreens(obj.value(QStringLiteral("screens")));
            const QJsonObject bs = obj.value(QStringLiteral("boardSet")).toObject();
            showBanner(i18n("Installed starter Screen: %1", bs.value(QStringLiteral("name")).toString()));
            emit screenCreated(bs.value(QStringLiteral("id")).toString(), bs.value(QStringLiteral("rootBoardId")).toString());
            emit starterInstallFinished(true, {});
        } else {
            emit starterInstallFinished(false, localizeCoreError(r.errorKind, r.errorMessage));
        }
    }, true, Pool::Network);
}

// --- Speech & Voices ---
void WingmateController::setTtsEngine(const QString& engine) {
    runAsync(QStringLiteral("speech.setEngine"), {{QStringLiteral("engine"), engine}}, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject o = r.data.toObject();
            m_settings = o.value(QStringLiteral("settings")).toObject().toVariantMap();
            m_voices = o.value(QStringLiteral("voices")).toArray().toVariantList();
            m_selectedVoice = o.value(QStringLiteral("selectedVoice")).toObject().toVariantMap();
            m_speechConfigs = o.value(QStringLiteral("speechConfigs")).toObject().toVariantMap();
            emit settingsChanged();
            emit voicesChanged();
            emit speechConfigsChanged();
        }
    });
}

void WingmateController::selectVoice(const QVariantMap& voiceMap) {
    runAsync(QStringLiteral("speech.selectVoice"), {{QStringLiteral("voice"), QJsonObject::fromVariantMap(voiceMap)}}, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject o = r.data.toObject();
            m_selectedVoice = o.value(QStringLiteral("selectedVoice")).toObject().toVariantMap();
            m_settings = o.value(QStringLiteral("settings")).toObject().toVariantMap();
            emit voicesChanged();
            emit settingsChanged();
        }
    });
}

void WingmateController::refreshVoices() {
    runAsync(QStringLiteral("speech.refreshVoices"), {}, [this](const CoreReply& r) {
        if (r.ok) {
            m_voices = r.data.toArray().toVariantList();
            if (m_selectedVoice.isEmpty() && !m_voices.isEmpty()) {
                m_selectedVoice = m_voices.first().toMap();
            }
            emit voicesChanged();
            showBanner(i18np("Loaded 1 voice.", "Loaded %1 voices.", m_voices.size()));
        }
    }, true, Pool::Network);
}

void WingmateController::testVoice(const QString& sampleText) {
    const quint64 reqId = m_audio.nextSpeechRequestId();
    m_lastSpeechRequestId = reqId;
    QJsonObject params;
    if (!sampleText.trimmed().isEmpty()) params[QStringLiteral("text")] = sampleText;
    runAsync(QStringLiteral("speech.testVoice"), params, {}, false, Pool::Speech, reqId);
}

void WingmateController::saveAzureConfig(const QString& endpoint, const QString& key) {
    runAsync(QStringLiteral("speech.saveAzureConfig"), {
        {QStringLiteral("endpoint"), endpoint},
        {QStringLiteral("subscriptionKey"), key}
    }, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject o = r.data.toObject();
            if (o.contains(QStringLiteral("settings"))) {
                m_settings = o.value(QStringLiteral("settings")).toObject().toVariantMap();
                emit settingsChanged();
            }
            m_speechConfigs = o.value(QStringLiteral("speechConfigs")).toObject().toVariantMap();
            m_voices = o.value(QStringLiteral("voices")).toArray().toVariantList();
            m_selectedVoice = o.value(QStringLiteral("selectedVoice")).toObject().toVariantMap();
            emit speechConfigsChanged();
            emit voicesChanged();
            showBanner(i18n("Azure Speech configured."));
            emit cloudConfigSaved(QStringLiteral("azure"), true, {});
        } else {
            emit cloudConfigSaved(QStringLiteral("azure"), false, localizeCoreError(r.errorKind, r.errorMessage));
        }
    }, true, Pool::Network);
}

void WingmateController::clearAzureConfig() {
    runAsync(QStringLiteral("speech.clearAzureConfig"), {}, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject o = r.data.toObject();
            if (o.contains(QStringLiteral("settings"))) {
                m_settings = o.value(QStringLiteral("settings")).toObject().toVariantMap();
                emit settingsChanged();
            }
            if (o.contains(QStringLiteral("speechConfigs"))) {
                m_speechConfigs = o.value(QStringLiteral("speechConfigs")).toObject().toVariantMap();
                m_voices = o.value(QStringLiteral("voices")).toArray().toVariantList();
                m_selectedVoice = o.value(QStringLiteral("selectedVoice")).toObject().toVariantMap();
                emit voicesChanged();
            } else {
                m_speechConfigs = o.toVariantMap();
            }
            emit speechConfigsChanged();
        }
    });
}

void WingmateController::saveGoogleConfig(const QString& apiKey) {
    runAsync(QStringLiteral("speech.saveGoogleConfig"), {{QStringLiteral("apiKey"), apiKey}}, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject o = r.data.toObject();
            if (o.contains(QStringLiteral("settings"))) {
                m_settings = o.value(QStringLiteral("settings")).toObject().toVariantMap();
                emit settingsChanged();
            }
            m_speechConfigs = o.value(QStringLiteral("speechConfigs")).toObject().toVariantMap();
            m_voices = o.value(QStringLiteral("voices")).toArray().toVariantList();
            m_selectedVoice = o.value(QStringLiteral("selectedVoice")).toObject().toVariantMap();
            emit speechConfigsChanged();
            emit voicesChanged();
            showBanner(i18n("Google Cloud TTS configured."));
            emit cloudConfigSaved(QStringLiteral("google"), true, {});
        } else {
            emit cloudConfigSaved(QStringLiteral("google"), false, localizeCoreError(r.errorKind, r.errorMessage));
        }
    }, true, Pool::Network);
}

void WingmateController::clearGoogleConfig() {
    runAsync(QStringLiteral("speech.clearGoogleConfig"), {}, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject o = r.data.toObject();
            if (o.contains(QStringLiteral("settings"))) {
                m_settings = o.value(QStringLiteral("settings")).toObject().toVariantMap();
                emit settingsChanged();
            }
            if (o.contains(QStringLiteral("speechConfigs"))) {
                m_speechConfigs = o.value(QStringLiteral("speechConfigs")).toObject().toVariantMap();
                m_voices = o.value(QStringLiteral("voices")).toArray().toVariantList();
                m_selectedVoice = o.value(QStringLiteral("selectedVoice")).toObject().toVariantMap();
                emit voicesChanged();
            } else {
                m_speechConfigs = o.toVariantMap();
            }
            emit speechConfigsChanged();
        }
    });
}

void WingmateController::saveElevenLabsConfig(const QString& apiKey) {
    runAsync(QStringLiteral("speech.saveElevenLabsConfig"), {{QStringLiteral("apiKey"), apiKey}}, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject o = r.data.toObject();
            if (o.contains(QStringLiteral("settings"))) {
                m_settings = o.value(QStringLiteral("settings")).toObject().toVariantMap();
                emit settingsChanged();
            }
            m_speechConfigs = o.value(QStringLiteral("speechConfigs")).toObject().toVariantMap();
            m_voices = o.value(QStringLiteral("voices")).toArray().toVariantList();
            m_selectedVoice = o.value(QStringLiteral("selectedVoice")).toObject().toVariantMap();
            emit speechConfigsChanged();
            emit voicesChanged();
            showBanner(i18n("ElevenLabs configured."));
            loadElevenLabsUsage();
            emit cloudConfigSaved(QStringLiteral("elevenlabs"), true, {});
        } else {
            emit cloudConfigSaved(QStringLiteral("elevenlabs"), false, localizeCoreError(r.errorKind, r.errorMessage));
        }
    }, true, Pool::Network);
}

void WingmateController::clearElevenLabsConfig() {
    runAsync(QStringLiteral("speech.clearElevenLabsConfig"), {}, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject o = r.data.toObject();
            if (o.contains(QStringLiteral("settings"))) {
                m_settings = o.value(QStringLiteral("settings")).toObject().toVariantMap();
                emit settingsChanged();
            }
            if (o.contains(QStringLiteral("speechConfigs"))) {
                m_speechConfigs = o.value(QStringLiteral("speechConfigs")).toObject().toVariantMap();
                m_voices = o.value(QStringLiteral("voices")).toArray().toVariantList();
                m_selectedVoice = o.value(QStringLiteral("selectedVoice")).toObject().toVariantMap();
                emit voicesChanged();
            } else {
                m_speechConfigs = o.toVariantMap();
            }
            m_elevenLabsUsage.clear();
            emit speechConfigsChanged();
            emit elevenLabsUsageChanged();
        }
    });
}

void WingmateController::loadElevenLabsUsage() {
    runAsync(QStringLiteral("speech.elevenLabsUsage"), {}, [this](const CoreReply& r) {
        if (r.ok && r.data.isObject()) {
            m_elevenLabsUsage = r.data.toObject().toVariantMap();
            emit elevenLabsUsageChanged();
        }
    }, false, Pool::Network);
}

void WingmateController::designElevenLabsVoice(const QString& description) {
    runAsync(QStringLiteral("speech.designElevenLabsVoice"), {{QStringLiteral("description"), description}}, [this](const CoreReply& r) {
        if (r.ok) {
            m_elevenLabsPreviews = r.data.toArray().toVariantList();
            emit elevenLabsPreviewsChanged();
        }
    }, true, Pool::Network);
}

void WingmateController::saveDesignedElevenLabsVoice(const QString& name, const QString& description, const QString& previewId) {
    runAsync(QStringLiteral("speech.saveDesignedElevenLabsVoice"), {
        {QStringLiteral("name"), name},
        {QStringLiteral("description"), description},
        {QStringLiteral("previewId"), previewId}
    }, [this](const CoreReply& r) {
        if (r.ok) {
            m_voices = r.data.toArray().toVariantList();
            emit voicesChanged();
            showBanner(i18n("Saved new ElevenLabs voice."));
        }
    }, true, Pool::Network);
}

void WingmateController::playLocalAudioFile(const QString& path) {
    const quint64 reqId = m_audio.nextSpeechRequestId();
    m_lastSpeechRequestId = reqId;
    m_speechPool.start(new LambdaTask([this, path, reqId]() {
        m_audio.setThreadSpeechRequestId(reqId);
        m_audio.playAudioFile(path);
        m_audio.setThreadSpeechRequestId(0);
    }));
}

void WingmateController::addPronunciation(const QString& word, const QString& phoneme, const QString& alphabet) {
    runAsync(QStringLiteral("pronunciation.add"), {
        {QStringLiteral("word"), word},
        {QStringLiteral("phoneme"), phoneme},
        {QStringLiteral("alphabet"), alphabet}
    }, [this](const CoreReply& r) {
        if (r.ok) {
            m_pronunciations = r.data.toArray().toVariantList();
            emit pronunciationsChanged();
        }
    });
}

void WingmateController::deletePronunciation(const QString& word) {
    runAsync(QStringLiteral("pronunciation.delete"), {{QStringLiteral("word"), word}}, [this](const CoreReply& r) {
        if (r.ok) {
            m_pronunciations = r.data.toArray().toVariantList();
            emit pronunciationsChanged();
        }
    });
}

void WingmateController::setCallAudioEnabled(bool enabled) {
    if (m_callAudioBusy) return;
    m_callAudioBusy = true;
    emit callAudioChanged();
    setBusy(true);
    m_callAudioPool.start(new LambdaTask([this, enabled]() {
        const bool ok = m_audio.setCallAudioEnabled(enabled);
        const QString status = m_audio.callAudioStatus();
        QMetaObject::invokeMethod(this, [this, ok, enabled, status]() {
            m_callAudioBusy = false;
            emit callAudioChanged();
            setBusy(false);
            if (!ok && enabled) {
                showBanner(status, true);
            } else if (enabled) {
                showBanner(status);
            }
        }, Qt::QueuedConnection);
    }));
}

void WingmateController::setCallMixRealMic(bool enabled) {
    if (m_callAudioBusy) return;
    m_callAudioBusy = true;
    emit callAudioChanged();
    m_callAudioPool.start(new LambdaTask([this, enabled]() {
        m_audio.setCallMixRealMic(enabled);
        QMetaObject::invokeMethod(this, [this]() {
            m_callAudioBusy = false;
            emit callAudioChanged();
        }, Qt::QueuedConnection);
    }));
}

void WingmateController::setCallRealMicSource(const QString& sourceName) {
    if (m_callAudioBusy) return;
    m_callAudioBusy = true;
    emit callAudioChanged();
    m_callAudioPool.start(new LambdaTask([this, sourceName]() {
        m_audio.setCallRealMicSource(sourceName);
        QMetaObject::invokeMethod(this, [this]() {
            m_callAudioBusy = false;
            emit callAudioChanged();
        }, Qt::QueuedConnection);
    }));
}

void WingmateController::refreshMicrophones() {
    m_callAudioPool.start(new LambdaTask([this]() {
        QVariantList mics = m_audio.discoverRealMicrophones();
        QVariantList out;
        out.append(QVariantMap{
            {QStringLiteral("name"), QString{}},
            {QStringLiteral("description"), i18n("Default system microphone")}
        });
        out.append(mics);
        QMetaObject::invokeMethod(this, [this, out]() {
            m_availableMicrophones = out;
            emit availableMicrophonesChanged();
        }, Qt::QueuedConnection);
    }));
}

// --- Symbols ---
// Decode off the UI thread and copy only pixels, leaving the source path and photo metadata behind.
static QString photoPreview(const QUrl& file) {
    if (!file.isLocalFile() || !file.host().isEmpty()) return {};
    const QFileInfo info(file.toLocalFile());
    if (!info.isFile() || info.size() > 32 * 1024 * 1024) return {};
    QImageReader reader(info.absoluteFilePath());
    reader.setDecideFormatFromContent(true);
    reader.setAutoTransform(true);
    const auto format = reader.format();
    if (format != "jpeg" && format != "png" && format != "webp") return {};
    const QSize size = reader.size();
    if (size.isEmpty() || qint64(size.width()) * size.height() > 64000000) return {};
    if (size.width() > 512 || size.height() > 512)
        reader.setScaledSize(size.scaled(512, 512, Qt::KeepAspectRatio));
    const QImage decoded = reader.read();
    if (decoded.isNull()) return {};

    QImage pixels(decoded.size(), QImage::Format_ARGB32);
    pixels.fill(Qt::transparent);
    QPainter(&pixels).drawImage(0, 0, decoded);
    QBuffer png;
    if (!png.open(QIODevice::WriteOnly) || !pixels.save(&png, "PNG")) return {};
    return QStringLiteral("data:image/png;base64,") + QString::fromLatin1(png.data().toBase64());
}

quint64 WingmateController::preparePhoto(const QUrl& file) {
    const auto id = ++m_photoRequestId;
    m_networkPool.start([this, id, file] {
        const QString preview = photoPreview(file);
        QMetaObject::invokeMethod(this, [this, id, preview] {
            emit photoPrepared(id, preview);
        }, Qt::QueuedConnection);
    });
    return id;
}

void WingmateController::clearSymbolResults() {
    ++m_symbolSearchGen;
    m_symbolSearchBusy = false;
    emit symbolSearchBusyChanged();
    m_symbolResults.clear();
    m_symbolSearchStatus.clear();
    emit symbolResultsChanged();
}

void WingmateController::cacheSymbolImage(const QString& url) {
    const QString trimmed = url.trimmed();
    if (!trimmed.startsWith(QStringLiteral("https://"))) {
        emit symbolImageCached(trimmed, trimmed);
        return;
    }
    runAsync(QStringLiteral("symbols.cacheImage"), {{QStringLiteral("url"), trimmed}}, [this, trimmed](const CoreReply& r) {
        const QString resolved = r.ok ? r.data.toObject().value(QStringLiteral("localUrl")).toString(trimmed) : trimmed;
        emit symbolImageCached(trimmed, resolved);
    }, false, Pool::Network);
}

void WingmateController::searchSymbols(const QString& query, const QString& symbolPackage) {
    if (query.trimmed().isEmpty()) {
        clearSymbolResults();
        return;
    }
    const quint64 gen = ++m_symbolSearchGen;
    m_symbolSearchBusy = true;
    emit symbolSearchBusyChanged();
    runAsync(QStringLiteral("symbols.search"), {
        {QStringLiteral("query"), query},
        {QStringLiteral("package"), symbolPackage}
    }, [this, gen](const CoreReply& r) {
        if (gen != m_symbolSearchGen) return;
        m_symbolSearchBusy = false;
        emit symbolSearchBusyChanged();
        if (r.ok) {
            const QJsonObject o = r.data.toObject();
            m_symbolSearchStatus = o.value(QStringLiteral("status")).toString();
            m_symbolResults = o.value(QStringLiteral("symbols")).toArray().toVariantList();
            emit symbolResultsChanged();
        } else {
            m_symbolResults.clear();
            m_symbolSearchStatus = QStringLiteral("error");
            emit symbolResultsChanged();
        }
    }, false, Pool::Network);
}

// --- Settings, Editing Access, Backup & Desktop Integration ---
void WingmateController::updateSettings(const QVariantMap& patch) {
    runAsync(QStringLiteral("settings.update"), QJsonObject::fromVariantMap(patch), [this](const CoreReply& r) {
        if (r.ok) {
            m_settings = r.data.toObject().toVariantMap();
            emit settingsChanged();
            runAsync(QStringLiteral("typing.state"), {}, [this](const CoreReply& tr) {
                if (tr.ok) applyTyping(tr.data);
            });
            // Reload active Screen page immediately so boardShowMessageBar / boardShowSpeakButton / labels update live
            if (!m_activeBoardId.isEmpty()) {
                navigateToBoard(m_activeBoardId, false);
            }
        }
    });
}

void WingmateController::setKRunnerIncludeHistory(bool enabled) {
    runAsync(QStringLiteral("krunner.setIncludeHistory"), {{QStringLiteral("enabled"), enabled}}, [this](const CoreReply& r) {
        if (r.ok) {
            m_krunnerIncludeHistory = r.data.toBool(false);
            emit krunnerIncludeHistoryChanged();
        }
    });
}

void WingmateController::setHideToTrayOnClose(bool enabled) {
    runAsync(QStringLiteral("desktop.setHideToTrayOnClose"), {{QStringLiteral("enabled"), enabled}}, [this](const CoreReply& r) {
        if (r.ok) {
            m_hideToTrayOnClose = r.data.toBool(false);
            emit hideToTrayOnCloseChanged();
        }
    });
}

void WingmateController::setAuditoryScanningEnabled(bool enabled) {
    runAsync(QStringLiteral("desktop.setAuditoryScanningEnabled"), {{QStringLiteral("enabled"), enabled}}, [this](const CoreReply& r) {
        if (r.ok) {
            m_auditoryScanningEnabled = r.data.toBool(false);
            emit auditoryScanningEnabledChanged();
        }
    });
}

void WingmateController::setDbusExternalControlEnabled(bool enabled) {
    runAsync(QStringLiteral("desktop.setDbusExternalControlEnabled"), {{QStringLiteral("enabled"), enabled}}, [this](const CoreReply& r) {
        if (r.ok) {
            m_dbusExternalControlEnabled = r.data.toBool(true);
            emit dbusExternalControlEnabledChanged();
        }
    });
}

void WingmateController::refreshEditingAccess() {
    runAsync(QStringLiteral("editingAccess.status"), {}, [this](const CoreReply& r) {
        if (r.ok) applyEditingAccess(r.data.toObject());
    });
}

void WingmateController::setEditingPin(const QString& code) {
    // Run PBKDF2 off Pool::Core so 120k iterations never stall AAC typing
    runAsync(QStringLiteral("editingAccess.setCode"), {{QStringLiteral("code"), code}}, [this](const CoreReply& r) {
        if (r.ok) {
            applyEditingAccess(r.data.toObject());
            showBanner(i18n("Editing access PIN saved."));
        }
    }, true, Pool::Network);
}

void WingmateController::unlockEditing(const QString& code) {
    runAsync(QStringLiteral("editingAccess.unlock"), {{QStringLiteral("code"), code}}, [this](const CoreReply& r) {
        if (r.ok) {
            const QJsonObject o = r.data.toObject();
            applyEditingAccess(o.value(QStringLiteral("state")).toObject());
            const bool unlocked = o.value(QStringLiteral("unlocked")).toBool();
            if (unlocked) {
                emit editingUnlockResult(true, {});
            } else {
                const QString msg = i18n("Incorrect editing access PIN.");
                emit editingUnlockResult(false, msg);
            }
        } else {
            emit editingUnlockResult(false, localizeCoreError(r.errorKind, r.errorMessage));
        }
    }, false, Pool::Network);
}

void WingmateController::lockEditing() {
    runAsync(QStringLiteral("editingAccess.lock"), {}, [this](const CoreReply& r) {
        if (r.ok) applyEditingAccess(r.data.toObject());
    });
}

void WingmateController::clearEditingPin(const QString& code) {
    runAsync(QStringLiteral("editingAccess.clear"), {{QStringLiteral("code"), code}}, [this](const CoreReply& r) {
        if (r.ok) {
            applyEditingAccess(r.data.toObject());
            showBanner(i18n("Editing access PIN removed."));
        }
    }, false, Pool::Network);
}

void WingmateController::exportBackup(const QString& path) {
    const QString localPath = stripFileUrl(path);
    runAsync(QStringLiteral("backup.exportToFile"), {{QStringLiteral("path"), localPath}}, [this, localPath](const CoreReply& r) {
        if (r.ok) showBanner(i18n("Complete backup saved to %1", localPath));
        emit backupExportFinished(r.ok, localPath);
    }, true, Pool::Network);
}

void WingmateController::restoreBackup(const QString& path) {
    const QString localPath = stripFileUrl(path);
    runAsync(QStringLiteral("backup.restoreFromFile"), {{QStringLiteral("path"), localPath}}, [this](const CoreReply& r) {
        if (r.ok) {
            applyBootstrap(r.data.toObject());
            showBanner(i18n("Backup restored safely."));
        }
    }, true, Pool::Network);
}

void WingmateController::installDesktopIntegration() {
    QString err;
    const QString exe = QCoreApplication::applicationFilePath();
    if (DesktopIntegration::installAll(exe, &err)) {
        m_krunnerInstalled = DesktopIntegration::isKRunnerInstalled();
        emit desktopIntegrationChanged();
        showBanner(i18n("KDE KRunner plugin, D-Bus service, and app launcher installed. Press Alt+Space and type 'say hello'."));
    } else {
        showBanner(err.isEmpty() ? i18n("Failed to install KDE integration.") : err, true);
    }
}

void WingmateController::uninstallDesktopIntegration() {
    DesktopIntegration::uninstallAll();
    m_krunnerInstalled = DesktopIntegration::isKRunnerInstalled();
    emit desktopIntegrationChanged();
    showBanner(i18n("Removed local KDE KRunner plugin and D-Bus service."));
}
