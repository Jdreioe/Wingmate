package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.platform.ArchiveEntry
import io.github.jdreioe.wingmate.platform.ArchiveReadError
import io.github.jdreioe.wingmate.platform.ArchiveReadException
import io.github.jdreioe.wingmate.platform.ArchiveReader
import okio.Buffer
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.openZip

internal actual fun openDesktopZip(fileSystem: FileSystem, path: Path, onClose: () -> Unit): ArchiveReader =
    OkioArchiveReader(fileSystem.openZip(path), onClose)

private class OkioArchiveReader(
    private val zip: FileSystem,
    private val onClose: () -> Unit,
) : ArchiveReader {
    override suspend fun entries(): List<ArchiveEntry> = zip.listRecursively("/".toPath()).map { path ->
        val metadata = zip.metadata(path)
        ArchiveEntry(
            name = path.toString().removePrefix("/"),
            uncompressedSize = if (metadata.isDirectory) 0 else metadata.size ?: -1,
            compressedSize = metadata.extras.filterValues { it is Long }.values.firstOrNull() as? Long ?: -1,
            isDirectory = metadata.isDirectory,
        )
    }.toList()

    override suspend fun readEntry(name: String, maxBytes: Long, onChunk: suspend (ByteArray) -> Unit) {
        val path = ("/" + name.trimStart('/')).toPath()
        if (!zip.exists(path)) {
            throw ArchiveReadException(ArchiveReadError.ENTRY_NOT_FOUND, "Missing archive entry '$name'")
        }
        zip.read(path) {
            val buffer = Buffer()
            var total = 0L
            while (true) {
                val read = read(buffer, 64 * 1024)
                if (read == -1L) break
                total += read
                if (total > maxBytes) {
                    throw ArchiveReadException(ArchiveReadError.ENTRY_TOO_LARGE, "Archive entry '$name' is too large")
                }
                onChunk(buffer.readByteArray(read))
            }
        }
    }

    override suspend fun close() {
        onClose()
    }
}
