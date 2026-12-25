package io.github.jdreioe.wingmate.application

import io.github.jdreioe.wingmate.domain.Message
import io.github.jdreioe.wingmate.domain.MessageChangeOrigin
import io.github.jdreioe.wingmate.domain.MessageStatsEvent
import io.github.jdreioe.wingmate.domain.MessageStatsRepository
import io.github.jdreioe.wingmate.domain.MessageStatsTracker
import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.loggingClassName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * Feeds the active Message to a [MessageStatsTracker] away from the caller and stores each ended
 * Message once. While Stats is off, nothing is tracked and storage is never touched.
 */
internal class MessageStatsRecorder(
    private val repository: MessageStatsRepository,
    private val currentSettings: () -> Settings,
    scope: CoroutineScope,
) {
    private val steps = Channel<MessageStatsTracker.() -> MessageStatsEvent?>(Channel.UNLIMITED)
    private var tracking = false

    init {
        scope.launch {
            val tracker = MessageStatsTracker()
            for (step in steps) tracker.step()?.let { store(it) }
        }
    }

    fun messageChanged(before: Message, after: Message, origin: MessageChangeOrigin) =
        track { now -> messageChanged(before, after, now, origin) }
    fun messageSpoken(message: Message) = track { now -> messageSpoken(message, now) }
    fun partSpoken() = track { now -> partSpoken(now); null }
    fun heldMessageSwapped() = track { now -> heldMessageSwapped(now); null }

    fun reset() {
        tracking = false
        steps.trySend { reset(); null }
    }

    private fun track(step: MessageStatsTracker.(Long) -> MessageStatsEvent?) {
        if (!currentSettings().messageStatsEnabled) {
            if (tracking) reset()
            return
        }
        tracking = true
        val now = Clock.System.now().toEpochMilliseconds()
        steps.trySend { step(now) }
    }

    private suspend fun store(event: MessageStatsEvent) {
        // Read again here, so turning Stats or its text off also covers a Message in progress.
        val settings = currentSettings()
        if (!settings.messageStatsEnabled) return
        try {
            repository.add(
                event.copy(
                    text = event.text.takeIf { settings.messageStatsIncludeText },
                    language = settings.primaryLanguage,
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            OperationalLogger.warn("message_stats.write", "failed", exceptionClass = failure.loggingClassName())
        }
    }
}
