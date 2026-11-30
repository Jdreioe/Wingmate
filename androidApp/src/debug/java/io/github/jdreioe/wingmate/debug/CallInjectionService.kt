package io.github.jdreioe.wingmate.debug

import io.github.jdreioe.wingmate.debug.CallInjectionProtocol.CODE_INJECT
import io.github.jdreioe.wingmate.debug.CallInjectionProtocol.CODE_STATUS
import io.github.jdreioe.wingmate.debug.CallInjectionProtocol.DESCRIPTOR
import io.github.jdreioe.wingmate.debug.CallInjectionProtocol.METHOD_PSTN_REDIRECT
import io.github.jdreioe.wingmate.debug.CallInjectionProtocol.METHOD_TELEPHONY_OUTPUT

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import androidx.annotation.RequiresApi

/**
 * Debug-only Shizuku UserService for #436. Shizuku runs this class in its own process as the
 * shell user (uid 2000), which holds the call-audio permissions normal apps can't get.
 *
 * No AIDL: [CallAudioProbeActivity] talks to it with raw [Binder.transact] codes.
 * - [CODE_STATUS]: reply string with uid, audio mode and capabilities.
 * - [CODE_INJECT]: (int method, int sampleRate, byte[] pcm16Mono) → reply string result.
 *   Plays the clip into the call uplink and blocks until it has been written.
 *
 * Needs Android 14+ (`AudioTrack.Builder.setContext`); the probe only binds it there.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@SuppressLint("MissingPermission", "PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
class CallInjectionService : Binder() {

    private val context: Context by lazy { shellContext() }
    private val audioManager: AudioManager by lazy {
        AudioManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }
            .newInstance(context)
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        when (code) {
            SHIZUKU_DESTROY -> {
                reply?.writeNoException()
                Process.killProcess(Process.myPid())
                return true
            }
            CODE_STATUS -> {
                data.enforceInterface(DESCRIPTOR)
                reply?.writeNoException()
                reply?.writeString(runCatching { status() }.getOrElse { "status failed: ${describe(it)}" })
                return true
            }
            CODE_INJECT -> {
                data.enforceInterface(DESCRIPTOR)
                val method = data.readInt()
                val sampleRate = data.readInt()
                val pcm = data.createByteArray() ?: ByteArray(0)
                val result = runCatching { inject(method, sampleRate, pcm) }.getOrElse { "failed: ${describe(it)}" }
                reply?.writeNoException()
                reply?.writeString(result)
                return true
            }
        }
        return super.onTransact(code, data, reply, flags)
    }

    private fun status(): String = buildString {
        append("Helper uid ${Process.myUid()}\n")
        append("Audio mode ${audioManager.mode} (2 = in call)\n")
        append("PSTN interceptable: ${isPstnCallAudioInterceptable() ?: "unknown"}\n")
        append("Telephony output: ${telephonyOutput() != null}")
    }

    private fun inject(method: Int, sampleRate: Int, pcm: ByteArray): String {
        val mode = audioManager.mode
        check(mode == AudioManager.MODE_IN_CALL || mode == MODE_CALL_REDIRECT) { "not in a phone call (audio mode $mode)" }
        val track = when (method) {
            METHOD_TELEPHONY_OUTPUT -> telephonyTrack(sampleRate)
            METHOD_PSTN_REDIRECT -> redirectTrack(sampleRate)
            else -> error("unknown method $method")
        }
        try {
            check(track.state == AudioTrack.STATE_INITIALIZED) { "track not initialized" }
            track.play()
            var offset = 0
            while (offset < pcm.size) {
                val written = track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                check(written > 0) { "track write returned $written" }
                offset += written
            }
            // Let the tail of the buffer drain before stopping.
            Thread.sleep(300)
            return "played ${pcm.size / 2 * 1000 / sampleRate} ms, usage ${track.audioAttributes.usage}, " +
                "routed to ${track.routedDevice?.type}"
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    /** Voice-communication track pinned to the modem's TX device: mixes with the microphone. */
    private fun telephonyTrack(sampleRate: Int): AudioTrack {
        val tx = telephonyOutput() ?: error("no TYPE_TELEPHONY output")
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(format(sampleRate))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .also(::applyContext)
            .build()
        check(track.setPreferredDevice(tx)) { "telephony output rejected" }
        return track
    }

    /**
     * The Android 13+ call-redirection track that backs the hidden
     * `AudioManager.getCallUplinkInjectionAudioTrack`, built by hand so it carries shell attribution.
     */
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
            .also(::applyContext)
        AudioTrack.Builder::class.java.getMethod("setCallRedirectionMode", int).invoke(builder, pstn)
        return builder.build()
    }

    private fun format(sampleRate: Int) = AudioFormat.Builder()
        .setSampleRate(sampleRate)
        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .build()

    /** AudioTrack.Builder.setContext (API 34+) makes AudioFlinger see the shell identity. */
    private fun applyContext(builder: AudioTrack.Builder) {
        AudioTrack.Builder::class.java.getMethod("setContext", Context::class.java).invoke(builder, context)
    }

    private fun telephonyOutput(): AudioDeviceInfo? =
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_TELEPHONY }

    private fun isPstnCallAudioInterceptable(): Boolean? = runCatching {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, "audio") as IBinder
        val service = Class.forName("android.media.IAudioService\$Stub").getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)
        service.javaClass.getMethod("isPstnCallAudioInterceptable").invoke(service) as Boolean
    }.getOrNull()

    /** A system context presented as com.android.shell, so audio attribution matches uid 2000. */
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

    private fun describe(t: Throwable): String {
        val root = generateSequence(t) { it.cause }.last()
        return "${root::class.java.simpleName}: ${root.message}"
    }

    private companion object {
        /** Shizuku's UserService destroy transaction. */
        const val SHIZUKU_DESTROY = 16777115
        const val SHELL_PACKAGE = "com.android.shell"
        const val USAGE_CALL_ASSISTANT = 17
        const val MODE_CALL_REDIRECT = 5
    }
}

/** Binder protocol shared by [CallAudioProbeActivity] and [CallInjectionService]. */
internal object CallInjectionProtocol {
    const val DESCRIPTOR = "io.github.jdreioe.wingmate.debug.CallInjectionService"
    const val CODE_STATUS = IBinder.FIRST_CALL_TRANSACTION
    const val CODE_INJECT = IBinder.FIRST_CALL_TRANSACTION + 1
    const val METHOD_TELEPHONY_OUTPUT = 0
    const val METHOD_PSTN_REDIRECT = 1
}
