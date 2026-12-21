#include "PersonalRecorder.h"
#include "AudioSpeechEngine.h"

#include <KLocalizedString>
#include <QDataStream>
#include <QFileInfo>

namespace {
constexpr int rate = 16000;
constexpr int maxBytes = rate * 2 * 60;
const QStringList pcmArguments{
    QStringLiteral("--raw"), QStringLiteral("--format=s16"), QStringLiteral("--rate=16000"),
    QStringLiteral("--channels=1"), QStringLiteral("-")
};

QByteArray wav(const QByteArray& samples) {
    QByteArray bytes;
    QDataStream out(&bytes, QIODevice::WriteOnly);
    out.setByteOrder(QDataStream::LittleEndian);
    out.writeRawData("RIFF", 4);
    out << quint32(36 + samples.size());
    out.writeRawData("WAVEfmt ", 8);
    out << quint32(16) << quint16(1) << quint16(1) << quint32(rate) << quint32(rate * 2) << quint16(2) << quint16(16);
    out.writeRawData("data", 4);
    out << quint32(samples.size());
    return bytes + samples;
}
}

PersonalRecorder::PersonalRecorder(QObject* parent)
    : QObject(parent) {
    m_process.setStandardErrorFile(QProcess::nullDevice());
    m_timeout.setSingleShot(true);
    connect(&m_timeout, &QTimer::timeout, this, &PersonalRecorder::fail);
    connect(&m_process, &QProcess::errorOccurred, this, [this](QProcess::ProcessError) {
        if (m_mode != Idle) fail();
    });
    connect(&m_process, &QProcess::finished, this, &PersonalRecorder::finished);
    connect(&m_process, &QProcess::readyReadStandardOutput, this, [this] {
        if (m_mode != Recording) return;
        m_samples += m_process.readAllStandardOutput();
        m_timeout.start(3000);
        if (m_samples.size() >= maxBytes) stop();
    });
}

PersonalRecorder::~PersonalRecorder() {
    cancel();
}

void PersonalRecorder::start() {
    cancel();
    m_mode = Resolving;
    emit changed();
    m_timeout.start(4000);
    m_process.start(QStringLiteral("pactl"), {QStringLiteral("get-default-source")});
}

void PersonalRecorder::finished(int code, QProcess::ExitStatus status) {
    if (m_mode == Idle) return;
    if (code != 0 || status != QProcess::NormalExit || m_mode == Recording) return fail();
    if (m_mode == Preview) return cancel();

    const QString source = QString::fromUtf8(m_process.readAllStandardOutput()).trimmed();
    if (!AudioSpeechEngine::isRealPhysicalMicSource(source, {})) return fail();
    // Pin the input so unplugging it cannot move capture to a call source or monitor.
    m_mode = Recording;
    m_timeout.start(4000);
    m_process.start(QStringLiteral("pw-record"), QStringList{
        QStringLiteral("--target"), source, QStringLiteral("--properties"), QStringLiteral("{ node.dont-reconnect = true }")
    } + pcmArguments);
}

void PersonalRecorder::stop() {
    if (!capturing()) return;
    if (m_samples.size() < 2) return fail();
    const auto bytes = wav(m_samples.left(qMin<qsizetype>(maxBytes, m_samples.size() / 2 * 2)));
    cancel();
    emit ready(QString::fromLatin1(bytes.toBase64()));
}

void PersonalRecorder::cancel() {
    if (m_mode == Idle) return;
    m_mode = Idle;
    m_timeout.stop();
    if (m_process.state() != QProcess::NotRunning) {
        m_process.kill();
        m_process.waitForFinished(1000);
    }
    m_samples.clear();
    emit changed();
}

void PersonalRecorder::fail() {
    const bool playback = previewing();
    cancel();
    emit failed(playback ? i18n("Could not preview this recording.")
                         : i18n("Recording failed. Check microphone access, the input device and PipeWire."));
}

void PersonalRecorder::preview(const QString& take, const QString& savedPath) {
    cancel();
    m_mode = Preview;
    emit changed();
    // Preview bypasses the speech queue, History and call bridge. Unsaved audio never touches disk.
    if (take.isEmpty()) {
        if (!QFileInfo(savedPath).isFile()) return fail();
        m_process.start(QStringLiteral("pw-play"), {savedPath});
    } else {
        const auto pcm = QByteArray::fromBase64(take.toLatin1()).mid(44);
        m_process.start(QStringLiteral("pw-play"), pcmArguments);
        m_process.write(pcm);
        m_process.closeWriteChannel();
    }
}
