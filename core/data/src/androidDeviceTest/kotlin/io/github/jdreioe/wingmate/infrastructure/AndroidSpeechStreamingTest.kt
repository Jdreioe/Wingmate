package io.github.jdreioe.wingmate.infrastructure

import android.content.Context
import android.media.AudioAttributes
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.jdreioe.wingmate.domain.ConfigRepository
import io.github.jdreioe.wingmate.domain.ElevenLabsSpeechConfig
import io.github.jdreioe.wingmate.domain.SpeechPlaybackStatus
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.VoiceProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.writeByteArray
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

/** The real decoder and audio output against a provider that sends its audio little by little. The audio is silent. */
@RunWith(AndroidJUnit4::class)
class AndroidSpeechStreamingTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audio = ByteChannel(autoFlush = true)
    private var requests = 0
    private val speech = AndroidSpeechService(
        context,
        NoGoogleApiRequestHeaders,
        client = HttpClient(MockEngine {
            requests++
            respond(audio)
        }) { followRedirects = false },
    )
    private val voice = Voice(name = "elevenlabs|sample", providerVoiceName = "sample", provider = VoiceProvider.ELEVENLABS)

    /** One 26 ms MP3 frame of silence: 128 kbit/s, 44.1 kHz, mono. */
    private val frame = byteArrayOf(-1, 0xFB.toByte(), 0x90.toByte(), 0xC4.toByte()) + ByteArray(413)
    private val ttsAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    private suspend fun sendMilliseconds(duration: Int) = repeat(duration / 26) { audio.writeByteArray(frame) }

    @Before
    fun configure() {
        val config = InMemoryConfigRepository()
        runBlocking { config.saveElevenLabsSpeechConfig(ElevenLabsSpeechConfig("synthetic-key")) }
        startKoin { modules(module { single<ConfigRepository> { config } }) }
    }

    @After
    fun cleanUp() {
        runBlocking { speech.stop() }
        stopKoin()
    }

    private suspend fun until(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            assertTrue("Timed out: $what", System.currentTimeMillis() < deadline)
            delay(10)
        }
    }

    /** Plays [clip] in small pieces and returns how many milliseconds were heard. */
    private fun heardOf(clip: ByteArray): Long = runBlocking {
        var ended: Boolean? = null
        val player = ArrivingSpeechPlayer(ttsAttributes, output = null, volume = null, onStarted = {}, onEnded = { ended = it })
        clip.toList().chunked(333).forEach { player.append(it.toByteArray()) }
        player.complete()
        var heard = 0L
        until("the end") {
            heard = maxOf(heard, player.positionMs())
            ended != null
        }
        assertEquals(true, ended)
        heard
    }

    @Test
    fun theFormatsOfAzureAndGooglePlayToTheirEnd() {
        // One 24 ms MPEG-2 frame of silence: 160 kbit/s, 24 kHz, mono.
        val azureFrame = byteArrayOf(-1, 0xF3.toByte(), 0xE4.toByte(), 0xC4.toByte()) + ByteArray(476)
        val azure = heardOf((1..50).map { azureFrame }.reduce(ByteArray::plus))
        assertTrue("Azure: $azure of 1200 ms", azure >= 1_150)
        val google = heardOf(WavHeader.of(24_000, channels = 1) + ByteArray(48_000 * 12 / 10))
        assertTrue("Google: $google of 1200 ms", google >= 1_150)
    }

    private fun playerPosition(): Long = synchronized(speech.playerLock) { speech.arrivingPlayer?.positionMs() ?: 0 }

    private fun speaking(test: suspend (Deferred<Result<Unit>>) -> Unit) = runBlocking {
        val request = async(Dispatchers.Default) {
            runCatching { speech.speakWithoutHistory("Hello", voice, cacheAudio = false, engine = TtsEngine.ELEVENLABS) }
        }
        test(request)
    }

    @Test
    fun speechPlaysWhileItArrivesAcrossAGapAndToItsEnd() = speaking { request ->
        sendMilliseconds(1_500)
        until("sound before the clip is complete") { playerPosition() > 100 }
        assertFalse(request.isCompleted)

        delay(2_000) // The player runs dry here.
        sendMilliseconds(1_000)
        audio.flushAndClose()
        assertTrue(request.await().isSuccess)
        until("sound after the gap") { playerPosition() > 1_600 }
        var heard = 0L
        until("the end") {
            heard = maxOf(heard, playerPosition())
            !speech.isPlaying()
        }
        assertTrue("Ended after $heard of 2480 ms", heard >= 2_450)
        assertEquals(SpeechPlaybackStatus.IDLE, speech.playbackState().status)
        assertEquals(1, requests)
    }

    @Test
    fun pausedSpeechContinuesWhereItStoppedInsteadOfStartingOver() = speaking { request ->
        sendMilliseconds(4_000)
        until("sound") { playerPosition() > 500 }
        speech.pause()
        val pausedAt = playerPosition()
        audio.flushAndClose()
        assertTrue(request.await().isSuccess)
        delay(300)
        assertTrue(speech.isPaused())

        speech.resume()
        until("sound after resuming") { playerPosition() > pausedAt + 100 }
        assertTrue(speech.isPlaying())
    }

    @Test
    fun speechPausedBeforeItsFirstSoundWaitsForResume() = speaking { request ->
        until("the request") { requests == 1 }
        speech.pause()
        sendMilliseconds(1_000)
        delay(500)
        assertEquals(0L, playerPosition())
        assertTrue(speech.isPaused())

        speech.resume()
        until("sound after resuming") { playerPosition() > 100 }
        audio.flushAndClose()
        assertTrue(request.await().isSuccess)
        assertEquals(1, requests)
    }

    @Test
    fun stopEndsPlaybackAndTheDownloadAtOnce() = speaking { request ->
        sendMilliseconds(1_000)
        until("sound") { playerPosition() > 100 }
        withTimeout(1_000) {
            speech.stop()
            request.join()
        }
        assertTrue(request.isCancelled)
        assertFalse(speech.isPlaying())
    }

    @Test
    fun aClipThatBreaksOffFailsSoTheBackupVoiceCanSpeak() = speaking { request ->
        sendMilliseconds(1_000)
        until("sound") { playerPosition() > 100 }
        audio.cancel(IllegalStateException("connection lost"))
        assertTrue(withTimeout(2_000) { request.await() }.isFailure)
        assertFalse(speech.isPlaying())
        assertEquals(SpeechPlaybackStatus.FAILED, speech.playbackState().status)
    }
}
