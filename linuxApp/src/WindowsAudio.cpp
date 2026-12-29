#include "AudioSpeechEngine.h"
#include "ArrivingAudio.h"
#include "WindowsVoices.h"

#include <QAudioDevice>
#include <QAudioOutput>
#include <QBuffer>
#include <QElapsedTimer>
#include <QEventLoop>
#include <QFile>
#include <QMediaDevices>
#include <QMediaPlayer>
#include <QThread>
#include <QTimer>

#include <algorithm>
#include <functional>

namespace {
thread_local quint64 request = 0;

/** Lets the decoder wait for audio that has not arrived yet instead of seeing the end of the clip. */
class ArrivingAudioDevice : public QIODevice {
public:
    ArrivingAudioDevice(std::shared_ptr<ArrivingAudio> audio, std::function<bool()> cancelled)
        : m_audio(std::move(audio)), m_cancelled(std::move(cancelled)) {
        open(QIODevice::ReadOnly | QIODevice::Unbuffered);
    }
    bool isSequential() const override { return true; }
    bool atEnd() const override { return m_audio->finished() || m_cancelled(); }
    qint64 bytesAvailable() const override { return atEnd() ? 0 : 1; }

protected:
    qint64 readData(char* data, qint64 limit) override {
        while (!atEnd()) {
            const QByteArray audio = m_audio->take(limit, 20);
            if (audio.isEmpty()) continue;
            std::copy(audio.begin(), audio.end(), data);
            return audio.size();
        }
        return -1;
    }
    qint64 writeData(const char*, qint64) override { return -1; }

private:
    std::shared_ptr<ArrivingAudio> m_audio;
    std::function<bool()> m_cancelled;
};
}

AudioSpeechEngine::AudioSpeechEngine(QObject* parent, bool) : QObject(parent) {
    m_pool.setMaxThreadCount(1);
}

AudioSpeechEngine::~AudioSpeechEngine() {
    stop();
    m_pool.waitForDone();
}

QJsonArray AudioSpeechEngine::discoverSystemVoices() const { return WindowsVoices::installed(); }
bool AudioSpeechEngine::hasSystemSpeechBackend() const { return !discoverSystemVoices().isEmpty(); }
bool AudioSpeechEngine::playbackAvailable() const { return true; }
// Microphone sources are PipeWire names; Windows has none, so personal recording reports failure.
bool AudioSpeechEngine::isRealPhysicalMicSource(const QString&, const QString&) { return false; }
quint64 AudioSpeechEngine::nextSpeechRequestId() { return ++m_nextReqId; }
void AudioSpeechEngine::setThreadSpeechRequestId(quint64 id) { request = id; }

bool AudioSpeechEngine::hasAudioFilePlayerFor(const QString& path) const {
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly) || file.size() <= 0) return false;
    if (!path.endsWith(".wav", Qt::CaseInsensitive)) return true;
    const auto header = file.read(12);
    return file.size() > 44 && header.startsWith("RIFF") && header.endsWith("WAVE");
}

bool AudioSpeechEngine::playAudioFile(const QString& path) {
    return hasAudioFilePlayerFor(path) && enqueue({.file = path});
}

AudioSpeechEngine::StreamReply AudioSpeechEngine::streamAudio(const QByteArray& audio) {
    if (!request) return StreamReply::NeedsFile;
    Segment segment;
    {
        QMutexLocker lock(&m_lock);
        if (request <= m_cancelled || request < m_active) return StreamReply::NotWanted;
        if (m_stream && m_streamRequestId == request) {
            m_stream->append(audio);
            return StreamReply::Playing;
        }
        if (audio.isEmpty()) return StreamReply::NeedsFile;
        m_stream = std::make_shared<ArrivingAudio>();
        m_stream->append(audio);
        m_streamRequestId = request;
        segment.stream = m_stream;
    }
    return enqueue(std::move(segment)) ? StreamReply::Playing : StreamReply::NotWanted;
}

void AudioSpeechEngine::endAudioStream(bool complete) {
    QMutexLocker lock(&m_lock);
    if (!m_stream || m_streamRequestId != request) return;
    m_stream->end(complete);
    m_stream.reset();
}

bool AudioSpeechEngine::speakSystem(const QString& text, const QString& voice, const QString& language,
                                    double rate, double pitch) {
    return !text.trimmed().isEmpty() && enqueue({text, voice, language, {}, rate, pitch});
}

void AudioSpeechEngine::speakLocalCue(const QString& text, const QString& language) {
    if (!text.trimmed().isEmpty()) enqueue({text, {}, language}, true);
}

void AudioSpeechEngine::enqueuePause(qint64 ms) {
    if (ms > 0) enqueue({.delay = ms});
}

bool AudioSpeechEngine::enqueue(Segment segment, bool cue) {
    QMutexLocker lock(&m_lock);
    if (cue && isPlaying()) return false;
    const auto id = request ? request : nextSpeechRequestId();
    if (id <= m_cancelled || id < m_active) return false;
    if (id != m_active) {
        m_active = id;
        m_pool.clear();
        m_pending = 0;
        m_paused = false;
    }
    if (++m_pending == 1) emit playbackStateChanged(true, false);
    m_pool.start([this, id, segment = std::move(segment)] {
        if (id != m_active) return;
        const bool ok = play(segment, id);
        QMutexLocker guard(&m_lock);
        if (id != m_active) return;
        if (!ok) {
            m_cancelled = id;
            m_pool.clear();
            m_pending = 0;
            emit playbackFailed();
        } else if (--m_pending) {
            return;
        }
        m_paused = false;
        emit playbackStateChanged(false, false);
    });
    return true;
}

void AudioSpeechEngine::cancelSpeechUpTo(quint64 id) {
    QMutexLocker lock(&m_lock);
    m_cancelled = qMax(m_cancelled, id);
    if (m_active > id) return;
    m_active = 0;
    m_pool.clear();
    m_pending = 0;
    m_paused = false;
    emit playbackStateChanged(false, false);
}

void AudioSpeechEngine::stop() { cancelSpeechUpTo(m_nextReqId.load()); }
bool AudioSpeechEngine::isPlaying() const { return m_pending > 0; }
bool AudioSpeechEngine::isPaused() const { return m_paused; }
void AudioSpeechEngine::pause() {
    QMutexLocker lock(&m_lock);
    if (isPlaying() && !m_paused.exchange(true)) emit playbackStateChanged(true, true);
}
void AudioSpeechEngine::resume() {
    QMutexLocker lock(&m_lock);
    if (m_paused.exchange(false)) emit playbackStateChanged(true, false);
}

// The worker owns all multimedia objects. Stop only invalidates the request on the UI thread.
bool AudioSpeechEngine::play(const Segment& segment, quint64 id) {
    auto cancelled = [this, id] { return m_active != id; };
    if (segment.delay) {
        auto remaining = segment.delay;
        while (remaining > 0 && !cancelled()) {
            const auto step = qMin<qint64>(remaining, 15);
            QThread::msleep(step);
            if (!m_paused) remaining -= step;
        }
        return true;
    }

    QFile file(segment.file);
    if (!segment.file.isEmpty() && !file.open(QIODevice::ReadOnly)) return false;
    QMediaDevices devices;
    const auto device = QMediaDevices::defaultAudioOutput();
    if (device.isNull()) return false;
    QBuffer speech;
    QIODevice* source = &file;
    std::unique_ptr<ArrivingAudioDevice> arriving;
    std::atomic<bool> released{false};
    if (segment.stream) {
        arriving = std::make_unique<ArrivingAudioDevice>(segment.stream, [&] { return released || cancelled(); });
        source = arriving.get();
    } else if (!segment.clip.isEmpty()) {
        speech.setData(segment.clip);
        if (!speech.open(QIODevice::ReadOnly)) return false;
        source = &speech;
    } else if (segment.file.isEmpty()) {
        speech.setData(WindowsVoices::synthesize(segment.text, segment.voice, segment.language,
                                                segment.rate, segment.pitch, cancelled));
        if (!speech.open(QIODevice::ReadOnly)) return false;
        source = &speech;
    }
    if (cancelled() || (!segment.stream && !source->size())) return false;

    QEventLoop loop;
    QTimer check;
    QElapsedTimer progress;
    QAudioOutput output(device);
    QMediaPlayer player;
    bool complete = false;
    bool rejected = false;
    bool paused = false;
    player.setAudioOutput(&output);
    connect(&player, &QMediaPlayer::errorOccurred, &loop, [&] {
        rejected = true;
        loop.quit();
    });
    connect(&player, &QMediaPlayer::mediaStatusChanged, &loop, [&](auto status) {
        if (status == QMediaPlayer::EndOfMedia || status == QMediaPlayer::InvalidMedia) {
            complete = status == QMediaPlayer::EndOfMedia;
            rejected = !complete;
            loop.quit();
        }
    });
    connect(&player, &QMediaPlayer::positionChanged, &loop, [&] { progress.restart(); });
    connect(&devices, &QMediaDevices::audioOutputsChanged, &loop, [&] {
        if (QMediaDevices::defaultAudioOutput().id() != device.id()) loop.quit();
    });
    connect(&check, &QTimer::timeout, &loop, [&] {
        if (cancelled() || (segment.stream && segment.stream->broken())) {
            loop.quit();
            return;
        }
        if (paused != m_paused) {
            paused = m_paused;
            if (paused) player.pause();
            else player.play();
        }
        if (paused) progress.restart();
        if (progress.elapsed() > 10000) {
            rejected = true;
            loop.quit();
        }
    });
    // Never hand the decoder a profile URL or the text being spoken.
    QTimer::singleShot(0, &loop, [&] {
        if (cancelled() || QMediaDevices::defaultAudioOutput().id() != device.id()) return loop.quit();
        player.setSourceDevice(source);
        paused = m_paused;
        if (!paused && player.error() == QMediaPlayer::NoError) player.play();
    });
    progress.start();
    check.start(20);
    loop.exec();
    if (segment.stream) {
        // The request goes on after a clip that broke off: the backup voice speaks next.
        if (segment.stream->broken()) complete = true;
        released = true; // A decoder may still wait for audio.
    }
    player.stop();
    if (segment.stream && rejected && !complete) {
        const auto clip = segment.stream->waitForClip(cancelled);
        // Broken off: the request goes on for the backup voice. Cancelled: the result is not used.
        return clip.isEmpty() || play({.clip = clip}, id);
    }
    return complete;
}

bool AudioSpeechEngine::setCallAudioEnabled(bool) { return false; }
void AudioSpeechEngine::setCallMixRealMic(bool) {}
void AudioSpeechEngine::setCallRealMicSource(const QString&) {}
QString AudioSpeechEngine::callRealMicSource() const { return {}; }
QVariantList AudioSpeechEngine::discoverRealMicrophones() const { return {}; }
QString AudioSpeechEngine::callAudioStatus() const { return {}; }
bool AudioSpeechEngine::callRoutingAvailable() const { return false; }
