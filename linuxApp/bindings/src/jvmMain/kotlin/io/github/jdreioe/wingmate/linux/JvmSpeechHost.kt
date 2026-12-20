package io.github.jdreioe.wingmate.linux

/** The C bridge owns the callbacks for the lifetime of this profile. */
internal class JvmSpeechHost(private val handle: Long) : LinuxSpeechHost {
    override external fun speakSystem(text: String, voiceName: String, language: String, rate: Double, pitch: Double): Boolean
    override external fun playAudioFile(path: String): Boolean
    override external fun enqueuePause(durationMs: Long)
    override external fun pauseAudio()
    override external fun resumeAudio()
    override external fun stopAudio()
    override external fun isAudioPlaying(): Boolean
    override external fun isAudioPaused(): Boolean
}
