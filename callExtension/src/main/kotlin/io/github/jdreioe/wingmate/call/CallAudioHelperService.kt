package io.github.jdreioe.wingmate.call

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.github.jdreioe.wingmate.call.protocol.CallExtensionSpeakResult
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Shizuku UserService: Shizuku starts this class in its own process as the shell user (uid 2000),
 * which holds the privileged audio permissions normal apps can't get (`MODIFY_AUDIO_ROUTING`,
 * `CALL_AUDIO_INTERCEPTION`, `MODIFY_PHONE_STATE`). [ShizukuHelper] binds it.
 *
 * Routes speech depending on what is active:
 * - Cellular calls (`MODE_IN_CALL` / `MODE_CALL_REDIRECT`):
 *   1. A voice-communication track pinned to the modem's `TYPE_TELEPHONY` output.
 *   2. Fallback: the Android 13+ `CALL_REDIRECT_PSTN` track with `USAGE_CALL_ASSISTANT`.
 * - Any other app actively capturing microphone audio (Zoom, WhatsApp, Meet, Teams, Discord,
 *   Voice Recorder, etc.):
 *   Registers a dynamic `AudioPolicy` (`MIX_ROLE_INJECTOR` + `ROUTE_FLAG_LOOP_BACK`, fixed 48 kHz
 *   submix) bound to the active non-Wingmate recorder UID(s) and opens a shell-attributed
 *   `USAGE_VIRTUAL_SOURCE` `AudioTrack`. Starting the track makes `AUDIO_DEVICE_IN_REMOTE_SUBMIX`
 *   available, which closes the active mic input so the app reopens on the submix (and switches
 *   back when stopped/unregistered). Before streaming speech, we confirm an unsilenced target
 *   recorder actually landed on `TYPE_REMOTE_SUBMIX`, so unreachable/pinned inputs report failure
 *   instead of silently claiming `PLAYED`.
 *
 * Never logs audio, package names, UIDs, or anything derived from them; only exception classes.
 */
@SuppressLint("MissingPermission", "PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "WrongConstant")
class CallAudioHelperService : ICallAudioHelper.Stub() {

    private class InjectionSession(
        val track: AudioTrack,
        val isAppMic: Boolean,
        val close: () -> Unit,
    )

    @Volatile private var stopRequested = false
    @Volatile private var activeTrack: AudioTrack? = null

    private val context: Context by lazy { shellContext() }
    private val audioManager: AudioManager by lazy {
        AudioManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }
            .newInstance(context)
    }

    override fun inject(sampleRate: Int, pcm: ParcelFileDescriptor): Int =
        injectForCaller(sampleRate, pcm, excludedUid = -1)

    override fun injectForCaller(sampleRate: Int, pcm: ParcelFileDescriptor, excludedUid: Int): Int =
        ParcelFileDescriptor.AutoCloseInputStream(pcm).use { input ->
            stopRequested = false
            val activeRecordings = activeAppRecordings(excludedUid)
            val target = resolveAudioTarget(
                audioMode = audioManager.mode,
                activeAppRecording = activeRecordings.isNotEmpty(),
            )
            if (target == CallAudioTarget.NONE) {
                return CallExtensionSpeakResult.NOT_READY.code
            }
            val targetUids = activeRecordings
                .map { clientUid(it) }
                .filter { it >= 0 && it != excludedUid }
                .distinct()
            val session = openSession(target, sampleRate, targetUids, excludedUid)
                ?: return CallExtensionSpeakResult.DEVICE_UNSUPPORTED.code
            try {
                stream(input, session, excludedUid).code
            } catch (e: Exception) {
                Log.w(TAG, "Injection failed: ${e::class.java.simpleName}")
                CallExtensionSpeakResult.FAILED.code
            } finally {
                activeTrack = null
                session.close()
            }
        }

    override fun hasActiveAppRecording(excludedUid: Int): Boolean =
        activeAppRecordings(excludedUid).isNotEmpty()

    override fun stop() {
        stopRequested = true
        activeTrack?.let { track ->
            runCatching {
                track.pause()
                track.flush()
            }
        }
    }

    override fun destroy() {
        exitProcess(0)
    }

    private fun activeAppRecordings(excludedUid: Int): List<AudioRecordingConfiguration> =
        runCatching {
            audioManager.activeRecordingConfigurations.filter { config ->
                isInjectableRecordingSource(config.clientAudioSource, config.isClientSilenced) &&
                    (excludedUid < 0 || clientUid(config) != excludedUid)
            }
        }.getOrDefault(emptyList())

    private fun hasRecorderOnSubmix(excludedUid: Int): Boolean =
        activeAppRecordings(excludedUid).any { config ->
            config.audioDevice?.type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX
        }

    private fun clientUid(config: AudioRecordingConfiguration): Int =
        runCatching {
            AudioRecordingConfiguration::class.java.getMethod("getClientUid").invoke(config) as Int
        }.getOrDefault(-1)

    private fun stream(
        input: InputStream,
        session: InjectionSession,
        excludedUid: Int,
    ): CallExtensionSpeakResult {
        val track = session.track
        val sampleRate = track.sampleRate
        val chunkBytes = ((sampleRate / 25) * 2).coerceIn(640, 4096) and 1.inv()
        val buffer = ByteArray(chunkBytes + 1)
        var bytesWritten = 0L

        activeTrack = track
        track.play()

        // When injecting via remote submix, active recorders (AudioRecord / AAudio) need a brief
        // moment to reopen onto AUDIO_DEVICE_IN_REMOTE_SUBMIX. Feed silence until we confirm a
        // target recorder actually moved onto TYPE_REMOTE_SUBMIX; if none attaches, report failure
        // instead of claiming PLAYED.
        if (session.isAppMic) {
            val silenceChunk = ByteArray(((sampleRate / 50) * 2).coerceAtLeast(320) and 1.inv())
            val warmupDeadline = SystemClock.elapsedRealtime() + APP_MIC_WARMUP_MAX_MS
            var attached = hasRecorderOnSubmix(excludedUid)
            while (!stopRequested && !attached && SystemClock.elapsedRealtime() < warmupDeadline) {
                bytesWritten += writeAll(track, silenceChunk, silenceChunk.size) ?: return stopNow(track)
                attached = hasRecorderOnSubmix(excludedUid)
            }
            if (stopRequested) return stopNow(track)
            if (!attached) {
                stopNow(track)
                return if (activeAppRecordings(excludedUid).isEmpty()) {
                    CallExtensionSpeakResult.NOT_READY
                } else {
                    CallExtensionSpeakResult.DEVICE_UNSUPPORTED
                }
            }
            val settleChunks = (APP_MIC_SETTLE_MS / 20).coerceAtLeast(1)
            repeat(settleChunks) {
                if (stopRequested) return stopNow(track)
                bytesWritten += writeAll(track, silenceChunk, silenceChunk.size) ?: return stopNow(track)
            }
        }

        // Preserve 16-bit sample alignment across arbitrary partial pipe reads.
        var hasCarry = false
        while (true) {
            if (stopRequested) return stopNow(track)
            val startOffset = if (hasCarry) 1 else 0
            val read = input.read(buffer, startOffset, chunkBytes)
            if (read < 0) break
            val total = startOffset + read
            val alignedLength = total and 1.inv()
            if (alignedLength > 0) {
                bytesWritten += writeAll(track, buffer, alignedLength) ?: return stopNow(track)
            }
            hasCarry = (total and 1) != 0
            if (hasCarry) {
                buffer[0] = buffer[total - 1]
            }
        }

        // Let the receiving app's RecordThread drain the final syllable from the remote submix
        // pipe before stop() disconnects AUDIO_DEVICE_IN_REMOTE_SUBMIX.
        if (session.isAppMic && !stopRequested) {
            val tailChunk = ByteArray(((sampleRate / 50) * 2).coerceAtLeast(320) and 1.inv())
            val tailChunks = (APP_MIC_TAIL_MS / 20).coerceAtLeast(1)
            repeat(tailChunks) {
                if (stopRequested) return stopNow(track)
                bytesWritten += writeAll(track, tailChunk, tailChunk.size) ?: return stopNow(track)
            }
        }

        // stop() lets a streaming track play out what it has; wait for the remaining buffered
        // frames (bounded tightly so a disconnected recipient can't stall cleanup).
        track.stop()
        val frames = bytesWritten / 2
        val currentHead = track.playbackHeadPosition.toLong() and 0xFFFF_FFFFL
        val remainingFrames = (frames - currentHead).coerceAtLeast(0L)
        val drainTimeoutMs = (remainingFrames * 1000L / sampleRate + 500L).coerceAtMost(MAX_DRAIN_WAIT_MS)
        val deadline = SystemClock.elapsedRealtime() + drainTimeoutMs
        while (
            !stopRequested &&
            (track.playbackHeadPosition.toLong() and 0xFFFF_FFFFL) < frames &&
            SystemClock.elapsedRealtime() < deadline
        ) {
            Thread.sleep(20)
        }
        return if (stopRequested) CallExtensionSpeakResult.STOPPED else CallExtensionSpeakResult.PLAYED
    }

    /** Writes [length] bytes from [buffer] into [track], returning null if stopped mid-write. */
    private fun writeAll(track: AudioTrack, buffer: ByteArray, length: Int): Int? {
        var offset = 0
        while (offset < length) {
            if (stopRequested) return null
            val written = track.write(buffer, offset, length - offset, AudioTrack.WRITE_BLOCKING)
            if (stopRequested) return null
            check(written > 0) { "AudioTrack.write returned $written" }
            offset += written
        }
        return length
    }

    private fun stopNow(track: AudioTrack): CallExtensionSpeakResult {
        runCatching { track.pause(); track.flush() }
        return CallExtensionSpeakResult.STOPPED
    }

    private fun openSession(
        target: CallAudioTarget,
        sampleRate: Int,
        targetUids: List<Int>,
        excludedUid: Int,
    ): InjectionSession? = when (target) {
        CallAudioTarget.NONE -> null
        CallAudioTarget.CELLULAR_CALL -> openCellularSession(sampleRate)
        CallAudioTarget.APP_AUDIO -> runCatching {
            buildAppMicPolicySession(sampleRate, targetUids, excludedUid)
        }.onFailure {
            Log.w(TAG, "app_mic_policy unavailable: ${it::class.java.simpleName}")
        }.getOrNull()
    }

    private fun openCellularSession(sampleRate: Int): InjectionSession? {
        for ((name, open) in listOf("telephony" to ::telephonyTrack, "redirect" to ::redirectTrack)) {
            val track = runCatching { open(sampleRate) }
                .onFailure { Log.w(TAG, "$name track unavailable: ${it::class.java.simpleName}") }
                .getOrNull() ?: continue
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                return InjectionSession(
                    track = track,
                    isAppMic = false,
                    close = { runCatching { track.release() } },
                )
            }
            track.release()
        }
        return null
    }

    /**
     * Registers a dynamic `AudioPolicy` with a `MIX_ROLE_INJECTOR` + `ROUTE_FLAG_LOOP_BACK` mix
     * (fixed 48 kHz for Android 14+ AIDL `r_submix` compatibility) and opens a matching
     * `USAGE_VIRTUAL_SOURCE` [AudioTrack] attributed to `com.android.shell`.
     *
     * We build the [AudioTrack] directly via [AudioTrack.Builder.setContext] instead of calling
     * `AudioPolicy.createAudioTrackSource`, because the latter passes a null Context and loses the
     * `com.android.shell` attribution inside a Shizuku UserService.
     */
    private fun buildAppMicPolicySession(
        sampleRate: Int,
        targetUids: List<Int>,
        excludedUid: Int,
    ): InjectionSession {
        val intType = Int::class.javaPrimitiveType
        val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        val registerAudioPolicy = AudioManager::class.java.getMethod("registerAudioPolicy", policyClass)
        val unregisterAudioPolicy = AudioManager::class.java.getMethod("unregisterAudioPolicy", policyClass)

        val ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val ruleBuilder = ruleBuilderClass.getConstructor().newInstance()
        val setTargetMixRole = ruleBuilderClass.getMethod("setTargetMixRole", intType)
        val addMixRule = ruleBuilderClass.getMethod("addMixRule", intType, Any::class.java)
        val excludeMixRule = ruleBuilderClass.getMethod("excludeMixRule", intType, Any::class.java)
        val setCapturePreset = AudioAttributes.Builder::class.java.getMethod("setCapturePreset", intType)

        setTargetMixRole.invoke(ruleBuilder, MIX_ROLE_INJECTOR)
        for (preset in INJECTABLE_AUDIO_SOURCES) {
            val attrBuilder = AudioAttributes.Builder()
            setCapturePreset.invoke(attrBuilder, preset)
            addMixRule.invoke(ruleBuilder, RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET, attrBuilder.build())
        }
        if (targetUids.isNotEmpty()) {
            for (uid in targetUids) {
                addMixRule.invoke(ruleBuilder, RULE_MATCH_UID, uid)
            }
        } else if (excludedUid >= 0) {
            excludeMixRule.invoke(ruleBuilder, RULE_MATCH_UID, excludedUid)
        }
        val mixingRule = ruleBuilderClass.getMethod("build").invoke(ruleBuilder)

        val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
        val mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val mixBuilder = mixBuilderClass.getConstructor(ruleClass).newInstance(mixingRule)
        mixBuilderClass.getMethod("setFormat", AudioFormat::class.java)
            .invoke(mixBuilder, format(SUBMIX_SAMPLE_RATE))
        mixBuilderClass.getMethod("setRouteFlags", intType)
            .invoke(mixBuilder, ROUTE_FLAG_LOOP_BACK)
        val audioMix = mixBuilderClass.getMethod("build").invoke(mixBuilder)

        val policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val policyBuilder = policyBuilderClass.getConstructor(Context::class.java).newInstance(context)
        policyBuilderClass.getMethod("addMix", mixClass).invoke(policyBuilder, audioMix)
        val audioPolicy = policyBuilderClass.getMethod("build").invoke(policyBuilder)
            ?: error("AudioPolicy.Builder.build returned null")

        val registerStatus = registerAudioPolicy.invoke(audioManager, audioPolicy) as Int
        check(registerStatus == AUDIO_MANAGER_SUCCESS) { "registerAudioPolicy failed ($registerStatus)" }

        var track: AudioTrack? = null
        try {
            val registration = mixClass.getMethod("getRegistration").invoke(audioMix) as? String
                ?: error("AudioMix registration missing")
            val attrBuilder = AudioAttributes.Builder()
                .setUsage(USAGE_VIRTUAL_SOURCE)
                .also { builder ->
                    AudioAttributes.Builder::class.java
                        .getMethod("addTag", String::class.java)
                        .invoke(builder, "addr=$registration")
                }
            val built = AudioTrack.Builder()
                .setAudioAttributes(attrBuilder.build())
                .setAudioFormat(format(sampleRate))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setContext(context)
                .build()
            track = built
            if (built.state != AudioTrack.STATE_INITIALIZED) {
                error("App mic AudioTrack not initialized")
            }
            return InjectionSession(
                track = built,
                isAppMic = true,
                close = {
                    runCatching { built.release() }
                    runCatching { unregisterAudioPolicy.invoke(audioManager, audioPolicy) }
                        .onFailure { Log.w(TAG, "unregisterAudioPolicy failed: ${it::class.java.simpleName}") }
                },
            )
        } catch (t: Throwable) {
            runCatching { track?.release() }
            runCatching { unregisterAudioPolicy.invoke(audioManager, audioPolicy) }
                .onFailure { Log.w(TAG, "unregisterAudioPolicy failed: ${it::class.java.simpleName}") }
            throw t
        }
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
        val intType = Int::class.javaPrimitiveType
        val pstn = runCatching { AudioManager::class.java.getField("CALL_REDIRECT_PSTN").getInt(null) }.getOrDefault(1)
        val attributes = AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .also { AudioAttributes.Builder::class.java.getMethod("setSystemUsage", intType).invoke(it, USAGE_CALL_ASSISTANT) }
            .build()
        val builder = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format(sampleRate))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setContext(context)
        AudioTrack.Builder::class.java.getMethod("setCallRedirectionMode", intType).invoke(builder, pstn)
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
            ?: obtainSystemMain(activityThread)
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

    private fun obtainSystemMain(activityThread: Class<*>): Any {
        val systemMain = activityThread.getMethod("systemMain")
        if (Looper.myLooper() != null) return systemMain.invoke(null)!!
        val mainLooper = Looper.getMainLooper() ?: error("No main looper for systemMain")
        var result: Any? = null
        var failure: Throwable? = null
        val latch = CountDownLatch(1)
        Handler(mainLooper).post {
            try {
                result = systemMain.invoke(null)
            } catch (t: Throwable) {
                failure = t
            } finally {
                latch.countDown()
            }
        }
        latch.await(5, TimeUnit.SECONDS)
        failure?.let { throw it }
        return result ?: error("ActivityThread.systemMain returned null")
    }

    private companion object {
        const val TAG = "WingmateCallHelper"
        const val SHELL_PACKAGE = "com.android.shell"
        const val USAGE_VIRTUAL_SOURCE = 15
        const val USAGE_CALL_ASSISTANT = 17
        const val RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET = 0x1 shl 1
        const val RULE_MATCH_UID = 0x1 shl 2
        const val MIX_ROLE_INJECTOR = 1
        const val ROUTE_FLAG_LOOP_BACK = 0x1 shl 1
        const val AUDIO_MANAGER_SUCCESS = 0
        const val APP_MIC_WARMUP_MAX_MS = 800L
        const val APP_MIC_SETTLE_MS = 60
        const val APP_MIC_TAIL_MS = 160
        const val MAX_DRAIN_WAIT_MS = 2_000L
    }
}
