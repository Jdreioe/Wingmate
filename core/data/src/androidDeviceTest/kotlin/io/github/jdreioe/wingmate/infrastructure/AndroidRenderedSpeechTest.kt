package io.github.jdreioe.wingmate.infrastructure

import android.content.Context
import android.media.AudioDeviceInfo
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import io.github.jdreioe.wingmate.domain.AudioOutputRoute
import io.github.jdreioe.wingmate.domain.AudioRouteDecision
import io.github.jdreioe.wingmate.domain.SpeechPlaybackStatus
import io.github.jdreioe.wingmate.domain.SpeechSegment
import io.github.jdreioe.wingmate.domain.TtsEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.io.File

/** Control when synthesis completes, then play silence through Android's real MediaPlayer. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 28)
class AndroidRenderedSpeechTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val speech = AndroidSpeechService(context, NoGoogleApiRequestHeaders)
    private val renders = Channel<CompletableDeferred<Boolean>>(Channel.UNLIMITED)
    private val starts = Channel<File>(Channel.UNLIMITED)
    private var inCall = false
    private val sink = object : CallAudioSink {
        override val isLikelyActive get() = inCall
        override fun isActive() = inCall
        override fun onPlaybackStarted(file: File) { starts.trySend(file) }
        override fun onPlaybackStopped() = Unit
    }

    @Before
    fun configure() {
        startKoin { modules(module { single<CallAudioSink> { sink } }) }
        speech.tts = object : TextToSpeech(context, {}) {
            override fun synthesizeToFile(text: CharSequence, params: Bundle, file: File, id: String): Int {
                // One second of silent MP3 frames, as in AndroidSpeechStreamingTest.
                val frame = byteArrayOf(-1, -5, -112, -60) + ByteArray(413)
                file.outputStream().use { out -> repeat(40) { out.write(frame) } }
                renders.trySend(speech.pendingCallSyntheses.getValue(id))
                return SUCCESS
            }
        }
        speech.ttsInitialization = CompletableDeferred(true)
    }

    @After
    fun cleanUp() {
        runBlocking { speech.stop() }
        speech.tts?.shutdown()
        speech.client.close()
        stopKoin()
    }

    private fun CoroutineScope.speak(vararg segments: SpeechSegment) = async {
        val route = if (inCall) AudioRouteDecision.SystemDefault else AudioRouteDecision(AudioOutputRoute.Speaker)
        speech.speakSegmentsWithoutHistory(segments.toList(), null, null, null, false, TtsEngine.SYSTEM, route)
    }

    @Test
    fun consecutiveMessagesRequestAudioFocusSeparately() = runBlocking {
        withTimeout(10_000) {
            val first = speak(SpeechSegment("one"))
            renders.receive().complete(true)
            starts.receive()
            val firstFocus = speech.audioFocusRequest
            assertNotNull(firstFocus)
            first.await()

            val second = speak(SpeechSegment("two"))
            renders.receive().complete(true)
            starts.receive()
            assertNotNull(speech.audioFocusRequest)
            assertNotSame(firstFocus, speech.audioFocusRequest)
            second.await()
        }
    }

    @Test
    fun pauseDuringSynthesisHoldsTheRenderedFileUntilResume() = runBlocking {
        withTimeout(10_000) {
            val request = speak(SpeechSegment("one"))
            val render = renders.receive()
            speech.pause()
            render.complete(true)
            delay(300)
            assertTrue(speech.isPaused())
            assertTrue(starts.tryReceive().isFailure)
            speech.resume()
            starts.receive()
            val output = synchronized(speech.playerLock) { speech.mediaPlayer?.preferredDevice }
            assertEquals(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, output?.type)
            request.await()
            assertEquals(SpeechPlaybackStatus.IDLE, speech.playbackState().status)
        }
    }

    @Test
    fun pauseDuringBreakKeepsTheNextSegmentWaiting() = runBlocking {
        withTimeout(10_000) {
            val request = speak(SpeechSegment("one", pauseDurationMs = 800), SpeechSegment("two"))
            renders.receive().complete(true)
            val first = starts.receive()
            while (first.exists()) delay(10)
            assertTrue(speech.isPlaying())
            speech.pause()
            delay(1_000)
            assertTrue(speech.isPaused())
            assertTrue(renders.tryReceive().isFailure)
            speech.resume()
            renders.receive().complete(true)
            request.await()
        }
    }

    @Test
    fun resumingACallReplaysTheSameFileAndCompletesTheOriginalRequest() = runBlocking {
        withTimeout(10_000) {
            inCall = true
            val request = speak(SpeechSegment("one"))
            renders.receive().complete(true)
            val first = starts.receive()
            speech.pause()
            speech.resume()
            assertEquals(first, starts.receive())
            request.await()
            assertFalse(first.exists())
            assertEquals(SpeechPlaybackStatus.IDLE, speech.playbackState().status)
        }
    }
}
