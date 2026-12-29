package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.ElevenLabsSpeechConfig
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.VoiceProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import platform.Foundation.NSDate
import platform.Foundation.NSRunLoop
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate
import kotlin.test.Test
import kotlin.test.assertTrue

class IosSpeechServiceTest {
    private fun until(what: String, condition: () -> Boolean) {
        repeat(100) {
            if (condition()) return
            NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(0.05))
        }
        assertTrue(condition(), "Timed out: $what")
    }

    @Test
    fun stopEndsTheDownloadOfSpeechThatHasNotStarted() {
        var requested = false
        var dropped = false
        val client = HttpClient(MockEngine {
            requested = true
            try {
                awaitCancellation()
            } finally {
                dropped = true
            }
        }) { followRedirects = false }
        val config = InMemoryConfigRepository()
        val speech = IosSpeechService(client, config)
        val voice = Voice(name = "elevenlabs|sample", providerVoiceName = "sample", provider = VoiceProvider.ELEVENLABS)
        val scope = CoroutineScope(Dispatchers.Main)

        scope.launch {
            config.saveElevenLabsSpeechConfig(ElevenLabsSpeechConfig("synthetic-key"))
            runCatching { speech.speakWithoutHistory("Hello", voice, cacheAudio = false, engine = TtsEngine.ELEVENLABS) }
        }
        until("the request") { requested }
        scope.launch { speech.stop() }
        until("the end of the download") { dropped }
        scope.cancel()
        client.close()
    }
}
