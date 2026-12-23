package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.AzureVoiceCatalogPort
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.ConfigRepository
import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.loggingClassName
import io.ktor.client.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

class AzureVoiceCatalog(private val configRepo: ConfigRepository) : AzureVoiceCatalogPort {
    private val client = HttpClient {
        followRedirects = false
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }

    /** The catalog for the saved resource, or empty when there is none or loading fails. */
    override suspend fun list(): List<Voice> = try {
        load()
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        OperationalLogger.warn(
            operation = "azure_voice_catalog.load",
            outcome = "failed",
            exceptionClass = t.loggingClassName(),
        )
        emptyList()
    }

    /**
     * The catalog for the saved resource, empty when there is none. Throws
     * [AzureVoiceRequestException] when Azure refuses the request and other
     * exceptions when it cannot be reached.
     */
    override suspend fun load(): List<Voice> {
        val cfg = configRepo.getSpeechConfig() ?: run {
            OperationalLogger.debug("azure_voice_catalog.load", "config_missing")
            return emptyList()
        }
        if (cfg.endpoint.isBlank() || cfg.subscriptionKey.isBlank()) {
            OperationalLogger.warn("azure_voice_catalog.load", "config_incomplete")
            return emptyList()
        }
        return AzureTtsClient.getVoices(client, cfg)
    }
}
