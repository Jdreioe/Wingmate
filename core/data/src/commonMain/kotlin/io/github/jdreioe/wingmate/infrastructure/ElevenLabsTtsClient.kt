package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.*
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.plugins.timeout
import io.ktor.client.request.*
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import kotlin.io.encoding.Base64
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okio.Buffer

/**
 * Account voices and multilingual speech, always sent to a fixed authority.
 * Eleven v4 Turbo understands audio tags such as `[whispers]` or `[laughs]` in the text.
 */
object ElevenLabsTtsClient {
    private const val VOICE_CREATION_TIMEOUT_MS = 90_000L
    private const val FIRST_AUDIO_TIMEOUT_MS = 10_000L
    private const val STALLED_AUDIO_TIMEOUT_MS = 5_000L
    private const val STREAM_BUFFER_BYTES = 8 * 1024
    private const val BASE_URL = "https://api.elevenlabs.io"
    const val MODEL_ID = "eleven_v4_turbo"
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    private fun key(client: HttpClient, config: ElevenLabsSpeechConfig): String {
        check(client.pluginOrNull(HttpRedirect) == null) { "ElevenLabs credential requests require redirects disabled" }
        return config.apiKey.trim().also { require(it.isNotEmpty()) { "ElevenLabs API key is required" } }
    }

    suspend fun getVoices(client: HttpClient, config: ElevenLabsSpeechConfig): List<Voice> {
        val apiKey = key(client, config)
        val voices = mutableListOf<Voice>()
        val seenTokens = mutableSetOf<String>()
        var token: String? = null
        do {
            val response = client.get("$BASE_URL/v2/voices") {
                header("xi-api-key", apiKey)
                parameter("page_size", 100)
                parameter("include_total_count", false)
                token?.let { parameter("next_page_token", it) }
            }
            if (!response.status.isSuccess()) throw ElevenLabsRequestException(response.status.value)
            val page = json.decodeFromString<ElevenLabsVoicesResponse>(response.bodyAsText())
            voices += page.voices.filter { it.voiceId.isNotBlank() }.map {
                Voice(
                    name = "elevenlabs|${it.voiceId}",
                    providerVoiceName = it.voiceId,
                    displayName = it.name,
                    provider = VoiceProvider.ELEVENLABS,
                    supportedLanguages = languageLocales,
                    primaryLanguage = "en-US",
                    gender = it.labels["gender"]?.uppercase(),
                    rate = 1.0,
                )
            }
            token = if (page.hasMore) page.nextPageToken else null
            check(!page.hasMore || (!token.isNullOrBlank() && seenTokens.add(token))) { "Invalid ElevenLabs catalog pagination" }
        } while (token != null)
        return voices.distinctBy { it.name }
    }

    suspend fun getSubscriptionUsage(
        client: HttpClient,
        config: ElevenLabsSpeechConfig,
    ): ElevenLabsSubscriptionUsage {
        val apiKey = key(client, config)
        val response = client.get("$BASE_URL/v1/user/subscription") {
            header("xi-api-key", apiKey)
        }
        if (!response.status.isSuccess()) throw ElevenLabsRequestException(response.status.value)
        val subscription = json.decodeFromString<ElevenLabsSubscriptionDto>(response.bodyAsText())
        check(subscription.creditsUsed >= 0 && subscription.includedCredits >= 0) {
            "Invalid ElevenLabs subscription usage"
        }
        return ElevenLabsSubscriptionUsage(
            creditsUsed = subscription.creditsUsed,
            includedCredits = subscription.includedCredits,
            resetAtEpochSeconds = subscription.resetAtEpochSeconds?.takeIf { it > 0 },
            refreshPeriod = when (subscription.refreshPeriod) {
                "monthly_period" -> ElevenLabsCreditRefreshPeriod.MONTHLY
                "3_month_period" -> ElevenLabsCreditRefreshPeriod.QUARTERLY
                "6_month_period" -> ElevenLabsCreditRefreshPeriod.SEMIANNUALLY
                "annual_period" -> ElevenLabsCreditRefreshPeriod.ANNUALLY
                else -> null
            },
        )
    }

    suspend fun designVoice(
        client: HttpClient,
        config: ElevenLabsSpeechConfig,
        description: String,
    ): List<ElevenLabsVoicePreview> {
        val apiKey = key(client, config)
        val response = client.post("$BASE_URL/v1/text-to-voice/design") {
            timeout { requestTimeoutMillis = VOICE_CREATION_TIMEOUT_MS }
            parameter("output_format", "mp3_22050_32")
            header("xi-api-key", apiKey)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(ElevenLabsDesignRequest(description)))
        }
        if (!response.status.isSuccess()) throw ElevenLabsRequestException(response.status.value)
        val result = json.decodeFromString<ElevenLabsDesignResponse>(response.bodyAsText())
        return result.previews.map { ElevenLabsVoicePreview(it.id, it.audioBase64) }
            .filter { it.id.isNotBlank() && it.audioBase64.isNotBlank() }
            .distinctBy { it.id }
            .also { check(it.isNotEmpty()) { "ElevenLabs returned no previews" } }
    }

    suspend fun saveDesignedVoice(
        client: HttpClient,
        config: ElevenLabsSpeechConfig,
        name: String,
        description: String,
        previewId: String,
    ) {
        val apiKey = key(client, config)
        val response = client.post("$BASE_URL/v1/text-to-voice") {
            timeout { requestTimeoutMillis = VOICE_CREATION_TIMEOUT_MS }
            header("xi-api-key", apiKey)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(ElevenLabsSaveDesignRequest(name, description, previewId)))
        }
        if (!response.status.isSuccess()) throw ElevenLabsRequestException(response.status.value)
    }

    suspend fun cloneVoice(
        client: HttpClient,
        config: ElevenLabsSpeechConfig,
        name: String,
        recordingBase64: String,
        extension: String,
    ): ElevenLabsCloneResult {
        val apiKey = key(client, config)
        val maxBytes = ElevenLabsVoiceCreationLimits.maxRecordingBytes
        require(recordingBase64.length <= ((maxBytes + 2) / 3) * 4)
        val recording = Base64.decode(recordingBase64)
        require(recording.isNotEmpty() && recording.size <= maxBytes)
        val contentType = when (extension) {
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            else -> throw IllegalArgumentException("Unsupported recording format")
        }
        val response = client.post("$BASE_URL/v1/voices/add") {
            timeout { requestTimeoutMillis = VOICE_CREATION_TIMEOUT_MS }
            header("xi-api-key", apiKey)
            setBody(MultiPartFormDataContent(formData {
                append("name", name)
                append("files", recording, Headers.build {
                    append(HttpHeaders.ContentType, contentType)
                    append(HttpHeaders.ContentDisposition, "filename=recording.$extension")
                })
            }))
        }
        if (!response.status.isSuccess()) throw ElevenLabsRequestException(response.status.value)
        val result = json.decodeFromString<ElevenLabsCloneResponse>(response.bodyAsText())
        return ElevenLabsCloneResult(result.requiresVerification)
    }

    suspend fun synthesizeSegments(
        client: HttpClient,
        segments: List<SpeechSegment>,
        voice: Voice,
        config: ElevenLabsSpeechConfig,
        rate: Double? = null,
    ): ByteArray =
        synthesize(client, requestText(segments), voice, config, rate)

    /** The text sent for [segments], with explicit pauses as audio tags. */
    fun requestText(segments: List<SpeechSegment>): String =
        segments.joinToString(" ") { segment -> segment.text + pauseTag(segment.pauseDurationMs) }

    // v4 Turbo ignores SSML breaks, so explicit pauses become audio tags of approximate length.
    private fun pauseTag(durationMs: Long): String = when {
        durationMs <= 0 -> ""
        durationMs < 1500 -> " [pause]"
        else -> " [long pause]"
    }

    suspend fun synthesize(
        client: HttpClient,
        text: String,
        voice: Voice,
        config: ElevenLabsSpeechConfig,
        rate: Double? = null,
    ): ByteArray {
        val response = client.post { speechRequest(client, text, voice, config, rate, "") }
        if (!response.status.isSuccess()) throw ElevenLabsRequestException(response.status.value)
        return response.body<ByteArray>().also { require(it.isNotEmpty()) { "ElevenLabs returned empty audio" } }
    }

    /**
     * Like [synthesize], but gives each piece of MP3 to [onAudio] as it arrives, so playback can start
     * before the clip is finished. Returns the complete clip.
     *
     * Fails when nothing arrives for a while instead of limiting the whole clip, because a long
     * Message takes many seconds to generate even though it plays smoothly.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun stream(
        client: HttpClient,
        text: String,
        voice: Voice,
        config: ElevenLabsSpeechConfig,
        rate: Double? = null,
        stalledAfterMs: Long = STALLED_AUDIO_TIMEOUT_MS,
        onAudio: suspend (ByteArray) -> Unit,
    ): ByteArray = coroutineScope {
        val arriving = produce(capacity = Channel.UNLIMITED) {
            client.preparePost {
                speechRequest(client, text, voice, config, rate, "/stream")
                timeout {
                    requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                    socketTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                }
            }.execute { response ->
                if (!response.status.isSuccess()) throw ElevenLabsRequestException(response.status.value)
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
                val next = withTimeoutOrNull(limit) { arriving.receiveCatching() }
                    ?: throw ElevenLabsStalledException()
                next.exceptionOrNull()?.let { throw it }
                val audio = next.getOrNull() ?: break
                clip.write(audio)
                onAudio(audio)
            }
        } finally {
            arriving.cancel()
        }
        check(clip.size > 0L) { "ElevenLabs returned empty audio" }
        clip.readByteArray()
    }

    private fun HttpRequestBuilder.speechRequest(
        client: HttpClient,
        text: String,
        voice: Voice,
        config: ElevenLabsSpeechConfig,
        rate: Double?,
        delivery: String,
    ) {
        val apiKey = key(client, config)
        require(voice.resolvedProvider() == VoiceProvider.ELEVENLABS) { "Select an ElevenLabs voice" }
        val id = voice.providerVoiceName.orEmpty()
        require(id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '_' || it == '-' }) { "Invalid ElevenLabs voice ID" }
        val language = (voice.selectedLanguage.ifBlank { voice.primaryLanguage.orEmpty() }).substringBefore('-').takeIf { it in languages }
        url("$BASE_URL/v1/text-to-speech/$id$delivery")
        parameter("output_format", "mp3_44100_128")
        header("xi-api-key", apiKey)
        header(HttpHeaders.Accept, "audio/mpeg")
        contentType(ContentType.Application.Json)
        setBody(json.encodeToString(ElevenLabsSynthesisRequest(
            text = text,
            languageCode = language,
            voiceSettings = ElevenLabsVoiceSettings((rate ?: voice.rate ?: 1.0).coerceIn(0.7, 1.2)),
        )))
    }

    private val languageLocales = listOf(
        "en-US", "en-GB", "ja-JP", "zh-CN", "de-DE", "hi-IN", "fr-FR", "ko-KR",
        "pt-BR", "pt-PT", "it-IT", "es-ES", "es-MX", "id-ID", "nl-NL", "tr-TR",
        "fil-PH", "pl-PL", "sv-SE", "bg-BG", "ro-RO", "ar-SA", "cs-CZ", "el-GR",
        "fi-FI", "hr-HR", "ms-MY", "sk-SK", "da-DK", "ta-IN", "uk-UA", "ru-RU",
        "hu-HU", "no-NO", "vi-VN",
    )

    // Languages that apply to every voice, including personal voice clones.
    private val languages = listOf("en", "ja", "zh", "de", "hi", "fr", "ko", "pt", "it", "es", "id", "nl", "tr", "fil", "pl", "sv", "bg", "ro", "ar", "cs", "el", "fi", "hr", "ms", "sk", "da", "ta", "uk", "ru", "hu", "no", "vi")
}

/** Deliberately excludes provider response bodies, which can echo private text or credentials. */
class ElevenLabsRequestException(val statusCode: Int) : IllegalStateException(
    when (statusCode) {
        401, 403 -> "ElevenLabs refused access. Check the API key and its Voices and Text to Speech permissions."
        429 -> "ElevenLabs quota or request limit reached. Try again later."
        else -> "ElevenLabs request failed (HTTP $statusCode)."
    }
) {
    val rejectedCredential: Boolean get() = statusCode == 401 || statusCode == 403
}

/** ElevenLabs accepted the request but stopped sending audio. */
class ElevenLabsStalledException : IllegalStateException("ElevenLabs stopped sending audio.")

@Serializable
private data class ElevenLabsSubscriptionDto(
    @SerialName("character_count") val creditsUsed: Long,
    @SerialName("character_limit") val includedCredits: Long,
    @SerialName("next_character_count_reset_unix") val resetAtEpochSeconds: Long? = null,
    @SerialName("character_refresh_period") val refreshPeriod: String? = null,
)

@Serializable
private data class ElevenLabsVoicesResponse(
    val voices: List<ElevenLabsVoiceDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("next_page_token") val nextPageToken: String? = null,
)
@Serializable
private data class ElevenLabsVoiceDto(
    @SerialName("voice_id") val voiceId: String,
    val name: String,
    val labels: Map<String, String> = emptyMap(),
)
@Serializable
private data class ElevenLabsSynthesisRequest(
    val text: String,
    @SerialName("model_id") val modelId: String = ElevenLabsTtsClient.MODEL_ID,
    @SerialName("language_code") val languageCode: String? = null,
    @SerialName("voice_settings") val voiceSettings: ElevenLabsVoiceSettings,
)
@Serializable
private data class ElevenLabsVoiceSettings(val speed: Double)

@Serializable
private data class ElevenLabsDesignRequest(
    @SerialName("voice_description") val description: String,
    @SerialName("auto_generate_text") val autoGenerateText: Boolean = true,
)

@Serializable
private data class ElevenLabsDesignResponse(val previews: List<ElevenLabsPreviewDto>)

@Serializable
private data class ElevenLabsPreviewDto(
    @SerialName("generated_voice_id") val id: String,
    @SerialName("audio_base_64") val audioBase64: String,
)

@Serializable
private data class ElevenLabsSaveDesignRequest(
    @SerialName("voice_name") val name: String,
    @SerialName("voice_description") val description: String,
    @SerialName("generated_voice_id") val previewId: String,
)

@Serializable
private data class ElevenLabsCloneResponse(
    @SerialName("requires_verification") val requiresVerification: Boolean,
)
