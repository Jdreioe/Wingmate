package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.platform.ArchiveReader
import io.github.jdreioe.wingmate.platform.FilePicker
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random

internal class LinuxFileAccess(
    private val tempDirectory: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) : FilePicker {
    override suspend fun pickFile(title: String, extensions: List<String>): String? = null

    override suspend fun readFileAsText(path: String): String? = runCatching {
        fileSystem.read(path.toPath()) { readUtf8() }
    }.getOrNull()

    override suspend fun openArchive(path: String): ArchiveReader? = runCatching {
        openDesktopZip(fileSystem, path.toPath()) {}
    }.getOrNull()

    override suspend fun openArchiveBytes(content: ByteArray): ArchiveReader? = runCatching {
        fileSystem.createDirectories(tempDirectory)
        val tmpPath = tempDirectory / "archive-${Random.nextLong().toString().replace('-', '0')}.zip"
        fileSystem.write(tmpPath) { write(content) }
        try {
            openDesktopZip(fileSystem, tmpPath) {
                runCatching { fileSystem.delete(tmpPath) }
            }
        } catch (t: Throwable) {
            runCatching { fileSystem.delete(tmpPath) }
            throw t
        }
    }.getOrNull()
}

internal expect fun openDesktopZip(fileSystem: FileSystem, path: Path, onClose: () -> Unit): ArchiveReader
