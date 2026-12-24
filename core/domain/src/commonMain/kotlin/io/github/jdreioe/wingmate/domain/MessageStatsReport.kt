package io.github.jdreioe.wingmate.domain

import kotlinx.serialization.Serializable

/** What the Stats page shows for a period. Every rate leaves out repeated Messages. */
@Serializable
data class MessageStatsSummary(
    /** Spoken Messages, including those spoken Button by Button. */
    val spoken: Int = 0,
    /** The part of [spoken] known only from History, which has no composing times or deletions. */
    val spokenFromHistory: Int = 0,
    /** Emptied without being spoken. */
    val deleted: Int = 0,
    /** Times an unchanged Message was spoken again. */
    val repeated: Int = 0,
    /** Deleted as a share of all recorded Messages, 0-100. Null when none were recorded. */
    val deletedPercent: Int? = null,
    val medianComposeMillis: Long? = null,
    val wordsPerMinute: Double? = null,
    val averageWords: Double? = null,
) {
    /** Null when every Message is from History, where a deletion would not show. */
    val recordedDeletions: Int? get() = deleted.takeUnless { deletedPercent == null && spokenFromHistory > 0 }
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

        fun summarize(events: List<MessageStatsEvent>): MessageStatsSummary {
            val (repeats, messages) = events.partition { it.repeated }
            val (deleted, spoken) = messages.partition { it.outcome == MessageStatsOutcome.Deleted }
            val recorded = messages.count { !it.fromHistory }
            val activeMinutes = spoken.sumOf { it.activeMillis ?: 0 } / 60_000.0
            return MessageStatsSummary(
                spoken = spoken.size,
                spokenFromHistory = messages.size - recorded,
                deleted = deleted.size,
                repeated = repeats.size,
                deletedPercent = if (recorded == 0) null else (deleted.size * 100.0 / recorded).roundToNearest(),
                medianComposeMillis = spoken.mapNotNull { it.composeMillis }.median(),
                wordsPerMinute = if (activeMinutes > 0) spoken.sumOf { it.addedWords } / activeMinutes else null,
                averageWords = if (spoken.isEmpty()) null else spoken.sumOf { it.words }.toDouble() / spoken.size,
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
