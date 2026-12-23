package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import kotlin.concurrent.Volatile
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okio.Path.Companion.toPath

class IosBoardRepository : BoardRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }
    private val serializer = ListSerializer(ObfBoard.serializer())
    private val store = IosJsonFileStore(
        file = "${applicationSupportDirectory()}/wingmate/boards.json".toPath(),
        encode = { json.encodeToString(serializer, it) },
        decode = { json.decodeFromString(serializer, it) },
        legacy = IosPreferencesJsonStore(
            key = "obf_boards_v1",
            encode = { json.encodeToString(serializer, it) },
            decode = { json.decodeFromString(serializer, it) },
        ),
    )
    @Volatile
    private var boardIndex: Pair<List<ObfBoard>, Map<String, ObfBoard>>? = null

    override suspend fun getBoard(id: String): ObfBoard? {
        val boards = store.read(::emptyList)
        val cached = boardIndex
        val byId = if (cached != null && cached.first === boards) {
            cached.second
        } else {
            boards.associateBy { it.id }.also { map ->
                boardIndex = boards to map
            }
        }
        return byId[id]
    }

    override suspend fun saveBoard(board: ObfBoard) {
        store.update(::emptyList) { boards -> boards.filterNot { it.id == board.id } + board }
    }

    override suspend fun saveBoards(boards: List<ObfBoard>) {
        if (boards.isEmpty()) return
        store.update(::emptyList) { existing ->
            val savedIds = boards.map { it.id }.toSet()
            existing.filterNot { it.id in savedIds } + boards
        }
    }

    override suspend fun listBoards(): List<ObfBoard> {
        return store.read(::emptyList)
    }

    override suspend fun deleteBoard(id: String) {
        store.update(::emptyList) { boards -> boards.filterNot { it.id == id } }
    }
}
