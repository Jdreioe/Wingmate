package io.github.jdreioe.wingmate.linux

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import kotlin.time.Clock

/** How much generated cloud speech Wingmate keeps for offline replay and to avoid repeat provider requests. */
@Serializable
enum class SpeechCacheLimit(val maxBytes: Long) {
    /** New speech is generated for every request and deleted after playback. Existing files stay until cleared. */
    @SerialName("off") Off(0L),
    @SerialName("100mb") Mb100(100L * MIB),
    @SerialName("500mb") Mb500(500L * MIB),
    @SerialName("1gb") Gb1(1024L * MIB),
}

private const val MIB = 1024L * 1024L

@Serializable
data class LinuxSpeechCacheDto(
    val usedBytes: Long,
    val fileCount: Int,
    val limit: SpeechCacheLimit,
)

/** Outcome of Clear speech cache. [remaining] is measured after deletion, so it is accurate even when some files stay. */
@Serializable
data class LinuxSpeechCacheClearDto(
    val removedFiles: Int,
    val freedBytes: Long,
    val inUseFiles: Int,
    val failedFiles: Int,
    val remaining: LinuxSpeechCacheDto,
)

/**
 * Owns the generated-speech directory: lookup, storage under the chosen [SpeechCacheLimit], and safe clearing.
 *
 * Only files Wingmate generated live here. Personal recordings, symbols and History text are stored elsewhere,
 * so nothing this class does can touch them. History entries may still point at files removed here; replay
 * then regenerates or falls back to system speech.
 *
 * Files handed to the player stay protected while [isPlaybackActive], because the player opens them later.
 */
internal class LinuxSpeechCache(
    private val dir: Path,
    private val fileSystem: FileSystem,
    private val limit: () -> SpeechCacheLimit,
    private val isPlaybackActive: () -> Boolean,
) {
    private val mutex = Mutex()
    private val queued = ArrayDeque<Path>()

    /** True when newly generated speech should be kept for replay. */
    fun keepsNewSpeech(): Boolean = limit() != SpeechCacheLimit.Off

    fun pathFor(provider: String, identity: String, ext: String): Path {
        val hash = "$provider|$identity".encodeUtf8().sha256().hex().take(24)
        return dir / "$provider-$hash.$ext"
    }

    fun ephemeralPathFor(provider: String, ext: String, requestId: Long): Path =
        dir / "$EPHEMERAL_PREFIX$provider-${Clock.System.now().toEpochMilliseconds()}-$requestId.$ext"

    /** Forgets files from finished playback. Call before each new speech request. */
    suspend fun beginRequest() = mutex.withLock {
        if (!isPlaybackActive()) queued.clear()
    }

    /** Protects [path] while it plays when it is a generated file, such as History replaying kept audio. */
    suspend fun protect(path: Path) = mutex.withLock {
        if (path.parent == dir) markQueuedLocked(path)
    }

    /** Returns [path] and marks it as about to play when it is already cached. */
    suspend fun claimExisting(path: Path): Path? = mutex.withLock {
        if (!fileSystem.exists(path)) return@withLock null
        markQueuedLocked(path)
        path
    }

    /** Writes generated audio to [path], marks it as about to play and enforces the size limit. */
    suspend fun store(path: Path, bytes: ByteArray) = mutex.withLock {
        fileSystem.createDirectories(dir)
        fileSystem.write(path) { write(bytes) }
        restrictFileToOwner(path.toString())
        markQueuedLocked(path)
        pruneLocked()
    }

    suspend fun usage(): LinuxSpeechCacheDto = mutex.withLock { usageLocked() }

    /** Removes every generated file except those still queued for playback and reports what happened. */
    suspend fun clear(): LinuxSpeechCacheClearDto = mutex.withLock {
        val inUse = inUseLocked()
        var removed = 0
        var freed = 0L
        var kept = 0
        var failed = 0
        entriesLocked().forEach { entry ->
            when {
                entry.path in inUse -> kept += 1
                runCatching { fileSystem.delete(entry.path) }.isSuccess -> {
                    removed += 1
                    freed += entry.size
                }
                else -> failed += 1
            }
        }
        LinuxSpeechCacheClearDto(removed, freed, kept, failed, usageLocked())
    }

    /** Applies a lowered limit immediately. */
    suspend fun prune() = mutex.withLock { pruneLocked() }

    private class Entry(val path: Path, val size: Long, val modified: Long)

    private fun entriesLocked(): List<Entry> {
        if (!fileSystem.exists(dir)) return emptyList()
        return fileSystem.list(dir).mapNotNull { path ->
            val meta = runCatching { fileSystem.metadata(path) }.getOrNull() ?: return@mapNotNull null
            if (!meta.isRegularFile) return@mapNotNull null
            Entry(path, meta.size ?: 0L, meta.lastModifiedAtMillis ?: 0L)
        }
    }

    private fun usageLocked(): LinuxSpeechCacheDto {
        val entries = entriesLocked()
        return LinuxSpeechCacheDto(entries.sumOf { it.size }, entries.size, limit())
    }

    private fun inUseLocked(): Set<Path> = if (isPlaybackActive()) queued.toSet() else emptySet()

    private fun markQueuedLocked(path: Path) {
        queued.addLast(path)
        while (queued.size > MAX_QUEUED) queued.removeFirst()
    }

    // Drops finished one-off files, then the oldest kept files above the limit. Off keeps existing files until cleared.
    private fun pruneLocked() {
        val inUse = inUseLocked()
        val kept = mutableListOf<Entry>()
        for (entry in entriesLocked().sortedBy { it.modified }) {
            if (entry.path.name.startsWith(EPHEMERAL_PREFIX) && entry.path !in inUse) {
                runCatching { fileSystem.delete(entry.path) }
            } else {
                kept += entry
            }
        }
        val maxBytes = limit().maxBytes
        if (maxBytes == 0L) return
        var total = kept.sumOf { it.size }
        for (entry in kept) {
            if (total <= maxBytes) break
            if (entry.path in inUse) continue
            if (runCatching { fileSystem.delete(entry.path) }.isSuccess) total -= entry.size
        }
    }

    private companion object {
        const val EPHEMERAL_PREFIX = "ephemeral-"
        const val MAX_QUEUED = 64
    }
}
