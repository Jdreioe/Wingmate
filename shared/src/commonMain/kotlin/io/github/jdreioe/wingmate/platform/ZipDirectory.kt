package io.github.jdreioe.wingmate.platform

/** An archive entry and where its stored or deflated data starts in the ZIP bytes. */
internal data class ZipDirectoryEntry(val entry: ArchiveEntry, val dataOffset: Int, val compression: Int)

/**
 * Lists a ZIP's entries from its central directory. Local headers alone are not enough:
 * streaming writers, such as Google Docs' .docx export, leave their sizes zero and put them
 * in a data descriptor after the data. ZIP64 archives are refused as malformed.
 */
internal fun readZipDirectory(bytes: ByteArray): List<ZipDirectoryEntry> {
    val end = bytes.endOfCentralDirectory() ?: malformedZip()
    val count = bytes.le16(end + 10)
    val directoryOffset = bytes.le32(end + 16)
    if (directoryOffset + bytes.le32(end + 12) > end) malformedZip()
    var offset = directoryOffset.toInt()
    val result = List(count) {
        if (offset + 46 > end || bytes.le32(offset) != CENTRAL_HEADER) malformedZip()
        val flags = bytes.le16(offset + 8)
        val compression = bytes.le16(offset + 10)
        val compressedSize = bytes.le32(offset + 20)
        val uncompressedSize = bytes.le32(offset + 24)
        val nameLength = bytes.le16(offset + 28)
        val headerLength = 46 + nameLength + bytes.le16(offset + 30) + bytes.le16(offset + 32)
        val localOffset = bytes.le32(offset + 42)
        if (offset + headerLength > end || ZIP64_MARKER in setOf(compressedSize, uncompressedSize, localOffset)) {
            malformedZip()
        }
        val name = bytes.copyOfRange(offset + 46, offset + 46 + nameLength).decodeToString()
        if (localOffset + 30 > bytes.size) malformedZip()
        val local = localOffset.toInt()
        if (bytes.le32(local) != LOCAL_HEADER) malformedZip()
        val dataOffset = local + 30 + bytes.le16(local + 26) + bytes.le16(local + 28)
        if (dataOffset + compressedSize > bytes.size) malformedZip()
        offset += headerLength
        ZipDirectoryEntry(
            ArchiveEntry(
                name = name,
                uncompressedSize = uncompressedSize,
                compressedSize = compressedSize,
                isDirectory = name.endsWith("/"),
                isEncrypted = flags and 1 != 0,
            ),
            dataOffset,
            compression,
        )
    }
    if (result.isEmpty()) malformedZip()
    return result
}

/** The end record sits in the last 22 bytes plus an optional comment of up to 64 KiB. */
private fun ByteArray.endOfCentralDirectory(): Int? {
    val last = size - 22
    if (last < 0) return null
    return (last downTo maxOf(0, last - 0xFFFF)).firstOrNull { le32(it) == END_OF_CENTRAL_DIRECTORY }
}

private fun ByteArray.le16(offset: Int): Int = (this[offset].toInt() and 0xff) or ((this[offset + 1].toInt() and 0xff) shl 8)

private fun ByteArray.le32(offset: Int): Long = le16(offset).toLong() or (le16(offset + 2).toLong() shl 16)

private fun malformedZip(): Nothing = throw ArchiveReadException(ArchiveReadError.MALFORMED_ARCHIVE, "Malformed ZIP archive")

private const val LOCAL_HEADER = 0x04034b50L
private const val CENTRAL_HEADER = 0x02014b50L
private const val END_OF_CENTRAL_DIRECTORY = 0x06054b50L
private const val ZIP64_MARKER = 0xFFFFFFFFL
