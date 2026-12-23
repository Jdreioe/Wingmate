package io.github.jdreioe.wingmate.application

import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.BoardSetRepository
import io.github.jdreioe.wingmate.domain.FileStorage
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.obf.usedImageIds
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.domain.obf.remapAlternateBoardLinks
import io.github.jdreioe.wingmate.domain.obf.withoutAlternateLinksTo
import io.github.jdreioe.wingmate.domain.obf.BoardSetGraph
import io.github.jdreioe.wingmate.domain.obf.ObfGrid
import io.github.jdreioe.wingmate.domain.obf.ObfKeyboardLayout
import io.github.jdreioe.wingmate.domain.obf.ScreenKind
import io.github.jdreioe.wingmate.domain.obf.SpeechScreenEdit
import io.github.jdreioe.wingmate.domain.obf.SpeechScreenSource
import io.github.jdreioe.wingmate.domain.obf.SpeechUpdateResult
import io.github.jdreioe.wingmate.domain.obf.requireValid
import io.github.jdreioe.wingmate.domain.obf.OBF_SCREEN_SETTINGS_EXTENSION
import io.github.jdreioe.wingmate.domain.obf.encodeBoardSettings
import io.github.jdreioe.wingmate.domain.obf.OBF_SCREEN_NAME_EXTENSION
import io.github.jdreioe.wingmate.domain.obf.BoardSettingsOverrides
import io.github.jdreioe.wingmate.domain.obf.CloudShareScreenStorage
import io.github.jdreioe.wingmate.domain.obf.LinkedRemoteFileStorage
import io.github.jdreioe.wingmate.domain.obf.RemoteScreenCredentialStorage
import io.github.jdreioe.wingmate.domain.obf.RemoteStorageKind
import io.github.jdreioe.wingmate.domain.obf.SyncConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString.Companion.encodeUtf8
import kotlin.random.Random
import kotlin.time.Clock

class BoardSetUseCase(
    private val boardSetRepository: BoardSetRepository,
    private val boardRepository: BoardRepository,
    private val featureUsageReporter: FeatureUsageReporter,
    private val obzExporter: ObzExporter = ObzExporter(),
    private val fileStorage: FileStorage? = null,
    private val speechCache: BoardSetSpeechCacheUseCase? = null,
    private val gridsetExporter: GridsetExporter = GridsetExporter(),
    private val remoteCredentials: RemoteScreenCredentialStorage? = null,
    private val linkedFileStorage: LinkedRemoteFileStorage? = null,
    private val cloudShareStorage: CloudShareScreenStorage? = null,
) {
    private var onScreenMutated: ((String) -> Unit)? = null

    /** Lets remote Screen sync schedule an automatic push after any local Screen edit. */
    fun setOnScreenMutatedListener(listener: ((String) -> Unit)?) {
        onScreenMutated = listener
    }

    private var onScreenDeleting: (suspend (ObfBoardSet) -> Unit)? = null

    /** Lets remote Screen sync react before a linked Screen is deleted (for example so folder sync does not re-import it). */
    fun setOnScreenDeletingListener(listener: (suspend (ObfBoardSet) -> Unit)?) {
        onScreenDeleting = listener
    }

    private fun notifyScreenMutated(boardSetId: String) {
        onScreenMutated?.invoke(boardSetId)
    }

    private val fingerprintJson = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    /** User-created Screens only. System Screens have dedicated entry points. */
    suspend fun listBoardSets(): List<ObfBoardSet> =
        boardSetRepository.listBoardSets().filter { it.kind == ScreenKind.User }

    suspend fun getBoardSet(boardSetId: String): ObfBoardSet? = boardSetRepository.getBoardSet(boardSetId)

    suspend fun loadBoardSetGraph(boardSetId: String): BoardSetGraph? {
        val boardSet = boardSetRepository.getBoardSet(boardSetId) ?: return null
        val boardsById = boardRepository.listBoards().associateBy { it.id }
        val boards = boardSet.boardIds.mapNotNull { boardsById[it] }
        return BoardSetGraph(boardSet = boardSet, boards = boards)
    }

    /**
     * Validate and persist a complete editor draft. The domain serialization is
     * unchanged; this method is the single commit boundary used by the UI.
     *
     * Persistence never awaits speech-cache work; call [warmSpeechCache] from a
     * background scope when audio should be pre-warmed.
     */
    suspend fun saveBoardSetGraph(graph: BoardSetGraph): Result<BoardSetGraph> = runCatching {
        val canonicalGraph = graph.canonicalizeBoardLinks()
        canonicalGraph.requireValid()
        val now = Clock.System.now().toEpochMilliseconds()
        val previousSet = boardSetRepository.getBoardSet(canonicalGraph.boardSet.id)
        // Remote sync metadata is owned by RemoteScreenSyncUseCase; an editor draft may hold
        // a stale copy, so always keep the currently persisted link.
        val updatedSet = canonicalGraph.boardSet.copy(
            updatedAt = now,
            remoteLink = previousSet?.remoteLink,
        )
        val previousBoards = if (previousSet == null || previousSet.boardIds.isEmpty()) {
            emptyList()
        } else {
            val allById = boardRepository.listBoards().associateBy { it.id }
            previousSet.boardIds.mapNotNull { allById[it] }
        }
        val newBoardIds = canonicalGraph.boards.map { it.id }.toSet()
        val removedBoardIds = previousSet?.boardIds.orEmpty().filterNot { it in newBoardIds }

        try {
            boardRepository.saveBoards(canonicalGraph.boards)
            boardSetRepository.saveBoardSet(updatedSet)
            removedBoardIds.forEach { boardRepository.deleteBoard(it) }
        } catch (error: Throwable) {
            boardRepository.saveBoards(previousBoards)
            previousSet?.let { boardSetRepository.saveBoardSet(it) }
            newBoardIds.filterNot { id -> previousBoards.any { it.id == id } }
                .forEach { boardRepository.deleteBoard(it) }
            throw error
        }
        notifyScreenMutated(updatedSet.id)
        canonicalGraph.copy(boardSet = updatedSet)
    }

    /** Preloads TTS audio for opted-in Pages; safe to run in a background scope. */
    suspend fun warmSpeechCache(graph: BoardSetGraph) {
        speechCache?.cacheGraph(graph)
    }

    suspend fun deleteBoardSet(boardSetId: String) {
        val graph = loadBoardSetGraph(boardSetId) ?: return
        if (graph.boardSet.kind != ScreenKind.User) return
        if (graph.boardSet.remoteLink != null) {
            onScreenDeleting?.let { listener -> runCatching { listener(graph.boardSet) } }
        }
        graph.boards.forEach { boardRepository.deleteBoard(it.id) }
        boardSetRepository.deleteBoardSet(boardSetId)
        withContext(NonCancellable) {
            graph.boardSet.remoteLink?.let { link ->
                // A Settings → Sync connection's sign-in is shared by every Screen it pulled; keep it.
                link.credentialId?.takeUnless { it.startsWith(SyncConnection.CREDENTIAL_PREFIX) }?.let { id ->
                    runCatching { remoteCredentials?.delete(id) }
                }
                if (link.kind == RemoteStorageKind.LINKED_FILE) {
                    runCatching { linkedFileStorage?.releaseAccess(link.location) }
                }
                if (link.kind == RemoteStorageKind.ICLOUD_SHARE) {
                    runCatching { cloudShareStorage?.release(link.location) }
                }
            }
        }
    }

    suspend fun duplicateBoardSet(boardSetId: String): ObfBoardSet? {
        val source = loadBoardSetGraph(boardSetId) ?: return null
        if (source.boardSet.kind != ScreenKind.User) return null
        val now = Clock.System.now().toEpochMilliseconds()
        val newSetId = generateId("set")
        val idMap = source.boards.associate { it.id to generateId("board") }
        val copiedBoards = source.boards.map { board ->
            val copiedButtons = board.buttons.map { button ->
                val targetId = button.loadBoard?.id
                button.copy(
                    loadBoard = button.loadBoard?.copy(
                        id = targetId?.let(idMap::get) ?: targetId
                    )
                ).remapAlternateBoardLinks(idMap)
            }
            board.copy(
                id = idMap.getValue(board.id),
                name = board.name,
                buttons = copiedButtons
            )
        }
        val copiedSet = source.boardSet.copy(
            id = newSetId,
            name = "${source.boardSet.name} (copy)",
            rootBoardId = idMap.getValue(source.boardSet.rootBoardId),
            boardIds = source.boardSet.boardIds.mapNotNull(idMap::get),
            isLocked = false,
            remoteLink = null,
            createdAt = now,
            updatedAt = now
        )
        return saveBoardSetGraph(BoardSetGraph(copiedSet, copiedBoards)).getOrThrow().boardSet
    }

    suspend fun createBoardSet(
        name: String,
        rows: Int,
        columns: Int,
        rootBoardName: String = "Home"
    ): ObfBoardSet {
        val now = Clock.System.now().toEpochMilliseconds()
        val boardId = generateId("board")
        val boardSetId = generateId("set")

        val normalizedRows = rows.coerceAtLeast(1)
        val normalizedColumns = columns.coerceAtLeast(1)

        val board = ObfBoard(
            format = "open-board-0.1",
            id = boardId,
            name = rootBoardName,
            grid = ObfGrid(
                rows = normalizedRows,
                columns = normalizedColumns,
                order = List(normalizedRows) { List(normalizedColumns) { null } }
            )
        )

        val boardSet = ObfBoardSet(
            id = boardSetId,
            name = name,
            rootBoardId = boardId,
            boardIds = listOf(boardId),
            createdAt = now,
            updatedAt = now
        )

        boardRepository.saveBoard(board)
        boardSetRepository.saveBoardSet(boardSet)
        featureUsageReporter.reportEvent(
            FeatureUsageEvents.BOARDSET_CREATED,
            "rows" to normalizedRows.toString(),
            "columns" to normalizedColumns.toString()
        )
        return boardSet
    }

    suspend fun createBoardSetFromBoards(
        name: String,
        boards: List<ObfBoard>
    ): ObfBoardSet {
        require(boards.isNotEmpty()) { "A board set must contain at least one board" }

        val now = Clock.System.now().toEpochMilliseconds()
        val boardSetId = generateId("set")
        val boardIdMap = boards.associate { it.id to generateId("board") }
        val importedBoards = boards.map { board ->
            board.copy(
                id = boardIdMap.getValue(board.id),
                buttons = board.buttons.map { button ->
                    val linkedBoardId = button.loadBoard?.id
                    button.copy(
                        loadBoard = button.loadBoard?.copy(
                            id = linkedBoardId?.let(boardIdMap::get) ?: linkedBoardId
                        )
                    )
                }
            )
        }

        val boardSet = ObfBoardSet(
            id = boardSetId,
            name = name,
            rootBoardId = importedBoards.first().id,
            boardIds = importedBoards.map { it.id },
            createdAt = now,
            updatedAt = now
        )
        val saved = saveBoardSetGraph(BoardSetGraph(boardSet, importedBoards)).getOrThrow().boardSet
        featureUsageReporter.reportEvent(
            FeatureUsageEvents.BOARDSET_CREATED,
            "mode" to "starter",
            "board_count" to importedBoards.size.toString()
        )
        return saved
    }

    suspend fun importSpeech(
        name: String,
        text: String,
        paragraphsPerPage: Int,
        previousLabel: String,
        nextLabel: String,
        columns: Int = 1,
    ): ObfBoardSet {
        val graph = io.github.jdreioe.wingmate.domain.obf.SpeechScreenImport.createGraph(
            id = generateId("speech"), name = name, text = text,
            paragraphsPerPage = paragraphsPerPage, previousLabel = previousLabel, nextLabel = nextLabel,
            now = Clock.System.now().toEpochMilliseconds(), columns = columns,
        )
        return saveBoardSetGraph(graph).getOrThrow().boardSet
    }

    /** The text of a speech Screen for editing, or null when it is locked or no longer a plain speech. */
    suspend fun speechSource(boardSetId: String): SpeechScreenSource? =
        editableSpeech(boardSetId)?.let { graph -> SpeechScreenEdit.source(graph) }

    /**
     * Saves edited speech text into the same Screen, keeping its settings and sync link. Unless
     * [allowLostButtons], nothing is saved when customized Buttons would disappear.
     */
    suspend fun updateSpeech(
        boardSetId: String,
        edited: SpeechScreenSource,
        previousLabel: String,
        nextLabel: String,
        allowLostButtons: Boolean,
    ): SpeechUpdateResult {
        val update = editableSpeech(boardSetId)
            ?.let { graph -> SpeechScreenEdit.update(graph, edited, previousLabel, nextLabel) }
            ?: return SpeechUpdateResult.NotEditable
        if (update.lostButtons > 0 && !allowLostButtons) {
            return SpeechUpdateResult.WouldLoseButtons(update.lostButtons)
        }
        return SpeechUpdateResult.Saved(saveBoardSetGraph(update.graph).getOrThrow().boardSet)
    }

    private suspend fun editableSpeech(boardSetId: String): BoardSetGraph? =
        loadBoardSetGraph(boardSetId)?.takeIf { it.boardSet.kind == ScreenKind.User && !it.boardSet.isLocked }

    suspend fun createCalculatorBoardSet(name: String = "Calculator"): ObfBoardSet =
        createBoardSetFromBoards(name, CalculatorBoardTemplate.boards())

    suspend fun createKeyboardBoardSet(
        name: String = "Keyboard",
        preset: KeyboardPreset = KeyboardPreset.Qwerty,
        locale: String? = null,
    ): ObfBoardSet =
        createBoardSetFromBoards(name, KeyboardBoardTemplate.boards(preset, locale))

    suspend fun toggleLocked(boardSetId: String): ObfBoardSet? {
        val boardSet = boardSetRepository.getBoardSet(boardSetId) ?: return null
        if (boardSet.kind != ScreenKind.User) return null
        val updated = boardSet.copy(
            isLocked = !boardSet.isLocked,
            updatedAt = Clock.System.now().toEpochMilliseconds()
        )
        boardSetRepository.saveBoardSet(updated)
        featureUsageReporter.reportEvent(
            FeatureUsageEvents.BOARDSET_LOCK_TOGGLED,
            "locked" to updated.isLocked.toString()
        )
        return updated
    }

    suspend fun setSentenceCaching(boardSetId: String, enabled: Boolean): ObfBoardSet? {
        val boardSet = boardSetRepository.getBoardSet(boardSetId) ?: return null
        if (boardSet.cacheWholeSentences == enabled) return boardSet
        val updated = boardSet.copy(
            cacheWholeSentences = enabled,
            updatedAt = Clock.System.now().toEpochMilliseconds()
        )
        boardSetRepository.saveBoardSet(updated)
        return updated
    }

    suspend fun touchBoardSet(boardSetId: String): ObfBoardSet? {
        val boardSet = boardSetRepository.getBoardSet(boardSetId) ?: return null
        val updated = boardSet.copy(updatedAt = Clock.System.now().toEpochMilliseconds())
        boardSetRepository.saveBoardSet(updated)
        notifyScreenMutated(boardSetId)
        featureUsageReporter.reportEvent(
            FeatureUsageEvents.BOARDSET_TOUCHED,
            "board_count" to updated.boardIds.size.toString()
        )
        return updated
    }

    suspend fun createBoard(
        boardSetId: String,
        name: String,
        rows: Int,
        columns: Int,
        keyboardLayout: ObfKeyboardLayout? = null
    ): ObfBoard? {
        val boardSet = boardSetRepository.getBoardSet(boardSetId) ?: return null
        if (boardSet.isLocked) return null

        val normalizedRows = rows.coerceAtLeast(1)
        val normalizedColumns = columns.coerceAtLeast(1)
        val boardId = generateId("board")

        var board = ObfBoard(
            format = "open-board-0.1",
            id = boardId,
            name = name,
            grid = ObfGrid(
                rows = normalizedRows,
                columns = normalizedColumns,
                order = List(normalizedRows) { List(normalizedColumns) { null } }
            )
        )
        if (keyboardLayout != null) {
            board = board
                .withCompactGrid(true)
                .withSpellingMode(true)
                .withKeyboardLayout(keyboardLayout)
        }

        boardRepository.saveBoard(board)
        boardSetRepository.saveBoardSet(
            boardSet.copy(
                boardIds = boardSet.boardIds + boardId,
                updatedAt = Clock.System.now().toEpochMilliseconds()
            )
        )
        notifyScreenMutated(boardSetId)
        featureUsageReporter.reportEvent(
            FeatureUsageEvents.BOARD_CREATED,
            "rows" to normalizedRows.toString(),
            "columns" to normalizedColumns.toString()
        )
        return board
    }

    suspend fun renameBoardSet(boardSetId: String, name: String): ObfBoardSet? {
        val boardSet = boardSetRepository.getBoardSet(boardSetId) ?: return null
        if (boardSet.isLocked) return null
        val normalized = name.trim().ifBlank { return null }
        val updated = boardSet.copy(name = normalized, updatedAt = Clock.System.now().toEpochMilliseconds())
        boardSetRepository.saveBoardSet(updated)
        notifyScreenMutated(boardSetId)
        return updated
    }

    suspend fun renameBoard(boardSetId: String, boardId: String, name: String): ObfBoard? {
        val boardSet = boardSetRepository.getBoardSet(boardSetId) ?: return null
        if (boardSet.isLocked || boardId !in boardSet.boardIds) return null
        val board = boardRepository.getBoard(boardId) ?: return null
        val normalized = name.trim().ifBlank { return null }
        val updated = board.copy(name = normalized)
        boardRepository.saveBoard(updated)
        touchBoardSet(boardSetId)
        return updated
    }

    suspend fun resizeBoard(boardSetId: String, boardId: String, rows: Int, columns: Int): ObfBoard? {
        val boardSet = boardSetRepository.getBoardSet(boardSetId) ?: return null
        if (boardSet.isLocked || boardId !in boardSet.boardIds) return null
        val board = boardRepository.getBoard(boardId) ?: return null
        val oldGrid = board.grid
        val safeRows = rows.coerceIn(1, 12)
        val safeColumns = columns.coerceIn(1, 12)
        val order = List(safeRows) { row ->
            List(safeColumns) { column -> oldGrid?.order?.getOrNull(row)?.getOrNull(column) }
        }
        val retainedIds = order.flatten().filterNotNull().toSet()
        val buttons = board.buttons.filter { it.id in retainedIds }
        val imageIds = board.usedImageIds(buttons)
        val updated = board.copy(
            grid = ObfGrid(safeRows, safeColumns, order),
            buttons = buttons,
            images = board.images.filter { it.id in imageIds }
        )
        boardRepository.saveBoard(updated)
        touchBoardSet(boardSetId)
        return updated
    }

    suspend fun setRootBoard(boardSetId: String, boardId: String): ObfBoardSet? {
        val boardSet = boardSetRepository.getBoardSet(boardSetId) ?: return null
        if (boardSet.isLocked || boardId !in boardSet.boardIds) return null
        val updated = boardSet.copy(rootBoardId = boardId, updatedAt = Clock.System.now().toEpochMilliseconds())
        boardSetRepository.saveBoardSet(updated)
        notifyScreenMutated(boardSetId)
        return updated
    }

    suspend fun deleteBoard(boardSetId: String, boardId: String): ObfBoardSet? {
        val graph = loadBoardSetGraph(boardSetId) ?: return null
        if (graph.boardSet.isLocked || graph.boards.size <= 1 || graph.boardSet.rootBoardId == boardId) return null
        if (boardId !in graph.boardSet.boardIds) return null
        val remainingBoards = graph.boards.filterNot { it.id == boardId }.map { board ->
            board.copy(buttons = board.buttons.map { button ->
                val withoutPrimary = if (button.loadBoard?.id == boardId) button.copy(loadBoard = null) else button
                withoutPrimary.withoutAlternateLinksTo(boardId)
            })
        }
        val updatedSet = graph.boardSet.copy(
            boardIds = graph.boardSet.boardIds.filterNot { it == boardId },
            updatedAt = Clock.System.now().toEpochMilliseconds()
        )
        return saveBoardSetGraph(BoardSetGraph(updatedSet, remainingBoards)).getOrThrow().boardSet
    }

    suspend fun exportBoardSetAsObzResult(boardSetId: String): ObzExportResult {
        val boardSet = boardSetRepository.getBoardSet(boardSetId)
            ?: return ObzExportResult.Failure(ObzExportErrorCode.ROOT_NOT_FOUND, "Board set '$boardSetId' was not found")
        if (boardSet.kind != ScreenKind.User) {
            return ObzExportResult.Failure(
                ObzExportErrorCode.ROOT_NOT_FOUND,
                "System Screens cannot be exported as vocabulary packages",
            )
        }
        val allBoards = boardRepository.listBoards()
        return exportScreenGraph(BoardSetGraph(boardSet, allBoards.filter { it.id in boardSet.boardIds }))
    }

    internal suspend fun exportScreenGraph(graph: BoardSetGraph): ObzExportResult {
        val boardSet = graph.boardSet
        if (graph.boards.isEmpty()) {
            return ObzExportResult.Failure(ObzExportErrorCode.ROOT_NOT_FOUND, "Board set '${boardSet.id}' has no boards")
        }
        // Packaging media into the ZIP is heavy; keep it off the caller's (often main) thread.
        return withContext(Dispatchers.Default) {
            obzExporter.exportResult(
                boards = graph.boards,
                rootBoardId = boardSet.rootBoardId,
                loadMedia = { path -> fileStorage?.loadBytes(path) },
                manifestExtensions = buildMap {
                    // The Screen name travels with remote packages so renames sync.
                    put(OBF_SCREEN_NAME_EXTENSION, JsonPrimitive(boardSet.name))
                    if (!boardSet.screenSettings.isEmpty) {
                        put(OBF_SCREEN_SETTINGS_EXTENSION, encodeBoardSettings(boardSet.screenSettings))
                    }
                }
            )
        }
    }

    /**
     * Stable fingerprint of a Screen's exported content (name, settings, and ordered Pages).
     * Excludes timestamps, lock state, and remote metadata so only vocabulary edits change it.
     */
    internal suspend fun screenFingerprint(boardSetId: String): String? =
        loadBoardSetGraph(boardSetId)?.let(::screenFingerprint)

    internal fun screenFingerprint(graph: BoardSetGraph): String {
        val canonical = buildString {
            append(graph.boardSet.name).append('\u0000')
            append(graph.boardSet.rootBoardId).append('\u0000')
            append(fingerprintJson.encodeToString(BoardSettingsOverrides.serializer(), graph.boardSet.screenSettings)).append('\u0000')
            append(fingerprintJson.encodeToString(ListSerializer(ObfBoard.serializer()), graph.boards))
        }
        return canonical.encodeUtf8().sha256().hex()
    }

    suspend fun exportBoardSetAsGridsetResult(
        boardSetId: String,
        appSettings: Settings? = null,
        loadUrl: (suspend (String) -> ByteArray?)? = null,
    ): GridsetExportResult {
        val boardSet = boardSetRepository.getBoardSet(boardSetId)
            ?: return GridsetExportResult.Failure(
                GridsetExportErrorCode.ROOT_NOT_FOUND,
                "Board set '$boardSetId' was not found",
            )
        if (boardSet.kind != ScreenKind.User) {
            return GridsetExportResult.Failure(
                GridsetExportErrorCode.ROOT_NOT_FOUND,
                "System Screens cannot be exported as Grid Sets",
            )
        }
        val boardsById = boardRepository.listBoards().associateBy { it.id }
        val boards = boardSet.boardIds.mapNotNull(boardsById::get)
        if (boards.isEmpty()) {
            return GridsetExportResult.Failure(
                GridsetExportErrorCode.ROOT_NOT_FOUND,
                "Board set '$boardSetId' has no boards",
            )
        }
        return withContext(Dispatchers.Default) {
            gridsetExporter.exportResult(
                boards = boards,
                rootBoardId = boardSet.rootBoardId,
                screenSettings = boardSet.screenSettings,
                appSettings = appSettings,
                loadMedia = { path -> fileStorage?.loadBytes(path) },
                loadUrl = loadUrl,
            )
        }
    }

    private fun generateId(prefix: String): String {
        val now = Clock.System.now().toEpochMilliseconds()
        return "${prefix}_${now}_${Random.nextInt(1000, 9999)}"
    }

}
