package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.PersistenceError
import io.github.jdreioe.wingmate.domain.PersistenceException
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfGrid
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath

class SplitBoardFileRepositoryTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun tempRoot(): Path = Files.createTempDirectory("split-board-repo").toOkioPath()

    private fun board(id: String, name: String? = "Board $id") = ObfBoard(
        format = "open-board-0.1",
        id = id,
        name = name,
        grid = ObfGrid(rows = 2, columns = 2, order = listOf(listOf(null, null), listOf(null, null))),
    )

    @Test
    fun migratesLegacyMonolithBoardsJsonIntoIndividualBoardFilesAndNamesIndex() = runBlocking {
        val root = tempRoot()
        val monolith = root / SplitBoardFileRepository.LEGACY_MONOLITH_NAME
        val initial = listOf(board("home", "Home"), board("food/drinks:1", "Food & Drinks"), board("Food/Drinks:1", "Case Variant"))
        FileSystem.SYSTEM.write(monolith) {
            writeUtf8(json.encodeToString(ListSerializer(ObfBoard.serializer()), initial))
        }

        val repo = SplitBoardFileRepository(rootDirectory = root)

        val home = repo.getBoard("home")
        assertNotNull(home)
        assertEquals("Home", home.name)
        assertFalse(FileSystem.SYSTEM.exists(monolith), "Legacy boards.json should be removed after migration")
        assertTrue(FileSystem.SYSTEM.exists(root / SplitBoardFileRepository.BOARDS_DIR_NAME / SplitBoardFileRepository.MIGRATED_MARKER_NAME))
        assertTrue(FileSystem.SYSTEM.exists(root / SplitBoardFileRepository.BOARD_NAMES_INDEX_NAME))

        // Fresh instance reads directly from split files and names index without re-migrating.
        val coldRepo = SplitBoardFileRepository(rootDirectory = root)
        assertEquals(
            mapOf("home" to "Home", "food/drinks:1" to "Food & Drinks", "Food/Drinks:1" to "Case Variant"),
            coldRepo.getBoardNames(listOf("home", "food/drinks:1", "Food/Drinks:1", "missing")),
        )
        assertEquals("Food & Drinks", coldRepo.getBoard("food/drinks:1")?.name)
        assertEquals("Case Variant", coldRepo.getBoard("Food/Drinks:1")?.name)
        assertEquals(3, coldRepo.listBoards().size)
    }

    @Test
    fun preservesCorruptLegacyMonolithFile() = runBlocking {
        val root = tempRoot()
        val monolith = root / SplitBoardFileRepository.LEGACY_MONOLITH_NAME
        FileSystem.SYSTEM.write(monolith) { writeUtf8("{not valid json") }

        val repo = SplitBoardFileRepository(rootDirectory = root)
        val failure = assertFailsWith<PersistenceException> { repo.getBoard("home") }
        assertEquals(PersistenceError.CorruptOrUnsupported, failure.error)
        assertTrue(FileSystem.SYSTEM.exists(monolith))
    }

    @Test
    fun getBoardReadsOnlyRequestedFileAndIgnoresUnrelatedCorruptBoardFiles() = runBlocking {
        val root = tempRoot()
        val repo = SplitBoardFileRepository(rootDirectory = root)
        repo.saveBoards(listOf(board("home", "Home"), board("other", "Other")))

        // Corrupt the unrelated board file; opening `home` on a cold repository must not touch it.
        val boardsDir = root / SplitBoardFileRepository.BOARDS_DIR_NAME
        val files = FileSystem.SYSTEM.list(boardsDir).filter { it.name.endsWith(".json") }
        assertEquals(2, files.size)
        val otherFile = files.first { path ->
            FileSystem.SYSTEM.read(path) { readUtf8() }.contains("\"other\"")
        }
        FileSystem.SYSTEM.write(otherFile) { writeUtf8("{corrupt") }

        val coldRepo = SplitBoardFileRepository(rootDirectory = root)
        assertEquals("Home", coldRepo.getBoard("home")?.name)
        assertEquals(mapOf("home" to "Home", "other" to "Other"), coldRepo.getBoardNames(listOf("home", "other")))
    }

    @Test
    fun saveUpdateAndDeleteKeepSplitFilesAndNamesIndexInSync() = runBlocking {
        val root = tempRoot()
        val repo = SplitBoardFileRepository(rootDirectory = root)

        repo.saveBoard(board("a", "Alpha"))
        repo.saveBoard(board("b", "Beta"))
        repo.saveBoard(board("a", "Alpha Renamed"))
        repo.deleteBoard("b")

        val coldRepo = SplitBoardFileRepository(rootDirectory = root)
        assertEquals("Alpha Renamed", coldRepo.getBoard("a")?.name)
        assertNull(coldRepo.getBoard("b"))
        assertEquals(mapOf("a" to "Alpha Renamed"), coldRepo.getBoardNames(listOf("a", "b")))
        assertEquals(listOf("a"), coldRepo.listBoards().map { it.id })
    }

    @Test
    fun migratesFromLegacyPreferencesCallbackBeforeRemovingIt() = runBlocking {
        val root = tempRoot()
        var legacyData: List<ObfBoard>? = listOf(board("legacy-1", "Legacy Page"))
        var removed = false
        val repo = SplitBoardFileRepository(
            rootDirectory = root,
            readLegacy = { legacyData },
            removeLegacy = {
                removed = true
                legacyData = null
            },
        )

        assertEquals("Legacy Page", repo.getBoard("legacy-1")?.name)
        assertTrue(removed)
        assertEquals(mapOf("legacy-1" to "Legacy Page"), repo.getBoardNames(listOf("legacy-1")))
    }

    @Test
    fun getBoardsKeepsTheRequestedOrderAndSkipsMissingAndUnrelatedPages() = runBlocking {
        val root = tempRoot()
        val ids = (1..40).map { "page-$it" }
        SplitBoardFileRepository(rootDirectory = root).saveBoards(ids.map { board(it) } + board("unrelated"))
        val boardsDir = root / SplitBoardFileRepository.BOARDS_DIR_NAME
        val unrelated = FileSystem.SYSTEM.list(boardsDir).first { path ->
            path.name.endsWith(".json") && FileSystem.SYSTEM.read(path) { readUtf8() }.contains("\"unrelated\"")
        }
        FileSystem.SYSTEM.write(unrelated) { writeUtf8("{corrupt") }

        val requested = ids.reversed() + "missing"

        assertEquals(ids.reversed(), SplitBoardFileRepository(rootDirectory = root).getBoards(requested).map { it.id })
    }

    @Test
    fun aLegacyStoreThatOutlivesItsMigrationNeverOverwritesNewerEdits() = runBlocking {
        val root = tempRoot()
        // Removing the legacy store fails, e.g. because the disk is full.
        var removals = 0
        fun repository() = SplitBoardFileRepository(
            rootDirectory = root,
            readLegacy = { listOf(board("a", "Old")) },
            removeLegacy = { removals++ },
        )
        repository().saveBoard(board("a", "Edited"))

        assertEquals("Edited", repository().getBoard("a")?.name)
        assertEquals(2, removals, "each launch retries the removal")
    }

    @Test
    fun anUnreadableLegacyStoreIsReportedAndKept() = runBlocking {
        var removed = false
        val repo = SplitBoardFileRepository(
            rootDirectory = tempRoot(),
            readLegacy = { throw PersistenceException(PersistenceError.CorruptOrUnsupported) },
            removeLegacy = { removed = true },
        )

        assertFailsWith<PersistenceException> { repo.getBoards(listOf("a")) }
        assertFalse(removed)
    }

    @Test
    fun savingAShorterPageLeavesNoTrailingContent() = runBlocking {
        val root = tempRoot()
        val repo = SplitBoardFileRepository(rootDirectory = root)
        repo.saveBoard(board("a", "A very long Page name ".repeat(50)))
        repo.saveBoard(board("a", "Short"))

        assertEquals("Short", SplitBoardFileRepository(rootDirectory = root).getBoard("a")?.name)
    }
}
