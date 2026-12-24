package io.github.jdreioe.wingmate.domain

/**
 * [recorded] preceded by the Messages History knows from before Stats were first recorded, so the
 * graphs reach further back. History only holds what was spoken and when: these events have no
 * composing time, and nothing is known about Messages deleted back then.
 *
 * Entries from after recording began are left out, because the same Messages are in [recorded].
 */
fun withEarlierHistory(recorded: List<MessageStatsEvent>, history: List<SaidText>): List<MessageStatsEvent> {
    val recordingBegan = recorded.minOfOrNull { it.startedAt ?: it.endedAt } ?: Long.MAX_VALUE
    var previous: MessageStatsEvent? = null
    val earlier = history
        .filter { it.visibleInHistory && !it.saidText.isNullOrBlank() && it.spokenAt in 1 until recordingBegan }
        .sortedBy { it.spokenAt }
        .map { item ->
            val text = item.saidText.orEmpty()
            val before = previous
            MessageStatsEvent(
                outcome = MessageStatsOutcome.Spoken,
                endedAt = item.spokenAt,
                text = text,
                characters = text.length,
                words = text.wordCount(),
                repeated = before != null && before.text == text &&
                    item.spokenAt - before.endedAt < MessageStatsReport.SESSION_GAP_MILLIS,
                language = item.primaryLanguage,
                fromHistory = true,
            ).also { previous = it }
        }
    return earlier + recorded
}

private val SaidText.spokenAt: Long get() = date?.takeIf { it > 0 } ?: createdAt ?: 0
