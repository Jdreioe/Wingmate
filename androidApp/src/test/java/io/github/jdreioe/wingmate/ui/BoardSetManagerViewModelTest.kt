package io.github.jdreioe.wingmate.ui

import com.hojmoseit.wingmate.R

import androidx.lifecycle.SavedStateHandle
import io.github.jdreioe.wingmate.application.KeyboardPreset
import io.github.jdreioe.wingmate.application.StarterScreenInstallResult
import io.github.jdreioe.wingmate.application.StarterScreenLanguage
import io.github.jdreioe.wingmate.application.StarterScreenSize
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.domain.obf.ScreenKind
import io.github.jdreioe.wingmate.infrastructure.BoardImportErrorCode
import io.github.jdreioe.wingmate.infrastructure.BoardImportResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BoardSetManagerViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a failed import says why, as a failure that is not offered as a retry`() = runTest {
        val operations = FakeBoardSetManagerOperations().apply {
            boardSets += boardSet("set-1", "Core words")
            importResult = BoardImportResult.Failure(BoardImportErrorCode.INVALID_MANIFEST, "Field 'paths' is required")
        }
        val viewModel = BoardSetManagerViewModel(SavedStateHandle(), operations)
        viewModel.onAction(BoardSetManagerAction.Initialize(initialBoardSetId = null))

        viewModel.onAction(BoardSetManagerAction.ImportClicked)

        assertEquals(
            LibraryStatus.Failed(BoardSetManagerMessage.Resource(R.string.board_import_error_incomplete)),
            viewModel.state.value.status,
        )
    }

    @Test
    fun `initialize loads board sets and workspace actions update the route`() = runTest {
        val operations = FakeBoardSetManagerOperations().apply {
            boardSets += boardSet("set-1", "Core words")
        }
        val viewModel = BoardSetManagerViewModel(SavedStateHandle(), operations)

        viewModel.onAction(BoardSetManagerAction.Initialize(initialBoardSetId = null))

        assertFalse(viewModel.state.value.isLoading)
        assertEquals(listOf("set-1"), viewModel.state.value.boardSets.map { it.id })
        assertEquals(1, operations.cacheAllCalls)

        viewModel.onAction(BoardSetManagerAction.EditClicked("set-1"))
        assertEquals(
            BoardSetManagerRoute.Workspace("set-1", BoardWorkspaceMode.Edit),
            viewModel.state.value.route,
        )

        viewModel.onAction(BoardSetManagerAction.WorkspaceExited)
        assertEquals(BoardSetManagerRoute.Library, viewModel.state.value.route)
    }

    @Test
    fun `system typing screen cannot be opened as a Screens workspace`() = runTest {
        val operations = FakeBoardSetManagerOperations().apply {
            boardSets += boardSet("typing", "Typing").copy(kind = ScreenKind.Typing)
        }
        val runViewModel = BoardSetManagerViewModel(SavedStateHandle(), operations)

        runViewModel.onAction(
            BoardSetManagerAction.Initialize(
                initialBoardSetId = "typing",
                initialMode = BoardWorkspaceMode.Run,
            )
        )

        assertEquals(BoardSetManagerRoute.Library, runViewModel.state.value.route)

        val editViewModel = BoardSetManagerViewModel(SavedStateHandle(), operations)
        editViewModel.onAction(
            BoardSetManagerAction.Initialize(
                initialBoardSetId = "typing",
                initialMode = BoardWorkspaceMode.Edit,
            )
        )

        assertEquals(BoardSetManagerRoute.Library, editViewModel.state.value.route)
    }

    @Test
    fun `saved workspace route and dialogs are restored after recreation`() {
        val savedState = SavedStateHandle()
        val first = BoardSetManagerViewModel(savedState, FakeBoardSetManagerOperations())

        first.onAction(BoardSetManagerAction.OpenClicked("set-7"))
        first.onAction(BoardSetManagerAction.CreateClicked)
        first.onAction(BoardSetManagerAction.CreateNameChanged("My board"))
        first.onAction(BoardSetManagerAction.CreateRowsChanged("6"))
        first.onAction(BoardSetManagerAction.SettingsClicked)

        val restored = BoardSetManagerViewModel(savedState, FakeBoardSetManagerOperations())

        assertEquals(
            BoardSetManagerRoute.Workspace("set-7", BoardWorkspaceMode.Run),
            restored.state.value.route,
        )
        assertTrue(restored.state.value.showCreateDialog)
        assertEquals("My board", restored.state.value.createDraft.name)
        assertEquals("6", restored.state.value.createDraft.rowsText)
        assertTrue(restored.state.value.showSettings)
    }

    @Test
    fun `protected deletion waits for access before deleting`() = runTest {
        val operations = FakeBoardSetManagerOperations().apply {
            boardSets += boardSet("set-1", "Core words")
            deleteRequiresUnlock = true
        }
        val viewModel = BoardSetManagerViewModel(SavedStateHandle(), operations)
        viewModel.onAction(BoardSetManagerAction.Initialize(initialBoardSetId = null))

        viewModel.onAction(BoardSetManagerAction.DeleteClicked("set-1"))
        viewModel.onAction(BoardSetManagerAction.DeleteConfirmed)

        assertTrue(viewModel.state.value.showDeleteAccessDialog)
        assertEquals("set-1", viewModel.state.value.pendingProtectedDeleteId)
        assertTrue(operations.deletedIds.isEmpty())

        viewModel.onAction(BoardSetManagerAction.DeleteAccessGranted)

        assertFalse(viewModel.state.value.showDeleteAccessDialog)
        assertEquals(listOf("set-1"), operations.deletedIds)
        assertTrue(viewModel.state.value.boardSets.isEmpty())
    }

    @Test
    fun `creating a blank board set opens it in edit mode`() = runTest {
        val operations = FakeBoardSetManagerOperations()
        val viewModel = BoardSetManagerViewModel(SavedStateHandle(), operations)
        viewModel.onAction(BoardSetManagerAction.Initialize(initialBoardSetId = null))

        viewModel.onAction(
            BoardSetManagerAction.CreateSubmitted(
                name = " My board ",
                rows = 4,
                columns = 8,
                template = BoardSetTemplate.Blank,
                keyboardPreset = KeyboardPreset.Qwerty,
                defaultBoardName = "Home",
            )
        )

        assertEquals("My board", operations.createdNames.single())
        assertEquals(
            BoardSetManagerRoute.Workspace("created-1", BoardWorkspaceMode.Edit),
            viewModel.state.value.route,
        )
        assertFalse(viewModel.state.value.isCreating)
    }

    @Test
    fun `starter download reports offline failures and adds the installed Screen`() = runTest {
        val operations = FakeBoardSetManagerOperations()
        val viewModel = BoardSetManagerViewModel(SavedStateHandle(), operations)
        viewModel.onAction(BoardSetManagerAction.Initialize(initialBoardSetId = null))
        val submit = BoardSetManagerAction.CreateSubmitted(
            name = "",
            rows = 4,
            columns = 8,
            template = BoardSetTemplate.Starter,
            keyboardPreset = KeyboardPreset.Qwerty,
            defaultBoardName = "Home",
            starterSize = StarterScreenSize.Grid6x6,
            starterLanguage = StarterScreenLanguage.Danish,
        )

        viewModel.onAction(submit)
        assertEquals(
            LibraryStatus.Failed(BoardSetManagerMessage.Resource(R.string.starter_download_failed)),
            viewModel.state.value.status,
        )

        operations.starterResult = StarterScreenInstallResult.Installed(boardSet("starter-1", "Kerneord 6×6"), missingSymbols = 0)
        viewModel.onAction(submit)
        assertEquals(listOf("starter-1"), viewModel.state.value.boardSets.map { it.id })
        assertFalse(viewModel.state.value.isCreating)
        assertFalse(viewModel.state.value.isDownloadingStarter)
    }

    @Test
    fun `back action resets the route and emits navigation once`() = runTest {
        val viewModel = BoardSetManagerViewModel(SavedStateHandle(), FakeBoardSetManagerOperations())
        viewModel.onAction(BoardSetManagerAction.OpenClicked("set-1"))
        val event = async { viewModel.events.first() }

        viewModel.onAction(BoardSetManagerAction.BackClicked)

        assertEquals(BoardSetManagerRoute.Library, viewModel.state.value.route)
        assertEquals(BoardSetManagerEvent.NavigateBack, event.await())
    }

    @Test
    fun `speech import keeps the draft on failure and opens the saved Screen on retry`() = runTest {
        val operations = FakeBoardSetManagerOperations().apply { speechImportFails = true }
        val handle = SavedStateHandle()
        val viewModel = BoardSetManagerViewModel(handle, operations)
        viewModel.onAction(BoardSetManagerAction.SpeechImportClicked)
        viewModel.onAction(BoardSetManagerAction.SpeechNameChanged("My speech"))
        viewModel.onAction(BoardSetManagerAction.SpeechTextChanged("First paragraph.\n\nSecond paragraph."))
        viewModel.onAction(BoardSetManagerAction.SpeechCountChanged(1))
        assertEquals(2, viewModel.state.value.speechDraft.pages.size)
        assertEquals(viewModel.state.value.speechDraft, BoardSetManagerViewModel(handle, operations).state.value.speechDraft)
        viewModel.onAction(BoardSetManagerAction.SpeechImportSubmitted("Previous", "Next"))
        assertTrue(viewModel.state.value.speechImportFailed)
        assertTrue(viewModel.state.value.showSpeechImport)
        assertFalse(viewModel.state.value.isCreating)
        assertEquals("First paragraph.\n\nSecond paragraph.", viewModel.state.value.speechDraft.text)
        assertTrue(operations.boardSets.isEmpty())

        operations.speechImportFails = false
        viewModel.onAction(BoardSetManagerAction.SpeechImportSubmitted("Previous", "Next"))
        assertFalse(viewModel.state.value.showSpeechImport)
        assertEquals("", viewModel.state.value.speechDraft.text)
        assertEquals(BoardSetManagerRoute.Workspace("speech-1", BoardWorkspaceMode.Run), viewModel.state.value.route)
    }

    private fun boardSet(id: String, name: String) = ObfBoardSet(
        id = id,
        name = name,
        rootBoardId = "$id-root",
        boardIds = listOf("$id-root"),
        createdAt = 1L,
        updatedAt = 2L,
    )

    private inner class FakeBoardSetManagerOperations : BoardSetManagerOperations {
        val boardSets = mutableListOf<ObfBoardSet>()
        val deletedIds = mutableListOf<String>()
        val createdNames = mutableListOf<String>()
        var speechImportFails = false
        var deleteRequiresUnlock = false
        var cacheAllCalls = 0

        override suspend fun listBoardSets() = boardSets.toList()
        override suspend fun getBoardSet(id: String) = boardSets.firstOrNull { it.id == id }
        override suspend fun duplicateBoardSet(id: String) = Unit
        override suspend fun toggleLocked(id: String) = Unit
        override suspend fun deleteBoardSet(id: String) {
            deletedIds += id
            boardSets.removeAll { it.id == id }
        }

        override suspend fun cacheAll() {
            cacheAllCalls++
        }

        override suspend fun cacheBoardSet(id: String) = Unit
        override suspend fun requiresDeleteUnlock() = deleteRequiresUnlock
        override suspend fun importSpeech(draft: SpeechImportDraft, previousLabel: String, nextLabel: String, columns: Int): ObfBoardSet {
            if (speechImportFails) error("Storage unavailable")
            return boardSet("speech-1", draft.name).also(boardSets::add)
        }
        var importResult: BoardImportResult = BoardImportResult.Cancelled
        override suspend fun importBoardSet(): BoardImportResult = importResult

        override suspend fun createBoardSet(
            name: String,
            rows: Int,
            columns: Int,
            rootBoardName: String,
        ): ObfBoardSet {
            createdNames += name
            return boardSet("created-1", name).also(boardSets::add)
        }

        override suspend fun createCalculatorBoardSet(name: String) = boardSet("calculator-1", name)
        override suspend fun createKeyboardBoardSet(name: String, preset: KeyboardPreset) =
            boardSet("keyboard-1", name)

        var starterResult: StarterScreenInstallResult = StarterScreenInstallResult.DownloadFailed
        override suspend fun installStarterScreen(size: StarterScreenSize, language: StarterScreenLanguage) = starterResult
    }
}
