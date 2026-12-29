@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.jdreioe.wingmate.linux

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.native.CName

typealias WmSpeakSystemFn = CPointer<CFunction<(CPointer<ByteVar>?, CPointer<ByteVar>?, CPointer<ByteVar>?, Double, Double, COpaquePointer?) -> Int>>
typealias WmPlayFileFn = CPointer<CFunction<(CPointer<ByteVar>?, COpaquePointer?) -> Int>>
typealias WmStreamAudioFn = CPointer<CFunction<(CPointer<ByteVar>?, Int, COpaquePointer?) -> Int>>
typealias WmEndStreamFn = CPointer<CFunction<(Int, COpaquePointer?) -> Unit>>
typealias WmEnqueuePauseFn = CPointer<CFunction<(Long, COpaquePointer?) -> Unit>>
typealias WmSimpleAudioFn = CPointer<CFunction<(COpaquePointer?) -> Unit>>
typealias WmQueryAudioFn = CPointer<CFunction<(COpaquePointer?) -> Int>>

private class CCallbackSpeechHost(
    private val speakSystemFn: WmSpeakSystemFn?,
    private val playFileFn: WmPlayFileFn?,
    private val streamAudioFn: WmStreamAudioFn?,
    private val endStreamFn: WmEndStreamFn?,
    private val enqueuePauseFn: WmEnqueuePauseFn?,
    private val pauseFn: WmSimpleAudioFn?,
    private val resumeFn: WmSimpleAudioFn?,
    private val stopFn: WmSimpleAudioFn?,
    private val isPlayingFn: WmQueryAudioFn?,
    private val isPausedFn: WmQueryAudioFn?,
    private val userData: COpaquePointer?,
) : LinuxSpeechHost {
    override fun speakSystem(text: String, voiceName: String, language: String, rate: Double, pitch: Double): Boolean {
        val fn = speakSystemFn ?: return false
        return memScoped {
            fn.invoke(text.cstr.ptr, voiceName.cstr.ptr, language.cstr.ptr, rate, pitch, userData) != 0
        }
    }

    override fun playAudioFile(path: String): Boolean {
        val fn = playFileFn ?: return false
        return memScoped {
            fn.invoke(path.cstr.ptr, userData) != 0
        }
    }

    override fun streamAudio(audio: ByteArray): AudioStreamReply {
        val fn = streamAudioFn ?: return AudioStreamReply.NeedsFile
        if (audio.isEmpty()) return AudioStreamReply.of(fn.invoke(null, 0, userData))
        return AudioStreamReply.of(audio.usePinned { fn.invoke(it.addressOf(0), audio.size, userData) })
    }

    override fun endAudioStream(complete: Boolean) {
        endStreamFn?.invoke(if (complete) 1 else 0, userData)
    }

    override fun enqueuePause(durationMs: Long) {
        enqueuePauseFn?.invoke(durationMs, userData)
    }

    override fun pauseAudio() {
        pauseFn?.invoke(userData)
    }

    override fun resumeAudio() {
        resumeFn?.invoke(userData)
    }

    override fun stopAudio() {
        stopFn?.invoke(userData)
    }

    override fun isAudioPlaying(): Boolean = isPlayingFn?.invoke(userData)?.let { it != 0 } ?: false

    override fun isAudioPaused(): Boolean = isPausedFn?.invoke(userData)?.let { it != 0 } ?: false
}

private fun ownedCString(value: String): CPointer<ByteVar> {
    val bytes = value.encodeToByteArray()
    val result = nativeHeap.allocArray<ByteVar>(bytes.size + 1)
    bytes.forEachIndexed { i, b -> result[i] = b }
    result[bytes.size] = 0
    return result
}

@CName("wm_create")
fun wmCreate(
    dataDirectory: CPointer<ByteVar>?,
    speakSystemFn: WmSpeakSystemFn?,
    playFileFn: WmPlayFileFn?,
    streamAudioFn: WmStreamAudioFn?,
    endStreamFn: WmEndStreamFn?,
    enqueuePauseFn: WmEnqueuePauseFn?,
    pauseFn: WmSimpleAudioFn?,
    resumeFn: WmSimpleAudioFn?,
    stopFn: WmSimpleAudioFn?,
    isPlayingFn: WmQueryAudioFn?,
    isPausedFn: WmQueryAudioFn?,
    preloadFailureFn: CPointer<CFunction<(Int, COpaquePointer?) -> Unit>>?,
    decodePng: CPointer<CFunction<(CPointer<ByteVar>, Int) -> Int>>,
    userData: COpaquePointer?,
): COpaquePointer? = runCatching {
    val dir = dataDirectory?.toKString().orEmpty()
    val host = CCallbackSpeechHost(
        speakSystemFn = speakSystemFn,
        playFileFn = playFileFn,
        streamAudioFn = streamAudioFn,
        endStreamFn = endStreamFn,
        enqueuePauseFn = enqueuePauseFn,
        pauseFn = pauseFn,
        resumeFn = resumeFn,
        stopFn = stopFn,
        isPlayingFn = isPlayingFn,
        isPausedFn = isPausedFn,
        userData = userData,
    )
    val core = LinuxCore(
        dataDirectory = dir,
        speechHost = host,
        preloadFailureChanged = { failed ->
            preloadFailureFn?.invoke(if (failed) 1 else 0, userData)
        },
        canDecodePng = { bytes ->
            bytes.usePinned { decodePng(it.addressOf(0), bytes.size) != 0 }
        },
        credentials = SecretService,
        browser = LinuxOAuthBrowser(),
        cloudConfigs = desktopClients(),
    )
    StableRef.create(core).asCPointer()
}.getOrNull()

@CName("wm_call_json")
fun wmCallJson(
    context: COpaquePointer?,
    method: CPointer<ByteVar>?,
    paramsJson: CPointer<ByteVar>?,
): CPointer<ByteVar> {
    val reply = runCatching {
        val core = requireNotNull(context).asStableRef<LinuxCore>().get()
        core.callJson(
            method = method?.toKString().orEmpty(),
            paramsJson = paramsJson?.toKString().orEmpty(),
        )
    }.getOrElse { failure ->
        Json.encodeToString(
            buildJsonObject {
                put(
                    "error",
                    buildJsonObject {
                        put("kind", "unexpected")
                        put("message", failure.message.orEmpty())
                        put("retryable", false)
                    },
                )
            },
        )
    }
    return ownedCString(reply)
}

@CName("wm_cancel_network")
fun wmCancelNetwork(context: COpaquePointer?) {
    if (context == null) return
    runCatching { context.asStableRef<LinuxCore>().get().cancelNetwork() }
}

@CName("wm_destroy")
fun wmDestroy(context: COpaquePointer?) {
    if (context == null) return
    val ref = context.asStableRef<LinuxCore>()
    runCatching { ref.get().close() }
    ref.dispose()
}

@CName("wm_string_free")
fun wmStringFree(value: CPointer<ByteVar>?) {
    if (value != null) {
        nativeHeap.free(value.rawValue)
    }
}
