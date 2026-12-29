package io.github.jdreioe.wingmate.infrastructure

import platform.Foundation.NSDate
import platform.Foundation.NSRunLoop
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Runs Apple's real decoder and audio engine, so it needs a booted simulator. The audio is silent. */
class IosArrivingSpeechPlayerTest {
    private val events = mutableListOf<String>()
    private val player = IosArrivingSpeechPlayer(
        volume = 1f,
        onStarted = { events += "started" },
        onEnded = { events += "ended" },
        onInterrupted = { events += "interrupted" },
        onBroken = { events += "broken" },
    )

    /** One 26 ms MP3 frame of silence: 128 kbit/s, 44.1 kHz, mono. */
    private val frame = byteArrayOf(-1, 0xFB.toByte(), 0x90.toByte(), 0xC4.toByte()) + ByteArray(413)
    private fun appendMilliseconds(duration: Int) = repeat(duration / 26) { player.append(frame) }

    private fun runMainLoop(seconds: Double) =
        NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(seconds))

    private fun awaitEvents(count: Int) {
        repeat(100) { if (events.size < count) runMainLoop(0.05) }
    }

    @Test
    fun speechStartsBeforeItIsCompleteAndEndsAfterAllOfItWasHeard() {
        appendMilliseconds(500)
        assertEquals(listOf("started"), events.toList())
        runMainLoop(1.0) // Runs dry, which must not count as the end.
        assertEquals(listOf("started"), events.toList())

        appendMilliseconds(500)
        player.complete()
        assertEquals(listOf("started"), events.toList())
        awaitEvents(2)
        assertEquals(listOf("started", "ended"), events.toList())
    }

    @Test
    fun pausedSpeechDoesNotEndUntilItWasResumed() {
        appendMilliseconds(300)
        player.pause()
        player.complete()
        runMainLoop(1.0)
        assertEquals(listOf("started"), events.toList())
        player.resume()
        awaitEvents(2)
        assertEquals(listOf("started", "ended"), events.toList())
    }

    @Test
    fun stoppedSpeechReportsNothingMore() {
        appendMilliseconds(300)
        player.stop()
        appendMilliseconds(300)
        player.complete()
        runMainLoop(0.5)
        assertEquals(listOf("started"), events.toList())
    }

    @Test
    fun audioThatCannotBeDecodedIsHandedBack() {
        player.append(ByteArray(2_000))
        player.complete()
        assertTrue(events.toList() == listOf("broken"), "was $events")
    }
}
