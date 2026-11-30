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
import rikka.shizuku.Shizuku

/**
 * The service Wingmate binds (see [CallExtensionProtocol]). Wingmate renders and plays the phrase
 * locally; this sends the same audio into the active cellular call through [ShizukuHelper].
 */
class CallExtensionService : Service() {
    private lateinit var verifier: CallerVerifier
    private lateinit var helper: ShizukuHelper
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private val speakLock = Any()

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

        override fun getStatus(): Int = checked { status().code }

        override fun requestShizukuPermission() = checked {
            if (status() == CallExtensionStatus.SHIZUKU_PERMISSION_REQUIRED) {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST)
            }
        }

        override fun speak(audio: ParcelFileDescriptor): Int = checked {
            audio.use { speakIntoCall(it).code }
        }

        override fun stop() = checked {
            runCatching { helper.current()?.stop() }
            Unit
        }
    }

    private inline fun <T> checked(block: () -> T): T {
        verifier.enforce(Binder.getCallingUid())
        return block()
    }

    private fun status(): CallExtensionStatus {
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val permitted = running &&
            runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        val mode = audioManager.mode
        return resolveStatus(
            shizukuInstalled = isInstalled(SHIZUKU_PACKAGE),
            shizukuRunning = running,
            permissionGranted = permitted,
            inCall = mode == AudioManager.MODE_IN_CALL || mode == MODE_CALL_REDIRECT,
        )
    }

    private fun speakIntoCall(audio: ParcelFileDescriptor): CallExtensionSpeakResult = synchronized(speakLock) {
        if (status() != CallExtensionStatus.READY) return CallExtensionSpeakResult.NOT_READY
        val pcm = runCatching { AudioDecoder.decode(audio.fileDescriptor) }
            .onFailure { Log.w(TAG, "Decode failed: ${it::class.java.simpleName}") }
            .getOrNull() ?: return CallExtensionSpeakResult.INVALID_AUDIO
        val callHelper = helper.obtain() ?: return CallExtensionSpeakResult.FAILED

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
            CallExtensionSpeakResult.fromCode(readEnd.use { callHelper.inject(pcm.sampleRate, it) })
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
        const val MODE_CALL_REDIRECT = 5
    }
}
