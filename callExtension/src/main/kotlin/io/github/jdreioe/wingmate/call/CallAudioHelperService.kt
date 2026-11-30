package io.github.jdreioe.wingmate.call

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.github.jdreioe.wingmate.call.protocol.CallExtensionSpeakResult
import kotlin.system.exitProcess

/**
 * Shizuku UserService: Shizuku starts this class in its own process as the shell user (uid 2000),
 * which holds the call-audio permissions normal apps can't get. [ShizukuHelper] binds it.
 *
 * Two ways into the call, tried in order (both proven on a Pixel 9, Android 17; see #436):
 * 1. A voice-communication track pinned to the modem's TYPE_TELEPHONY output. Mixes with the
 *    microphone and leaves the call's own audio alone.
 * 2. The Android 13+ PSTN call-redirection track (what the hidden
 *    `AudioManager.getCallUplinkInjectionAudioTrack` builds).
 *
 * Never logs audio or anything derived from it; only exception classes.
 */
@SuppressLint("MissingPermission", "PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
class CallAudioHelperService : ICallAudioHelper.Stub() {

    @Volatile private var stopRequested = false

    private val context: Context by lazy { shellContext() }
    private val audioManager: AudioManager by lazy {
        AudioManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }
            .newInstance(context)
    }

    override fun inject(sampleRate: Int, pcm: ParcelFileDescriptor): Int =
        ParcelFileDescriptor.AutoCloseInputStream(pcm).use { input ->
            stopRequested = false
            val mode = audioManager.mode
            if (mode != AudioManager.MODE_IN_CALL && mode != MODE_CALL_REDIRECT) {
                return CallExtensionSpeakResult.NOT_READY.code
            }
            val track = openTrack(sampleRate) ?: return CallExtensionSpeakResult.DEVICE_UNSUPPORTED.code
            try {
                stream(input, track).code
            } catch (e: Exception) {
                Log.w(TAG, "Injection failed: ${e::class.java.simpleName}")
                CallExtensionSpeakResult.FAILED.code
            } finally {
                track.release()
            }
        }

    override fun stop() {
        stopRequested = true
    }

    override fun destroy() {
        exitProcess(0)
    }

    private fun stream(input: java.io.InputStream, track: AudioTrack): CallExtensionSpeakResult {
        val buffer = ByteArray(4096)
        var bytesWritten = 0L
        track.play()
        while (true) {
            if (stopRequested) return stopNow(track)
            val read = input.read(buffer)
            if (read < 0) break
            var offset = 0
            while (offset < read) {
                if (stopRequested) return stopNow(track)
                val written = track.write(buffer, offset, read - offset, AudioTrack.WRITE_BLOCKING)
                check(written > 0) { "AudioTrack.write returned $written" }
                offset += written
            }
            bytesWritten += read
        }
        // stop() lets a streaming track play out what it has; wait for it before release().
        track.stop()
        val frames = bytesWritten / 2
        val deadline = SystemClock.elapsedRealtime() + frames * 1000 / track.sampleRate + 1_000
        while (!stopRequested && track.playbackHeadPosition < frames && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(20)
        }
        return if (stopRequested) CallExtensionSpeakResult.STOPPED else CallExtensionSpeakResult.PLAYED
    }

    private fun stopNow(track: AudioTrack): CallExtensionSpeakResult {
        runCatching { track.pause(); track.flush() }
        return CallExtensionSpeakResult.STOPPED
    }

    private fun openTrack(sampleRate: Int): AudioTrack? {
        for ((name, open) in listOf("telephony" to ::telephonyTrack, "redirect" to ::redirectTrack)) {
            val track = runCatching { open(sampleRate) }
                .onFailure { Log.w(TAG, "$name track unavailable: ${it::class.java.simpleName}") }
                .getOrNull() ?: continue
            if (track.state == AudioTrack.STATE_INITIALIZED) return track
            track.release()
        }
        return null
    }

    private fun telephonyTrack(sampleRate: Int): AudioTrack {
        val tx = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_TELEPHONY } ?: error("no telephony output")
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(format(sampleRate))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setContext(context)
            .build()
        if (!track.setPreferredDevice(tx)) {
            track.release()
            error("telephony output rejected")
        }
        return track
    }

    private fun redirectTrack(sampleRate: Int): AudioTrack {
        val int = Int::class.javaPrimitiveType
        val pstn = runCatching { AudioManager::class.java.getField("CALL_REDIRECT_PSTN").getInt(null) }.getOrDefault(1)
        val attributes = AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .also { AudioAttributes.Builder::class.java.getMethod("setSystemUsage", int).invoke(it, USAGE_CALL_ASSISTANT) }
            .build()
        val builder = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format(sampleRate))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setContext(context)
        AudioTrack.Builder::class.java.getMethod("setCallRedirectionMode", int).invoke(builder, pstn)
        return builder.build()
    }

    private fun format(sampleRate: Int) = AudioFormat.Builder()
        .setSampleRate(sampleRate)
        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .build()

    /** A system context presented as com.android.shell, so AudioFlinger's attribution matches uid 2000. */
    private fun shellContext(): Context {
        val activityThread = Class.forName("android.app.ActivityThread")
        val thread = activityThread.getMethod("currentActivityThread").invoke(null)
            ?: activityThread.getMethod("systemMain").invoke(null)
        val base = activityThread.getMethod("getSystemContext").invoke(thread) as Context
        val attribution = AttributionSource.Builder(Process.myUid()).setPackageName(SHELL_PACKAGE).build()
        return object : ContextWrapper(base) {
            override fun getPackageName() = SHELL_PACKAGE
            override fun getOpPackageName() = SHELL_PACKAGE
            override fun getAttributionSource() = attribution
            override fun getApplicationContext(): Context = this
            override fun getDeviceId() = 0
        }
    }

    private companion object {
        const val TAG = "WingmateCallHelper"
        const val SHELL_PACKAGE = "com.android.shell"
        const val USAGE_CALL_ASSISTANT = 17
        const val MODE_CALL_REDIRECT = 5
    }
}
