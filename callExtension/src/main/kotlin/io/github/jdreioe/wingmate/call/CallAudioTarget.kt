package io.github.jdreioe.wingmate.call

import android.media.AudioManager
import android.media.MediaRecorder

/** Where Wingmate Call should route speech right now. */
internal enum class CallAudioTarget {
    NONE,
    CELLULAR_CALL,
    APP_AUDIO,
}

internal const val MODE_CALL_REDIRECT = 5

/** Fixed remote-submix sample rate accepted across Android 14+ AIDL r_submix HALs; AudioFlinger resamples. */
internal const val SUBMIX_SAMPLE_RATE = 48_000

/**
 * Standard capture presets apps use to read microphone audio (Zoom, WhatsApp, Teams, Meet,
 * Discord, Voice Recorder, voice assistants, etc.). Excludes system-only sources like hotword.
 */
internal val INJECTABLE_AUDIO_SOURCES: List<Int> = listOf(
    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
    MediaRecorder.AudioSource.MIC,
    MediaRecorder.AudioSource.DEFAULT,
    MediaRecorder.AudioSource.VOICE_RECOGNITION,
    MediaRecorder.AudioSource.CAMCORDER,
    MediaRecorder.AudioSource.UNPROCESSED,
    MediaRecorder.AudioSource.VOICE_PERFORMANCE,
)

private val INJECTABLE_AUDIO_SOURCE_SET: Set<Int> = INJECTABLE_AUDIO_SOURCES.toSet()

/**
 * Picks the injection target from Android's audio mode and whether another app is actively
 * capturing microphone audio.
 *
 * Cellular calls always win so modem injection is used for regular phone calls. App audio requires
 * an actual active, unsilenced recording from another app — `MODE_IN_COMMUNICATION` alone is not
 * enough because Wingmate's own audio preview router (and muted/ended VoIP apps) can set that mode
 * with no active recorder to inject into.
 */
internal fun resolveAudioTarget(audioMode: Int, activeAppRecording: Boolean): CallAudioTarget = when {
    audioMode == AudioManager.MODE_IN_CALL || audioMode == MODE_CALL_REDIRECT ->
        CallAudioTarget.CELLULAR_CALL
    activeAppRecording -> CallAudioTarget.APP_AUDIO
    else -> CallAudioTarget.NONE
}

/** True when an active recording configuration is an unsilenced app microphone capture. */
internal fun isInjectableRecordingSource(audioSource: Int, silenced: Boolean): Boolean =
    !silenced && audioSource in INJECTABLE_AUDIO_SOURCE_SET
