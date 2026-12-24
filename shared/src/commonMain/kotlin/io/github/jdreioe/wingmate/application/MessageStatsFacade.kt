package io.github.jdreioe.wingmate.application

import io.github.jdreioe.wingmate.domain.MessageStatsEvent
import io.github.jdreioe.wingmate.domain.MessageStatsReport
import io.github.jdreioe.wingmate.domain.MessageStatsRepository
import io.github.jdreioe.wingmate.domain.MessageStatsSummary
import io.github.jdreioe.wingmate.domain.SaidTextRepository
import io.github.jdreioe.wingmate.domain.withEarlierHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Instant

data class MessageStatsPreferences(val enabled: Boolean, val includeText: Boolean)

/**
 * The Stats page's boundary on both apps. Everything here reads and writes this device only; the
 * single way out is [export], whose result the Communicator saves where they choose. Nothing in
 * this file may be passed to [FeatureUsageReporter].
 */
class MessageStatsFacade(
    private val settings: SettingsUseCase,
    private val repository: MessageStatsRepository,
    private val history: SaidTextRepository,
) {
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun preferences(): MessageStatsPreferences = nativeCall {
        settings.get().let { MessageStatsPreferences(it.messageStatsEnabled, it.messageStatsIncludeText) }
    }

    /** Stops or starts recording. What is already stored stays until [deleteAll]. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun setEnabled(enabled: Boolean) = nativeCall {
        settings.update(settings.get().copy(messageStatsEnabled = enabled))
        Unit
    }

    /** Turning text off also removes the text that was already stored. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun setIncludeText(include: Boolean) = nativeCall {
        settings.update(settings.get().copy(messageStatsIncludeText = include))
        if (!include) repository.removeText()
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun report(dayCount: Int, utcOffsetMillis: Long): MessageStatsReport = nativeCall {
        val events = eventsWithHistory()
        withContext(Dispatchers.Default) { MessageStatsReport.of(events, now(), utcOffsetMillis, dayCount) }
    }

    /** Every event as JSON, described in docs/STATS_EXPORT.md. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun export(includeText: Boolean): String = nativeCall {
        val events = eventsWithHistory().map { if (includeText) it else it.copy(text = null) }
        withContext(Dispatchers.Default) {
            exportJson.encodeToString(
                MessageStatsExport.serializer(),
                MessageStatsExport(
                    exportedAt = Instant.fromEpochMilliseconds(now()).toString(),
                    summary = MessageStatsReport.summarize(events),
                    sessions = MessageStatsReport.sessions(events).map { session ->
                        MessageStatsExportSession(
                            startedAt = Instant.fromEpochMilliseconds(session.startedAt).toString(),
                            endedAt = Instant.fromEpochMilliseconds(session.endedAt).toString(),
                            messages = session.events,
                        )
                    },
                ),
            )
        }
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun deleteAll() = nativeCall { repository.clear() }

    /** Reads History without copying it, so clearing or hiding History also takes it out of Stats. */
    private suspend fun eventsWithHistory(): List<MessageStatsEvent> {
        val current = settings.get()
        val recorded = repository.list()
        if (!current.historyVisible) return recorded
        val said = history.list()
        return withContext(Dispatchers.Default) {
            withEarlierHistory(recorded, said)
                .map { if (it.fromHistory && !current.messageStatsIncludeText) it.copy(text = null) else it }
        }
    }

    private fun now() = Clock.System.now().toEpochMilliseconds()

    private companion object {
        val exportJson = Json {
            prettyPrint = true
            encodeDefaults = true
            explicitNulls = false
        }
    }
}

@Serializable
private data class MessageStatsExport(
    val format: String = "wingmate-stats",
    val version: Int = 1,
    val exportedAt: String,
    val summary: MessageStatsSummary,
    val sessions: List<MessageStatsExportSession>,
)

@Serializable
private data class MessageStatsExportSession(
    val startedAt: String,
    val endedAt: String,
    val messages: List<MessageStatsEvent>,
)
