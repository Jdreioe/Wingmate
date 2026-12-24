package io.github.jdreioe.wingmate.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MessageStatsTest {
    private val tracker = MessageStatsTracker()
    private var message = Message()

    private fun edit(text: String, at: Long): MessageStatsEvent? = change(Message(text.toParts()), at)
    private fun change(after: Message, at: Long) = tracker.messageChanged(message, after, at).also { message = after }
    private fun speak(at: Long) = tracker.messageSpoken(message, at)
    private fun String.toParts() = if (isEmpty()) emptyList() else listOf(MessagePart(this))

    @Test
    fun timesFromTheFirstInsertionUntilSpokenAndThenRestarts() {
        edit("H", 1_000)
        edit("Hello", 3_000)
        val first = assertNotNull(speak(6_000))
        assertEquals(MessageStatsOutcome.Spoken, first.outcome)
        assertEquals("Hello", first.text)
        assertEquals(5_000, first.composeMillis)

        edit("Hello there", 60_000)
        val second = assertNotNull(speak(62_000))
        assertEquals(2_000, second.composeMillis)
        assertEquals(2, second.words)
        assertEquals(1, second.addedWords)
    }

    @Test
    fun aMessageEmptiedWithoutSpeakingIsDeletedWithItsLongestText() {
        edit("Go home", 0)
        edit("Go", 1_000)
        val event = assertNotNull(edit("", 2_000))
        assertEquals(MessageStatsOutcome.Deleted, event.outcome)
        assertEquals("Go home", event.text)
        assertEquals(7, event.removedCharacters)
    }

    @Test
    fun clearingUpASpokenMessageIsNotADeletion() {
        edit("Hello", 0)
        speak(1_000)
        assertNull(edit("Hel", 2_000))
        assertNull(edit("", 3_000))
        edit("Again", 4_000)
        assertEquals(1_000, speak(5_000)?.composeMillis)
    }

    @Test
    fun speakingTheSameTextAgainIsARepeat() {
        edit("Hello", 0)
        assertFalse(speak(1_000)!!.repeated)
        val repeat = speak(2_000)!!
        assertTrue(repeat.repeated)
        assertNull(repeat.composeMillis)
    }

    @Test
    fun aRestoredMessageIsSpokenWithoutTimingAndNeverDeleted() {
        message = Message(listOf(MessagePart("From yesterday")))
        assertNull(edit("", 1_000))
        message = Message(listOf(MessagePart("From yesterday")))
        val event = speak(2_000)!!
        assertFalse(event.repeated)
        assertNull(event.composeMillis)
    }

    @Test
    fun aStrayCharacterIsNotADeletion() {
        edit("h", 0)
        assertNull(edit("", 100))
    }

    @Test
    fun buttonsSpokenAsTheyAreSelectedMakeASpokenMessage() {
        val button = MessagePart("I want", source = MessagePartSource.ScreenButton("s", "p", "b"))
        // Speech and insertion arrive in either order.
        tracker.partSpoken(1_000)
        change(Message(listOf(button)), 1_010)
        val event = assertNotNull(change(Message(), 9_000))
        assertEquals(MessageStatsOutcome.SpokenInParts, event.outcome)
        assertEquals(1, event.buttonParts)

        change(Message(listOf(button)), 20_000)
        tracker.partSpoken(20_010)
        assertEquals(MessageStatsOutcome.SpokenInParts, change(Message(), 29_000)?.outcome)
    }

    @Test
    fun aPhraseSpokenOnItsOwnDoesNotMakeADeletedMessageSpoken() {
        edit("Never mind", 0)
        tracker.partSpoken(10_000)
        assertEquals(MessageStatsOutcome.Deleted, edit("", 20_000)?.outcome)
    }

    @Test
    fun timeSpentHeldIsLeftOut() {
        edit("First", 0)
        tracker.heldMessageSwapped(1_000)
        message = Message()
        edit("Urgent", 2_000)
        assertEquals(1_000, speak(3_000)?.composeMillis)
        tracker.heldMessageSwapped(101_000)
        message = Message(listOf(MessagePart("First")))
        val event = speak(103_000)!!
        assertEquals(3_000, event.composeMillis)
        assertEquals(3_000, event.activeMillis)
    }

    @Test
    fun longPausesAreCappedInActiveTime() {
        edit("One", 0)
        edit("One two", 600_000)
        val event = speak(601_000)!!
        assertEquals(601_000, event.composeMillis)
        assertEquals(MessageStatsTracker.MAX_PAUSE_MILLIS + 1_000, event.activeMillis)
    }

    private fun spoken(at: Long, compose: Long = 1_000, words: Int = 1) = MessageStatsEvent(
        MessageStatsOutcome.Spoken, at, at - compose, compose, compose, words = words, addedWords = words,
    )

    @Test
    fun reportGroupsByLocalDayAndLeavesRepeatsOutOfRates() {
        val day = 86_400_000L
        val events = listOf(
            spoken(day * 8, words = 9),
            spoken(day * 10 - 1_800_000, compose = 60_000, words = 10),
            spoken(day * 10 + 1, compose = 20_000, words = 2),
            MessageStatsEvent(MessageStatsOutcome.Spoken, day * 10 + 2, repeated = true, words = 2),
            MessageStatsEvent(MessageStatsOutcome.Deleted, day * 10 + 3, day * 10, 3),
        )
        // One hour ahead of UTC, so 23:30 UTC belongs to the next day.
        val report = MessageStatsReport.of(events, now = day * 10 + 5_000, utcOffsetMillis = 3_600_000, dayCount = 2)

        assertEquals(listOf(9L, 10L), report.days.map { it.epochDay })
        assertEquals(listOf(0, 2), report.days.map { it.summary.spoken })
        assertEquals(1, report.summary.repeated)
        assertEquals(33, report.summary.deletedPercent)
        assertEquals(40_000, report.summary.medianComposeMillis)
        assertEquals(9.0, report.summary.wordsPerMinute)
        assertNull(report.days.first().summary.deletedPercent)
    }

    @Test
    fun historyFillsInTheTimeBeforeRecordingWithoutTouchingRates() {
        val recorded = listOf(
            spoken(100_000, compose = 10_000, words = 2),
            MessageStatsEvent(MessageStatsOutcome.Deleted, 120_000, 110_000, 10_000),
        )
        val history = listOf(
            SaidText(date = 103_000, saidText = "Also recorded"),
            SaidText(date = 50_000, saidText = "I am home"),
            SaidText(date = 52_000, saidText = "I am home"),
            SaidText(createdAt = 40_000, saidText = "Hello"),
            SaidText(date = 45_000, saidText = "Hidden", visibleInHistory = false),
            SaidText(date = 46_000, saidText = " "),
            SaidText(saidText = "No date"),
        )
        val events = withEarlierHistory(recorded, history)
        assertEquals(listOf<Long>(40_000, 50_000, 52_000, 100_000, 120_000), events.map { it.endedAt })

        val summary = MessageStatsReport.summarize(events)
        assertEquals(3, summary.spoken)
        assertEquals(2, summary.spokenFromHistory)
        assertEquals(1, summary.repeated)
        assertEquals(50, summary.deletedPercent)
        assertEquals(10_000, summary.medianComposeMillis)
        assertEquals(12.0, summary.wordsPerMinute)
        assertEquals(2.0, summary.averageWords)
        assertNull(MessageStatsReport.summarize(withEarlierHistory(emptyList(), history)).deletedPercent)
    }

    @Test
    fun sessionsEndAfterHalfAnHourWithoutMessages() {
        val gap = MessageStatsReport.SESSION_GAP_MILLIS
        val events = listOf(spoken(10_000), spoken(20_000), spoken(20_000 + gap + 1_000))
        val report = MessageStatsReport.of(events, now = gap * 2, utcOffsetMillis = 0, dayCount = 7)
        assertEquals(listOf(1, 2), report.sessions.map { it.events.size })
        assertEquals(9_000, report.sessions.last().startedAt)
    }
}
