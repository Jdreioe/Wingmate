package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.ConfigRepository
import io.github.jdreioe.wingmate.domain.ElevenLabsVoicePreview
import io.github.jdreioe.wingmate.domain.ElevenLabsSubscriptionUsage
import io.github.jdreioe.wingmate.domain.ElevenLabsVoiceCatalogPort
import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.loggingClassName
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

class ElevenLabsVoiceCatalog(
    private val configRepo: ConfigRepository,
) : ElevenLabsVoiceCatalogPort {
    private val client = HttpClient {
        followRedirects = false
        install(HttpTimeout)
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
    }

    override suspend fun loadSubscriptionUsage(): ElevenLabsSubscriptionUsage? {
        val config = configRepo.getElevenLabsSpeechConfig() ?: return null
        return ElevenLabsTtsClient.getSubscriptionUsage(client, config)
    }

    override suspend fun designVoice(description: String): List<ElevenLabsVoicePreview> =
        ElevenLabsTtsClient.designVoice(client, requireConfig(), description)

    override suspend fun saveDesignedVoice(name: String, description: String, previewId: String) =
        ElevenLabsTtsClient.saveDesignedVoice(client, requireConfig(), name, description, previewId)

    override suspend fun cloneVoice(name: String, recordingBase64: String, extension: String) =
        ElevenLabsTtsClient.cloneVoice(client, requireConfig(), name, recordingBase64, extension)

    private suspend fun requireConfig() = checkNotNull(configRepo.getElevenLabsSpeechConfig()) {
        "ElevenLabs is not configured"
    }

    /** The catalog for the saved key, or empty when there is no key or loading fails. */
    override suspend fun list(): List<Voice> = try {
        load()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        OperationalLogger.warn(
            operation = "elevenlabs_voice_catalog.load",
            outcome = "failed",
            exceptionClass = error.loggingClassName(),
        )
        emptyList()
    }

    /**
     * The catalog for the saved key, empty when there is none. Throws
     * [ElevenLabsRequestException] when ElevenLabs refuses the request and other
     * exceptions when it cannot be reached.
     */
    override suspend fun load(): List<Voice> {
        val config = configRepo.getElevenLabsSpeechConfig() ?: return emptyList()
        return ElevenLabsTtsClient.getVoices(client, config)
    }
}
