#include "KRunnerAdaptor.h"
#include "WingmateController.h"

#include <KLocalizedString>

#include <QDBusConnection>
#include <QJsonArray>
#include <QJsonObject>
#include <QPointer>

QDBusArgument& operator<<(QDBusArgument& arg, const KRunnerRemoteAction& action) {
    arg.beginStructure();
    arg << action.id << action.text << action.iconName;
    arg.endStructure();
    return arg;
}

const QDBusArgument& operator>>(const QDBusArgument& arg, KRunnerRemoteAction& action) {
    arg.beginStructure();
    arg >> action.id >> action.text >> action.iconName;
    arg.endStructure();
    return arg;
}

QDBusArgument& operator<<(QDBusArgument& arg, const KRunnerRemoteMatch& match) {
    arg.beginStructure();
    arg << match.id << match.text << match.iconName << match.type << match.relevance << match.properties;
    arg.endStructure();
    return arg;
}

const QDBusArgument& operator>>(const QDBusArgument& arg, KRunnerRemoteMatch& match) {
    arg.beginStructure();
    arg >> match.id >> match.text >> match.iconName >> match.type >> match.relevance >> match.properties;
    arg.endStructure();
    return arg;
}

void KRunnerAdaptor::registerDBusMetaTypes() {
    qDBusRegisterMetaType<KRunnerRemoteAction>();
    qDBusRegisterMetaType<KRunnerRemoteActions>();
    qDBusRegisterMetaType<KRunnerRemoteMatch>();
    qDBusRegisterMetaType<KRunnerRemoteMatches>();
}

KRunnerAdaptor::KRunnerAdaptor(WingmateController* controller, QObject* dbusParent)
    : QDBusAbstractAdaptor(dbusParent ? dbusParent : controller), m_controller(controller) {}

KRunnerRemoteActions KRunnerAdaptor::Actions() {
    return {
        {QStringLiteral("hold"), i18n("Hold in Wingmate"), QStringLiteral("pin-symbolic")},
        {QStringLiteral("partner"), i18n("Show on Partner Display"), QStringLiteral("view-presentation-symbolic")},
    };
}

void KRunnerAdaptor::matchAsync(const QString& query, std::function<void(const KRunnerRemoteMatches&)> onDone) {
    if (!m_controller || query.trimmed().isEmpty()) {
        if (onDone) onDone({});
        return;
    }

    const quint64 gen = ++m_queryGen;
    QPointer<KRunnerAdaptor> guard(this);
    m_controller->queryKRunnerAsync(query, [guard, gen, onDone = std::move(onDone)](const QJsonArray& arr) {
        if (!guard) return;
        KRunnerRemoteMatches out;
        for (const auto& val : arr) {
            const QJsonObject o = val.toObject();
            KRunnerRemoteMatch m;
            m.id = o.value(QStringLiteral("id")).toString();
            m.iconName = o.value(QStringLiteral("icon")).toString(QStringLiteral("audio-speakers-symbolic"));
            m.relevance = o.value(QStringLiteral("relevance")).toDouble(0.7);
            m.type = m.relevance >= 0.9 ? 100 : 70;
            const QString kind = o.value(QStringLiteral("actionKind")).toString();
            const QString payload = o.value(QStringLiteral("payload")).toString();
            const QString rawText = o.value(QStringLiteral("text")).toString();
            const QString rawSub = o.value(QStringLiteral("subtext")).toString();
            const QString extra = o.value(QStringLiteral("extraText")).toString();

            if (kind == QStringLiteral("speak")) {
                m.text = i18n("Speak: \"%1\"", payload);
                m.properties.insert(QStringLiteral("subtext"), i18n("Wingmate · Speak aloud right away"));
                m.properties.insert(QStringLiteral("category"), i18n("Wingmate Speech"));
            } else if (kind == QStringLiteral("toggle_call_audio")) {
                if (!guard->m_controller->callAudioAvailable()) continue;
                m.text = i18n("Toggle Wingmate Call Audio (PipeWire Virtual Mic)");
                m.properties.insert(QStringLiteral("subtext"), i18n("Route Wingmate speech into calls and apps"));
                m.properties.insert(QStringLiteral("category"), i18n("Wingmate Actions"));
            } else if (kind == QStringLiteral("open_partner")) {
                m.text = i18n("Open Wingmate Partner Display");
                m.properties.insert(QStringLiteral("subtext"), i18n("Full-screen high-contrast Message view"));
                m.properties.insert(QStringLiteral("category"), i18n("Wingmate Actions"));
            } else if (kind == QStringLiteral("phrase")) {
                m.text = rawText;
                m.properties.insert(QStringLiteral("subtext"), extra.isEmpty() ? i18n("Wingmate Phrase · All Phrases") : i18n("Wingmate Phrase · %1", extra));
                m.properties.insert(QStringLiteral("category"), i18n("Wingmate Phrases"));
            } else if (kind == QStringLiteral("history")) {
                m.text = rawText;
                m.properties.insert(QStringLiteral("subtext"), i18n("Wingmate History · Replay"));
                m.properties.insert(QStringLiteral("category"), i18n("Wingmate History"));
            } else if (kind == QStringLiteral("screen_word")) {
                m.text = extra.isEmpty() ? rawText : i18n("%1 (%2)", rawText, extra);
                m.properties.insert(QStringLiteral("subtext"), i18n("Screen path: %1", rawSub));
                m.properties.insert(QStringLiteral("category"), i18n("Wingmate Screens"));
            } else {
                m.text = rawText;
                m.properties.insert(QStringLiteral("subtext"), rawSub);
                m.properties.insert(QStringLiteral("category"), i18n("Wingmate"));
            }
            if (kind == QStringLiteral("speak") || kind == QStringLiteral("phrase") || kind == QStringLiteral("history")) {
                m.properties.insert(QStringLiteral("actions"), QStringList{QStringLiteral("hold"), QStringLiteral("partner")});
            }
            // Merge into bounded recent-match cache so out-of-order replies never break Run()
            if (!guard->m_lastMatches.contains(m.id)) {
                guard->m_matchInsertOrder.append(m.id);
                while (guard->m_matchInsertOrder.size() > 120) {
                    guard->m_lastMatches.remove(guard->m_matchInsertOrder.takeFirst());
                }
            }
            guard->m_lastMatches.insert(m.id, {kind, payload});
            out.append(m);
        }
        if (onDone) onDone(gen == guard->m_queryGen ? out : KRunnerRemoteMatches{});
    });
}

KRunnerRemoteMatches KRunnerAdaptor::Match(const QString& query, const QDBusMessage& message) {
    if (!m_controller || query.trimmed().isEmpty()) {
        return {};
    }

    // Answer asynchronously via delayed D-Bus reply so KRunner queries never block the GUI thread
    message.setDelayedReply(true);
    const QDBusMessage pendingMsg = message;

    matchAsync(query, [pendingMsg](const KRunnerRemoteMatches& out) {
        if (pendingMsg.type() == QDBusMessage::MethodCallMessage) {
            QDBusConnection::sessionBus().send(pendingMsg.createReply(QVariant::fromValue(out)));
        }
    });
    return {};
}

void KRunnerAdaptor::SetActivationToken(const QString& token) {
    m_activationToken = token;
}

void KRunnerAdaptor::Run(const QString& matchId, const QString& actionId) {
    if (!m_controller) return;
    const QString token = m_activationToken;
    m_activationToken.clear();
    const auto it = m_lastMatches.constFind(matchId);
    if (it == m_lastMatches.constEnd()) return;
    const QString kind = it.value().first;
    QString payload = it.value().second;
    QString recordingPath;
    if (kind == QStringLiteral("phrase")) {
        // A result can outlive an edit. Resolve it again before speaking, holding or displaying it.
        const auto phrases = m_controller->typing().value(QStringLiteral("phrases")).toList();
        payload.clear();
        for (const auto& entry : phrases) {
            const auto phrase = entry.toMap();
            if (QStringLiteral("phrase:") + phrase.value(QStringLiteral("id")).toString() != matchId) continue;
            if (phrase.value(QStringLiteral("isHidden")).toBool()) return;
            recordingPath = phrase.value(QStringLiteral("recordingPath")).toString();
            payload = phrase.value(QStringLiteral("name")).toString();
            if (payload.isEmpty()) payload = phrase.value(QStringLiteral("text")).toString();
            break;
        }
    }

    if (kind == QStringLiteral("toggle_call_audio")) {
        m_controller->setCallAudioEnabled(!m_controller->callAudioEnabled());
        return;
    }
    if (kind == QStringLiteral("open_partner")) {
        emit m_controller->partnerDisplayRequested();
        return;
    }
    if (actionId == QStringLiteral("hold") && !payload.isEmpty()) {
        m_controller->holdExternalText(payload);
        emit m_controller->windowActivationRequested(token);
        return;
    }
    if (actionId == QStringLiteral("partner") && !payload.isEmpty()) {
        m_controller->showOnPartnerDisplay(payload);
        return;
    }
    if (!payload.isEmpty()) {
        // Never pollute private spoken history from external KRunner D-Bus activations
        m_controller->speakExternalText(payload, recordingPath);
    }
}
