#pragma once

#include <QJsonDocument>
#include <QJsonObject>
#include <QJsonValue>
#include <QString>
#include <QObject>
#include <functional>

class AudioSpeechEngine;

struct CoreReply {
    bool ok = false;
    QJsonValue data;
    QString errorKind;
    QString errorMessage;
};

class CoreBridge : public QObject {
    Q_OBJECT
public:
    CoreBridge(const QString& dataDir, AudioSpeechEngine* audioEngine);
    ~CoreBridge();

    CoreBridge(const CoreBridge&) = delete;
    CoreBridge& operator=(const CoreBridge&) = delete;

    bool isValid() const { return m_ctx != nullptr; }

    CoreReply call(const QString& method, const QJsonObject& params = {}) const;
    void cancelNetwork() const;

signals:
    void preloadFailureChanged(bool failed);

private:
    static int onSpeakSystem(const char* text, const char* voice, const char* lang, double rate, double pitch, void* userData);
    static int onPlayFile(const char* path, void* userData);
    static int onStreamAudio(const char* data, int size, void* userData);
    static void onEndStream(int complete, void* userData);
    static void onEnqueuePause(int64_t durationMs, void* userData);
    static void onPause(void* userData);
    static void onResume(void* userData);
    static void onStop(void* userData);
    static int onIsPlaying(void* userData);
    static int onIsPaused(void* userData);

    void* m_ctx = nullptr;
    AudioSpeechEngine* m_audio = nullptr;
};
