package io.github.jdreioe.wingmate.infrastructure

import android.content.Context
import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.PersistenceError
import io.github.jdreioe.wingmate.domain.PersistenceException
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Persists complete OBF boards on Android instead of losing them on process exit. */
class AndroidBoardRepository(context: Context) : BoardRepository {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var cachedRaw: String? = null
    private var cachedBoards: List<ObfBoard>? = null
    private var cachedById: Map<String, ObfBoard> = emptyMap()

    override suspend fun getBoard(id: String): ObfBoard? = withContext(Dispatchers.IO) {
        mutex.withLock {
            decodeBoardsLocked()
            cachedById[id]
        }
    }

    override suspend fun saveBoard(board: ObfBoard) = updateBoards { boards ->
        boards.filterNot { it.id == board.id } + board
    }

    override suspend fun saveBoards(boards: List<ObfBoard>) = updateBoards { existing ->
        if (boards.isEmpty()) return@updateBoards existing
        val savedIds = boards.map { it.id }.toSet()
        existing.filterNot { it.id in savedIds } + boards
    }

    override suspend fun listBoards(): List<ObfBoard> = readBoards()

    override suspend fun deleteBoard(id: String) = updateBoards { boards ->
        boards.filterNot { it.id == id }
    }

    private suspend fun readBoards(): List<ObfBoard> = withContext(Dispatchers.IO) {
        mutex.withLock { decodeBoardsLocked() }
    }

    private suspend fun updateBoards(transform: (List<ObfBoard>) -> List<ObfBoard>) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val updated = transform(decodeBoardsLocked())
                val encoded = json.encodeToString(ListSerializer(ObfBoard.serializer()), updated)
                if (!preferences.edit().putString(BOARDS_KEY, encoded).commit()) {
                    throw PersistenceException(PersistenceError.Io)
                }
                cacheLocked(preferences.getString(BOARDS_KEY, null) ?: encoded, updated)
            }
        }
    }

    private fun decodeBoardsLocked(): List<ObfBoard> {
        val encoded = try {
            preferences.getString(BOARDS_KEY, null)
        } catch (error: ClassCastException) {
            clearCacheLocked()
            throw PersistenceException(PersistenceError.CorruptOrUnsupported, error)
        }
        if (encoded == null) {
            clearCacheLocked()
            return emptyList()
        }
        val existing = cachedBoards
        if (existing != null && encoded === cachedRaw) {
            return existing
        }
        val decoded = try {
            json.decodeFromString(ListSerializer(ObfBoard.serializer()), encoded)
        } catch (error: Exception) {
            clearCacheLocked()
            quarantine(encoded)
            throw PersistenceException(PersistenceError.CorruptOrUnsupported, error)
        }
        cacheLocked(encoded, decoded)
        return decoded
    }

    private fun cacheLocked(raw: String, boards: List<ObfBoard>) {
        cachedRaw = raw
        cachedBoards = boards
        cachedById = boards.associateBy { it.id }
    }

    private fun clearCacheLocked() {
        cachedRaw = null
        cachedBoards = null
        cachedById = emptyMap()
    }

    private fun quarantine(encoded: String) {
        if (preferences.contains(CORRUPT_BOARDS_KEY)) return
        preferences.edit().putString(CORRUPT_BOARDS_KEY, encoded).commit()
    }

    private companion object {
        const val PREFERENCES_NAME = "wingmate_board_storage"
        const val BOARDS_KEY = "obf_boards_v1"
        const val CORRUPT_BOARDS_KEY = "obf_boards_v1_corrupt_backup"
    }
}
