package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.PronunciationEntry
import io.github.jdreioe.wingmate.domain.SpeechServiceConfig
import io.github.jdreioe.wingmate.domain.Voice
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeByteArray
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AzureTtsClientSecurityTest {
    @Test
    fun pronunciationEntriesCannotBreakTheSsmlDocument() {
        val ssml = AzureTtsClient.generateSsml(
            "Hello Anna",
            Voice(name = "en-US-JennyNeural", primaryLanguage = "en-US"),
            listOf(
                PronunciationEntry(word = "Hello", phoneme = "he\"l>o", alphabet = "ipa\""),
                PronunciationEntry(word = "Anna", phoneme = "An<na", alphabet = "text"),
            ),
        )

        assertTrue("<phoneme alphabet=\"ipa&quot;\" ph=\"he&quot;l&gt;o\">Hello</phoneme>" in ssml, ssml)
        assertTrue("<sub alias=\"An&lt;na\">Anna</sub>" in ssml, ssml)
    }

    @Test
    fun streamingHandsOverAudioBeforeTheClipIsFinished() = runBlocking {
        val body = ByteChannel(autoFlush = true)
        val client = HttpClient(MockEngine { request ->
            assertEquals("https://westeurope.tts.speech.microsoft.com/cognitiveservices/v1", request.url.toString())
            assertEquals("azure-secret", request.headers["Ocp-Apim-Subscription-Key"])
            assertEquals("audio-24khz-160kbitrate-mono-mp3", request.headers["X-Microsoft-OutputFormat"])
            respond(body)
        }) { followRedirects = false }
        val played = mutableListOf<Byte>()
        val clip = client.use {
            body.writeByteArray(byteArrayOf(1, 2))
            AzureTtsClient.stream(it, "<speak>test</speak>", SpeechServiceConfig("westeurope", "azure-secret")) { audio ->
                played += audio.toList()
                if (played.size == 2) {
                    body.writeByteArray(byteArrayOf(3))
                    body.flushAndClose()
                }
            }
        }
        assertEquals(listOf<Byte>(1, 2, 3), played)
        assertEquals(played, clip.toList())
    }

    @Test
    fun aRefusedStreamDoesNotRepeatWhatAzureAnswered() = runBlocking {
        val client = HttpClient(MockEngine { respond("private phrase", HttpStatusCode.Unauthorized) }) { followRedirects = false }
        val failure = client.use {
            assertFailsWith<RuntimeException> {
                AzureTtsClient.stream(it, "<speak>private phrase</speak>", SpeechServiceConfig("westeurope", "azure-secret")) {}
            }
        }
        assertEquals("Azure TTS authentication failed. Please check your subscription key.", failure.message)
    }

    @Test
    fun invalidEndpointIsRejectedBeforeAnyRequest() = runBlocking {
        var requests = 0
        val client = HttpClient(MockEngine {
            requests++
            respond(ByteArray(1) { 1 })
        }) {
            followRedirects = false
        }

        assertFailsWith<IllegalArgumentException> {
            AzureTtsClient.synthesize(
                client = client,
                ssml = "<speak>test</speak>",
                config = SpeechServiceConfig("https://attacker.example", "azure-secret"),
            )
        }

        assertEquals(0, requests)
        client.close()
    }

    @Test
    fun redirectEnabledClientIsRejectedBeforeAnyRequest() = runBlocking {
        var requests = 0
        val client = HttpClient(MockEngine {
            requests++
            respond(ByteArray(1) { 1 })
        })

        assertFailsWith<IllegalStateException> {
            AzureTtsClient.synthesize(
                client = client,
                ssml = "<speak>test</speak>",
                config = SpeechServiceConfig("northeurope", "azure-secret"),
            )
        }

        assertEquals(0, requests)
        client.close()
    }

    @Test
    fun synthesisSendsCredentialOnlyToValidatedRegionalUrl() = runBlocking {
        var requests = 0
        val client = HttpClient(MockEngine { request ->
            requests++
            assertEquals(
                "https://northeurope.tts.speech.microsoft.com/cognitiveservices/v1",
                request.url.toString(),
            )
            assertEquals("azure-secret", request.headers[AZURE_SUBSCRIPTION_KEY_HEADER])
            respond(
                content = ByteArray(1) { 1 },
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "audio/mpeg"),
            )
        }) {
            followRedirects = false
        }

        AzureTtsClient.synthesize(
            client = client,
            ssml = "<speak>test</speak>",
            config = SpeechServiceConfig("NorthEurope", "azure-secret"),
        )

        assertEquals(1, requests)
        client.close()
    }

    @Test
    fun resourceEndpointUsesItsDocumentedVoiceListPath() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            assertEquals(
                "https://my-resource.cognitiveservices.azure.com/tts/cognitiveservices/voices/list",
                request.url.toString(),
            )
            assertEquals("azure-secret", request.headers[AZURE_SUBSCRIPTION_KEY_HEADER])
            respond(
                content = "[]",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }) {
            followRedirects = false
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }

        assertEquals(
            emptyList(),
            AzureTtsClient.getVoices(
                client,
                SpeechServiceConfig(
                    "https://my-resource.cognitiveservices.azure.com",
                    "azure-secret",
                ),
            ),
        )
        client.close()
    }

    @Test
    fun multilingualVoiceRetainsSecondaryLocalesFromAzureCatalog() = runBlocking {
        val client = HttpClient(MockEngine {
            respond(
                content = """
                    [{
                      "Name": "Microsoft Server Speech Text to Speech Voice (en-US, AvaMultilingualNeural)",
                      "ShortName": "en-US-AvaMultilingualNeural",
                      "Gender": "Female",
                      "Locale": "en-US",
                      "LocalName": "Ava Multilingual",
                      "DisplayName": "Ava Multilingual",
                      "SecondaryLocaleList": ["da-DK", "de-DE"]
                    }]
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }) {
            followRedirects = false
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }

        val voice = AzureTtsClient.getVoices(
            client,
            SpeechServiceConfig("northeurope", "azure-secret"),
        ).single()

        assertEquals(listOf("en-US", "da-DK", "de-DE"), voice.supportedLanguages)
        client.close()
    }

    @Test
    fun redirectResponseIsNotFollowed() = runBlocking {
        var requests = 0
        val client = HttpClient(MockEngine {
            requests++
            respond(
                content = "redirect",
                status = HttpStatusCode.Found,
                headers = headersOf(HttpHeaders.Location, "https://attacker.example/collect"),
            )
        }) {
            followRedirects = false
            install(ContentNegotiation) { json() }
        }

        assertFailsWith<RuntimeException> {
            AzureTtsClient.getVoices(
                client,
                SpeechServiceConfig("northeurope", "azure-secret"),
            )
        }

        assertEquals(1, requests)
        client.close()
    }

    private companion object {
        const val AZURE_SUBSCRIPTION_KEY_HEADER = "Ocp-Apim-Subscription-Key"
    }
}
