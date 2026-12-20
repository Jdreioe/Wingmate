package io.github.jdreioe.wingmate.ui

import androidx.lifecycle.SavedStateHandle
import io.github.jdreioe.wingmate.application.QueuedCommunicationSession
import io.github.jdreioe.wingmate.domain.FileStorage
import io.github.jdreioe.wingmate.domain.NoopSoundPlayer
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.obf.AlternateButtonAction
import io.github.jdreioe.wingmate.domain.obf.BoardActivationBehavior
import io.github.jdreioe.wingmate.domain.obf.BoardReturnBehavior
import io.github.jdreioe.wingmate.domain.obf.BoardSetGraph
import io.github.jdreioe.wingmate.domain.obf.ButtonActionSlot
import io.github.jdreioe.wingmate.domain.obf.ButtonActionTrigger
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.ObfGrid
import io.github.jdreioe.wingmate.domain.obf.ObfLoadBoard
import io.github.jdreioe.wingmate.domain.obf.resolveBoardSettings
import io.github.jdreioe.wingmate.domain.obf.withAlternateActions
import io.github.jdreioe.wingmate.infrastructure.InMemoryCommunicationSessionDataSource
import io.github.jdreioe.wingmate.infrastructure.InMemorySaidTextRepository
import io.github.jdreioe.wingmate.infrastructure.NoopSpeechService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AlternateButtonActionDispatchTest {

    private val noopStorage = object : FileStorage {
        override suspend fun save(fileName: String, content: String) = Unit
        override suspend fun load(fileName: String): String? = null
        override suspend fun saveBytes(fileName: String, content: ByteArray) = Unit
        override suspend fun loadBytes(fileName: String): ByteArray? = null
        override suspend fun delete(fileName: String) = Unit
        override suspend fun exists(fileName: String): Boolean = false
    }

    private val noopSoundPlayer = NoopSoundPlayer()

    @Test
    fun `primary and alternate slots dispatch independently without altering primary action`() = runTest {
        val button = ObfButton(
            id = "btn-eat",
            label = "Eat",
            vocalization = "eat",
        ).withAlternateActions(
            listOf(
                AlternateButtonAction(
                    trigger = ButtonActionTrigger.DoubleTap,
                    label = "More food",
                    vocalization = "I want more food",
                ),
                AlternateButtonAction(
                    trigger = ButtonActionTrigger.Hold,
                    loadBoard = ObfLoadBoard(id = "food", name = "Food"),
                ),
                AlternateButtonAction(
                    trigger = ButtonActionTrigger.SecondaryClick,
                    action = ":clear",
                ),
            )
        )
        val home = ObfBoard(
            format = "open-board-0.1",
            id = "home",
            name = "Home",
            buttons = listOf(button),
            grid = ObfGrid(rows = 1, columns = 1, order = listOf(listOf("btn-eat"))),
        )
        val food = ObfBoard(
            format = "open-board-0.1",
            id = "food",
            name = "Food",
            grid = ObfGrid(rows = 1, columns = 1, order = listOf(listOf(null))),
        )
        val graph = BoardSetGraph(
            boardSet = ObfBoardSet(
                id = "synthetic-core",
                name = "Synthetic Core",
                rootBoardId = "home",
                boardIds = listOf("home", "food"),
                createdAt = 1L,
                updatedAt = 1L,
            ),
            boards = listOf(home, food),
        )
        val settings = Settings(primaryLanguage = "en-US")
        val resolvedSettings = resolveBoardSettings(
            appShowLabels = true,
            appShowSymbols = true,
            appLabelAtTop = false,
            appShowMessageBar = true,
            appShowSpeakButton = true,
            appMessageBarEditable = true,
            appActivationBehavior = BoardActivationBehavior.AddOnly,
            appReturnBehavior = BoardReturnBehavior.Stay,
        )
        val session = QueuedCommunicationSession(
            dataSource = InMemoryCommunicationSessionDataSource(),
            speechService = NoopSpeechService(),
            saidTextRepository = InMemorySaidTextRepository(),
            currentSettings = { settings },
            scope = backgroundScope,
        )
        runCurrent()

        val workspaceViewModel = BoardWorkspaceViewModel(SavedStateHandle())
        workspaceViewModel.onAction(BoardWorkspaceAction.Initialize(graph = graph, startInEditMode = false))
        val highlighted = mutableListOf<String>()

        fun dispatch(slot: ButtonActionSlot) {
            handleWorkspaceButtonAction(
                button = button,
                slot = slot,
                activeGraph = graph,
                activeBoard = home,
                workspace = workspaceViewModel.state.value,
                settings = settings,
                resolvedBoardSettings = resolvedSettings,
                selectedVoice = null,
                predictionButtonIds = emptyList(),
                predictionsById = emptyMap(),
                communicationSession = session,
                workspaceViewModel = workspaceViewModel,
                fileStorage = noopStorage,
                soundPlayer = noopSoundPlayer,
                mediaUrlLoader = null,
                scope = backgroundScope,
                unsupportedActionTemplate = "Unsupported: %ACTION%",
                onMarkButtonSelected = { highlighted += it },
                onOpenNativeKeyboardDraft = {},
            )
            runCurrent()
        }

        // Primary click appends primary text.
        dispatch(ButtonActionSlot.Primary)
        assertEquals("eat", session.state.value.activeMessage.spokenText)
        assertEquals("home", workspaceViewModel.state.value.selectedBoardId)

        // DoubleTap alternate appends alternate display/spoken text (Message bar shows alternate label, not primary).
        dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.DoubleTap))
        assertEquals("eat More food", session.state.value.activeMessage.displayText)
        assertEquals("eat I want more food", session.state.value.activeMessage.spokenText)
        val chipItems = buildScreensMessagePartItems(session.state.value.activeMessage, graph, "en-US")
        assertEquals(listOf("Eat", "More food"), chipItems.map { it.title })

        // Unconfigured TripleTap is a safe no-op.
        val countBeforeUnconfigured = highlighted.size
        dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.TripleTap))
        assertEquals(countBeforeUnconfigured, highlighted.size)
        assertEquals("eat More food", session.state.value.activeMessage.displayText)

        // SecondaryClick alternate executes :clear.
        dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.SecondaryClick))
        assertTrue(session.state.value.activeMessage.parts.isEmpty())

        // Hold alternate navigates to the linked Page without touching primary action.
        dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.Hold))
        assertEquals("food", workspaceViewModel.state.value.selectedBoardId)
        assertEquals(listOf("home"), workspaceViewModel.state.value.boardStack)
    }
}
