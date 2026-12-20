package io.github.jdreioe.wingmate.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.posix.memcpy
import platform.zlib.MAX_WBITS
import platform.zlib.Z_FINISH
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2
import platform.zlib.z_stream

/**
 * Native iOS archive access. SwiftUI owns document selection and passes the selected path.
 * File reads, ZIP parsing and inflation run on [Dispatchers.Default] so large backups do not freeze the UI.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosFilePicker : FilePicker {
    override suspend fun pickFile(title: String, extensions: List<String>): String? = null

    override suspend fun readFileAsText(path: String): String? = withContext(Dispatchers.Default) {
        val data = NSData.dataWithContentsOfFile(path.removePrefix("file://")) ?: return@withContext null
        NSString.create(data, NSUTF8StringEncoding)?.toString()
    }

    override suspend fun openArchive(path: String): ArchiveReader? = withContext(Dispatchers.Default) {
        val data = NSData.dataWithContentsOfFile(path.removePrefix("file://")) ?: return@withContext null
        IosStoredZipArchiveReader(data.toByteArray())
    }

    override suspend fun openArchiveBytes(content: ByteArray): ArchiveReader =
        withContext(Dispatchers.Default) { IosStoredZipArchiveReader(content) }

    private fun NSData.toByteArray(): ByteArray = ByteArray(length.toInt()).also { result ->
        if (result.isNotEmpty()) result.usePinned { memcpy(it.addressOf(0), bytes, length) }
    }
}

@OptIn(ExperimentalForeignApi::class)
private class IosStoredZipArchiveReader(bytes: ByteArray) : ArchiveReader {
    private val data = bytes
    private val stored: List<ZipDirectoryEntry> = readZipDirectory(bytes)

    override suspend fun entries(): List<ArchiveEntry> = stored.map { it.entry }

    override suspend fun readEntry(name: String, maxBytes: Long, onChunk: suspend (ByteArray) -> Unit) {
        val match = stored.firstOrNull { it.entry.name == name }
            ?: throw ArchiveReadException(ArchiveReadError.ENTRY_NOT_FOUND, "Archive entry not found: $name")
        if (match.entry.uncompressedSize > maxBytes) {
            throw ArchiveReadException(ArchiveReadError.ENTRY_TOO_LARGE, "Archive entry exceeds its size limit: $name")
        }
        val content = withContext(Dispatchers.Default) {
            when (match.compression) {
                0 -> data.copyOfRange(match.dataOffset, match.dataOffset + match.entry.compressedSize.toInt())
                8 -> inflateRaw(
                    data.copyOfRange(match.dataOffset, match.dataOffset + match.entry.compressedSize.toInt()),
                    match.entry.uncompressedSize.toInt()
                )
                else -> throw ArchiveReadException(
                    ArchiveReadError.MALFORMED_ARCHIVE,
                    "Unsupported ZIP compression method for $name"
                )
            }
        }
        var offset = 0
        var remaining = content.size
        while (remaining > 0) {
            val count = minOf(64 * 1024, remaining)
            onChunk(content.copyOfRange(offset, offset + count))
            offset += count
            remaining -= count
        }
    }

    override suspend fun close() = Unit

    private companion object {
        fun malformed(message: String = "Malformed ZIP archive"): Nothing =
            throw ArchiveReadException(ArchiveReadError.MALFORMED_ARCHIVE, message)

        fun inflateRaw(input: ByteArray, expectedSize: Int): ByteArray = memScoped {
            if (expectedSize == 0) return@memScoped ByteArray(0)
            val output = ByteArray(expectedSize)
            val stream = alloc<z_stream>()
            stream.zalloc = null
            stream.zfree = null
            stream.opaque = null
            input.usePinned { pinnedInput ->
                output.usePinned { pinnedOutput ->
                    stream.next_in = pinnedInput.addressOf(0).reinterpret()
                    stream.avail_in = input.size.convert()
                    stream.next_out = pinnedOutput.addressOf(0).reinterpret()
                    stream.avail_out = output.size.convert()
                    if (inflateInit2(stream.ptr, -MAX_WBITS) != 0) malformed("Could not initialize ZIP decompression")
                    try {
                        if (inflate(stream.ptr, Z_FINISH) != Z_STREAM_END || stream.total_out.toInt() != expectedSize) {
                            malformed("Could not decompress ZIP entry")
                        }
                    } finally {
                        inflateEnd(stream.ptr)
                    }
                }
            }
            output
        }
    }
}
