import io.github.jdreioe.wingmate.application.BoardSetSpeechCacheUseCase
import io.github.jdreioe.wingmate.application.BoardSetUseCase
import io.github.jdreioe.wingmate.application.BoardsFacade
import io.github.jdreioe.wingmate.application.IosAlternateButtonAction
import io.github.jdreioe.wingmate.application.NoopFeatureUsageReporter
import io.github.jdreioe.wingmate.application.ObzExporter
import io.github.jdreioe.wingmate.application.SettingsUseCase
import io.github.jdreioe.wingmate.domain.obf.AlternateButtonAction
import io.github.jdreioe.wingmate.domain.obf.ButtonActionTrigger
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.ObfGrid
import io.github.jdreioe.wingmate.domain.obf.ObfLoadBoard
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentSource
import io.github.jdreioe.wingmate.domain.obf.alternateAction
import io.github.jdreioe.wingmate.domain.obf.alternateActions
import io.github.jdreioe.wingmate.domain.obf.withAlternateActions
import io.github.jdreioe.wingmate.infrastructure.InMemoryBoardRepository
import io.github.jdreioe.wingmate.infrastructure.InMemoryBoardSetRepository
import io.github.jdreioe.wingmate.infrastructure.InMemorySettingsRepository
import io.github.jdreioe.wingmate.infrastructure.InMemoryVoiceRepository
import io.github.jdreioe.wingmate.infrastructure.NoopSpeechService
import io.github.jdreioe.wingmate.infrastructure.ObfParser
import io.github.jdreioe.wingmate.platform.ShareService
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlternateButtonActionsPersistenceTest {

    @Test
    fun boardsFacade_assignsPreservesUpdatesAndRemovesAlternateActionsWithoutChangingPrimary() = runBlocking {
        val facade = createFacade()
        val screen = facade.createBoardSet("Synthetic Core", rows = 1, columns = 2, rootBoardName = "Home")
        val details = facade.createBoard(screen.id, name = "Food", rows = 1, columns = 1)

        // Create primary Button with alternate actions assigned.
        facade.upsertBoardCellButton(
            boardId = screen.rootBoardId,
            row = 0,
            col = 0,
            label = "Eat",
            vocalization = "eat",
            backgroundColor = null,
            borderColor = null,
            linkedBoardId = null,
            imageUrl = null,
            clearImage = false,
            actions = emptyList(),
            wordType = null,
            applyAlternateActions = true,
            alternateActions = listOf(
                IosAlternateButtonAction(
                    trigger = "double_tap",
                    label = "More",
                    vocalization = "I want more to eat",
                ),
                IosAlternateButtonAction(
                    trigger = "hold",
                    linkedBoardId = details.id,
                ),
                IosAlternateButtonAction(
                    trigger = "secondary_click",
                    actions = listOf(":speak"),
                ),
            ),
        )

        val snapshot = facade.loadBoardSnapshot(screen.rootBoardId)
        assertNotNull(snapshot)
        val cell = snapshot.cells.single()
        assertEquals("Eat", cell.label)
        assertEquals("eat", cell.vocalization)
        assertTrue(cell.actions.isEmpty())
        assertEquals(3, cell.alternateActions.size)
        assertEquals("double_tap", cell.alternateActions[0].trigger)
        assertEquals("I want more to eat", cell.alternateActions[0].vocalization)
        assertEquals(details.id, cell.alternateActions[1].linkedBoardId)
        assertEquals(listOf(":speak"), cell.alternateActions[2].actions)

        // Updating primary properties without applyAlternateActions preserves existing alternates.
        facade.upsertBoardCellButton(
            boardId = screen.rootBoardId,
            row = 0,
            col = 0,
            label = "Eat now",
            vocalization = "eat now",
            backgroundColor = "#A5D6A7",
            borderColor = null,
            linkedBoardId = null,
            imageUrl = null,
            clearImage = false,
            actions = emptyList(),
            wordType = null,
            applyAlternateActions = false,
        )
        val preserved = facade.listBoardCells(screen.rootBoardId).single()
        assertEquals("Eat now", preserved.label)
        assertEquals(3, preserved.alternateActions.size)

        // Removing all alternate actions leaves primary completely intact.
        facade.upsertBoardCellButton(
            boardId = screen.rootBoardId,
            row = 0,
            col = 0,
            label = "Eat now",
            vocalization = "eat now",
            backgroundColor = "#A5D6A7",
            borderColor = null,
            linkedBoardId = null,
            imageUrl = null,
            clearImage = false,
            actions = emptyList(),
            wordType = null,
            applyAlternateActions = true,
            alternateActions = emptyList(),
        )
        val cleared = facade.listBoardCells(screen.rootBoardId).single()
        assertEquals("Eat now", cleared.label)
        assertEquals("eat now", cleared.vocalization)
        assertTrue(cleared.alternateActions.isEmpty())
    }

    @Test
    fun duplicateAndDeleteBoard_remapsAndCleansUpAlternateBoardLinks() = runBlocking {
        val facade = createFacade()
        val screen = facade.createBoardSet("Synthetic Core", rows = 1, columns = 1, rootBoardName = "Home")
        val target = facade.createBoard(screen.id, name = "Drinks", rows = 1, columns = 1)

        facade.upsertBoardCellButton(
            boardId = screen.rootBoardId,
            row = 0,
            col = 0,
            label = "Drink",
            vocalization = "drink",
            backgroundColor = null,
            borderColor = null,
            linkedBoardId = null,
            imageUrl = null,
            clearImage = false,
            actions = emptyList(),
            wordType = null,
            applyAlternateActions = true,
            alternateActions = listOf(
                IosAlternateButtonAction(trigger = "hold", linkedBoardId = target.id),
                IosAlternateButtonAction(trigger = "double_tap", vocalization = "Water please"),
            ),
        )

        val copy = facade.duplicateBoardSet(screen.id)
        val copyHomeCell = facade.listBoardCells(copy.rootBoardId).single()
        val copiedLink = copyHomeCell.alternateActions.first { it.trigger == "hold" }.linkedBoardId
        assertNotNull(copiedLink)
        assertNotEquals(target.id, copiedLink)
        assertTrue(copiedLink in copy.boardIds)

        // Deleting the linked Page removes the dangling alternate link while keeping other alternates.
        facade.deleteBoard(screen.id, target.id)
        val updatedCell = facade.listBoardCells(screen.rootBoardId).single()
        assertEquals(listOf("double_tap"), updatedCell.alternateActions.map { it.trigger })
        assertEquals("Water please", updatedCell.alternateActions.single().vocalization)
    }

    @Test
    fun obfSerializationAndParser_roundTripAlternateActions() {
        val button = ObfButton(
            id = "b1",
            label = "Go",
            vocalization = "go",
        ).withAlternateActions(
            listOf(
                AlternateButtonAction(
                    trigger = ButtonActionTrigger.DoubleTap,
                    label = "Fast",
                    vocalization = "go fast",
                ),
                AlternateButtonAction(
                    trigger = ButtonActionTrigger.TripleTap,
                    action = ":clear",
                ),
                AlternateButtonAction(
                    trigger = ButtonActionTrigger.Hold,
                    loadBoard = ObfLoadBoard(id = "places", name = "Places"),
                ),
                AlternateButtonAction(
                    trigger = ButtonActionTrigger.SecondaryClick,
                    actions = listOf("+!", ":speak"),
                ),
            )
        )
        val board = ObfBoard(
            format = "open-board-0.1",
            id = "home",
            name = "Home",
            buttons = listOf(button),
            grid = ObfGrid(rows = 1, columns = 1, order = listOf(listOf("b1"))),
        )

        val serialized = ObzExporter().serializeBoard(board)
        val parsed = ObfParser().parseBoard(serialized).getOrThrow()
        val parsedButton = parsed.buttons.single()

        assertEquals("Go", parsedButton.label)
        assertEquals("go", parsedButton.vocalization)
        assertEquals(4, parsedButton.alternateActions.size)
        assertEquals("go fast", parsedButton.alternateAction(ButtonActionTrigger.DoubleTap)?.vocalization)
        assertEquals(listOf(":clear"), parsedButton.alternateAction(ButtonActionTrigger.TripleTap)?.resolvedActions())
        assertEquals("places", parsedButton.alternateAction(ButtonActionTrigger.Hold)?.loadBoard?.id)
        assertEquals(listOf("+!", ":speak"), parsedButton.alternateAction(ButtonActionTrigger.SecondaryClick)?.resolvedActions())
        assertNull(parsedButton.action)
    }

    private fun createFacade(): BoardsFacade {
        val boardRepo = InMemoryBoardRepository()
        val setRepo = InMemoryBoardSetRepository()
        val settingsRepo = InMemorySettingsRepository()
        val settingsUseCase = SettingsUseCase(settingsRepo)
        val voiceRepo = InMemoryVoiceRepository()
        val speechCache = BoardSetSpeechCacheUseCase(
            boardSetRepository = setRepo,
            boardRepository = boardRepo,
            settingsRepository = settingsRepo,
            voiceRepository = voiceRepo,
            speechService = NoopSpeechService(),
        )
        val boardSetUseCase = BoardSetUseCase(
            boardSetRepository = setRepo,
            boardRepository = boardRepo,
            featureUsageReporter = NoopFeatureUsageReporter(),
        )
        return BoardsFacade(
            boardSetUseCase = boardSetUseCase,
            boardRepository = boardRepo,
            settingsUseCase = settingsUseCase,
            boardSetSpeechCache = speechCache,
            shareService = object : ShareService {
                override fun shareAudio(filePath: String): Boolean = false
                override fun shareText(text: String): Boolean = false
                override fun shareFile(fileName: String, content: ByteArray): Boolean = true
            },
            speechDocuments = object : SpeechDocumentSource {
                override suspend fun fromDocx(content: ByteArray, fileName: String?) = error("Not used")
                override suspend fun fromDocxFile(path: String, fileName: String?) = error("Not used")
                override suspend fun fromLink(link: String) = error("Not used")
            },
        )
    }
}
