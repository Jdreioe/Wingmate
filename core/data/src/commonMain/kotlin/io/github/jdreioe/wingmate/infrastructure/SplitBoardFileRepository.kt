package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.PersistenceError
import io.github.jdreioe.wingmate.domain.PersistenceException
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.buffer
import okio.use

/**
 * Stores each [ObfBoard] in its own JSON file under `<rootDirectory>/boards/<sha256(id)>.json`
 * alongside a lightweight `<rootDirectory>/board_names.json` index so opening one Page reads only
 * that Page instead of deserializing every Page across every Screen.
 *
 * Existing monolithic `<rootDirectory>/boards.json` files (and optional legacy stores) are migrated
 * atomically on first access; corrupt legacy files are preserved rather than treated as absent.
 */
class SplitBoardFileRepository(
    private val rootDirectory: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val readLegacy: (suspend () -> List<ObfBoard>?)? = null,
    private val removeLegacy: (suspend () -> Unit)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : BoardRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }
    private val boardSerializer = ObfBoard.serializer()
    private val listSerializer = ListSerializer(boardSerializer)
    private val namesSerializer = MapSerializer(String.serializer(), String.serializer())

    private val legacyMonolithFile: Path = rootDirectory / LEGACY_MONOLITH_NAME
    private val boardsDirectory: Path = rootDirectory / BOARDS_DIR_NAME
    private val namesIndexFile: Path = rootDirectory / BOARD_NAMES_INDEX_NAME
    private val migratedMarkerFile: Path = boardsDirectory / MIGRATED_MARKER_NAME

    private val mutex = Mutex()
    /** One batch at a time: a Screen being warmed at startup and then opened is decoded once. */
    private val batchMutex = Mutex()
    private var migrated = false
    private val boardCache = LinkedHashMap<String, ObfBoard>()
    private val fileNameToId = LinkedHashMap<String, String>()
    private var namesCache: MutableMap<String, String>? = null

    override suspend fun getBoard(id: String): ObfBoard? = withContext(ioDispatcher) {
        mutex.withLock {
            ensureMigratedLocked()
            boardCache[id]?.let { return@withLock it }
            val file = boardFile(id)
            if (!fileSystem.exists(file)) return@withLock null
            decodeBoard(file).also { board ->
                boardCache[board.id] = board
                fileNameToId[file.name] = board.id
            }
        }
    }

    override suspend fun getBoards(ids: Collection<String>): List<ObfBoard> = withContext(ioDispatcher) {
        batchMutex.withLock { loadMissingBoards(ids) }
    }

    private suspend fun loadMissingBoards(ids: Collection<String>): List<ObfBoard> {
        val missing = mutex.withLock {
            ensureMigratedLocked()
            ids.distinct().filter { it !in boardCache && fileSystem.exists(boardFile(it)) }
        }
        // Decoding dominates opening a large Screen, so its Pages are spread over the cores, and
        // without the lock so another Page can be opened meanwhile.
        val chunkSize = (missing.size / DECODE_PARALLELISM).coerceAtLeast(MIN_DECODE_CHUNK)
        val decoded = coroutineScope {
            missing.chunked(chunkSize).map { chunk ->
                async { chunk.map { id -> id to runCatching { decodeBoard(boardFile(id)) } } }
            }.awaitAll().flatten()
        }
        return mutex.withLock {
            for ((id, result) in decoded) {
                // Edits made during the decode win: a save is already cached, a deletion has no file.
                val file = boardFile(id)
                if (id in boardCache || !fileSystem.exists(file)) continue
                boardCache[id] = result.getOrThrow()
                fileNameToId[file.name] = id
            }
            ids.mapNotNull { boardCache[it] }
        }
    }

    override suspend fun getBoardNames(ids: Collection<String>): Map<String, String> = withContext(ioDispatcher) {
        if (ids.isEmpty()) return@withContext emptyMap()
        mutex.withLock {
            ensureMigratedLocked()
            val names = loadOrRebuildNamesLocked()
            val result = LinkedHashMap<String, String>(ids.size)
            for (id in ids) {
                val name = names[id]
                if (!name.isNullOrEmpty()) {
                    result[id] = name
                }
            }
            result
        }
    }

    override suspend fun saveBoard(board: ObfBoard) = withContext(ioDispatcher) {
        mutex.withLock {
            ensureMigratedLocked()
            writeBoardLocked(board)
            val names = loadOrRebuildNamesLocked()
            updateNameEntry(names, board)
            writeNamesLocked(names)
            ensureMigratedMarkerLocked()
        }
    }

    override suspend fun saveBoards(boards: List<ObfBoard>) = withContext(ioDispatcher) {
        if (boards.isEmpty()) return@withContext
        mutex.withLock {
            ensureMigratedLocked()
            val names = loadOrRebuildNamesLocked()
            for (board in boards) {
                writeBoardLocked(board)
                updateNameEntry(names, board)
            }
            writeNamesLocked(names)
            ensureMigratedMarkerLocked()
        }
    }

    override suspend fun listBoards(): List<ObfBoard> = withContext(ioDispatcher) {
        mutex.withLock {
            ensureMigratedLocked()
            if (!fileSystem.exists(boardsDirectory)) return@withLock emptyList()
            val entries = try {
                fileSystem.list(boardsDirectory)
            } catch (error: IOException) {
                throw PersistenceException(PersistenceError.Io, error)
            }
            val result = ArrayList<ObfBoard>(entries.size)
            for (path in entries) {
                if (!isBoardJsonFile(path)) continue
                val cachedId = fileNameToId[path.name]
                val board = if (cachedId != null) {
                    boardCache[cachedId] ?: decodeBoard(path)
                } else {
                    decodeBoard(path)
                }
                boardCache[board.id] = board
                fileNameToId[path.name] = board.id
                result.add(board)
            }
            result
        }
    }

    override suspend fun deleteBoard(id: String) = withContext(ioDispatcher) {
        mutex.withLock {
            ensureMigratedLocked()
            val file = boardFile(id)
            try {
                if (fileSystem.exists(file)) {
                    fileSystem.delete(file)
                }
            } catch (error: IOException) {
                throw PersistenceException(PersistenceError.Io, error)
            }
            boardCache.remove(id)
            fileNameToId.remove(file.name)
            val names = loadOrRebuildNamesLocked()
            if (names.remove(id) != null) {
                writeNamesLocked(names)
            }
        }
    }

    private suspend fun ensureMigratedLocked() {
        if (migrated) return

        // The marker is written last, so it proves an earlier migration finished. A legacy store
        // that outlived it (its removal failed) is stale and must not overwrite newer edits.
        val markerExists = fileSystem.exists(migratedMarkerFile)
        val legacyBoards = readLegacy?.invoke()
        if (legacyBoards != null) {
            if (!markerExists) migrateBoardsLocked(legacyBoards)
            removeLegacy?.invoke()
            deleteIfExistsQuietly(legacyMonolithFile)
            migrated = true
            return
        }

        val monolithExists = fileSystem.exists(legacyMonolithFile)

        if (monolithExists && !markerExists) {
            val raw = try {
                fileSystem.read(legacyMonolithFile) { readUtf8() }
            } catch (error: IOException) {
                throw PersistenceException(PersistenceError.Io, error)
            }
            val boards = try {
                json.decodeFromString(listSerializer, raw)
            } catch (error: Exception) {
                throw PersistenceException(PersistenceError.CorruptOrUnsupported, error)
            }
            migrateBoardsLocked(boards)
            deleteIfExistsQuietly(legacyMonolithFile)
        } else if (monolithExists && markerExists) {
            // A previous launch already wrote every split file and the marker, then stopped
            // before deleting the legacy monolith. Clean up the monolith without overwriting newer edits.
            deleteIfExistsQuietly(legacyMonolithFile)
        }

        migrated = true
    }

    private fun migrateBoardsLocked(boards: List<ObfBoard>) {
        val names = LinkedHashMap<String, String>(boards.size)
        for (board in boards) {
            writeBoardLocked(board)
            updateNameEntry(names, board)
        }
        writeNamesLocked(names)
        namesCache = names
        ensureMigratedMarkerLocked()
    }

    private fun loadOrRebuildNamesLocked(): MutableMap<String, String> {
        namesCache?.let { return it }
        if (fileSystem.exists(namesIndexFile)) {
            val loaded = try {
                val raw = fileSystem.read(namesIndexFile) { readUtf8() }
                json.decodeFromString(namesSerializer, raw).toMutableMap()
            } catch (_: Exception) {
                null
            }
            if (loaded != null) {
                namesCache = loaded
                return loaded
            }
        }

        val rebuilt = LinkedHashMap<String, String>()
        if (fileSystem.exists(boardsDirectory)) {
            val entries = try {
                fileSystem.list(boardsDirectory)
            } catch (error: IOException) {
                throw PersistenceException(PersistenceError.Io, error)
            }
            for (path in entries) {
                if (!isBoardJsonFile(path)) continue
                val board = decodeBoard(path)
                boardCache[board.id] = board
                fileNameToId[path.name] = board.id
                updateNameEntry(rebuilt, board)
            }
            if (rebuilt.isNotEmpty()) {
                writeNamesLocked(rebuilt)
            }
        }
        namesCache = rebuilt
        return rebuilt
    }

    private fun writeBoardLocked(board: ObfBoard) {
        val file = boardFile(board.id)
        writeAtomically(file, json.encodeToString(boardSerializer, board))
        boardCache[board.id] = board
        fileNameToId[file.name] = board.id
    }

    private fun writeNamesLocked(names: Map<String, String>) {
        writeAtomically(namesIndexFile, json.encodeToString(namesSerializer, names))
    }

    private fun ensureMigratedMarkerLocked() {
        if (!fileSystem.exists(migratedMarkerFile)) {
            writeAtomically(migratedMarkerFile, "1")
        }
    }

    private fun decodeBoard(path: Path): ObfBoard {
        val raw = try {
            fileSystem.read(path) { readUtf8() }
        } catch (error: IOException) {
            throw PersistenceException(PersistenceError.Io, error)
        }
        return try {
            json.decodeFromString(boardSerializer, raw)
        } catch (error: Exception) {
            throw PersistenceException(PersistenceError.CorruptOrUnsupported, error)
        }
    }

    private fun writeAtomically(target: Path, content: String) {
        try {
            val directory = checkNotNull(target.parent)
            val temporary = directory / "${target.name}.tmp"
            fileSystem.createDirectories(directory)
            fileSystem.openReadWrite(temporary).use { handle ->
                handle.resize(0)
                handle.sink().buffer().use { it.writeUtf8(content) }
                // Reach the disk before the rename: otherwise a power loss can leave an empty Page.
                handle.flush()
            }
            fileSystem.atomicMove(temporary, target)
        } catch (error: Exception) {
            throw PersistenceException(PersistenceError.Io, error)
        }
    }

    private fun deleteIfExistsQuietly(path: Path) {
        try {
            if (fileSystem.exists(path)) {
                fileSystem.delete(path)
            }
        } catch (_: IOException) {
            // Best-effort cleanup; next launch will clean up if still present.
        }
    }

    private fun updateNameEntry(names: MutableMap<String, String>, board: ObfBoard) {
        val trimmed = board.name?.trim()
        if (!trimmed.isNullOrEmpty()) {
            names[board.id] = trimmed
        } else {
            names.remove(board.id)
        }
    }

    private fun boardFile(id: String): Path = boardsDirectory / "${id.encodeUtf8().sha256().hex()}.json"

    private fun isBoardJsonFile(path: Path): Boolean {
        val name = path.name
        return name.endsWith(".json") && !name.startsWith(".")
    }

    companion object {
        const val LEGACY_MONOLITH_NAME = "boards.json"
        const val BOARDS_DIR_NAME = "boards"
        const val BOARD_NAMES_INDEX_NAME = "board_names.json"
        const val MIGRATED_MARKER_NAME = ".migrated"
        private const val DECODE_PARALLELISM = 8
        private const val MIN_DECODE_CHUNK = 4
    }
}
