package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.MessageStatsEvent
import io.github.jdreioe.wingmate.domain.MessageStatsRepository
import io.github.jdreioe.wingmate.domain.PersistenceError
import io.github.jdreioe.wingmate.domain.PersistenceException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.buffer
import okio.use

/**
 * One JSON event per line. Adding an event only appends, so nothing is read or rewritten while the
 * Communicator talks. Events older than [RETENTION_MILLIS] are dropped.
 *
 * [prepareDirectory] creates the private directory, on iOS with its file protection.
 */
class JsonLinesMessageStatsRepository(
    private val fileSystem: FileSystem,
    private val directory: Path,
    private val prepareDirectory: (Path) -> Unit = { fileSystem.createDirectories(it) },
) : MessageStatsRepository {
    private val file = directory / FILE_NAME
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var retentionChecked = false

    override suspend fun add(event: MessageStatsEvent) = locked {
        prepareDirectory(directory)
        if (!retentionChecked) {
            dropExpired(event.endedAt)
            retentionChecked = true
        }
        // The leading newline keeps this event apart from one that a crash cut short.
        fileSystem.appendingSink(file).buffer().use { it.writeUtf8("\n" + encode(event)) }
        Unit
    }

    override suspend fun list(): List<MessageStatsEvent> = locked { read() }

    override suspend fun removeText() = locked {
        if (fileSystem.exists(file)) rewrite(read().map { it.copy(text = null) })
    }

    override suspend fun clear() = locked { fileSystem.delete(file, mustExist = false) }

    /** Reads only the oldest event unless something has to be removed. */
    private fun dropExpired(now: Long) {
        if (!fileSystem.exists(file)) return
        val oldest = fileSystem.read(file) {
            generateSequence { readUtf8Line() }.firstNotNullOfOrNull(::decode)
        } ?: return
        if (now - oldest.endedAt > RETENTION_MILLIS) {
            rewrite(read().filter { now - it.endedAt <= RETENTION_MILLIS })
        }
    }

    private fun read(): List<MessageStatsEvent> {
        if (!fileSystem.exists(file)) return emptyList()
        return fileSystem.read(file) { generateSequence { readUtf8Line() }.mapNotNull(::decode).toList() }
    }

    private fun rewrite(events: List<MessageStatsEvent>) {
        val temporary = directory / "$FILE_NAME.tmp"
        fileSystem.write(temporary) { events.forEach { writeUtf8(encode(it)) } }
        fileSystem.atomicMove(temporary, file)
    }

    private fun encode(event: MessageStatsEvent) = json.encodeToString(MessageStatsEvent.serializer(), event) + "\n"

    /** A damaged line loses one event, never the rest. */
    private fun decode(line: String): MessageStatsEvent? {
        if (line.isBlank()) return null
        return try {
            json.decodeFromString(MessageStatsEvent.serializer(), line)
        } catch (_: SerializationException) {
            null
        }
    }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.Default) {
        mutex.withLock {
            try {
                block()
            } catch (error: IOException) {
                throw PersistenceException(PersistenceError.Io, error)
            }
        }
    }

    private companion object {
        const val FILE_NAME = "message_stats.jsonl"
        const val RETENTION_MILLIS = 365L * 24 * 60 * 60_000
    }
}

/** Used where a platform offers no Stats, so nothing is ever written to disk there. */
class InMemoryMessageStatsRepository : MessageStatsRepository {
    private val mutex = Mutex()
    private var events = emptyList<MessageStatsEvent>()

    override suspend fun add(event: MessageStatsEvent) = mutex.withLock { events = events + event }
    override suspend fun list(): List<MessageStatsEvent> = mutex.withLock { events }
    override suspend fun removeText() = mutex.withLock { events = events.map { it.copy(text = null) } }
    override suspend fun clear() = mutex.withLock { events = emptyList() }
}
