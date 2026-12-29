#include "AudioSpeechEngine.h"
#include "ArrivingAudio.h"

#include <KLocalizedString>

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonObject>
#include <QProcess>
#include <QRegularExpression>
#include <QRunnable>
#include <QStandardPaths>
#include <QTemporaryFile>
#include <QThread>

#include <cerrno>
#include <csignal>
#include <functional>
#include <sys/syscall.h>
#include <unistd.h>

namespace {
constexpr const char* kVirtualSinkName = "wingmate_call_sink";
constexpr const char* kVirtualMicSourceName = "wingmate_virtual_mic";

thread_local quint64 tlsSpeechRequestId = 0;

int openPidFd(qint64 pid) {
#ifdef SYS_pidfd_open
    if (pid <= 0) return -1;
    return static_cast<int>(::syscall(SYS_pidfd_open, static_cast<pid_t>(pid), 0u));
#else
    Q_UNUSED(pid);
    return -1;
#endif
}

void sendSignalSafe(int pidFd, qint64 pid, int sig) {
#ifdef SYS_pidfd_send_signal
    if (pidFd >= 0) {
        ::syscall(SYS_pidfd_send_signal, pidFd, sig, nullptr, 0u);
        return;
    }
#else
    Q_UNUSED(pidFd);
#endif
    if (pid > 0) {
        ::kill(static_cast<pid_t>(pid), sig);
    }
}

void closePidFd(int& pidFd) {
    if (pidFd >= 0) {
        ::close(pidFd);
        pidFd = -1;
    }
}

class AudioTask : public QRunnable {
public:
    explicit AudioTask(std::function<void()> fn) : m_fn(std::move(fn)) {}
    void run() override { m_fn(); }
private:
    std::function<void()> m_fn;
};
}

AudioSpeechEngine::AudioSpeechEngine(QObject* parent, bool enableStartupCleanup)
    : QObject(parent)
    , m_callStatus(i18n("Off — speaking to default speakers")) {
    // Strictly sequential managed audio worker so playback threads always join cleanly on shutdown
    m_playbackPool.setMaxThreadCount(1);
    m_cuePool.setMaxThreadCount(1);
    // Clean up orphaned PipeWire virtual-mic modules ONLY for the primary live instance (never tests)
    // and ONLY if their stamped owner PID is dead.
    if (enableStartupCleanup) {
        m_cuePool.start(new AudioTask([this]() {
            if (m_shuttingDown.load() || m_callAudioEnabled.load()) return;
            const QString pactl = findExecutable({QStringLiteral("pactl")});
            if (!pactl.isEmpty()) {
                QMutexLocker toggleLock(&m_callToggleMutex);
                if (!m_callAudioEnabled.load()) {
                    cleanupStalePipeWireModules(pactl);
                }
            }
        }));
    }
}

AudioSpeechEngine::~AudioSpeechEngine() {
    m_shuttingDown.store(true);
    stop();
    {
        ++m_cueGen;
        QMutexLocker cueLock(&m_cueMutex);
        killCueProcessLocked();
    }
    m_cuePool.waitForDone(1500);
    m_playbackPool.waitForDone(3000);
    teardownPipeWireVirtualMic();
}

quint64 AudioSpeechEngine::nextSpeechRequestId() {
    return ++m_nextReqId;
}

void AudioSpeechEngine::setThreadSpeechRequestId(quint64 reqId) {
    tlsSpeechRequestId = reqId;
}

void AudioSpeechEngine::cancelSpeechUpTo(quint64 reqId) {
    quint64 cur = m_cancelledUpTo.load();
    while (reqId > cur && !m_cancelledUpTo.compare_exchange_weak(cur, reqId)) {}
    ++m_generation;
    {
        QMutexLocker lock(&m_mutex);
        m_segmentQueue.clear();
        killActiveProcessesLocked();
        m_playing.store(false);
        m_paused.store(false);
        m_pauseRequested.store(false);
    }
    emit playbackStateChanged(false, false);
}

QString AudioSpeechEngine::findExecutable(const QStringList& candidates) const {
    for (const QString& c : candidates) {
        const QString found = QStandardPaths::findExecutable(c);
        if (!found.isEmpty()) return found;
    }
    return {};
}

QString AudioSpeechEngine::secureRuntimeDir() const {
    QString dir = QStandardPaths::writableLocation(QStandardPaths::RuntimeLocation);
    if (dir.isEmpty()) dir = QStandardPaths::writableLocation(QStandardPaths::TempLocation);
    const QString sub = dir + QStringLiteral("/wingmate-audio");
    QDir().mkpath(sub);
    QFile::setPermissions(sub, QFileDevice::ReadOwner | QFileDevice::WriteOwner | QFileDevice::ExeOwner);
    return sub;
}

bool AudioSpeechEngine::playbackAvailable() const {
    return !findExecutable({QStringLiteral("pw-play"), QStringLiteral("paplay"), QStringLiteral("ffplay")}).isEmpty();
}

bool AudioSpeechEngine::callRoutingAvailable() const {
    return playbackAvailable() && !findExecutable({QStringLiteral("pactl")}).isEmpty();
}

bool AudioSpeechEngine::hasSystemSpeechBackend() const {
    const QString espeak = findExecutable({QStringLiteral("espeak-ng"), QStringLiteral("espeak")});
    return !espeak.isEmpty() && playbackAvailable();
}

bool AudioSpeechEngine::hasAudioFilePlayerFor(const QString& path) const {
    if (path.isEmpty() || !QFileInfo(path).isFile()) return false;
    QFile source(path);
    if (!source.open(QIODevice::ReadOnly) || source.size() == 0) return false;
    // Reject damaged recordings before enqueue so the core can still speak the text.
    if (path.endsWith(QStringLiteral(".wav"), Qt::CaseInsensitive)) {
        const auto header = source.read(12);
        if (source.size() <= 44 || !header.startsWith("RIFF") || !header.endsWith("WAVE")) return false;
    }
    const QString pwPlay = findExecutable({QStringLiteral("pw-play"), QStringLiteral("paplay")});
    const QString ffplay = findExecutable({QStringLiteral("ffplay")});
    if (path.endsWith(QStringLiteral(".wav"), Qt::CaseInsensitive)) {
        return !pwPlay.isEmpty() || !ffplay.isEmpty();
    }
    // Non-WAV (e.g. MP3 from cloud TTS): pw-play supports MP3 with modern libsndfile or via ffmpeg transcode, or ffplay directly
    const QString ffmpeg = findExecutable({QStringLiteral("ffmpeg")});
    return !ffplay.isEmpty() || (!pwPlay.isEmpty() && (!ffmpeg.isEmpty() || pwPlay.endsWith(QStringLiteral("pw-play"))));
}

QJsonArray AudioSpeechEngine::discoverSystemVoices() const {
    QMutexLocker cacheLock(&m_voicesCacheMutex);
    if (m_voicesLoaded) {
        return m_cachedVoices;
    }

    QJsonArray result;
    QSet<QString> validNames;
    const QString espeak = findExecutable({QStringLiteral("espeak-ng"), QStringLiteral("espeak")});
    if (!espeak.isEmpty()) {
        QProcess proc;
        proc.start(espeak, {QStringLiteral("--voices")});
        if (proc.waitForFinished(3000) && proc.exitCode() == 0) {
            const QString out = QString::fromUtf8(proc.readAllStandardOutput());
            const QStringList lines = out.split('\n', Qt::SkipEmptyParts);
            for (int i = 1; i < lines.size(); ++i) {
                const QStringList cols = lines[i].trimmed().split(QRegularExpression(QStringLiteral("\\s+")), Qt::SkipEmptyParts);
                if (cols.size() >= 4) {
                    const QString lang = cols[1];
                    const QString name = cols[3];
                    validNames.insert(name);
                    validNames.insert(lang);
                    QJsonObject obj;
                    obj[QStringLiteral("name")] = name;
                    obj[QStringLiteral("displayName")] = name + QStringLiteral(" (") + lang + QStringLiteral(")");
                    obj[QStringLiteral("language")] = lang;
                    result.append(obj);
                }
            }
        }
    }

    if (result.isEmpty()) {
        QJsonObject fallback;
        fallback[QStringLiteral("name")] = QStringLiteral("default");
        fallback[QStringLiteral("displayName")] = i18n("System Default (en-US)");
        fallback[QStringLiteral("language")] = QStringLiteral("en-US");
        result.append(fallback);
    }

    m_cachedVoices = result;
    m_validEspeakVoices = validNames;
    m_voicesLoaded = true;
    return m_cachedVoices;
}

QString AudioSpeechEngine::resolveEspeakVoiceArg(const QString& voiceName, const QString& language) const {
    discoverSystemVoices();
    QMutexLocker cacheLock(&m_voicesCacheMutex);
    if (!voiceName.isEmpty() && voiceName != QStringLiteral("default") && m_validEspeakVoices.contains(voiceName)) {
        // --voices uses underscores for spaces, but -v expects the original name.
        // Keep the stored voice identifier stable across upgrades.
        return QString(voiceName).replace(QLatin1Char('_'), QLatin1Char(' '));
    }
    if (!language.isEmpty()) {
        const QString norm = language.trimmed().toLower();
        if (m_validEspeakVoices.contains(norm)) return norm;
        const QString base = norm.section(QRegularExpression(QStringLiteral("[-_]")), 0, 0);
        if (!base.isEmpty()) return base;
    }
    return QStringLiteral("en");
}

void AudioSpeechEngine::signalActiveProcessesLocked(int sig) {
    if (m_activePidFd >= 0 || m_activePid > 0) {
        sendSignalSafe(m_activePidFd, m_activePid, sig);
    }
    if (m_monitorPidFd >= 0 || m_monitorPid > 0) {
        sendSignalSafe(m_monitorPidFd, m_monitorPid, sig);
    }
}

void AudioSpeechEngine::killActiveProcessesLocked() {
    signalActiveProcessesLocked(SIGCONT);
    signalActiveProcessesLocked(SIGTERM);
}

void AudioSpeechEngine::killCueProcessLocked() {
    if (m_cuePidFd >= 0 || m_cuePid > 0) {
        sendSignalSafe(m_cuePidFd, m_cuePid, SIGTERM);
    }
}

bool AudioSpeechEngine::enqueueSegment(const PendingSegment& seg) {
    if (m_shuttingDown.load()) return false;
    if (seg.requestId <= m_cancelledUpTo.load()) return true;

    bool shouldLaunchWorker = false;
    {
        QMutexLocker lock(&m_mutex);
        if (seg.requestId <= m_cancelledUpTo.load()) return true;
        // Strict monotonic ordering: an older speech request finishing late must NEVER cut off a newer one
        if (seg.requestId < m_activeRequestId) {
            return true;
        }
        if (seg.requestId > m_activeRequestId) {
            ++m_generation;
            m_segmentQueue.clear();
            killActiveProcessesLocked();
            m_activeRequestId = seg.requestId;
        }
        m_segmentQueue.append(seg);
        if (!m_workerRunning) {
            m_workerRunning = true;
            shouldLaunchWorker = true;
        }
    }

    if (shouldLaunchWorker) {
        m_playbackPool.start(new AudioTask([this]() {
            processNextSegment();
        }));
    }
    return true;
}

bool AudioSpeechEngine::speakSystem(const QString& text, const QString& voiceName, const QString& language, double rate, double pitch) {
    if (m_shuttingDown.load() || text.trimmed().isEmpty()) return true;
    const quint64 reqId = tlsSpeechRequestId != 0 ? tlsSpeechRequestId : nextSpeechRequestId();
    if (reqId <= m_cancelledUpTo.load()) return true;
    if (!hasSystemSpeechBackend()) return false;

    PendingSegment seg;
    seg.requestId = reqId;
    seg.kind = SegmentKind::SystemText;
    seg.text = text;
    seg.voiceName = voiceName;
    seg.language = language;
    seg.rate = rate;
    seg.pitch = pitch;
    return enqueueSegment(seg);
}

bool AudioSpeechEngine::playAudioFile(const QString& path) {
    if (m_shuttingDown.load()) return false;
    const quint64 reqId = tlsSpeechRequestId != 0 ? tlsSpeechRequestId : nextSpeechRequestId();
    if (reqId <= m_cancelledUpTo.load()) return true;
    if (!hasAudioFilePlayerFor(path)) return false;

    PendingSegment seg;
    seg.requestId = reqId;
    seg.kind = SegmentKind::AudioFile;
    seg.filePath = path;
    return enqueueSegment(seg);
}

AudioSpeechEngine::StreamReply AudioSpeechEngine::streamAudio(const QByteArray& audio) {
    const quint64 reqId = tlsSpeechRequestId;
    if (m_shuttingDown.load() || reqId == 0) return StreamReply::NeedsFile;
    if (reqId <= m_cancelledUpTo.load()) return StreamReply::NotWanted;

    {
        QMutexLocker lock(&m_mutex);
        if (reqId < m_activeRequestId) return StreamReply::NotWanted;
        if (m_stream && m_streamRequestId == reqId) {
            m_stream->append(audio);
            return StreamReply::Playing;
        }
    }
    if (audio.isEmpty()) return StreamReply::NeedsFile;
    if (findExecutable({QStringLiteral("ffmpeg")}).isEmpty()
        || findExecutable({QStringLiteral("pw-play"), QStringLiteral("paplay")}).isEmpty()) {
        return StreamReply::NeedsFile;
    }
    PendingSegment seg;
    seg.requestId = reqId;
    seg.kind = SegmentKind::AudioStream;
    seg.stream = std::make_shared<ArrivingAudio>();
    seg.stream->append(audio);
    {
        QMutexLocker lock(&m_mutex);
        m_stream = seg.stream;
        m_streamRequestId = reqId;
    }
    return enqueueSegment(seg) ? StreamReply::Playing : StreamReply::NeedsFile;
}

void AudioSpeechEngine::endAudioStream(bool complete) {
    QMutexLocker lock(&m_mutex);
    if (!m_stream || m_streamRequestId != tlsSpeechRequestId) return;
    m_stream->end(complete);
    m_stream.reset();
}

void AudioSpeechEngine::enqueuePause(qint64 durationMs) {
    if (m_shuttingDown.load() || durationMs <= 0) return;
    quint64 reqId = tlsSpeechRequestId;
    if (reqId == 0) {
        QMutexLocker lock(&m_mutex);
        reqId = m_activeRequestId;
    }
    if (reqId == 0 || reqId <= m_cancelledUpTo.load()) return;

    PendingSegment seg;
    seg.requestId = reqId;
    seg.kind = SegmentKind::Pause;
    seg.pauseMs = qBound(qint64(10), durationMs, qint64(5000));
    enqueueSegment(seg);
}

void AudioSpeechEngine::speakLocalCue(const QString& text, const QString& language) {
    const QString trimmed = text.trimmed();
    if (m_shuttingDown.load() || trimmed.isEmpty() || m_playing.load()) return;
    if (!hasSystemSpeechBackend()) return;

    const quint64 gen = ++m_cueGen;
    {
        QMutexLocker cueLock(&m_cueMutex);
        killCueProcessLocked();
    }

    m_cuePool.start(new AudioTask([this, gen, trimmed, language]() {
        if (m_shuttingDown.load() || m_cueGen.load() != gen || m_playing.load()) return;
        const QString espeak = findExecutable({QStringLiteral("espeak-ng"), QStringLiteral("espeak")});
        const QString pwPlay = findExecutable({QStringLiteral("pw-play"), QStringLiteral("paplay")});
        const QString ffplay = findExecutable({QStringLiteral("ffplay")});
        if (espeak.isEmpty() || (pwPlay.isEmpty() && ffplay.isEmpty())) return;

        QTemporaryFile wavFile(secureRuntimeDir() + QStringLiteral("/cue-XXXXXX.wav"));
        wavFile.setAutoRemove(true);
        if (!wavFile.open()) return;
        wavFile.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
        const QString tmpPath = wavFile.fileName();
        wavFile.close();

        const QString voiceArg = resolveEspeakVoiceArg({}, language);
        QProcess synth;
        synth.start(espeak, {
            QStringLiteral("-v"), voiceArg,
            QStringLiteral("-s"), QStringLiteral("200"),
            QStringLiteral("-w"), tmpPath,
            QStringLiteral("--stdin")
        });
        if (!synth.waitForStarted(1500)) return;
        synth.write(trimmed.toUtf8());
        synth.closeWriteChannel();
        if (!synth.waitForFinished(4000) || synth.exitCode() != 0 || !QFile::exists(tmpPath)) return;
        if (m_shuttingDown.load() || m_cueGen.load() != gen || m_playing.load()) return;

        // Always play auditory scanning cues ONLY to the default local speakers (never to Call Virtual Mic)
        QProcess player;
        if (!pwPlay.isEmpty()) {
            player.start(pwPlay, {tmpPath});
        } else {
            player.start(ffplay, {QStringLiteral("-nodisp"), QStringLiteral("-autoexit"), QStringLiteral("-loglevel"), QStringLiteral("quiet"), tmpPath});
        }
        if (!player.waitForStarted(1500)) return;
        const qint64 pid = player.processId();
        const int pidFd = openPidFd(pid);
        {
            QMutexLocker cueLock(&m_cueMutex);
            if (m_shuttingDown.load() || m_cueGen.load() != gen || m_playing.load()) {
                sendSignalSafe(pidFd, pid, SIGTERM);
                int tmpFd = pidFd;
                closePidFd(tmpFd);
                player.waitForFinished(1000);
                return;
            }
            m_cuePid = pid;
            m_cuePidFd = pidFd;
        }
        player.waitForFinished(5000);
        {
            QMutexLocker cueLock(&m_cueMutex);
            closePidFd(m_cuePidFd);
            m_cuePid = -1;
        }
    }));
}

void AudioSpeechEngine::processNextSegment() {
    while (!m_shuttingDown.load()) {
        PendingSegment seg;
        quint64 gen = 0;
        {
            QMutexLocker lock(&m_mutex);
            while (!m_segmentQueue.isEmpty()
                   && (m_segmentQueue.first().requestId <= m_cancelledUpTo.load()
                       || m_segmentQueue.first().requestId < m_activeRequestId)) {
                m_segmentQueue.removeFirst();
            }
            if (m_segmentQueue.isEmpty()) {
                m_workerRunning = false;
                m_playing.store(false);
                m_paused.store(false);
                m_pauseRequested.store(false);
                emit playbackStateChanged(false, false);
                return;
            }
            seg = m_segmentQueue.takeFirst();
            gen = ++m_generation;
            m_playing.store(true);
            m_paused.store(m_pauseRequested.load());
        }

        emit playbackStateChanged(true, m_paused.load());

        // Hold cleanly between segments if Pause was requested during synthesis or a previous segment
        while (m_pauseRequested.load() && !m_shuttingDown.load() && m_generation.load() == gen) {
            QThread::msleep(25);
        }
        if (m_shuttingDown.load() || m_generation.load() != gen) continue;

        if (seg.kind == SegmentKind::SystemText) {
            runSystemSpeechBlocking(gen, seg);
        } else if (seg.kind == SegmentKind::AudioFile) {
            const bool callMode = m_callAudioEnabled.load();
            runAudioFileBlocking(
                gen,
                seg.filePath,
                callMode ? QString::fromLatin1(kVirtualSinkName) : QString{},
                callMode
            );
        } else if (seg.kind == SegmentKind::AudioStream) {
            runAudioStreamBlocking(gen, *seg.stream, m_callAudioEnabled.load());
        } else if (seg.kind == SegmentKind::Pause) {
            runPauseBlocking(gen, seg.pauseMs);
        }
    }

    QMutexLocker lock(&m_mutex);
    m_workerRunning = false;
    m_playing.store(false);
    m_paused.store(false);
    emit playbackStateChanged(false, false);
}

void AudioSpeechEngine::runPauseBlocking(quint64 gen, qint64 durationMs) {
    qint64 remaining = durationMs;
    while (remaining > 0 && !m_shuttingDown.load() && m_generation.load() == gen) {
        if (m_pauseRequested.load()) {
            QThread::msleep(25);
            continue;
        }
        const qint64 step = qMin<qint64>(remaining, 25);
        QThread::msleep(static_cast<unsigned long>(step));
        remaining -= step;
    }
}

void AudioSpeechEngine::runSystemSpeechBlocking(quint64 gen, const PendingSegment& seg) {
    if (m_shuttingDown.load() || m_generation.load() != gen || seg.requestId <= m_cancelledUpTo.load()) return;

    const QString espeak = findExecutable({QStringLiteral("espeak-ng"), QStringLiteral("espeak")});
    if (espeak.isEmpty()) return;

    QTemporaryFile wavFile(secureRuntimeDir() + QStringLiteral("/speech-XXXXXX.wav"));
    wavFile.setAutoRemove(true);
    if (!wavFile.open()) return;
    wavFile.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
    const QString tmpPath = wavFile.fileName();
    wavFile.close();

    const QString voiceArg = resolveEspeakVoiceArg(seg.voiceName, seg.language);
    const int wpm = qBound(80, static_cast<int>(170.0 * seg.rate), 360);
    const int pitchVal = qBound(0, static_cast<int>(50.0 * seg.pitch), 99);

    // Spoken text is written privately to stdin (never passed on CLI argv)
    QStringList args;
    args << QStringLiteral("-v") << voiceArg
         << QStringLiteral("-s") << QString::number(wpm)
         << QStringLiteral("-p") << QString::number(pitchVal)
         << QStringLiteral("-w") << tmpPath
         << QStringLiteral("--stdin");

    QProcess synth;
    synth.start(espeak, args);
    if (!synth.waitForStarted(2000)) return;
    synth.write(seg.text.toUtf8());
    synth.closeWriteChannel();
    if (!synth.waitForFinished(10000) || synth.exitCode() != 0 || !QFile::exists(tmpPath)) {
        return;
    }

    if (m_shuttingDown.load() || m_generation.load() != gen || seg.requestId <= m_cancelledUpTo.load()) return;
    const bool callMode = m_callAudioEnabled.load();
    runAudioFileBlocking(
        gen,
        tmpPath,
        callMode ? QString::fromLatin1(kVirtualSinkName) : QString{},
        callMode
    );
}

void AudioSpeechEngine::runAudioFileBlocking(quint64 gen, const QString& path, const QString& sinkName, bool monitorLocally) {
    if (m_shuttingDown.load() || m_generation.load() != gen) return;

    QString playablePath = path;
    QTemporaryFile tempWav(secureRuntimeDir() + QStringLiteral("/play-XXXXXX.wav"));
    tempWav.setAutoRemove(true);

    const QString pwPlay = findExecutable({QStringLiteral("pw-play"), QStringLiteral("paplay")});
    const QString ffmpeg = findExecutable({QStringLiteral("ffmpeg")});
    const QString ffplay = findExecutable({QStringLiteral("ffplay")});

    if (!path.endsWith(QStringLiteral(".wav"), Qt::CaseInsensitive) && !ffmpeg.isEmpty() && !pwPlay.isEmpty()) {
        if (tempWav.open()) {
            tempWav.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
            const QString wavPath = tempWav.fileName();
            tempWav.close();
            QProcess conv;
            conv.start(ffmpeg, {QStringLiteral("-y"), QStringLiteral("-loglevel"), QStringLiteral("error"), QStringLiteral("-i"), path, wavPath});
            if (conv.waitForFinished(8000) && conv.exitCode() == 0 && QFile::exists(wavPath)) {
                playablePath = wavPath;
            }
        }
    }
    if (m_shuttingDown.load() || m_generation.load() != gen) return;

    auto startPlayer = [&](const QString& targetSink) -> QProcess* {
        auto* p = new QProcess();
        const bool canUsePwPlay = !pwPlay.isEmpty()
            && (playablePath.endsWith(QStringLiteral(".wav"), Qt::CaseInsensitive) || pwPlay.endsWith(QStringLiteral("pw-play")));
        if (canUsePwPlay) {
            QStringList args;
            if (!targetSink.isEmpty()) {
                if (pwPlay.endsWith(QStringLiteral("pw-play"))) args << QStringLiteral("--target") << targetSink;
                else args << QStringLiteral("--device=") + targetSink;
            }
            args << playablePath;
            p->start(pwPlay, args);
            return p;
        }
        if (!ffplay.isEmpty()) {
            QProcessEnvironment env = QProcessEnvironment::systemEnvironment();
            if (!targetSink.isEmpty()) env.insert(QStringLiteral("PULSE_SINK"), targetSink);
            p->setProcessEnvironment(env);
            p->start(ffplay, {QStringLiteral("-nodisp"), QStringLiteral("-autoexit"), QStringLiteral("-loglevel"), QStringLiteral("quiet"), playablePath});
            return p;
        }
        delete p;
        return nullptr;
    };

    QProcess* primary = startPlayer(sinkName);
    if (!primary || !primary->waitForStarted(2000)) {
        delete primary;
        return;
    }

    QProcess* monitor = nullptr;
    if (monitorLocally && !sinkName.isEmpty()) {
        monitor = startPlayer({});
        if (monitor && !monitor->waitForStarted(2000)) {
            delete monitor;
            monitor = nullptr;
        }
    }

    if (!trackPlayers(gen, *primary, monitor)) {
        primary->waitForFinished(1000);
        if (monitor) monitor->waitForFinished(1000);
        delete primary;
        delete monitor;
        return;
    }

    primary->waitForFinished(-1);
    if (monitor) {
        monitor->waitForFinished(3000);
        delete monitor;
    }
    delete primary;
    untrackPlayers();
}

// Lets Pause and Stop reach the players. When the request was replaced meanwhile, ends them and returns false.
bool AudioSpeechEngine::trackPlayers(quint64 gen, const QProcess& primary, const QProcess* monitor) {
    const qint64 primaryPid = primary.processId();
    int primaryPidFd = openPidFd(primaryPid);
    const qint64 monitorPid = monitor ? monitor->processId() : -1;
    int monitorPidFd = monitor ? openPidFd(monitorPid) : -1;

    QMutexLocker lock(&m_mutex);
    if (m_shuttingDown.load() || m_generation.load() != gen) {
        sendSignalSafe(primaryPidFd, primaryPid, SIGTERM);
        if (monitor) sendSignalSafe(monitorPidFd, monitorPid, SIGTERM);
        closePidFd(primaryPidFd);
        closePidFd(monitorPidFd);
        return false;
    }
    m_activePid = primaryPid;
    m_activePidFd = primaryPidFd;
    m_monitorPid = monitorPid;
    m_monitorPidFd = monitorPidFd;
    if (m_pauseRequested.load()) {
        signalActiveProcessesLocked(SIGSTOP);
        m_paused.store(true);
        emit playbackStateChanged(true, true);
    }
    return true;
}

// Call ONLY after waitForFinished() completes, guaranteeing zero PID reuse races.
void AudioSpeechEngine::untrackPlayers() {
    QMutexLocker lock(&m_mutex);
    closePidFd(m_activePidFd);
    closePidFd(m_monitorPidFd);
    m_activePid = -1;
    m_monitorPid = -1;
}

void AudioSpeechEngine::runAudioStreamBlocking(quint64 gen, ArrivingAudio& stream, bool callMode) {
    if (streamToPlayers(gen, stream, callMode)) return;
    const QByteArray clip = stream.waitForClip([&] { return m_shuttingDown.load() || m_generation.load() != gen; });
    QTemporaryFile file(secureRuntimeDir() + QStringLiteral("/play-XXXXXX.") + (stream.wavSampleRate() ? QStringLiteral("wav") : QStringLiteral("mp3")));
    if (clip.isEmpty() || !file.open() || file.write(clip) != clip.size() || !file.flush()) return;
    runAudioFileBlocking(gen, file.fileName(), callMode ? QString::fromLatin1(kVirtualSinkName) : QString{}, callMode);
}

// ffmpeg decodes what has arrived straight into the player. A call gets its own pair next to the local one.
// False when a program failed, so the clip still has to be played.
bool AudioSpeechEngine::streamToPlayers(quint64 gen, ArrivingAudio& stream, bool callMode) {
    const QString ffmpeg = findExecutable({QStringLiteral("ffmpeg")});
    const QString player = findExecutable({QStringLiteral("pw-play"), QStringLiteral("paplay")});
    const bool pipeWire = player.endsWith(QStringLiteral("pw-play"));
    // ffmpeg holds back the first 64 KB of a WAV file, so it gets the bare samples instead.
    const quint32 sampleRate = stream.wavSampleRate();
    const QStringList inputFormat = sampleRate
        ? QStringList{QStringLiteral("-skip_initial_bytes"), QString::number(ArrivingAudio::wavHeaderBytes),
                      QStringLiteral("-f"), QStringLiteral("s16le"), QStringLiteral("-ar"), QString::number(sampleRate),
                      QStringLiteral("-ac"), QStringLiteral("1")}
        : QStringList{QStringLiteral("-f"), QStringLiteral("mp3")};

    struct Output {
        QProcess decoder;
        QProcess player;
    };
    auto open = [&](const QString& sink) -> std::unique_ptr<Output> {
        auto output = std::make_unique<Output>();
        output->decoder.setStandardOutputProcess(&output->player);
        output->decoder.start(ffmpeg, QStringList{
            QStringLiteral("-loglevel"), QStringLiteral("quiet"),
            // Start with the first frame instead of collecting seconds of audio to inspect.
            QStringLiteral("-probesize"), QStringLiteral("32"), QStringLiteral("-analyzeduration"), QStringLiteral("0"),
        } + inputFormat + QStringList{
            QStringLiteral("-i"), QStringLiteral("pipe:0"),
            QStringLiteral("-f"), QStringLiteral("s16le"), QStringLiteral("-ar"), QStringLiteral("44100"),
            QStringLiteral("-ac"), QStringLiteral("1"), QStringLiteral("-flush_packets"), QStringLiteral("1"),
            QStringLiteral("pipe:1")});
        QStringList args{QStringLiteral("--raw"), QStringLiteral("--rate=44100"), QStringLiteral("--channels=1")};
        if (!sink.isEmpty()) args << (pipeWire ? QStringLiteral("--target=") : QStringLiteral("--device=")) + sink;
        if (pipeWire) args << QStringLiteral("--format=s16") << QStringLiteral("-");
        else args << QStringLiteral("--format=s16le");
        output->player.start(player, args);
        if (output->decoder.waitForStarted(2000) && output->player.waitForStarted(2000)) return output;
        return nullptr;
    };

    const auto primary = open(callMode ? QString::fromLatin1(kVirtualSinkName) : QString{});
    if (!primary) return false;
    const auto monitor = callMode ? open({}) : nullptr;
    const bool tracked = trackPlayers(gen, primary->player, monitor ? &monitor->player : nullptr);

    bool allSent = false;
    auto current = [&] { return !m_shuttingDown.load() && m_generation.load() == gen && !stream.broken(); };
    // This thread has no event loop, so only waiting notices that a program ended.
    const auto running = [](QProcess& process) { return process.state() != QProcess::NotRunning && !process.waitForFinished(0); };
    while (tracked && current() && running(primary->player) && (allSent || running(primary->decoder))) {
        const QByteArray audio = allSent ? QByteArray{} : stream.take(64 * 1024, 20);
        bool sending = false;
        for (Output* output : {primary.get(), monitor.get()}) {
            if (!output || !running(output->decoder)) continue;
            if (!audio.isEmpty()) output->decoder.write(audio);
            if (output->decoder.bytesToWrite() > 0) output->decoder.waitForBytesWritten(20);
            sending = sending || output->decoder.bytesToWrite() > 0;
        }
        if (!allSent && !sending && stream.finished()) {
            allSent = true;
            primary->decoder.closeWriteChannel();
            if (monitor) monitor->decoder.closeWriteChannel();
        }
        if (allSent) primary->player.waitForFinished(20);
    }

    const bool playedOut = tracked && current();
    const auto succeeded = [](QProcess& process) {
        process.waitForFinished(1000);
        return process.state() == QProcess::NotRunning && process.exitStatus() == QProcess::NormalExit && process.exitCode() == 0;
    };
    const bool failed = playedOut && !(allSent && succeeded(primary->decoder) && succeeded(primary->player));
    for (Output* output : {primary.get(), monitor.get()}) {
        if (!output) continue;
        // The local copy of a call may end slightly later.
        if (!playedOut || !output->player.waitForFinished(3000)) output->player.kill();
        output->player.waitForFinished(1000);
        output->decoder.kill();
        output->decoder.waitForFinished(1000);
    }
    if (tracked) untrackPlayers();
    return !failed;
}

void AudioSpeechEngine::pause() {
    QMutexLocker lock(&m_mutex);
    if (!m_playing.load()) return;
    m_pauseRequested.store(true);
    if (m_activePidFd >= 0 || m_activePid > 0) {
        signalActiveProcessesLocked(SIGSTOP);
    }
    m_paused.store(true);
    emit playbackStateChanged(true, true);
}

void AudioSpeechEngine::resume() {
    QMutexLocker lock(&m_mutex);
    m_pauseRequested.store(false);
    if (m_activePidFd >= 0 || m_activePid > 0) {
        signalActiveProcessesLocked(SIGCONT);
    }
    if (m_playing.load()) {
        m_paused.store(false);
        emit playbackStateChanged(true, false);
    }
}

void AudioSpeechEngine::stop() {
    cancelSpeechUpTo(m_nextReqId.load());
}

bool AudioSpeechEngine::isPlaying() const { return m_playing.load(); }
bool AudioSpeechEngine::isPaused() const { return m_paused.load(); }

QString AudioSpeechEngine::callAudioStatus() const {
    QMutexLocker lock(&m_mutex);
    return m_callStatus;
}

QString AudioSpeechEngine::callRealMicSource() const {
    QMutexLocker lock(&m_mutex);
    return m_preferredRealMicSource;
}

bool AudioSpeechEngine::isRealPhysicalMicSource(const QString& sourceName, const QString& monitorOfSink) {
    const QString name = sourceName.trimmed();
    if (name.isEmpty()) return false;
    if (name.endsWith(QLatin1String(".monitor"), Qt::CaseInsensitive)) return false;
    if (name == QLatin1String(kVirtualMicSourceName)) return false;
    if (name == QLatin1String(kVirtualSinkName) || name.startsWith(QString::fromLatin1(kVirtualSinkName) + QLatin1Char('.'))) {
        return false;
    }
    const QString mon = monitorOfSink.trimmed();
    if (!mon.isEmpty() && mon.compare(QLatin1String("n/a"), Qt::CaseInsensitive) != 0) {
        return false;
    }
    return true;
}

QVariantList AudioSpeechEngine::discoverRealMicrophones() const {
    QVariantList result;
    const QString pactl = findExecutable({QStringLiteral("pactl")});
    if (pactl.isEmpty()) return result;

    QProcess proc;
    proc.start(pactl, {QStringLiteral("list"), QStringLiteral("sources")});
    if (!proc.waitForFinished(3000) || proc.exitCode() != 0) return result;

    const QStringList lines = QString::fromUtf8(proc.readAllStandardOutput()).split('\n');
    QString curName;
    QString curDesc;
    QString curMonitor;
    auto flushCurrent = [&]() {
        if (isRealPhysicalMicSource(curName, curMonitor)) {
            QVariantMap m;
            m[QStringLiteral("name")] = curName;
            m[QStringLiteral("description")] = curDesc.isEmpty() ? curName : curDesc;
            result.append(m);
        }
        curName.clear();
        curDesc.clear();
        curMonitor.clear();
    };

    for (const QString& rawLine : lines) {
        if (rawLine.startsWith(QLatin1String("Source #"))) {
            flushCurrent();
            continue;
        }
        const QString line = rawLine.trimmed();
        if (line.startsWith(QLatin1String("Name:"))) {
            curName = line.mid(5).trimmed();
        } else if (line.startsWith(QLatin1String("Description:"))) {
            curDesc = line.mid(12).trimmed();
        } else if (line.startsWith(QLatin1String("Monitor of Sink:"))) {
            curMonitor = line.mid(16).trimmed();
        }
    }
    flushCurrent();
    return result;
}

QPair<QString, QString> AudioSpeechEngine::resolveRealMicSource(const QString& pactl) const {
    const QVariantList mics = discoverRealMicrophones();
    if (mics.isEmpty()) return {};

    QString preferred;
    {
        QMutexLocker lock(&m_mutex);
        preferred = m_preferredRealMicSource.trimmed();
    }
    if (!preferred.isEmpty()) {
        for (const QVariant& item : mics) {
            const QVariantMap map = item.toMap();
            if (map.value(QStringLiteral("name")).toString() == preferred) {
                return {preferred, map.value(QStringLiteral("description")).toString()};
            }
        }
    }

    // Prefer the user's current default system microphone (as long as it is a real physical mic, never Wingmate or a monitor)
    QProcess defProc;
    defProc.start(pactl, {QStringLiteral("get-default-source")});
    if (defProc.waitForFinished(2000) && defProc.exitCode() == 0) {
        const QString defName = QString::fromUtf8(defProc.readAllStandardOutput()).trimmed();
        for (const QVariant& item : mics) {
            const QVariantMap map = item.toMap();
            if (map.value(QStringLiteral("name")).toString() == defName) {
                return {defName, map.value(QStringLiteral("description")).toString()};
            }
        }
    }

    const QVariantMap first = mics.first().toMap();
    return {
        first.value(QStringLiteral("name")).toString(),
        first.value(QStringLiteral("description")).toString()
    };
}

void AudioSpeechEngine::refreshCallStatusAndEmit() {
    const bool enabled = m_callAudioEnabled.load();
    QString status;
    {
        QMutexLocker lock(&m_mutex);
        if (!enabled) {
            m_callStatus = i18n("Off — speaking to default speakers");
        } else if (m_micLoopbackModuleId >= 0 && !m_activeRealMicLabel.isEmpty()) {
            m_callStatus = i18n("Active (Wingmate + %1) — select \"Wingmate Virtual Mic\" in Discord, Zoom, Meet, or calls", m_activeRealMicLabel);
        } else {
            m_callStatus = i18n("Active (Wingmate speech only) — select \"Wingmate Virtual Mic\" in Discord, Zoom, Meet, or calls");
        }
        status = m_callStatus;
    }
    emit callAudioChanged(enabled, status);
}

void AudioSpeechEngine::setCallMixRealMic(bool enabled) {
    QMutexLocker toggleLock(&m_callToggleMutex);
    const bool prev = m_mixRealMic.exchange(enabled);
    if (prev == enabled && !m_callAudioEnabled.load()) return;

    if (m_callAudioEnabled.load()) {
        const QString pactl = findExecutable({QStringLiteral("pactl")});
        if (!pactl.isEmpty()) {
            if (enabled) {
                attachRealMicLoopback(pactl);
            } else {
                detachRealMicLoopback(pactl);
            }
        }
    }
    refreshCallStatusAndEmit();
}

void AudioSpeechEngine::setCallRealMicSource(const QString& sourceName) {
    QMutexLocker toggleLock(&m_callToggleMutex);
    const QString trimmed = sourceName.trimmed();
    if (!trimmed.isEmpty() && !isRealPhysicalMicSource(trimmed, {})) {
        return;
    }
    {
        QMutexLocker lock(&m_mutex);
        if (m_preferredRealMicSource == trimmed) return;
        m_preferredRealMicSource = trimmed;
    }
    if (m_callAudioEnabled.load() && m_mixRealMic.load()) {
        const QString pactl = findExecutable({QStringLiteral("pactl")});
        if (!pactl.isEmpty()) {
            attachRealMicLoopback(pactl);
        }
    }
    refreshCallStatusAndEmit();
}

bool AudioSpeechEngine::setCallAudioEnabled(bool enabled) {
    QMutexLocker toggleLock(&m_callToggleMutex);
    if (enabled == m_callAudioEnabled.load()) return true;
    // Stop any in-progress speech cleanly so playback state can never get stuck across route switches
    stop();
    if (enabled) {
        if (ensurePipeWireVirtualMic()) {
            m_callAudioEnabled.store(true);
            refreshCallStatusAndEmit();
            return true;
        }
        {
            QMutexLocker lock(&m_mutex);
            m_callStatus = i18n("Unavailable — PipeWire / PulseAudio control tool (pactl) not found");
        }
        emit callAudioChanged(false, callAudioStatus());
        return false;
    } else {
        teardownPipeWireVirtualMic();
        m_callAudioEnabled.store(false);
        refreshCallStatusAndEmit();
        return true;
    }
}

void AudioSpeechEngine::cleanupStalePipeWireModules(const QString& pactl) {
    QProcess listProc;
    listProc.start(pactl, {QStringLiteral("list"), QStringLiteral("short"), QStringLiteral("modules")});
    if (!listProc.waitForFinished(3000) || listProc.exitCode() != 0) return;
    const pid_t selfPid = ::getpid();
    static const QRegularExpression pidRe(QStringLiteral("wingmate\\.pid=(\\d+)"));
    const QStringList lines = QString::fromUtf8(listProc.readAllStandardOutput()).split('\n', Qt::SkipEmptyParts);
    for (const QString& line : lines) {
        if (line.contains(QLatin1String(kVirtualMicSourceName)) || line.contains(QLatin1String(kVirtualSinkName))) {
            // Never unload a virtual mic owned by another live Wingmate process
            const QRegularExpressionMatch m = pidRe.match(line);
            if (m.hasMatch()) {
                bool pidOk = false;
                const pid_t ownerPid = static_cast<pid_t>(m.captured(1).toLongLong(&pidOk));
                if (pidOk && ownerPid > 0 && ownerPid != selfPid) {
                    if (::kill(ownerPid, 0) == 0 || errno == EPERM) {
                        continue;
                    }
                }
            }
            const QString idStr = line.section('\t', 0, 0).trimmed();
            bool ok = false;
            const int modId = idStr.toInt(&ok);
            if (ok && modId >= 0) {
                QProcess::execute(pactl, {QStringLiteral("unload-module"), QString::number(modId)});
            }
        }
    }
}

bool AudioSpeechEngine::attachRealMicLoopback(const QString& pactl) {
    detachRealMicLoopback(pactl);

    const auto resolved = resolveRealMicSource(pactl);
    if (resolved.first.isEmpty()) {
        return false;
    }

    const QString pidProp = QStringLiteral("wingmate.pid=%1").arg(static_cast<qint64>(::getpid()));
    QProcess lbProc;
    lbProc.start(pactl, {
        QStringLiteral("load-module"),
        QStringLiteral("module-loopback"),
        QStringLiteral("source=") + resolved.first,
        QStringLiteral("sink=") + QString::fromLatin1(kVirtualSinkName),
        QStringLiteral("latency_msec=20"),
        QStringLiteral("source_dont_move=true"),
        QStringLiteral("sink_dont_move=true"),
        QStringLiteral("sink_input_properties='media.name=\"Wingmate Real Mic\" %1'").arg(pidProp),
        QStringLiteral("source_output_properties='media.name=\"Wingmate Real Mic Capture\" %1'").arg(pidProp)
    });
    if (!lbProc.waitForFinished(4000) || lbProc.exitCode() != 0) {
        return false;
    }
    bool ok = false;
    const int lbId = QString::fromUtf8(lbProc.readAllStandardOutput()).trimmed().toInt(&ok);
    if (!ok || lbId < 0) return false;

    QMutexLocker lock(&m_mutex);
    m_micLoopbackModuleId = lbId;
    m_activeRealMicLabel = resolved.second;
    return true;
}

void AudioSpeechEngine::detachRealMicLoopback(const QString& pactl) {
    int lbId = -1;
    {
        QMutexLocker lock(&m_mutex);
        lbId = m_micLoopbackModuleId;
        m_micLoopbackModuleId = -1;
        m_activeRealMicLabel.clear();
    }
    if (lbId >= 0 && !pactl.isEmpty()) {
        QProcess::execute(pactl, {QStringLiteral("unload-module"), QString::number(lbId)});
    }
}

bool AudioSpeechEngine::ensurePipeWireVirtualMic() {
    const QString pactl = findExecutable({QStringLiteral("pactl")});
    if (pactl.isEmpty()) return false;

    cleanupStalePipeWireModules(pactl);

    const QString pidProp = QStringLiteral("wingmate.pid=%1").arg(static_cast<qint64>(::getpid()));

    QProcess sinkProc;
    sinkProc.start(pactl, {
        QStringLiteral("load-module"),
        QStringLiteral("module-null-sink"),
        QStringLiteral("sink_name=") + QString::fromLatin1(kVirtualSinkName),
        QStringLiteral("sink_properties='device.description=Wingmate_Call_Sink %1'").arg(pidProp)
    });
    if (!sinkProc.waitForFinished(4000) || sinkProc.exitCode() != 0) return false;
    bool ok = false;
    const int sinkId = QString::fromUtf8(sinkProc.readAllStandardOutput()).trimmed().toInt(&ok);
    if (!ok) return false;

    QProcess srcProc;
    srcProc.start(pactl, {
        QStringLiteral("load-module"),
        QStringLiteral("module-remap-source"),
        QStringLiteral("master=") + QString::fromLatin1(kVirtualSinkName) + QStringLiteral(".monitor"),
        QStringLiteral("source_name=") + QString::fromLatin1(kVirtualMicSourceName),
        QStringLiteral("source_properties='device.description=\"Wingmate Virtual Mic\" %1'").arg(pidProp)
    });
    if (!srcProc.waitForFinished(4000) || srcProc.exitCode() != 0) {
        QProcess::execute(pactl, {QStringLiteral("unload-module"), QString::number(sinkId)});
        return false;
    }
    const int srcId = QString::fromUtf8(srcProc.readAllStandardOutput()).trimmed().toInt(&ok);
    if (!ok) {
        QProcess::execute(pactl, {QStringLiteral("unload-module"), QString::number(sinkId)});
        return false;
    }

    {
        QMutexLocker lock(&m_mutex);
        m_nullSinkModuleId = sinkId;
        m_remapSourceModuleId = srcId;
    }

    if (m_mixRealMic.load()) {
        // Best-effort: if no physical microphone is available, virtual mic still works for Wingmate speech
        attachRealMicLoopback(pactl);
    }
    return true;
}

void AudioSpeechEngine::teardownPipeWireVirtualMic() {
    const QString pactl = findExecutable({QStringLiteral("pactl")});
    detachRealMicLoopback(pactl);

    int srcId = -1;
    int sinkId = -1;
    {
        QMutexLocker lock(&m_mutex);
        srcId = m_remapSourceModuleId;
        sinkId = m_nullSinkModuleId;
        m_remapSourceModuleId = -1;
        m_nullSinkModuleId = -1;
    }
    if (pactl.isEmpty()) return;
    if (srcId >= 0) QProcess::execute(pactl, {QStringLiteral("unload-module"), QString::number(srcId)});
    if (sinkId >= 0) QProcess::execute(pactl, {QStringLiteral("unload-module"), QString::number(sinkId)});
}
