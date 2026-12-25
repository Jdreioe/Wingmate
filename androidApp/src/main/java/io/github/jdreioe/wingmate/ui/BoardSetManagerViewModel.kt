package io.github.jdreioe.wingmate.ui

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.application.BoardSetSpeechCacheUseCase
import io.github.jdreioe.wingmate.application.BoardSetUseCase
import io.github.jdreioe.wingmate.application.RemoteScreenActions
import io.github.jdreioe.wingmate.application.EditingAccessController
import io.github.jdreioe.wingmate.application.KeyboardPreset
import io.github.jdreioe.wingmate.application.StarterScreenInstallResult
import io.github.jdreioe.wingmate.application.StarterScreenInstaller
import io.github.jdreioe.wingmate.application.StarterScreenLanguage
import io.github.jdreioe.wingmate.application.StarterScreenSize
import io.github.jdreioe.wingmate.domain.SettingsRepository
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentFailure
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentResult
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentSource
import io.github.jdreioe.wingmate.domain.obf.SpeechScreenImport
import io.github.jdreioe.wingmate.domain.obf.SpeechScreenSource
import io.github.jdreioe.wingmate.domain.obf.SpeechUpdateResult
import io.github.jdreioe.wingmate.domain.obf.ScreenKind
import io.github.jdreioe.wingmate.infrastructure.BoardImportErrorCode
import io.github.jdreioe.wingmate.infrastructure.BoardImportResult
import io.github.jdreioe.wingmate.infrastructure.BoardImportService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.Locale

enum class BoardWorkspaceMode { Run, Edit }

internal sealed interface BoardSetManagerRoute {
    data object Library : BoardSetManagerRoute

    data class Workspace(
        val boardSetId: String,
        val mode: BoardWorkspaceMode,
    ) : BoardSetManagerRoute
}

internal sealed interface BoardSetManagerMessage {
    data class Resource(@param:StringRes val id: Int) : BoardSetManagerMessage
    data class Dynamic(val value: String) : BoardSetManagerMessage
}

/** What the library last reports: a confirmation, or a failure that is shown as an error. */
internal sealed interface LibraryStatus {
    val message: BoardSetManagerMessage

    data class Done(override val message: BoardSetManagerMessage) : LibraryStatus

    /** [canRetry]: loading the library failed, so Retry loads it again. */
    data class Failed(override val message: BoardSetManagerMessage, val canRetry: Boolean = false) : LibraryStatus
}

/** Why an import failed, in words a Supporter can act on; never the raw exception text. */
@StringRes
internal fun BoardImportErrorCode.messageRes(): Int = when (this) {
    BoardImportErrorCode.FILE_UNREADABLE -> R.string.board_import_error_unreadable
    BoardImportErrorCode.MALFORMED_JSON -> R.string.board_import_error_not_a_board
    BoardImportErrorCode.MALFORMED_ARCHIVE -> R.string.board_import_error_damaged
    BoardImportErrorCode.INVALID_MANIFEST, BoardImportErrorCode.INVALID_GRAPH -> R.string.board_import_error_incomplete
    BoardImportErrorCode.UNSAFE_ENTRY_NAME, BoardImportErrorCode.DUPLICATE_ENTRY -> R.string.board_import_error_unsafe
    BoardImportErrorCode.ENCRYPTED_ENTRY -> R.string.board_import_error_encrypted
    BoardImportErrorCode.TOO_MANY_ENTRIES, BoardImportErrorCode.JSON_ENTRY_TOO_LARGE,
    BoardImportErrorCode.MEDIA_ENTRY_TOO_LARGE, BoardImportErrorCode.ARCHIVE_TOO_LARGE,
    BoardImportErrorCode.COMPRESSION_RATIO_EXCEEDED -> R.string.board_import_error_too_large
    BoardImportErrorCode.MEDIA_UNRESOLVED -> R.string.board_import_error_media
    BoardImportErrorCode.PERSISTENCE_FAILED -> R.string.board_import_error_not_saved
    BoardImportErrorCode.SCREEN_CHANGED -> R.string.board_import_error_screen_changed
}

internal data class CreateBoardSetDraft(
    val name: String = "",
    val rowsText: String = "4",
    val columnsText: String = "8",
    val template: BoardSetTemplate = BoardSetTemplate.Blank,
    val keyboardPreset: KeyboardPreset = KeyboardPreset.Qwerty,
    val starterSize: StarterScreenSize = StarterScreenSize.Grid6x6,
    val starterLanguage: StarterScreenLanguage = StarterScreenLanguage.forLocale(Locale.getDefault().toLanguageTag()),
) {
    /** A starter vocabulary brings its own localized name, so only the other templates need one. */
    val canCreate: Boolean get() = template == BoardSetTemplate.Starter || name.isNotBlank()
}

internal data class SpeechImportDraft(
    val name: String = "",
    val text: String = "",
    val paragraphsPerPage: Int = SpeechScreenImport.DEFAULT_PARAGRAPHS_PER_PAGE,
    /** A Google Docs link to fill [name] and [text] from. */
    val link: String = "",
    /** The Screen this text is saved back into; null creates a new Screen. */
    val boardSetId: String? = null,
) {
    val pages = SpeechScreenImport.preview(name, text, paragraphsPerPage)
    val canImport = name.isNotBlank() && pages.isNotEmpty()
}

/** Reading a Word document or Google Docs link into the speech draft. */
internal sealed interface SpeechDocumentStatus {
    data object Idle : SpeechDocumentStatus
    data object Loading : SpeechDocumentStatus

    /** The draft is kept; a [SpeechDocumentFailure.Network] failure is offered as a retry. */
    data class Failed(val failure: SpeechDocumentFailure) : SpeechDocumentStatus
}

/** A question to answer before an edited speech is saved or closed. */
internal sealed interface SpeechEditPrompt {
    data object DiscardChanges : SpeechEditPrompt
    data class LoseButtons(val count: Int, val submitted: BoardSetManagerAction.SpeechImportSubmitted) : SpeechEditPrompt
}

@Stable
internal data class BoardSetManagerState(
    val route: BoardSetManagerRoute = BoardSetManagerRoute.Library,
    val boardSets: List<ObfBoardSet> = emptyList(),
    val isLoading: Boolean = true,
    /** The Screen chosen to open at startup is being looked up; the library may only pass by. */
    val isOpeningStartupScreen: Boolean = false,
    val isCreating: Boolean = false,
    /** A starter vocabulary is downloading, which takes longer than creating a Screen. */
    val isDownloadingStarter: Boolean = false,
    val showCreateDialog: Boolean = false,
    val showSpeechImport: Boolean = false,
    val speechDraft: SpeechImportDraft = SpeechImportDraft(),
    val speechImportFailed: Boolean = false,
    val speechDocument: SpeechDocumentStatus = SpeechDocumentStatus.Idle,
    val speechEditPrompt: SpeechEditPrompt? = null,
    val createDraft: CreateBoardSetDraft = CreateBoardSetDraft(),
    val showSettings: Boolean = false,
    val deleteTargetId: String? = null,
    val pendingProtectedDeleteId: String? = null,
    val showDeleteAccessDialog: Boolean = false,
    val status: LibraryStatus? = null,
)

internal sealed interface BoardSetManagerAction {
    data class Initialize(
        val initialBoardSetId: String?,
        val initialMode: BoardWorkspaceMode = BoardWorkspaceMode.Run,
    ) : BoardSetManagerAction

    data object BackClicked : BoardSetManagerAction
    data object SettingsClicked : BoardSetManagerAction
    data object SettingsDismissed : BoardSetManagerAction
    data object CreateClicked : BoardSetManagerAction
    data object RetryLoad : BoardSetManagerAction
    data object CreateDismissed : BoardSetManagerAction
    data class CreateNameChanged(val name: String) : BoardSetManagerAction
    data class CreateRowsChanged(val rowsText: String) : BoardSetManagerAction
    data class CreateColumnsChanged(val columnsText: String) : BoardSetManagerAction
    data class CreateTemplateSelected(
        val template: BoardSetTemplate,
        val suggestedName: String? = null,
    ) : BoardSetManagerAction
    data class CreateKeyboardPresetSelected(val preset: KeyboardPreset) : BoardSetManagerAction
    data class CreateStarterSizeSelected(val size: StarterScreenSize) : BoardSetManagerAction
    data class CreateStarterLanguageSelected(val language: StarterScreenLanguage) : BoardSetManagerAction
    data object SpeechImportClicked : BoardSetManagerAction
    data object SpeechImportDismissed : BoardSetManagerAction
    data class SpeechNameChanged(val name: String) : BoardSetManagerAction
    data class SpeechTextChanged(val text: String) : BoardSetManagerAction
    data class SpeechCountChanged(val count: Int) : BoardSetManagerAction
    data class SpeechLinkChanged(val link: String) : BoardSetManagerAction

    /** Downloads the draft's Google Docs link; also the retry after a network failure. */
    data object SpeechLinkSubmitted : BoardSetManagerAction

    /** A document picked with the Storage Access Framework, as a content URI string. */
    data class SpeechDocumentPicked(val uri: String) : BoardSetManagerAction
    /** [columns]: paragraphs side by side per Page row, chosen from the window (2 on tablets). */
    data class SpeechImportSubmitted(val previousLabel: String, val nextLabel: String, val columns: Int = 1) : BoardSetManagerAction
    /** Reopens a speech Screen as text. Editing access must already be granted. */
    data class EditSpeechClicked(val boardSetId: String) : BoardSetManagerAction
    data object SpeechEditPromptConfirmed : BoardSetManagerAction
    data object SpeechEditPromptDismissed : BoardSetManagerAction
    data object ImportClicked : BoardSetManagerAction
    data class OpenClicked(val boardSetId: String) : BoardSetManagerAction
    data class EditClicked(val boardSetId: String) : BoardSetManagerAction
    data class DuplicateClicked(val boardSetId: String) : BoardSetManagerAction
    data class ToggleLockClicked(val boardSetId: String) : BoardSetManagerAction
    data class DeleteClicked(val boardSetId: String) : BoardSetManagerAction
    data object DeleteDismissed : BoardSetManagerAction
    data object DeleteConfirmed : BoardSetManagerAction
    /** Delete here and also move the Screen's Google Drive / OneDrive file to the trash. */
    data object DeleteWithRemoteConfirmed : BoardSetManagerAction
    data object DeleteAccessDismissed : BoardSetManagerAction
    data object DeleteAccessGranted : BoardSetManagerAction
    data object WorkspaceExited : BoardSetManagerAction

    data class CreateSubmitted(
        val name: String,
        val rows: Int,
        val columns: Int,
        val template: BoardSetTemplate,
        val keyboardPreset: KeyboardPreset,
        val defaultBoardName: String,
        val starterSize: StarterScreenSize = StarterScreenSize.Grid6x6,
        val starterLanguage: StarterScreenLanguage = StarterScreenLanguage.English,
    ) : BoardSetManagerAction
}

internal sealed interface BoardSetManagerEvent {
    data object NavigateBack : BoardSetManagerEvent
}

/**
 * The persistence boundary used by the manager presentation model. Keeping it narrow makes
 * state transitions deterministic without replacing the shared board-set use cases.
 */
internal interface BoardSetManagerOperations {
    suspend fun listBoardSets(): List<ObfBoardSet>
    suspend fun getBoardSet(id: String): ObfBoardSet?
    suspend fun duplicateBoardSet(id: String)
    suspend fun toggleLocked(id: String)
    suspend fun deleteBoardSet(id: String)
    /** Deletes the Screen and moves its Google Drive / OneDrive file to that provider's trash. */
    suspend fun deleteBoardSetAndRemoteFile(id: String) = deleteBoardSet(id)
    suspend fun cacheAll()
    suspend fun cacheBoardSet(id: String)
    suspend fun requiresDeleteUnlock(): Boolean
    suspend fun importSpeech(draft: SpeechImportDraft, previousLabel: String, nextLabel: String, columns: Int = 1): ObfBoardSet
    suspend fun speechSource(id: String): SpeechScreenSource?
    suspend fun updateSpeech(
        id: String, edited: SpeechScreenSource, previousLabel: String, nextLabel: String, allowLostButtons: Boolean,
    ): SpeechUpdateResult
    suspend fun speechFromDocument(uri: String): SpeechDocumentResult
    suspend fun speechFromLink(link: String): SpeechDocumentResult
    suspend fun importBoardSet(): BoardImportResult
    suspend fun createBoardSet(name: String, rows: Int, columns: Int, rootBoardName: String): ObfBoardSet
    suspend fun createCalculatorBoardSet(name: String): ObfBoardSet
    suspend fun createKeyboardBoardSet(name: String, preset: KeyboardPreset): ObfBoardSet
    suspend fun installStarterScreen(size: StarterScreenSize, language: StarterScreenLanguage): StarterScreenInstallResult
}

internal class DefaultBoardSetManagerOperations(
    private val useCase: BoardSetUseCase,
    private val speechCache: BoardSetSpeechCacheUseCase,
    private val importService: BoardImportService?,
    private val editingAccessController: EditingAccessController?,
    private val remoteScreenActions: RemoteScreenActions? = null,
    private val starterScreenInstaller: StarterScreenInstaller? = null,
    private val speechDocuments: SpeechDocumentSource,
    private val speechDocumentReader: SpeechDocumentReader,
    private val settingsRepository: SettingsRepository? = null,
) : BoardSetManagerOperations {
    override suspend fun listBoardSets() = useCase.listBoardSets()
    override suspend fun getBoardSet(id: String) = useCase.getBoardSet(id)
    override suspend fun duplicateBoardSet(id: String) {
        useCase.duplicateBoardSet(id)
    }

    override suspend fun toggleLocked(id: String) {
        useCase.toggleLocked(id)
    }

    override suspend fun deleteBoardSet(id: String) = useCase.deleteBoardSet(id)
    override suspend fun deleteBoardSetAndRemoteFile(id: String) {
        val actions = remoteScreenActions ?: return deleteBoardSet(id)
        val result = actions.deleteScreen(id, deleteRemote = true)
        check(result.status == "ok") { result.message }
    }
    override suspend fun cacheAll() = speechCache.cacheAll()
    override suspend fun cacheBoardSet(id: String) = speechCache.cacheBoardSet(id)
    override suspend fun requiresDeleteUnlock() = editingAccessController?.requiresUnlock() == true
    override suspend fun importBoardSet(): BoardImportResult =
        importService?.importBoardSetResult()
            ?: BoardImportResult.Failure(
                code = io.github.jdreioe.wingmate.infrastructure.BoardImportErrorCode.FILE_UNREADABLE,
                context = "Board import is unavailable",
            )

    override suspend fun createBoardSet(
        name: String,
        rows: Int,
        columns: Int,
        rootBoardName: String,
    ) = useCase.createBoardSet(name, rows, columns, rootBoardName)

    override suspend fun importSpeech(draft: SpeechImportDraft, previousLabel: String, nextLabel: String, columns: Int) =
        useCase.importSpeech(draft.name, draft.text, draft.paragraphsPerPage, previousLabel, nextLabel, columns)

    override suspend fun speechSource(id: String) = useCase.speechSource(id)
    override suspend fun updateSpeech(
        id: String, edited: SpeechScreenSource, previousLabel: String, nextLabel: String, allowLostButtons: Boolean,
    ) = useCase.updateSpeech(id, edited, previousLabel, nextLabel, allowLostButtons)

    override suspend fun speechFromDocument(uri: String) = speechDocumentReader.read(Uri.parse(uri))
    override suspend fun speechFromLink(link: String) = speechDocuments.fromLink(link)

    override suspend fun createCalculatorBoardSet(name: String) = useCase.createCalculatorBoardSet(name)
    override suspend fun createKeyboardBoardSet(name: String, preset: KeyboardPreset): ObfBoardSet {
        val locale = runCatching { settingsRepository?.get()?.primaryLanguage }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: Locale.getDefault().toLanguageTag()
        return useCase.createKeyboardBoardSet(name, preset, locale = locale)
    }

    override suspend fun installStarterScreen(size: StarterScreenSize, language: StarterScreenLanguage) =
        starterScreenInstaller?.install(size, language) ?: StarterScreenInstallResult.DownloadFailed
}

internal class BoardSetManagerViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val operations: BoardSetManagerOperations,
) : ViewModel() {
    private val restoredRoute = savedStateHandle.get<String>(ROUTE_BOARD_SET_ID)?.let { boardSetId ->
        BoardSetManagerRoute.Workspace(
            boardSetId = boardSetId,
            mode = savedStateHandle.get<String>(ROUTE_MODE)
                ?.let { runCatching { BoardWorkspaceMode.valueOf(it) }.getOrNull() }
                ?: BoardWorkspaceMode.Run,
        )
    } ?: BoardSetManagerRoute.Library

    private val _state = MutableStateFlow(
        BoardSetManagerState(
            route = restoredRoute,
            showSpeechImport = savedStateHandle[SHOW_SPEECH_IMPORT] ?: false,
            speechDraft = SpeechImportDraft(
                name = savedStateHandle[SPEECH_NAME] ?: "",
                text = savedStateHandle[SPEECH_TEXT] ?: "",
                paragraphsPerPage = savedStateHandle[SPEECH_COUNT] ?: 4,
                link = savedStateHandle[SPEECH_LINK] ?: "",
                boardSetId = savedStateHandle[SPEECH_BOARD_SET_ID],
            ),
            showCreateDialog = savedStateHandle[SHOW_CREATE_DIALOG] ?: false,
            createDraft = CreateBoardSetDraft(
                name = savedStateHandle[CREATE_NAME] ?: "",
                rowsText = savedStateHandle[CREATE_ROWS] ?: "4",
                columnsText = savedStateHandle[CREATE_COLUMNS] ?: "8",
                template = savedStateHandle.get<String>(CREATE_TEMPLATE)
                    ?.let { runCatching { BoardSetTemplate.valueOf(it) }.getOrNull() }
                    ?: BoardSetTemplate.Blank,
                keyboardPreset = savedStateHandle.get<String>(CREATE_KEYBOARD_PRESET)
                    ?.let { runCatching { KeyboardPreset.valueOf(it) }.getOrNull() }
                    ?: KeyboardPreset.Qwerty,
            ).let { draft ->
                draft.copy(
                    starterSize = savedStateHandle.get<String>(CREATE_STARTER_SIZE)
                        ?.let { runCatching { StarterScreenSize.valueOf(it) }.getOrNull() } ?: draft.starterSize,
                    starterLanguage = savedStateHandle.get<String>(CREATE_STARTER_LANGUAGE)
                        ?.let { runCatching { StarterScreenLanguage.valueOf(it) }.getOrNull() } ?: draft.starterLanguage,
                )
            },
            showSettings = savedStateHandle[SHOW_SETTINGS] ?: false,
            deleteTargetId = savedStateHandle[DELETE_TARGET_ID],
            pendingProtectedDeleteId = savedStateHandle[PENDING_DELETE_ID],
            showDeleteAccessDialog = savedStateHandle[SHOW_DELETE_ACCESS_DIALOG] ?: false,
        )
    )
    val state: StateFlow<BoardSetManagerState> = _state.asStateFlow()

    private val _events = Channel<BoardSetManagerEvent>()
    val events: Flow<BoardSetManagerEvent> = _events.receiveAsFlow()
    private var initialized = false
    private var speechDocumentJob: Job? = null

    /** The edited speech as it is saved, to tell whether closing it would lose changes. */
    private var savedSpeech: SpeechImportDraft? = null

    /** An unfinished new speech, put back once editing an existing one ends. */
    private var newSpeechDraft = SpeechImportDraft()

    fun onAction(action: BoardSetManagerAction) {
        when (action) {
            is BoardSetManagerAction.Initialize -> initialize(action)
            BoardSetManagerAction.BackClicked -> {
                setRoute(BoardSetManagerRoute.Library)
                sendEvent(BoardSetManagerEvent.NavigateBack)
            }
            BoardSetManagerAction.SettingsClicked -> setShowSettings(true)
            BoardSetManagerAction.SettingsDismissed -> setShowSettings(false)
            BoardSetManagerAction.CreateClicked -> {
                savedStateHandle[SHOW_CREATE_DIALOG] = true
                _state.update {
                    it.copy(
                        showCreateDialog = true,
                        speechImportFailed = false,
                        speechDocument = SpeechDocumentStatus.Idle,
                    )
                }
            }
            BoardSetManagerAction.RetryLoad -> refreshBoardSets()
            BoardSetManagerAction.CreateDismissed -> dismissCreateDialog()
            is BoardSetManagerAction.CreateNameChanged -> updateCreateDraft(
                _state.value.createDraft.copy(name = action.name)
            )
            is BoardSetManagerAction.CreateRowsChanged -> updateCreateDraft(
                _state.value.createDraft.copy(rowsText = action.rowsText.filter(Char::isDigit))
            )
            is BoardSetManagerAction.CreateColumnsChanged -> updateCreateDraft(
                _state.value.createDraft.copy(columnsText = action.columnsText.filter(Char::isDigit))
            )
            is BoardSetManagerAction.CreateTemplateSelected -> {
                val draft = _state.value.createDraft
                updateCreateDraft(
                    draft.copy(
                        template = action.template,
                        name = if (draft.name.isBlank()) action.suggestedName ?: draft.name else draft.name,
                    )
                )
            }
            is BoardSetManagerAction.CreateKeyboardPresetSelected -> updateCreateDraft(
                _state.value.createDraft.copy(keyboardPreset = action.preset)
            )
            is BoardSetManagerAction.CreateStarterSizeSelected -> updateCreateDraft(
                _state.value.createDraft.copy(starterSize = action.size)
            )
            is BoardSetManagerAction.CreateStarterLanguageSelected -> updateCreateDraft(
                _state.value.createDraft.copy(starterLanguage = action.language)
            )
            BoardSetManagerAction.SpeechImportClicked -> {
                savedStateHandle[SHOW_SPEECH_IMPORT] = true
                savedStateHandle[SHOW_CREATE_DIALOG] = true
                updateCreateDraft(_state.value.createDraft.copy(template = BoardSetTemplate.Speech))
                _state.update {
                    it.copy(
                        showCreateDialog = true,
                        showSpeechImport = true,
                        speechImportFailed = false,
                        speechDocument = SpeechDocumentStatus.Idle,
                    )
                }
            }
            BoardSetManagerAction.SpeechImportDismissed -> dismissCreateDialog()
            is BoardSetManagerAction.SpeechNameChanged -> updateSpeechDraft(_state.value.speechDraft.copy(name = action.name))
            is BoardSetManagerAction.SpeechTextChanged -> updateSpeechDraft(_state.value.speechDraft.copy(text = action.text))
            is BoardSetManagerAction.SpeechCountChanged -> updateSpeechDraft(_state.value.speechDraft.copy(
                paragraphsPerPage = action.count.coerceIn(1, SpeechScreenImport.MAX_PARAGRAPHS_PER_PAGE),
            ))
            is BoardSetManagerAction.SpeechLinkChanged -> updateSpeechDraft(_state.value.speechDraft.copy(link = action.link))
            BoardSetManagerAction.SpeechLinkSubmitted -> {
                val link = _state.value.speechDraft.link
                if (link.isNotBlank()) loadSpeechDocument { operations.speechFromLink(link) }
            }
            is BoardSetManagerAction.SpeechDocumentPicked -> loadSpeechDocument { operations.speechFromDocument(action.uri) }
            is BoardSetManagerAction.SpeechImportSubmitted -> importSpeech(action)
            is BoardSetManagerAction.EditSpeechClicked -> editSpeech(action.boardSetId)
            BoardSetManagerAction.SpeechEditPromptDismissed -> _state.update { it.copy(speechEditPrompt = null) }
            BoardSetManagerAction.SpeechEditPromptConfirmed -> {
                val prompt = _state.value.speechEditPrompt
                _state.update { it.copy(speechEditPrompt = null) }
                when (prompt) {
                    SpeechEditPrompt.DiscardChanges -> closeCreateDialog()
                    is SpeechEditPrompt.LoseButtons -> importSpeech(prompt.submitted, allowLostButtons = true)
                    null -> Unit
                }
            }
            BoardSetManagerAction.ImportClicked -> importBoardSet()
            is BoardSetManagerAction.OpenClicked -> openWorkspace(action.boardSetId, BoardWorkspaceMode.Run)
            is BoardSetManagerAction.EditClicked -> openWorkspace(action.boardSetId, BoardWorkspaceMode.Edit)
            is BoardSetManagerAction.DuplicateClicked -> duplicate(action.boardSetId)
            is BoardSetManagerAction.ToggleLockClicked -> toggleLock(action.boardSetId)
            is BoardSetManagerAction.DeleteClicked -> setDeleteTarget(action.boardSetId)
            BoardSetManagerAction.DeleteDismissed -> setDeleteTarget(null)
            BoardSetManagerAction.DeleteConfirmed -> confirmDelete(deleteRemote = false)
            BoardSetManagerAction.DeleteWithRemoteConfirmed -> confirmDelete(deleteRemote = true)
            BoardSetManagerAction.DeleteAccessDismissed -> clearProtectedDelete()
            BoardSetManagerAction.DeleteAccessGranted -> deletePendingProtectedBoardSet()
            BoardSetManagerAction.WorkspaceExited -> {
                setRoute(BoardSetManagerRoute.Library)
                refreshBoardSets()
            }
            is BoardSetManagerAction.CreateSubmitted -> createBoardSet(action)
        }
    }

    private fun initialize(action: BoardSetManagerAction.Initialize) {
        if (initialized) return
        initialized = true
        if (restoredRoute == BoardSetManagerRoute.Library && action.initialBoardSetId != null) {
            _state.update { it.copy(isOpeningStartupScreen = true) }
            viewModelScope.launch {
                try {
                    operations.getBoardSet(action.initialBoardSetId)?.let {
                        if (it.kind == ScreenKind.User) {
                            openWorkspace(it.id, action.initialMode)
                        }
                    }
                } finally {
                    _state.update { it.copy(isOpeningStartupScreen = false) }
                }
            }
        }
        refreshBoardSets()
        viewModelScope.launch { runCatching { operations.cacheAll() } }
    }

    private fun refreshBoardSets() {
        viewModelScope.launch {
            // A confirmation (e.g. "Imported") stays; only an earlier load failure is retried away.
            _state.update { state ->
                state.copy(isLoading = true, status = state.status.takeUnless { it is LibraryStatus.Failed && it.canRetry })
            }
            runCatching { operations.listBoardSets() }
                .onSuccess { boardSets -> _state.update { it.copy(boardSets = boardSets) } }
                .onFailure {
                    _state.update { it.copy(status = LibraryStatus.Failed(BoardSetManagerMessage.Resource(R.string.board_sets_load_error), canRetry = true)) }
                }
            _state.update { it.copy(isLoading = false) }
        }
    }

    private fun updateSpeechDraft(draft: SpeechImportDraft) {
        if (_state.value.isCreating || _state.value.speechDocument == SpeechDocumentStatus.Loading) return
        setSpeechDraft(draft)
    }

    private fun setSpeechDraft(draft: SpeechImportDraft) {
        savedStateHandle[SPEECH_NAME] = draft.name
        savedStateHandle[SPEECH_TEXT] = draft.text
        savedStateHandle[SPEECH_COUNT] = draft.paragraphsPerPage
        savedStateHandle[SPEECH_LINK] = draft.link
        savedStateHandle[SPEECH_BOARD_SET_ID] = draft.boardSetId
        _state.update {
            it.copy(speechDraft = draft, speechImportFailed = false, speechDocument = SpeechDocumentStatus.Idle)
        }
    }

    private fun editSpeech(id: String) {
        viewModelScope.launch {
            val source = try {
                operations.speechSource(id)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                fail(BoardSetManagerMessage.Resource(R.string.board_sets_load_error))
                return@launch
            }
            if (source == null) {
                fail(BoardSetManagerMessage.Resource(R.string.speech_edit_unavailable))
                return@launch
            }
            newSpeechDraft = _state.value.speechDraft
            val draft = SpeechImportDraft(source.name, source.text, source.paragraphsPerPage, boardSetId = id)
            savedSpeech = draft
            setSpeechDraft(draft)
            onAction(BoardSetManagerAction.SpeechImportClicked)
        }
    }

    /**
     * Fills the draft's text, and its name unless one was typed, from a document so the person
     * still sees the preview before creating the Screen. A failure keeps the draft as it was.
     */
    private fun loadSpeechDocument(load: suspend () -> SpeechDocumentResult) {
        if (_state.value.isCreating || _state.value.speechDocument == SpeechDocumentStatus.Loading) return
        _state.update { it.copy(speechDocument = SpeechDocumentStatus.Loading, speechImportFailed = false) }
        speechDocumentJob = viewModelScope.launch {
            val result = try {
                load()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                SpeechDocumentResult.Failed(SpeechDocumentFailure.Unreadable)
            }
            when (result) {
                is SpeechDocumentResult.Failed -> _state.update { it.copy(speechDocument = SpeechDocumentStatus.Failed(result.failure)) }
                is SpeechDocumentResult.Imported -> {
                    _state.update { it.copy(speechDocument = SpeechDocumentStatus.Idle) }
                    val draft = _state.value.speechDraft
                    updateSpeechDraft(draft.copy(name = draft.name.ifBlank { result.title.orEmpty() }, text = result.text))
                }
            }
        }
    }

    /** Creates a Screen from the speech draft, or saves the draft back into the Screen being edited. */
    private fun importSpeech(action: BoardSetManagerAction.SpeechImportSubmitted, allowLostButtons: Boolean = false) {
        val draft = _state.value.speechDraft
        if (_state.value.isCreating || _state.value.speechDocument == SpeechDocumentStatus.Loading || !draft.canImport) return
        _state.update { it.copy(isCreating = true, speechImportFailed = false) }
        viewModelScope.launch {
            try {
                if (draft.boardSetId == null) {
                    val created = operations.importSpeech(draft, action.previousLabel, action.nextLabel, action.columns)
                    showCreatedBoardSet(created)
                    setSpeechDraft(SpeechImportDraft())
                    closeCreateDialog()
                    openWorkspace(created.id, BoardWorkspaceMode.Run)
                    return@launch
                }
                val edited = SpeechScreenSource(draft.name, draft.text, draft.paragraphsPerPage)
                when (val result = operations.updateSpeech(
                    draft.boardSetId, edited, action.previousLabel, action.nextLabel, allowLostButtons,
                )) {
                    is SpeechUpdateResult.Saved -> {
                        showCreatedBoardSet(result.boardSet)
                        closeCreateDialog()
                        setStatus(BoardSetManagerMessage.Resource(R.string.speech_edit_saved))
                    }
                    is SpeechUpdateResult.WouldLoseButtons ->
                        _state.update { it.copy(speechEditPrompt = SpeechEditPrompt.LoseButtons(result.count, action)) }
                    SpeechUpdateResult.NotEditable -> _state.update { it.copy(speechImportFailed = true) }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(speechImportFailed = true) }
            } finally {
                _state.update { it.copy(isCreating = false) }
            }
        }
    }

    private fun importBoardSet() {
        viewModelScope.launch {
            when (val result = operations.importBoardSet()) {
                is BoardImportResult.Success -> {
                    operations.cacheBoardSet(result.boardSet.id)
                    setStatus(BoardSetManagerMessage.Resource(R.string.board_sets_imported))
                    refreshBoardSets()
                    openWorkspace(result.boardSet.id, BoardWorkspaceMode.Run)
                }
                BoardImportResult.Cancelled -> Unit
                is BoardImportResult.Failure -> fail(BoardSetManagerMessage.Resource(result.code.messageRes()))
            }
        }
    }

    private fun duplicate(id: String) {
        viewModelScope.launch {
            runCatching { operations.duplicateBoardSet(id) }
                .onSuccess {
                    setStatus(BoardSetManagerMessage.Resource(R.string.board_sets_duplicated))
                    refreshBoardSets()
                }
                .onFailure { fail(BoardSetManagerMessage.Resource(R.string.board_sets_duplicate_error)) }
        }
    }

    private fun toggleLock(id: String) {
        viewModelScope.launch {
            runCatching { operations.toggleLocked(id) }
                .onSuccess { refreshBoardSets() }
                .onFailure { fail(BoardSetManagerMessage.Resource(R.string.board_sets_lock_error)) }
        }
    }

    private fun confirmDelete(deleteRemote: Boolean) {
        val targetId = _state.value.deleteTargetId ?: return
        setDeleteTarget(null)
        viewModelScope.launch {
            if (operations.requiresDeleteUnlock()) {
                savedStateHandle[PENDING_DELETE_ID] = targetId
                savedStateHandle[PENDING_DELETE_REMOTE] = deleteRemote
                savedStateHandle[SHOW_DELETE_ACCESS_DIALOG] = true
                _state.update {
                    it.copy(
                        pendingProtectedDeleteId = targetId,
                        showDeleteAccessDialog = true,
                    )
                }
            } else {
                deleteBoardSet(targetId, deleteRemote)
            }
        }
    }

    private fun deletePendingProtectedBoardSet() {
        val targetId = _state.value.pendingProtectedDeleteId ?: return
        val deleteRemote = savedStateHandle.get<Boolean>(PENDING_DELETE_REMOTE) == true
        clearProtectedDelete()
        deleteBoardSet(targetId, deleteRemote)
    }

    private fun deleteBoardSet(id: String, deleteRemote: Boolean = false) {
        viewModelScope.launch {
            runCatching {
                if (deleteRemote) operations.deleteBoardSetAndRemoteFile(id) else operations.deleteBoardSet(id)
            }
                .onSuccess {
                    setStatus(BoardSetManagerMessage.Resource(R.string.board_sets_deleted))
                    refreshBoardSets()
                }
                .onFailure { error ->
                    // A failed cloud delete keeps the Screen; say why (for example offline).
                    val detail = error.message?.takeIf { deleteRemote && it.isNotBlank() }
                    fail(detail?.let(BoardSetManagerMessage::Dynamic) ?: BoardSetManagerMessage.Resource(R.string.board_sets_delete_error))
                }
        }
    }

    private fun createBoardSet(action: BoardSetManagerAction.CreateSubmitted) {
        if (action.template == BoardSetTemplate.Speech) return
        if (action.template == BoardSetTemplate.Starter) return installStarterScreen(action)
        dismissCreateDialog()
        _state.update { it.copy(isCreating = true) }
        viewModelScope.launch {
            val result = runCatching {
                when (action.template) {
                    BoardSetTemplate.Blank -> operations.createBoardSet(
                        action.name.trim(),
                        action.rows,
                        action.columns,
                        action.defaultBoardName,
                    )
                    BoardSetTemplate.Keyboard -> operations.createKeyboardBoardSet(
                        action.name.trim(),
                        action.keyboardPreset,
                    )
                    BoardSetTemplate.Speech, BoardSetTemplate.Starter -> error("Handled separately")
                }
            }
            result.onSuccess { created ->
                showCreatedBoardSet(created)
                if (action.template == BoardSetTemplate.Blank) {
                    openWorkspace(created.id, BoardWorkspaceMode.Edit)
                }
            }.onFailure {
                fail(BoardSetManagerMessage.Resource(R.string.board_sets_create_error))
            }
            _state.update { it.copy(isCreating = false) }
        }
    }

    private fun installStarterScreen(action: BoardSetManagerAction.CreateSubmitted) {
        dismissCreateDialog()
        _state.update { it.copy(isCreating = true, isDownloadingStarter = true) }
        viewModelScope.launch {
            val result = runCatching { operations.installStarterScreen(action.starterSize, action.starterLanguage) }
                .getOrElse { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    StarterScreenInstallResult.DownloadFailed
                }
            when (result) {
                is StarterScreenInstallResult.Installed -> {
                    showCreatedBoardSet(result.boardSet)
                    _state.update {
                        it.copy(
                            status = LibraryStatus.Done(
                                BoardSetManagerMessage.Resource(
                                    if (result.missingSymbols > 0) R.string.starter_installed_some_symbols_online
                                    else R.string.starter_installed
                                )
                            )
                        )
                    }
                }
                StarterScreenInstallResult.DownloadFailed ->
                    fail(BoardSetManagerMessage.Resource(R.string.starter_download_failed))
                is StarterScreenInstallResult.ImportFailed ->
                    fail(BoardSetManagerMessage.Resource(result.code.messageRes()))
            }
            _state.update { it.copy(isCreating = false, isDownloadingStarter = false) }
        }
    }

    private fun showCreatedBoardSet(created: ObfBoardSet) {
        _state.update { state ->
            state.copy(
                boardSets = (listOf(created) + state.boardSets)
                    .distinctBy { it.id }
                    .sortedByDescending { it.updatedAt },
            )
        }
    }

    private fun openWorkspace(boardSetId: String, mode: BoardWorkspaceMode) {
        setRoute(BoardSetManagerRoute.Workspace(boardSetId, mode))
    }

    private fun setRoute(route: BoardSetManagerRoute) {
        when (route) {
            BoardSetManagerRoute.Library -> {
                savedStateHandle[ROUTE_BOARD_SET_ID] = null
                savedStateHandle[ROUTE_MODE] = null
            }
            is BoardSetManagerRoute.Workspace -> {
                savedStateHandle[ROUTE_BOARD_SET_ID] = route.boardSetId
                savedStateHandle[ROUTE_MODE] = route.mode.name
            }
        }
        _state.update { it.copy(route = route) }
    }

    private fun dismissCreateDialog() {
        val state = _state.value
        if (state.isCreating) return
        // After the system restored this editor the saved text is unknown, so it asks to be safe.
        if (state.speechDraft.boardSetId != null && state.speechDraft != savedSpeech) {
            _state.update { it.copy(speechEditPrompt = SpeechEditPrompt.DiscardChanges) }
            return
        }
        closeCreateDialog()
    }

    private fun closeCreateDialog() {
        speechDocumentJob?.cancel()
        if (_state.value.speechDraft.boardSetId != null) {
            setSpeechDraft(newSpeechDraft)
            newSpeechDraft = SpeechImportDraft()
            savedSpeech = null
        }
        savedStateHandle[SHOW_CREATE_DIALOG] = false
        savedStateHandle[SHOW_SPEECH_IMPORT] = false
        _state.update {
            it.copy(
                showCreateDialog = false,
                showSpeechImport = false,
                speechDocument = SpeechDocumentStatus.Idle,
            )
        }
        updateCreateDraft(CreateBoardSetDraft())
    }

    private fun updateCreateDraft(draft: CreateBoardSetDraft) {
        savedStateHandle[CREATE_NAME] = draft.name
        savedStateHandle[CREATE_ROWS] = draft.rowsText
        savedStateHandle[CREATE_COLUMNS] = draft.columnsText
        savedStateHandle[CREATE_TEMPLATE] = draft.template.name
        savedStateHandle[CREATE_KEYBOARD_PRESET] = draft.keyboardPreset.name
        savedStateHandle[CREATE_STARTER_SIZE] = draft.starterSize.name
        savedStateHandle[CREATE_STARTER_LANGUAGE] = draft.starterLanguage.name
        _state.update { it.copy(createDraft = draft) }
    }

    private fun setShowSettings(show: Boolean) {
        savedStateHandle[SHOW_SETTINGS] = show
        _state.update { it.copy(showSettings = show) }
    }

    private fun setDeleteTarget(id: String?) {
        savedStateHandle[DELETE_TARGET_ID] = id
        _state.update { it.copy(deleteTargetId = id) }
    }

    private fun clearProtectedDelete() {
        savedStateHandle[PENDING_DELETE_ID] = null
        savedStateHandle[PENDING_DELETE_REMOTE] = null
        savedStateHandle[SHOW_DELETE_ACCESS_DIALOG] = false
        _state.update {
            it.copy(
                pendingProtectedDeleteId = null,
                showDeleteAccessDialog = false,
            )
        }
    }

    private fun fail(message: BoardSetManagerMessage) {
        _state.update { it.copy(status = LibraryStatus.Failed(message)) }
    }

    private fun setStatus(message: BoardSetManagerMessage) {
        _state.update { it.copy(status = LibraryStatus.Done(message)) }
    }

    private fun sendEvent(event: BoardSetManagerEvent) {
        viewModelScope.launch { _events.send(event) }
    }

    private companion object {
        const val ROUTE_BOARD_SET_ID = "board_set_manager.route.board_set_id"
        const val ROUTE_MODE = "board_set_manager.route.mode"
        const val SHOW_SPEECH_IMPORT = "board_set_manager.speech.show"
        const val SPEECH_NAME = "board_set_manager.speech.name"
        const val SPEECH_TEXT = "board_set_manager.speech.text"
        const val SPEECH_COUNT = "board_set_manager.speech.count"
        const val SPEECH_LINK = "board_set_manager.speech.link"
        const val SPEECH_BOARD_SET_ID = "board_set_manager.speech.board_set_id"
        const val SHOW_CREATE_DIALOG = "board_set_manager.dialog.create"
        const val CREATE_NAME = "board_set_manager.create.name"
        const val CREATE_ROWS = "board_set_manager.create.rows"
        const val CREATE_COLUMNS = "board_set_manager.create.columns"
        const val CREATE_TEMPLATE = "board_set_manager.create.template"
        const val CREATE_KEYBOARD_PRESET = "board_set_manager.create.keyboard_preset"
        const val CREATE_STARTER_SIZE = "board_set_manager.create.starter_size"
        const val CREATE_STARTER_LANGUAGE = "board_set_manager.create.starter_language"
        const val SHOW_SETTINGS = "board_set_manager.dialog.settings"
        const val DELETE_TARGET_ID = "board_set_manager.dialog.delete_target_id"
        const val PENDING_DELETE_ID = "board_set_manager.dialog.pending_delete_id"
        const val PENDING_DELETE_REMOTE = "board_set_manager.dialog.pending_delete_remote"
        const val SHOW_DELETE_ACCESS_DIALOG = "board_set_manager.dialog.delete_access"
    }
}
