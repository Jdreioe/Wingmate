package io.github.jdreioe.wingmate.infrastructure

import java.io.File

/**
 * Receives each audio file Wingmate starts playing so it can also be spoken into an active
 * phone call (#438). Implemented by the app's Wingmate Call bridge and looked up through Koin;
 * when none is registered, speech behaves as before.
 */
interface CallAudioSink {
    /**
     * Non-blocking best-effort hint of whether Wingmate is currently speaking into a call or app.
     * Safe to read on the main thread (e.g. to avoid taking VoIP audio focus).
     */
    val isLikelyActive: Boolean
        get() = false

    /**
     * True when a phrase played now would reach a call or app. Makes Wingmate render system-voice
     * speech to a file first, since only files can be sent. Blocking binder call; not on the main thread.
     */
    fun isActive(): Boolean

    /** Local playback of [file] just started. Must return quickly; the file may be deleted afterwards. */
    fun onPlaybackStarted(file: File)

    /** Local playback was stopped or paused before it finished. */
    fun onPlaybackStopped()
}
