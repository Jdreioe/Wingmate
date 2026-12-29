package io.github.jdreioe.wingmate.infrastructure

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.preparePost
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okio.Buffer

private const val FIRST_AUDIO_TIMEOUT_MS = 10_000L
internal const val STALLED_AUDIO_TIMEOUT_MS = 5_000L
private const val STREAM_BUFFER_BYTES = 8 * 1024

/** A speech provider accepted the request but stopped sending audio. */
class SpeechStalledException : IllegalStateException("The speech provider stopped sending audio.")

/**
 * Posts [request] and hands audio to [onAudio] while the provider still generates it. Returns the finished clip.
 * [refused] turns an HTTP error status into the provider's exception, and [decode] takes the audio
 * out of what was received; it may return nothing until more arrives.
 *
 * Downloading does not wait for [onAudio], and a request that goes silent fails with [SpeechStalledException].
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun HttpClient.streamSpeech(
    request: HttpRequestBuilder.() -> Unit,
    refused: (status: Int) -> Exception,
    stalledAfterMs: Long = STALLED_AUDIO_TIMEOUT_MS,
    decode: (ByteArray) -> ByteArray = { it },
    onAudio: suspend (ByteArray) -> Unit,
): ByteArray = coroutineScope {
    val arriving = produce(capacity = Channel.UNLIMITED) {
        preparePost {
            request()
            timeout {
                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                socketTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            }
        }.execute { response ->
            if (!response.status.isSuccess()) throw refused(response.status.value)
            val body = response.bodyAsChannel()
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            while (true) {
                val count = body.readAvailable(buffer)
                if (count < 0) break
                if (count > 0) send(buffer.copyOf(count))
            }
        }
    }
    val clip = Buffer()
    try {
        while (true) {
            val limit = if (clip.size == 0L) FIRST_AUDIO_TIMEOUT_MS else stalledAfterMs
            val next = withTimeoutOrNull(limit) { arriving.receiveCatching() } ?: throw SpeechStalledException()
            next.exceptionOrNull()?.let { throw it }
            val audio = decode(next.getOrNull() ?: break)
            if (audio.isEmpty()) continue
            clip.write(audio)
            onAudio(audio)
        }
    } finally {
        arriving.cancel()
    }
    check(clip.size > 0L) { "The speech provider returned empty audio" }
    clip.readByteArray()
}
