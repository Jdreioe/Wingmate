#include "CoreBridge.h"
#include "AudioSpeechEngine.h"
#include "wingmate_core_capi.h"

#include <QDir>
#include <QImage>

CoreBridge::CoreBridge(const QString& dataDir, AudioSpeechEngine* audioEngine)
    : m_audio(audioEngine) {
    if (dataDir.isEmpty() || !QDir().mkpath(dataDir)) return;
    const QByteArray dirUtf8 = QDir::toNativeSeparators(dataDir).toUtf8();
    m_ctx = wm_create(
        dirUtf8.constData(),
        &CoreBridge::onSpeakSystem,
        &CoreBridge::onPlayFile,
        &CoreBridge::onStreamAudio,
        &CoreBridge::onEndStream,
        &CoreBridge::onEnqueuePause,
        &CoreBridge::onPause,
        &CoreBridge::onResume,
        &CoreBridge::onStop,
        &CoreBridge::onIsPlaying,
        &CoreBridge::onIsPaused,
        [](int failed, void* data) {
            emit static_cast<CoreBridge*>(data)->preloadFailureChanged(failed != 0);
        },
        [](const char* data, int size) -> int {
            return !QImage::fromData(reinterpret_cast<const uchar*>(data), size, "PNG").isNull();
        },
        this
    );
}

CoreBridge::~CoreBridge() {
    if (m_ctx) {
        wm_destroy(m_ctx);
        m_ctx = nullptr;
    }
}

void CoreBridge::cancelNetwork() const {
    if (m_ctx) {
        wm_cancel_network(m_ctx);
    }
}

CoreReply CoreBridge::call(const QString& method, const QJsonObject& params) const {
    CoreReply reply;
    if (!m_ctx) {
        reply.errorKind = QStringLiteral("unexpected");
        reply.errorMessage = QStringLiteral("Wingmate core is not initialized.");
        return reply;
    }

    const QByteArray methodUtf8 = method.toUtf8();
    const QByteArray paramsUtf8 = QJsonDocument(params).toJson(QJsonDocument::Compact);

    // Concurrency is synchronized inside LinuxCore/LinuxStore so slow HTTP calls
    // (cloud TTS, symbol search) never block local Message editing or navigation.
    char* raw = wm_call_json(m_ctx, methodUtf8.constData(), paramsUtf8.constData());
    if (!raw) {
        reply.errorKind = QStringLiteral("unexpected");
        reply.errorMessage = QStringLiteral("Empty core reply.");
        return reply;
    }

    const QByteArray bytes(raw);
    wm_string_free(raw);

    const QJsonDocument doc = QJsonDocument::fromJson(bytes);
    if (!doc.isObject()) {
        reply.errorKind = QStringLiteral("unexpected");
        reply.errorMessage = QStringLiteral("Malformed core reply.");
        return reply;
    }

    const QJsonObject root = doc.object();
    if (root.contains(QStringLiteral("ok"))) {
        reply.ok = true;
        reply.data = root.value(QStringLiteral("ok"));
        return reply;
    }

    const QJsonObject err = root.value(QStringLiteral("error")).toObject();
    reply.errorKind = err.value(QStringLiteral("kind")).toString(QStringLiteral("unexpected"));
    reply.errorMessage = err.value(QStringLiteral("message")).toString(QStringLiteral("Request failed."));
    return reply;
}

int CoreBridge::onSpeakSystem(const char* text, const char* voice, const char* lang, double rate, double pitch, void* userData) {
    auto* self = static_cast<CoreBridge*>(userData);
    if (!self || !self->m_audio) return 0;
    return self->m_audio->speakSystem(
        QString::fromUtf8(text ? text : ""),
        QString::fromUtf8(voice ? voice : ""),
        QString::fromUtf8(lang ? lang : ""),
        rate,
        pitch
    ) ? 1 : 0;
}

int CoreBridge::onPlayFile(const char* path, void* userData) {
    auto* self = static_cast<CoreBridge*>(userData);
    if (!self || !self->m_audio) return 0;
    return self->m_audio->playAudioFile(QString::fromUtf8(path ? path : "")) ? 1 : 0;
}

int CoreBridge::onStreamAudio(const char* data, int size, void* userData) {
    auto* self = static_cast<CoreBridge*>(userData);
    if (!self || !self->m_audio) return 0;
    return static_cast<int>(self->m_audio->streamAudio(QByteArray(data, size)));
}

void CoreBridge::onEndStream(int complete, void* userData) {
    if (auto* self = static_cast<CoreBridge*>(userData); self && self->m_audio) self->m_audio->endAudioStream(complete != 0);
}

void CoreBridge::onEnqueuePause(int64_t durationMs, void* userData) {
    if (auto* self = static_cast<CoreBridge*>(userData); self && self->m_audio) {
        self->m_audio->enqueuePause(static_cast<qint64>(durationMs));
    }
}

void CoreBridge::onPause(void* userData) {
    if (auto* self = static_cast<CoreBridge*>(userData); self && self->m_audio) self->m_audio->pause();
}

void CoreBridge::onResume(void* userData) {
    if (auto* self = static_cast<CoreBridge*>(userData); self && self->m_audio) self->m_audio->resume();
}

void CoreBridge::onStop(void* userData) {
    if (auto* self = static_cast<CoreBridge*>(userData); self && self->m_audio) self->m_audio->stop();
}

int CoreBridge::onIsPlaying(void* userData) {
    auto* self = static_cast<CoreBridge*>(userData);
    return (self && self->m_audio && self->m_audio->isPlaying()) ? 1 : 0;
}

int CoreBridge::onIsPaused(void* userData) {
    auto* self = static_cast<CoreBridge*>(userData);
    return (self && self->m_audio && self->m_audio->isPaused()) ? 1 : 0;
}
