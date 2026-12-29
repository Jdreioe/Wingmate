package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.Base64Decoder
import io.github.jdreioe.wingmate.domain.GoogleSpeechConfig
import io.github.jdreioe.wingmate.domain.GoogleVoiceModel
import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.SpeechSegment
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.VoiceProvider
import io.github.jdreioe.wingmate.domain.loggingClassName
import io.github.jdreioe.wingmate.domain.resolvedGoogleModel
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Fixed-authority Google Cloud Text-to-Speech v1 client used by every Wingmate client. */
object GoogleTtsClient {
    const val SYNTHESIS_URL = "https://texttospeech.googleapis.com/v1/text:synthesize"
    // Google documents this method for gRPC only, so [stream] falls back to SYNTHESIS_URL.
    const val STREAMING_URL =
        "https://texttospeech.googleapis.com/\$rpc/google.cloud.texttospeech.v1.TextToSpeech/StreamingSynthesize"
    const val VOICES_URL = "https://texttospeech.googleapis.com/v1/voices"
    const val API_KEY_HEADER = "x-goog-api-key"
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    enum class AudioEncoding { MP3, LINEAR16 }

    suspend fun synthesize(
        client: HttpClient,
        text: String,
        voice: Voice,
        config: GoogleSpeechConfig,
        pitch: Double? = null,
        rate: Double? = null,
        audioEncoding: AudioEncoding = AudioEncoding.MP3,
        applicationHeaders: GoogleApiRequestHeaders = NoGoogleApiRequestHeaders,
    ): ByteArray = synthesizeInput(
        client = client,
        input = GoogleSynthesisInput(text = text),
        voice = voice,
        config = config,
        applicationHeaders = applicationHeaders,
        pitch = pitch,
        rate = rate,
        audioEncoding = audioEncoding,
    )

    suspend fun synthesizeSegments(
        client: HttpClient,
        segments: List<SpeechSegment>,
        voice: Voice,
        config: GoogleSpeechConfig,
        pitch: Double? = null,
        rate: Double? = null,
        audioEncoding: AudioEncoding = AudioEncoding.MP3,
        applicationHeaders: GoogleApiRequestHeaders = NoGoogleApiRequestHeaders,
    ): ByteArray = synthesizeInput(
        client = client,
        input = if (voice.resolvedGoogleModel()?.apiModelName != null) {
            GoogleSynthesisInput(text = segments.joinToString(separator = " ") { it.text })
        } else {
            GoogleSynthesisInput(ssml = segments.toGoogleSsml())
        },
        voice = voice,
        config = config,
        applicationHeaders = applicationHeaders,
        pitch = pitch,
        rate = rate,
        audioEncoding = audioEncoding,
    )

    /**
     * Synthesizes [segments] and hands audio to [onAudio] while Google still generates it. Returns the finished clip:
     * WAV when it was streamed, otherwise MP3 that was handed over in one piece.
     *
     * Only Chirp 3 HD streams, and it takes plain text: pauses and other languages need SSML.
     */
    suspend fun stream(
        client: HttpClient,
        segments: List<SpeechSegment>,
        voice: Voice,
        config: GoogleSpeechConfig,
        pitch: Double? = null,
        rate: Double? = null,
        applicationHeaders: GoogleApiRequestHeaders = NoGoogleApiRequestHeaders,
        onAudio: suspend (ByteArray) -> Unit,
    ): ByteArray {
        val language = voice.googleLanguage()
        val isPlain = segments.all { segment ->
            segment.pauseDurationMs <= 0 &&
                (segment.languageTag.isNullOrBlank() || segment.languageTag.equals(language, ignoreCase = true))
        }
        val text = segments.joinToString(separator = " ") { it.text }
        val streamedVoice = voice.googleRequestName(language).takeIf {
            isPlain && voice.resolvedGoogleModel() == GoogleVoiceModel.CHIRP_3_HD
        }
        if (streamedVoice != null) {
            val spokenRate = (rate ?: voice.rate ?: 1.0).coerceIn(0.25, 2.0)
            val request = GoogleSpeechStream.request(language, streamedVoice, spokenRate, text)
            var started = false
            try {
                return streamPcm(client, request, config, applicationHeaders) {
                    started = true
                    onAudio(it)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (stalled: SpeechStalledException) {
                throw stalled
            } catch (failure: IllegalStateException) {
                // Asking again would not help against these, and what was heard must not be repeated.
                if (started || (failure as? GoogleCloudRequestException)?.statusCode in setOf(401, 403, 429)) throw failure
                OperationalLogger.warn("google_tts.stream", "failed", exceptionClass = failure.loggingClassName())
            }
        }
        val clip = if (isPlain) {
            synthesize(client, text, voice, config, pitch, rate, applicationHeaders = applicationHeaders)
        } else {
            synthesizeSegments(client, segments, voice, config, pitch, rate, applicationHeaders = applicationHeaders)
        }
        onAudio(clip)
        return clip
    }

    private suspend fun streamPcm(
        client: HttpClient,
        request: ByteArray,
        config: GoogleSpeechConfig,
        applicationHeaders: GoogleApiRequestHeaders,
        onAudio: suspend (ByteArray) -> Unit,
    ): ByteArray {
        val key = requireApiKey(config)
        requireCredentialSafeClient(client)
        val reader = GoogleSpeechStream.Reader()
        var header = WavHeader.of(GoogleSpeechStream.SAMPLE_RATE, channels = 1)
        val clip = client.streamSpeech(
            request = {
                url(STREAMING_URL)
                header(API_KEY_HEADER, key)
                applicationHeaders.values().forEach { (name, value) -> header(name, value) }
                setBody(ByteArrayContent(request, ContentType("application", "x-protobuf")))
            },
            refused = { googleFailure("synthesize speech", it) },
            decode = { received ->
                val pcm = reader.read(received)
                if (pcm.isEmpty()) pcm else (header + pcm).also { header = ByteArray(0) }
            },
            onAudio = onAudio,
        )
        WavHeader.of(GoogleSpeechStream.SAMPLE_RATE, channels = 1, pcmBytes = clip.size - WavHeader.BYTES).copyInto(clip)
        return clip
    }

    suspend fun getVoices(
        client: HttpClient,
        config: GoogleSpeechConfig,
        applicationHeaders: GoogleApiRequestHeaders = NoGoogleApiRequestHeaders,
    ): List<Voice> {
        val key = requireApiKey(config)
        requireCredentialSafeClient(client)
        val response = client.get(VOICES_URL) {
            header(API_KEY_HEADER, key)
            applicationHeaders.values().forEach { (name, value) -> header(name, value) }
            header(HttpHeaders.Accept, ContentType.Application.Json)
        }
        if (!response.status.isSuccess()) {
            OperationalLogger.warn(
                "google_voice_catalog.fetch",
                "failed",
                statusCode = response.status.value,
            )
            throw googleFailure("load voices", response.status.value)
        }
        return json.decodeFromString<GoogleVoicesResponse>(response.bodyAsText()).voices.map { it.toDomain() }
    }

    private suspend fun synthesizeInput(
        client: HttpClient,
        input: GoogleSynthesisInput,
        voice: Voice,
        config: GoogleSpeechConfig,
        applicationHeaders: GoogleApiRequestHeaders,
        pitch: Double?,
        rate: Double?,
        audioEncoding: AudioEncoding,
    ): ByteArray {
        val key = requireApiKey(config)
        requireCredentialSafeClient(client)
        val language = voice.googleLanguage()
        val model = voice.resolvedGoogleModel()
        val isGemini = model?.apiModelName != null
        val name = if (isGemini) voice.providerVoiceName?.takeIf(String::isNotBlank) else voice.googleRequestName(language)
        // Chirp 3 HD refuses every pitch but the neutral one.
        val hasPitch = !isGemini && model != GoogleVoiceModel.CHIRP_3_HD
        val request = GoogleSynthesisRequest(
            input = input,
            voice = GoogleVoiceSelection(
                languageCode = language,
                name = name,
                modelName = model?.apiModelName,
            ),
            audioConfig = GoogleAudioConfig(
                audioEncoding = audioEncoding.name,
                speakingRate = if (isGemini) null else (rate ?: voice.rate ?: 1.0).coerceIn(0.25, 2.0),
                // Wingmate stores pitch as a 0..2 multiplier centered at 1. Convert to semitones.
                pitch = if (!hasPitch) null else (((pitch ?: voice.pitch ?: 1.0) - 1.0) * 12.0).coerceIn(-20.0, 20.0),
            ),
        )
        val response: HttpResponse = client.post(SYNTHESIS_URL) {
            header(API_KEY_HEADER, key)
            applicationHeaders.values().forEach { (name, value) -> header(name, value) }
            header(HttpHeaders.Accept, ContentType.Application.Json)
            header(HttpHeaders.ContentType, ContentType.Application.Json)
            setBody(json.encodeToString(request))
        }
        if (!response.status.isSuccess()) {
            OperationalLogger.warn(
                "google_tts.synthesize",
                "failed",
                statusCode = response.status.value,
            )
            throw googleFailure("synthesize speech", response.status.value)
        }
        val audio = Base64Decoder.decode(
            json.decodeFromString<GoogleSynthesisResponse>(response.bodyAsText()).audioContent,
        )
        require(audio.isNotEmpty()) { "Google Cloud Text-to-Speech returned empty audio" }
        return audio
    }

    private fun requireApiKey(config: GoogleSpeechConfig): String =
        config.apiKey.trim().also { require(it.isNotEmpty()) { "Google Cloud API key is required" } }

    private fun requireCredentialSafeClient(client: HttpClient) {
        check(client.pluginOrNull(HttpRedirect) == null) {
            "Google credential requests require an HTTP client with redirects disabled"
        }
    }

    private fun googleFailure(operation: String, status: Int): GoogleCloudRequestException =
        GoogleCloudRequestException(
            status,
            when (status) {
                400, 401, 403 -> "Google Cloud could not $operation. Check the API key, project, API access, and required IAM permissions."
                429 -> "Google Cloud Text-to-Speech quota was exceeded. Try again later."
                else -> "Google Cloud could not $operation (HTTP $status)."
            },
        )
}

/** Google answered with an HTTP error. The message is safe to show; it never holds the key. */
class GoogleCloudRequestException(
    val statusCode: Int,
    message: String,
) : IllegalStateException(message) {
    /** Google refused the key or its project access, so retrying with the same key won't help. */
    val rejectedCredential: Boolean
        get() = statusCode == 400 || statusCode == 401 || statusCode == 403
}

private fun Voice.googleLanguage(): String = selectedLanguage.takeIf(String::isNotBlank)
    ?: primaryLanguage?.takeIf(String::isNotBlank)
    ?: "en-US"

/** The voice's name in requests for [language], or null to let Google choose. Not for Gemini voices. */
private fun Voice.googleRequestName(language: String): String? =
    googleProviderVoiceName(language, resolvedGoogleModel()) ?: name?.takeIf {
        it.isNotBlank() && it.startsWith("$language-") && it.count { character -> character == '-' } >= 3
    }

private fun Voice.googleProviderVoiceName(language: String, model: GoogleVoiceModel?): String? {
    val speaker = providerVoiceName?.takeIf(String::isNotBlank) ?: return null
    return when (model) {
        GoogleVoiceModel.CHIRP_3_HD -> "$language-Chirp3-HD-$speaker"
        GoogleVoiceModel.STUDIO -> "$language-Studio-$speaker"
        GoogleVoiceModel.NEURAL2 -> "$language-Neural2-$speaker"
        GoogleVoiceModel.WAVENET -> "$language-Wavenet-$speaker"
        GoogleVoiceModel.STANDARD -> "$language-Standard-$speaker"
        GoogleVoiceModel.OTHER -> speaker
        else -> speaker
    }
}

/** Platform identity headers required by Google application-restricted API keys. */
fun interface GoogleApiRequestHeaders {
    fun values(): Map<String, String>
}

object NoGoogleApiRequestHeaders : GoogleApiRequestHeaders {
    override fun values(): Map<String, String> = emptyMap()
}

@Serializable
private data class GoogleSynthesisRequest(
    val input: GoogleSynthesisInput,
    val voice: GoogleVoiceSelection,
    val audioConfig: GoogleAudioConfig,
)

@Serializable
private data class GoogleSynthesisInput(val text: String? = null, val ssml: String? = null)

@Serializable
private data class GoogleVoiceSelection(
    val languageCode: String,
    val name: String? = null,
    val modelName: String? = null,
)

@Serializable
private data class GoogleAudioConfig(
    val audioEncoding: String,
    val speakingRate: Double? = null,
    val pitch: Double? = null,
)

@Serializable
private data class GoogleSynthesisResponse(val audioContent: String)

@Serializable
private data class GoogleVoicesResponse(val voices: List<GoogleVoiceDto> = emptyList())

@Serializable
private data class GoogleVoiceDto(
    val languageCodes: List<String> = emptyList(),
    val name: String,
    @SerialName("ssmlGender") val gender: String = "SSML_VOICE_GENDER_UNSPECIFIED",
) {
    fun toDomain(): Voice = Voice(
        name = name,
        displayName = name,
        supportedLanguages = languageCodes,
        primaryLanguage = languageCodes.firstOrNull(),
        selectedLanguage = languageCodes.firstOrNull().orEmpty(),
        gender = gender.removePrefix("SSML_VOICE_GENDER_"),
        pitch = 1.0,
        rate = 1.0,
        provider = VoiceProvider.GOOGLE,
        googleModel = when {
            name.contains("-Chirp3-HD-", ignoreCase = true) -> GoogleVoiceModel.CHIRP_3_HD
            name.contains("-Studio-", ignoreCase = true) -> GoogleVoiceModel.STUDIO
            name.contains("-Neural2-", ignoreCase = true) -> GoogleVoiceModel.NEURAL2
            name.contains("-Wavenet-", ignoreCase = true) -> GoogleVoiceModel.WAVENET
            name.contains("-Standard-", ignoreCase = true) -> GoogleVoiceModel.STANDARD
            else -> GoogleVoiceModel.OTHER
        },
        providerVoiceName = name,
    )
}

private fun List<SpeechSegment>.toGoogleSsml(): String = buildString {
    append("<speak>")
    this@toGoogleSsml.forEach { segment ->
        if (segment.text.isNotEmpty()) {
            val escaped = segment.text.escapeGoogleSsml()
            val language = segment.languageTag?.trim().orEmpty()
            if (language.isNotEmpty()) append("<lang xml:lang=\"").append(language.escapeGoogleSsml()).append("\">")
            append(escaped)
            if (language.isNotEmpty()) append("</lang>")
        }
        if (segment.pauseDurationMs > 0) {
            append("<break time=\"").append(segment.pauseDurationMs).append("ms\"/>")
        }
    }
    append("</speak>")
}

private fun String.escapeGoogleSsml(): String = buildString(length) {
    for (character in this@escapeGoogleSsml) {
        append(
            when (character) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '"' -> "&quot;"
                '\'' -> "&apos;"
                else -> character
            },
        )
    }
}
