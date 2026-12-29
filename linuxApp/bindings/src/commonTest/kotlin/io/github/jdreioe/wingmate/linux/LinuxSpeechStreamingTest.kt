package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.domain.ElevenLabsSpeechConfig
import io.github.jdreioe.wingmate.domain.GoogleSpeechConfig
import io.github.jdreioe.wingmate.domain.SpeechServiceConfig
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.VoiceProvider
import io.github.jdreioe.wingmate.infrastructure.InMemoryConfigRepository
import io.github.jdreioe.wingmate.infrastructure.InMemoryPronunciationDictionaryRepository
import io.github.jdreioe.wingmate.infrastructure.InMemorySaidTextRepository
import io.github.jdreioe.wingmate.infrastructure.InMemorySettingsRepository
import io.github.jdreioe.wingmate.infrastructure.InMemoryVoiceRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.writeByteArray
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LinuxSpeechStreamingTest {
    /** Lets the provider send more only once the player has the first part. */
    private inner class Player(private val reply: AudioStreamReply) : LinuxSpeechHost {
        val events = mutableListOf<String>()
        override fun streamAudio(audio: ByteArray): AudioStreamReply {
            if (audio.isEmpty()) return reply
            if (reply == AudioStreamReply.Playing) events += "stream ${audio.toList()}"
            if (reply != AudioStreamReply.NotWanted) finishClip()
            return reply
        }
        override fun endAudioStream(complete: Boolean) {
            events += if (complete) "end" else "silence"
        }
        override fun playAudioFile(path: String): Boolean {
            events += "file"
            return true
        }
        override fun speakSystem(text: String, voiceName: String, language: String, rate: Double, pitch: Double) = false
        override fun pauseAudio() = Unit
        override fun resumeAudio() = Unit
        override fun stopAudio() = Unit
        override fun isAudioPlaying() = false
        override fun isAudioPaused() = false
    }

    private val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "wingmate-streaming-${Random.nextLong().toULong()}"
    private var requests = 0
    private var connectionBreaks = false
    private var providerIsSilent = false
    private var firstAudio = byteArrayOf(1, 2)
    private var audio = ByteChannel()
    private val client = HttpClient(MockEngine {
        requests++
        audio = ByteChannel(autoFlush = true).apply { if (!providerIsSilent) writeByteArray(firstAudio) }
        respond(audio)
    }) { followRedirects = false }

    private fun finishClip() = runBlocking {
        when {
            audio.isClosedForWrite -> Unit
            connectionBreaks -> audio.cancel(IllegalStateException("connection lost"))
            else -> {
                audio.writeByteArray(byteArrayOf(3))
                audio.flushAndClose()
            }
        }
    }

    private suspend fun service(player: Player) = LinuxSpeechService(
        host = player,
        httpClient = client,
        configRepository = InMemoryConfigRepository().apply {
            saveElevenLabsSpeechConfig(ElevenLabsSpeechConfig("synthetic-key"))
            saveGoogleSpeechConfig(GoogleSpeechConfig("synthetic-key"))
            saveSpeechConfig(SpeechServiceConfig("westeurope", "synthetic-key"))
        },
        settingsRepository = InMemorySettingsRepository(),
        voiceRepository = InMemoryVoiceRepository(),
        pronunciationRepository = InMemoryPronunciationDictionaryRepository(),
        saidTextRepository = InMemorySaidTextRepository(),
        speechCacheDir = directory,
    )

    private suspend fun LinuxSpeechService.say(
        text: String,
        engine: TtsEngine = TtsEngine.ELEVENLABS,
        voice: Voice = Voice(name = "elevenlabs|sample", providerVoiceName = "sample", provider = VoiceProvider.ELEVENLABS),
    ) = speakWithoutHistory(text, voice, engine = engine, cacheAudio = true)

    @AfterTest
    fun cleanUp() {
        client.close()
        FileSystem.SYSTEM.deleteRecursively(directory)
    }

    @Test
    fun speechPlaysWhileItArrivesAndRepeatsComeFromTheCache() = runBlocking {
        val player = Player(AudioStreamReply.Playing)
        val speech = service(player)
        speech.say("Hello")
        assertEquals(listOf("stream [1, 2]", "stream [3]", "end"), player.events.toList())

        player.events.clear()
        speech.say("Hello")
        assertEquals(listOf("file"), player.events.toList())
        assertEquals(1, requests)
    }

    @Test
    fun azureSpeechPlaysWhileItArrives() = runBlocking {
        val player = Player(AudioStreamReply.Playing)
        service(player).say("Hello", TtsEngine.AZURE_USER_RESOURCE, Voice(name = "en-US-JennyNeural", primaryLanguage = "en-US"))
        assertEquals(listOf("stream [1, 2]", "stream [3]", "end"), player.events.toList())
    }

    @Test
    fun googleSpeechPlaysWhileItArrivesAndIsKeptAsWav() = runBlocking {
        // A protobuf message with two bytes of sound, then the start of an empty one that finishClip() ends.
        firstAudio = byteArrayOf(10, 4, 10, 2, 7, 8, 24)
        val player = Player(AudioStreamReply.Playing)
        val speech = service(player)
        val voice = Voice(name = "da-DK-Chirp3-HD-Kore", primaryLanguage = "da-DK", provider = VoiceProvider.GOOGLE)
        speech.say("Hej", TtsEngine.GOOGLE_CLOUD, voice)
        assertEquals(2, player.events.size, "was ${player.events}")
        assertTrue(player.events.first().endsWith(", 7, 8]"))
        assertEquals("wav", FileSystem.SYSTEM.list(directory).single().name.substringAfterLast('.'))

        player.events.clear()
        speech.say("Hej", TtsEngine.GOOGLE_CLOUD, voice)
        assertEquals(listOf("file"), player.events.toList())
        assertEquals(1, requests)
    }

    @Test
    fun aClipThatBreaksOffGoesSilentFailsAndIsNotKept() = runBlocking {
        connectionBreaks = true
        val player = Player(AudioStreamReply.Playing)
        val speech = service(player)
        assertTrue(runCatching { speech.say("Hello") }.isFailure)
        assertEquals(listOf("stream [1, 2]", "silence"), player.events.toList())
        assertEquals(0, speech.cache.usage().fileCount)
    }

    @Test
    fun aPlayerThatNeedsFinishedFilesGetsOne() = runBlocking {
        val player = Player(AudioStreamReply.NeedsFile)
        service(player).say("Hello")
        assertEquals(listOf("file"), player.events.toList())
    }

    @Test
    fun stoppedSpeechEndsItsDownloadWithoutFailing() = runBlocking {
        // The provider never sends the rest here, so this only returns when the download is dropped.
        val player = Player(AudioStreamReply.NotWanted)
        val speech = service(player)
        speech.say("Hello")
        assertTrue(player.events.isEmpty())
        assertEquals(0, speech.cache.usage().fileCount)
    }

    @Test
    fun stoppedSpeechDoesNotWaitForASilentProvider() = runBlocking {
        providerIsSilent = true
        withTimeout(3_000) { service(Player(AudioStreamReply.NotWanted)).say("Hello") }
    }
}
