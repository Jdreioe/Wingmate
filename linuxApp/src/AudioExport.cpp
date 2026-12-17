#include "AudioExport.h"

#include <QDataStream>
#include <QDeadlineTimer>
#include <QFile>
#include <QJsonObject>
#include <QProcess>
#include <QSaveFile>
#include <QStandardPaths>

namespace {
constexpr int sampleRate = 24000;

QByteArray wavHeader(quint32 size) {
    QByteArray bytes;
    QDataStream out(&bytes, QIODevice::WriteOnly);
    out.setByteOrder(QDataStream::LittleEndian);
    out.writeRawData("RIFF", 4);
    out << quint32(size + 36);
    out.writeRawData("WAVEfmt ", 8);
    out << quint32(16) << quint16(1) << quint16(1) << quint32(sampleRate)
        << quint32(sampleRate * 2) << quint16(2) << quint16(16);
    out.writeRawData("data", 4);
    out << size;
    return bytes;
}

// Feed only local bytes to the decoder. A playlist must never open other files or URLs.
QByteArray decode(const QString& ffmpeg, const QString& recording, const QByteArray& encoded,
                  const std::atomic_bool& cancelled) {
    QProcess process;
    process.setStandardErrorFile(QProcess::nullDevice());
    if (!recording.isEmpty()) process.setStandardInputFile(recording);
    process.start(ffmpeg, {"-nostdin", "-v", "error", "-xerror", "-protocol_whitelist", "pipe",
                           "-i", "pipe:0", "-vn", "-ac", "1", "-ar", QString::number(sampleRate),
                           "-f", "s16le", "pipe:1"});
    if (!process.waitForStarted()) return {};
    if (recording.isEmpty()) {
        process.write(encoded);
        process.closeWriteChannel();
    }
    QDeadlineTimer deadline(60000);
    while (!process.waitForFinished(100)) {
        if (cancelled || deadline.hasExpired() || process.state() == QProcess::NotRunning) {
            process.kill();
            process.waitForFinished();
            return {};
        }
    }
    if (process.exitStatus() != QProcess::NormalExit || process.exitCode()) return {};
    return process.readAllStandardOutput();
}
}

AudioExport::Result AudioExport::save(const QString& path, const QJsonArray& parts,
                                       const Synthesize& synthesize, const std::atomic_bool& cancelled) {
    const auto ffmpeg = QStandardPaths::findExecutable("ffmpeg");
    if (ffmpeg.isEmpty()) return Result::Unsupported;
    QSaveFile file(path);
    if (!path.endsWith(".wav", Qt::CaseInsensitive) || !file.open(QIODevice::WriteOnly)
        || !file.setPermissions(QFile::ReadOwner | QFile::WriteOwner)
        || file.write(wavHeader(0)) != 44) return Result::WriteFailed;

    for (const auto& value : parts) {
        if (cancelled) return Result::Cancelled;
        const auto part = value.toObject();
        const auto type = part.value("type").toString();
        QByteArray pcm;
        if (type == "pause") {
            pcm = QByteArray(qBound(0, part.value("millis").toInt(), 5000) * (sampleRate / 1000) * 2, 0);
        } else {
            QByteArray encoded;
            QString recording;
            if (type == "recording") {
                recording = part.value("path").toString();
                if (recording.isEmpty()) return Result::DecodeFailed;
            } else if (type == "speech") {
                encoded = synthesize(part);
                if (cancelled) return Result::Cancelled;
                if (encoded.isEmpty()) return Result::SynthesisFailed;
            } else return Result::Unsupported;
            pcm = decode(ffmpeg, recording, encoded, cancelled);
            if (cancelled) return Result::Cancelled;
            if (pcm.isEmpty()) return Result::DecodeFailed;
        }
        if (file.write(pcm) != pcm.size()) return Result::WriteFailed;
    }
    const auto size = file.pos() - 44;
    if (size <= 0) return Result::DecodeFailed;
    if (size > UINT32_MAX - 36 || !file.seek(0) || file.write(wavHeader(size)) != 44) return Result::WriteFailed;
    if (cancelled) return Result::Cancelled;
    return file.commit() ? Result::Saved : Result::WriteFailed;
}
