package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.platform.ArchiveEntry
import io.github.jdreioe.wingmate.platform.ArchiveReadError
import io.github.jdreioe.wingmate.platform.ArchiveReadException
import io.github.jdreioe.wingmate.platform.ArchiveReader
import okio.FileSystem
import okio.Path
import java.util.zip.ZipFile

// The starter OBZ uses extended timestamps that Okio rejects when listing entries.
internal actual fun openDesktopZip(fileSystem: FileSystem, path: Path, onClose: () -> Unit): ArchiveReader =
    object : ArchiveReader {
        private val zip = ZipFile(path.toFile())

        override suspend fun entries(): List<ArchiveEntry> = zip.entries().asSequence().map {
            ArchiveEntry(it.name, it.size, it.compressedSize, it.isDirectory)
        }.toList()

        override suspend fun readEntry(name: String, maxBytes: Long, onChunk: suspend (ByteArray) -> Unit) {
            val entry = zip.getEntry(name)
                ?: throw ArchiveReadException(ArchiveReadError.ENTRY_NOT_FOUND, "Missing archive entry")
            zip.getInputStream(entry).use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > maxBytes) {
                        throw ArchiveReadException(ArchiveReadError.ENTRY_TOO_LARGE, "Archive entry too large")
                    }
                    onChunk(buffer.copyOf(count))
                }
            }
        }

        override suspend fun close() {
            try {
                zip.close()
            } finally {
                onClose()
            }
        }
    }
