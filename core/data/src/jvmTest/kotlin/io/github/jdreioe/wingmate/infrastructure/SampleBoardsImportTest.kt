package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.platform.ArchiveEntry
import io.github.jdreioe.wingmate.platform.ArchiveReader
import io.github.jdreioe.wingmate.platform.FilePicker
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Boards in `samples/` and `starter-screens/obz/` are handed out as they are, so each must import. */
class SampleBoardsImportTest {
    private class JvmZip(path: String) : ArchiveReader {
        private val zip = ZipFile(path)
        override suspend fun entries() =
            zip.entries().toList().map { ArchiveEntry(it.name, it.size, it.compressedSize, it.isDirectory) }
        override suspend fun readEntry(name: String, maxBytes: Long, onChunk: suspend (ByteArray) -> Unit) {
            onChunk(zip.getInputStream(zip.getEntry(name)).use { it.readBytes() })
        }
        override suspend fun close() = zip.close()
    }

    private object SamplesPicker : FilePicker {
        override suspend fun pickFile(title: String, extensions: List<String>): String? = null
        override suspend fun readFileAsText(path: String) = File(path).readText()
        override suspend fun openArchive(path: String): ArchiveReader = JvmZip(path)
    }

    @Test
    fun everySampleBoardImports() = runBlocking {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "samples").isDirectory }
        val samples = File(root, "samples").listFiles().orEmpty().filter { it.extension in setOf("obf", "obz") }
        assertTrue(samples.any { it.extension == "obz" }, "expected sample archives in ${root.path}/samples")
        samples.sorted().forEach { sample ->
            val result = BoardImportService(ObfParser(), InMemoryBoardRepository(), InMemoryBoardSetRepository(), SamplesPicker)
                .importBoardSetFromPathResult(sample.path)
            assertIs<BoardImportResult.Success>(result, "${sample.name}: $result")
        }
    }

    /** Starter Screens are downloaded from GitHub and imported through this same pipeline. */
    @Test
    fun everyStarterScreenImports() = runBlocking {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "starter-screens").isDirectory }
        val starters = File(root, "starter-screens/obz").listFiles().orEmpty().filter { it.extension == "obz" }
        assertEquals(9, starters.size, "expected 4x4, 6x6 and 8x8 in en, da and de")
        starters.sorted().forEach { starter ->
            val boards = InMemoryBoardRepository()
            val result = BoardImportService(ObfParser(), boards, InMemoryBoardSetRepository(), SamplesPicker)
                .importBoardSetFromPathResult(starter.path)
            val success = assertIs<BoardImportResult.Success>(result, "${starter.name}: $result")
            val pages = success.boardSet.boardIds.mapNotNull { boards.getBoard(it) }
            assertEquals(success.boardSet.boardIds.size, pages.size, starter.name)
            val pageIds = pages.map { it.id }.toSet()
            pages.flatMap { it.buttons }.mapNotNull { it.loadBoard?.id }.forEach { target ->
                assertTrue(target in pageIds, "${starter.name}: link to missing Page $target")
            }
        }
    }
}
