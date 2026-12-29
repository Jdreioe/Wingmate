#pragma once

#include <QJsonArray>
#include <QList>
#include <QMutex>
#include <QObject>
#include <QPair>
#include <QSet>
#include <QString>
#include <QThreadPool>
#include <QVariantList>
#include <atomic>
#include <memory>

class ArrivingAudio;
class QProcess;

class AudioSpeechEngine : public QObject {
    Q_OBJECT
public:
    explicit AudioSpeechEngine(QObject* parent = nullptr, bool enableStartupCleanup = false);
    ~AudioSpeechEngine() override;

    QJsonArray discoverSystemVoices() const;
    QString resolveEspeakVoiceArg(const QString& voiceName, const QString& language) const;

    // Monotonic request IDs prevent Stop→Speak and out-of-order cloud TTS races:
    // - Stop cancels all IDs <= current, while a subsequent Speak gets a strictly larger ID.
    // - Older requests finishing late (reqId < activeRequestId) are dropped instead of cutting off newer speech.
    quint64 nextSpeechRequestId();
    void setThreadSpeechRequestId(quint64 reqId);
    void cancelSpeechUpTo(quint64 reqId);

    // Orca-safe private speech pipeline: renders system speech privately via espeak-ng --stdin
    // into an owner-only XDG_RUNTIME_DIR WAV and plays via PipeWire (pw-play/paplay/ffplay).
    // Never invokes speech-dispatcher's global spd_cancel_all/spd_pause_all, so Orca is never
    // interrupted or paused, spoken text never appears in process argv, and the Communicator's
    // voice stays identical between speaker mode and PipeWire Call Audio mode.
    bool speakSystem(const QString& text, const QString& voiceName, const QString& language, double rate, double pitch);
    bool playAudioFile(const QString& path);
    // Plays MP3 or WAV while it is still arriving. The first call of a request starts the stream and later calls
    // continue it. Empty audio only asks whether the speech is still wanted. When streaming fails, the
    // engine plays the finished clip instead. The values are part of the core's C API.
    enum class StreamReply { NotWanted = -1, NeedsFile = 0, Playing = 1 };
    StreamReply streamAudio(const QByteArray& audio);
    // A complete stream plays to its end; an incomplete one goes silent, and the request can go on.
    void endAudioStream(bool complete);
    void enqueuePause(qint64 durationMs);
    // Speaks a brief auditory-scanning cue ONLY on local speakers (never over the Call Virtual Mic,
    // and never interrupts active Communicator speech).
    void speakLocalCue(const QString& text, const QString& language);
    void pause();
    void resume();
    void stop();
    bool isPlaying() const;
    bool isPaused() const;

    bool playbackAvailable() const;
    bool callRoutingAvailable() const;
    bool hasSystemSpeechBackend() const;
    bool hasAudioFilePlayerFor(const QString& path) const;

    bool setCallAudioEnabled(bool enabled);
    bool callAudioEnabled() const { return m_callAudioEnabled.load(); }
    void setCallMixRealMic(bool enabled);
    bool callMixRealMic() const { return m_mixRealMic.load(); }
    void setCallRealMicSource(const QString& sourceName);
    QString callRealMicSource() const;
    QVariantList discoverRealMicrophones() const;
    QString callAudioStatus() const;
    static bool isRealPhysicalMicSource(const QString& sourceName, const QString& monitorOfSink);
#ifdef WINGMATE_LINUX_INTEGRATIONS
    QString virtualMicName() const { return QStringLiteral("Wingmate Virtual Mic"); }
#endif

signals:
    void callAudioChanged(bool enabled, const QString& status);
    void playbackFailed();
    void playbackStateChanged(bool playing, bool paused);

private:
    std::atomic<quint64> m_nextReqId{0};
    std::atomic<bool> m_callAudioEnabled{false};
    std::atomic<bool> m_mixRealMic{true};
#ifdef WINGMATE_WINDOWS_AUDIO
    struct Segment {
        QString text, voice, language, file;
        double rate = 1, pitch = 1;
        qint64 delay = 0;
        std::shared_ptr<ArrivingAudio> stream;
        QByteArray clip;
    };
    bool enqueue(Segment segment, bool cue = false);
    bool play(const Segment& segment, quint64 id);
    QThreadPool m_pool;
    QMutex m_lock;
    std::atomic<quint64> m_active{0};
    std::atomic<bool> m_paused{false};
    std::atomic<int> m_pending{0};
    std::shared_ptr<ArrivingAudio> m_stream;
    quint64 m_streamRequestId = 0;
    quint64 m_cancelled = 0;
#endif
#ifdef WINGMATE_LINUX_INTEGRATIONS
    enum class SegmentKind { SystemText, AudioFile, AudioStream, Pause };
    struct PendingSegment {
        quint64 requestId = 0;
        SegmentKind kind = SegmentKind::SystemText;
        QString text;
        QString voiceName;
        QString language;
        double rate = 1.0;
        double pitch = 1.0;
        QString filePath;
        qint64 pauseMs = 0;
        std::shared_ptr<ArrivingAudio> stream;
    };

    bool enqueueSegment(const PendingSegment& seg);
    void processNextSegment();
    void runSystemSpeechBlocking(quint64 gen, const PendingSegment& seg);
    void runAudioFileBlocking(quint64 gen, const QString& path, const QString& sinkName, bool monitorLocally);
    void runAudioStreamBlocking(quint64 gen, ArrivingAudio& stream, bool callMode);
    bool streamToPlayers(quint64 gen, ArrivingAudio& stream, bool callMode);
    bool trackPlayers(quint64 gen, const QProcess& primary, const QProcess* monitor);
    void untrackPlayers();
    void runPauseBlocking(quint64 gen, qint64 durationMs);
    bool ensurePipeWireVirtualMic();
    void teardownPipeWireVirtualMic();
    bool attachRealMicLoopback(const QString& pactl);
    void detachRealMicLoopback(const QString& pactl);
    QPair<QString, QString> resolveRealMicSource(const QString& pactl) const;
    void refreshCallStatusAndEmit();
    void cleanupStalePipeWireModules(const QString& pactl);
    QString findExecutable(const QStringList& candidates) const;
    QString secureRuntimeDir() const;
    void killActiveProcessesLocked();
    void signalActiveProcessesLocked(int sig);
    void killCueProcessLocked();

    QThreadPool m_playbackPool;
    QThreadPool m_cuePool;
    mutable QMutex m_mutex;
    mutable QMutex m_cueMutex;
    mutable QMutex m_callToggleMutex;
    mutable QMutex m_voicesCacheMutex;
    mutable bool m_voicesLoaded = false;
    mutable QJsonArray m_cachedVoices;
    mutable QSet<QString> m_validEspeakVoices;
    QList<PendingSegment> m_segmentQueue;
    quint64 m_activeRequestId = 0;
    std::shared_ptr<ArrivingAudio> m_stream;
    quint64 m_streamRequestId = 0;
    bool m_workerRunning = false;
    int m_activePidFd = -1;
    int m_monitorPidFd = -1;
    qint64 m_activePid = -1;
    qint64 m_monitorPid = -1;
    int m_cuePidFd = -1;
    qint64 m_cuePid = -1;
    std::atomic<quint64> m_generation{0};
    std::atomic<quint64> m_cueGen{0};
    std::atomic<quint64> m_cancelledUpTo{0};
    std::atomic<bool> m_shuttingDown{false};
    std::atomic<bool> m_playing{false};
    std::atomic<bool> m_paused{false};
    std::atomic<bool> m_pauseRequested{false};
    int m_nullSinkModuleId = -1;
    int m_remapSourceModuleId = -1;
    int m_micLoopbackModuleId = -1;
    QString m_preferredRealMicSource;
    QString m_activeRealMicLabel;
    QString m_callStatus;
#endif
};
