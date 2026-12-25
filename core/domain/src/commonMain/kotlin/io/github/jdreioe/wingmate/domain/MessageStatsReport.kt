package io.github.jdreioe.wingmate.domain

import kotlinx.serialization.Serializable

/** What the Stats page shows for a period. Every rate leaves out repeated Messages. */
@Serializable
data class MessageStatsSummary(
    /** Spoken Messages, including those spoken Button by Button. */
    val spoken: Int = 0,
    /** The part of [spoken] known only from History, which has no composing times or deletions. */
    val spokenFromHistory: Int = 0,
    /** Emptied without being spoken, except for [restarted]. */
    val deleted: Int = 0,
    /** Emptied without being spoken, with a new Message begun right after. */
    val restarted: Int = 0,
    /** Times an unchanged Message was spoken again. */
    val repeated: Int = 0,
    /** Share of the composed words that were emptied unspoken, 0-100. Null when none were recorded. */
    val deletedWordsPercent: Int? = null,
    val medianComposeMillis: Long? = null,
    /** From the last change until the whole Message was spoken. */
    val medianFinishedMillis: Long? = null,
    /** From the first to the last change of each spoken Message, so waiting to speak does not count. */
    val wordsPerMinute: Double? = null,
    /** Of recorded spoken Messages. */
    val averageWords: Double? = null,
) {
    /** Null when every Message is from History, where a deletion would not show. */
    val recordedDeletions: Int? get() = deleted.takeUnless { onlyFromHistory }

    /** Null in the same case as [recordedDeletions]. */
    val recordedRestarts: Int? get() = restarted.takeUnless { onlyFromHistory }

    private val onlyFromHistory get() = spokenFromHistory > 0 && spokenFromHistory == spoken + deleted + restarted
}

data class MessageStatsDay(
    /** Days since 1970-01-01 in the Communicator's local calendar. */
    val epochDay: Long,
    val summary: MessageStatsSummary,
)

/** Messages with less than [MessageStatsReport.SESSION_GAP_MILLIS] between them, oldest first. */
data class MessageStatsSession(
    val startedAt: Long,
    val endedAt: Long,
    val events: List<MessageStatsEvent>,
)

data class MessageStatsReport(
    val summary: MessageStatsSummary,
    /** One entry for each day of the period, including days without Messages, oldest first. */
    val days: List<MessageStatsDay>,
    /** Newest first. */
    val sessions: List<MessageStatsSession>,
) {
    companion object {
        const val SESSION_GAP_MILLIS = 30 * 60_000L
        /** A new Message begun this soon after emptying one is a fresh start, not giving up. */
        const val RESTART_MILLIS = 5_000L
        private const val DAY_MILLIS = 24 * 60 * 60_000L

        /** The last [dayCount] local days up to and including [now]. */
        fun of(events: List<MessageStatsEvent>, now: Long, utcOffsetMillis: Long, dayCount: Int): MessageStatsReport {
            fun dayOf(time: Long) = (time + utcOffsetMillis).floorDiv(DAY_MILLIS)
            val lastDay = dayOf(now)
            val firstDay = lastDay - dayCount + 1
            val inPeriod = events.filter { dayOf(it.endedAt) in firstDay..lastDay }.sortedBy { it.endedAt }
            val byDay = inPeriod.groupBy { dayOf(it.endedAt) }
            return MessageStatsReport(
                summary = summarize(inPeriod),
                days = (firstDay..lastDay).map { MessageStatsDay(it, summarize(byDay[it].orEmpty())) },
                sessions = sessions(inPeriod).asReversed(),
            )
        }

        /** [events] oldest first. */
        fun summarize(events: List<MessageStatsEvent>): MessageStatsSummary {
            val (repeats, messages) = events.partition { it.repeated }
            val (emptied, spoken) = messages.partition { it.outcome == MessageStatsOutcome.Deleted }
            val restarted = messages.zipWithNext().count { (message, next) ->
                message.outcome == MessageStatsOutcome.Deleted &&
                    next.startedAt != null && next.startedAt - message.endedAt in 0..RESTART_MILLIS
            }
            val recordedSpoken = spoken.filter { !it.fromHistory }
            val spokenWords = spoken.sumOf { it.addedWords }
            val emptiedWords = emptied.sumOf { it.addedWords }
            val composedWords = spokenWords + emptiedWords
            // A Message made by a single change, such as one Phrase, has no typing time to measure.
            val typed = spoken.filter { (it.typingMillis ?: 0) > 0 }
            val typingMinutes = typed.sumOf { it.typingMillis ?: 0 } / 60_000.0
            return MessageStatsSummary(
                spoken = spoken.size,
                spokenFromHistory = spoken.size - recordedSpoken.size,
                deleted = emptied.size - restarted,
                restarted = restarted,
                repeated = repeats.size,
                deletedWordsPercent = if (composedWords == 0) null else (emptiedWords * 100.0 / composedWords).roundToNearest(),
                medianComposeMillis = spoken.mapNotNull { it.composeMillis }.median(),
                medianFinishedMillis = spoken.filter { it.outcome == MessageStatsOutcome.Spoken }
                    .mapNotNull { it.finishedMillis }.median(),
                wordsPerMinute = if (typed.isEmpty()) null else typed.sumOf { it.addedWords } / typingMinutes,
                averageWords = if (recordedSpoken.isEmpty()) null else recordedSpoken.sumOf { it.words }.toDouble() / recordedSpoken.size,
            )
        }

        /** Oldest first. */
        fun sessions(events: List<MessageStatsEvent>): List<MessageStatsSession> {
            val groups = mutableListOf<MutableList<MessageStatsEvent>>()
            for (event in events.sortedBy { it.endedAt }) {
                val previous = groups.lastOrNull()?.last()
                val begins = event.startedAt ?: event.endedAt
                if (previous != null && begins - previous.endedAt < SESSION_GAP_MILLIS) {
                    groups.last() += event
                } else {
                    groups += mutableListOf(event)
                }
            }
            return groups.map { group ->
                MessageStatsSession(
                    startedAt = group.first().let { it.startedAt ?: it.endedAt },
                    endedAt = group.last().endedAt,
                    events = group,
                )
            }
        }

        private fun Double.roundToNearest(): Int = (this + 0.5).toInt()

        private fun List<Long>.median(): Long? {
            if (isEmpty()) return null
            val sorted = sorted()
            val middle = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2
        }
    }
}
