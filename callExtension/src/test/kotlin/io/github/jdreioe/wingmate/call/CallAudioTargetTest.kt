package io.github.jdreioe.wingmate.call

import android.media.AudioManager
import android.media.MediaRecorder
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CallAudioTargetTest {
    @Test
    fun `cellular modes route to cellular call even if an app is also recording`() {
        assertEquals(
            CallAudioTarget.CELLULAR_CALL,
            resolveAudioTarget(AudioManager.MODE_IN_CALL, activeAppRecording = false),
        )
        assertEquals(
            CallAudioTarget.CELLULAR_CALL,
            resolveAudioTarget(AudioManager.MODE_IN_CALL, activeAppRecording = true),
        )
        assertEquals(
            CallAudioTarget.CELLULAR_CALL,
            resolveAudioTarget(MODE_CALL_REDIRECT, activeAppRecording = false),
        )
    }

    @Test
    fun `communication mode alone does not trigger app audio without an active recording`() {
        // Wingmate's own AndroidAudioPreviewRouter (and muted/ended VoIP apps) can set
        // MODE_IN_COMMUNICATION with no active recorder.
        assertEquals(
            CallAudioTarget.NONE,
            resolveAudioTarget(AudioManager.MODE_IN_COMMUNICATION, activeAppRecording = false),
        )
        assertEquals(
            CallAudioTarget.APP_AUDIO,
            resolveAudioTarget(AudioManager.MODE_IN_COMMUNICATION, activeAppRecording = true),
        )
    }

    @Test
    fun `active app recording in normal mode routes to app audio`() {
        assertEquals(
            CallAudioTarget.APP_AUDIO,
            resolveAudioTarget(AudioManager.MODE_NORMAL, activeAppRecording = true),
        )
        assertEquals(
            CallAudioTarget.NONE,
            resolveAudioTarget(AudioManager.MODE_NORMAL, activeAppRecording = false),
        )
        assertEquals(
            CallAudioTarget.NONE,
            resolveAudioTarget(AudioManager.MODE_RINGTONE, activeAppRecording = false),
        )
    }

    @Test
    fun `injectable recording sources accept standard app presets and reject silenced or system sources`() {
        for (source in INJECTABLE_AUDIO_SOURCES) {
            assertTrue(isInjectableRecordingSource(source, silenced = false), "expected source $source to be injectable")
            assertFalse(isInjectableRecordingSource(source, silenced = true), "silenced source $source must be ignored")
        }
        assertFalse(isInjectableRecordingSource(MediaRecorder.AudioSource.VOICE_UPLINK, silenced = false))
        assertFalse(isInjectableRecordingSource(MediaRecorder.AudioSource.VOICE_DOWNLINK, silenced = false))
        assertFalse(isInjectableRecordingSource(MediaRecorder.AudioSource.VOICE_CALL, silenced = false))
        assertFalse(isInjectableRecordingSource(1999 /* HOTWORD */, silenced = false))
    }
}
