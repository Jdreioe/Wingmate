#include <KLocalizedQmlContext>
#include <KLocalizedString>
#include <QtTest/QtTest>
#include <QDir>
#include <algorithm>
#include <QElapsedTimer>
#include <functional>
#include <QFileInfo>
#include <QProcess>
#include <QGuiApplication>
#include <QStyleHints>
#include <QKeyEvent>
#include <QQmlApplicationEngine>
#include <QQmlComponent>
#include <QQmlContext>
#include <QQuickItem>
#include <QQuickWindow>
#include <QScopeGuard>
#include <QSettings>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QWindow>
#include <functional>
#include <memory>
#include <vector>

#include "AudioSpeechEngine.h"
#include "AudioExport.h"
#include "CoreBridge.h"
#include "GazeControl.h"
#include "KRunnerAdaptor.h"
#include "PdfExporter.h"
#include "PersonalRecorder.h"
#include <QScopeGuard>
#include "WingmateController.h"

// Real child processes with synthetic devices and a deliberately long-running player.
struct PreviewDevices {
    QTemporaryDir tmp;
    const QByteArray oldPath = qgetenv("PATH");
    const QByteArray devices = R"([
            {"name":"local","description":"Local","properties":{"device.api":"alsa","object.serial":"11"}},
            {"name":"phones","description":"Phones","properties":{"device.api":"bluez5","object.serial":"22"}},
            {"name":"shared","ports":[{},{}],"properties":{"device.api":"alsa","object.serial":"33"}},
            {"name":"wingmate_call_sink","properties":{"device.api":"alsa","object.serial":"44"}}
        ])";

    PreviewDevices() {
        QVERIFY(tmp.isValid());
        qputenv("PATH", tmp.path().toUtf8() + ":" + oldPath);
        write("pactl", R"sh(#!/bin/sh
cd "$(dirname "$0")" || exit 1
if [ "$1" = subscribe ]; then exec tail -n0 -s .05 -F events; fi
cat sinks
)sh");
        write("events", "");
        write("espeak-ng", "#!/bin/sh\nexec cat\n");
        write("pw-play", R"sh(#!/bin/sh
cd "$(dirname "$0")" || exit 1
echo $$ > pid
echo "$@" >> played
cat >> played
exec sleep 10
)sh");
        write("sinks", devices);
    }
    ~PreviewDevices() { qputenv("PATH", oldPath); }

    void write(const QString& name, const QByteArray& data) {
        QFile f(tmp.filePath(name));
        QVERIFY(f.open(QIODevice::WriteOnly));
        QCOMPARE(f.write(data), data.size());
        QVERIFY(f.setPermissions(QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner));
    }

    QByteArray played() const {
        QFile f(tmp.filePath("played"));
        return f.open(QIODevice::ReadOnly) ? f.readAll() : QByteArray{};
    }
};

class WingmateKdeTest : public QObject {
    Q_OBJECT

    /** Composes a synthetic two-part Message so Delete Last is observable. */
    static void composeTwoPartMessage(WingmateController& controller) {
        controller.appendScreenPart(QStringLiteral("I want"), QStringLiteral("screen"), QStringLiteral("page"), QStringLiteral("b1"));
        QTRY_COMPARE(messagePartCount(controller), 1);
        controller.appendScreenPart(QStringLiteral("juice"), QStringLiteral("screen"), QStringLiteral("page"), QStringLiteral("b2"));
        QTRY_COMPARE(messagePartCount(controller), 2);
    }

    static int messagePartCount(const WingmateController& controller) {
        return controller.session().value(QStringLiteral("activeMessage")).toMap().value(QStringLiteral("parts")).toList().size();
    }

    /** Message bar control actions (predictions excluded) in scan order. */
    static QStringList barScanActions(const QVariantList& groups) {
        for (const QVariant& g : groups) {
            const QVariantMap group = g.toMap();
            if (group.value(QStringLiteral("key")).toString() != QLatin1String("bar")) continue;
            QStringList actions;
            for (const QVariant& item : group.value(QStringLiteral("items")).toList()) {
                const QString action = item.toMap().value(QStringLiteral("action")).toString();
                if (!action.startsWith(QLatin1String("pred:"))) actions.append(action);
            }
            return actions;
        }
        return {};
    }

    /** Visible Message bar controls in the visual item tree (Loader items are not QObject children). */
    static QList<QQuickItem*> barControlItems(QQuickItem* root) {
        QList<QQuickItem*> found;
        for (QQuickItem* child : root->childItems()) {
            if (!child->isVisible()) continue;
            if (child->objectName().startsWith(QLatin1String("messageBar."))) found.append(child);
            found.append(barControlItems(child));
        }
        return found;
    }

    /** Message bar control names, left to right, as laid out on screen. */
    static QStringList renderedBarControls(QQuickItem* bar) {
        QList<QQuickItem*> controls = barControlItems(bar);
        std::sort(controls.begin(), controls.end(), [](QQuickItem* a, QQuickItem* b) {
            return a->mapToScene(QPointF()).x() < b->mapToScene(QPointF()).x();
        });
        QStringList names;
        for (QQuickItem* item : controls) names.append(item->objectName().mid(int(qstrlen("messageBar."))));
        return names;
    }

    /** First object named [name] in the window's QObject and visual trees, including popups. */
    static QObject* findNamed(QObject* root, const QString& name) {
        QList<QObject*> queue{root};
        if (auto* win = qobject_cast<QQuickWindow*>(root)) {
            queue.append(win->contentItem());
            if (win->contentItem()->parentItem()) queue.append(win->contentItem()->parentItem());
        }
        QSet<QObject*> visited;
        while (!queue.isEmpty()) {
            QObject* obj = queue.takeFirst();
            if (!obj || visited.contains(obj)) continue;
            visited.insert(obj);
            if (obj->objectName() == name) return obj;
            for (QObject* c : obj->children()) queue.append(c);
            if (auto* item = qobject_cast<QQuickItem*>(obj)) {
                for (QQuickItem* ci : item->childItems()) queue.append(ci);
            }
        }
        return nullptr;
    }

    /** Clicks the button named [button] inside the Message bar editor row for [action]. */
    static bool clickRowButton(QObject* window, const QString& action, const QString& button) {
        QObject* row = findNamed(window, QStringLiteral("messageBarAction_") + action);
        QObject* target = row ? row->findChild<QObject*>(button) : nullptr;
        if (!target) {
            // Buttons are visual children of the row, not always QObject children.
            if (auto* rowItem = qobject_cast<QQuickItem*>(row)) {
                for (QQuickItem* child : rowItem->childItems()) {
                    if (child->objectName() == button) target = child;
                }
            }
        }
        return target && target->property("enabled").toBool() && QMetaObject::invokeMethod(target, "clicked");
    }

    static bool clickNamed(QObject* window, const QString& name) {
        QObject* target = findNamed(window, name);
        return target && target->property("enabled").toBool() && QMetaObject::invokeMethod(target, "clicked");
    }

    static void loadMainWindow(QQmlApplicationEngine& engine, WingmateController& controller, bool startHidden = false) {
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmateAboutData"), QVariantMap{});
        engine.rootContext()->setContextProperty(QStringLiteral("startHidden"), startHidden);
        engine.rootContext()->setContextProperty(QStringLiteral("hasSystemTray"), false);
        engine.load(QUrl::fromLocalFile(QFileInfo(QString::fromUtf8(__FILE__)).absolutePath() + QStringLiteral("/../qml/Main.qml")));
    }

    static QVariantMap cellData(QQuickItem* tile) {
        const auto value = tile->property("cellData");
        return value.metaType() == QMetaType::fromType<QJSValue>() ? value.value<QJSValue>().toVariant().toMap() : value.toMap();
    }

    static QQuickItem* screenTile(QQuickItem* parent, int row, int col) {
        for (auto* child : parent->childItems()) {
            const auto cell = cellData(child);
            if (!cell.isEmpty() && cell.value("row").toInt() == row && cell.value("col").toInt() == col) return child;
            if (auto* tile = screenTile(child, row, col)) return tile;
        }
        return nullptr;
    }

    // Searches the visual tree, which also holds Repeater delegates.
    static QQuickItem* namedItem(QQuickItem* parent, const QString& name) {
        for (auto* child : parent->childItems()) {
            if (child->objectName() == name) return child;
            if (auto* item = namedItem(child, name)) return item;
        }
        return nullptr;
    }

    static void clickTile(QQuickItem* tile) {
        QVERIFY(tile && tile->isVisible());
        // Kirigami exposes the next Page while its columns are still sliding.
        auto* stack = tile->window()->property("pageStack").value<QObject*>();
        QVERIFY(stack);
        auto* columns = stack->property("columnView").value<QObject*>();
        QVERIFY(columns);
        QTRY_VERIFY(!columns->property("moving").toBool());
        QTest::mouseClick(tile->window(), Qt::LeftButton, Qt::NoModifier,
                          tile->mapToScene(tile->boundingRect().center()).toPoint());
    }

    /** Maps each Screen ID to its Page IDs. */
    static QMap<QString, QStringList> screenPages(const WingmateController& controller) {
        QMap<QString, QStringList> pages;
        for (const auto& screen : controller.screens()) {
            const auto set = screen.toMap().value("boardSet").toMap();
            pages.insert(set.value("id").toString(), set.value("boardIds").toStringList());
        }
        return pages;
    }


    static QObject* findNamedAnywhere(const QString& name) {
        const QList<QWindow*> windows = QGuiApplication::topLevelWindows();
        for (QWindow* window : windows) {
            if (QObject* found = findNamed(window, name)) return found;
        }
        return nullptr;
    }

    static bool applyTiming(WingmateController& controller, int holdMs, int debounceMs) {
        controller.updateSettings({
            {QStringLiteral("holdToSelectMillis"), holdMs},
            {QStringLiteral("selectionDebounceMillis"), debounceMs},
        });
        QElapsedTimer t;
        t.start();
        while (t.elapsed() < 5000) {
            const QVariantMap s = controller.settings();
            if (s.value(QStringLiteral("holdToSelectMillis")).toInt() == holdMs
                && s.value(QStringLiteral("selectionDebounceMillis")).toInt() == debounceMs) {
                return true;
            }
            QTest::qWait(10);
        }
        return false;
    }

    // Pages from Kirigami's PagePool are not QObject children of the window, so walk the item tree.
    static QQuickItem* findItem(QQuickItem* root, const QString& objectName) {
        if (!root) return nullptr;
        if (root->objectName() == objectName) return root;
        for (QQuickItem* child : root->childItems()) {
            if (QQuickItem* found = findItem(child, objectName)) return found;
        }
        return nullptr;
    }

    // Sends a key through the controller's window filter; returns whether it was consumed.
    static bool sendAccessKey(WingmateController& controller, QWindow& window, QEvent::Type type, Qt::Key key, bool autoRepeat = false) {
        QKeyEvent event(type, key, Qt::NoModifier, QString(), autoRepeat);
        return controller.eventFilter(&window, &event);
    }

    static QString screenName(const WingmateController& controller, const QString& screenId) {
        for (const QVariant& screen : controller.screens()) {
            const QVariantMap boardSet = screen.toMap().value(QStringLiteral("boardSet")).toMap();
            if (boardSet.value(QStringLiteral("id")).toString() == screenId) {
                return boardSet.value(QStringLiteral("name")).toString();
            }
        }
        return {};
    }

    static bool listsScreen(const WingmateController& controller, const QString& screenId) {
        for (const QVariant& screen : controller.screens()) {
            const QVariantMap boardSet = screen.toMap().value(QStringLiteral("boardSet")).toMap();
            if (boardSet.value(QStringLiteral("id")).toString() == screenId) return true;
        }
        return false;
    }

private slots:
    void audioExportAllowsEditingWhileFakeSynthesisIsInFlight() {
        if (QStandardPaths::findExecutable("ffmpeg").isEmpty()) QSKIP("Requires FFmpeg");
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        const auto path = qgetenv("PATH");
        const auto restorePath = qScopeGuard([path] { qputenv("PATH", path); });
        QFile clip(tmp.filePath("fixture.wav"));
        QVERIFY(clip.open(QIODevice::WriteOnly));
        clip.write(QByteArray::fromHex("524946462401000057415645666d74201000000001000100c05d000080bb0000020010006461746100010000"));
        clip.write(QByteArray(256, 1));
        clip.close();
        QFile stub(tmp.filePath("espeak-ng"));
        QVERIFY(stub.open(QIODevice::WriteOnly));
        stub.write(
            "#!/bin/sh\n"
            "dir=$(dirname \"$0\")\n"
            "while [ \"$#\" -gt 0 ]; do\n"
            "    if [ \"$1\" = \"-w\" ]; then\n"
            "        [ \"$(cat)\" = \"Snapshot\" ] || exit 1\n"
            "        touch \"$dir/started\"\n"
            "        for i in $(seq 1 200); do\n"
            "            if [ -f \"$dir/finish\" ]; then exec cat \"$dir/fixture.wav\" > \"$2\"; fi\n"
            "            sleep 0.05\n"
            "        done\n"
            "        exit 1\n"
            "    fi\n"
            "    shift\n"
            "done\n");
        QVERIFY(stub.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        stub.close();
        qputenv("PATH", tmp.path().toUtf8() + ":" + path);
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        QSignalSpy ready(&controller, &WingmateController::audioExportReady);
        QSignalSpy saved(&controller, &WingmateController::audioSaved);
        controller.editMessageText("Snapshot");
        controller.prepareAudioExport();
        QTRY_COMPARE(ready.size(), 1);
        QVERIFY(ready.first().first().toString().isEmpty());
        controller.saveAudio(QUrl::fromLocalFile(tmp.filePath("output.wav")));
        QTRY_VERIFY(QFile::exists(tmp.filePath("started")));
        controller.editMessageText("Next");
        controller.holdOrSwapMessage();
        QTRY_COMPARE(controller.session().value("heldText").toString(), QString("Next"));
        QVERIFY(controller.exportingAudio());
        QFile finish(tmp.filePath("finish"));
        QVERIFY(finish.open(QIODevice::WriteOnly));
        QTRY_COMPARE(saved.size(), 1);
        QCOMPARE(controller.session().value("heldText").toString(), QString("Next"));
        QVERIFY(controller.typing().value("history").toList().isEmpty());
    }

    void audioExportOrdersSpeechSilenceAndRecordingAndCommitsOnlyOnSuccess() {
        if (QStandardPaths::findExecutable("ffmpeg").isEmpty()) QSKIP("Requires FFmpeg");
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        const auto output = tmp.filePath("output.wav");
        const auto recording = tmp.filePath("clip.wav");
        auto wave = [](char sample) {
            return QByteArray::fromHex("524946462401000057415645666d74201000000001000100c05d000080bb0000020010006461746100010000")
                + QByteArray(256, sample);
        };
        QFile clip(recording);
        QVERIFY(clip.open(QIODevice::WriteOnly));
        QCOMPARE(clip.write(wave(2)), 300);
        clip.close();
        const QJsonArray parts{
            QJsonObject{{"type", "speech"}, {"text", "first"}},
            QJsonObject{{"type", "pause"}, {"millis", 100}},
            QJsonObject{{"type", "recording"}, {"path", recording}},
            QJsonObject{{"type", "speech"}, {"text", "last"}}
        };
        std::atomic_bool cancelled{false};
        auto synth = [&](const QJsonObject& part) { return wave(part.value("text") == "first" ? 1 : 3); };
        using namespace AudioExport;
        QCOMPARE(save(output, parts, synth, cancelled), Result::Saved);
        QProcess decoder;
        decoder.start("ffmpeg", {"-v", "error", "-i", output, "-f", "s16le", "pipe:1"});
        QVERIFY(decoder.waitForFinished());
        QCOMPARE(decoder.exitCode(), 0);
        QCOMPARE(decoder.readAllStandardOutput(), QByteArray(256, 1) + QByteArray(4800, 0)
                 + QByteArray(256, 2) + QByteArray(256, 3));

        QFile saved(output);
        QVERIFY(saved.open(QIODevice::ReadOnly));
        const auto original = saved.readAll();
        saved.close();
        QCOMPARE(save(output, parts, [&](const QJsonObject& part) {
            if (part.value("text") == "last") cancelled = true;
            return synth(part);
        }, cancelled), Result::Cancelled);
        cancelled = false;
        QCOMPARE(save(output, parts, [](const auto&) { return QByteArray{}; }, cancelled), Result::SynthesisFailed);
        QCOMPARE(save(tmp.filePath("missing/file.wav"), parts, synth, cancelled), Result::WriteFailed);
        QVERIFY(saved.open(QIODevice::ReadOnly));
        QCOMPARE(saved.readAll(), original);
        QCOMPARE(QDir(tmp.path()).entryList(QDir::Files | QDir::Hidden).size(), 2);
    }

    void initTestCase() {
        KLocalizedString::setApplicationDomain("wingmate-kde");
    }

    void coreBridgeRoundTripAndKRunnerMatches() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        AudioSpeechEngine audio;
        CoreBridge core(tmp.path(), &audio);
        QVERIFY(core.isValid());

        // Add phrase & verify KRunner finds it alongside direct `say`
        const auto addRes = core.call(QStringLiteral("phrases.add"), {
            {QStringLiteral("text"), QStringLiteral("Can I have a coffee please?")}
        });
        QVERIFY2(addRes.ok, qPrintable(addRes.errorMessage));

        const auto sayMatches = core.call(QStringLiteral("krunner.query"), {
            {QStringLiteral("query"), QStringLiteral("say good morning")}
        });
        QVERIFY(sayMatches.ok);
        QVERIFY(!sayMatches.data.toArray().isEmpty());
        QCOMPARE(sayMatches.data.toArray().first().toObject().value(QStringLiteral("actionKind")).toString(), QStringLiteral("speak"));

        // Bare query must NOT leak Phrases/History in KRunner
        const auto bareMatches = core.call(QStringLiteral("krunner.query"), {
            {QStringLiteral("query"), QStringLiteral("coffee")}
        });
        QVERIFY(bareMatches.ok);
        QVERIFY(bareMatches.data.toArray().isEmpty());

        // Explicit `wm ` prefix finds Phrases directly (first match is the phrase, not a synthetic `speak` entry)
        const auto phraseMatches = core.call(QStringLiteral("krunner.query"), {
            {QStringLiteral("query"), QStringLiteral("wm coffee")}
        });
        QVERIFY(phraseMatches.ok);
        const QJsonArray arr = phraseMatches.data.toArray();
        QVERIFY(!arr.isEmpty());
        QCOMPARE(arr.first().toObject().value(QStringLiteral("actionKind")).toString(), QStringLiteral("phrase"));
    }

    void syncSettingsOfferOnlyConfiguredDrivesAndKeepFolderAvailable() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped() && !controller.folderSyncing());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        QVERIFY(QMetaObject::invokeMethod(engine.rootObjects().first(), "openSettingsModule",
                                          Q_ARG(QVariant, QStringLiteral("sync"))));
        QTRY_VERIFY(findNamedAnywhere(QStringLiteral("syncConnectFolder")));
        const QVariantMap drive{
            {QStringLiteral("provider"), QStringLiteral("onedrive")},
            {QStringLiteral("id"), QStringLiteral("opaque")},
            {QStringLiteral("screens"), QStringLiteral("Shapes")},
            {QStringLiteral("primary"), true},
        };
        QVERIFY(controller.setProperty("cloudDrives", QVariantList{drive}));
        QTRY_VERIFY(findNamedAnywhere(QStringLiteral("drive-onedrive")));
        QTRY_VERIFY(!findNamedAnywhere(QStringLiteral("drive-google_drive")));
        QVERIFY(controller.syncConnected());
        QVERIFY(!controller.folderConnected());
        QVERIFY(controller.setProperty("cloudDrives", QVariantList{}));
        QTRY_VERIFY(!findNamedAnywhere(QStringLiteral("drive-onedrive")));
        QVERIFY(!controller.syncConnected());
        QVERIFY(findNamedAnywhere(QStringLiteral("syncConnectFolder")));
    }

    void folderSyncWaitsForEditingAndReportsReadOnlyStorage() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        const auto parent = tmp.filePath(QStringLiteral("shared"));
        QVERIFY(QDir().mkpath(parent));
        const auto file = parent + QStringLiteral("/Wingmate/Shapes.obz");
        WingmateController controller(tmp.filePath(QStringLiteral("profile")));
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped() && !controller.folderSyncing());
        controller.connectFolder(QUrl::fromLocalFile(parent));
        QTRY_VERIFY(controller.folderConnected());
        controller.createScreen(QStringLiteral("Shapes"), 2, 2, QStringLiteral("Home"));
        QTRY_VERIFY(!controller.activeBoardId().isEmpty());
        auto* root = engine.rootObjects().first();
        auto* page = root->property("activePage").value<QObject*>();
        QVERIFY(page);
        controller.beginScreenEdit();
        QTRY_VERIFY(page->property("editMode").toBool() && !controller.changingScreenEdit());
        QTRY_VERIFY(controller.property("folderPaused").toBool());
        controller.refreshFolder();
        QVERIFY(!controller.folderSyncing());
        QVERIFY(!QFileInfo::exists(file));
        controller.finishScreenEdit(QStringLiteral("check"));
        QTRY_VERIFY(!page->property("editMode").toBool());
        QTRY_VERIFY(QFileInfo::exists(file) && !controller.folderSyncing());
        QVERIFY(QFile::setPermissions(file, QFileDevice::ReadOwner));
        if (!QFileInfo(file).isWritable()) {
            controller.refreshFolder();
            QTRY_COMPARE(controller.folderStatus(), QStringLiteral("ReadOnly"));
        }
        controller.disconnectFolder();
        QTRY_VERIFY(!controller.folderConnected());
        QCOMPARE(controller.screens().size(), 1);
    }

    void audioSpeechEngineOrdersRequestsAndRejectsMissingFiles() {
        AudioSpeechEngine audio;
        QVERIFY(!audio.playAudioFile(QStringLiteral("/nonexistent/wingmate_missing_audio.wav")));

        // After cancelling up to r2, stale requestId r1 must be ignored
        const quint64 r1 = audio.nextSpeechRequestId();
        const quint64 r2 = audio.nextSpeechRequestId();
        QVERIFY(r2 > r1);
        audio.cancelSpeechUpTo(r2);
        audio.setThreadSpeechRequestId(r1);
        audio.speakSystem(QStringLiteral("ignored stale"), QString(), QStringLiteral("en"), 1.0, 1.0);
        audio.setThreadSpeechRequestId(0);
        QVERIFY(!audio.isPlaying());
    }

    void arrivingSpeechPlaysBeforeItIsComplete() {
        // Stand-ins that pass the audio through, so nothing is decoded or heard.
        QTemporaryDir tools;
        QVERIFY(tools.isValid());
        const auto tool = [&](const char* name, const char* script) {
            QFile file(tools.filePath(QString::fromLatin1(name)));
            file.remove();
            return file.open(QIODevice::WriteOnly) && file.write(script) > 0
                && file.setPermissions(QFile::ReadOwner | QFile::ExeOwner);
        };
        QVERIFY(tool("ffmpeg", "#!/bin/sh\n[ \"$1\" = -y ] && exec cp \"$5\" \"$6\"\nexec cat\n"));
        QVERIFY(tool("pw-play", "#!/bin/sh\nexec cat > \"${0%pw-play}played\"\n"));
        const auto path = qgetenv("PATH");
        const auto restorePath = qScopeGuard([&] { qputenv("PATH", path); });
        qputenv("PATH", tools.path().toUtf8() + ":" + path);
        const auto played = [&] {
            QFile file(tools.filePath("played"));
            return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
        };

        AudioSpeechEngine audio;
        using Reply = AudioSpeechEngine::StreamReply;
        QCOMPARE(audio.streamAudio("no request"), Reply::NeedsFile);
        const auto speak = [&] { audio.setThreadSpeechRequestId(audio.nextSpeechRequestId()); };
        speak();
        QCOMPARE(audio.streamAudio("one "), Reply::Playing);
        QTRY_COMPARE(played(), QByteArray("one "));
        QCOMPARE(audio.streamAudio("two"), Reply::Playing);
        audio.endAudioStream(true);
        QTRY_VERIFY(!audio.isPlaying());
        QCOMPARE(played(), QByteArray("one two"));

        // A clip that breaks off goes silent without ending the request for the backup voice.
        QCOMPARE(audio.streamAudio("broken"), Reply::Playing);
        QTRY_COMPARE(played(), QByteArray("broken"));
        audio.endAudioStream(false);
        QTRY_VERIFY(!audio.isPlaying());
        audio.enqueuePause(5000);
        QTRY_VERIFY(audio.isPlaying());
        audio.stop();

        // When the player cannot stream, the finished clip plays from a file.
        QVERIFY(tool("pw-play", "#!/bin/sh\n[ -f \"$1\" ] || exit 1\ncat \"$1\" > \"${0%pw-play}played\"\n"));
        speak();
        QCOMPARE(audio.streamAudio("whole "), Reply::Playing);
        QTest::qWait(200);
        QCOMPARE(audio.streamAudio("clip"), Reply::Playing);
        audio.endAudioStream(true);
        QTRY_COMPARE(played(), QByteArray("whole clip"));
        QTRY_VERIFY(!audio.isPlaying());
        QVERIFY(tool("pw-play", "#!/bin/sh\nexec cat > \"${0%pw-play}played\"\n"));

        // Real ffmpeg must pass on the samples of WAV with an unknown length before the clip is complete.
        const QString ffmpeg = QStandardPaths::findExecutable("ffmpeg", QString::fromUtf8(path).split(':'));
        if (!ffmpeg.isEmpty()) {
            QVERIFY(QFile::remove(tools.filePath("ffmpeg")) && QFile::link(ffmpeg, tools.filePath("ffmpeg")));
            const auto header = QByteArray::fromHex("52494646ffffffff57415645666d7420100000000100010" "0c05d000080bb0000" "0200100064617461ffffffff");
            QCOMPARE(header.size(), 44);
            speak();
            QCOMPARE(audio.streamAudio(header + QByteArray(24000, '\1')), Reply::Playing);
            QTRY_VERIFY(played().size() > 20000 && !played().contains("RIFF"));
            audio.endAudioStream(true);
            QTRY_VERIFY(!audio.isPlaying());
            QVERIFY(qAbs(played().size() - 44100) < 500); // Half a second at the player's own rate.
            QVERIFY(QFile::remove(tools.filePath("ffmpeg")));
            QVERIFY(tool("ffmpeg", "#!/bin/sh\nexec cat\n"));
        }

        // Stop works while audio still arrives, and what comes later stays silent.
        speak();
        QCOMPARE(audio.streamAudio("stopped"), Reply::Playing);
        QTRY_COMPARE(played(), QByteArray("stopped"));
        QCOMPARE(audio.streamAudio({}), Reply::Playing);
        audio.stop();
        QCOMPARE(audio.streamAudio({}), Reply::NotWanted);
        QCOMPARE(audio.streamAudio(" late"), Reply::NotWanted);
        audio.endAudioStream(true);
        QTest::qWait(200);
        QCOMPARE(played(), QByteArray("stopped"));
        QVERIFY(!audio.isPlaying());
        audio.setThreadSpeechRequestId(0);
    }

    void selectedSystemVoiceReachesThePlayer() {
        const auto synth = QStandardPaths::findExecutable("espeak-ng");
        if (synth.isEmpty()) QSKIP("Requires espeak-ng");
        QTemporaryDir tools;
        QVERIFY(tools.isValid());
        QVERIFY(QFile::link(synth, tools.filePath("espeak-ng")));
        // Observe the private WAV without sending audio to the desktop.
        QFile player(tools.filePath("pw-play"));
        QVERIFY(player.open(QIODevice::WriteOnly));
        player.write(R"(#!/bin/sh
[ -s "$1" ] && : > "${0%pw-play}played"
)");
        player.close();
        QVERIFY(player.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        const auto path = qgetenv("PATH");
        const auto restorePath = qScopeGuard([&] { qputenv("PATH", path); });
        qputenv("PATH", tools.path().toUtf8());
        AudioSpeechEngine audio;
        for (const auto& voice : audio.discoverSystemVoices()) {
            const auto entry = voice.toObject();
            if (entry.value("language").toString() != "en-us") continue;
            QVERIFY(audio.speakSystem("test", entry.value("name").toString(), "en-us", 1, 1));
            QTRY_VERIFY(QFile::exists(tools.filePath("played")));
            return;
        }
        QSKIP("Requires the en-us voice");
    }

    void shrinkGridCheckHonorsSpannedCells() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());

        QString createdSetId;
        QString createdBoardId;
        QObject::connect(&controller, &WingmateController::screenCreated,
                         &controller, [&](const QString& sid, const QString& bid) {
            createdSetId = sid;
            createdBoardId = bid;
            controller.openScreen(sid, bid);
        });
        controller.createScreen(QStringLiteral("Span Test"), 4, 4, QStringLiteral("Home"));
        QTRY_VERIFY(!createdBoardId.isEmpty() && controller.activeBoardId() == createdBoardId);

        QVariantMap btn;
        btn[QStringLiteral("boardId")] = controller.activeBoardId();
        btn[QStringLiteral("row")] = 1;
        btn[QStringLiteral("col")] = 1;
        btn[QStringLiteral("label")] = QStringLiteral("Wide");
        btn[QStringLiteral("rowSpan")] = 2;
        btn[QStringLiteral("columnSpan")] = 2;
        controller.upsertButtonMap(btn);
        QTRY_VERIFY(!controller.activeBoardSnapshot().value(QStringLiteral("cells")).toList().isEmpty());

        // Cell occupies rows [1..2] and cols [1..2]; shrinking to 2x4 or 4x2 must report data loss!
        QVERIFY(!controller.canShrinkPageWithoutDataLoss(2, 4));
        QVERIFY(!controller.canShrinkPageWithoutDataLoss(4, 2));
        QVERIFY(controller.canShrinkPageWithoutDataLoss(3, 3));
    }

    void krunnerAdaptorExposesActionsAndMatches() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        KRunnerAdaptor adaptor(&controller);

        const auto actions = adaptor.Actions();
        QVERIFY(actions.size() >= 2);

        bool completed = false;
        KRunnerRemoteMatches matches;
        adaptor.matchAsync(QStringLiteral("say hello plasma"), [&](const KRunnerRemoteMatches& out) {
            matches = out;
            completed = true;
        });
        QTRY_VERIFY(completed);
        QVERIFY(!matches.isEmpty());
        QVERIFY(matches.first().text.contains(QStringLiteral("hello plasma")));
    }

    void speechCacheReportsSizeAndClearsOnlyGeneratedSpeech() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        const QString speechDir = tmp.filePath(QStringLiteral("cache/speech"));
        QVERIFY(QDir().mkpath(speechDir));
        QFile generated(speechDir + QStringLiteral("/azure-synthetic.mp3"));
        QVERIFY(generated.open(QIODevice::WriteOnly));
        generated.write(QByteArray(2048, 'x'));
        generated.close();
        const QString recording = tmp.filePath(QStringLiteral("media/synthetic-recording.wav"));
        QFile kept(recording);
        QVERIFY(kept.open(QIODevice::WriteOnly));
        kept.write("RIFF");
        kept.close();

        controller.refreshSpeechCache();
        QTRY_COMPARE(controller.speechCache().value(QStringLiteral("fileCount")).toInt(), 1);
        QCOMPARE(controller.speechCache().value(QStringLiteral("usedBytes")).toLongLong(), 2048);
        QCOMPARE(controller.speechCache().value(QStringLiteral("limit")).toString(), QStringLiteral("100mb"));

        controller.setSpeechCacheLimit(QStringLiteral("500mb"));
        QTRY_COMPARE(controller.speechCache().value(QStringLiteral("limit")).toString(), QStringLiteral("500mb"));

        controller.clearSpeechCache();
        QTRY_COMPARE(controller.speechCache().value(QStringLiteral("fileCount")).toInt(), 0);
        QVERIFY(controller.statusBanner().contains(QStringLiteral("Speech cache cleared")));
        QVERIFY(!controller.statusIsError());
        QVERIFY(!QFileInfo::exists(generated.fileName()));
        QVERIFY(QFileInfo::exists(recording));

        controller.clearHistory();
        QTRY_VERIFY(controller.statusBanner().contains(QStringLiteral("Spoken history cleared")));
        QVERIFY(!controller.typing().isEmpty());
    }

    void recordingDraftOnlyCommitsOnSaveAndCaptureStopsOnClose() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        controller.addPhrase(QStringLiteral("Fixture"), {}, {}, {}, {});
        const auto phrase = [&] { return controller.typing().value("phrases").toList().value(0).toMap(); };
        QTRY_VERIFY(!phrase().isEmpty());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* page = engine.rootObjects().first()->property("activePage").value<QObject*>();
        QVERIFY(page);
        auto* dialog = page->findChild<QObject*>("phraseEditor");
        QVERIFY(dialog);
        auto* editor = dialog->findChild<QObject*>("phraseRecording");
        QVERIFY(editor);
        auto* recorder = editor->findChild<PersonalRecorder*>();
        QVERIFY(recorder);
        QSignalSpy ready(recorder, &PersonalRecorder::ready);
        QSignalSpy failed(recorder, &PersonalRecorder::failed);

        // Only fixture executables are reachable. No audio server, microphone or player is used.
        const auto oldPath = qgetenv("PATH");
        const auto restore = qScopeGuard([&] { qputenv("PATH", oldPath); });
        QVERIFY(qputenv("PATH", tmp.path().toUtf8()));
        const auto fake = [&](const QString& name, const QByteArray& script) {
            QFile file(tmp.filePath(name));
            QVERIFY(file.open(QIODevice::WriteOnly | QIODevice::Truncate));
            file.write("#!/bin/sh\ncd \"${0%/*}\"\n");
            file.write(script);
            QVERIFY(file.setPermissions(QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner));
        };
        fake("pactl", "echo fixture_source");
        fake("pw-record", "printf '\\001\\000\\377\\377'; : > live; exec /bin/sleep 30");
        fake("pw-play", "if test \"$1\" = --raw; then /bin/cat >/dev/null; else test -s \"$1\" || exit 1; fi; : > previewed");
        QVERIFY(QMetaObject::invokeMethod(dialog, "openForEdit", Q_ARG(QVariant, phrase())));
        QTRY_VERIFY(dialog->property("opened").toBool());
        recorder->start();
        QTRY_VERIFY(QFile::exists(tmp.filePath("live")));
        QTRY_VERIFY(editor->property("capturing").toBool());
        recorder->stop();
        QCOMPARE(ready.size(), 1);
        const auto take = editor->property("take").toString();
        QVERIFY(QByteArray::fromBase64(take.toLatin1()).startsWith("RIFF"));
        recorder->preview(take, {});
        QTRY_VERIFY(QFile::exists(tmp.filePath("previewed")));
        QTRY_VERIFY(!recorder->previewing());
        QVERIFY(!controller.callAudioEnabled());
        QVERIFY(QMetaObject::invokeMethod(dialog, "accept"));
        QTRY_VERIFY(!phrase().value("recordingPath").toString().isEmpty());
        const auto original = phrase().value("recordingPath").toString();
        QVERIFY(QFile::exists(original));
        QVERIFY(QFile::remove(tmp.filePath("previewed")));
        controller.activateScreenButton({{"label", "Fixture"}, {"soundPath", original}});
        QTRY_VERIFY(QFile::exists(tmp.filePath("previewed")));
        QVERIFY(!controller.callAudioEnabled());
        QVERIFY(!(QFileInfo(original).permissions() & (QFile::ReadGroup | QFile::ReadOther)));
        QTRY_VERIFY(!dialog->property("visible").toBool());
        QVERIFY(QMetaObject::invokeMethod(dialog, "openForEdit", Q_ARG(QVariant, phrase())));
        QTRY_VERIFY(dialog->property("opened").toBool());

        fake("pactl", "echo wingmate_virtual_mic");
        recorder->start();
        QTRY_COMPARE(failed.size(), 1);
        fake("pactl", "echo fixture_source");
        fake("pw-record", "exit 1");
        recorder->start();
        QTRY_COMPARE(failed.size(), 2);
        fake("pw-record", "printf '\\001\\000'; exit 2");
        recorder->start();
        QTRY_COMPARE(failed.size(), 3);
        QCOMPARE(ready.size(), 1);
        QVERIFY(!recorder->capturing());
        fake("pw-record", "printf '\\002\\000'; : > again; exec /bin/sleep 30");
        recorder->start();
        QTRY_VERIFY(QFile::exists(tmp.filePath("again")));
        QVERIFY(QMetaObject::invokeMethod(dialog, "reject"));
        QTRY_VERIFY(!recorder->capturing());
        QCOMPARE(ready.size(), 1);
        QCOMPARE(phrase().value("recordingPath").toString(), original);
    }

    void photoIsPrivateAndUsableAfterTheOriginalIsGone() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());

        const QString path = tmp.filePath(QStringLiteral("source photo.png"));
        QImage photo(1024, 640, QImage::Format_RGB32);
        photo.fill(Qt::green);
        photo.setText(QStringLiteral("Description"), QStringLiteral("unrelated metadata"));
        QVERIFY(photo.save(path));

        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        controller.addPhrase(QStringLiteral("Photo"), {}, {}, {}, {});
        const auto firstPhrase = [&] { return controller.typing().value(QStringLiteral("phrases")).toList().value(0).toMap(); };
        QTRY_VERIFY(!firstPhrase().isEmpty());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* page = engine.rootObjects().first()->property("activePage").value<QObject*>();
        QVERIFY(page);
        auto* editor = page->findChild<QObject*>(QStringLiteral("phraseEditor"));
        QVERIFY(editor);
        auto* picker = editor->findChild<QObject*>(QStringLiteral("phrasePhotoPicker"));
        QVERIFY(picker);
        QVERIFY(QMetaObject::invokeMethod(editor, "openForEdit", Q_ARG(QVariant, firstPhrase())));
        QTRY_VERIFY(editor->property("opened").toBool());
        QVERIFY(QMetaObject::invokeMethod(picker, "prepare", Q_ARG(QVariant, QUrl::fromLocalFile(path))));
        QTRY_VERIFY(editor->property("currentImageUrl").toString().startsWith(QStringLiteral("data:image/png;base64,")));
        QVERIFY(QFile::remove(path));
        QVERIFY(QMetaObject::invokeMethod(editor, "accept"));
        QTRY_VERIFY(firstPhrase().value(QStringLiteral("imageUrl")).toUrl().isLocalFile());
        const auto phrase = firstPhrase();
        const auto saved = phrase.value(QStringLiteral("imageUrl")).toUrl().toLocalFile();
        QVERIFY(saved.startsWith(tmp.filePath(QStringLiteral("media/"))));
        QVERIFY(!(QFileInfo(saved).permissions() & (QFile::ReadGroup | QFile::ReadOther)));
        const QImage copy(saved);
        QCOMPARE(copy.size(), QSize(512, 320));
        QCOMPARE(copy.pixelColor(0, 0), QColor(Qt::green));
        QVERIFY(copy.textKeys().isEmpty());

        QSignalSpy ready(&controller, &WingmateController::photoPrepared);
        controller.preparePhoto(QUrl::fromLocalFile(path));
        QTRY_COMPARE(ready.size(), 1);
        QVERIFY(ready.first().at(1).toString().isEmpty());
    }

    void hiddenPhraseIsOnlyInEditModeAndCannotRunFromStaleKRunnerMatch() {
        QTemporaryDir tmp;
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        controller.addPhrase(QStringLiteral("Example"), {}, {}, {}, {});
        QTRY_COMPARE(controller.typing().value(QStringLiteral("phrases")).toList().size(), 1);
        const auto id = controller.typing().value(QStringLiteral("phrases")).toList().first().toMap().value(QStringLiteral("id")).toString();

        KRunnerAdaptor adaptor(&controller);
        KRunnerRemoteMatches matches;
        adaptor.matchAsync(QStringLiteral("wm example"), [&](const auto& result) { matches = result; });
        QTRY_COMPARE(matches.size(), 1);

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* page = engine.rootObjects().first()->property("activePage").value<QObject*>();
        QVERIFY(page);
        const auto count = [page] { return page->property("displayedPhrases").value<QJSValue>().property("length").toInt(); };
        QTRY_COMPARE(count(), 1);
        controller.updatePhrase(id, QStringLiteral("Example"), {}, {}, {}, {}, true);
        QTRY_COMPARE(count(), 0);
        page->setProperty("searchQuery", QStringLiteral("example"));
        QCOMPARE(count(), 0);
        adaptor.Run(matches.first().id, QStringLiteral("partner"));
        QVERIFY(controller.partnerOverrideText().isEmpty());
        page->setProperty("editPhrasesMode", true);
        QCOMPARE(count(), 1);
        page->setProperty("editPhrasesMode", false);
        QCOMPARE(count(), 0);
        controller.updatePhrase(id, QStringLiteral("Example"), {}, {}, {}, {}, false);
        QTRY_COMPARE(count(), 1);
    }

    void editedSpeechSavesIntoTheSameScreenAndConfirmsLostButtons() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QSignalSpy created(&controller, &WingmateController::screenCreated);
        controller.commitSpeechImport(QStringLiteral("Talk"), QStringLiteral("One.\n\nTwo."), 4);
        QTRY_COMPARE(created.size(), 1);
        const QString screenId = created.first().at(0).toString();
        const QString pageId = created.first().at(1).toString();
        QCOMPARE(controller.screens().size(), 1);
        QVERIFY(controller.screens().first().toMap().value(QStringLiteral("isSpeech")).toBool());
        controller.upsertButtonMap({{QStringLiteral("boardId"), pageId}, {QStringLiteral("row"), 1}, {QStringLiteral("col"), 0},
                                    {QStringLiteral("label"), QStringLiteral("Two.")},
                                    {QStringLiteral("vocalization"), QStringLiteral("Two.")},
                                    {QStringLiteral("backgroundColor"), QStringLiteral("#ff0000")}});

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        QObject* dialog = findNamed(engine.rootObjects().first(), QStringLiteral("speechImportDialog"));
        QVERIFY(dialog);
        controller.loadSpeechSource(screenId);
        QTRY_VERIFY(dialog->property("opened").toBool());
        QObject* text = findNamed(dialog, QStringLiteral("speechTextArea"));
        QVERIFY(text);
        QCOMPARE(text->property("text").toString(), QStringLiteral("One.\n\nTwo."));

        text->setProperty("text", QStringLiteral("One.\n\nThree."));
        QVERIFY(dialog->property("hasChanges").toBool());
        QVERIFY(QMetaObject::invokeMethod(findNamed(dialog, QStringLiteral("speechSaveBtn")), "clicked"));
        QTRY_COMPARE(dialog->property("lostButtons").toInt(), 1);
        QVERIFY(dialog->property("opened").toBool());
        QVERIFY(QMetaObject::invokeMethod(findNamed(dialog, QStringLiteral("speechConfirmBtn")), "clicked"));
        QTRY_VERIFY(!dialog->property("opened").toBool());

        QCOMPARE(controller.screens().size(), 1);
        QCOMPARE(controller.screens().first().toMap().value(QStringLiteral("boardSet")).toMap().value(QStringLiteral("id")).toString(), screenId);
        QSignalSpy loaded(&controller, &WingmateController::speechSourceLoaded);
        controller.loadSpeechSource(screenId);
        QTRY_COMPARE(loaded.size(), 1);
        QCOMPARE(loaded.first().at(2).toString(), QStringLiteral("One.\n\nThree."));
    }

    void bulkVisibilityShowsScopeAndCountAndKeepsAWayBackToEditing() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QSignalSpy created(&controller, &WingmateController::screenCreated);
        controller.createScreen(QStringLiteral("Synthetic visibility"), 2, 2, QStringLiteral("Home"));
        QTRY_COMPARE(created.size(), 1);
        const QString screenId = created.first().at(0).toString();
        const QString homeId = created.first().at(1).toString();
        controller.addPage(screenId, QStringLiteral("Food"), 2, 2);
        const auto foodId = [&] {
            for (const QVariant& screen : controller.screens()) {
                for (const QVariant& pageInfo : screen.toMap().value(QStringLiteral("pages")).toList()) {
                    if (pageInfo.toMap().value(QStringLiteral("name")).toString() == QStringLiteral("Food")) {
                        return pageInfo.toMap().value(QStringLiteral("id")).toString();
                    }
                }
            }
            return QString();
        };
        QTRY_VERIFY(!foodId().isEmpty());

        // Counts straight from the core, independent of the dialog.
        const auto screenCount = [&](const QString& key) {
            QSignalSpy loaded(&controller, &WingmateController::buttonVisibilityLoaded);
            controller.loadButtonVisibility(screenId, homeId);
            if (!loaded.wait(5000)) return -1;
            return loaded.first().at(0).toMap().value(key).toInt();
        };
        const auto screenHidden = [&] { return screenCount(QStringLiteral("screenHidden")); };
        const auto addButton = [&](const QString& boardId, int col, const QString& label, const QString& link = {},
                                   const QStringList& actions = {}) {
            controller.upsertButtonMap({{QStringLiteral("boardId"), boardId}, {QStringLiteral("row"), 0}, {QStringLiteral("col"), col},
                                        {QStringLiteral("label"), label}, {QStringLiteral("linkedBoardId"), link},
                                        {QStringLiteral("actions"), actions}});
        };
        const auto activeText = [&] { return controller.session().value(QStringLiteral("activeText")).toString(); };

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        QObject* root = engine.rootObjects().first();
        QVERIFY(QMetaObject::invokeMethod(root, "openScreenPage", Q_ARG(QVariant, screenId), Q_ARG(QVariant, homeId)));
        QTRY_COMPARE(controller.activeBoardId(), homeId);
        const auto homeCells = [&] { return controller.activeBoardSnapshot().value(QStringLiteral("cells")).toList(); };
        addButton(homeId, 0, QStringLiteral("Food"), foodId());
        QTRY_COMPARE(homeCells().size(), 1);
        // An action Button, so hiding is checked against the Button action path too.
        addButton(homeId, 1, QStringLiteral("Stop"), {}, {QStringLiteral("+synthetic stop")});
        QTRY_COMPARE(homeCells().size(), 2);
        addButton(foodId(), 0, QStringLiteral("Apple"));
        QTRY_COMPARE(screenCount(QStringLiteral("screenButtons")), 3);
        QCOMPARE(screenHidden(), 0);

        auto* page = root->property("activePage").value<QObject*>();
        QVERIFY(page);
        auto* dialog = page->findChild<QObject*>(QStringLiteral("buttonVisibilityDialog"));
        QVERIFY(dialog);
        controller.beginScreenEdit();
        QTRY_VERIFY(page->property("editMode").toBool() && !controller.changingScreenEdit());
        const auto openDialog = [&](const QString& scope) {
            QVERIFY(QMetaObject::invokeMethod(page, "openButtonVisibility", Q_ARG(QVariant, scope)));
            QTRY_COMPARE(dialog->property("phase").toString(), QStringLiteral("ready"));
        };

        // Screen scope counts every Page; Cancel changes nothing.
        openDialog(QStringLiteral("screen"));
        QCOMPARE(dialog->property("scope").toString(), QStringLiteral("screen"));
        QCOMPARE(dialog->property("hideCount").toInt(), 3);
        QCOMPARE(dialog->property("hiddenCount").toInt(), 0);
        QVERIFY(!findNamed(dialog, QStringLiteral("buttonVisibilityShow"))->property("enabled").toBool());
        QVERIFY(clickNamed(dialog, QStringLiteral("buttonVisibilityCancel")));
        QTRY_VERIFY(!dialog->property("opened").toBool());
        QCOMPARE(screenHidden(), 0);

        openDialog(QStringLiteral("screen"));
        QSignalSpy confirmed(dialog, SIGNAL(changeApplied(QString)));
        QVERIFY(clickNamed(dialog, QStringLiteral("buttonVisibilityHide")));
        QTRY_VERIFY(!dialog->property("opened").toBool());
        QTRY_COMPARE(confirmed.size(), 1);
        QCOMPARE(confirmed.first().at(0).toString(), QStringLiteral("3 Buttons hidden."));
        QTRY_VERIFY(std::all_of(homeCells().cbegin(), homeCells().cend(), [](const QVariant& c) { return c.toMap().value(QStringLiteral("hidden")).toBool(); }));
        QCOMPARE(screenHidden(), 3);
        // The link survives hiding.
        QCOMPARE(homeCells().first().toMap().value(QStringLiteral("linkedBoardId")).toString(), foodId());
        // A hidden action Button never runs, even when activated directly.
        const auto stopCell = [&] {
            for (const QVariant& c : homeCells()) {
                if (c.toMap().value(QStringLiteral("label")).toString() == QStringLiteral("Stop")) return c.toMap();
            }
            return QVariantMap();
        };
        controller.activateScreenButton(stopCell());
        QTest::qWait(100);
        QCOMPARE(activeText(), QString());

        // Outside Edit a fully hidden Page explains itself and still offers Edit Page.
        controller.finishScreenEdit(QStringLiteral("save"));
        QTRY_VERIFY(!page->property("editMode").toBool());
        auto* empty = findNamed(page, QStringLiteral("emptyPageMessage"));
        QVERIFY(empty);
        QTRY_VERIFY(empty->property("visible").toBool());
        QCOMPARE(empty->property("text").toString(), QStringLiteral("Every button on this page is hidden"));
        auto* helpful = empty->property("helpfulAction").value<QObject*>();
        QVERIFY(helpful);
        QVERIFY(helpful->property("visible").toBool());
        QCOMPARE(helpful->property("text").toString(), QStringLiteral("Edit Page"));
        QVERIFY(QMetaObject::invokeMethod(helpful, "trigger"));
        QTRY_VERIFY(page->property("editMode").toBool());

        // Page scope reveals only this Page.
        openDialog(QStringLiteral("page"));
        QCOMPARE(dialog->property("hiddenCount").toInt(), 2);
        QCOMPARE(dialog->property("hideCount").toInt(), 0);
        QVERIFY(!findNamed(dialog, QStringLiteral("buttonVisibilityHide"))->property("enabled").toBool());
        QVERIFY(clickNamed(dialog, QStringLiteral("buttonVisibilityShow")));
        QTRY_VERIFY(!dialog->property("opened").toBool());
        QTRY_VERIFY(std::none_of(homeCells().cbegin(), homeCells().cend(), [](const QVariant& c) { return c.toMap().value(QStringLiteral("hidden")).toBool(); }));
        QCOMPARE(screenHidden(), 1);
        // Revealed, the Button kept its action and runs it.
        controller.activateScreenButton(stopCell());
        QTRY_COMPARE(activeText(), QStringLiteral("synthetic stop"));
    }

    void usageRecordIsOptInCountsEachSelectionOnceAndReportsFailureWithoutContent() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        // No playback tools: selections compose without speaking on the test host.
        const QByteArray oldPath = qgetenv("PATH");
        const auto restorePath = qScopeGuard([&] { qputenv("PATH", oldPath); });
        QVERIFY(qputenv("PATH", tmp.filePath(QStringLiteral("no-tools")).toUtf8()));
        WingmateController controller(tmp.filePath(QStringLiteral("profile")));
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});

        const auto usage = [&] { return controller.usageLog(); };
        const auto count = [&] { return usage().value(QStringLiteral("eventCount")); };
        const auto refreshedCount = [&] {
            controller.refreshUsageLog();
            QTest::qWait(50);
            return count();
        };
        const auto activeText = [&] { return controller.session().value(QStringLiteral("activeText")).toString(); };

        controller.addPhrase(QStringLiteral("Synthetic alpha"), {}, {}, {}, {});
        QTRY_COMPARE(controller.typing().value(QStringLiteral("phrases")).toList().size(), 1);
        const QString phraseId = controller.typing().value(QStringLiteral("phrases")).toList().first().toMap().value(QStringLiteral("id")).toString();

        QString boardId;
        QObject::connect(&controller, &WingmateController::screenCreated, &controller, [&](const QString& sid, const QString& bid) {
            controller.openScreen(sid, bid);
            boardId = bid;
        });
        controller.createScreen(QStringLiteral("Usage"), 1, 1, QStringLiteral("Home"));
        QTRY_VERIFY(!boardId.isEmpty() && controller.activeBoardId() == boardId);
        controller.upsertButtonMap({{QStringLiteral("boardId"), boardId}, {QStringLiteral("row"), 0}, {QStringLiteral("col"), 0},
                                    {QStringLiteral("label"), QStringLiteral("Synthetic beta")}});
        QTRY_VERIFY(!controller.activeBoardSnapshot().value(QStringLiteral("cells")).toList().isEmpty());
        const QVariantMap cell = controller.activeBoardSnapshot().value(QStringLiteral("cells")).toList().first().toMap();

        // Off by default: selections compose but nothing is recorded.
        controller.activatePhrase(phraseId);
        QTRY_VERIFY(activeText().contains(QStringLiteral("Synthetic alpha")));
        QTRY_COMPARE(refreshedCount(), QVariant(0));
        QVERIFY(!usage().value(QStringLiteral("enabled")).toBool());

        controller.setUsageLoggingEnabled(true);
        QTRY_VERIFY(usage().value(QStringLiteral("enabled")).toBool());
        controller.activatePhrase(phraseId);
        controller.activateScreenButton(cell);
        QTRY_VERIFY(activeText().contains(QStringLiteral("Synthetic beta")));
        QTRY_COMPARE(refreshedCount(), QVariant(2));

        // A blocked record keeps communication going and reports without the words.
        const QString folder = usage().value(QStringLiteral("folder")).toString();
        const QString record = folder + QStringLiteral("/usage_log.obl");
        QVERIFY(QFile::rename(record, record + QStringLiteral(".aside")));
        QVERIFY(QDir().mkpath(record + QStringLiteral("/blocked")));
        controller.activatePhrase(phraseId);
        QTRY_VERIFY(usage().value(QStringLiteral("writeFailed")).toBool());
        QVERIFY(controller.statusIsError());
        QVERIFY(!controller.statusBanner().isEmpty());
        QVERIFY(!controller.statusBanner().contains(QStringLiteral("Synthetic")));
        QTRY_COMPARE(activeText().count(QStringLiteral("Synthetic alpha")), 3);
        QSignalSpy banners(&controller, &WingmateController::statusBannerChanged);
        controller.clearUsageLog();
        QTRY_VERIFY(!banners.isEmpty());
        QVERIFY(controller.statusIsError());
        QVERIFY(!controller.statusBanner().contains(QStringLiteral("Synthetic")));
        QVERIFY(QFileInfo(record).isDir());

        QVERIFY(QDir(record).removeRecursively());
        QVERIFY(QFile::rename(record + QStringLiteral(".aside"), record));
        controller.activateScreenButton(cell);
        QTRY_VERIFY(!usage().value(QStringLiteral("writeFailed")).toBool());
        QTRY_COMPARE(refreshedCount(), QVariant(3));

        // Buttons that insert text or only navigate count like any other, once each.
        QVariantMap inserting = cell;
        inserting[QStringLiteral("effects")] = QVariantList{
            QVariantMap{{QStringLiteral("kind"), QStringLiteral("home")}}, QVariantMap{{QStringLiteral("kind"), QStringLiteral("typing")}}};
        controller.activateScreenButton(inserting);
        QTRY_COMPARE(refreshedCount(), QVariant(4));
        QVariantMap linking = cell;
        linking[QStringLiteral("linkedBoardId")] = boardId;
        controller.activateScreenButton(linking);
        QTRY_COMPARE(refreshedCount(), QVariant(5));

        controller.clearUsageLog();
        QTRY_COMPARE(count(), QVariant(0));
        QVERIFY(!QFileInfo::exists(record));

        controller.setUsageLoggingEnabled(false);
        QTRY_VERIFY(!usage().value(QStringLiteral("enabled")).toBool());
        controller.activatePhrase(phraseId);
        controller.activateScreenButton(cell);
        QTRY_VERIFY(activeText().count(QStringLiteral("Synthetic beta")) == 3);
        QTRY_COMPARE(refreshedCount(), QVariant(0));
    }

    void boardSettingsCancelKeepsSavedValuesAndFailedSaveKeepsDraft() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QSignalSpy created(&controller, &WingmateController::screenCreated);
        controller.createScreen(QStringLiteral("Settings"), 2, 2, QStringLiteral("Home"));
        QTRY_COMPARE(created.size(), 1);
        const QString screenId = created.first().at(0).toString();
        const QString homeId = created.first().at(1).toString();

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        QObject* root = engine.rootObjects().first();
        QVERIFY(QMetaObject::invokeMethod(root, "openScreenPage", Q_ARG(QVariant, screenId), Q_ARG(QVariant, homeId)));
        QTRY_COMPARE(controller.activeBoardId(), homeId);
        auto* page = root->property("activePage").value<QObject*>();
        QVERIFY(page);
        auto* dialog = page->findChild<QObject*>(QStringLiteral("boardSettingsDialog"));
        QVERIFY(dialog);

        const auto returnBehavior = [&] {
            return controller.activeBoardSnapshot().value(QStringLiteral("settings")).toMap().value(QStringLiteral("returnBehavior")).toString();
        };
        const auto draftChoice = [&](const QString& key) {
            const QVariant draft = dialog->property("draft");
            const QJSValue js = draft.value<QJSValue>();
            return js.isObject() ? js.property(key).toString() : draft.toMap().value(key).toString();
        };
        const auto openPageSettings = [&] {
            QVERIFY(QMetaObject::invokeMethod(dialog, "openFor", Q_ARG(QVariant, screenId), Q_ARG(QVariant, homeId), Q_ARG(QVariant, true)));
            QTRY_COMPARE(dialog->property("phase").toString(), QStringLiteral("ready"));
        };
        const auto choose = [&](const QString& key, const QString& value) {
            QVERIFY(QMetaObject::invokeMethod(dialog, "setChoice", Q_ARG(QVariant, key), Q_ARG(QVariant, value)));
        };
        QCOMPARE(returnBehavior(), QStringLiteral("Stay"));

        // A Page tracks its Screen until the user explicitly opts out.
        const auto preload = QStringLiteral("cacheSpeech");
        const auto effectivelyEnabled = [&] {
            QVariant enabled;
            const bool invoked = QMetaObject::invokeMethod(dialog, "effectiveToggle", Q_RETURN_ARG(QVariant, enabled),
                                                          Q_ARG(QVariant, preload));
            return invoked && enabled.toBool();
        };
        const auto saveAndClose = [&] {
            QVERIFY(QMetaObject::invokeMethod(dialog, "save"));
            QTRY_VERIFY(!dialog->property("opened").toBool());
        };
        QVERIFY(QMetaObject::invokeMethod(dialog, "openFor", Q_ARG(QVariant, screenId), Q_ARG(QVariant, homeId), Q_ARG(QVariant, false)));
        QTRY_COMPARE(dialog->property("phase").toString(), QStringLiteral("ready"));
        QVERIFY(!effectivelyEnabled());
        choose(preload, QStringLiteral("on"));
        saveAndClose();
        openPageSettings();
        QCOMPARE(draftChoice(preload), QStringLiteral("inherit"));
        QVERIFY(effectivelyEnabled());
        choose(preload, QStringLiteral("off"));
        saveAndClose();
        openPageSettings();
        QCOMPARE(draftChoice(preload), QStringLiteral("off"));
        QVERIFY(!effectivelyEnabled());
        QVERIFY(QMetaObject::invokeMethod(dialog, "resetLevel"));
        QVERIFY(effectivelyEnabled());
        saveAndClose();

        openPageSettings();
        choose(QStringLiteral("returnBehavior"), QStringLiteral("Previous"));
        QVERIFY(QMetaObject::invokeMethod(dialog, "close"));
        QTRY_VERIFY(!dialog->property("opened").toBool());
        openPageSettings();
        QCOMPARE(draftChoice(QStringLiteral("returnBehavior")), QStringLiteral("inherit"));
        QCOMPARE(returnBehavior(), QStringLiteral("Stay"));

        // Locking the Screen behind the open editor makes the save fail; the draft must survive for a retry.
        choose(QStringLiteral("returnBehavior"), QStringLiteral("StartPage"));
        const auto screenLocked = [&] {
            for (const QVariant& s : controller.screens()) {
                const QVariantMap set = s.toMap().value(QStringLiteral("boardSet")).toMap();
                if (set.value(QStringLiteral("id")).toString() == screenId) return set.value(QStringLiteral("isLocked")).toBool();
            }
            return false;
        };
        controller.toggleScreenLock(screenId);
        QTRY_VERIFY(screenLocked());
        QVERIFY(QMetaObject::invokeMethod(dialog, "save"));
        QTRY_VERIFY(!dialog->property("errorText").toString().isEmpty());
        QVERIFY(dialog->property("opened").toBool());
        QVERIFY(!dialog->property("saving").toBool());
        QCOMPARE(draftChoice(QStringLiteral("returnBehavior")), QStringLiteral("StartPage"));
        QCOMPARE(returnBehavior(), QStringLiteral("Stay"));

        controller.toggleScreenLock(screenId);
        QTRY_VERIFY(!screenLocked());
        QVERIFY(QMetaObject::invokeMethod(dialog, "save"));
        QTRY_VERIFY(!dialog->property("opened").toBool());
        QTRY_COMPARE(returnBehavior(), QStringLiteral("StartPage"));
    }

    void pageBackgroundPreviewFollowsThePageAndOnlySaveAppliesIt() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QSignalSpy created(&controller, &WingmateController::screenCreated);
        controller.createScreen(QStringLiteral("Backgrounds"), 2, 3, QStringLiteral("Home"));
        QTRY_COMPARE(created.size(), 1);
        const QString screenId = created.first().at(0).toString();
        const QString homeId = created.first().at(1).toString();

        const QString source = tmp.filePath(QStringLiteral("holiday.png"));
        const auto writeSource = [&] {
            QImage photo(2000, 1000, QImage::Format_RGB32);
            photo.fill(Qt::red);
            QVERIFY(photo.save(source));
        };
        writeSource();

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().first());
        QVERIFY(window);
        QVERIFY(QMetaObject::invokeMethod(window, "openScreenPage", Q_ARG(QVariant, screenId), Q_ARG(QVariant, homeId)));
        QTRY_COMPARE(controller.activeBoardId(), homeId);
        auto* page = window->property("activePage").value<QObject*>();
        QVERIFY(page);
        auto* dialog = page->findChild<QObject*>(QStringLiteral("boardSettingsDialog"));
        auto* picker = dialog ? dialog->findChild<QObject*>(QStringLiteral("pageBackgroundPhotoPicker")) : nullptr;
        auto* pageBackground = page->findChild<QObject*>(QStringLiteral("activePageBackground"));
        QVERIFY(dialog && picker && pageBackground);

        const auto savedBackground = [&] {
            return controller.activeBoardSnapshot().value(QStringLiteral("background")).toMap();
        };
        const auto draft = [&](const QString& key) {
            return dialog->property("backgroundDraft").value<QJSValue>().property(key).toString();
        };
        const auto openPageSettings = [&] {
            QVERIFY(QMetaObject::invokeMethod(dialog, "openFor", Q_ARG(QVariant, screenId), Q_ARG(QVariant, homeId), Q_ARG(QVariant, true)));
            QTRY_COMPARE(dialog->property("phase").toString(), QStringLiteral("ready"));
        };
        const auto pick = [&] {
            QVERIFY(QMetaObject::invokeMethod(picker, "prepare", Q_ARG(QVariant, QUrl::fromLocalFile(source))));
            QTRY_VERIFY(!picker->property("busy").toBool());
        };

        // The preview takes the Page's shape and follows window resizes.
        window->resize(1200, 800);
        QTRY_VERIFY(dialog->property("pageAspect").toReal() > 1.0);
        window->resize(700, 1100);
        QTRY_VERIFY(dialog->property("pageAspect").toReal() < 1.0);
        QCOMPARE(dialog->property("pageColumns").toInt(), 3);

        // Cancel discards a picked photo even after its source file is gone.
        openPageSettings();
        pick();
        QVERIFY(draft(QStringLiteral("imageUrl")).startsWith(QStringLiteral("data:image/png;base64,")));
        QVERIFY(QFile::remove(source));
        QVERIFY(QMetaObject::invokeMethod(dialog, "setBackgroundFit", Q_ARG(QVariant, QStringLiteral("Fit"))));
        QVERIFY(QMetaObject::invokeMethod(dialog, "close"));
        QTRY_VERIFY(!dialog->property("opened").toBool());
        QVERIFY(savedBackground().value(QStringLiteral("imageUrl")).toString().isEmpty());
        QVERIFY(!pageBackground->property("visible").toBool());

        // A photo that cannot be read leaves the draft as it was.
        openPageSettings();
        QVERIFY(QMetaObject::invokeMethod(dialog, "setBackgroundColor", Q_ARG(QVariant, QStringLiteral("#336699"))));
        pick();
        QVERIFY(picker->property("failed").toBool());
        QCOMPARE(draft(QStringLiteral("image")), QStringLiteral("keep"));
        QVERIFY(draft(QStringLiteral("imageUrl")).isEmpty());

        writeSource();
        pick();
        QVERIFY(QMetaObject::invokeMethod(dialog, "setBackgroundFit", Q_ARG(QVariant, QStringLiteral("Fit"))));
        QVERIFY(QMetaObject::invokeMethod(dialog, "save"));
        QTRY_VERIFY(!dialog->property("opened").toBool());
        QTRY_VERIFY(savedBackground().value(QStringLiteral("imageUrl")).toUrl().isLocalFile());
        const QString saved = savedBackground().value(QStringLiteral("imageUrl")).toUrl().toLocalFile();
        QVERIFY(saved.startsWith(tmp.filePath(QStringLiteral("media/"))));
        QCOMPARE(QImage(saved).size(), QSize(1280, 640));
        QCOMPARE(savedBackground().value(QStringLiteral("fit")).toString(), QStringLiteral("Fit"));
        QCOMPARE(savedBackground().value(QStringLiteral("color")).toString(), QStringLiteral("#336699"));

        auto* photo = pageBackground->findChild<QQuickItem*>(QStringLiteral("pageBackgroundPhoto"));
        QVERIFY(photo);
        QTRY_VERIFY(pageBackground->property("visible").toBool());
        QTRY_VERIFY(photo->isVisible());
        QCOMPARE(photo->property("fillMode").toInt(), 1); // Image.PreserveAspectFit

        // A missing photo leaves the color and says so in the editor.
        QVERIFY(QFile::remove(saved));
        openPageSettings();
        auto* preview = dialog->findChild<QObject*>(QStringLiteral("pageBackgroundPreview"));
        QVERIFY(preview);
        QTRY_VERIFY(preview->property("imageMissing").toBool());
        QVERIFY(QMetaObject::invokeMethod(dialog, "close"));
        QTRY_VERIFY(!dialog->property("opened").toBool());
    }


    void keyguardSpacingAlignsTilesAndGapsSelectNothing() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QSignalSpy created(&controller, &WingmateController::screenCreated);
        controller.createScreen(QStringLiteral("Keyguard"), 3, 3, QStringLiteral("Home"));
        QTRY_COMPARE(created.size(), 1);
        const QString screenId = created.first().at(0).toString();
        const QString homeId = created.first().at(1).toString();

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().first());
        QVERIFY(window);
        window->resize(1100, 900);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));
        QVERIFY(QMetaObject::invokeMethod(window, "openScreenPage", Q_ARG(QVariant, screenId), Q_ARG(QVariant, homeId)));
        QTRY_COMPARE(controller.activeBoardId(), homeId);

        // A 2x2 spanned Button with one neighbour to its right and one below.
        const auto addButton = [&](int row, int col, const QString& label, int span) {
            const auto saved = [&] {
                for (const QVariant& c : controller.activeBoardSnapshot().value(QStringLiteral("cells")).toList()) {
                    if (c.toMap().value(QStringLiteral("label")).toString() == label) return true;
                }
                return false;
            };
            controller.upsertButtonMap({{QStringLiteral("boardId"), homeId}, {QStringLiteral("row"), row}, {QStringLiteral("col"), col},
                                        {QStringLiteral("label"), label}, {QStringLiteral("rowSpan"), span}, {QStringLiteral("columnSpan"), span}});
            QTRY_VERIFY(saved());
        };
        addButton(0, 0, QStringLiteral("Wide"), 2);
        addButton(0, 2, QStringLiteral("Right"), 1);
        addButton(2, 0, QStringLiteral("Below"), 1);

        auto* page = window->property("activePage").value<QObject*>();
        QVERIFY(page);
        auto* grid = page->findChild<QQuickItem*>(QStringLiteral("screenGrid"));
        QVERIFY(grid);
        const auto tile = [&](const QString& label) -> QQuickItem* {
            for (QQuickItem* child : grid->childItems()) {
                if (child->property("labelText").toString() == label && child->isVisible()) return child;
            }
            return nullptr;
        };
        const QStringList labels{QStringLiteral("Wide"), QStringLiteral("Right"), QStringLiteral("Below")};
        const auto tilesReady = [&] {
            for (const QString& label : labels) if (!tile(label)) return false;
            return true;
        };
        QTRY_VERIFY(tilesReady());
        // Delegates are rebuilt with each snapshot and selections can resize the grid (the
        // Message bar and Predictions grow), so tiles and points are resolved at click time.
        // The point is (fx * width + dx, fy * height + dy) in the tile named by label.
        // Real pointer events: this checks Qt's own hit testing, not just item geometry.
        const auto clickedAt = [&](const QString& label, double fx, double fy, double dx, double dy) {
            std::vector<std::pair<QString, std::unique_ptr<QSignalSpy>>> spies;
            for (const QString& l : labels) spies.emplace_back(l, std::make_unique<QSignalSpy>(tile(l), SIGNAL(clicked())));
            QQuickItem* target = tile(label);
            const QPointF local(fx * target->width() + dx, fy * target->height() + dy);
            QTest::mouseClick(window, Qt::LeftButton, {}, target->mapToScene(local).toPoint());
            QStringList hit;
            for (const auto& [l, spy] : spies) if (!spy->isEmpty()) hit.append(l);
            return hit.join(QLatin1Char(','));
        };
        const auto layout = [&](const char* key) { return grid->property(key).toDouble(); };
        const auto savedGap = [&] {
            return controller.activeBoardSnapshot().value(QStringLiteral("settings")).toMap().value(QStringLiteral("cellGapDp"));
        };
        const auto saveSpacing = [&](bool forPage, const QVariantMap& spacing) {
            QSignalSpy saved(&controller, &WingmateController::boardSettingsSaved);
            controller.saveBoardSettings(screenId, homeId, forPage, spacing);
            QTRY_COMPARE(saved.size(), 1);
            QTRY_VERIFY(tilesReady());
        };
        // Tiles cover whole cells plus the gaps a span crosses, starting inside the outer margin.
        const auto verifyAligned = [&] {
            QQuickItem* wide = tile(QStringLiteral("Wide"));
            QQuickItem* right = tile(QStringLiteral("Right"));
            QQuickItem* below = tile(QStringLiteral("Below"));
            const double margin = layout("outerMargin"), colGap = layout("columnGap"), rowGap = layout("rowGap");
            const double cellW = layout("cellW"), cellH = layout("cellH");
            QCOMPARE(wide->x(), margin);
            QCOMPARE(wide->y(), margin);
            QCOMPARE(wide->width(), 2 * cellW + colGap);
            QCOMPARE(wide->height(), 2 * cellH + rowGap);
            QCOMPARE(right->x(), wide->x() + wide->width() + colGap);
            QCOMPARE(below->y(), wide->y() + wide->height() + rowGap);
            QVERIFY(cellW >= 24.0 - 1e-6 && cellH >= 24.0 - 1e-6);
        };
        const QString wide = QStringLiteral("Wide");

        // The largest Screen values: every edge of the spanned Button selects it, every gap selects nothing.
        saveSpacing(false, {{QStringLiteral("cellGapDp"), 48}, {QStringLiteral("outerMarginDp"), 64}});
        QTRY_COMPARE(savedGap().toInt(), 48);
        QTRY_COMPARE(layout("columnGap"), 48.0);
        QCOMPARE(layout("rowGap"), 48.0);
        QCOMPARE(layout("outerMargin"), 64.0);
        verifyAligned();
        QCOMPARE(clickedAt(wide, 0, 0.5, 1, 0), wide);       // left edge
        QCOMPARE(clickedAt(wide, 1, 0.5, -2, 0), wide);      // right edge
        QCOMPARE(clickedAt(wide, 0.5, 0, 0, 1), wide);       // top edge
        QCOMPARE(clickedAt(wide, 0.5, 1, 0, -2), wide);      // bottom edge
        QCOMPARE(clickedAt(wide, 1, 0.25, 24, 0), QString()); // gap to Right
        QCOMPARE(clickedAt(wide, 0.25, 1, 0, 24), QString()); // gap above Below
        QCOMPARE(clickedAt(wide, 0, 0.5, -32, 0), QString()); // outer margin
        QCOMPARE(clickedAt(QStringLiteral("Right"), 0, 0, 1, 1), QStringLiteral("Right"));
        QCOMPARE(clickedAt(QStringLiteral("Below"), 0, 0, 1, 1), QStringLiteral("Below"));

        // The smallest window cannot fit them: only the current layout shrinks, and enlarging
        // the window again restores the saved sizes.
        window->resize(window->minimumWidth(), window->minimumHeight());
        QTRY_VERIFY(layout("rowGap") < 48.0);
        verifyAligned();
        QCOMPARE(savedGap().toInt(), 48);
        window->resize(1100, 900);
        QTRY_COMPARE(layout("rowGap"), 48.0);
        QCOMPARE(layout("columnGap"), 48.0);
        QCOMPARE(layout("outerMargin"), 64.0);
        verifyAligned();

        // An explicit zero on the Page, chosen in the settings dialog: Buttons meet edge to edge and
        // each side of the seam selects its own Button.
        auto* dialog = page->findChild<QObject*>(QStringLiteral("boardSettingsDialog"));
        QVERIFY(dialog);
        const auto saveInDialog = [&](const std::function<void()>& edit) {
            QVERIFY(QMetaObject::invokeMethod(dialog, "openFor", Q_ARG(QVariant, screenId), Q_ARG(QVariant, homeId), Q_ARG(QVariant, true)));
            QTRY_COMPARE(dialog->property("phase").toString(), QStringLiteral("ready"));
            edit();
            QVERIFY(QMetaObject::invokeMethod(dialog, "save"));
            QTRY_VERIFY(!dialog->property("opened").toBool());
            QTRY_VERIFY(tilesReady());
        };
        saveInDialog([&] {
            for (const char* key : {"cellGapDp", "outerMarginDp"}) {
                QVERIFY(QMetaObject::invokeMethod(dialog, "setChoice", Q_ARG(QVariant, QString::fromLatin1(key)), Q_ARG(QVariant, 0)));
            }
            QVERIFY(dialog->property("hasOverrides").toBool());
        });
        QTRY_COMPARE(savedGap().toInt(), 0);
        QTRY_COMPARE(layout("columnGap"), 0.0);
        QCOMPARE(layout("outerMargin"), 0.0);
        verifyAligned();
        QCOMPARE(tile(QStringLiteral("Right"))->x(), tile(wide)->width());
        QCOMPARE(clickedAt(wide, 1, 0, -1, 1), wide);
        QCOMPARE(clickedAt(QStringLiteral("Right"), 0, 0, 1, 1), QStringLiteral("Right"));

        // Resetting the Page in the dialog inherits the Screen's spacing again.
        saveInDialog([&] {
            QVERIFY(QMetaObject::invokeMethod(dialog, "resetLevel"));
            QVERIFY(!dialog->property("hasOverrides").toBool());
        });
        QTRY_COMPARE(savedGap().toInt(), 48);
        QTRY_COMPARE(layout("columnGap"), 48.0);
        verifyAligned();
    }



    void screenPointerCommitsOnlyTheReleaseTarget() {
        PreviewDevices fake;
        WingmateController controller(fake.tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true},
                                   {QStringLiteral("selectOnTouchExit"), true},
                                   {QStringLiteral("pointerEmphasisStyle"), QStringLiteral("Ring")},
                                   {QStringLiteral("pointerEmphasisScale"), 2}});
        QTRY_VERIFY(controller.settings().value(QStringLiteral("selectOnTouchExit")).toBool());
        QSignalSpy created(&controller, &WingmateController::screenCreated);
        controller.createScreen(QStringLiteral("Slide"), 3, 3, QStringLiteral("Home"));
        QTRY_COMPARE(created.size(), 1);
        const QString screenId = created.first().at(0).toString();
        const QString homeId = created.first().at(1).toString();

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().first());
        QVERIFY(window);
        window->resize(1100, 900);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));
        QVERIFY(QMetaObject::invokeMethod(window, "openScreenPage", Q_ARG(QVariant, screenId), Q_ARG(QVariant, homeId)));
        QTRY_COMPARE(controller.activeBoardId(), homeId);
        // The page row lays this Screen beside the library. Keep it in the viewport
        // so presses are window coordinates on the Buttons, not on the page off to the side.
        const auto showScreenPage = [&] {
            auto* pageItem = window->property("activePage").value<QQuickItem*>();
            if (!pageItem)
                return;
            for (QQuickItem* column = pageItem; column; column = column->parentItem()) {
                if (column->metaObject()->indexOfProperty("contentX") < 0 || column->metaObject()->indexOfProperty("currentIndex") < 0)
                    continue;
                const int last = column->property("count").toInt() - 1;
                if (last >= 0)
                    column->setProperty("currentIndex", last);
                column->setProperty("contentX", pageItem->x());
                return;
            }
        };
        showScreenPage();

        // A 2x2 spanned Button with a visible neighbour and a hidden one.
        const auto addButton = [&](int row, int col, const QString& label, int span, bool hidden = false) {
            const auto saved = [&] {
                for (const QVariant& c : controller.activeBoardSnapshot().value(QStringLiteral("cells")).toList()) {
                    if (c.toMap().value(QStringLiteral("label")).toString() == label) return true;
                }
                return false;
            };
            controller.upsertButtonMap({{QStringLiteral("boardId"), homeId}, {QStringLiteral("row"), row}, {QStringLiteral("col"), col},
                                        {QStringLiteral("hidden"), hidden}, {QStringLiteral("actions"), QStringList{QStringLiteral(":space")}},
                                        {QStringLiteral("label"), label}, {QStringLiteral("rowSpan"), span}, {QStringLiteral("columnSpan"), span}});
            QTRY_VERIFY(saved());
        };
        addButton(0, 0, QStringLiteral("Wide"), 2);
        addButton(0, 2, QStringLiteral("Right"), 1);
        addButton(2, 0, QStringLiteral("Hidden"), 1, true);

        QSignalSpy spacing(&controller, &WingmateController::boardSettingsSaved);
        controller.saveBoardSettings(screenId, homeId, false, {{QStringLiteral("cellGapDp"), 24}});
        QTRY_COMPARE(spacing.size(), 1);

        auto* page = window->property("activePage").value<QObject*>();
        QVERIFY(page);
        auto* grid = page->findChild<QQuickItem*>(QStringLiteral("screenGrid"));
        QVERIFY(grid);
        const auto tile = [&](const QString& label) -> QQuickItem* {
            for (QQuickItem* child : grid->childItems()) {
                if (child->property("labelText").toString() == label && child->isVisible()) return child;
            }
            return nullptr;
        };
        const auto wide = QStringLiteral("Wide");
        const auto right = QStringLiteral("Right");
        QTRY_VERIFY(tile(wide) && tile(right));
        auto* marker = grid->findChild<QQuickItem*>(QStringLiteral("pointerEmphasis"));
        QVERIFY(marker);
        // QTest positions are window coordinates. mapToScene drifts outside the
        // window after a touch sequence, so the press never lands on the Button.
        const auto point = [&](const QString& name, double x, double y) {
            auto* item = tile(name);
            const QPointF local(item->width() * x, item->height() * y);
            return window->mapFromGlobal(item->mapToGlobal(local)).toPoint();
        };
        const QPoint a = point(wide, .25, .25);
        const QPoint b = point(right, .5, .5);
        const QPoint hidden(a.x(), grid->mapToScene({0, grid->height() * .83}).toPoint().y());
        const QPoint empty(b.x(), hidden.y());
        showScreenPage();
        QTest::mouseMove(window, a);
        QTRY_VERIFY(marker->isVisible());
        QTRY_VERIFY(tile(wide)->property("hovered").toBool());
        QCOMPARE(marker->width(), 48.);
        QVERIFY(QLineF(marker->mapToScene({24, 24}), a).length() < 1);

        QSignalSpy first(tile(wide), SIGNAL(selectionAccepted()));
        QSignalSpy second(tile(right), SIGNAL(selectionAccepted()));
        const QPoint gap(point(right, 0, .5).x() - 12, b.y());
        for (const QPoint& miss : {gap, hidden, empty, QPoint(10, 10)}) {
            QTest::mousePress(window, Qt::LeftButton, {}, a);
            QVERIFY(tile(wide)->property("slideTarget").toBool());
            QTest::mouseMove(window, miss);
            QTRY_VERIFY(!tile(wide)->property("slideTarget").toBool());
            QTest::mouseRelease(window, Qt::LeftButton, {}, miss);
        }
        QTest::mousePress(window, Qt::LeftButton, {}, a);
        QVERIFY(window->mouseGrabberItem());
        window->mouseGrabberItem()->ungrabMouse();
        QVERIFY(!tile(wide)->property("slideTarget").toBool());
        QTest::mouseRelease(window, Qt::LeftButton, {}, b);
        QCOMPARE(first.size(), 0);
        QCOMPARE(second.size(), 0);

        controller.previews()->refresh();
        QTRY_COMPARE(controller.previews()->outputs().size(), 3);
        controller.previews()->selectOutput(2);
        showScreenPage();
        auto* device = QTest::createTouchDevice();
        QTest::touchEvent(window, device).press(0, a, window);
        QTRY_VERIFY(tile(wide)->property("slideTarget").toBool());
        // A lift can land outside without an intervening move. Never commit the last highlight.
        QTest::touchEvent(window, device).release(0, QPoint(10, 10), window);
        QTRY_VERIFY(!tile(wide)->property("slideTarget").toBool());
        QCOMPARE(first.size(), 0);
        QTest::touchEvent(window, device).press(0, a, window);
        QTRY_VERIFY(tile(wide)->property("slideTarget").toBool());
        QSignalSpy changes(tile(wide), SIGNAL(slideTargetChanged()));
        QTest::touchEvent(window, device).move(0, point(wide, .75, .75), window);
        QCOMPARE(changes.size(), 0);
        QTest::touchEvent(window, device).move(0, b, window);
        QTRY_VERIFY(tile(right)->property("slideTarget").toBool());
        QCOMPARE(changes.size(), 1);
        QTRY_VERIFY(fake.played().contains("Right"));
        QVERIFY(!fake.played().contains("Wide"));
        QCOMPARE(second.size(), 0);
        // A slow correction outlasts the platform long-press time and must still commit.
        QTest::qWait(QGuiApplication::styleHints()->mousePressAndHoldInterval() + 200);
        QTest::touchEvent(window, device).release(0, b, window);
        QTRY_COMPARE(second.size(), 1);
        QCOMPARE(first.size(), 0);

        controller.previews()->selectOutput(0);
        controller.updateSettings({{QStringLiteral("selectOnTouchDown"), true}});
        QTRY_VERIFY(controller.settings().value(QStringLiteral("selectOnTouchDown")).toBool());
        showScreenPage();
        QTRY_VERIFY(tile(wide));
        QSignalSpy down(tile(wide), SIGNAL(selectionAccepted()));
        const QPoint start = point(wide, .25, .25);
        QTest::touchEvent(window, device).press(0, start, window);
        QCOMPARE(down.size(), 1);
        QTest::touchEvent(window, device).move(0, b, window);
        QTest::touchEvent(window, device).release(0, b, window);
        QCOMPARE(down.size(), 1);
        QCOMPARE(second.size(), 1);

        QTest::mousePress(window, Qt::LeftButton, {}, start);
        QCOMPARE(down.size(), 2);
        QTest::mouseRelease(window, Qt::LeftButton, {}, start);
        QCOMPARE(down.size(), 2);
    }

    void holdToSelectActivatesOnceAfterThresholdAndCancelsSafely() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        QVERIFY(applyTiming(controller, 300, 0));

        QQmlApplicationEngine engine;
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
        engine.loadData(QByteArrayLiteral(R"(
import QtQuick
import "../qml/components"
Window {
    width: 440; height: 200; visible: true
    property int acceptedA: 0
    property int acceptedB: 0
    property int menuHoldsA: 0
    property alias tileA: a
    AacTileButton { id: a; x: 0; width: 200; height: 200; labelText: "A"; selectionKey: "test:a"
        onSelectionAccepted: acceptedA++; onPressAndHold: menuHoldsA++ }
    AacTileButton { id: b; x: 240; width: 200; height: 200; labelText: "B"; selectionKey: "test:b"
        onSelectionAccepted: acceptedB++ }
}
)"), QUrl::fromLocalFile(QFileInfo(QString::fromUtf8(__FILE__)).absolutePath() + QStringLiteral("/hold-harness.qml")));
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().first());
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowExposed(window));
        QObject* tileA = window->property("tileA").value<QObject*>();
        const QPoint a(100, 100);
        const QPoint b(340, 100);
        const auto acceptedA = [window] { return window->property("acceptedA").toInt(); };

        // Released just before the threshold: progress was shown, nothing activates.
        QTest::mousePress(window, Qt::LeftButton, {}, a);
        QTest::qWait(150);
        QVERIFY(tileA->property("holdProgress").toReal() > 0.0);
        QTest::mouseRelease(window, Qt::LeftButton, {}, a);
        QTest::qWait(300);
        QCOMPARE(acceptedA(), 0);
        QCOMPARE(tileA->property("holdProgress").toReal(), 0.0);

        // Held past the threshold, and past the press-and-hold interval: exactly one activation,
        // and the Phrase edit menu's press-and-hold never fires.
        QTest::mousePress(window, Qt::LeftButton, {}, a);
        QTest::qWait(1000);
        QTest::mouseRelease(window, Qt::LeftButton, {}, a);
        QCOMPARE(acceptedA(), 1);
        QCOMPARE(window->property("menuHoldsA").toInt(), 0);

        // Released just after the threshold activates too.
        QTest::mousePress(window, Qt::LeftButton, {}, a);
        QTest::qWait(400);
        QTest::mouseRelease(window, Qt::LeftButton, {}, a);
        QCOMPARE(acceptedA(), 2);

        // Sliding off the target cancels; releasing on a neighbour selects nothing.
        QTest::mousePress(window, Qt::LeftButton, {}, a);
        QTest::qWait(100);
        QTest::mouseMove(window, b);
        QTest::qWait(400);
        QTest::mouseRelease(window, Qt::LeftButton, {}, b);
        QTest::qWait(50);
        QCOMPARE(acceptedA(), 2);
        QCOMPARE(window->property("acceptedB").toInt(), 0);

        // Changing timing or the target (another Page) cancels a pending press.
        QTest::mousePress(window, Qt::LeftButton, {}, a);
        QTest::qWait(50);
        QVERIFY(applyTiming(controller, 600, 0));
        QTest::qWait(700);
        QTest::mouseRelease(window, Qt::LeftButton, {}, a);
        QCOMPARE(acceptedA(), 2);
        QTest::mousePress(window, Qt::LeftButton, {}, a);
        QTest::qWait(50);
        tileA->setProperty("selectionKey", QStringLiteral("test:a-next-page"));
        QTest::qWait(700);
        QTest::mouseRelease(window, Qt::LeftButton, {}, a);
        QCOMPARE(acceptedA(), 2);

        // Dwell, keys and switches activate programmatically and never wait through a hold.
        QVERIFY(QMetaObject::invokeMethod(tileA, "clicked"));
        QCOMPARE(acceptedA(), 3);

        // With hold disabled a plain click selects immediately.
        QVERIFY(applyTiming(controller, 0, 0));
        QTest::mouseClick(window, Qt::LeftButton, {}, a);
        QCOMPARE(acceptedA(), 4);
    }

    void repeatSuppressionIsPerTargetAndRejectedRepeatsLeaveTheMessage() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QVERIFY(applyTiming(controller, 0, 400));

        QString screenId;
        QString boardId;
        QObject::connect(&controller, &WingmateController::screenCreated, &controller, [&](const QString& sid, const QString& bid) {
            screenId = sid;
            boardId = bid;
        });
        controller.createScreen(QStringLiteral("Timing Screen"), 1, 2, QStringLiteral("Home"));
        QTRY_VERIFY(!screenId.isEmpty());
        // `:space` Buttons change the Message without speaking, so each accepted selection is visible.
        for (int col = 0; col < 2; ++col) {
            controller.upsertButtonMap({
                {QStringLiteral("boardId"), boardId},
                {QStringLiteral("row"), 0},
                {QStringLiteral("col"), col},
                {QStringLiteral("label"), col == 0 ? QStringLiteral("A") : QStringLiteral("B")},
                {QStringLiteral("actions"), QStringList{QStringLiteral(":space")}},
            });
        }

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        QObject* rootObj = engine.rootObjects().first();
        QVERIFY(QMetaObject::invokeMethod(rootObj, "openScreenPage", Q_ARG(QVariant, screenId), Q_ARG(QVariant, boardId)));
        QTRY_COMPARE(controller.activeBoardId(), boardId);

        const auto findTile = [rootObj](const QString& label) -> QObject* {
            QList<QObject*> queue{rootObj};
            if (auto* win = qobject_cast<QQuickWindow*>(rootObj)) queue.append(win->contentItem());
            QSet<QObject*> visited;
            while (!queue.isEmpty()) {
                QObject* obj = queue.takeFirst();
                if (!obj || visited.contains(obj)) continue;
                visited.insert(obj);
                if (obj->property("selectionKey").toString().startsWith(QLatin1String("button:"))
                    && obj->property("labelText").toString() == label) {
                    return obj;
                }
                for (QObject* c : obj->children()) queue.append(c);
                if (auto* item = qobject_cast<QQuickItem*>(obj)) {
                    for (QQuickItem* ci : item->childItems()) queue.append(ci);
                }
            }
            return nullptr;
        };
        QObject* tileA = nullptr;
        QObject* tileB = nullptr;
        QTRY_VERIFY((tileA = findTile(QStringLiteral("A"))) && (tileB = findTile(QStringLiteral("B"))));
        const auto messageLength = [&controller] {
            return controller.session().value(QStringLiteral("activeText")).toString().size();
        };
        const auto select = [](QObject* tile) { QVERIFY(QMetaObject::invokeMethod(tile, "clicked")); };

        // A → A inside the window: the repeat is rejected and the Message does not change.
        select(tileA);
        QTRY_COMPARE(messageLength(), 1);
        select(tileA);
        QTest::qWait(150);
        QCOMPARE(messageLength(), 1);
        // A → B stays immediate.
        select(tileB);
        QTRY_COMPARE(messageLength(), 2);
        // After the window A selects again.
        QTest::qWait(450);
        select(tileA);
        QTRY_COMPARE(messageLength(), 3);

        // Disabled: rapid repeats of one target all count.
        QVERIFY(applyTiming(controller, 0, 0));
        select(tileA);
        select(tileA);
        QTRY_COMPARE(messageLength(), 5);
    }


    void undoDeleteRestoresOnlyTheLatestPhraseAndRetriesAfterFailure() {
        QTemporaryDir tmp;
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        const auto texts = [&controller] {
            QStringList out;
            for (const auto& p : controller.typing().value(QStringLiteral("phrases")).toList()) out << p.toMap().value(QStringLiteral("text")).toString();
            return out;
        };
        const auto idOf = [&controller](const QString& text) {
            for (const auto& p : controller.typing().value(QStringLiteral("phrases")).toList()) {
                if (p.toMap().value(QStringLiteral("text")).toString() == text) return p.toMap().value(QStringLiteral("id")).toString();
            }
            return QString{};
        };
        for (const auto& text : {QStringLiteral("One"), QStringLiteral("Two"), QStringLiteral("Three")}) {
            controller.addPhrase(text, {}, {}, {}, {});
            QTRY_VERIFY(texts().contains(text));
        }

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* page = engine.rootObjects().first()->property("activePage").value<QObject*>();
        QVERIFY(page);
        auto* undoButton = page->findChild<QObject*>(QStringLiteral("phraseUndoButton"));
        QVERIFY(undoButton);

        controller.deletePhrase(idOf(QStringLiteral("One")));
        QTRY_COMPARE(controller.deletedPhraseText(), QStringLiteral("One"));
        controller.deletePhrase(idOf(QStringLiteral("Three")));
        QTRY_COMPARE(controller.deletedPhraseText(), QStringLiteral("Three"));
        QCOMPARE(texts(), QStringList{QStringLiteral("Two")});
        QCOMPARE(controller.phraseUndoState(), QStringLiteral("ready"));

        // Force an atomic state write failure even on systems where chmod cannot deny writes.
        QDir dir(tmp.path());
        QVERIFY(dir.rename(QStringLiteral("state.json"), QStringLiteral("saved.json")));
        QVERIFY(dir.mkdir(QStringLiteral("state.json")));
        QVERIFY(QMetaObject::invokeMethod(undoButton, "clicked"));
        QTRY_COMPARE(controller.phraseUndoState(), QStringLiteral("failed"));
        QCOMPARE(texts(), QStringList{QStringLiteral("Two")});
        QVERIFY(dir.rmdir(QStringLiteral("state.json")));
        QVERIFY(dir.rename(QStringLiteral("saved.json"), QStringLiteral("state.json")));
        controller.dismissBanner();

        QVERIFY(QMetaObject::invokeMethod(undoButton, "clicked"));
        QTRY_COMPARE(controller.phraseUndoState(), QStringLiteral("none"));
        QCOMPARE(texts(), (QStringList{QStringLiteral("Two"), QStringLiteral("Three")}));
    }





    void dwellLatchPreventsRunawayRepeatUntilPointerMoves() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        QVERIFY(controller.isDwellAllowed(100.0, 100.0, 12.0, QStringLiteral("btnA")));
        controller.latchDwell(100.0, 100.0, QStringLiteral("btnA"));
        // Same target stays latched even if pointer drifts past threshold (prevents Speak->Stop tremor trigger)
        QVERIFY(!controller.isDwellAllowed(100.0, 100.0, 12.0, QStringLiteral("btnA")));
        QVERIFY(!controller.isDwellAllowed(130.0, 100.0, 12.0, QStringLiteral("btnA")));
        // Leaving target releases latch
        controller.releaseDwellTarget(QStringLiteral("btnA"));
        QVERIFY(controller.isDwellAllowed(130.0, 100.0, 12.0, QStringLiteral("btnA")));
        // Different target with minor jitter stays latched until pointer moves past threshold
        controller.latchDwell(100.0, 100.0, QStringLiteral("btnA"));
        QVERIFY(!controller.isDwellAllowed(105.0, 105.0, 12.0, QStringLiteral("btnB")));
        QVERIFY(controller.isDwellAllowed(120.0, 100.0, 12.0, QStringLiteral("btnB")));
        // Explicit clear also resets latch
        controller.latchDwell(200.0, 200.0, QStringLiteral("btnC"));
        QVERIFY(!controller.isDwellAllowed(200.0, 200.0, 12.0, QStringLiteral("btnC")));
        controller.clearDwellLatch();
        QVERIFY(controller.isDwellAllowed(200.0, 200.0, 12.0, QStringLiteral("btnC")));
    }

    void pdfExporterWritesValidPdf() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        AudioSpeechEngine audio;
        CoreBridge core(tmp.path(), &audio);
        QVERIFY(core.isValid());

        const auto created = core.call(QStringLiteral("screens.create"), {
            {QStringLiteral("name"), QStringLiteral("Print Test")},
            {QStringLiteral("rows"), 2},
            {QStringLiteral("columns"), 2},
            {QStringLiteral("rootBoardName"), QStringLiteral("Home")}
        });
        QVERIFY(created.ok);
        const QJsonObject bs = created.data.toObject().value(QStringLiteral("boardSet")).toObject();
        const QString setId = bs.value(QStringLiteral("id")).toString();
        const QString boardId = bs.value(QStringLiteral("rootBoardId")).toString();

        QVERIFY(core.call(QStringLiteral("screens.upsertButton"), {
            {QStringLiteral("boardId"), boardId},
            {QStringLiteral("row"), 0},
            {QStringLiteral("col"), 0},
            {QStringLiteral("label"), QStringLiteral("Hello")}
        }).ok);

        const auto pages = core.call(QStringLiteral("screens.printPages"), {{QStringLiteral("boardSetId"), setId}});
        QVERIFY(pages.ok);

        const QString pdfPath = tmp.path() + QStringLiteral("/screen.pdf");
        QVERIFY(PdfExporter::exportScreenToPdf(QStringLiteral("Print Test"), pages.data.toArray(), pdfPath));
        QFileInfo fi(pdfPath);
        QVERIFY(fi.exists());
        QVERIFY(fi.size() > 500);
    }

    void scanGroupBuildersIncludePredictionsAndRowColumnHierarchy() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());

        // Add phrases and edit message so predictions are populated
        controller.addPhrase(QStringLiteral("Hello there"), {}, {}, {}, {});
        controller.addPhrase(QStringLiteral("Need water"), {}, {}, {}, {});
        controller.addPhrase(QStringLiteral("Thank you"), {}, {}, {}, {});
        controller.editMessageText(QStringLiteral("Hel"));
        QTRY_COMPARE(controller.typing().value(QStringLiteral("phrases")).toList().size(), 3);

        const QVariantList navItems = {
            QVariantMap{{QStringLiteral("id"), QStringLiteral("all")}, {QStringLiteral("label"), QStringLiteral("All Phrases")}}
        };
        const QVariantList phrases = controller.typing().value(QStringLiteral("phrases")).toList();
        const QVariantList groups = controller.buildTypingScanGroups(navItems, phrases, 2);

        // Must have bar group, nav group, and 2 phrase row groups (3 phrases in 2 columns -> row:0 with 2, row:1 with 1)
        QVERIFY(groups.size() >= 4);
        QCOMPARE(groups.at(0).toMap().value(QStringLiteral("key")).toString(), QStringLiteral("bar"));
        QCOMPARE(groups.at(1).toMap().value(QStringLiteral("key")).toString(), QStringLiteral("nav"));
        QCOMPARE(groups.at(2).toMap().value(QStringLiteral("key")).toString(), QStringLiteral("row:0"));
        QCOMPARE(groups.at(3).toMap().value(QStringLiteral("key")).toString(), QStringLiteral("row:1"));
        QCOMPARE(groups.at(2).toMap().value(QStringLiteral("items")).toList().size(), 2);
        QCOMPARE(groups.at(3).toMap().value(QStringLiteral("items")).toList().size(), 1);

        // Screen scan groups organize visible cells row-by-row with stable keys
        const QVariantList fields = {
            QVariantMap{{QStringLiteral("row"), 0}, {QStringLiteral("column"), 0}},
            QVariantMap{{QStringLiteral("row"), 0}, {QStringLiteral("column"), 1}},
            QVariantMap{{QStringLiteral("row"), 1}, {QStringLiteral("column"), 0}}
        };
        const QVariantList cells = {
            QVariantMap{{QStringLiteral("row"), 0}, {QStringLiteral("col"), 0}, {QStringLiteral("label"), QStringLiteral("Yes")}, {QStringLiteral("hidden"), false}},
            QVariantMap{{QStringLiteral("row"), 0}, {QStringLiteral("col"), 1}, {QStringLiteral("label"), QStringLiteral("Hidden")}, {QStringLiteral("hidden"), true}},
            QVariantMap{{QStringLiteral("row"), 1}, {QStringLiteral("col"), 0}, {QStringLiteral("label"), QStringLiteral("No")}, {QStringLiteral("hidden"), false}}
        };
        const QVariantList screenGroups = controller.buildScreenScanGroups(fields, cells, QVariantMap{{QStringLiteral("showMessageBar"), true}}, 2);
        bool foundRow0 = false, foundRow1 = false;
        for (const auto& gv : screenGroups) {
            const QVariantMap gm = gv.toMap();
            if (gm.value(QStringLiteral("key")).toString() == QLatin1String("row:0")) {
                foundRow0 = true;
                // Hidden cell at (0,1) must be excluded
                QCOMPARE(gm.value(QStringLiteral("items")).toList().size(), 1);
                QCOMPARE(gm.value(QStringLiteral("items")).toList().first().toMap().value(QStringLiteral("key")).toString(), QStringLiteral("cell:0:0"));
            }
            if (gm.value(QStringLiteral("key")).toString() == QLatin1String("row:1")) {
                foundRow1 = true;
                QCOMPARE(gm.value(QStringLiteral("items")).toList().first().toMap().value(QStringLiteral("key")).toString(), QStringLiteral("cell:1:0"));
            }
        }
        QVERIFY(foundRow0 && foundRow1);
    }

    void messageBarScanTargetsFollowTheSavedActionList() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        composeTwoPartMessage(controller);

        const auto screen = [](const QStringList& actions, bool showMessageBar = true) {
            return QVariantMap{
                {QStringLiteral("showMessageBar"), showMessageBar},
                {QStringLiteral("messageBarActions"), actions}
            };
        };
        const auto scanBar = [&](const QVariantMap& settings) {
            return barScanActions(controller.buildScreenScanGroups({}, {}, settings, 1));
        };

        // A reordered subset keeps its order and omits Hold and Clear entirely.
        const QVariantMap subset = screen({QStringLiteral("DeleteLast"), QStringLiteral("Speak")});
        QCOMPARE(WingmateController::screenMessageBarActions(subset), (QStringList{QStringLiteral("deleteLast"), QStringLiteral("speak")}));
        QCOMPARE(scanBar(subset), (QStringList{QStringLiteral("deleteLast"), QStringLiteral("speak")}));

        // An intentionally empty list leaves no Message bar controls to scan.
        QCOMPARE(WingmateController::screenMessageBarActions(screen({})), QStringList{});
        QCOMPARE(scanBar(screen({})), QStringList{});

        // A hidden Message bar has no scan group, whatever its action list says.
        const QVariantMap hidden = screen({QStringLiteral("Clear")}, false);
        QCOMPARE(WingmateController::screenMessageBarActions(hidden), QStringList{});
        for (const QVariant& g : controller.buildScreenScanGroups({}, {}, hidden, 1)) {
            QVERIFY(g.toMap().value(QStringLiteral("key")).toString() != QLatin1String("bar"));
        }

        // Typing keeps its own controls, independent of any Screen.
        QCOMPARE(barScanActions(controller.buildTypingScanGroups({}, {}, 2)),
                 (QStringList{QStringLiteral("deleteLast"), QStringLiteral("clear"), QStringLiteral("hold"), QStringLiteral("speak")}));

        // The secondary-language control sits before them and is announced by name, not by tag.
        controller.updateSettings({{QStringLiteral("secondaryLanguage"), QStringLiteral("da-DK")}});
        QTRY_COMPARE(barScanActions(controller.buildTypingScanGroups({}, {}, 2)),
                     (QStringList{QStringLiteral("language"), QStringLiteral("deleteLast"), QStringLiteral("clear"), QStringLiteral("hold"), QStringLiteral("speak")}));
        const QVariantMap bar = controller.buildTypingScanGroups({}, {}, 2).first().toMap();
        QCOMPARE(bar.value(QStringLiteral("items")).toList().first().toMap().value(QStringLiteral("label")).toString(), QStringLiteral("dansk"));
        QCOMPARE(scanBar(subset), (QStringList{QStringLiteral("deleteLast"), QStringLiteral("speak")}));
    }

    void gazeSectionWarnsAndTurnsOffWingmateDwell() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("dwellToSelectMillis"), 600}});
        QTRY_COMPARE(controller.settings().value(QStringLiteral("dwellToSelectMillis")).toInt(), 600);

        const QString configPath = tmp.filePath(QStringLiteral("gaze.conf"));
        QSettings(configPath, QSettings::IniFormat).setValue(QStringLiteral("enabled"), true);
        // Not connected: the section must work without a running service.
        GazeControl gaze(configPath, QDBusConnection(QStringLiteral("gaze-section-no-bus")));
        const QUrl tab = QUrl::fromLocalFile(QFileInfo(QString::fromUtf8(__FILE__)).absolutePath()
                                             + QStringLiteral("/../qml/pages/settings/AccessibilitySettingsTab.qml"));
        auto load = [&](QQmlEngine& engine, QObject* gazeObject, QQuickWindow& window) {
            KLocalization::setupLocalizedContext(&engine);
            engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
            engine.rootContext()->setContextProperty(QStringLiteral("gaze"), gazeObject);
            QQmlComponent component(&engine, tab);
            auto* page = qobject_cast<QQuickItem*>(component.create());
            if (!page) qWarning() << component.errorString();
            if (page) {
                page->setParent(&window);
                page->setParentItem(window.contentItem());
                page->setSize(QSizeF(700, 900));
            }
            return page;
        };

        // Builds without the service show no Gaze section.
        {
            QQmlEngine engine;
            QQuickWindow window;
            QVERIFY(load(engine, nullptr, window));
            QTest::qWait(50);
            QVERIFY(!findNamed(window.contentItem(), QStringLiteral("gaze.section")));
        }

        QQmlEngine engine;
        QQuickWindow window;
        window.resize(700, 900);
        QVERIFY(load(engine, &gaze, window));
        window.show();
        QVERIFY(QTest::qWaitForWindowExposed(&window));
        QObject* turnOff = nullptr;
        QTRY_VERIFY((turnOff = findNamed(window.contentItem(), QStringLiteral("gaze.turnOffWingmateDwell"))));
        // Gaze clicks plus Wingmate's own dwell would select twice.
        QTRY_VERIFY(turnOff->property("visible").toBool());
        QVERIFY(QMetaObject::invokeMethod(turnOff, "clicked"));
        QTRY_COMPARE(controller.settings().value(QStringLiteral("dwellToSelectMillis")).toInt(), 0);
        QTRY_VERIFY(!turnOff->property("visible").toBool());
    }

    void messageBarRendersOnlyTheSavedActionsInOrder() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        composeTwoPartMessage(controller);

        QQmlEngine engine;
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
        QQmlComponent component(&engine, QUrl::fromLocalFile(
            QFileInfo(QString::fromUtf8(__FILE__)).absolutePath() + QStringLiteral("/../qml/components/MessageBar.qml")));
        std::unique_ptr<QObject> object(component.createWithInitialProperties({
            {QStringLiteral("actions"), QStringList{QStringLiteral("speak"), QStringLiteral("deleteLast")}}
        }));
        QVERIFY2(object, qPrintable(component.errorString()));
        auto* bar = qobject_cast<QQuickItem*>(object.get());
        QVERIFY(bar);

        QQuickWindow window;
        window.resize(900, 300);
        bar->setParentItem(window.contentItem());
        bar->setWidth(900);
        window.show();
        QVERIFY(QTest::qWaitForWindowExposed(&window));

        // Reordered subset: Speak before Delete Last; Clear, Hold and Pause are not created.
        QTRY_COMPARE(renderedBarControls(bar), (QStringList{QStringLiteral("speak"), QStringLiteral("deleteLast")}));

        // Delete Last removes only the last part of a multi-part Message.
        QObject* deleteLast = nullptr;
        for (QQuickItem* item : barControlItems(bar)) {
            if (item->objectName() == QLatin1String("messageBar.deleteLast")) deleteLast = item;
        }
        QVERIFY(deleteLast);
        QVERIFY(QMetaObject::invokeMethod(deleteLast, "clicked"));
        QTRY_COMPARE(messagePartCount(controller), 1);

        // A hidden Clear (or Hold) target cannot be triggered by scanning and must keep the Message.
        QVERIFY(QMetaObject::invokeMethod(bar, "triggerScannedAction", Q_ARG(QVariant, QStringLiteral("clear"))));
        QVERIFY(QMetaObject::invokeMethod(bar, "triggerScannedAction", Q_ARG(QVariant, QStringLiteral("hold"))));
        QTest::qWait(200);
        QCOMPARE(messagePartCount(controller), 1);
        QVERIFY(controller.session().value(QStringLiteral("heldText")).toString().isEmpty());

        // An empty list renders no controls; the Typing list renders its fixed set.
        bar->setProperty("actions", QStringList{});
        QTRY_COMPARE(renderedBarControls(bar), QStringList{});
        bar->setProperty("actions", WingmateController::typingMessageBarActions());
        QTRY_COMPARE(renderedBarControls(bar), WingmateController::typingMessageBarActions());

        // Scanning the secondary-language control tags the Message as a click does.
        controller.updateSettings({{QStringLiteral("secondaryLanguage"), QStringLiteral("da-DK")}});
        QTRY_COMPARE(controller.settings().value(QStringLiteral("secondaryLanguage")).toString(), QStringLiteral("da-DK"));
        QVERIFY(QMetaObject::invokeMethod(bar, "triggerScannedAction", Q_ARG(QVariant, QStringLiteral("language"))));
        QTRY_VERIFY(QJsonDocument::fromVariant(controller.session().value(QStringLiteral("activeMessage"))).toJson().contains("da-DK"));
    }

    void messageBarEditorSavesOrderEmptyAndDefaultsForOneScreen() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QTRY_VERIFY(controller.settings().value(QStringLiteral("welcomeFlowCompleted")).toBool());

        QString screenId;
        QString boardId;
        QObject::connect(&controller, &WingmateController::screenCreated, &controller, [&](const QString& sid, const QString& bid) {
            screenId = sid;
            boardId = bid;
        });
        controller.createScreen(QStringLiteral("Other"), 2, 2, QStringLiteral("Home"));
        QTRY_VERIFY(!screenId.isEmpty());
        const QString otherId = screenId;
        screenId.clear();
        controller.createScreen(QStringLiteral("Edited"), 2, 2, QStringLiteral("Home"));
        QTRY_VERIFY(!screenId.isEmpty());

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QTRY_VERIFY(!engine.rootObjects().isEmpty());
        QObject* window = engine.rootObjects().first();
        QVERIFY(QMetaObject::invokeMethod(window, "openScreenPage", Q_ARG(QVariant, screenId), Q_ARG(QVariant, boardId)));
        QTRY_COMPARE(controller.activeBoardId(), boardId);
        composeTwoPartMessage(controller);

        QObject* dialog = findNamed(window, QStringLiteral("messageBarActionsDialog"));
        QVERIFY(dialog);
        auto* screenBar = qobject_cast<QQuickItem*>(findNamed(window, QStringLiteral("screenMessageBar")));
        QVERIFY(screenBar);
        const auto savedActions = [&] {
            return controller.activeBoardSnapshot().value(QStringLiteral("settings")).toMap()
                .value(QStringLiteral("messageBarActions")).toStringList();
        };
        const auto scanOrder = [&] {
            return barScanActions(controller.buildScreenScanGroups({}, {}, controller.activeBoardSnapshot().value(QStringLiteral("settings")).toMap(), 1));
        };
        const auto openEditor = [&] {
            QVERIFY(QMetaObject::invokeMethod(dialog, "openFor", Q_ARG(QVariant, screenId), Q_ARG(QVariant, boardId)));
            QTRY_COMPARE(dialog->property("phase").toString(), QStringLiteral("ready"));
        };
        const auto saveEditor = [&] {
            QVERIFY(clickNamed(window, QStringLiteral("messageBarActionsSave")));
            QTRY_VERIFY(!dialog->property("opened").toBool());
        };
        const auto preview = [&] {
            return findNamed(window, QStringLiteral("messageBarActionsPreview"))->property("description").toString();
        };

        // A reply can beat the opening animation, before `opened` turns true. Offscreen there is no animation to race.
        dialog->setProperty("screenId", screenId);
        dialog->setProperty("phase", QStringLiteral("loading"));
        QVERIFY(!dialog->property("opened").toBool());
        emit controller.messageBarActionsLoaded({{QStringLiteral("boardSetId"), screenId}, {QStringLiteral("defaultActions"), QStringList{QStringLiteral("Speak")}}});
        QCOMPARE(dialog->property("phase").toString(), QStringLiteral("ready"));

        // Defaults: nothing saved on the Screen, Speak shown.
        openEditor();
        QVERIFY(dialog->property("usingDefaults").toBool());
        QCOMPARE(dialog->property("shown").toStringList(), QStringList{QStringLiteral("Speak")});
        QVERIFY(preview().contains(QStringLiteral("defaults")));

        // Add, reorder and remove with buttons only: Hold, Delete Last.
        QVERIFY(clickNamed(window, QStringLiteral("messageBarAdd_Hold")));
        QTRY_VERIFY(findNamed(window, QStringLiteral("messageBarAction_Hold")));
        QVERIFY(clickRowButton(window, QStringLiteral("Hold"), QStringLiteral("moveEarlier")));
        QVERIFY(clickNamed(window, QStringLiteral("messageBarAdd_DeleteLast")));
        QTRY_VERIFY(findNamed(window, QStringLiteral("messageBarAction_DeleteLast")));
        QVERIFY(clickRowButton(window, QStringLiteral("Speak"), QStringLiteral("remove")));
        QCOMPARE(dialog->property("shown").toStringList(), (QStringList{QStringLiteral("Hold"), QStringLiteral("DeleteLast")}));
        // Each action appears at most once: there is no Add button for an action already listed.
        QCOMPARE(dialog->property("available").toStringList(), (QStringList{QStringLiteral("Speak"), QStringLiteral("Clear")}));
        saveEditor();
        QTRY_COMPARE(savedActions(), (QStringList{QStringLiteral("Hold"), QStringLiteral("DeleteLast")}));
        QTRY_COMPARE(renderedBarControls(screenBar), (QStringList{QStringLiteral("hold"), QStringLiteral("deleteLast")}));
        QCOMPARE(scanOrder(), (QStringList{QStringLiteral("hold"), QStringLiteral("deleteLast")}));

        // Reopening shows the saved list as this Screen's own choice.
        openEditor();
        QVERIFY(!dialog->property("usingDefaults").toBool());
        QCOMPARE(dialog->property("shown").toStringList(), (QStringList{QStringLiteral("Hold"), QStringLiteral("DeleteLast")}));

        // Remove All saves an explicit empty list, distinct from the defaults.
        QVERIFY(clickNamed(window, QStringLiteral("messageBarActionsRemoveAll")));
        QVERIFY(preview().contains(QStringLiteral("no controls")));
        saveEditor();
        QTRY_COMPARE(savedActions(), QStringList{});
        QTRY_COMPARE(renderedBarControls(screenBar), QStringList{});
        QCOMPARE(scanOrder(), QStringList{});
        openEditor();
        QVERIFY(!dialog->property("usingDefaults").toBool());
        QCOMPARE(dialog->property("shown").toStringList(), QStringList{});

        // Restore Defaults goes back to inheriting Speak.
        QVERIFY(clickNamed(window, QStringLiteral("messageBarActionsRestoreDefaults")));
        QVERIFY(dialog->property("usingDefaults").toBool());
        saveEditor();
        QTRY_COMPARE(savedActions(), QStringList{QStringLiteral("Speak")});
        QTRY_COMPARE(renderedBarControls(screenBar), QStringList{QStringLiteral("speak")});

        // Cancel keeps what was saved.
        openEditor();
        QVERIFY(clickNamed(window, QStringLiteral("messageBarActionsRemoveAll")));
        QVERIFY(QMetaObject::invokeMethod(dialog, "close"));
        QTRY_VERIFY(!dialog->property("opened").toBool());
        QTest::qWait(200);
        QCOMPARE(savedActions(), QStringList{QStringLiteral("Speak")});

        // A locked Screen can be inspected but not changed.
        controller.toggleScreenLock(screenId);
        openEditor();
        QVERIFY(dialog->property("screenLocked").toBool());
        QVERIFY(!clickNamed(window, QStringLiteral("messageBarActionsRemoveAll")));
        QVERIFY(!dialog->property("canSave").toBool());
        QVERIFY(QMetaObject::invokeMethod(dialog, "close"));
        controller.toggleScreenLock(screenId);

        // Another Screen and Typing keep their own controls.
        QVERIFY(QMetaObject::invokeMethod(dialog, "openFor", Q_ARG(QVariant, otherId), Q_ARG(QVariant, boardId)));
        QTRY_COMPARE(dialog->property("phase").toString(), QStringLiteral("ready"));
        QVERIFY(dialog->property("usingDefaults").toBool());
        QVERIFY(QMetaObject::invokeMethod(dialog, "close"));
        QCOMPARE(WingmateController::typingMessageBarActions(),
                 (QStringList{QStringLiteral("deleteLast"), QStringLiteral("clear"), QStringLiteral("hold"),
                              QStringLiteral("pause"), QStringLiteral("speak")}));
    }


    void selectAndRestKeysFollowSharedAccessRules() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({
            {QStringLiteral("selectKeyBinding"), QStringLiteral("F8")},
            {QStringLiteral("restModeKeyBinding"), QStringLiteral("F7")}
        });
        QTRY_COMPARE(controller.accessRestKey(), QStringLiteral("F7"));
        QCOMPARE(controller.accessSelectKey(), QStringLiteral("F8"));

        QWindow window;
        QSignalSpy activated(&controller, &WingmateController::accessActivated);
        controller.accessTargetFocused(QStringLiteral("speak"));

        // One activation per press; key repeat and release are swallowed so the focused control never also fires.
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyPress, Qt::Key_F8));
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyPress, Qt::Key_F8, true));
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyRelease, Qt::Key_F8, true));
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyPress, Qt::Key_F8, true));
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyRelease, Qt::Key_F8));
        QCOMPARE(activated.size(), 1);
        QCOMPARE(activated.first().first().toString(), QStringLiteral("speak"));

        // Without a target the key keeps its ordinary meaning.
        controller.accessTargetBlurred(QStringLiteral("speak"));
        QVERIFY(!sendAccessKey(controller, window, QEvent::KeyPress, Qt::Key_F8));
        QVERIFY(!sendAccessKey(controller, window, QEvent::KeyRelease, Qt::Key_F8));
        controller.accessTargetFocused(QStringLiteral("speak"));

        // Rest blocks Select; a short press does not resume.
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyPress, Qt::Key_F7));
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyRelease, Qt::Key_F7));
        QVERIFY(controller.accessPaused());
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyPress, Qt::Key_F8));
        QVERIFY(controller.accessResumeHoldActive());
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyRelease, Qt::Key_F8));
        QVERIFY(controller.accessPaused());
        QVERIFY(!controller.accessResumeHoldActive());

        // Leaving the window mid-hold drops the press, so a late release cannot resume.
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyPress, Qt::Key_F8));
        QTest::qWait(2100);
        controller.resetAccessInput();
        QVERIFY(!controller.accessResumeHoldActive());
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyRelease, Qt::Key_F8));
        QVERIFY(controller.accessPaused());

        // A two-second hold resumes without activating the focused target.
        controller.accessTargetFocused(QStringLiteral("speak"));
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyPress, Qt::Key_F8));
        QTest::qWait(2100);
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyRelease, Qt::Key_F8));
        QVERIFY(!controller.accessPaused());
        QCOMPARE(activated.size(), 1);

        // Switch scanning owns Select while it runs.
        controller.updateSettings({{QStringLiteral("scanningEnabled"), true}});
        QTRY_VERIFY(controller.settings().value(QStringLiteral("scanningEnabled")).toBool());
        QVERIFY(!sendAccessKey(controller, window, QEvent::KeyPress, Qt::Key_F8));
        QVERIFY(!sendAccessKey(controller, window, QEvent::KeyRelease, Qt::Key_F8));
        QCOMPARE(activated.size(), 1);
    }

    void restPausesTheSelectKeyScanningFallsBackTo() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        QVERIFY(controller.accessSelectKey().isEmpty());
        controller.updateSettings({{QStringLiteral("scanningEnabled"), true}});
        QTRY_COMPARE(controller.accessSelectKey(), QStringLiteral("Space"));

        QWindow window;
        QSignalSpy activated(&controller, &WingmateController::accessActivated);
        controller.accessTargetFocused(QStringLiteral("speak"));
        controller.setAccessPaused(true);
        QVERIFY(controller.accessPaused());

        // A press while resting is swallowed, so it cannot click the focused control.
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyPress, Qt::Key_Space));
        QVERIFY(controller.accessResumeHoldActive());
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyRelease, Qt::Key_Space));
        QVERIFY(controller.accessPaused());

        QVERIFY(sendAccessKey(controller, window, QEvent::KeyPress, Qt::Key_Space));
        QTest::qWait(2100);
        QVERIFY(sendAccessKey(controller, window, QEvent::KeyRelease, Qt::Key_Space));
        QVERIFY(!controller.accessPaused());
        QCOMPARE(activated.size(), 0);
    }

    void spaceSelectKeepsTypingInTextFields() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("selectKeyBinding"), QStringLiteral("Space")}});
        QTRY_COMPARE(controller.accessSelectKey(), QStringLiteral("Space"));

        QQmlApplicationEngine engine;
        engine.loadData(R"(
            import QtQuick
            import QtQuick.Controls
            Window {
                visible: true
                width: 300; height: 200
                TextField { objectName: "field"; focus: true; anchors.fill: parent }
            })");
        QTRY_VERIFY(!engine.rootObjects().isEmpty());
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().first());
        QVERIFY(window);
        window->requestActivate();
        QVERIFY(QTest::qWaitForWindowActive(window));
        auto* field = window->findChild<QQuickItem*>(QStringLiteral("field"));
        QVERIFY(field);
        QTRY_VERIFY(field->hasActiveFocus());

        QSignalSpy activated(&controller, &WingmateController::accessActivated);
        controller.accessTargetEntered(QStringLiteral("phrase"));
        QTest::keyClick(window, Qt::Key_Space, Qt::NoModifier);
        QTRY_COMPARE(field->property("text").toString(), QStringLiteral(" "));
        QCOMPARE(activated.size(), 0);
    }

    void restCancelsDwellAndResumesFreshOverSpeak() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({
            {QStringLiteral("welcomeFlowCompleted"), true},
            {QStringLiteral("dwellToSelectMillis"), 600},
            {QStringLiteral("dwellRearmDelayMillis"), 0},
            {QStringLiteral("selectKeyBinding"), QStringLiteral("F8")},
            {QStringLiteral("restModeKeyBinding"), QStringLiteral("F7")}
        });
        QTRY_COMPARE(controller.accessRestKey(), QStringLiteral("F7"));
        controller.editMessageText(QStringLiteral("First message"));
        QTRY_COMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("First message"));
        controller.holdOrSwapMessage();
        QTRY_COMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("First message"));
        controller.editMessageText(QStringLiteral("Second message"));
        QTRY_COMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("Second message"));
        const auto messagesPreserved = [&] {
            return controller.session().value(QStringLiteral("activeText")).toString() == QStringLiteral("Second message")
                && controller.session().value(QStringLiteral("heldText")).toString() == QStringLiteral("First message");
        };

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().first());
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowExposed(window));
        auto* speak = findItem(window->contentItem(), QStringLiteral("messageBar.speak"));
        QVERIFY(speak);
        QTRY_VERIFY(speak->isVisible() && speak->isEnabled());
        auto* banner = findItem(window->contentItem(), QStringLiteral("restingBanner"));
        QVERIFY(banner);
        QVERIFY(!banner->isVisible());
        QSignalSpy speakClicks(speak, SIGNAL(clicked()));
        QQuickItem* speakDwell = nullptr;
        for (QQuickItem* child : speak->childItems()) {
            if (child->property("worksWhileResting").isValid()) speakDwell = child;
        }
        QVERIFY(speakDwell);
        const auto dwellProgress = [&] { return speakDwell->property("progress").toDouble(); };

        // Pause partway through a dwell on Speak: it must not fire while resting.
        const QPoint overSpeak = speak->mapToScene(QPointF(speak->width() / 2, speak->height() / 2)).toPoint();
        QTest::mouseMove(window, overSpeak);
        QTRY_VERIFY(dwellProgress() > 0.4);
        QTest::keyPress(window, Qt::Key_F7);
        QTest::keyRelease(window, Qt::Key_F7);
        QVERIFY(controller.accessPaused());
        QCOMPARE(dwellProgress(), 0.0);
        QTRY_VERIFY(banner->isVisible());
        QTest::qWait(900);
        QCOMPARE(speakClicks.size(), 0);

        // Hold Select to resume with the pointer still on Speak: no activation, and dwell restarts from zero.
        QTest::keyPress(window, Qt::Key_F8);
        QTest::qWait(2100);
        QTest::keyRelease(window, Qt::Key_F8);
        QVERIFY(!controller.accessPaused());
        QTRY_VERIFY(!banner->isVisible());
        QTRY_VERIFY(dwellProgress() > 0.0);
        QVERIFY(dwellProgress() < 0.9);
        QCOMPARE(speakClicks.size(), 0);
        QTest::mouseMove(window, QPoint(1, 1));
        QTRY_COMPARE(dwellProgress(), 0.0);
        QVERIFY(messagesPreserved());

        // The Rest control stays reachable in Focus Mode.
        QVERIFY(QMetaObject::invokeMethod(window, "setFocusMode", Q_ARG(QVariant, true)));
        auto* focusRest = findItem(window->contentItem(), QStringLiteral("focusRestButton"));
        QVERIFY(focusRest);
        QTRY_VERIFY(focusRest->isVisible());
        QVERIFY(QMetaObject::invokeMethod(focusRest, "clicked"));
        QVERIFY(controller.accessPaused());
        auto* resume = findItem(window->contentItem(), QStringLiteral("restingResumeButton"));
        QVERIFY(resume);
        QTRY_VERIFY(resume->isVisible());
        QVERIFY(QMetaObject::invokeMethod(resume, "clicked"));
        QVERIFY(!controller.accessPaused());
        QCOMPARE(speakClicks.size(), 0);
        QVERIFY(messagesPreserved());
    }



    void normalizedScanSelectKeyFallsBackCleanly() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());

        QCOMPARE(controller.normalizedScanSelectKey(), QStringLiteral("Space"));
        controller.updateSettings({{QStringLiteral("selectKeyBinding"), QStringLiteral("F8")}});
        QTRY_COMPARE(controller.normalizedScanSelectKey(), QStringLiteral("F8"));
        controller.updateSettings({{QStringLiteral("selectKeyBinding"), QStringLiteral("Return")}});
        QTRY_COMPARE(controller.normalizedScanSelectKey(), QStringLiteral("Return"));
        controller.updateSettings({{QStringLiteral("selectKeyBinding"), QStringLiteral("UnsupportedCrossPlatformKey")}});
        QTRY_COMPARE(controller.normalizedScanSelectKey(), QStringLiteral("Space"));
    }

    void pdfExporterClampsOutOfRangeCells() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        QJsonArray cells;
        cells.append(QJsonObject{
            {QStringLiteral("row"), -1}, {QStringLiteral("column"), 0},
            {QStringLiteral("rowSpan"), 1}, {QStringLiteral("columnSpan"), 1},
            {QStringLiteral("label"), QStringLiteral("Negative")}
        });
        cells.append(QJsonObject{
            {QStringLiteral("row"), 1}, {QStringLiteral("column"), 1},
            {QStringLiteral("rowSpan"), 10}, {QStringLiteral("columnSpan"), 10},
            {QStringLiteral("label"), QStringLiteral("Overspan")}
        });
        QJsonArray pages;
        pages.append(QJsonObject{
            {QStringLiteral("boardId"), QStringLiteral("b1")},
            {QStringLiteral("title"), QStringLiteral("Home")},
            {QStringLiteral("rows"), 2},
            {QStringLiteral("columns"), 2},
            {QStringLiteral("cells"), cells}
        });
        const QString pdfPath = tmp.path() + QStringLiteral("/clamped.pdf");
        QVERIFY(PdfExporter::exportScreenToPdf(QStringLiteral("Clamp Test"), pages, pdfPath));
        QVERIFY(QFileInfo(pdfPath).size() > 400);
    }

    void inspectorStylesFullSpanAndSpeaksWithItsLanguage() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        const auto path = qgetenv("PATH");
        const auto restorePath = qScopeGuard([path] { qputenv("PATH", path); });
        QFile synth(tmp.filePath("espeak-ng"));
        QVERIFY(synth.open(QIODevice::WriteOnly));
        synth.write(R"(#!/bin/sh
if [ "$1" = "--voices" ]; then
    printf 'Pty Language Age/Gender VoiceName\n5 en-US M Default\n5 da-DK F Danish\n'
else
    echo "$2" >> "$(dirname "$0")/voices"
fi
)");
        QVERIFY(synth.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        synth.close();
        QFile player(tmp.filePath("pw-play"));
        QVERIFY(player.open(QIODevice::WriteOnly));
        player.write("#!/bin/sh\nexit 0\n");
        QVERIFY(player.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        player.close();
        qputenv("PATH", tmp.path().toUtf8() + ":" + path);
        QFile fixture(tmp.filePath("span.obf"));
        QVERIFY(fixture.open(QIODevice::WriteOnly));
        fixture.write(R"({"format":"open-board-0.1","id":"span","name":"Span",
            "buttons":[{"id":"a","label":"A","vocalization":"Alpha"},{"id":"b","label":"B","actions":[":speak",":clear"]}],
            "grid":{"rows":1,"columns":3,"order":[["a","a","b"]]}})");
        fixture.close();
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{"welcomeFlowCompleted", true}});
        QTRY_VERIFY(controller.settings().value("welcomeFlowCompleted").toBool());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().value(0));
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowExposed(window));
        controller.importScreenFile(fixture.fileName());
        QTRY_VERIFY(!controller.activeBoardId().isEmpty());
        auto* page = window->property("activePage").value<QQuickItem*>();
        QVERIFY(page);
        controller.beginScreenEdit();
        QTRY_VERIFY(page->property("editMode").toBool() && !controller.changingScreenEdit());
        auto tile = [&] { return screenTile(page, 0, 0); };
        QTRY_VERIFY(tile() && tile()->isVisible());
        clickTile(tile());
        QTRY_COMPARE(page->property("selectedRow").toInt(), 0);
        auto* shape = page->findChild<QObject*>("buttonShape");
        auto* language = page->findChild<QObject*>("buttonLanguage");
        auto* border = page->findChild<QObject*>("buttonBorder");
        QVERIFY(shape && language && border);
        const QStringList shapes{"rounded", "square", "pill", "speech", "thought"};
        for (int i = 1; i < shapes.size(); ++i) {
            shape->setProperty("currentIndex", i);
            QVERIFY(QMetaObject::invokeMethod(shape, "activated", Q_ARG(int, i)));
            QTRY_VERIFY(tile() && tile()->property("buttonShape").toString() == shapes[i]);
            QVERIFY(tile()->width() >= 2 * screenTile(page, 0, 2)->width());
            QVERIFY(tile()->contains(QPointF(tile()->width() - 1, tile()->height() - 1)));
        }
        border->setProperty("color", QColor("#123456"));
        QTRY_VERIFY(tile() && tile()->property("customBorderColor").toString() == "#123456");
        language->setProperty("text", "da-DK");
        QVERIFY(QMetaObject::invokeMethod(language, "textEdited"));
        QVERIFY(QMetaObject::invokeMethod(language, "editingFinished"));
        QTRY_VERIFY(tile() && cellData(tile()).value("language").toString() == "da-DK");
        controller.finishScreenEdit(QStringLiteral("save"));
        QTRY_VERIFY(!page->property("editMode").toBool());
        QTRY_VERIFY(tile() && tile()->width() > 0);
        QTest::mouseClick(window, Qt::LeftButton, Qt::NoModifier,
                          tile()->mapToScene(QPointF(tile()->width() - 3, tile()->height() - 3)).toPoint());
        QTRY_COMPARE(controller.session().value("activeText").toString(), "A");
        auto voices = [&] {
            QFile log(tmp.filePath("voices"));
            return log.open(QIODevice::ReadOnly) ? log.readAll() : QByteArray();
        };
        QTRY_COMPARE(voices(), "Danish\n");
        clickTile(screenTile(page, 0, 2));
        QTRY_VERIFY(controller.session().value("activeText").toString().isEmpty());
        QTRY_COMPARE(voices(), "Danish\nDanish\n");
    }

    void keyboardUsesLivePredictionsForPointerAndSwitch() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        QFile dictionary(tmp.filePath("files/main_en_US.combined"));
        QVERIFY(dictionary.open(QIODevice::WriteOnly));
        dictionary.write("word=quick,f=200\n");
        dictionary.close();
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{"welcomeFlowCompleted", true}, {"scanningEnabled", true}, {"scanAutoAdvanceSeconds", 5}});
        QTRY_VERIFY(controller.settings().value("scanningEnabled").toBool());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().value(0));
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowExposed(window));
        controller.createKeyboardScreen("Keys", "qwerty");
        QTRY_VERIFY(!controller.activeBoardId().isEmpty());
        const auto rootId = controller.activeBoardId();
        auto* page = window->property("activePage").value<QQuickItem*>();
        QVERIFY(page);
        QTRY_VERIFY(page->property("scanningActive").toBool());
        auto tile = [&](int row, int col) { return screenTile(page, row, col); };
        auto text = [&] { return controller.session().value("activeText").toString(); };
        QTRY_VERIFY(tile(0, 0) && tile(0, 0)->isVisible());
        QVERIFY(tile(0, 2) && !tile(0, 2)->isVisible());
        controller.activateScreenButton(cellData(tile(0, 2)));
        QVERIFY(text().isEmpty());
        QTRY_VERIFY(tile(1, 0)->width() > 0);
        clickTile(tile(1, 0));
        QTRY_VERIFY(text() == "q");
        QTRY_VERIFY(tile(0, 0)->property("labelText").toString() == "quick");
        page->setProperty("scanGroupKey", "row:0");
        QTest::keyClick(window, Qt::Key_Space);
        QTRY_VERIFY(page->property("scanInGroup").toBool());
        QCOMPARE(page->property("scanItemKey").toString(), "cell:0:0");
        QTest::keyClick(window, Qt::Key_F9);
        QCOMPARE(page->property("scanItemKey").toString(), "cell:0:8"); // Skip the other three empty predictions.
        QTest::keyClick(window, Qt::Key_F9);
        QTest::keyClick(window, Qt::Key_F9);
        QCOMPARE(page->property("scanItemKey").toString(), "cell:0:0");
        QTest::keyClick(window, Qt::Key_Space);
        QTRY_VERIFY(text() == "quick");
        clickTile(tile(4, 1));
        clickTile(tile(1, 0));
        clickTile(tile(1, 10));
        QTRY_VERIFY(text() == "quick ");
        clickTile(tile(4, 0));
        QTRY_VERIFY(controller.activeBoardId() != rootId);
        controller.upsertButtonMap({{"row", 1}, {"col", 0}, {"label", "Root"}, {"actions", QStringList{":home"}}});
        QTRY_VERIFY(tile(1, 0) && tile(1, 0)->property("labelText").toString() == "Root");
        clickTile(tile(1, 0));
        QTRY_COMPARE(controller.activeBoardId(), rootId);
        QVERIFY(controller.boardStack().isEmpty());
        QVERIFY(controller.typing().value("history").toList().isEmpty());
    }

    void templateScreensAreIndependentWorkingCopies() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        // Stub synthesis and playback so Say never reaches a desktop audio sink.
        const QByteArray path = qgetenv("PATH");
        const auto restorePath = qScopeGuard([path] { qputenv("PATH", path); });
        for (const auto* name : {"espeak-ng", "pw-play"}) {
            QFile stub(tmp.filePath(name));
            QVERIFY(stub.open(QIODevice::WriteOnly));
            stub.write("#!/bin/sh\nexit 0\n");
            QVERIFY(stub.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        }
        qputenv("PATH", tmp.path().toUtf8() + ":" + path);
        const QString profile = tmp.filePath("profile");
        QMap<QString, QStringList> created;
        {
            WingmateController controller(profile);
            controller.bootstrap();
            QTRY_VERIFY(controller.bootstrapped());
            controller.updateSettings({{"welcomeFlowCompleted", true}});
            QTRY_VERIFY(controller.settings().value("welcomeFlowCompleted").toBool());
            QQmlApplicationEngine engine;
            loadMainWindow(engine, controller);
            auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().value(0));
            QVERIFY(window);
            QVERIFY(QTest::qWaitForWindowExposed(window));
            auto text = [&] { return controller.session().value("activeText").toString(); };
            auto page = [&] { return window->property("activePage").value<QQuickItem*>(); };
            auto tile = [&](int row, int col) { return screenTile(page(), row, col); };
            auto pageOf = [&](const QString& screenId) { return screenPages(controller).value(screenId); };
            QString screenId;
            QObject::connect(&controller, &WingmateController::screenCreated, &controller,
                             [&](const QString& id, const QString&) { screenId = id; });
            controller.editMessageText("Draft stays");
            QTRY_COMPARE(text(), QStringLiteral("Draft stays"));

            // Cancelling the dialog creates nothing; accepting creates the chosen template.
            QVERIFY(QMetaObject::invokeMethod(window, "openScreensWorkspace"));
            QTRY_VERIFY(page() && page()->findChild<QObject*>("newScreenDialog"));
            auto* dialog = page()->findChild<QObject*>("newScreenDialog");
            auto chooseCalculator = [&] {
                QVERIFY(QMetaObject::invokeMethod(dialog, "open"));
                QTRY_VERIFY(dialog->property("opened").toBool());
                auto* option = namedItem(dialog->property("contentItem").value<QQuickItem*>(), "newScreenTemplate-calculator");
                QVERIFY(option);
                QVERIFY(!option->property("description").toString().isEmpty());
                QTest::mouseClick(window, Qt::LeftButton, Qt::NoModifier, option->mapToScene(option->boundingRect().center()).toPoint());
                QTRY_COMPARE(page()->property("newScreenTemplate").toString(), QStringLiteral("calculator"));
            };
            chooseCalculator();
            QVERIFY(QMetaObject::invokeMethod(dialog, "reject"));
            QTRY_VERIFY(!dialog->property("opened").toBool());
            QTest::qWait(200);
            QVERIFY(controller.screens().isEmpty());
            chooseCalculator();
            QVERIFY(QMetaObject::invokeMethod(dialog, "accept"));
            QTRY_VERIFY(!screenId.isEmpty());
            const QString calcA = screenId;
            QTRY_COMPARE(controller.activeBoardId(), pageOf(calcA).value(0));
            QCOMPARE(text(), QStringLiteral("Draft stays"));

            // Calculator: clear, enter a calculation in math mode and follow its mode links.
            QTRY_VERIFY(tile(1, 0) && tile(1, 0)->isVisible());
            clickTile(tile(1, 0)); // C
            QTRY_VERIFY(text().isEmpty());
            for (const auto& [row, col] : {std::pair{2, 0}, {4, 4}, {4, 1}, {1, 5}}) clickTile(tile(row, col)); // 7 + 2 =
            QTRY_COMPARE(text(), QStringLiteral("7+2="));
            for (const auto& part : controller.session().value("activeMessage").toMap().value("parts").toList()) {
                QVERIFY(part.toMap().value("mathMode").toBool());
            }
            clickTile(tile(0, 2)); // Scientific
            QTRY_COMPARE(controller.activeBoardId(), pageOf(calcA).value(1));
            clickTile(tile(0, 4)); // Engineering
            QTRY_COMPARE(controller.activeBoardId(), pageOf(calcA).value(2));

            screenId.clear();
            controller.createCalculatorScreen("Calculator 2");
            QTRY_VERIFY(!screenId.isEmpty());
            const QString calcB = screenId;
            QTRY_COMPARE(controller.activeBoardId(), pageOf(calcB).value(0));
            QTRY_VERIFY(tile(0, 4) && tile(0, 4)->isVisible());
            clickTile(tile(0, 4));
            QTRY_COMPARE(controller.activeBoardId(), pageOf(calcB).value(2));
            clickTile(tile(0, 0));
            QTRY_COMPARE(controller.activeBoardId(), pageOf(calcB).value(0));
            QCOMPARE(text(), QStringLiteral("7+2="));

            // Alphabetical keyboard: spell, shift, switch to symbols and Say.
            QStringList keyboards;
            for (const auto* name : {"ABC 1", "ABC 2"}) {
                screenId.clear();
                controller.createKeyboardScreen(name, "alphabetical");
                QTRY_VERIFY(!screenId.isEmpty());
                keyboards << screenId;
            }
            const QString abcA = keyboards.first();
            controller.openScreen(abcA);
            QTRY_COMPARE(controller.activeBoardId(), pageOf(abcA).value(0));
            QTRY_VERIFY(tile(0, 8) && tile(0, 8)->isVisible());
            clickTile(tile(0, 8)); // Delete
            QTRY_VERIFY(text().isEmpty());
            clickTile(tile(1, 0)); // a
            clickTile(tile(4, 0)); // Shift
            QTRY_COMPARE(controller.activeBoardId(), pageOf(abcA).value(1));
            clickTile(tile(1, 1)); // B
            clickTile(tile(4, 10)); // 123
            QTRY_COMPARE(controller.activeBoardId(), pageOf(abcA).value(2));
            clickTile(tile(1, 0)); // 1
            QTRY_COMPARE(text(), QStringLiteral("aB1"));
            clickTile(tile(0, 9)); // Say
            QTRY_VERIFY(!controller.typing().value("history").toList().isEmpty());
            QCOMPARE(controller.typing().value("history").toList().first().toMap().value("text").toString(), QStringLiteral("aB1"));
            clickTile(tile(4, 0)); // ABC
            QTRY_COMPARE(controller.activeBoardId(), pageOf(abcA).value(0));

            created = screenPages(controller);
            QCOMPARE(created.size(), 4);
            QSet<QString> allPages;
            for (const auto& pages : created) {
                QCOMPARE(pages.size(), 3);
                for (const auto& id : pages) allPages.insert(id);
            }
            QCOMPARE(allPages.size(), 12);
        }

        WingmateController reopened(profile);
        reopened.bootstrap();
        QTRY_VERIFY(reopened.bootstrapped());
        QCOMPARE(screenPages(reopened), created);
    }

    void importedActionsSpeakEachIntermediateMessageOnce() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        // Stub synthesis and playback so this test never reaches a desktop audio sink.
        const QByteArray path = qgetenv("PATH");
        const auto restorePath = qScopeGuard([path] { qputenv("PATH", path); });
        for (const auto* name : {"espeak-ng", "pw-play"}) {
            QFile stub(tmp.filePath(name));
            QVERIFY(stub.open(QIODevice::WriteOnly));
            stub.write("#!/bin/sh\nexit 0\n");
            QVERIFY(stub.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        }
        qputenv("PATH", tmp.path().toUtf8() + ":" + path);
        QFile fixture(tmp.filePath("actions.obf"));
        QVERIFY(fixture.open(QIODevice::WriteOnly));
        fixture.write(R"({"format":"open-board-0.1","id":"fixture","name":"Actions",
            "buttons":[{"id":"run","label":"Wrong","action":":stop",
                        "actions":["+ab",":future",":backspace","+c",":speak","+d",":speak","+!"]},
                       {"id":"swap","label":"Swap","actions":[":hold-message",":wrap=[|] "]},
                       {"id":"exit","label":"Exit","actions":[":pause",":resume",":stop",":clear",":native-keyboard"]},
                       {"id":"unknown","label":"Wrong","action":":future"}],
            "grid":{"rows":4,"columns":1,"order":[["run"],["swap"],["exit"],["unknown"]]}})");
        fixture.close();
        WingmateController controller(tmp.path());
        QFile dictionary(tmp.filePath("files/main_en_US.combined"));
        QVERIFY(dictionary.open(QIODevice::WriteOnly));
        dictionary.write("word=quick,f=200\n");
        dictionary.close();
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{"welcomeFlowCompleted", true}, {"scanningEnabled", true}, {"scanAutoAdvanceSeconds", 5}});
        QTRY_VERIFY(controller.settings().value("scanningEnabled").toBool());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().value(0));
        QVERIFY(window);
        controller.importScreenFile(fixture.fileName());
        QTRY_VERIFY(!controller.activeBoardId().isEmpty());
        auto* page = window->property("activePage").value<QQuickItem*>();
        QVERIFY(page);
        QTRY_VERIFY(page->property("scanningActive").toBool());
        auto text = [&] { return controller.session().value("activeText").toString(); };
        auto history = [&] { return controller.typing().value("history").toList(); };
        page->setProperty("scanGroupKey", "row:0");
        QTest::keyClick(window, Qt::Key_Space);
        QTRY_VERIFY(text() == "acd!");
        QTRY_COMPARE(history().size(), 2);
        QVERIFY(history().first().toMap().value("text").toString() == "acd");
        QVERIFY(history().last().toMap().value("text").toString() == "ac");
        clickTile(screenTile(page, 3, 0)); // An unsupported action must never insert the label.
        clickTile(screenTile(page, 1, 0));
        QTRY_VERIFY(text() == "[text] ");
        QVERIFY(controller.session().value("heldText").toString() == "acd!");
        clickTile(screenTile(page, 2, 0));
        QTRY_COMPARE(window->property("currentWorkspace").toString(), "typing");
        QTRY_VERIFY(text().isEmpty());
        QCOMPARE(history().size(), 2);
    }

    void typingActionStripEditsTheSelectionAndFollowsTheVoice() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        // Stub synthesis and playback; the speech stub records what the offline voice receives.
        const QByteArray path = qgetenv("PATH");
        const auto restorePath = qScopeGuard([path] { qputenv("PATH", path); });
        const QString spokenPath = tmp.filePath("spoken.txt");
        const QMap<QString, QByteArray> stubs{
            {"espeak-ng", "#!/bin/sh\ncase \"$*\" in *--stdin*) cat >> '" + spokenPath.toUtf8() + "'; echo >> '" + spokenPath.toUtf8() + "';; esac\nexit 0\n"},
            {"pw-play", "#!/bin/sh\nexit 0\n"},
        };
        for (auto it = stubs.cbegin(); it != stubs.cend(); ++it) {
            QFile stub(tmp.filePath(it.key()));
            QVERIFY(stub.open(QIODevice::WriteOnly));
            stub.write(it.value());
            QVERIFY(stub.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        }
        qputenv("PATH", tmp.path().toUtf8() + ":" + path);

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{"welcomeFlowCompleted", true}});
        QTRY_VERIFY(controller.settings().value("welcomeFlowCompleted").toBool());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().value(0));
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowExposed(window));
        auto* page = window->property("activePage").value<QQuickItem*>();
        QVERIFY(page);
        QTRY_VERIFY(!controller.typingStripActions().isEmpty());
        auto* composer = namedItem(page, "messageComposer");
        QVERIFY(composer);
        auto button = [&](const QString& id) { return namedItem(page, "typingAction:" + id); };
        auto text = [&] { return controller.session().value("activeText").toString(); };
        auto click = [&](const QString& id) {
            auto* target = button(id);
            QVERIFY(target && target->isVisible() && target->isEnabled());
            QTest::mouseClick(window, Qt::LeftButton, Qt::NoModifier, target->mapToScene(target->boundingRect().center()).toPoint());
        };

        controller.editMessageText("Say hej now");
        QTRY_COMPARE(composer->property("text").toString(), "Say hej now");
        QTRY_VERIFY(button("typing:ssml:pause-05"));
        QVERIFY(!button("typing:ssml:emphasis-strong"));
        QVERIFY(!button("typing:tag:whispers"));
        QVERIFY(!button("typing:playback:hold")); // The Message bar already offers Hold.

        QMetaObject::invokeMethod(composer, "select", 4, 7);
        click("typing:ssml:pause-05");
        QTRY_COMPARE(text(), "Say [0.5s] hej now");
        QTRY_COMPARE(composer->property("cursorPosition").toInt(), 11);

        controller.setTtsEngine("AZURE_USER_RESOURCE");
        QTRY_VERIFY(button("typing:ssml:emphasis-strong"));
        QCOMPARE(button("typing:ssml:emphasis-strong")->property("text").toString(), "Strong");
        QMetaObject::invokeMethod(composer, "select", 15, 18);
        click("typing:ssml:emphasis-strong");
        QTRY_COMPARE(text(), R"(Say [0.5s] hej <emphasis level="strong">now</emphasis>)");

        const QString spell = R"(<say-as interpret-as="spell-out">)";
        QMetaObject::invokeMethod(composer, "select", 0, 0);
        click("typing:ssml:spell");
        QTRY_VERIFY(text().startsWith(spell + "</say-as>Say"));
        QTRY_COMPARE(composer->property("cursorPosition").toInt(), spell.size());

        // Switching to the offline voice mid-draft hides Azure markup and never speaks it.
        controller.setTtsEngine("SYSTEM");
        QTRY_VERIFY(!button("typing:ssml:emphasis-strong"));
        controller.speakActiveMessage();
        QTRY_COMPARE(controller.typing().value("history").toList().size(), 1);
        auto spoken = [&] {
            QFile file(spokenPath);
            return file.open(QIODevice::ReadOnly) ? QString::fromUtf8(file.readAll()).split('\n', Qt::SkipEmptyParts) : QStringList();
        };
        QTRY_COMPARE(spoken(), QStringList({"Say", "hej now"}));
        QVERIFY(text().startsWith(spell)); // Speaking keeps the editable draft.

        // Switch access reaches the strip as its own group.
        controller.updateSettings({{"scanningEnabled", true}, {"scanAutoAdvanceSeconds", 5}});
        QTRY_VERIFY(page->property("scanningActive").toBool());
        page->setProperty("scanGroupKey", "actions");
        QTest::keyClick(window, Qt::Key_Space);
        QTRY_VERIFY(page->property("scanInGroup").toBool());
        QCOMPARE(page->property("scanItemKey").toString(), "action:typing:ssml:pause-05");
    }

    void pageReturnAfterButtonSelection_data() {
        QTest::addColumn<QString>("behavior");
        QTest::addColumn<bool>("viaSwitch");
        QTest::addColumn<QString>("expectedPage");
        QTest::addColumn<QStringList>("expectedStack");
        for (const bool viaSwitch : {false, true}) {
            const char* input = viaSwitch ? "switch" : "pointer";
            QTest::addRow("%s previous", input) << QStringLiteral("Previous") << viaSwitch << QStringLiteral("B") << QStringList{QStringLiteral("A")};
            QTest::addRow("%s start page", input) << QStringLiteral("StartPage") << viaSwitch << QStringLiteral("A") << QStringList{};
            QTest::addRow("%s stay", input) << QStringLiteral("Stay") << viaSwitch << QStringLiteral("C") << QStringList{QStringLiteral("A"), QStringLiteral("B")};
        }
    }

    // A → B → C, then select an ordinary Button on C by pointer or switch. The Screen
    // default is Start Page, so B's link proves direct links still open their destination;
    // C's own choice decides where the selection returns.
    void pageReturnAfterButtonSelection() {
        QFETCH(QString, behavior);
        QFETCH(bool, viaSwitch);
        QFETCH(QString, expectedPage);
        QFETCH(QStringList, expectedStack);

        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        QString screenId;
        QMap<QString, QString> pageIds;
        {
            AudioSpeechEngine audio;
            CoreBridge core(tmp.path(), &audio);
            QVERIFY(core.isValid());
            const auto created = core.call(QStringLiteral("screens.create"), {
                {QStringLiteral("name"), QStringLiteral("Return")}, {QStringLiteral("rows"), 2},
                {QStringLiteral("columns"), 2}, {QStringLiteral("rootBoardName"), QStringLiteral("A")}
            });
            QVERIFY2(created.ok, qPrintable(created.errorMessage));
            const QJsonObject boardSet = created.data.toObject().value(QStringLiteral("boardSet")).toObject();
            screenId = boardSet.value(QStringLiteral("id")).toString();
            pageIds[QStringLiteral("A")] = boardSet.value(QStringLiteral("rootBoardId")).toString();
            for (const QString name : {QStringLiteral("B"), QStringLiteral("C")}) {
                const auto page = core.call(QStringLiteral("screens.addPage"), {
                    {QStringLiteral("boardSetId"), screenId}, {QStringLiteral("name"), name}
                });
                QVERIFY2(page.ok, qPrintable(page.errorMessage));
                pageIds[name] = page.data.toObject().value(QStringLiteral("board")).toObject().value(QStringLiteral("id")).toString();
            }
            const auto putButton = [&](const QString& page, const QString& label, const QString& linkedPage) {
                const auto r = core.call(QStringLiteral("screens.upsertButton"), {
                    {QStringLiteral("boardId"), pageIds[page]}, {QStringLiteral("row"), 0}, {QStringLiteral("col"), 0},
                    {QStringLiteral("label"), label}, {QStringLiteral("linkedBoardId"), pageIds.value(linkedPage)}
                });
                QVERIFY2(r.ok, qPrintable(r.errorMessage));
            };
            putButton(QStringLiteral("A"), QStringLiteral("to B"), QStringLiteral("B"));
            putButton(QStringLiteral("B"), QStringLiteral("to C"), QStringLiteral("C"));
            putButton(QStringLiteral("C"), QStringLiteral("water"), QString());
            const auto setSettings = [&](bool forPage, const QJsonObject& patch) {
                QJsonObject params = patch;
                params[QStringLiteral("boardSetId")] = screenId;
                params[QStringLiteral("boardId")] = pageIds[QStringLiteral("C")];
                params[QStringLiteral("forPage")] = forPage;
                const auto r = core.call(QStringLiteral("screens.updateSettings"), params);
                QVERIFY2(r.ok, qPrintable(r.errorMessage));
            };
            // AddOnly keeps the test silent while still composing the selection.
            setSettings(false, {{QStringLiteral("returnBehavior"), QStringLiteral("StartPage")},
                                {QStringLiteral("activationBehavior"), QStringLiteral("AddOnly")}});
            setSettings(true, {{QStringLiteral("returnBehavior"), behavior}});
        }
        const auto pageName = [&](const QString& id) { return pageIds.key(id); };
        const auto stackNames = [&](const QStringList& ids) {
            QStringList names;
            for (const auto& id : ids) names.append(pageName(id));
            return names;
        };

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QTRY_VERIFY(controller.settings().value(QStringLiteral("welcomeFlowCompleted")).toBool());

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QTRY_VERIFY(!engine.rootObjects().isEmpty());
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().first());
        QVERIFY(window);
        QVERIFY(QMetaObject::invokeMethod(window, "openScreenPage", Q_ARG(QVariant, screenId), Q_ARG(QVariant, pageIds[QStringLiteral("A")])));
        QTRY_COMPARE(pageName(controller.activeBoardId()), QStringLiteral("A"));
        QVERIFY(QTest::qWaitForWindowExposed(window));

        // Select the Button at the top-left of the visible Page exactly as each input does.
        const auto select = [&](bool useSwitch) {
            QObject* pageStack = window->property("pageStack").value<QObject*>();
            QObject* page = pageStack ? pageStack->property("currentItem").value<QObject*>() : nullptr;
            QVERIFY(page);
            if (useSwitch) {
                const QVariant scanItem = QVariantMap{
                    {QStringLiteral("kind"), QStringLiteral("field")}, {QStringLiteral("fieldIndex"), 0}};
                QVERIFY(QMetaObject::invokeMethod(page, "triggerScanItem", Q_ARG(QVariant, scanItem)));
                return;
            }
            const QString label = controller.activeBoardSnapshot().value(QStringLiteral("cells")).toList()
                .value(0).toMap().value(QStringLiteral("label")).toString();
            QQuickItem* tile = nullptr;
            QTRY_VERIFY([&] {
                QList<QQuickItem*> queue{qobject_cast<QQuickItem*>(page)};
                while (!queue.isEmpty()) {
                    QQuickItem* item = queue.takeFirst();
                    if (!item || !item->isVisible()) continue;
                    if (item->width() > 0
                        && item->property("cellData").toMap().value(QStringLiteral("label")).toString() == label) {
                        tile = item;
                        return true;
                    }
                    queue.append(item->childItems());
                }
                return false;
            }());
            // Wait for the Page to finish sliding in; Kirigami disables it until then.
            QTRY_VERIFY(tile->isEnabled() && window->contentItem()->contains(tile->mapToScene(QPointF(0, 0))));
            const QPoint center = tile->mapToScene(QPointF(tile->width() / 2, tile->height() / 2)).toPoint();
            QTest::mouseClick(window, Qt::LeftButton, {}, center);
        };

        select(viaSwitch);
        QTRY_COMPARE(pageName(controller.activeBoardId()), QStringLiteral("B"));
        select(viaSwitch);
        QTRY_COMPARE(pageName(controller.activeBoardId()), QStringLiteral("C"));
        QCOMPARE(stackNames(controller.boardStack()), (QStringList{QStringLiteral("A"), QStringLiteral("B")}));

        select(viaSwitch);
        QTRY_COMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("water"));
        QTRY_COMPARE(pageName(controller.activeBoardId()), expectedPage);
        QTRY_COMPARE(stackNames(controller.boardStack()), expectedStack);
        // Nothing moves later on its own, and the word is composed exactly once.
        QTest::qWait(200);
        QCOMPARE(pageName(controller.activeBoardId()), expectedPage);
        QCOMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("water"));

        // Back walks the remaining history.
        QStringList remaining = expectedStack;
        while (!remaining.isEmpty()) {
            const QString previous = remaining.takeLast();
            controller.navigateBackBoard();
            QTRY_COMPARE(pageName(controller.activeBoardId()), previous);
            QCOMPARE(stackNames(controller.boardStack()), remaining);
        }
    }

    void stayHereKeepsPageForSeveralSelections_data() {
        QTest::addColumn<bool>("viaSwitch");
        QTest::addRow("pointer") << false;
        QTest::addRow("switch") << true;
    }

    // A → B → C where B returns to the Start Page and C to the Previous Page. Stay Here on C
    // keeps two selections there, an explicit link still leaves, and the revisit returns as usual.
    void stayHereKeepsPageForSeveralSelections() {
        QFETCH(bool, viaSwitch);

        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        QString screenId;
        QMap<QString, QString> pageIds;
        {
            AudioSpeechEngine audio;
            CoreBridge core(tmp.path(), &audio);
            QVERIFY(core.isValid());
            const auto created = core.call(QStringLiteral("screens.create"), {
                {QStringLiteral("name"), QStringLiteral("Stay")}, {QStringLiteral("rows"), 2},
                {QStringLiteral("columns"), 2}, {QStringLiteral("rootBoardName"), QStringLiteral("A")}
            });
            QVERIFY2(created.ok, qPrintable(created.errorMessage));
            const QJsonObject boardSet = created.data.toObject().value(QStringLiteral("boardSet")).toObject();
            screenId = boardSet.value(QStringLiteral("id")).toString();
            pageIds[QStringLiteral("A")] = boardSet.value(QStringLiteral("rootBoardId")).toString();
            for (const QString name : {QStringLiteral("B"), QStringLiteral("C")}) {
                const auto page = core.call(QStringLiteral("screens.addPage"), {
                    {QStringLiteral("boardSetId"), screenId}, {QStringLiteral("name"), name}
                });
                QVERIFY2(page.ok, qPrintable(page.errorMessage));
                pageIds[name] = page.data.toObject().value(QStringLiteral("board")).toObject().value(QStringLiteral("id")).toString();
            }
            const auto putButton = [&](const QString& page, int row, int col, const QString& label, const QString& linkedPage) {
                const auto r = core.call(QStringLiteral("screens.upsertButton"), {
                    {QStringLiteral("boardId"), pageIds[page]}, {QStringLiteral("row"), row}, {QStringLiteral("col"), col},
                    {QStringLiteral("label"), label}, {QStringLiteral("linkedBoardId"), pageIds.value(linkedPage)}
                });
                QVERIFY2(r.ok, qPrintable(r.errorMessage));
            };
            putButton(QStringLiteral("A"), 0, 0, QStringLiteral("to B"), QStringLiteral("B"));
            putButton(QStringLiteral("B"), 0, 0, QStringLiteral("to C"), QStringLiteral("C"));
            putButton(QStringLiteral("B"), 0, 1, QStringLiteral("hi"), QString());
            putButton(QStringLiteral("C"), 0, 0, QStringLiteral("water"), QString());
            putButton(QStringLiteral("C"), 0, 1, QStringLiteral("juice"), QString());
            putButton(QStringLiteral("C"), 1, 0, QStringLiteral("to A"), QStringLiteral("A"));
            const auto setSettings = [&](bool forPage, const QJsonObject& patch) {
                QJsonObject params = patch;
                params[QStringLiteral("boardSetId")] = screenId;
                params[QStringLiteral("boardId")] = pageIds[QStringLiteral("C")];
                params[QStringLiteral("forPage")] = forPage;
                const auto r = core.call(QStringLiteral("screens.updateSettings"), params);
                QVERIFY2(r.ok, qPrintable(r.errorMessage));
            };
            // AddOnly keeps the test silent while still composing the selection.
            setSettings(false, {{QStringLiteral("returnBehavior"), QStringLiteral("StartPage")},
                                {QStringLiteral("activationBehavior"), QStringLiteral("AddOnly")}});
            setSettings(true, {{QStringLiteral("returnBehavior"), QStringLiteral("Previous")}});
        }
        const auto pageName = [&](const QString& id) { return pageIds.key(id); };
        const auto stackNames = [&](const QStringList& ids) {
            QStringList names;
            for (const auto& id : ids) names.append(pageName(id));
            return names;
        };

        {
            WingmateController controller(tmp.path());
            controller.bootstrap();
            QTRY_VERIFY(controller.bootstrapped());
            controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
            QTRY_VERIFY(controller.settings().value(QStringLiteral("welcomeFlowCompleted")).toBool());

            QQmlApplicationEngine engine;
            loadMainWindow(engine, controller);
            QTRY_VERIFY(!engine.rootObjects().isEmpty());
            auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().first());
            QVERIFY(window);
            QVERIFY(QMetaObject::invokeMethod(window, "openScreenPage", Q_ARG(QVariant, screenId), Q_ARG(QVariant, pageIds[QStringLiteral("A")])));
            QTRY_COMPARE(pageName(controller.activeBoardId()), QStringLiteral("A"));
            QVERIFY(QTest::qWaitForWindowExposed(window));

            const auto currentPage = [&]() -> QQuickItem* {
                QObject* pageStack = window->property("pageStack").value<QObject*>();
                return pageStack ? pageStack->property("currentItem").value<QQuickItem*>() : nullptr;
            };
            const auto findVisible = [](QQuickItem* root, const std::function<bool(QQuickItem*)>& matches) -> QQuickItem* {
                QList<QQuickItem*> queue{root};
                while (!queue.isEmpty()) {
                    QQuickItem* item = queue.takeFirst();
                    if (!item || !item->isVisible()) continue;
                    if (item->width() > 0 && matches(item)) return item;
                    queue.append(item->childItems());
                }
                return nullptr;
            };
            const auto click = [&](QQuickItem* item) {
                // Wait for the Page to finish sliding in; Kirigami disables it until then.
                QTRY_VERIFY(item->isEnabled() && window->contentItem()->contains(item->mapToScene(QPointF(0, 0))));
                QTest::mouseClick(window, Qt::LeftButton, {}, item->mapToScene(QPointF(item->width() / 2, item->height() / 2)).toPoint());
            };
            const auto stayButton = [&]() {
                return findVisible(currentPage(), [](QQuickItem* item) {
                    const QString text = item->property("text").toString();
                    return text == QStringLiteral("Stay Here") || text == QStringLiteral("Staying Here");
                });
            };
            // The nav scan item a switch user would reach, if offered.
            const auto stayScanItem = [&]() {
                for (const auto& group : currentPage()->property("scanGroups").toList()) {
                    for (const auto& item : group.toMap().value(QStringLiteral("items")).toList()) {
                        if (item.toMap().value(QStringLiteral("key")).toString() == QStringLiteral("nav:stayHere")) return item.toMap();
                    }
                }
                return QVariantMap{};
            };
            // Select a Button on the visible Page exactly as each input does.
            const auto select = [&](const QString& label) {
                QQuickItem* page = currentPage();
                QVERIFY(page);
                if (viaSwitch) {
                    const QVariantList cells = controller.activeBoardSnapshot().value(QStringLiteral("cells")).toList();
                    const QVariantList fields = controller.activeBoardSnapshot().value(QStringLiteral("fieldItems")).toList();
                    int fieldIndex = -1;
                    for (const auto& c : cells) {
                        const QVariantMap cell = c.toMap();
                        if (cell.value(QStringLiteral("label")).toString() != label) continue;
                        for (int i = 0; i < fields.size(); ++i) {
                            const QVariantMap f = fields.at(i).toMap();
                            if (f.value(QStringLiteral("row")) == cell.value(QStringLiteral("row"))
                                && f.value(QStringLiteral("column")) == cell.value(QStringLiteral("col"))) fieldIndex = i;
                        }
                    }
                    QVERIFY2(fieldIndex >= 0, qPrintable(label));
                    const QVariant scanItem = QVariantMap{
                        {QStringLiteral("kind"), QStringLiteral("field")}, {QStringLiteral("fieldIndex"), fieldIndex}};
                    QVERIFY(QMetaObject::invokeMethod(page, "triggerScanItem", Q_ARG(QVariant, scanItem)));
                    return;
                }
                QQuickItem* tile = nullptr;
                QTRY_VERIFY((tile = findVisible(page, [&](QQuickItem* item) {
                    return item->property("cellData").toMap().value(QStringLiteral("label")).toString() == label;
                })));
                click(tile);
            };
            const auto toggleStay = [&]() {
                if (viaSwitch) {
                    const QVariantMap item = stayScanItem();
                    QVERIFY(!item.isEmpty());
                    QVERIFY(QMetaObject::invokeMethod(currentPage(), "triggerScanItem", Q_ARG(QVariant, QVariant(item))));
                    return;
                }
                QQuickItem* button = nullptr;
                QTRY_VERIFY((button = stayButton()));
                click(button);
            };

            // Start Page while on it never navigates away, so nothing is offered.
            QTest::qWait(200);
            QVERIFY(!controller.canStayOnCurrentPage());
            QVERIFY(!stayButton());
            QVERIFY(stayScanItem().isEmpty());

            select(QStringLiteral("to B"));
            QTRY_COMPARE(pageName(controller.activeBoardId()), QStringLiteral("B"));
            QTRY_VERIFY(controller.canStayOnCurrentPage());
            select(QStringLiteral("to C"));
            QTRY_COMPARE(pageName(controller.activeBoardId()), QStringLiteral("C"));
            QTRY_VERIFY(controller.canStayOnCurrentPage());
            QVERIFY(!controller.stayOnCurrentPage());
            QTRY_COMPARE(stayScanItem().value(QStringLiteral("label")).toString(), QStringLiteral("Stay Here: Off"));

            toggleStay();
            QTRY_VERIFY(controller.stayOnCurrentPage());
            // Visible and announced state: checked, highlighted, relabelled, and the scan label says On.
            QQuickItem* button = nullptr;
            QTRY_VERIFY((button = stayButton()));
            QTRY_COMPARE(button->property("text").toString(), QStringLiteral("Staying Here"));
            QVERIFY(button->property("checked").toBool());
            QVERIFY(button->property("highlighted").toBool());
            QTRY_COMPARE(stayScanItem().value(QStringLiteral("label")).toString(), QStringLiteral("Stay Here: On"));

            for (const QString& word : {QStringLiteral("water"), QStringLiteral("juice")}) {
                select(word);
                QTRY_VERIFY(controller.session().value(QStringLiteral("activeText")).toString().endsWith(word));
                QTest::qWait(200);
                QCOMPARE(pageName(controller.activeBoardId()), QStringLiteral("C"));
                QCOMPARE(stackNames(controller.boardStack()), (QStringList{QStringLiteral("A"), QStringLiteral("B")}));
                QVERIFY(controller.stayOnCurrentPage());
            }
            QCOMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("water juice"));
            QCOMPARE(controller.activeBoardSnapshot().value(QStringLiteral("settings")).toMap()
                         .value(QStringLiteral("returnBehavior")).toString(), QStringLiteral("Previous"));

            // An explicit Page link still leaves, and leaving ends Stay Here.
            select(QStringLiteral("to A"));
            QTRY_COMPARE(pageName(controller.activeBoardId()), QStringLiteral("A"));
            QCOMPARE(stackNames(controller.boardStack()), (QStringList{QStringLiteral("A"), QStringLiteral("B"), QStringLiteral("C")}));
            QVERIFY(!controller.stayOnCurrentPage());

            // Revisit C: the choice is gone and the next selection returns as usual.
            controller.navigateBackBoard();
            QTRY_COMPARE(pageName(controller.activeBoardId()), QStringLiteral("C"));
            QTRY_VERIFY(controller.canStayOnCurrentPage());
            QVERIFY(!controller.stayOnCurrentPage());
            select(QStringLiteral("water"));
            QTRY_COMPARE(pageName(controller.activeBoardId()), QStringLiteral("B"));
            QCOMPARE(stackNames(controller.boardStack()), QStringList{QStringLiteral("A")});
            select(QStringLiteral("hi"));
            QTRY_COMPARE(pageName(controller.activeBoardId()), QStringLiteral("A"));
            QCOMPARE(stackNames(controller.boardStack()), QStringList{});
            QCOMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("water juice water hi"));
        }

        // Stay Here was never saved: the stored Screen and Page returns are untouched.
        AudioSpeechEngine audio;
        CoreBridge core(tmp.path(), &audio);
        QVERIFY(core.isValid());
        for (const auto& [page, expected] : {std::pair{QStringLiteral("B"), QStringLiteral("StartPage")},
                                              std::pair{QStringLiteral("C"), QStringLiteral("Previous")}}) {
            const auto snap = core.call(QStringLiteral("screens.snapshot"), {{QStringLiteral("boardId"), pageIds[page]}});
            QVERIFY2(snap.ok, qPrintable(snap.errorMessage));
            QCOMPARE(snap.data.toObject().value(QStringLiteral("settings")).toObject()
                         .value(QStringLiteral("returnBehavior")).toString(), expected);
        }
    }

    void switchScanningIsUnambiguousWhenActiveScreenIsPushedOverLibrary() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({
            {QStringLiteral("welcomeFlowCompleted"), true},
            {QStringLiteral("scanningEnabled"), true}
        });
        QTRY_VERIFY(controller.settings().value(QStringLiteral("scanningEnabled")).toBool());

        QString screenId;
        QString boardId;
        QObject::connect(&controller, &WingmateController::screenCreated, &controller, [&](const QString& sid, const QString& bid) {
            screenId = sid;
            boardId = bid;
        });
        controller.createScreen(QStringLiteral("Scan Screen"), 2, 2, QStringLiteral("Home"));
        QTRY_VERIFY(!screenId.isEmpty());

        QVariantMap btn;
        btn[QStringLiteral("boardId")] = boardId;
        btn[QStringLiteral("row")] = 0;
        btn[QStringLiteral("col")] = 0;
        btn[QStringLiteral("label")] = QStringLiteral("Hello");
        controller.upsertButtonMap(btn);

        QQmlApplicationEngine engine;
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmateAboutData"), QVariantMap{});
        engine.rootContext()->setContextProperty(QStringLiteral("startHidden"), false);
        engine.rootContext()->setContextProperty(QStringLiteral("hasSystemTray"), false);

        const QString mainQml = QFileInfo(QString::fromUtf8(__FILE__)).absolutePath() + QStringLiteral("/../qml/Main.qml");
        engine.load(QUrl::fromLocalFile(mainQml));
        QTRY_VERIFY(!engine.rootObjects().isEmpty());

        QObject* rootObj = engine.rootObjects().first();
        QVERIFY(QMetaObject::invokeMethod(rootObj, "openScreenPage", Q_ARG(QVariant, screenId), Q_ARG(QVariant, boardId)));
        QTRY_VERIFY(controller.activeBoardId() == boardId);

        // Inspect the entire live QML object tree: depth must be 2 (ScreensLibraryPage beneath ActiveScreenPage),
        // ONLY ActiveScreenPage may have scanningActive == true, and ONLY ONE Shortcut on "Space" may be enabled!
        QObject* pageStack = rootObj->property("pageStack").value<QObject*>();
        QVERIFY(pageStack != nullptr);
        QTRY_COMPARE(pageStack->property("depth").toInt(), 2);

        QObject* topPage = pageStack->property("currentItem").value<QObject*>();
        QVERIFY(topPage != nullptr);
        QVERIFY(topPage->property("isCurrentPage").toBool());
        QTRY_VERIFY(topPage->property("scanningActive").toBool());

        int activeScanPages = 0;
        int inactiveScanPages = 0;
        int enabledSpaceShortcuts = 0;
        QList<QObject*> queue{rootObj};
        if (auto* win = qobject_cast<QQuickWindow*>(rootObj)) {
            if (win->contentItem()) queue.append(win->contentItem());
        }
        QSet<QObject*> visited;
        while (!queue.isEmpty()) {
            QObject* obj = queue.takeFirst();
            if (!obj || visited.contains(obj)) continue;
            visited.insert(obj);
            for (QObject* c : obj->children()) queue.append(c);
            if (auto* item = qobject_cast<QQuickItem*>(obj)) {
                for (QQuickItem* ci : item->childItems()) queue.append(ci);
            }
            if (obj->property("scanningActive").isValid() && obj->property("isCurrentPage").isValid()) {
                if (obj->property("scanningActive").toBool()) ++activeScanPages;
                else ++inactiveScanPages;
            }
            const QString cls = QString::fromLatin1(obj->metaObject()->className());
            if (cls.contains(QLatin1String("QuickShortcut"))
                && obj->property("enabled").toBool()
                && obj->property("sequence").toString() == QLatin1String("Space")) {
                ++enabledSpaceShortcuts;
            }
        }
        QCOMPARE(activeScanPages, 1);
        QVERIFY(inactiveScanPages >= 1);
        QCOMPARE(enabledSpaceShortcuts, 1);
    }

    void buttonInspectorEditsOrderedActionsWithoutLosingImportedOnes() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});

        QString screenId;
        QString boardId;
        QObject::connect(&controller, &WingmateController::screenCreated, &controller, [&](const QString& sid, const QString& bid) {
            screenId = sid;
            boardId = bid;
        });
        controller.createScreen(QStringLiteral("Actions"), 1, 1, QStringLiteral("Home"));
        QTRY_VERIFY(!screenId.isEmpty());

        const QStringList imported{QStringLiteral(":vendor-unfamiliar"), QStringLiteral("+ hi "), QStringLiteral(":speak")};
        controller.upsertButtonMap({
            {QStringLiteral("boardId"), boardId}, {QStringLiteral("row"), 0}, {QStringLiteral("col"), 0},
            {QStringLiteral("label"), QStringLiteral("Hi")},
            {QStringLiteral("backgroundColor"), QStringLiteral("rgb(10, 20, 30)")},
            {QStringLiteral("borderColor"), QStringLiteral("rgb(40, 50, 60)")},
            {QStringLiteral("actions"), imported}
        });

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QTRY_VERIFY(!engine.rootObjects().isEmpty());
        QObject* rootObj = engine.rootObjects().first();
        QVERIFY(QMetaObject::invokeMethod(rootObj, "openScreenPage", Q_ARG(QVariant, screenId), Q_ARG(QVariant, boardId)));
        QTRY_VERIFY(controller.activeBoardId() == boardId);

        auto savedCell = [&]() {
            const QVariantList cells = controller.activeBoardSnapshot().value(QStringLiteral("cells")).toList();
            return cells.isEmpty() ? QVariantMap{} : cells.first().toMap();
        };
        QTRY_COMPARE(savedCell().value(QStringLiteral("actions")).toStringList(), imported);

        QObject* page = rootObj->property("pageStack").value<QObject*>()->property("currentItem").value<QObject*>();
        QVERIFY(page != nullptr);
        QObject* inspector = page->findChild<QObject*>(QStringLiteral("screenInspector"));
        QObject* labelField = page->findChild<QObject*>(QStringLiteral("buttonLabelField"));
        QVERIFY(inspector != nullptr && labelField != nullptr);
        auto inspectorActions = [&]() {
            QStringList raws;
            for (const QVariant& item : inspector->property("actionItems").toList()) raws << item.toMap().value(QStringLiteral("raw")).toString();
            return raws;
        };

        controller.beginScreenEdit();
        QTRY_VERIFY(page->property("editMode").toBool() && !controller.changingScreenEdit());
        QVERIFY(QMetaObject::invokeMethod(page, "selectCellForEdit", Q_ARG(QVariant, 0), Q_ARG(QVariant, 0)));
        QCOMPARE(inspectorActions(), imported);
        QCOMPARE(inspector->property("actionItems").toList().first().toMap().value(QStringLiteral("kind")).toString(),
                 QStringLiteral("Unsupported"));

        // Label-only edit: the unfamiliar first action, insertion whitespace and colour string survive.
        labelField->setProperty("text", QStringLiteral("Hello"));
        QVERIFY(QMetaObject::invokeMethod(inspector, "applyCurrentButton"));
        QTRY_COMPARE(savedCell().value(QStringLiteral("label")).toString(), QStringLiteral("Hello"));
        QCOMPARE(savedCell().value(QStringLiteral("actions")).toStringList(), imported);
        QCOMPARE(savedCell().value(QStringLiteral("backgroundColor")).toString(), QStringLiteral("rgb(10, 20, 30)"));
        QCOMPARE(savedCell().value(QStringLiteral("borderColor")).toString(), QStringLiteral("rgb(40, 50, 60)"));

        // Reorder two supported actions without dragging, then reopen the Button.
        const QStringList reordered{QStringLiteral(":vendor-unfamiliar"), QStringLiteral(":speak"), QStringLiteral("+ hi ")};
        QVERIFY(QMetaObject::invokeMethod(inspector, "moveAction", Q_ARG(QVariant, 2), Q_ARG(QVariant, -1)));
        QTRY_COMPARE(savedCell().value(QStringLiteral("actions")).toStringList(), reordered);
        QVERIFY(QMetaObject::invokeMethod(page, "selectCellForEdit", Q_ARG(QVariant, 0), Q_ARG(QVariant, 0)));
        QCOMPARE(inspectorActions(), reordered);
        QCOMPARE(labelField->property("text").toString(), QStringLiteral("Hello"));
    }

    void backupVoiceIsOfferedForCloudSpeechAndSavesTheChoice() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}, {QStringLiteral("primaryLanguage"), QStringLiteral("en-US")}});
        controller.setTtsEngine(QStringLiteral("ELEVENLABS"));
        QTRY_COMPARE(controller.settings().value(QStringLiteral("ttsEngine")).toString(), QStringLiteral("ELEVENLABS"));

        QQmlEngine engine;
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFileInfo(QString::fromUtf8(__FILE__)).absolutePath()
            + QStringLiteral("/../qml/pages/settings/SpeechSettingsTab.qml")));
        std::unique_ptr<QObject> page(component.create());
        QVERIFY2(page, qPrintable(component.errorString()));
        QQuickWindow window;
        window.resize(700, 900);
        qobject_cast<QQuickItem*>(page.get())->setParentItem(window.contentItem());

        const auto findCombo = [&]() -> QObject* {
            QList<QQuickItem*> queue{qobject_cast<QQuickItem*>(page.get())};
            while (!queue.isEmpty()) {
                QQuickItem* item = queue.takeFirst();
                if (item->objectName() == QLatin1String("backupVoice-en-US")) return item;
                queue.append(item->childItems());
            }
            return nullptr;
        };
        QTRY_VERIFY(findCombo());
        const QVariantList voices = controller.backupVoices().first().toMap().value(QStringLiteral("voices")).toList();
        if (voices.isEmpty()) QSKIP("Requires an English system voice");
        QCOMPARE(findCombo()->property("currentIndex").toInt(), 0);

        const auto selected = [&] { return controller.backupVoices().first().toMap().value(QStringLiteral("selected")).toString(); };
        QVERIFY(QMetaObject::invokeMethod(findCombo(), "activated", Q_ARG(int, 1)));
        QTRY_COMPARE(selected(), voices.first().toMap().value(QStringLiteral("name")).toString());
        QTRY_VERIFY(findCombo() && findCombo()->property("currentIndex").toInt() == 1);

        QVERIFY(QMetaObject::invokeMethod(findCombo(), "activated", Q_ARG(int, 0)));
        QTRY_VERIFY(selected().isEmpty());
    }

    void cloudTtsDialogOpensInsideSettingsWindowAndLocalizesErrors() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QTRY_VERIFY(controller.settings().value(QStringLiteral("welcomeFlowCompleted")).toBool());

        // Validation error for invalid Azure endpoint must emit a specific user-facing message
        bool receivedError = false;
        QString errorText;
        QObject::connect(&controller, &WingmateController::cloudConfigSaved, &controller,
                         [&](const QString& provider, bool ok, const QString& err) {
            if (provider == QLatin1String("azure") && !ok) {
                receivedError = true;
                errorText = err;
            }
        });
        controller.saveAzureConfig(QStringLiteral("https://example.com"), QStringLiteral("dummy-key"));
        QTRY_VERIFY(receivedError);
        QVERIFY2(errorText.contains(QStringLiteral("Azure Speech endpoint")), qPrintable(errorText));

        QQmlApplicationEngine engine;
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmateAboutData"), QVariantMap{});
        engine.rootContext()->setContextProperty(QStringLiteral("startHidden"), false);
        engine.rootContext()->setContextProperty(QStringLiteral("hasSystemTray"), false);

        const QString mainQml = QFileInfo(QString::fromUtf8(__FILE__)).absolutePath() + QStringLiteral("/../qml/Main.qml");
        engine.load(QUrl::fromLocalFile(mainQml));
        QTRY_VERIFY(!engine.rootObjects().isEmpty());

        QObject* rootObj = engine.rootObjects().first();
        auto* mainWin = qobject_cast<QQuickWindow*>(rootObj);
        QVERIFY(mainWin != nullptr);

        // Open Configure Wingmate -> Speech
        QVERIFY(QMetaObject::invokeMethod(rootObj, "openSettingsModule", Q_ARG(QVariant, QStringLiteral("speech"))));

        // Find the ConfigurationView's ConfigWindow and the CloudTtsSetupDialog inside SpeechSettingsTab
        QQuickWindow* settingsWin = nullptr;
        QObject* cloudDialog = nullptr;
        QTRY_VERIFY([&]() {
            for (QWindow* w : QGuiApplication::topLevelWindows()) {
                auto* qw = qobject_cast<QQuickWindow*>(w);
                if (qw && qw != mainWin && qw->title().contains(QStringLiteral("Configure Wingmate"))) {
                    settingsWin = qw;
                    break;
                }
            }
            if (!settingsWin) return false;
            QList<QObject*> queue{settingsWin};
            if (settingsWin->contentItem()) queue.append(settingsWin->contentItem());
            QSet<QObject*> visited;
            while (!queue.isEmpty()) {
                QObject* obj = queue.takeFirst();
                if (!obj || visited.contains(obj)) continue;
                visited.insert(obj);
                for (QObject* c : obj->children()) queue.append(c);
                if (auto* item = qobject_cast<QQuickItem*>(obj)) {
                    for (QQuickItem* ci : item->childItems()) queue.append(ci);
                }
                if (obj->property("selectedProvider").isValid() && obj->property("providerError").isValid()) {
                    cloudDialog = obj;
                    return true;
                }
            }
            return false;
        }());

        QVERIFY(settingsWin != nullptr);
        QVERIFY(cloudDialog != nullptr);

        // Open CloudTtsSetupDialog and assert its parent overlay belongs to settingsWin, NOT mainWin!
        QVERIFY(QMetaObject::invokeMethod(cloudDialog, "openForProvider", Q_ARG(QVariant, 0)));
        QTRY_VERIFY(cloudDialog->property("opened").toBool());
        auto* parentItem = cloudDialog->property("parent").value<QQuickItem*>();
        QVERIFY(parentItem != nullptr);
        QCOMPARE(parentItem->window(), settingsWin);
        QVERIFY(parentItem->window() != mainWin);
    }

    void startupPreferenceRestartsWithDraftsAndSkipsAMissingScreen() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        QString screenId;
        QString rootId;
        {
            WingmateController controller(tmp.path());
            controller.bootstrap();
            QTRY_VERIFY(controller.bootstrapped());
            QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("typing"));
            QVERIFY(!listsScreen(controller, QStringLiteral("wingmate:typing")));

            QObject::connect(&controller, &WingmateController::screenCreated, &controller,
                             [&](const QString& id, const QString& boardId) {
                screenId = id;
                rootId = boardId;
            });
            controller.createScreen(QStringLiteral("Garden"), 2, 2, QStringLiteral("Home"));
            QTRY_VERIFY(!screenId.isEmpty());

            controller.updateSettings({
                {QStringLiteral("welcomeFlowCompleted"), true},
                {QStringLiteral("startupMode"), QStringLiteral("Screens")},
                {QStringLiteral("startupBoardSetId"), screenId},
            });
            QTRY_COMPARE(controller.settings().value(QStringLiteral("startupBoardSetId")).toString(), screenId);
            QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("screen"));
            QCOMPARE(controller.startupDestination().value(QStringLiteral("rootBoardId")).toString(), rootId);
            QCOMPARE(controller.startupDestination().value(QStringLiteral("missing")).toBool(), false);

            controller.editMessageText(QStringLiteral("alpha-draft"));
            QTRY_COMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("alpha-draft"));
            controller.holdOrSwapMessage();
            QTRY_COMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("alpha-draft"));
            controller.editMessageText(QStringLiteral("beta-draft"));
            QTRY_COMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("beta-draft"));
        }

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        QCOMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("beta-draft"));
        QCOMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("alpha-draft"));
        QCOMPARE(controller.startupDestination().value(QStringLiteral("screenId")).toString(), screenId);

        QSignalSpy renamed(&controller, &WingmateController::screensChanged);
        controller.renameScreen(screenId, QStringLiteral("Garden west"));
        QTRY_VERIFY(renamed.size() >= 1);
        QCOMPARE(screenName(controller, screenId), QStringLiteral("Garden west"));
        QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("screen"));

        QSignalSpy modeChanged(&controller, &WingmateController::settingsChanged);
        controller.updateSettings({{QStringLiteral("startupMode"), QStringLiteral("Keyboard")}});
        QTRY_VERIFY(modeChanged.size() >= 1);
        QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("typing"));
        QCOMPARE(controller.settings().value(QStringLiteral("startupBoardSetId")).toString(), screenId);

        modeChanged.clear();
        controller.updateSettings({{QStringLiteral("startupMode"), QStringLiteral("Screens")}});
        QTRY_VERIFY(modeChanged.size() >= 1);
        QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("screen"));

        modeChanged.clear();
        controller.updateSettings({{QStringLiteral("startupBoardSetId"), QString{}}});
        QTRY_VERIFY(modeChanged.size() >= 1);
        QCOMPARE(controller.settings().value(QStringLiteral("startupBoardSetId")).toString(), QString());
        QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("library"));
        QCOMPARE(controller.startupDestination().value(QStringLiteral("missing")).toBool(), false);

        modeChanged.clear();
        controller.updateSettings({{QStringLiteral("startupBoardSetId"), screenId}});
        QTRY_VERIFY(modeChanged.size() >= 1);

        modeChanged.clear();
        controller.updateSettings({{QStringLiteral("startupBoardSetId"), QStringLiteral("wingmate:typing")}});
        QTRY_VERIFY(modeChanged.size() >= 1);
        QCOMPARE(controller.settings().value(QStringLiteral("startupBoardSetId")).toString(), screenId);

        QSignalSpy removed(&controller, &WingmateController::screensChanged);
        controller.deleteScreen(screenId);
        QTRY_VERIFY(removed.size() >= 1);
        QVERIFY(!listsScreen(controller, screenId));
        QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("library"));
        QCOMPARE(controller.startupDestination().value(QStringLiteral("missing")).toBool(), true);
        QCOMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("beta-draft"));
        QCOMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("alpha-draft"));
    }

    void hiddenStartupOpensTheScreenOnceAndKeepsTheCurrentPage() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        QString screenId;
        QString rootId;
        {
            WingmateController controller(tmp.path());
            controller.bootstrap();
            QTRY_VERIFY(controller.bootstrapped());
            QObject::connect(&controller, &WingmateController::screenCreated, &controller,
                             [&](const QString& id, const QString& boardId) {
                screenId = id;
                rootId = boardId;
            });
            controller.createScreen(QStringLiteral("Garden"), 2, 2, QStringLiteral("Home"));
            QTRY_VERIFY(!screenId.isEmpty());
            controller.updateSettings({
                {QStringLiteral("welcomeFlowCompleted"), true},
                {QStringLiteral("startupMode"), QStringLiteral("Screens")},
                {QStringLiteral("startupBoardSetId"), screenId},
            });
            QTRY_COMPARE(controller.settings().value(QStringLiteral("startupBoardSetId")).toString(), screenId);
            controller.editMessageText(QStringLiteral("alpha-draft"));
            QTRY_COMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("alpha-draft"));
            controller.holdOrSwapMessage();
            QTRY_COMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("alpha-draft"));
            controller.editMessageText(QStringLiteral("beta-draft"));
            QTRY_COMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("beta-draft"));
        }

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller, true);
        QVERIFY(!engine.rootObjects().isEmpty());
        QObject* root = engine.rootObjects().first();
        auto* window = qobject_cast<QQuickWindow*>(root);
        QVERIFY(window);
        QVERIFY(!window->isVisible());

        QTRY_VERIFY(root->property("startupDestinationApplied").toBool());
        QTRY_COMPARE(controller.activeBoardId(), rootId);
        auto* page = root->property("activePage").value<QObject*>();
        QVERIFY(page);
        QCOMPARE(page->property("ownedScreenId").toString(), screenId);
        QCOMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("beta-draft"));
        QCOMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("alpha-draft"));

        controller.addPage(screenId, QStringLiteral("Next"), 2, 2);
        QTRY_VERIFY(!controller.activeBoardId().isEmpty() && controller.activeBoardId() != rootId);
        const QString currentPageId = controller.activeBoardId();
        QVERIFY(controller.boardStack().contains(rootId));

        QVERIFY(QMetaObject::invokeMethod(root, "applyStartupDestination"));
        QCOMPARE(controller.activeBoardId(), currentPageId);
        QVERIFY(!window->isVisible());

        window->show();
        window->raise();
        window->requestActivate();
        page = root->property("activePage").value<QObject*>();
        QVERIFY(page);
        QCOMPARE(controller.activeBoardId(), currentPageId);
        QCOMPARE(page->property("ownedScreenId").toString(), screenId);
        QCOMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("alpha-draft"));
        QVERIFY(window->isVisible());
    }

    void welcomeBlocksStartupUntilTheMissingScreenOpensTheLibrary() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());

        QString gardenId;
        QObject::connect(&controller, &WingmateController::screenCreated, &controller,
                         [&](const QString& id, const QString&) { gardenId = id; });
        controller.createScreen(QStringLiteral("Garden"), 2, 2, QStringLiteral("Home"));
        QTRY_VERIFY(!gardenId.isEmpty());
        QVERIFY(!listsScreen(controller, QStringLiteral("wingmate:typing")));

        controller.updateSettings({
            {QStringLiteral("startupMode"), QStringLiteral("Screens")},
            {QStringLiteral("startupBoardSetId"), QStringLiteral("missing-screen")},
        });
        QTRY_COMPARE(controller.settings().value(QStringLiteral("startupBoardSetId")).toString(), QStringLiteral("missing-screen"));
        QVERIFY(!controller.settings().value(QStringLiteral("welcomeFlowCompleted")).toBool());

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller, false);
        QVERIFY(!engine.rootObjects().isEmpty());
        QObject* root = engine.rootObjects().first();
        QObject* welcome = nullptr;
        QTRY_VERIFY((welcome = findNamed(root, QStringLiteral("welcomeDialog"))) && welcome->property("opened").toBool());
        QCOMPARE(root->property("currentWorkspace").toString(), QStringLiteral("typing"));
        QVERIFY(!root->property("startupDestinationApplied").toBool());
        QVERIFY(QMetaObject::invokeMethod(welcome, "close"));

        QSignalSpy settingsSpy(&controller, &WingmateController::settingsChanged);
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QTRY_VERIFY(settingsSpy.size() >= 1);
        QTRY_VERIFY(root->property("startupDestinationApplied").toBool());
        QTRY_COMPARE(root->property("currentWorkspace").toString(), QStringLiteral("screens"));
        QVERIFY(root->property("startupScreenMissing").toBool());
        auto* page = root->property("activePage").value<QObject*>();
        QVERIFY(page);
        QCOMPARE(page->property("ownedScreenId").toString(), QString());

        QVERIFY(QMetaObject::invokeMethod(root, "openSettingsModule", Q_ARG(QVariant, QStringLiteral("general"))));
        QObject* settingsPage = nullptr;
        QTRY_VERIFY((settingsPage = findNamedAnywhere(QStringLiteral("generalSettingsPage"))));
        QVERIFY(settingsPage->property("savedStartupScreenMissing").toBool());
        const QString choices = settingsPage->property("eligibleStartupScreensText").toString();
        QVERIFY(choices.contains(QStringLiteral("\tGarden")));
        QVERIFY(choices.contains(QStringLiteral("Screen library")));
        QVERIFY(!choices.contains(QStringLiteral("wingmate:typing")));
        QVERIFY(!choices.contains(QStringLiteral("\tTyping")));
    }


    void previewsReplaceCancelAndStayOnSelectedOutput() {
        PreviewDevices fake;
        WingmateController controller(fake.tmp.path());
        auto* previews = controller.previews();
        QObject a, b;
        previews->refresh();
        QTRY_COMPARE(previews->outputs().size(), 3);
        QCOMPARE(previews->selected(), 0);
        previews->explore(&a, "Disabled", "en");
        QTest::qWait(320);
        QVERIFY(fake.played().isEmpty());
        previews->selectOutput(2);
        QSignalSpy sessions(&controller, &WingmateController::sessionChanged);
        controller.editMessageText("Draft");
        QTRY_VERIFY(sessions.size() >= 2);
        const auto draft = controller.session();
        const auto typing = controller.typing();
        previews->explore(&a, "Old", "en");
        previews->explore(&b, "New", "en");
        previews->leave(&a);
        QTRY_VERIFY(fake.played().contains("New"));
        QVERIFY(!fake.played().contains("Old"));
        QVERIFY(fake.played().startsWith("--target 22 "));
        QVERIFY(fake.played().contains("node.dont-fallback=true"));
        QVERIFY(fake.played().contains("node.dont-reconnect=true"));
        QCOMPARE(controller.session(), draft);
        QCOMPARE(controller.typing(), typing);
        QVERIFY(!controller.auditoryScanningEnabled());

        fake.write("sinks", "[]");
        fake.write("events", "Event 'remove' on sink #22\n");
        QTRY_VERIFY(!previews->warning().isEmpty());
        QFile pid(fake.tmp.filePath("pid"));
        QVERIFY(pid.open(QIODevice::ReadOnly));
        const auto player = pid.readAll().trimmed().toInt();
        QVERIFY(player > 0);
        QTRY_VERIFY(!QFileInfo::exists(QString("/proc/%1").arg(player)));
        previews->explore(&a, "Lost", "en");
        fake.write("sinks", fake.devices);
        previews->refresh();
        QTRY_VERIFY(previews->warning().isEmpty());
        previews->explore(&a, "Exit", "en");
        previews->leave(&a);
        QTest::qWait(350);
        QCOMPARE(fake.played().count("--target"), 1);
        previews->selectOutput(1);
        previews->explore(&b, "Local", "en");
        QTRY_VERIFY(fake.played().contains("Local"));
        QVERIFY(fake.played().contains("--target 11 "));
        QVERIFY(!fake.played().contains("--target 44 "));

        auto* audio = controller.findChild<AudioSpeechEngine*>();
        QVERIFY(audio);
        audio->setThreadSpeechRequestId(audio->nextSpeechRequestId());
        audio->enqueuePause(3000);
        audio->setThreadSpeechRequestId(0);
        QTRY_VERIFY(audio->isPlaying());
        previews->explore(&a, "During speech", "en");
        QTest::qWait(350);
        QVERIFY(audio->isPlaying());
        QVERIFY(!fake.played().contains("During speech"));
    }

    void tileExplorationIsSeparateFromClick() {
        PreviewDevices fake;
        WingmateController controller(fake.tmp.path());
        auto* previews = controller.previews();
        previews->refresh();
        QTRY_COMPARE(previews->outputs().size(), 3);
        previews->selectOutput(1);
        QQmlEngine engine;
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty("wingmate", &controller);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../qml/components/AacTileButton.qml")));
        QQuickWindow window;
        window.resize(320, 240);
        QScopedPointer<QObject> object(component.create());
        QVERIFY2(object, qPrintable(component.errorString()));
        auto* tile = qobject_cast<QQuickItem*>(object.data());
        QVERIFY(tile);
        tile->setParentItem(window.contentItem());
        tile->setSize({120, 100});
        tile->setProperty("spokenText", "Hover");
        QSignalSpy clicks(tile, SIGNAL(clicked()));
        window.show();
        QVERIFY(QTest::qWaitForWindowExposed(&window));
        QTest::mouseMove(&window, {200, 150});
        QTest::mouseMove(&window, {50, 50});
        QTRY_VERIFY(fake.played().contains("Hover"));
        QCOMPARE(clicks.size(), 0);
        QTest::mouseMove(&window, {200, 150});
        tile->setProperty("spokenText", "Touch");
        auto* device = QTest::createTouchDevice();
        QTest::touchEvent(&window, device).press(0, {50, 50}, &window);
        QTRY_VERIFY(fake.played().contains("Touch"));
        QCOMPARE(clicks.size(), 0);
        QTest::touchEvent(&window, device).release(0, {50, 50}, &window);
        QTRY_COMPARE(clicks.size(), 1);
        tile->setProperty("spokenText", "Quick");
        QTest::mouseMove(&window, {50, 50});
        QTest::mouseClick(&window, Qt::LeftButton, Qt::NoModifier, {50, 50});
        QTRY_COMPARE(clicks.size(), 2);
        QTest::qWait(350);
        QVERIFY(!fake.played().contains("Quick"));
    }



    void realPhysicalMicFilterPreventsFeedbackLoops() {
        // Real hardware/USB/Bluetooth microphones are accepted
        QVERIFY(AudioSpeechEngine::isRealPhysicalMicSource(
            QStringLiteral("alsa_input.usb-Webcam-02.analog-stereo"), QStringLiteral("n/a")));
        QVERIFY(AudioSpeechEngine::isRealPhysicalMicSource(
            QStringLiteral("bluez_input.C0:86:B3:B4:42:D3"), QStringLiteral("n/a")));

        // Wingmate virtual mic, call sink monitor, and any sink monitor MUST be rejected
        QVERIFY(!AudioSpeechEngine::isRealPhysicalMicSource(
            QStringLiteral("wingmate_virtual_mic"), QStringLiteral("n/a")));
        QVERIFY(!AudioSpeechEngine::isRealPhysicalMicSource(
            QStringLiteral("wingmate_call_sink.monitor"), QStringLiteral("wingmate_call_sink")));
        QVERIFY(!AudioSpeechEngine::isRealPhysicalMicSource(
            QStringLiteral("bluez_output.C0_86_B3_B4_42_D3.1.monitor"), QStringLiteral("bluez_output.C0_86_B3_B4_42_D3.1")));
        QVERIFY(!AudioSpeechEngine::isRealPhysicalMicSource(
            QStringLiteral("some_monitor_source"), QStringLiteral("alsa_output.hdmi")));
        QVERIFY(!AudioSpeechEngine::isRealPhysicalMicSource(QString{}, QStringLiteral("n/a")));

        // Real-mic mixing defaults to enabled so Wingmate Virtual Mic carries both real voice and TTS
        AudioSpeechEngine audio;
        QVERIFY(audio.callMixRealMic());
    }

    void screenExitWaitsForInspectorEditsAndResumesOnlyAfterDecision() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QTRY_VERIFY(controller.settings().value(QStringLiteral("welcomeFlowCompleted")).toBool());

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().first());
        QVERIFY(window);
        auto* dialog = window->findChild<QObject*>(QStringLiteral("screenEditDecision"));
        QVERIFY(dialog);
        controller.createScreen(QStringLiteral("Fixture"), 2, 2, QStringLiteral("Home"));
        QTRY_VERIFY(!controller.activeBoardId().isEmpty());
        controller.beginScreenEdit();
        QTRY_VERIFY(controller.editingScreen() && !controller.changingScreenEdit());

        controller.renamePage(controller.activeScreenId(), controller.activeBoardId(), QStringLiteral("Draft"));
        QTRY_VERIFY(controller.canUndoScreenEdit());
        QVERIFY(QMetaObject::invokeMethod(window, "openTypingWorkspace"));
        QTRY_VERIFY(dialog->property("opened").toBool());
        QCOMPARE(window->property("currentWorkspace").toString(), QStringLiteral("screens"));
        QVERIFY(QMetaObject::invokeMethod(dialog, "reject"));
        QTRY_VERIFY(!dialog->property("visible").toBool());
        QVERIFY(controller.canUndoScreenEdit());

        QVERIFY(!window->close());
        QTRY_VERIFY(dialog->property("opened").toBool());
        QVERIFY(window->isVisible());
        QVERIFY(QMetaObject::invokeMethod(dialog, "reject"));
        QTRY_VERIFY(!dialog->property("visible").toBool());

        controller.undoScreenEdit();
        QTRY_VERIFY(!controller.changingScreenEdit() && !controller.canUndoScreenEdit());
        QVERIFY(QMetaObject::invokeMethod(window, "openTypingWorkspace"));
        QTRY_COMPARE(window->property("currentWorkspace").toString(), QStringLiteral("typing"));
        QVERIFY(!dialog->property("visible").toBool());
        QVERIFY(!controller.editingScreen());
    }

    void dragMoveAndResizeFollowSharedRulesPreserveSelectionAndUndo() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QTRY_VERIFY(controller.settings().value(QStringLiteral("welcomeFlowCompleted")).toBool());

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().value(0));
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowExposed(window));

        controller.createScreen(QStringLiteral("DragGrid"), 3, 3, QStringLiteral("Home"));
        QTRY_VERIFY(!controller.activeBoardId().isEmpty());
        const QString screenId = controller.activeScreenId();
        const QString homeId = controller.activeBoardId();

        controller.upsertButtonMap({
            {QStringLiteral("boardId"), homeId},
            {QStringLiteral("row"), 0},
            {QStringLiteral("col"), 0},
            {QStringLiteral("label"), QStringLiteral("Wide")},
            {QStringLiteral("rowSpan"), 1},
            {QStringLiteral("columnSpan"), 2}
        });
        controller.upsertButtonMap({
            {QStringLiteral("boardId"), homeId},
            {QStringLiteral("row"), 1},
            {QStringLiteral("col"), 1},
            {QStringLiteral("label"), QStringLiteral("Blocker")}
        });

        auto findFieldByLabel = [&]() -> std::function<QVariantMap(const QString&)> {
            return [&](const QString& label) -> QVariantMap {
                const QVariantList cells = controller.activeBoardSnapshot().value(QStringLiteral("cells")).toList();
                const QVariantList fields = controller.activeBoardSnapshot().value(QStringLiteral("fieldItems")).toList();
                for (const QVariant& cv : cells) {
                    const QVariantMap cm = cv.toMap();
                    if (cm.value(QStringLiteral("label")).toString() == label) {
                        const QString id = cm.value(QStringLiteral("buttonId")).toString();
                        for (const QVariant& fv : fields) {
                            const QVariantMap fm = fv.toMap();
                            if (fm.value(QStringLiteral("buttonId")).toString() == id) return fm;
                        }
                    }
                }
                return {};
            };
        }();

        QTRY_VERIFY(!findFieldByLabel(QStringLiteral("Wide")).isEmpty() && !findFieldByLabel(QStringLiteral("Blocker")).isEmpty());
        const QString wideId = findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("buttonId")).toString();
        const QString blockerId = findFieldByLabel(QStringLiteral("Blocker")).value(QStringLiteral("buttonId")).toString();
        QVERIFY(!wideId.isEmpty() && !blockerId.isEmpty());

        auto* page = window->property("activePage").value<QQuickItem*>();
        QVERIFY(page);
        controller.beginScreenEdit();
        QTRY_VERIFY(page->property("editMode").toBool() && !controller.changingScreenEdit());

        auto* grid = page->findChild<QQuickItem*>(QStringLiteral("screenGrid"));
        auto* editor = page->findChild<QQuickItem*>(QStringLiteral("screenGridEditor"));
        auto* preview = page->findChild<QQuickItem*>(QStringLiteral("gridDragPreview"));
        auto* rightHandle = page->findChild<QQuickItem*>(QStringLiteral("resizeHandleRight"));
        auto* bottomHandle = page->findChild<QQuickItem*>(QStringLiteral("resizeHandleBottom"));
        auto* cornerHandle = page->findChild<QQuickItem*>(QStringLiteral("resizeHandleCorner"));
        QVERIFY(grid && editor && preview && rightHandle && bottomHandle && cornerHandle);

        auto cellCenterInScene = [&](int row, int col) -> QPoint {
            const double margin = grid->property("outerMargin").toDouble();
            const double cGap = grid->property("columnGap").toDouble();
            const double rGap = grid->property("rowGap").toDouble();
            const double cw = grid->property("cellW").toDouble();
            const double ch = grid->property("cellH").toDouble();
            const QPointF local(margin + col * (cw + cGap) + cw * 0.5, margin + row * (ch + rGap) + ch * 0.5);
            return grid->mapToScene(local).toPoint();
        };

        // 1. Valid drag move of Wide (1x2) from (0,0) to (2,0); selection preserved by buttonId; no speech; 1 undo step.
        QTest::mousePress(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(0, 0));
        QTest::mouseMove(window, cellCenterInScene(2, 0));
        QTRY_VERIFY(editor->property("dragActive").toBool());
        QVERIFY(editor->property("previewValid").toBool());
        QCOMPARE(editor->property("previewRow").toInt(), 2);
        QCOMPARE(editor->property("previewCol").toInt(), 0);
        QTest::mouseRelease(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(2, 0));
        QTRY_COMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("row")).toInt(), 2);
        QCOMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("column")).toInt(), 0);
        QCOMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("columnSpan")).toInt(), 2);
        QCOMPARE(page->property("selectedButtonId").toString(), wideId);
        QCOMPARE(page->property("selectedRow").toInt(), 2);
        QCOMPARE(page->property("selectedCol").toInt(), 0);
        QVERIFY(controller.session().value(QStringLiteral("activeText")).toString().isEmpty());
        QVERIFY(controller.canUndoScreenEdit());

        controller.undoScreenEdit();
        QTRY_COMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("row")).toInt(), 0);
        QCOMPARE(page->property("selectedButtonId").toString(), wideId);
        QCOMPARE(page->property("selectedRow").toInt(), 0);
        QVERIFY(!controller.canUndoScreenEdit());

        // 2. Invalid occupied drop: dragging Wide (1x2) onto (1,0) overlaps Blocker at (1,1) -> rejected.
        QTest::mousePress(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(0, 0));
        QTest::mouseMove(window, cellCenterInScene(1, 0));
        QTRY_VERIFY(editor->property("dragActive").toBool());
        QVERIFY(!editor->property("previewValid").toBool());
        QCOMPARE(editor->property("previewReason").toString(), QStringLiteral("occupied"));
        QTest::mouseRelease(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(1, 0));
        QTest::qWait(80);
        QCOMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("row")).toInt(), 0);
        QCOMPARE(findFieldByLabel(QStringLiteral("Blocker")).value(QStringLiteral("row")).toInt(), 1);
        QCOMPARE(findFieldByLabel(QStringLiteral("Blocker")).value(QStringLiteral("column")).toInt(), 1);
        QVERIFY(!controller.canUndoScreenEdit());

        // 3. Invalid out-of-bounds drop: dragging Wide (1x2) to col 2 -> rejected.
        QTest::mousePress(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(0, 0));
        QTest::mouseMove(window, cellCenterInScene(0, 2));
        QTRY_VERIFY(editor->property("dragActive").toBool());
        QVERIFY(!editor->property("previewValid").toBool());
        QCOMPARE(editor->property("previewReason").toString(), QStringLiteral("bounds"));
        QTest::mouseRelease(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(0, 2));
        QTest::qWait(80);
        QCOMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("column")).toInt(), 0);
        QVERIFY(!controller.canUndoScreenEdit());

        // 4. Cancelled drag via cancelDrag() / Escape: releasing afterward commits nothing.
        QTest::mousePress(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(0, 0));
        QTest::mouseMove(window, cellCenterInScene(2, 0));
        QTRY_VERIFY(editor->property("dragActive").toBool());
        QVERIFY(QMetaObject::invokeMethod(editor, "cancelDrag"));
        QTRY_VERIFY(!editor->property("dragActive").toBool());
        QTest::mouseRelease(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(2, 0));
        QTest::qWait(80);
        QCOMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("row")).toInt(), 0);
        QVERIFY(!controller.canUndoScreenEdit());

        // 5. Visible resize handles: resize Wide horizontally 1x2 -> 1x3, verify 1 undo step, and reject occupied vertical resize.
        QTRY_VERIFY(rightHandle->isVisible() && bottomHandle->isVisible() && cornerHandle->isVisible());
        const QPoint rightHandleCenter = rightHandle->mapToScene(QPointF(rightHandle->width() * 0.5, rightHandle->height() * 0.5)).toPoint();
        QTest::mousePress(window, Qt::LeftButton, Qt::NoModifier, rightHandleCenter);
        QTest::mouseMove(window, cellCenterInScene(0, 2));
        QTRY_VERIFY(editor->property("dragActive").toBool());
        QCOMPARE(editor->property("dragMode").toString(), QStringLiteral("resize"));
        QVERIFY(editor->property("previewValid").toBool());
        QCOMPARE(editor->property("previewColSpan").toInt(), 3);
        QTest::mouseRelease(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(0, 2));
        QTRY_COMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("columnSpan")).toInt(), 3);
        QCOMPARE(page->property("selectedButtonId").toString(), wideId);
        QVERIFY(controller.canUndoScreenEdit());

        controller.undoScreenEdit();
        QTRY_COMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("columnSpan")).toInt(), 2);
        QVERIFY(!controller.canUndoScreenEdit());

        const QPoint bottomHandleCenter = bottomHandle->mapToScene(QPointF(bottomHandle->width() * 0.5, bottomHandle->height() * 0.5)).toPoint();
        QTest::mousePress(window, Qt::LeftButton, Qt::NoModifier, bottomHandleCenter);
        QTest::mouseMove(window, cellCenterInScene(1, 0));
        QTRY_VERIFY(editor->property("dragActive").toBool());
        QVERIFY(!editor->property("previewValid").toBool());
        QCOMPARE(editor->property("previewReason").toString(), QStringLiteral("occupied"));
        QTest::mouseRelease(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(1, 0));
        QTest::qWait(80);
        QCOMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("rowSpan")).toInt(), 1);
        QCOMPARE(findFieldByLabel(QStringLiteral("Blocker")).value(QStringLiteral("row")).toInt(), 1);

        // 6. Scrolled Page drag: resize Page to 12x3, scroll to bottom, drag Button from (10,0) to (11,1).
        controller.resizePage(screenId, homeId, 12, 3);
        QTRY_COMPARE(controller.activeBoardSnapshot().value(QStringLiteral("rows")).toInt(), 12);
        controller.upsertButtonMap({
            {QStringLiteral("boardId"), homeId},
            {QStringLiteral("row"), 10},
            {QStringLiteral("col"), 0},
            {QStringLiteral("label"), QStringLiteral("Deep")}
        });
        QTRY_VERIFY(!findFieldByLabel(QStringLiteral("Deep")).isEmpty());
        auto* flickable = page->findChild<QQuickItem*>(QStringLiteral("screenGridFlickable"));
        QVERIFY(flickable);
        QTRY_VERIFY(flickable->property("contentHeight").toDouble() > flickable->property("height").toDouble());
        flickable->setProperty("contentY", flickable->property("contentHeight").toDouble() - flickable->property("height").toDouble());
        QTest::qWait(30);
        const QPoint deepFrom = cellCenterInScene(10, 0);
        const QPoint deepTo = cellCenterInScene(11, 1);
        QTest::mousePress(window, Qt::LeftButton, Qt::NoModifier, deepFrom);
        QTest::mouseMove(window, deepTo);
        QTRY_VERIFY(editor->property("dragActive").toBool());
        QVERIFY(editor->property("previewValid").toBool());
        QTest::mouseRelease(window, Qt::LeftButton, Qt::NoModifier, deepTo);
        QTRY_COMPARE(findFieldByLabel(QStringLiteral("Deep")).value(QStringLiteral("row")).toInt(), 11);
        QCOMPARE(findFieldByLabel(QStringLiteral("Deep")).value(QStringLiteral("column")).toInt(), 1);

        // 7. Equivalence with inspector operations: compare saved drag layout against moveCell + resizeCell.
        controller.finishScreenEdit(QStringLiteral("discard"));
        QTRY_VERIFY(!controller.editingScreen());
        controller.beginScreenEdit();
        QTRY_VERIFY(controller.editingScreen() && !controller.changingScreenEdit());
        // Drag Wide (0,0) -> (2,0) then resize to 1x3 and Save.
        QTest::mousePress(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(0, 0));
        QTest::mouseMove(window, cellCenterInScene(2, 0));
        QTRY_VERIFY(editor->property("dragActive").toBool());
        QTest::mouseRelease(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(2, 0));
        QTRY_COMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("row")).toInt(), 2);
        const QPoint movedRightHandle = rightHandle->mapToScene(QPointF(rightHandle->width() * 0.5, rightHandle->height() * 0.5)).toPoint();
        QTest::mousePress(window, Qt::LeftButton, Qt::NoModifier, movedRightHandle);
        QTest::mouseMove(window, cellCenterInScene(2, 2));
        QTRY_VERIFY(editor->property("dragActive").toBool());
        QTest::mouseRelease(window, Qt::LeftButton, Qt::NoModifier, cellCenterInScene(2, 2));
        QTRY_COMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("columnSpan")).toInt(), 3);
        controller.finishScreenEdit(QStringLiteral("save"));
        QTRY_VERIFY(!controller.editingScreen());
        const QVariantList dragSavedFields = controller.activeBoardSnapshot().value(QStringLiteral("fieldItems")).toList();

        // Now recreate the same initial Page and apply inspector moveCell + resizeCell.
        controller.createScreen(QStringLiteral("InspectorGrid"), 3, 3, QStringLiteral("Home"));
        QTRY_VERIFY(controller.activeBoardId() != homeId);
        const QString inspBoardId = controller.activeBoardId();
        controller.upsertButtonMap({
            {QStringLiteral("boardId"), inspBoardId},
            {QStringLiteral("row"), 0},
            {QStringLiteral("col"), 0},
            {QStringLiteral("label"), QStringLiteral("Wide")},
            {QStringLiteral("rowSpan"), 1},
            {QStringLiteral("columnSpan"), 2}
        });
        controller.upsertButtonMap({
            {QStringLiteral("boardId"), inspBoardId},
            {QStringLiteral("row"), 1},
            {QStringLiteral("col"), 1},
            {QStringLiteral("label"), QStringLiteral("Blocker")}
        });
        QTRY_VERIFY(!findFieldByLabel(QStringLiteral("Wide")).isEmpty() && !findFieldByLabel(QStringLiteral("Blocker")).isEmpty());
        controller.beginScreenEdit();
        QTRY_VERIFY(controller.editingScreen() && !controller.changingScreenEdit());
        controller.moveCell(inspBoardId, 0, 0, 2, 0);
        QTRY_COMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("row")).toInt(), 2);
        controller.resizeCell(inspBoardId, 2, 0, 1, 3);
        QTRY_COMPARE(findFieldByLabel(QStringLiteral("Wide")).value(QStringLiteral("columnSpan")).toInt(), 3);
        controller.finishScreenEdit(QStringLiteral("save"));
        QTRY_VERIFY(!controller.editingScreen());
        const QVariantList inspectorSavedFields = controller.activeBoardSnapshot().value(QStringLiteral("fieldItems")).toList();

        auto layoutSignature = [](const QVariantList& fields) {
            QStringList sig;
            for (const QVariant& fv : fields) {
                const QVariantMap fm = fv.toMap();
                sig << QStringLiteral("%1,%2:%3x%4:%5")
                           .arg(fm.value(QStringLiteral("row")).toInt())
                           .arg(fm.value(QStringLiteral("column")).toInt())
                           .arg(fm.value(QStringLiteral("rowSpan")).toInt())
                           .arg(fm.value(QStringLiteral("columnSpan")).toInt())
                           .arg(fm.value(QStringLiteral("buttonId")).toString().isEmpty() ? 0 : 1);
            }
            return sig;
        };
        QCOMPARE(layoutSignature(dragSavedFields), layoutSignature(inspectorSavedFields));

        // 8. Editing access lock disables direct manipulation and hides resize handles.
        auto* currentPage = window->property("activePage").value<QQuickItem*>();
        QVERIFY(currentPage);
        auto* currentRightHandle = currentPage->findChild<QQuickItem*>(QStringLiteral("resizeHandleRight"));
        QVERIFY(currentRightHandle);
        controller.beginScreenEdit();
        QTRY_VERIFY(controller.editingScreen() && !controller.changingScreenEdit());
        QVERIFY(QMetaObject::invokeMethod(currentPage, "selectCellForEdit", Q_ARG(QVariant, 2), Q_ARG(QVariant, 0)));
        QTRY_VERIFY(currentRightHandle->isVisible());
        controller.setEditingPin(QStringLiteral("2468"));
        QTRY_VERIFY(controller.editingAccess().value(QStringLiteral("enabled")).toBool());
        controller.lockEditing();
        QTRY_VERIFY(!controller.editingAccess().value(QStringLiteral("unlocked")).toBool());
        QTRY_VERIFY(!currentPage->property("canDirectEdit").toBool());
        QTRY_VERIFY(!currentRightHandle->isVisible());
        controller.finishScreenEdit(QStringLiteral("discard"));
        QTRY_VERIFY(!controller.editingScreen());
    }
};

QTEST_MAIN(WingmateKdeTest)
#include "WingmateKdeTest.moc"
