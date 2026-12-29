package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.GoogleSpeechConfig
import io.github.jdreioe.wingmate.domain.GoogleVoiceModel
import io.github.jdreioe.wingmate.domain.SpeechSegment
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.VoiceProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeByteArray
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class GoogleTtsClientTest {
    @Test
    fun synthesisUsesFixedAuthorityHeaderAuthenticationAndBoundedSettings() = runBlocking {
        val client = testClient { request ->
            assertEquals(GoogleTtsClient.SYNTHESIS_URL, request.url.toString())
            assertEquals("google-secret", request.headers[GoogleTtsClient.API_KEY_HEADER])
            assertEquals("io.github.wingmate", request.headers["X-Ios-Bundle-Identifier"])
            assertFalse(request.url.toString().contains("google-secret"))
            val body = request.body.toByteArray().decodeToString()
            assertContains(body, "\"name\":\"da-DK-Neural2-D\"")
            assertContains(body, "\"languageCode\":\"da-DK\"")
            assertContains(body, "\"speakingRate\":2.0")
            assertContains(body, "\"pitch\":-12.0")
            respondJson("""{"audioContent":"AQID"}""")
        }

        val audio = GoogleTtsClient.synthesize(
            client = client,
            text = "private phrase",
            voice = Voice(name = "da-DK-Neural2-D", selectedLanguage = "da-DK"),
            config = GoogleSpeechConfig(" google-secret "),
            pitch = 0.0,
            rate = 4.0,
            applicationHeaders = GoogleApiRequestHeaders {
                mapOf("X-Ios-Bundle-Identifier" to "io.github.wingmate")
            },
        )

        assertContentEquals(byteArrayOf(1, 2, 3), audio)
        client.close()
    }

    private val chirp = Voice(
        name = "google|CHIRP_3_HD|Kore",
        selectedLanguage = "da-DK",
        provider = VoiceProvider.GOOGLE,
        googleModel = GoogleVoiceModel.CHIRP_3_HD,
        providerVoiceName = "Kore",
        pitch = 1.4,
    )

    /** A field of a protobuf message that holds text, bytes or another message. */
    private fun field(number: Int, content: ByteArray) = byteArrayOf((number * 8 + 2).toByte(), content.size.toByte()) + content

    /** Speaks [segments] and returns the clip and each piece as it was handed over. */
    private suspend fun HttpClient.speak(segments: List<SpeechSegment>, voice: Voice = chirp): Pair<ByteArray, List<ByteArray>> {
        val pieces = mutableListOf<ByteArray>()
        val clip = use { GoogleTtsClient.stream(it, segments, voice, GoogleSpeechConfig("google-secret"), onAudio = pieces::add) }
        return clip to pieces
    }

    @Test
    fun chirpSpeechArrivesAsWavWhileGoogleStillGeneratesIt() = runBlocking {
        val body = ByteChannel(autoFlush = true)
        val client = testClient { request ->
            assertEquals(GoogleTtsClient.STREAMING_URL, request.url.toString())
            assertEquals("google-secret", request.headers[GoogleTtsClient.API_KEY_HEADER])
            val sent = request.body.toByteArray().decodeToString()
            assertContains(sent, "da-DK-Chirp3-HD-Kore")
            assertContains(sent, "Hej med dig")
            respond(body)
        }
        val response = field(1, field(1, byteArrayOf(1, 2))) + field(15, ByteArray(0)) + field(1, field(1, byteArrayOf(3, 4)))
        body.writeByteArray(response.copyOf(8)) // The first audio, and part of the padding.
        val pieces = mutableListOf<ByteArray>()
        val clip = client.use {
            GoogleTtsClient.stream(it, listOf(SpeechSegment("Hej"), SpeechSegment("med dig")), chirp, GoogleSpeechConfig("google-secret")) { audio ->
                pieces += audio
                // The rest is only sent once the first part was handed over.
                if (pieces.size == 1) {
                    body.writeByteArray(response.copyOfRange(8, response.size))
                    body.flushAndClose()
                }
            }
        }
        assertContentEquals(WavHeader.of(24_000, channels = 1) + byteArrayOf(1, 2), pieces.first())
        assertContentEquals(WavHeader.of(24_000, channels = 1, pcmBytes = 4) + byteArrayOf(1, 2, 3, 4), clip)
    }

    @Test
    fun streamRequestHasTheEncodingGoogleAccepts() {
        // Google answered exactly these bytes with speech on 2026-12-29.
        assertEquals(
            "0a320a300a1d0a05656e2d55531214656e2d55532d4368697270332d48442d4b6f7265220f080710" +
                "c0bb0119000000000000f43f0a0d120b0a0948692074686572652e",
            GoogleSpeechStream.request("en-US", "en-US-Chirp3-HD-Kore", 1.25, "Hi there.").toHex(),
        )
    }

    private fun ByteArray.toHex() = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    @Test
    fun speechThatCannotBeStreamedArrivesAsOneFinishedClip() = runBlocking {
        val pause = listOf(SpeechSegment("Hej", pauseDurationMs = 500), SpeechSegment("igen"))
        val otherLanguage = listOf(SpeechSegment("Hello", languageTag = "en-US"))
        val otherModel = chirp.copy(name = "google|WAVENET|F", googleModel = GoogleVoiceModel.WAVENET, providerVoiceName = "F")
        for ((segments, voice) in listOf(pause to chirp, otherLanguage to chirp, listOf(SpeechSegment("Hej")) to otherModel)) {
            val client = testClient { request ->
                assertEquals(GoogleTtsClient.SYNTHESIS_URL, request.url.toString())
                respondJson("""{"audioContent":"AQID"}""")
            }
            val (clip, pieces) = client.speak(segments, voice)
            assertContentEquals(byteArrayOf(1, 2, 3), clip)
            assertContentEquals(clip, pieces.single())
        }
    }

    @Test
    fun aRefusedStreamFallsBackToTheDocumentedRequestWithoutPitch() = runBlocking {
        val client = testClient { request ->
            if (request.url.toString() == GoogleTtsClient.STREAMING_URL) {
                respond("not found", HttpStatusCode.NotFound)
            } else {
                // Google refuses Chirp 3 HD requests that ask for another pitch.
                assertFalse(request.body.toByteArray().decodeToString().contains("pitch"))
                respondJson("""{"audioContent":"AQID"}""")
            }
        }
        assertContentEquals(byteArrayOf(1, 2, 3), client.speak(listOf(SpeechSegment("Hej"))).first)
    }

    @Test
    fun aStreamThatFailsAfterItsFirstAudioIsNotRepeated() = runBlocking {
        var requests = 0
        val body = ByteChannel(autoFlush = true).apply { writeByteArray(field(1, field(1, byteArrayOf(1, 2)))) }
        val client = testClient {
            requests++
            respond(body)
        }
        client.use {
            assertFailsWith<GoogleSpeechStream.Failure> {
                GoogleTtsClient.stream(it, listOf(SpeechSegment("Hej")), chirp, GoogleSpeechConfig("google-secret")) {
                    body.writeByteArray(field(2, byteArrayOf(8, 13))) // A google.rpc.Status with code 13.
                }
            }
        }
        assertEquals(1, requests)
    }

    @Test
    fun aRejectedKeyIsNotTriedAgain() = runBlocking {
        var requests = 0
        val client = testClient {
            requests++
            respond("private phrase", HttpStatusCode.Forbidden)
        }
        val failure = assertFailsWith<GoogleCloudRequestException> { client.speak(listOf(SpeechSegment("private phrase"))) }
        assertEquals(403, failure.statusCode)
        assertFalse(failure.message.orEmpty().contains("private"))
        assertEquals(1, requests)
    }

    @Test
    fun groupedLegacyVoiceReconstructsTheNameForItsSelectedLocale() = runBlocking {
        val client = testClient { request ->
            val body = request.body.toByteArray().decodeToString()
            assertContains(body, "\"name\":\"da-DK-Wavenet-F\"")
            respondJson("""{"audioContent":"AQ=="}""")
        }

        GoogleTtsClient.synthesize(
            client,
            "Hej",
            Voice(
                name = "google|WAVENET|F",
                selectedLanguage = "da-DK",
                provider = VoiceProvider.GOOGLE,
                googleModel = GoogleVoiceModel.WAVENET,
                providerVoiceName = "F",
            ),
            GoogleSpeechConfig("key"),
        )
        client.close()
    }

    @Test
    fun segmentSynthesisEscapesTextAndPreservesLanguageAndPauses() = runBlocking {
        val client = testClient { request ->
            val body = request.body.toByteArray().decodeToString()
            assertContains(body, "&lt;private&gt; &amp; safe")
            assertContains(body, "<lang xml:lang=\\\"da-DK\\\">")
            assertContains(body, "<break time=\\\"250ms\\\"/>")
            respondJson("""{"audioContent":"AQ=="}""")
        }

        GoogleTtsClient.synthesizeSegments(
            client,
            listOf(SpeechSegment("<private> & safe", 250, "da-DK")),
            Voice(name = "da-DK-Standard-A", primaryLanguage = "da-DK"),
            GoogleSpeechConfig("key"),
        )
        client.close()
    }

    @Test
    fun geminiSynthesisSendsModelAndSpeakerWithoutLegacySsmlControls() = runBlocking {
        val client = testClient { request ->
            val body = request.body.toByteArray().decodeToString()
            assertContains(body, "\"text\":\"Hello world\"")
            assertContains(body, "\"name\":\"Kore\"")
            assertContains(body, "\"modelName\":\"gemini-3.1-flash-tts-preview\"")
            assertFalse(body.contains("\"ssml\""))
            assertFalse(body.contains("\"speakingRate\""))
            assertFalse(body.contains("\"pitch\""))
            respondJson("""{"audioContent":"AQ=="}""")
        }

        GoogleTtsClient.synthesizeSegments(
            client,
            listOf(SpeechSegment("Hello", 250), SpeechSegment("world", 0)),
            Voice(
                name = "gemini-3.1-flash-tts-preview|en-US|Kore",
                primaryLanguage = "en-US",
                provider = VoiceProvider.GOOGLE,
                googleModel = GoogleVoiceModel.GEMINI_3_1_FLASH,
                providerVoiceName = "Kore",
            ),
            GoogleSpeechConfig("key"),
        )
        client.close()
    }

    @Test
    fun voiceCatalogMapsLanguagesAndGender() = runBlocking {
        val client = testClient { request ->
            assertEquals(GoogleTtsClient.VOICES_URL, request.url.toString())
            respondJson(
                """{"voices":[{"languageCodes":["en-US","en-CA"],"name":"en-US-Neural2-A","ssmlGender":"FEMALE","naturalSampleRateHertz":24000}]}""",
            )
        }

        val voice = GoogleTtsClient.getVoices(client, GoogleSpeechConfig("key")).single()
        assertEquals("en-US-Neural2-A", voice.name)
        assertEquals(listOf("en-US", "en-CA"), voice.supportedLanguages)
        assertEquals("FEMALE", voice.gender)
        assertEquals(VoiceProvider.GOOGLE, voice.provider)
        assertEquals(GoogleVoiceModel.NEURAL2, voice.googleModel)
        client.close()
    }

    @Test
    fun redirectEnabledClientIsRejectedBeforeCredentialRequest() = runBlocking {
        var requests = 0
        val client = HttpClient(MockEngine {
            requests++
            respondJson("""{"audioContent":"AQ=="}""")
        }) {
            install(ContentNegotiation) { json() }
        }

        assertFailsWith<IllegalStateException> {
            GoogleTtsClient.synthesize(
                client,
                "hello",
                Voice(primaryLanguage = "en-US"),
                GoogleSpeechConfig("key"),
            )
        }
        assertEquals(0, requests)
        client.close()
    }

    private fun testClient(
        handler: suspend MockRequestHandleScope.(io.ktor.client.request.HttpRequestData) -> io.ktor.client.request.HttpResponseData,
    ) =
        HttpClient(MockEngine(handler)) {
            followRedirects = false
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true; explicitNulls = false })
            }
        }

    private fun MockRequestHandleScope.respondJson(value: String) = respond(
        content = value,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
    )
}
