package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.AacLogger
import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.SettingsRepository
import io.github.jdreioe.wingmate.domain.UsageLogWrite
import io.github.jdreioe.wingmate.domain.loggingClassName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use

@Serializable
private data class OblEvent(
    val timestamp: String,
    val event: String,
    val label: String? = null,
    val board_id: String? = null,
    val phrase_id: String? = null,
    val button_id: String? = null,
    val sentence: String? = null
)

/** Appends usage events to `usage_log.obl` in [logDir]; without a directory nothing is recorded. */
class RealAacLogger(
    private val fileSystem: FileSystem,
    private val logDir: String?,
    private val settingsRepository: SettingsRepository
) : AacLogger {
    private val scope = CoroutineScope(Dispatchers.Default)
    // Serializes appends, counts and deletion so a clear never interleaves with a write.
    private val mutex = Mutex()
    private val logFile get() = logDir?.toPath()?.resolve(FILE_NAME)

    override fun logButtonClick(label: String, boardId: String?, phraseId: String?) {
        scope.launch { recordButtonClick(label, boardId, phraseId) }
    }

    override fun logSentenceSpeak(sentence: String) {
        scope.launch { recordSentenceSpeak(sentence) }
    }

    override suspend fun recordButtonClick(label: String, boardId: String?, phraseId: String?, buttonId: String?) =
        record {
            OblEvent(
                timestamp = currentTimestamp(),
                event = "button_click",
                label = label,
                board_id = boardId,
                phrase_id = phraseId,
                button_id = buttonId,
            )
        }

    override suspend fun recordSentenceSpeak(sentence: String) =
        record { OblEvent(timestamp = currentTimestamp(), event = "sentence_speak", sentence = sentence) }

    override suspend fun eventCount(): Int = mutex.withLock {
        val path = logFile ?: return 0
        if (!fileSystem.exists(path)) return 0
        fileSystem.read(path) {
            var count = 0
            while (true) {
                val line = readUtf8Line() ?: break
                if (line.isNotBlank()) count++
            }
            count
        }
    }

    override suspend fun clear() = mutex.withLock {
        logFile?.let { fileSystem.delete(it, mustExist = false) }
        Unit
    }

    private suspend fun record(event: () -> OblEvent): UsageLogWrite = mutex.withLock {
        val dir = logDir ?: return UsageLogWrite.Disabled
        try {
            if (!settingsRepository.get().usageLoggingEnabled) return UsageLogWrite.Disabled
            val path = dir.toPath()
            fileSystem.createDirectories(path)
            fileSystem.appendingSink(path / FILE_NAME).buffer().use { sink ->
                sink.writeUtf8(Json.encodeToString(event()) + "\n")
            }
            UsageLogWrite.Recorded
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            OperationalLogger.warn(
                operation = "usage_log.write",
                outcome = "failed",
                exceptionClass = e.loggingClassName(),
            )
            UsageLogWrite.Failed
        }
    }

    private fun currentTimestamp(): String {
        return Clock.System.now().toString()
    }

    private companion object {
        const val FILE_NAME = "usage_log.obl"
    }
}
