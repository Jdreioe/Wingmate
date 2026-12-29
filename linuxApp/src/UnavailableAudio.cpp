#include "AudioSpeechEngine.h"

// A build without an audio backend must never report successful playback to the core.
AudioSpeechEngine::AudioSpeechEngine(QObject* parent, bool) : QObject(parent) {}
AudioSpeechEngine::~AudioSpeechEngine() = default;
bool AudioSpeechEngine::playbackAvailable() const { return false; }
bool AudioSpeechEngine::callRoutingAvailable() const { return false; }
bool AudioSpeechEngine::isRealPhysicalMicSource(const QString&, const QString&) { return false; }
bool AudioSpeechEngine::hasSystemSpeechBackend() const { return false; }
bool AudioSpeechEngine::hasAudioFilePlayerFor(const QString&) const { return false; }
QJsonArray AudioSpeechEngine::discoverSystemVoices() const { return {}; }
QString AudioSpeechEngine::resolveEspeakVoiceArg(const QString&, const QString&) const { return {}; }
quint64 AudioSpeechEngine::nextSpeechRequestId() { return ++m_nextReqId; }
void AudioSpeechEngine::setThreadSpeechRequestId(quint64) {}
void AudioSpeechEngine::cancelSpeechUpTo(quint64) {}
bool AudioSpeechEngine::speakSystem(const QString&, const QString&, const QString&, double, double) { return false; }
bool AudioSpeechEngine::playAudioFile(const QString&) { return false; }
AudioSpeechEngine::StreamReply AudioSpeechEngine::streamAudio(const QByteArray&) { return StreamReply::NeedsFile; }
void AudioSpeechEngine::endAudioStream(bool) {}
void AudioSpeechEngine::enqueuePause(qint64) {}
void AudioSpeechEngine::speakLocalCue(const QString&, const QString&) {}
void AudioSpeechEngine::pause() {}
void AudioSpeechEngine::resume() {}
void AudioSpeechEngine::stop() {}
bool AudioSpeechEngine::isPlaying() const { return false; }
bool AudioSpeechEngine::isPaused() const { return false; }
bool AudioSpeechEngine::setCallAudioEnabled(bool) { return false; }
void AudioSpeechEngine::setCallMixRealMic(bool) {}
void AudioSpeechEngine::setCallRealMicSource(const QString&) {}
QString AudioSpeechEngine::callRealMicSource() const { return {}; }
QVariantList AudioSpeechEngine::discoverRealMicrophones() const { return {}; }
QString AudioSpeechEngine::callAudioStatus() const { return {}; }
