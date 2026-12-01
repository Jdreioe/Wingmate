package io.github.jdreioe.wingmate.call

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.jdreioe.wingmate.call.protocol.CallExtensionProtocol
import io.github.jdreioe.wingmate.call.protocol.CallExtensionSpeakResult
import io.github.jdreioe.wingmate.call.protocol.CallExtensionStatus
import io.github.jdreioe.wingmate.call.protocol.ICallExtension
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import rikka.shizuku.Shizuku

/**
 * The service Wingmate binds (see [CallExtensionProtocol]). Wingmate renders and plays the phrase
 * locally; this sends the same audio into an active cellular call or any app actively using the
 * microphone (Zoom, WhatsApp, Meet, Teams, Voice Recorder, etc.) through [ShizukuHelper].
 */
class CallExtensionService : Service() {
    private lateinit var verifier: CallerVerifier
    private lateinit var helper: ShizukuHelper
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private val speakLock = Any()
    private val speakGeneration = AtomicLong()

    override fun onCreate() {
        super.onCreate()
        verifier = CallerVerifier.create(packageManager, AllowedCallers.forBuild(BuildConfig.DEBUG))
        helper = ShizukuHelper(packageName)
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        helper.release()
        super.onDestroy()
    }

    private val binder = object : ICallExtension.Stub() {
        override fun getProtocolVersion(): Int = checked { CallExtensionProtocol.VERSION }

        override fun getStatus(): Int = checked {
            status(Binder.getCallingUid()).code
        }

        override fun requestShizukuPermission() = checked {
            if (status(Binder.getCallingUid()) == CallExtensionStatus.SHIZUKU_PERMISSION_REQUIRED) {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST)
            }
        }

        override fun speak(audio: ParcelFileDescriptor): Int = checked {
            val callerUid = Binder.getCallingUid()
            val generation = speakGeneration.incrementAndGet()
            audio.use { speakIntoTarget(it, callerUid, generation).code }
        }

        override fun stop() = checked {
            speakGeneration.incrementAndGet()
            runCatching { helper.current()?.stop() }
            Unit
        }
    }

    private inline fun <T> checked(block: () -> T): T {
        verifier.enforce(Binder.getCallingUid())
        return block()
    }

    private fun status(callerUid: Int): CallExtensionStatus {
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val permitted = running &&
            runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        val target = resolveStatusTarget(permitted, callerUid)
        return resolveStatus(
            shizukuInstalled = isInstalled(SHIZUKU_PACKAGE),
            shizukuRunning = running,
            permissionGranted = permitted,
            inCall = target != CallAudioTarget.NONE,
        )
    }

    private fun resolveStatusTarget(shizukuPermitted: Boolean, callerUid: Int): CallAudioTarget {
        val mode = audioManager.mode
        if (resolveAudioTarget(mode, activeAppRecording = false) == CallAudioTarget.CELLULAR_CALL) {
            return CallAudioTarget.CELLULAR_CALL
        }
        // Only wake the Shizuku helper when an injectable recording is actually present; the
        // privileged helper filters out the caller's own UID (e.g. Wingmate's phrase recorder).
        if (!hasAnyInjectableRecording()) return CallAudioTarget.NONE
        if (!shizukuPermitted) return CallAudioTarget.APP_AUDIO
        val otherAppRecording = runCatching {
            helper.obtain()?.hasActiveAppRecording(callerUid) ?: false
        }.getOrDefault(false)
        return resolveAudioTarget(mode, activeAppRecording = otherAppRecording)
    }

    private fun hasAnyInjectableRecording(): Boolean =
        runCatching {
            audioManager.activeRecordingConfigurations.any { config ->
                isInjectableRecordingSource(config.clientAudioSource, config.isClientSilenced)
            }
        }.getOrDefault(false)

    private fun speakIntoTarget(
        audio: ParcelFileDescriptor,
        callerUid: Int,
        generation: Long,
    ): CallExtensionSpeakResult = synchronized(speakLock) {
        if (speakGeneration.get() != generation) return CallExtensionSpeakResult.STOPPED
        if (status(callerUid) != CallExtensionStatus.READY) return CallExtensionSpeakResult.NOT_READY
        val pcm = runCatching { AudioDecoder.decode(audio.fileDescriptor) }
            .onFailure { Log.w(TAG, "Decode failed: ${it::class.java.simpleName}") }
            .getOrNull() ?: return CallExtensionSpeakResult.INVALID_AUDIO
        if (speakGeneration.get() != generation) return CallExtensionSpeakResult.STOPPED
        val callHelper = helper.obtain() ?: return CallExtensionSpeakResult.FAILED
        if (speakGeneration.get() != generation) return CallExtensionSpeakResult.STOPPED

        // Stream through a pipe so phrase audio never touches disk.
        val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe()
        val writer = Thread {
            ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { out ->
                try {
                    out.write(pcm.bytes)
                } catch (_: IOException) {
                    // The helper stopped reading (stop() or failure); its result says which.
                }
            }
        }.apply { start() }
        return try {
            CallExtensionSpeakResult.fromCode(
                readEnd.use { callHelper.injectForCaller(pcm.sampleRate, it, callerUid) },
            )
        } catch (e: Exception) {
            Log.w(TAG, "Helper call failed: ${e::class.java.simpleName}")
            CallExtensionSpeakResult.FAILED
        } finally {
            writer.join(1_000)
        }
    }

    private fun isInstalled(packageName: String): Boolean = runCatching {
        packageManager.getPackageInfo(packageName, 0)
    }.isSuccess

    private companion object {
        const val TAG = "WingmateCall"
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val SHIZUKU_PERMISSION_REQUEST = 436
    }
}
