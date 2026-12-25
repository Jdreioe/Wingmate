package io.github.jdreioe.wingmate.application

import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.FileStorage
import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.obf.AlternateButtonAction
import io.github.jdreioe.wingmate.domain.obf.ButtonActionTrigger
import io.github.jdreioe.wingmate.domain.obf.alternateActions
import io.github.jdreioe.wingmate.domain.obf.withAlternateActions
import io.github.jdreioe.wingmate.domain.obf.backgroundImage
import io.github.jdreioe.wingmate.domain.obf.withBackgroundImage
import io.github.jdreioe.wingmate.domain.obf.PageBackgroundFit
import io.github.jdreioe.wingmate.domain.obf.PrintedPage
import io.github.jdreioe.wingmate.domain.obf.printableScreen
import io.github.jdreioe.wingmate.domain.obf.usedImageIds
import io.github.jdreioe.wingmate.domain.obf.BoardActivationBehavior
import io.github.jdreioe.wingmate.domain.obf.BoardReturnBehavior
import io.github.jdreioe.wingmate.domain.obf.BoardSetGraph
import io.github.jdreioe.wingmate.domain.obf.BoardSettingsOverrides
import io.github.jdreioe.wingmate.domain.obf.MAX_KEYGUARD_CELL_GAP_DP
import io.github.jdreioe.wingmate.domain.obf.MAX_KEYGUARD_OUTER_MARGIN_DP
import io.github.jdreioe.wingmate.domain.obf.MAX_MESSAGE_BAR_ACTIONS
import io.github.jdreioe.wingmate.domain.obf.MessageBarAction
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.ObfGrid
import io.github.jdreioe.wingmate.domain.obf.ObfButtonShape
import io.github.jdreioe.wingmate.domain.obf.ObfImage
import io.github.jdreioe.wingmate.domain.obf.ObfKeyboardLayout
import io.github.jdreioe.wingmate.domain.obf.ObfLoadBoard
import io.github.jdreioe.wingmate.domain.obf.ObfMediaSource
import io.github.jdreioe.wingmate.domain.obf.ObfMediaUrlLoader
import io.github.jdreioe.wingmate.infrastructure.BoardImportErrorCode
import io.github.jdreioe.wingmate.infrastructure.BoardImportResult
import io.github.jdreioe.wingmate.infrastructure.BoardImportService
import io.github.jdreioe.wingmate.domain.obf.ObfSound
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentResult
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentSource
import io.github.jdreioe.wingmate.domain.obf.SpeechScreenSource
import io.github.jdreioe.wingmate.domain.obf.SpeechUpdateResult
import io.github.jdreioe.wingmate.domain.obf.WordFinderMatch
import io.github.jdreioe.wingmate.domain.obf.WordFinderStep
import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.domain.obf.findWords
import io.github.jdreioe.wingmate.domain.obf.withPageSettingsOverrides
import io.github.jdreioe.wingmate.domain.obf.applyBoardReturnBehavior
import io.github.jdreioe.wingmate.domain.obf.availableFieldSpansAt
import io.github.jdreioe.wingmate.domain.obf.fieldItems
import io.github.jdreioe.wingmate.domain.obf.fieldFontScale
import io.github.jdreioe.wingmate.domain.obf.pageSettingsOverrides
import io.github.jdreioe.wingmate.domain.obf.resolveBoardSettings
import io.github.jdreioe.wingmate.domain.obf.resolveObfLocalizedString
import io.github.jdreioe.wingmate.domain.obf.resolvedBackgroundColor
import io.github.jdreioe.wingmate.domain.obf.moveOrSwapField
import io.github.jdreioe.wingmate.domain.obf.obfImageSources
import io.github.jdreioe.wingmate.domain.obf.withFieldSpan
import io.github.jdreioe.wingmate.domain.obf.withWordType
import io.github.jdreioe.wingmate.domain.obf.wordType
import io.github.jdreioe.wingmate.platform.ShareService
import kotlin.coroutines.cancellation.CancellationException

enum class BoardSetExportStatus {
    /** The share sheet opened with the exported file. */
    Success,
    NotFound,

    /** The Screen could not be packaged, for example because media is missing. */
    ExportFailure,

    /** The file was exported but the share sheet could not open; retrying may help. */
    ShareFailure,
}

data class BoardSetExportResult(
    val status: BoardSetExportStatus,
    val fileName: String? = null,
) {
    val isSuccess: Boolean get() = status == BoardSetExportStatus.Success
    val isRetryable: Boolean get() = status == BoardSetExportStatus.ShareFailure
}

/** Why a file was or was not imported, grouped by what the Communicator can do about it. */
enum class BoardSetImportStatus {
    Success,
    FileUnreadable,
    NotABoard,
    Damaged,
    Incomplete,
    UnsafeEntry,
    Encrypted,
    TooLarge,
    MediaMissing,
    NotSaved,
}

data class BoardSetImportResult(
    val status: BoardSetImportStatus,
    val boardSet: ObfBoardSet? = null,
)

data class IosResolvedBoardSettings(
    val showLabels: Boolean,
    val showSymbols: Boolean,
    val labelAtTop: Boolean,
    val showMessageBar: Boolean,
    val showSpeakButton: Boolean,
    val messageBarEditable: Boolean,
    val activationBehavior: String,
    val returnBehavior: String,
    val speechPolicy: String? = null,
    /** [MessageBarAction] names, in order: `Speak`, `Hold`, `DeleteLast`, `Clear`. */
    val messageBarActions: List<String> = emptyList(),
    val cellGapDp: Int? = null,
    val outerMarginDp: Int? = null,
)

data class IosAlternateButtonAction(
    val trigger: String,
    val label: String? = null,
    val vocalization: String? = null,
    val linkedBoardId: String? = null,
    val actions: List<String> = emptyList(),
)

data class IosBoardCell(
    val row: Int,
    val col: Int,
    val buttonId: String,
    val label: String?,
    val vocalization: String?,
    val backgroundColor: String?,
    val resolvedBackgroundColor: String?,
    val wordType: String?,
    val borderColor: String?,
    val linkedBoardId: String?,
    val imageId: String?,
    val imageUrl: String?,
    val hidden: Boolean,
    val actions: List<String>,
    val soundId: String? = null,
    val soundDataUrl: String? = null,
    val soundPath: String? = null,
    val shape: String = "square",
    val language: String? = null,
    val mathMode: Boolean = false,
    val alternateActions: List<IosAlternateButtonAction> = emptyList(),
)

/** How many Buttons a Page and its Screen hold and how many of those are hidden. */
data class ButtonVisibilitySummary(
    val pageButtons: Int,
    val pageHidden: Int,
    val screenPages: Int,
    val screenButtons: Int,
    val screenHidden: Int,
)

/** A starter vocabulary's Home Page for the iOS create sheet, mapped like a stored Page. */
data class IosStarterScreenPreview(
    val board: ObfBoard,
    val cells: List<IosBoardCell>,
    val fields: List<IosBoardFieldItem>,
    val pageCount: Int,
    val wordCount: Int,
)

data class IosBoardFieldItem(
    val row: Int,
    val column: Int,
    val rowSpan: Int,
    val columnSpan: Int,
    val buttonId: String? = null,
)

/**
 * One Page read from a single captured board, so native clients never publish
 * settings, Buttons, and field spans from different revisions of the same Page.
 */
data class IosBoardSnapshot(
    val board: ObfBoard,
    val settings: IosResolvedBoardSettings,
    val cells: List<IosBoardCell>,
    val fieldItems: List<IosBoardFieldItem>,
)

data class IosGridFieldSpan(
    val rows: Int,
    val columns: Int,
)

data class IosBoardReturnResult(
    val boardId: String?,
    val boardStack: List<String>,
)

data class IosWordFinderStep(
    val boardId: String,
    val boardName: String,
    val buttonId: String,
    val buttonLabel: String,
    val targetBoardId: String? = null,
    val isHidden: Boolean = false,
)

data class IosWordFinderMatch(
    val targetBoardId: String,
    val targetBoardName: String,
    val buttonId: String,
    val label: String,
    val vocalization: String? = null,
    val isHidden: Boolean = false,
    val startsFromRoot: Boolean = false,
    val steps: List<IosWordFinderStep>,
    val formattedPath: String,
) {
    fun toDomainMatch(): WordFinderMatch = WordFinderMatch(
        targetBoardId = targetBoardId,
        targetBoardName = targetBoardName,
        buttonId = buttonId,
        label = label,
        vocalization = vocalization,
        isHidden = isHidden,
        startsFromRoot = startsFromRoot,
        steps = steps.map { step ->
            WordFinderStep(
                boardId = step.boardId,
                boardName = step.boardName,
                buttonId = step.buttonId,
                buttonLabel = step.buttonLabel,
                targetBoardId = step.targetBoardId,
                isHidden = step.isHidden,
            )
        },
    )
}

/**
 * Tri-state Screen or Page settings. Boolean choices are `inherit`, `on`, or `off`.
 * Activation is `inherit`, `SpeakAndAdd`, `AddOnly`, or `SpeakOnly`.
 * Return is `inherit`, `Stay`, `Previous`, or `StartPage`.
 */
data class IosBoardSettingsDraft(
    val showLabels: String = "inherit",
    val showSymbols: String = "inherit",
    val labelAtTop: String = "inherit",
    val showMessageBar: String = "inherit",
    val showSpeakButton: String = "inherit",
    val messageBarEditable: String = "inherit",
    val activationBehavior: String = "inherit",
    val returnBehavior: String = "inherit",
    val cacheSpeech: String = "inherit",
    val cellGapDp: Int? = null,
    val outerMarginDp: Int? = null,
)

/**
 * A feature-scoped native boundary around board sets, board editing, and the
 * shared board-session logic used by Android and iOS.
 *
 * Keep Koin out of this file: the constructor receives exactly the use cases
 * and services this feature needs. Suspend members throw only [NativeFailure]
 * or coroutine cancellation. Edits fail with [NativeFailureKind.NotFound] when
 * the Screen or Page is gone and [NativeFailureKind.Validation] when
 * [BoardSetUseCase] rejects them, for example because the Screen is locked.
 * Reads of a missing Page return nothing instead.
 */
class BoardsFacade(
    private val boardSetUseCase: BoardSetUseCase,
    private val boardRepository: BoardRepository,
    private val settingsUseCase: SettingsUseCase,
    private val boardSetSpeechCache: BoardSetSpeechCacheUseCase,
    private val shareService: ShareService,
    private val speechDocuments: SpeechDocumentSource,
    private val mediaUrlLoader: ObfMediaUrlLoader? = null,
    private val starterScreenInstaller: StarterScreenInstaller? = null,
    private val fileStorage: FileStorage? = null,
    private val boardImporter: BoardImportService? = null,
) {
    // --- BoardSet helpers ---
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun listBoardSets(): List<ObfBoardSet> = nativeCall { boardSetUseCase.listBoardSets() }
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun deleteBoardSet(id: String) = nativeCall {
        requireBoardSet(id)
        boardSetUseCase.deleteBoardSet(id)
    }
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun duplicateBoardSet(id: String): ObfBoardSet = nativeCall {
        requireBoardSet(id)
        boardSetUseCase.duplicateBoardSet(id).orRejected()
    }
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun toggleBoardSetLocked(id: String): ObfBoardSet = nativeCall {
        requireBoardSet(id)
        boardSetUseCase.toggleLocked(id).orRejected()
    }
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun updateBoardSetSentenceCaching(id: String, enabled: Boolean): ObfBoardSet = nativeCall {
        boardSetUseCase.setSentenceCaching(id, enabled) ?: throw NativeFailure(NativeFailureKind.NotFound)
    }

    /** Cache warming synthesizes with the cloud voice, so its failures are network failures. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun cacheAllBoardSetFields() = nativeCall(NativeFailureKind.Network) { boardSetSpeechCache.cacheAll() }
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun retryBoardSetSpeechCaching() =
        nativeCall(NativeFailureKind.Network) { boardSetSpeechCache.retryPending() }
    fun updateBoardSetSpeechCacheOnline(online: Boolean) = boardSetSpeechCache.setOnline(online)
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun touchBoardSet(id: String): ObfBoardSet = nativeCall {
        boardSetUseCase.touchBoardSet(id) ?: throw NativeFailure(NativeFailureKind.NotFound)
    }
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun createBoardSet(name: String, rows: Int, columns: Int, rootBoardName: String): ObfBoardSet =
        nativeCall { boardSetUseCase.createBoardSet(name, rows, columns, rootBoardName) }
    @Throws(NativeFailure::class)
    fun previewSpeech(name: String, text: String, paragraphsPerPage: Int): List<io.github.jdreioe.wingmate.domain.obf.SpeechImportPage> {
        if (paragraphsPerPage !in 1..io.github.jdreioe.wingmate.domain.obf.SpeechScreenImport.MAX_PARAGRAPHS_PER_PAGE) {
            throw NativeFailure(NativeFailureKind.Validation)
        }
        return io.github.jdreioe.wingmate.domain.obf.SpeechScreenImport.preview(name, text, paragraphsPerPage)
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun importSpeech(
        name: String, text: String, paragraphsPerPage: Int, previousLabel: String, nextLabel: String,
    ): ObfBoardSet = nativeCall {
        if (name.isBlank() || previewSpeech(name, text, paragraphsPerPage).isEmpty()) {
            throw NativeFailure(NativeFailureKind.Validation)
        }
        boardSetUseCase.importSpeech(name, text, paragraphsPerPage, previousLabel, nextLabel)
    }

    /** The text of a speech Screen for editing, or null when it is locked or no longer a plain speech. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun speechSource(id: String): SpeechScreenSource? = nativeCall { boardSetUseCase.speechSource(id) }

    /** Saves edited speech text into the same Screen; see [BoardSetUseCase.updateSpeech]. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun updateSpeech(
        id: String, edited: SpeechScreenSource, previousLabel: String, nextLabel: String, allowLostButtons: Boolean,
    ): SpeechUpdateResult = nativeCall {
        if (edited.name.isBlank() || previewSpeech(edited.name, edited.text, edited.paragraphsPerPage).isEmpty()) {
            throw NativeFailure(NativeFailureKind.Validation)
        }
        boardSetUseCase.updateSpeech(id, edited, previousLabel, nextLabel, allowLostButtons)
    }

    /**
     * Imports the `.obf` Page or `.obz` Screen at [path] as a new Screen. A file that cannot be
     * imported comes back as a [BoardSetImportStatus] and leaves nothing behind.
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun importBoardSet(path: String): BoardSetImportResult = nativeCall {
        val importer = boardImporter ?: return@nativeCall BoardSetImportResult(BoardSetImportStatus.FileUnreadable)
        when (val result = importer.importBoardSetFromPathResult(path)) {
            is BoardImportResult.Success -> BoardSetImportResult(BoardSetImportStatus.Success, result.boardSet)
            is BoardImportResult.Failure -> BoardSetImportResult(result.code.toImportStatus())
            // Only the file picker can cancel, and iOS picks the file itself.
            BoardImportResult.Cancelled -> BoardSetImportResult(BoardSetImportStatus.FileUnreadable)
        }
    }

    /** Creates an editable three-Page calculator Screen from [CalculatorBoardTemplate]. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun createCalculatorBoardSet(name: String): ObfBoardSet = nativeCall {
        boardSetUseCase.createCalculatorBoardSet(name)
    }

    /**
     * Speech text from the .docx at [path], to fill the speech import fields for preview.
     * Failures come back as [SpeechDocumentResult.Failed] rather than thrown.
     */
    @Throws(CancellationException::class)
    suspend fun speechFromDocxFile(path: String, fileName: String?): SpeechDocumentResult =
        speechDocuments.fromDocxFile(path, fileName)

    /** Speech text from a Google Docs link shared as "Anyone with the link"; failures are returned, not thrown. */
    @Throws(CancellationException::class)
    suspend fun speechFromLink(link: String): SpeechDocumentResult =
        speechDocuments.fromLink(link)

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun createKeyboardBoardSet(name: String, preset: String): ObfBoardSet = nativeCall {
        val locale = runCatching { settingsUseCase.get().primaryLanguage }.getOrNull()
        boardSetUseCase.createKeyboardBoardSet(
            name,
            if (preset.equals("alphabetical", ignoreCase = true)) KeyboardPreset.Alphabetical else KeyboardPreset.Qwerty,
            locale = locale,
        )
    }

    /**
     * Downloads and installs a starter vocabulary of [cells]×[cells] in [languageCode] (`en`, `da`, `de`).
     * Throws [NativeFailureKind.Network] when it cannot be downloaded or is unusable, and
     * [NativeFailureKind.Persistence] when it cannot be saved.
     */
    /** Downloads a starter vocabulary's Pages and returns its Home Page; throws [NativeFailureKind.Network] when offline. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun previewStarterScreen(cells: Int, languageCode: String): IosStarterScreenPreview =
        nativeCall(unexpected = NativeFailureKind.Network) {
            val installer = starterScreenInstaller ?: throw NativeFailure(NativeFailureKind.Network)
            val size = StarterScreenSize.entries.firstOrNull { it.cells == cells }
                ?: throw NativeFailure(NativeFailureKind.Validation)
            val language = StarterScreenLanguage.entries.firstOrNull { it.code == languageCode }
                ?: throw NativeFailure(NativeFailureKind.Validation)
            val preview = installer.preview(size, language) ?: throw NativeFailure(NativeFailureKind.Network)
            IosStarterScreenPreview(
                board = preview.home,
                cells = cellsFor(preview.home, settingsUseCase.get()),
                fields = fieldItemsFor(preview.home),
                pageCount = preview.pageCount,
                wordCount = preview.wordCount,
            )
        }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun installStarterScreen(cells: Int, languageCode: String): StarterScreenInstallResult.Installed =
        nativeCall(unexpected = NativeFailureKind.Network) {
            val installer = starterScreenInstaller ?: throw NativeFailure(NativeFailureKind.Network)
            val size = StarterScreenSize.entries.firstOrNull { it.cells == cells }
                ?: throw NativeFailure(NativeFailureKind.Validation)
            val language = StarterScreenLanguage.entries.firstOrNull { it.code == languageCode }
                ?: throw NativeFailure(NativeFailureKind.Validation)
            when (val result = installer.install(size, language)) {
                is StarterScreenInstallResult.Installed -> result
                StarterScreenInstallResult.DownloadFailed -> throw NativeFailure(NativeFailureKind.Network)
                is StarterScreenInstallResult.ImportFailed -> throw NativeFailure(
                    if (result.code == BoardImportErrorCode.PERSISTENCE_FAILED) NativeFailureKind.Persistence
                    else NativeFailureKind.Network
                )
            }
        }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun createBoard(boardSetId: String, name: String, rows: Int, columns: Int): ObfBoard = nativeCall {
        requireBoardSet(boardSetId)
        boardSetUseCase.createBoard(boardSetId, name, rows, columns).orRejected()
    }
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun createKeyboardBoard(
        boardSetId: String,
        name: String,
        rows: Int,
        columns: Int,
        layout: String,
    ): ObfBoard = nativeCall {
        requireBoardSet(boardSetId)
        boardSetUseCase.createBoard(
            boardSetId,
            name,
            rows,
            columns,
            ObfKeyboardLayout.entries.firstOrNull { it.wireValue == layout } ?: ObfKeyboardLayout.Qwerty,
        ).orRejected()
    }
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun renameBoardSet(boardSetId: String, name: String): ObfBoardSet = nativeCall {
        requireBoardSet(boardSetId)
        boardSetUseCase.renameBoardSet(boardSetId, name).orRejected()
    }
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun renameBoard(boardSetId: String, boardId: String, name: String): ObfBoard = nativeCall {
        requireBoardInSet(boardSetId, boardId)
        boardSetUseCase.renameBoard(boardSetId, boardId, name).orRejected()
    }
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun resizeBoard(boardSetId: String, boardId: String, rows: Int, columns: Int): ObfBoard = nativeCall {
        requireBoardInSet(boardSetId, boardId)
        boardSetUseCase.resizeBoard(boardSetId, boardId, rows, columns).orRejected()
    }
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun setRootBoard(boardSetId: String, boardId: String): ObfBoardSet = nativeCall {
        requireBoardInSet(boardSetId, boardId)
        boardSetUseCase.setRootBoard(boardSetId, boardId).orRejected()
    }

    /** Fails with [NativeFailureKind.Validation] for a locked Screen, its start Page, or its last Page. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun deleteBoard(boardSetId: String, boardId: String): ObfBoardSet = nativeCall {
        requireBoardInSet(boardSetId, boardId)
        boardSetUseCase.deleteBoard(boardSetId, boardId).orRejected()
    }

    /** Export problems are [BoardSetExportStatus]es; only storage failures throw. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun shareBoardSetAsObz(id: String): BoardSetExportResult = nativeCall {
        val boardSet = boardSetUseCase.getBoardSet(id)
            ?: return@nativeCall BoardSetExportResult(BoardSetExportStatus.NotFound)
        when (val export = boardSetUseCase.exportBoardSetAsObzResult(id)) {
            is ObzExportResult.Success -> {
                val fileName = "${boardSet.name}.obz"
                val shared = try {
                    shareService.shareFile(fileName, export.bytes)
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    false
                }
                BoardSetExportResult(
                    if (shared) BoardSetExportStatus.Success else BoardSetExportStatus.ShareFailure,
                    fileName,
                )
            }
            is ObzExportResult.Failure -> {
                OperationalLogger.warn("boards.export_obz", "failed", count = export.resources.size)
                BoardSetExportResult(BoardSetExportStatus.ExportFailure)
            }
        }
    }

    /** Exports a Screen directly as a Smartbox Grid 3 `.gridset` archive and opens the share sheet. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun shareBoardSetAsGridset(id: String): BoardSetExportResult = nativeCall {
        val boardSet = boardSetUseCase.getBoardSet(id)
            ?: return@nativeCall BoardSetExportResult(BoardSetExportStatus.NotFound)
        val settings = settingsUseCase.get()
        val urlLoader = mediaUrlLoader
        when (
            val export = boardSetUseCase.exportBoardSetAsGridsetResult(
                boardSetId = id,
                appSettings = settings,
                loadUrl = urlLoader?.let { loader -> { url -> loader.load(url) } },
            )
        ) {
            is GridsetExportResult.Success -> {
                val fileName = GridsetExporter.sanitizeExportFileName(boardSet.name, "gridset")
                val shared = try {
                    shareService.shareFile(fileName, export.bytes)
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    false
                }
                BoardSetExportResult(
                    if (shared) BoardSetExportStatus.Success else BoardSetExportStatus.ShareFailure,
                    fileName,
                )
            }
            is GridsetExportResult.Failure -> {
                OperationalLogger.warn("boards.export_gridset", "failed")
                BoardSetExportResult(BoardSetExportStatus.ExportFailure)
            }
        }
    }

    // --- Swift-friendly board helpers ---
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun getBoard(id: String): ObfBoard? = nativeCall { boardRepository.getBoard(id) }

    /**
     * Returns trimmed display names for the requested [ids] in one call, reading only the
     * lightweight board-name index when supported by [BoardRepository].
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun boardNames(ids: List<String>): Map<String, String> = nativeCall {
        boardRepository.getBoardNames(ids)
    }

    /**
     * Resolve the effective board settings for the given board id, applying app-level
     * defaults, then screen overrides, then page overrides (shared with Android).
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun resolveBoardSettings(boardId: String): IosResolvedBoardSettings = nativeCall {
        resolvedSettingsFor(boardId, boardRepository.getBoard(boardId), settingsUseCase.get())
    }

    /**
     * Read the Page once and derive its resolved settings, Buttons, and field spans from
     * that same board. Returns null when the Page no longer exists.
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun loadBoardSnapshot(boardId: String): IosBoardSnapshot? = nativeCall {
        val board = boardRepository.getBoard(boardId) ?: return@nativeCall null
        val settings = settingsUseCase.get()
        IosBoardSnapshot(
            board = board,
            settings = resolvedSettingsFor(boardId, board, settings),
            cells = cellsFor(board, settings),
            fieldItems = fieldItemsFor(board),
        )
    }

    private suspend fun resolvedSettingsFor(
        boardId: String,
        board: ObfBoard?,
        settings: Settings,
    ): IosResolvedBoardSettings {
        val screenOverrides = boardSetUseCase.listBoardSets()
            .firstOrNull { set -> set.boardIds.contains(boardId) }
            ?.screenSettings ?: BoardSettingsOverrides()
        val pageOverrides = board?.pageSettingsOverrides() ?: BoardSettingsOverrides()
        val resolved = resolveBoardSettings(
            appShowLabels = settings.showLabels,
            appShowSymbols = settings.showSymbols,
            appLabelAtTop = settings.labelAtTop,
            appShowMessageBar = settings.boardShowMessageBar,
            appShowSpeakButton = settings.boardShowSpeakButton,
            appMessageBarEditable = settings.boardMessageBarEditable,
            appActivationBehavior = settings.boardActivationBehavior,
            appReturnBehavior = settings.boardReturnBehavior,
            screen = screenOverrides,
            page = pageOverrides,
        )
        return IosResolvedBoardSettings(
            showLabels = resolved.showLabels,
            showSymbols = resolved.showSymbols,
            labelAtTop = resolved.labelAtTop,
            showMessageBar = resolved.showMessageBar,
            showSpeakButton = resolved.showSpeakButton,
            messageBarEditable = resolved.messageBarEditable,
            activationBehavior = resolved.activationBehavior.name,
            returnBehavior = resolved.returnBehavior.name,
            speechPolicy = resolved.speechPolicy?.name,
            messageBarActions = resolved.messageBarActions.map { it.name },
            cellGapDp = resolved.cellGapDp,
            outerMarginDp = resolved.outerMarginDp,
        )
    }

    fun boardKeyboardLayout(board: ObfBoard): String? = board.keyboardLayout?.wireValue

    fun boardUsesSpellingMode(board: ObfBoard): Boolean = board.spellingMode

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun listBoardCells(boardId: String): List<IosBoardCell> = nativeCall {
        val board = boardRepository.getBoard(boardId) ?: return@nativeCall emptyList()
        cellsFor(board, settingsUseCase.get())
    }

    private fun cellsFor(board: ObfBoard, settings: Settings): List<IosBoardCell> {
        val grid = board.grid ?: return emptyList()
        val buttons = board.buttons.associateBy { it.id }
        val images = board.images.associateBy { it.id }
        val locale = settings.primaryLanguage
        return grid.order.flatMapIndexed { row, columns ->
            columns.mapIndexedNotNull { col, buttonId ->
                val id = buttonId ?: return@mapIndexedNotNull null
                val button = buttons[id] ?: return@mapIndexedNotNull null
                val localizedLabel = resolveObfLocalizedString(board.strings, locale, button.label)
                IosBoardCell(
                    row, col, id,
                    localizedLabel,
                    resolveObfLocalizedString(board.strings, locale, button.vocalization),
                    button.backgroundColor,
                    button.resolvedBackgroundColor(
                        settings.wordTypeColorScheme,
                        board.locale ?: locale,
                        localizedLabel,
                    ),
                    button.wordType?.wireValue,
                    button.borderColor, button.loadBoard?.id,
                    button.imageId, images[button.imageId]?.displayUrl(), button.hidden,
                    button.resolvedActions(),
                    button.soundId,
                    board.sounds.firstOrNull { it.id == button.soundId }?.playableUrl(),
                    board.sounds.firstOrNull { it.id == button.soundId }?.path,
                    button.shape.wireValue,
                    button.locale,
                    button.mathMode,
                    button.alternateActions.map { alt ->
                        IosAlternateButtonAction(
                            trigger = alt.trigger.wireValue,
                            label = resolveObfLocalizedString(board.strings, locale, alt.label),
                            vocalization = resolveObfLocalizedString(board.strings, locale, alt.vocalization),
                            linkedBoardId = alt.loadBoard?.id,
                            actions = alt.resolvedActions(),
                        )
                    },
                )
            }
        }
    }

    // --- Grid span / merge operations (shared with Android via core/domain) ---
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun listBoardFieldItems(boardId: String): List<IosBoardFieldItem> = nativeCall {
        val board = boardRepository.getBoard(boardId) ?: return@nativeCall emptyList()
        fieldItemsFor(board)
    }

    private fun fieldItemsFor(board: ObfBoard): List<IosBoardFieldItem> {
        val grid = board.grid ?: return emptyList()
        return grid.fieldItems().map { field ->
            IosBoardFieldItem(
                row = field.row,
                column = field.column,
                rowSpan = field.rowSpan,
                columnSpan = field.columnSpan,
                buttonId = field.buttonId,
            )
        }
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun availableFieldSpans(boardId: String, row: Int, col: Int): List<IosGridFieldSpan> = nativeCall {
        val board = boardRepository.getBoard(boardId) ?: return@nativeCall emptyList()
        val grid = board.grid ?: return@nativeCall emptyList()
        grid.availableFieldSpansAt(row, col).map { span ->
            IosGridFieldSpan(rows = span.rows, columns = span.columns)
        }
    }

    /**
     * Grow/shrink the field at [row], [col] to [rowSpan] x [columnSpan]. Fails with
     * [NativeFailureKind.Validation] when there is no Button there or the span
     * does not fit; a span that is already set changes nothing.
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun resizeBoardField(boardId: String, row: Int, col: Int, rowSpan: Int, columnSpan: Int) = nativeCall {
        val board = requireBoard(boardId)
        val grid = board.grid.orRejected()
        val buttonId = grid.order.getOrNull(row)?.getOrNull(col).orRejected()
        val resized = grid.withFieldSpan(row, col, buttonId, rowSpan, columnSpan).orRejected()
        if (resized != grid) {
            boardRepository.saveBoard(board.copy(grid = resized))
            touchContainingBoardSet(boardId)
        }
    }

    /**
     * Move the Button at [fromRow], [fromCol] onto [toRow], [toCol].
     * An empty cell receives the Button and keeps its span. Another Button swaps
     * places when both spans fit. Returns false when the move would overlap or
     * leave the page, and leaves the grid unchanged.
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun moveBoardField(boardId: String, fromRow: Int, fromCol: Int, toRow: Int, toCol: Int): Boolean = nativeCall {
        val board = requireBoard(boardId)
        val grid = board.grid.orRejected()
        val moved = grid.moveOrSwapField(fromRow, fromCol, toRow, toCol) ?: return@nativeCall false
        if (moved != grid) {
            boardRepository.saveBoard(board.copy(grid = moved))
            touchContainingBoardSet(boardId)
        }
        true
    }

    // --- Shared board-session logic ---
    fun nGramPredictionInsertion(sentence: String, suggestion: String): String =
        io.github.jdreioe.wingmate.domain.obf.nGramPredictionInsertion(sentence, suggestion)

    fun boardReturnBehavior(
        behavior: String,
        currentBoardId: String?,
        boardStack: List<String>,
        rootBoardId: String,
        stayOnCurrentPage: Boolean = false,
    ): IosBoardReturnResult {
        val (boardId, stack) = applyBoardReturnBehavior(
            behavior.toBoardReturnBehavior(),
            currentBoardId,
            boardStack,
            rootBoardId,
            stayOnCurrentPage = stayOnCurrentPage,
        )
        return IosBoardReturnResult(boardId = boardId, boardStack = stack)
    }

    fun canStayOnCurrentPage(
        behavior: String,
        currentBoardId: String?,
        boardStack: List<String>,
        rootBoardId: String,
    ): Boolean = io.github.jdreioe.wingmate.domain.obf.canStayOnCurrentPage(
        behavior = behavior.toBoardReturnBehavior(),
        currentBoardId = currentBoardId,
        boardStack = boardStack,
        rootBoardId = rootBoardId,
    )

    fun boardButtonIsVisible(hidden: Boolean, isEditMode: Boolean, showHiddenButtons: Boolean): Boolean =
        !hidden || isEditMode || showHiddenButtons

    fun boardFieldFontScale(rowSpan: Int, columnSpan: Int): Float =
        fieldFontScale(rowSpan, columnSpan)

    /** Fails with [NativeFailureKind.Validation] when [row], [col] is outside the Page's grid. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun upsertBoardCellButton(
        boardId: String, row: Int, col: Int, label: String?, vocalization: String?,
        backgroundColor: String?, borderColor: String?, linkedBoardId: String?,
        imageUrl: String?, clearImage: Boolean, actions: List<String>, wordType: String?,
        applyAppearance: Boolean = false,
        hidden: Boolean = false,
        shape: String? = null,
        language: String? = null,
        mathMode: Boolean = false,
        recordingPath: String? = null,
        clearRecording: Boolean = false,
        applyAlternateActions: Boolean = false,
        alternateActions: List<IosAlternateButtonAction> = emptyList(),
    ): ObfBoard = nativeCall {
        val board = requireBoard(boardId)
        val grid = board.cellGrid(row, col)
        val existingId = grid.order[row][col]
        val existing = board.buttons.firstOrNull { it.id == existingId }
        val buttonId = existingId ?: "btn-${kotlin.random.Random.nextLong().toString().replace('-', '0')}"
        var imageId = if (clearImage) null else existing?.imageId
        var images = board.images
        if (!imageUrl.isNullOrBlank()) {
            // The editor sends back the picture it was shown. Keep the stored image then: it holds
            // the offline file and the licence.
            if (images.firstOrNull { it.id == imageId }?.displayUrl() != imageUrl) {
                // Another Button may show the same stored image and must keep it.
                val shared = board.buttons.any { it.id != buttonId && it.imageId == imageId }
                if (imageId == null || shared) {
                    imageId = "img-${kotlin.random.Random.nextLong().toString().replace('-', '0')}"
                }
                images = images.filterNot { it.id == imageId } + ObfImage(id = imageId, url = imageUrl)
            }
        }
        var soundId = existing?.soundId
        var sounds = board.sounds
        if (applyAppearance) {
            val normalizedRecording = recordingPath?.trim()?.takeIf(String::isNotEmpty)
            when {
                clearRecording -> soundId = null
                normalizedRecording != null && soundId != null -> sounds = sounds.map { sound ->
                    if (sound.id == soundId) sound.copy(path = normalizedRecording, url = null, data = null, dataUrl = null) else sound
                }
                normalizedRecording != null -> {
                    val created = "sound-${kotlin.random.Random.nextLong().toString().replace('-', '0')}"
                    soundId = created
                    sounds = sounds + ObfSound(id = created, contentType = "audio/mp4", path = normalizedRecording)
                }
            }
        }
        var button = (existing ?: ObfButton(id = buttonId)).copy(
            label = label, vocalization = vocalization,
            imageId = imageId, backgroundColor = backgroundColor, borderColor = borderColor,
            loadBoard = linkedBoardId?.let { ObfLoadBoard(id = it) },
            action = actions.singleOrNull(),
            actions = if (actions.size > 1) actions else emptyList(),
            hidden = if (applyAppearance) hidden else existing?.hidden ?: false,
            locale = if (applyAppearance) language?.trim()?.takeIf(String::isNotEmpty) else existing?.locale,
            soundId = soundId,
        )
        if (applyAppearance) {
            button = button
                .withMathMode(mathMode)
                .withShape(ObfButtonShape.entries.firstOrNull { it.wireValue == shape } ?: ObfButtonShape.Rounded)
        }
        button = button.withWordType(wordType?.let { value -> WordType.entries.firstOrNull { it.wireValue == value } })
        if (applyAlternateActions) {
            val mappedAlternates = alternateActions.mapNotNull { entry ->
                val trigger = ButtonActionTrigger.fromWireValue(entry.trigger) ?: return@mapNotNull null
                val cleanActions = entry.actions
                    .mapNotNull { raw ->
                        if (raw.startsWith("+")) raw.takeIf { it.length > 1 }
                        else raw.trim().takeIf { it.isNotEmpty() }
                    }
                    .distinct()
                AlternateButtonAction(
                    trigger = trigger,
                    label = entry.label,
                    vocalization = entry.vocalization,
                    loadBoard = entry.linkedBoardId?.trim()?.takeIf(String::isNotEmpty)?.let { ObfLoadBoard(id = it) },
                    action = cleanActions.singleOrNull(),
                    actions = if (cleanActions.size > 1) cleanActions else emptyList(),
                )
            }
            button = button.withAlternateActions(mappedAlternates)
        }
        val buttons = board.buttons.filterNot { it.id == buttonId } + button
        val order = grid.order.mapIndexed { r, columns ->
            columns.mapIndexed { c, id -> if (r == row && c == col) buttonId else id }
        }
        val usedImageIds = board.usedImageIds(buttons)
        val usedSoundIds = buttons.mapNotNull { it.soundId }.toSet()
        board.copy(
            buttons = buttons,
            images = images.filter { it.id in usedImageIds },
            sounds = sounds.filter { it.id in usedSoundIds },
            grid = grid.copy(order = order),
        ).also {
            boardRepository.saveBoard(it)
            touchContainingBoardSet(it.id)
            boardSetSpeechCache.cacheField(it, button)
        }
    }

    /** Fails with [NativeFailureKind.Validation] when [row], [col] is outside the Page's grid. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun clearBoardCellButton(boardId: String, row: Int, col: Int): ObfBoard = nativeCall {
        val board = requireBoard(boardId)
        val grid = board.cellGrid(row, col)
        val removedId = grid.order[row][col]
        val order = grid.order.mapIndexed { r, columns ->
            columns.mapIndexed { c, id -> if (r == row && c == col) null else id }
        }
        val stillUsed = order.flatten().toSet()
        val buttons = board.buttons.filter { it.id != removedId || it.id in stillUsed }
        val usedImages = board.usedImageIds(buttons)
        board.copy(buttons = buttons, images = board.images.filter { it.id in usedImages }, grid = grid.copy(order = order))
            .also {
                boardRepository.saveBoard(it)
                touchContainingBoardSet(boardId)
            }
    }

    /** Toggles [ObfButton.hidden] on one Button in [boardId], preserving grid positions. Rejects locked Screens. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun toggleButtonHidden(boardSetId: String, boardId: String, buttonId: String): ObfBoard = nativeCall {
        val graph = boardSetUseCase.loadBoardSetGraph(boardSetId) ?: throw NativeFailure(NativeFailureKind.NotFound)
        if (graph.boardSet.isLocked) throw NativeFailure(NativeFailureKind.Validation)
        if (boardId !in graph.boardSet.boardIds) throw NativeFailure(NativeFailureKind.NotFound)
        val updated = io.github.jdreioe.wingmate.domain.obf.toggleDraftButtonHidden(graph, boardId, buttonId)
        val board = updated.boardsById[boardId] ?: throw NativeFailure(NativeFailureKind.NotFound)
        if (updated != graph) {
            boardRepository.saveBoard(board)
            boardSetUseCase.touchBoardSet(boardSetId)
        }
        board
    }

    /** Sets [ObfButton.hidden] on every Button in [boardId]. Rejects locked Screens. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun setPageButtonsHidden(boardSetId: String, boardId: String, hidden: Boolean): ObfBoard = nativeCall {
        val graph = boardSetUseCase.loadBoardSetGraph(boardSetId) ?: throw NativeFailure(NativeFailureKind.NotFound)
        if (graph.boardSet.isLocked) throw NativeFailure(NativeFailureKind.Validation)
        if (boardId !in graph.boardSet.boardIds) throw NativeFailure(NativeFailureKind.NotFound)
        val updated = io.github.jdreioe.wingmate.domain.obf.setDraftPageButtonsHidden(graph, boardId, hidden)
        val board = updated.boardsById[boardId] ?: throw NativeFailure(NativeFailureKind.NotFound)
        if (updated != graph) {
            boardRepository.saveBoard(board)
            boardSetUseCase.touchBoardSet(boardSetId)
        }
        board
    }

    /**
     * Sets [ObfButton.hidden] on every Button across all Pages in [boardSetId]. Rejects locked Screens.
     * Every changed Page is written in one [BoardRepository.saveBoards] batch, so the change lands
     * (and can later be undone) as a single step and a failed write never leaves some Pages changed.
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun setScreenButtonsHidden(boardSetId: String, hidden: Boolean): Boolean = nativeCall {
        val graph = boardSetUseCase.loadBoardSetGraph(boardSetId) ?: throw NativeFailure(NativeFailureKind.NotFound)
        if (graph.boardSet.isLocked) throw NativeFailure(NativeFailureKind.Validation)
        val updated = io.github.jdreioe.wingmate.domain.obf.setDraftScreenButtonsHidden(graph, hidden)
        if (updated == graph) return@nativeCall false
        val before = graph.boardsById
        boardRepository.saveBoards(updated.boards.filter { it != before[it.id] })
        boardSetUseCase.touchBoardSet(boardSetId)
        true
    }

    /** Button and hidden-Button counts for [boardId] and its whole Screen, shown before a bulk visibility change. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun buttonVisibilitySummary(boardSetId: String, boardId: String): ButtonVisibilitySummary = nativeCall {
        val graph = boardSetUseCase.loadBoardSetGraph(boardSetId) ?: throw NativeFailure(NativeFailureKind.NotFound)
        val page = graph.boardsById[boardId]
            ?.takeIf { boardId in graph.boardSet.boardIds }
            ?: throw NativeFailure(NativeFailureKind.NotFound)
        val screenButtons = graph.boards.flatMap { it.buttons }
        ButtonVisibilitySummary(
            pageButtons = page.buttons.size,
            pageHidden = page.buttons.count { it.hidden },
            screenPages = graph.boards.size,
            screenButtons = screenButtons.size,
            screenHidden = screenButtons.count { it.hidden },
        )
    }

    /** Marks the Screen as edited so linked remote storage receives the change automatically. */
    private suspend fun touchContainingBoardSet(boardId: String) {
        boardSetUseCase.listBoardSets()
            .firstOrNull { boardId in it.boardIds }
            ?.let { boardSetUseCase.touchBoardSet(it.id) }
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun setBoardBackgroundColor(
        boardSetId: String,
        boardId: String,
        backgroundColor: String?,
    ): ObfBoard = nativeCall {
        requireBoardInSet(boardSetId, boardId)
        requireBoard(boardId)
            .copy(backgroundColor = backgroundColor?.trim()?.takeIf(String::isNotEmpty))
            .also {
                boardRepository.saveBoard(it)
                boardSetUseCase.touchBoardSet(boardSetId)
            }
    }

    fun backgroundImageUrl(board: ObfBoard): String? {
        val image = board.images.firstOrNull { it.id == board.backgroundImage?.imageId } ?: return null
        return image.displayUrl()
    }

    /** The picture as a URL the native UI can load: embedded first, then the offline file, then the web. */
    private fun ObfImage.displayUrl(): String? = obfImageSources(this).firstNotNullOfOrNull { source ->
        when (source) {
            is ObfMediaSource.Data ->
                if (source.value.startsWith("data:")) source.value
                else "data:${contentType ?: "image/png"};base64,${source.value}"
            is ObfMediaSource.Url -> source.value
            is ObfMediaSource.Path -> fileStorage?.urlFor(source.value)
            is ObfMediaSource.Symbol -> null
        }
    }

    fun backgroundImageFit(board: ObfBoard): String = board.backgroundImage?.fit?.name ?: "Fill"

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun setBoardBackgroundImage(boardSetId: String, boardId: String, imageUrl: String?, fit: String): ObfBoard = nativeCall {
        val set = requireBoardSet(boardSetId)
        if (set.isLocked) throw NativeFailure(NativeFailureKind.Validation)
        requireBoardInSet(boardSetId, boardId)
        val board = requireBoard(boardId)
        val image = imageUrl?.let { ObfImage(id = board.backgroundImage?.imageId ?: "background-${kotlin.random.Random.nextLong()}", url = it) }
        board.withBackgroundImage(image, PageBackgroundFit.entries.firstOrNull { it.name == fit } ?: PageBackgroundFit.Fill)
            .also {
                boardRepository.saveBoard(it)
                boardSetUseCase.touchBoardSet(boardSetId)
            }
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun boardSettingsDraft(boardSetId: String, boardId: String, forPage: Boolean): IosBoardSettingsDraft = nativeCall {
        val graph = boardSetUseCase.loadBoardSetGraph(boardSetId) ?: throw NativeFailure(NativeFailureKind.NotFound)
        if (boardId !in graph.boardSet.boardIds) throw NativeFailure(NativeFailureKind.NotFound)
        val overrides = if (forPage) {
            graph.boardsById[boardId]?.pageSettingsOverrides() ?: BoardSettingsOverrides()
        } else {
            graph.boardSet.screenSettings
        }
        overrides.toDraft()
    }

    /** Writes one inheritance level. `inherit` clears that override. A locked Screen is rejected. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun updateBoardSettings(
        boardSetId: String,
        boardId: String,
        forPage: Boolean,
        showLabels: String,
        showSymbols: String,
        labelAtTop: String,
        showMessageBar: String,
        showSpeakButton: String,
        messageBarEditable: String,
        activationBehavior: String,
        returnBehavior: String,
        cacheSpeech: String,
        cellGapDp: Int? = null,
        outerMarginDp: Int? = null,
    ) = nativeCall {
        val graph = boardSetUseCase.loadBoardSetGraph(boardSetId) ?: throw NativeFailure(NativeFailureKind.NotFound)
        if (graph.boardSet.isLocked) throw NativeFailure(NativeFailureKind.Validation)
        if (boardId !in graph.boardSet.boardIds) throw NativeFailure(NativeFailureKind.NotFound)
        val current = if (forPage) {
            graph.boardsById[boardId]?.pageSettingsOverrides()
        } else {
            graph.boardSet.screenSettings
        } ?: BoardSettingsOverrides()
        val overrides = BoardSettingsOverrides(
            showLabels = showLabels.toOptionalBoolean(),
            showSymbols = showSymbols.toOptionalBoolean(),
            labelAtTop = labelAtTop.toOptionalBoolean(),
            showMessageBar = showMessageBar.toOptionalBoolean(),
            showSpeakButton = showSpeakButton.toOptionalBoolean(),
            messageBarEditable = messageBarEditable.toOptionalBoolean(),
            activationBehavior = activationBehavior.toActivation(),
            returnBehavior = returnBehavior.toReturnBehavior(),
            cacheSpeech = cacheSpeech.toOptionalBoolean(),
            // Not part of this form: Prepared Speech sets the policy and the Screen edits its bar buttons.
            speechPolicy = current.speechPolicy,
            messageBarActions = current.messageBarActions,
            cellGapDp = cellGapDp?.coerceIn(0, MAX_KEYGUARD_CELL_GAP_DP),
            outerMarginDp = outerMarginDp?.coerceIn(0, MAX_KEYGUARD_OUTER_MARGIN_DP),
        )
        val updated = if (forPage) {
            val board = graph.boardsById[boardId] ?: throw NativeFailure(NativeFailureKind.NotFound)
            graph.copy(boards = graph.boards.map { current ->
                if (current.id == board.id) current.withPageSettingsOverrides(overrides) else current
            })
        } else {
            graph.copy(boardSet = graph.boardSet.copy(screenSettings = overrides))
        }
        boardSetUseCase.saveBoardSetGraph(updated).getOrElse { throw NativeFailure(NativeFailureKind.Persistence) }
    }

    /**
     * Sets the Screen's message bar buttons, in order. Takes [MessageBarAction] names;
     * unknown names are rejected, and duplicates or more than four are dropped.
     * An empty list means no buttons; `null` restores the defaults from the speak setting.
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun updateMessageBarActions(boardSetId: String, actions: List<String>?) = nativeCall {
        val graph = boardSetUseCase.loadBoardSetGraph(boardSetId) ?: throw NativeFailure(NativeFailureKind.NotFound)
        if (graph.boardSet.isLocked) throw NativeFailure(NativeFailureKind.Validation)
        val parsed = actions?.map { name ->
            MessageBarAction.entries.firstOrNull { it.name == name } ?: throw NativeFailure(NativeFailureKind.Validation)
        }?.distinct()?.take(MAX_MESSAGE_BAR_ACTIONS)
        val screen = graph.boardSet.screenSettings.copy(messageBarActions = parsed)
        boardSetUseCase.saveBoardSetGraph(graph.copy(boardSet = graph.boardSet.copy(screenSettings = screen)))
            .getOrElse { throw NativeFailure(NativeFailureKind.Persistence) }
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun printedPages(boardSetId: String, locale: String?): List<PrintedPage> = nativeCall {
        printableScreen(boardSetUseCase.loadBoardSetGraph(boardSetId) ?: throw NativeFailure(NativeFailureKind.NotFound), locale)
            .map { page ->
                page.copy(cells = page.cells.map { cell -> cell.copy(image = cell.image?.let { it.copy(url = it.displayUrl()) }) })
            }
    }

    /**
     * Searches the persisted Screen for Buttons matching [query] and returns shortest
     * navigation paths from [currentBoardId] (falling back to the starting Page when unreachable).
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun findWords(
        boardSetId: String,
        query: String,
        currentBoardId: String?,
        includeHidden: Boolean = false,
    ): List<IosWordFinderMatch> = nativeCall {
        val graph = boardSetUseCase.loadBoardSetGraph(boardSetId) ?: return@nativeCall emptyList()
        val locale = settingsUseCase.get().primaryLanguage
        findWordsInGraph(
            graph = graph,
            query = query,
            currentBoardId = currentBoardId,
            locale = locale,
            includeHidden = includeHidden,
        )
    }

    /**
     * Searches an in-memory Screen [graph] directly (used by Android Edit mode so unsaved
     * draft changes are searchable immediately).
     */
    fun findWordsInGraph(
        graph: BoardSetGraph,
        query: String,
        currentBoardId: String?,
        locale: String?,
        includeHidden: Boolean = false,
    ): List<IosWordFinderMatch> = graph.findWords(
        query = query,
        currentBoardId = currentBoardId,
        locale = locale,
        includeHidden = includeHidden,
    ).map(WordFinderMatch::toIosWordFinderMatch)

    private suspend fun requireBoardSet(id: String): ObfBoardSet =
        boardSetUseCase.getBoardSet(id) ?: throw NativeFailure(NativeFailureKind.NotFound)

    private suspend fun requireBoardInSet(boardSetId: String, boardId: String) {
        if (boardId !in requireBoardSet(boardSetId).boardIds) throw NativeFailure(NativeFailureKind.NotFound)
    }

    private suspend fun requireBoard(id: String): ObfBoard =
        boardRepository.getBoard(id) ?: throw NativeFailure(NativeFailureKind.NotFound)
}

/** The Page's grid when [row], [col] lies inside it. */
private fun ObfBoard.cellGrid(row: Int, col: Int): ObfGrid {
    val grid = this.grid.orRejected()
    if (row !in 0 until grid.rows || col !in 0 until grid.columns) throw NativeFailure(NativeFailureKind.Validation)
    return grid
}

/** A null from a shared rule that refused the change. Check existence first so null only means refusal. */
private fun <T : Any> T?.orRejected(): T = this ?: throw NativeFailure(NativeFailureKind.Validation)

private fun String.toBoardReturnBehavior(): BoardReturnBehavior =
    when (this) {
        "Previous" -> BoardReturnBehavior.Previous
        "StartPage" -> BoardReturnBehavior.StartPage
        else -> BoardReturnBehavior.Stay
    }

private fun ObfSound.playableUrl(): String? =
    dataUrl ?: data?.let { "data:audio;base64,$it" } ?: url ?: path?.let { stored ->
        if (stored.contains("://")) stored else "file://$stored"
    }

private fun BoardImportErrorCode.toImportStatus(): BoardSetImportStatus = when (this) {
    BoardImportErrorCode.FILE_UNREADABLE -> BoardSetImportStatus.FileUnreadable
    BoardImportErrorCode.MALFORMED_JSON -> BoardSetImportStatus.NotABoard
    BoardImportErrorCode.MALFORMED_ARCHIVE -> BoardSetImportStatus.Damaged
    BoardImportErrorCode.INVALID_MANIFEST, BoardImportErrorCode.INVALID_GRAPH -> BoardSetImportStatus.Incomplete
    BoardImportErrorCode.UNSAFE_ENTRY_NAME, BoardImportErrorCode.DUPLICATE_ENTRY -> BoardSetImportStatus.UnsafeEntry
    BoardImportErrorCode.ENCRYPTED_ENTRY -> BoardSetImportStatus.Encrypted
    BoardImportErrorCode.TOO_MANY_ENTRIES,
    BoardImportErrorCode.JSON_ENTRY_TOO_LARGE,
    BoardImportErrorCode.MEDIA_ENTRY_TOO_LARGE,
    BoardImportErrorCode.ARCHIVE_TOO_LARGE,
    BoardImportErrorCode.COMPRESSION_RATIO_EXCEEDED -> BoardSetImportStatus.TooLarge
    BoardImportErrorCode.MEDIA_UNRESOLVED -> BoardSetImportStatus.MediaMissing
    BoardImportErrorCode.PERSISTENCE_FAILED, BoardImportErrorCode.SCREEN_CHANGED -> BoardSetImportStatus.NotSaved
}

private fun BoardSettingsOverrides.toDraft(): IosBoardSettingsDraft = IosBoardSettingsDraft(
    showLabels = showLabels.choice(),
    showSymbols = showSymbols.choice(),
    labelAtTop = labelAtTop.choice(),
    showMessageBar = showMessageBar.choice(),
    showSpeakButton = showSpeakButton.choice(),
    messageBarEditable = messageBarEditable.choice(),
    activationBehavior = activationBehavior?.name ?: "inherit",
    returnBehavior = returnBehavior?.name ?: "inherit",
    cacheSpeech = cacheSpeech.choice(),
    cellGapDp = cellGapDp,
    outerMarginDp = outerMarginDp,
)

private fun Boolean?.choice(): String = when (this) {
    null -> "inherit"
    true -> "on"
    false -> "off"
}

private fun String.toOptionalBoolean(): Boolean? = when (this) {
    "on" -> true
    "off" -> false
    else -> null
}

private fun String.toActivation(): BoardActivationBehavior? = when (this) {
    "SpeakAndAdd" -> BoardActivationBehavior.SpeakAndAdd
    "AddOnly" -> BoardActivationBehavior.AddOnly
    "SpeakOnly" -> BoardActivationBehavior.SpeakOnly
    else -> null
}

private fun String.toReturnBehavior(): BoardReturnBehavior? = when (this) {
    "Stay" -> BoardReturnBehavior.Stay
    "Previous" -> BoardReturnBehavior.Previous
    "StartPage" -> BoardReturnBehavior.StartPage
    else -> null
}

private fun WordFinderStep.toIosWordFinderStep(): IosWordFinderStep = IosWordFinderStep(
    boardId = boardId,
    boardName = boardName,
    buttonId = buttonId,
    buttonLabel = buttonLabel,
    targetBoardId = targetBoardId,
    isHidden = isHidden,
)

private fun WordFinderMatch.toIosWordFinderMatch(): IosWordFinderMatch = IosWordFinderMatch(
    targetBoardId = targetBoardId,
    targetBoardName = targetBoardName,
    buttonId = buttonId,
    label = label,
    vocalization = vocalization,
    isHidden = isHidden,
    startsFromRoot = startsFromRoot,
    steps = steps.map(WordFinderStep::toIosWordFinderStep),
    formattedPath = formattedPath(),
)
