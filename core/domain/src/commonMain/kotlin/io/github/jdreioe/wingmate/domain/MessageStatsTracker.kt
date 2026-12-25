package io.github.jdreioe.wingmate.domain

/**
 * Turns changes to the active Message into one [MessageStatsEvent] per ended Message.
 *
 * It only keeps counters in memory, so typing costs no storage access. Timing starts at the first
 * insertion and restarts once the Message is spoken or emptied. Removing text never starts a new
 * Message: clearing up after speaking is not the same as giving up on saying something.
 *
 * Not thread-safe; feed it from one coroutine.
 */
class MessageStatsTracker {
    private var active = Composition()
    private var held = Composition()
    private var lastLoosePartSpokenAt: Long? = null

    fun messageChanged(before: Message, after: Message, now: Long): MessageStatsEvent? {
        val oldText = before.displayText
        val newText = after.displayText
        if (oldText == newText) return null

        val kept = keptCharacters(oldText, newText)
        val removed = oldText.length - kept
        val inserted = newText.length - kept

        val composition = active
        if (composition.startedAt == null) {
            if (inserted > 0) {
                composition.start(oldText, now)
            } else {
                if (newText.isEmpty()) active = Composition()
                return null
            }
        }
        composition.edited(inserted, removed, now)
        if (inserted > 0 && lastLoosePartSpokenAt.isRecentAt(now)) {
            composition.spokenParts++
            lastLoosePartSpokenAt = null
        }
        if (newText.length >= composition.longest.displayText.length) composition.longest = after
        if (newText.isNotEmpty()) return null

        active = Composition()
        // One stray character is a slip, not something the Communicator decided against saying.
        val longest = composition.longest.displayText
        if (longest.trim().length < 2) return null
        // Most of it was already said, so this is clearing up after a small addition.
        if (keptCharacters(composition.lastSpokenText.orEmpty(), longest) * 2 > longest.length) return null
        return composition.event(
            outcome = if (composition.spokenParts > 0) MessageStatsOutcome.SpokenInParts else MessageStatsOutcome.Deleted,
            message = composition.longest,
            now = now,
        )
    }

    fun messageSpoken(message: Message, now: Long): MessageStatsEvent? {
        if (message.spokenText.isBlank() && message.parts.none { it.recordingPath != null }) return null
        val composition = active
        val event = composition.event(MessageStatsOutcome.Spoken, message, now).copy(
            repeated = composition.startedAt == null && composition.lastSpokenText == message.displayText,
        )
        active = Composition(lastSpokenText = message.displayText)
        return event
    }

    /** A single part was spoken; it belongs to the Message when it was selected at the same moment. */
    fun partSpoken(now: Long) {
        val composition = active
        if (composition.startedAt != null && composition.lastInsertAt.isRecentAt(now)) {
            composition.spokenParts++
        } else {
            lastLoosePartSpokenAt = now
        }
    }

    fun heldMessageSwapped(now: Long) {
        val outgoing = active.also { it.heldSince = now }
        active = held.also { it.resume(now) }
        held = outgoing
    }

    fun reset() {
        active = Composition()
        held = Composition()
        lastLoosePartSpokenAt = null
    }

    /** How much of [before] is still at the start and end of [after]. */
    private fun keptCharacters(before: String, after: String): Int {
        val prefix = before.commonPrefixWith(after).length
        return prefix + before.drop(prefix).commonSuffixWith(after.drop(prefix)).length
    }

    private fun Long?.isRecentAt(now: Long) = this != null && now - this <= SAME_SELECTION_MILLIS

    private class Composition(val lastSpokenText: String? = null) {
        var startedAt: Long? = null
        var lastInsertAt: Long? = null
        var longest = Message()
        var spokenParts = 0
        var heldSince: Long? = null
        private var lastEditAt = 0L
        private var heldMillis = 0L
        private var activeMillis = 0L
        private var wordsAtStart = 0
        private var inserted = 0
        private var removed = 0
        private var edits = 0

        fun start(existingText: String, now: Long) {
            startedAt = now
            lastEditAt = now
            // It may have been held while empty, before there was anything to time.
            heldMillis = 0
            wordsAtStart = existingText.wordCount()
        }

        fun edited(insertedCharacters: Int, removedCharacters: Int, now: Long) {
            activeMillis += pauseUntil(now)
            lastEditAt = now
            if (insertedCharacters > 0) lastInsertAt = now
            inserted += insertedCharacters
            removed += removedCharacters
            edits++
        }

        fun resume(now: Long) {
            heldSince?.let {
                val away = (now - it).coerceAtLeast(0)
                heldMillis += away
                lastEditAt += away
            }
            heldSince = null
        }

        fun event(outcome: MessageStatsOutcome, message: Message, now: Long): MessageStatsEvent {
            val started = startedAt
            val text = message.displayText
            val words = text.wordCount()
            return MessageStatsEvent(
                outcome = outcome,
                endedAt = now,
                startedAt = started,
                composeMillis = started?.let { (now - it - heldMillis).coerceAtLeast(0) },
                activeMillis = started?.let { activeMillis + pauseUntil(now) },
                typingMillis = started?.let { activeMillis },
                finishedMillis = started?.let { (now - lastEditAt).coerceAtLeast(0) },
                text = text,
                characters = text.length,
                words = words,
                addedWords = if (started == null) 0 else (words - wordsAtStart).coerceAtLeast(0),
                insertedCharacters = inserted,
                removedCharacters = removed,
                edits = edits,
                typedParts = message.parts.count { it.source is MessagePartSource.Typed && it.displayText.isNotBlank() },
                phraseParts = message.parts.count { it.source is MessagePartSource.Phrase },
                buttonParts = message.parts.count { it.source is MessagePartSource.ScreenButton },
            )
        }

        private fun pauseUntil(now: Long) = (now - lastEditAt).coerceIn(0, MAX_PAUSE_MILLIS)
    }

    companion object {
        /** Long enough for slow scanning or dwell selection, short enough to leave out a break. */
        const val MAX_PAUSE_MILLIS = 60_000L

        /** A Button's speech and its addition to the Message arrive together, in either order. */
        private const val SAME_SELECTION_MILLIS = 1_500L
    }
}

internal fun String.wordCount(): Int = split(' ', '\n', '\t').count { it.isNotBlank() }
