#include "ButtonPreviews.h"
#include "AudioSpeechEngine.h"

#include <KLocalizedString>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QStandardPaths>

ButtonPreviews::ButtonPreviews(const QString& dataDir, AudioSpeechEngine& speech)
    : m_speech(speech)
    , m_settings(dataDir + "/previews.ini", QSettings::IniFormat)
    , m_key(m_settings.value("output").toString()) {
    m_timeout.setSingleShot(true);
    connect(&m_timeout, &QTimer::timeout, this, &ButtonPreviews::cancel);
    m_delay.setSingleShot(true);
    m_delay.setInterval(250);
    connect(&m_delay, &QTimer::timeout, this, &ButtonPreviews::play);
    connect(&speech, &AudioSpeechEngine::playbackStateChanged, this, [this](bool playing, bool paused) {
        if (playing || paused) cancel();
    });
    connect(&m_list, &QProcess::finished, this, [this](int code) {
        const auto data = m_list.readAllStandardOutput();
        updateOutputs(code == 0 ? data : QByteArray{});
        if (m_refreshPending) refresh();
    });
    connect(&m_list, &QProcess::errorOccurred, this, [this] { updateOutputs({}); });
    auto env = QProcessEnvironment::systemEnvironment();
    env.insert("LC_ALL", "C");
    m_events.setProcessEnvironment(env);
    connect(&m_events, &QProcess::readyReadStandardOutput, this, [this] {
        while (m_events.canReadLine()) {
            if (m_events.readLine().contains(" on sink #")) refresh();
        }
    });
    connect(&m_events, &QProcess::finished, this, [this] { updateOutputs({}); });
    connect(&m_events, &QProcess::errorOccurred, this, [this] { updateOutputs({}); });
    if (!m_key.isEmpty()) refresh();
}

ButtonPreviews::~ButtonPreviews() {
    cancel();
    for (auto* process : {&m_list, &m_events}) {
        process->disconnect(this);
        process->kill();
        process->waitForFinished();
    }
}

void ButtonPreviews::refresh() {
    if (m_events.state() == QProcess::NotRunning)
        m_events.start("pactl", {"subscribe"});
    m_refreshPending = m_list.state() != QProcess::NotRunning;
    if (!m_refreshPending)
        m_list.start("pactl", {"-f", "json", "list", "sinks"});
}

QStringList ButtonPreviews::outputs() const {
    QStringList labels{i18n("Off")};
    for (const auto& output : m_outputs) labels.append(output.label);
    if (selected() > m_outputs.size()) labels.append(i18n("Output disconnected"));
    return labels;
}

int ButtonPreviews::selected() const {
    if (m_key.isEmpty()) return 0;
    for (int i = 0; i < m_outputs.size(); ++i)
        if (m_outputs[i].key == m_key) return i + 1;
    return m_outputs.size() + 1;
}

void ButtonPreviews::selectOutput(int index) {
    if (index < 0 || index > m_outputs.size()) return;
    cancel();
    m_key = index ? m_outputs[index - 1].key : QString{};
    m_settings.setValue("output", m_key);
    setWarning({});
    emit changed();
}

void ButtonPreviews::updateOutputs(const QByteArray& json) {
    QList<Output> outputs;
    const auto devices = QJsonDocument::fromJson(json);
    for (const auto& value : devices.array()) {
        const auto sink = value.toObject();
        const auto props = sink["properties"].toObject();
        const auto api = props["device.api"].toString();
        const auto name = sink["name"].toString();
        const auto serial = props["object.serial"].toVariant().toString();
        // A shared jack can silently switch to speakers without removing the node.
        // Only offer independent hardware sinks, never a monitor or the Call sink.
        if ((api != "alsa" && api != "bluez5") || name.isEmpty() || name == "wingmate_call_sink"
            || !serial.toULongLong() || sink["ports"].toArray().size() > 1) continue;
        const auto port = sink["ports"].toArray().first().toObject();
        if (port["availability"] == "not available" || port["availability"] == "no") continue;
        outputs.append({name + "/" + sink["active_port"].toString(),
                        sink["description"].toString(name), serial});
    }
    const auto previous = m_outputs.value(selected() - 1);
    const bool devicesChanged = m_outputs != outputs;
    m_outputs = outputs;
    if (previous != m_outputs.value(selected() - 1)) cancel();
    if (!devices.isArray() || m_events.state() == QProcess::NotRunning) {
        cancel();
        setWarning(i18n("Previews paused. Check PipeWire and pactl, then refresh outputs in Accessibility."));
    } else if (selected() > m_outputs.size()) {
        setWarning(i18n("Previews paused. Reconnect your output or choose another in Accessibility."));
    } else if (devicesChanged) {
        setWarning({});
    }
    if (devicesChanged) emit changed();
}

void ButtonPreviews::setWarning(const QString& message) {
    if (m_warning == message) return;
    m_warning = message;
    emit warningChanged();
}

void ButtonPreviews::explore(QObject* tile, const QString& text, const QString& language) {
    cancel();
    if (!tile || !selected() || selected() > m_outputs.size() || m_speech.isPlaying()
        || m_events.state() != QProcess::Running || text.trimmed().isEmpty()) return;
    m_tile = tile;
    connect(tile, &QObject::destroyed, this, &ButtonPreviews::cancel);
    m_text = text.trimmed().left(160);
    m_language = language.section('-', 0, 0).section('_', 0, 0).toLower();
    m_delay.start();
}

void ButtonPreviews::leave(QObject* tile) {
    if (tile == m_tile) cancel();
}

void ButtonPreviews::cancel() {
    m_delay.stop();
    m_timeout.stop();
    if (m_tile) disconnect(m_tile, &QObject::destroyed, this, &ButtonPreviews::cancel);
    m_tile = nullptr;
    m_text.clear();
    if (m_process) {
        m_process->disconnect(this);
        if (m_process->state() == QProcess::NotRunning) {
            m_process->deleteLater();
        } else {
            connect(m_process, &QProcess::finished, m_process, &QObject::deleteLater);
            m_process->kill();
        }
        m_process = nullptr;
    }
}

void ButtonPreviews::play() {
    if (m_speech.isPlaying()) return cancel();
    const auto serial = m_outputs.value(selected() - 1).serial;
    if (serial.isEmpty()) return cancel();
    const auto failed = [this] {
        cancel();
        setWarning(i18n("Preview failed. Check espeak-ng, pw-play and your output in Accessibility."));
    };
    auto* synth = new QProcess(this);
    m_process = synth;
    connect(synth, &QProcess::errorOccurred, this, failed);
    connect(synth, &QProcess::finished, this, [this, synth, serial, failed](int code) {
        if (code != 0) return failed();
        if (m_speech.isPlaying()) return cancel();
        synth->deleteLater();
        auto* player = new QProcess(this);
        m_process = player;
        connect(player, &QProcess::errorOccurred, this, failed);
        connect(player, &QProcess::finished, this, [this, failed](int code) {
            if (code != 0) return failed();
            cancel();
            setWarning({});
        });
        // Pin this instance even if the default changes or the device vanishes mid-cue.
        player->start("pw-play", {"--target", serial, "--properties",
            "{ node.dont-fallback=true node.dont-reconnect=true node.dont-move=true }", "-"});
        player->write(synth->readAllStandardOutput());
        player->closeWriteChannel();
    });
    synth->start(QStandardPaths::findExecutable("espeak-ng").isEmpty() ? "espeak" : "espeak-ng",
                 {"-v", m_language.isEmpty() ? "en" : m_language, "-s", "200", "--stdout", "--stdin"});
    synth->write(m_text.toUtf8());
    synth->closeWriteChannel();
    m_timeout.start(8000);
}
