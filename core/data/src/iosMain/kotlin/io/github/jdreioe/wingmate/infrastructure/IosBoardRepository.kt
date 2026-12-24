package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

class IosBoardRepository internal constructor(
    rootDirectory: Path,
    fileSystem: FileSystem = FileSystem.SYSTEM,
    legacyStore: IosPreferencesJsonStore<List<ObfBoard>>? = defaultLegacyStore(),
) : BoardRepository {
    constructor() : this(
        rootDirectory = "${applicationSupportDirectory()}/wingmate".toPath(),
        fileSystem = FileSystem.SYSTEM,
        legacyStore = defaultLegacyStore(),
    )

    private val delegate = SplitBoardFileRepository(
        rootDirectory = rootDirectory,
        fileSystem = fileSystem,
        readLegacy = legacyStore?.let { store -> { store.readNullable() } },
        removeLegacy = legacyStore?.let { store -> { store.remove() } },
    )

    override suspend fun getBoard(id: String): ObfBoard? = delegate.getBoard(id)

    override suspend fun getBoards(ids: Collection<String>): List<ObfBoard> = delegate.getBoards(ids)

    override suspend fun getBoardNames(ids: Collection<String>): Map<String, String> = delegate.getBoardNames(ids)

    override suspend fun saveBoard(board: ObfBoard) = delegate.saveBoard(board)

    override suspend fun saveBoards(boards: List<ObfBoard>) = delegate.saveBoards(boards)

    override suspend fun listBoards(): List<ObfBoard> = delegate.listBoards()

    override suspend fun deleteBoard(id: String) = delegate.deleteBoard(id)

    private companion object {
        fun defaultLegacyStore(): IosPreferencesJsonStore<List<ObfBoard>> {
            val json = Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
                prettyPrint = false
            }
            val serializer = ListSerializer(ObfBoard.serializer())
            return IosPreferencesJsonStore(
                key = "obf_boards_v1",
                encode = { json.encodeToString(serializer, it) },
                decode = { json.decodeFromString(serializer, it) },
            )
        }
    }
}
