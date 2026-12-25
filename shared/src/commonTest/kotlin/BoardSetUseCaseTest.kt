import io.github.jdreioe.wingmate.application.BoardSetUseCase
import io.github.jdreioe.wingmate.application.BoardSetSpeechCacheUseCase
import io.github.jdreioe.wingmate.application.NoopFeatureUsageReporter
import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.obf.BoardSetGraph
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.ObfGrid
import io.github.jdreioe.wingmate.domain.obf.ObfKeyboardLayout
import io.github.jdreioe.wingmate.domain.obf.ObfLoadBoard
import io.github.jdreioe.wingmate.domain.obf.BoardActivationBehavior
import io.github.jdreioe.wingmate.domain.obf.BoardSettingsOverrides
import io.github.jdreioe.wingmate.domain.obf.SpeechUpdateResult
import io.github.jdreioe.wingmate.domain.obf.pageSettingsOverrides
import io.github.jdreioe.wingmate.domain.obf.withPageSettingsOverrides
import io.github.jdreioe.wingmate.domain.SpeechSegment
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.SettingsRepository
import io.github.jdreioe.wingmate.domain.SpeechService
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.VoiceRepository
import io.github.jdreioe.wingmate.domain.withLanguageOverride
import io.github.jdreioe.wingmate.infrastructure.InMemoryBoardRepository
import io.github.jdreioe.wingmate.infrastructure.InMemoryBoardSetRepository
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoardSetUseCaseTest {
    private val boardRepository = InMemoryBoardRepository()
    private val boardSetRepository = InMemoryBoardSetRepository()
    private val useCase = BoardSetUseCase(
        boardSetRepository,
        boardRepository,
        NoopFeatureUsageReporter()
    )

    @Test
    fun importedSpeechCanBeReopenedAndEditedWithoutChangingItsWords() = runBlocking {
        val speech = "Hej. Jeg hedder Jonas.\n\n## Afslutning\nTak fordi I lyttede."
        val created = useCase.importSpeech("Min tale", speech, 2, "Forrige", "Næste")
        val graph = assertNotNull(useCase.loadBoardSetGraph(created.id))
        assertEquals(listOf("Hej. Jeg hedder Jonas.", "Tak fordi I lyttede."),
            graph.boards.flatMap { it.buttons }.mapNotNull { it.vocalization })
        val page = graph.boards.first()
        val edited = page.copy(buttons = page.buttons.mapIndexed { index, button ->
            if (index == 0) button.copy(vocalization = "Hej alle sammen.") else button
        })
        useCase.saveBoardSetGraph(graph.copy(boards = listOf(edited) + graph.boards.drop(1))).getOrThrow()
        assertEquals("Hej alle sammen.", useCase.loadBoardSetGraph(created.id)?.rootBoard?.buttons?.first()?.vocalization)
        val second = useCase.importSpeech("Min tale", speech, 2, "Forrige", "Næste")
        assertNotEquals(created.id, second.id)
        assertEquals(2, useCase.listBoardSets().size)
    }

    @Test
    fun editedSpeechTextIsSavedIntoTheSameScreenAndAsksBeforeDroppingACustomizedButton() = runBlocking {
        val created = useCase.importSpeech("Min tale", "Hej.\n\nTak.\n\nFarvel.", 2, "Forrige", "Næste")
        val graph = assertNotNull(useCase.loadBoardSetGraph(created.id))
        useCase.saveBoardSetGraph(graph.copy(boards = graph.boards.map { board ->
            board.copy(buttons = board.buttons.map { if (it.vocalization == "Tak.") it.copy(backgroundColor = "#ff0000") else it })
        })).getOrThrow()
        val source = assertNotNull(useCase.speechSource(created.id))
        assertEquals("Hej.\n\nTak.\n\nFarvel.", source.text)
        suspend fun save(text: String, allowLostButtons: Boolean = false) =
            useCase.updateSpeech(created.id, source.copy(text = text), "Forrige", "Næste", allowLostButtons)
        suspend fun spoken() = assertNotNull(useCase.loadBoardSetGraph(created.id))
            .boards.flatMap { it.buttons }.mapNotNull { it.vocalization }

        assertEquals(SpeechUpdateResult.WouldLoseButtons(1), save("Hej."))
        assertEquals(listOf("Hej.", "Tak.", "Farvel."), spoken())

        val saved = assertIs<SpeechUpdateResult.Saved>(save("Hej.", allowLostButtons = true)).boardSet
        assertEquals(created.id, saved.id)
        assertEquals(listOf("Hej."), spoken())
        assertEquals(1, useCase.listBoardSets().size)

        useCase.toggleLocked(created.id)
        assertNull(useCase.speechSource(created.id))
        assertEquals(SpeechUpdateResult.NotEditable, save("Låst."))
        assertEquals(listOf("Hej."), spoken())
    }

    @Test
    fun fieldLanguageOverridesLanguageWithoutChangingTheSelectedVoice() {
        val selected = Voice(
            name = "multilingual-voice",
            primaryLanguage = "en-US",
            selectedLanguage = "en-US",
            pitch = 1.1,
            rate = 0.9
        )

        val danish = selected.withLanguageOverride("da-DK")

        assertEquals("multilingual-voice", danish?.name)
        assertEquals("da-DK", danish?.primaryLanguage)
        assertEquals("da-DK", danish?.selectedLanguage)
        assertEquals(1.1, danish?.pitch)
        assertEquals(0.9, danish?.rate)
        assertEquals(selected, selected.withLanguageOverride(null))
    }

    @Test
    fun saveAndLoadGraphKeepsEveryBoardAndLink() = runBlocking {
        val graph = linkedGraph()

        val saved = useCase.saveBoardSetGraph(graph).getOrThrow()
        val loaded = useCase.loadBoardSetGraph(saved.boardSet.id)

        assertNotNull(loaded)
        assertEquals(setOf("home", "food"), loaded.boardsById.keys)
        assertEquals("home", loaded.rootBoard?.id)
        assertEquals("food", loaded.rootBoard?.buttons?.single()?.loadBoard?.id)
    }

    @Test
    fun saveDoesNotBlockOnSpeechCaching() = runBlocking {
        val cache = BoardSetSpeechCacheUseCase(
            boardSetRepository,
            boardRepository,
            object : SettingsRepository {
                // Cloud engine so the cache pass actually reaches cacheSpeech.
                override suspend fun get(): Settings = Settings(ttsEngine = io.github.jdreioe.wingmate.domain.TtsEngine.AZURE_MANAGED)
                override suspend fun update(settings: Settings): Settings = settings
            },
            object : VoiceRepository {
                override suspend fun getVoices(): List<Voice> = emptyList()
                override suspend fun saveVoices(list: List<Voice>) = Unit
                override suspend fun saveSelected(voice: Voice) = Unit
                override suspend fun getSelected(): Voice? = null
            },
            object : SpeechService {
                // Never completes: a save that awaited the TTS cache pass would hang here.
                override suspend fun cacheSpeech(
                    text: String,
                    voice: Voice?,
                    pitch: Double?,
                    rate: Double?
                ): Boolean = awaitCancellation()
                override suspend fun speak(text: String, voice: Voice?, pitch: Double?, rate: Double?) = Unit
                override suspend fun speakSegments(segments: List<SpeechSegment>, voice: Voice?, pitch: Double?, rate: Double?) = Unit
                override suspend fun pause() = Unit
                override suspend fun stop() = Unit
                override suspend fun resume() = Unit
                override fun isPlaying(): Boolean = false
                override fun isPaused(): Boolean = false
            }
        )
        val blockingUseCase = BoardSetUseCase(
            boardSetRepository,
            boardRepository,
            NoopFeatureUsageReporter(),
            speechCache = cache
        )

        // The speech cache pass over every button must not gate persistence.
        val saved = withTimeoutOrNull(5_000) {
            blockingUseCase.saveBoardSetGraph(linkedGraph()).getOrThrow()
        }
        assertNotNull(saved, "saveBoardSetGraph blocked on the speech cache")
        delay(1)
    }

    @Test
    fun fieldLinkedFromHomeNavigatesToPeopleAfterSaveAndReload() = runBlocking {
        val source = linkedGraph()
        val people = source.boardsById.getValue("food").copy(name = "People")
        val home = source.rootBoard!!.copy(
            buttons = listOf(
                ObfButton(
                    id = "to-food",
                    label = "People",
                    locale = "da-DK",
                    backgroundColor = "#81D4FA",
                    loadBoard = ObfLoadBoard(id = people.id, name = people.name)
                )
            )
        )

        useCase.saveBoardSetGraph(source.copy(boards = listOf(home, people))).getOrThrow()
        val loaded = assertNotNull(useCase.loadBoardSetGraph("set"))
        val link = loaded.rootBoard?.buttons?.single()?.loadBoard

        assertEquals("People", loaded.resolveLinkedBoard(link)?.name)
        assertEquals("food", link?.id)
        assertEquals("People", link?.name)
        assertEquals("da-DK", loaded.rootBoard?.buttons?.single()?.locale)
        assertEquals("#81D4FA", loaded.rootBoard?.buttons?.single()?.backgroundColor)
    }

    @Test
    fun importedPathAndUniquePageNameLinksResolveToTheirPage() {
        val graph = linkedGraph()

        assertEquals(
            "food",
            graph.resolveLinkedBoard(ObfLoadBoard(path = "boards/food.obf"))?.id
        )
        assertEquals(
            "food",
            graph.resolveLinkedBoard(ObfLoadBoard(name = "FOOD"))?.id
        )
    }

    @Test
    fun duplicateGraphRemapsInternalBoardLinks() = runBlocking {
        val configured = linkedGraph().let { graph ->
            graph.copy(
                boardSet = graph.boardSet.copy(
                    screenSettings = BoardSettingsOverrides(showSymbols = false)
                ),
                boards = graph.boards.map { board ->
                    if (board.id == "food") {
                        board.withPageSettingsOverrides(
                            BoardSettingsOverrides(
                                activationBehavior = BoardActivationBehavior.SpeakOnly
                            )
                        )
                    } else {
                        board
                    }
                }
            )
        }
        useCase.saveBoardSetGraph(configured).getOrThrow()

        val copiedSet = assertNotNull(useCase.duplicateBoardSet("set"))
        val copied = assertNotNull(useCase.loadBoardSetGraph(copiedSet.id))
        val copiedTarget = copied.rootBoard?.buttons?.single()?.loadBoard?.id

        assertNotEquals("set", copiedSet.id)
        assertNotEquals("home", copiedSet.rootBoardId)
        assertTrue(copiedTarget in copiedSet.boardIds)
        assertNotEquals("food", copiedTarget)
        assertEquals(2, copied.boards.size)
        assertEquals(false, copied.boardSet.screenSettings.showSymbols)
        assertEquals(
            BoardActivationBehavior.SpeakOnly,
            copied.boards.first { it.id != copied.boardSet.rootBoardId }
                .pageSettingsOverrides()
                .activationBehavior
        )
    }

    @Test
    fun creatingBoardSetFromExamplesUsesFreshIdsAndRemapsLinks() = runBlocking {
        val source = linkedGraph()

        val importedSet = useCase.createBoardSetFromBoards("Examples", source.boards)
        val imported = assertNotNull(useCase.loadBoardSetGraph(importedSet.id))
        val importedTarget = imported.rootBoard?.buttons?.single()?.loadBoard?.id

        assertEquals("Examples", importedSet.name)
        assertEquals(2, imported.boards.size)
        assertNotEquals("home", importedSet.rootBoardId)
        assertTrue(importedTarget in importedSet.boardIds)
        assertNotEquals("food", importedTarget)
    }

    @Test
    fun creatingBoardSetFromExamplesRejectsAnEmptyList() = runBlocking {
        assertFailsWith<IllegalArgumentException> {
            useCase.createBoardSetFromBoards("Examples", emptyList())
        }
        Unit
    }

    @Test
    fun saveRejectsLinksOutsideTheBoardSet() = runBlocking {
        val source = linkedGraph()
        val brokenHome = source.rootBoard!!.copy(
            buttons = source.rootBoard!!.buttons.map {
                it.copy(loadBoard = ObfLoadBoard(id = "missing"))
            }
        )

        assertFailsWith<IllegalArgumentException> {
            useCase.saveBoardSetGraph(
                source.copy(boards = source.boards.map { if (it.id == "home") brokenHome else it })
            ).getOrThrow()
        }
        Unit
    }

    @Test
    fun savingADeletedBoardRemovesItFromTheRepository() = runBlocking {
        val original = linkedGraph()
        useCase.saveBoardSetGraph(original).getOrThrow()
        val homeOnly = original.copy(
            boardSet = original.boardSet.copy(boardIds = listOf("home")),
            boards = listOf(
                original.rootBoard!!.copy(
                    buttons = original.rootBoard!!.buttons.map { it.copy(loadBoard = null) }
                )
            )
        )

        useCase.saveBoardSetGraph(homeOnly).getOrThrow()

        assertEquals(null, boardRepository.getBoard("food"))
        assertEquals(listOf("home"), useCase.loadBoardSetGraph("set")?.boardSet?.boardIds)
    }

    @Test
    fun boardManagementOperationsUseThePersistedGraph() = runBlocking {
        useCase.saveBoardSetGraph(linkedGraph()).getOrThrow()

        assertEquals("Daily", useCase.renameBoardSet("set", "Daily")?.name)
        assertEquals("Meals", useCase.renameBoard("set", "food", "Meals")?.name)
        assertEquals("food", useCase.setRootBoard("set", "food")?.rootBoardId)

        val resized = assertNotNull(useCase.resizeBoard("set", "food", rows = 3, columns = 2))
        assertEquals(3, resized.grid?.rows)
        assertEquals(2, resized.grid?.columns)
        assertEquals("Meals", boardRepository.getBoard("food")?.name)
    }

    @Test
    fun addingKeyboardLayerPersistsKeyboardSemantics() = runBlocking {
        useCase.saveBoardSetGraph(linkedGraph()).getOrThrow()

        val symbols = assertNotNull(
            useCase.createBoard(
                boardSetId = "set",
                name = "Symbols",
                rows = 5,
                columns = 11,
                keyboardLayout = ObfKeyboardLayout.Symbols
            )
        )
        val reloaded = assertNotNull(boardRepository.getBoard(symbols.id))
        val set = assertNotNull(boardSetRepository.getBoardSet("set"))

        assertEquals(ObfKeyboardLayout.Symbols, reloaded.keyboardLayout)
        assertTrue(reloaded.compactGrid)
        assertTrue(reloaded.spellingMode)
        assertTrue(symbols.id in set.boardIds)
    }

    @Test
    fun sentenceCachingIsConfiguredPerBoardSet() = runBlocking {
        useCase.saveBoardSetGraph(linkedGraph()).getOrThrow()

        val updated = assertNotNull(useCase.setSentenceCaching("set", false))

        assertEquals(false, updated.cacheWholeSentences)
        assertEquals(false, useCase.loadBoardSetGraph("set")?.boardSet?.cacheWholeSentences)
    }

    @Test
    fun deletingNonRootBoardRemovesLinksAndTheBoard() = runBlocking {
        useCase.saveBoardSetGraph(linkedGraph()).getOrThrow()

        val updated = assertNotNull(useCase.deleteBoard("set", "food"))
        val home = assertNotNull(boardRepository.getBoard("home"))

        assertEquals(listOf("home"), updated.boardIds)
        assertEquals(null, boardRepository.getBoard("food"))
        assertEquals(null, home.buttons.single().loadBoard)
    }

    @Test
    fun duplicatingAKeyboardBoardSetRetainsKeyboardSemantics() = runBlocking {
        val originalSet = useCase.createKeyboardBoardSet("Keyboard")
        val original = assertNotNull(useCase.loadBoardSetGraph(originalSet.id))

        assertTrue(original.boards.all { it.isKeyboard })
        assertTrue(original.boards.all { it.spellingMode })
        assertTrue(original.boards.all { it.compactGrid })

        val copiedSet = assertNotNull(useCase.duplicateBoardSet(originalSet.id))
        val copied = assertNotNull(useCase.loadBoardSetGraph(copiedSet.id))

        assertNotEquals(originalSet.id, copiedSet.id)
        assertEquals(original.boards.size, copied.boards.size)
        assertTrue(copied.boards.all { it.isKeyboard })
        assertTrue(copied.boards.all { it.spellingMode })
        assertTrue(copied.boards.all { it.compactGrid })
        assertEquals(
            original.boards.map { it.keyboardLayout },
            copied.boards.map { it.keyboardLayout }
        )
        val copiedRoot = copied.boards.first { it.id == copiedSet.rootBoardId }
        assertEquals(ObfKeyboardLayout.Qwerty, copiedRoot.keyboardLayout)
        assertTrue(copied.boards.any { it.keyboardLayout == ObfKeyboardLayout.Symbols })
    }

    @Test
    fun loadBoardSetGraphFetchesBoardsInOneBatchInsteadOfPerPageLookup() = runBlocking {
        var getBoardCalls = 0
        val batches = mutableListOf<List<String>>()
        val backing = InMemoryBoardRepository()
        val countingBoards = object : BoardRepository by backing {
            override suspend fun getBoard(id: String): ObfBoard? {
                getBoardCalls++
                return backing.getBoard(id)
            }

            override suspend fun getBoards(ids: Collection<String>): List<ObfBoard> {
                batches += ids.toList()
                return backing.getBoards(ids)
            }

            // Reading every stored Page would make each Screen open slower with every other Screen.
            override suspend fun listBoards(): List<ObfBoard> = error("Only this Screen's Pages may be read")
        }
        val sets = InMemoryBoardSetRepository()
        val countingUseCase = BoardSetUseCase(sets, countingBoards, NoopFeatureUsageReporter())
        val pages = (1..25).map { index ->
            ObfBoard(format = "open-board-0.1", id = "p$index", name = "Page $index")
        }
        val set = ObfBoardSet(
            id = "big",
            name = "Big Starter",
            rootBoardId = "p1",
            boardIds = pages.map { it.id },
            createdAt = 1L,
            updatedAt = 1L,
        )
        backing.saveBoards(pages)
        sets.saveBoardSet(set)

        val graph = assertNotNull(countingUseCase.loadBoardSetGraph("big"))

        assertEquals(25, graph.boards.size)
        assertEquals(listOf(set.boardIds), batches)
        assertEquals(0, getBoardCalls)
    }

    private fun linkedGraph(): BoardSetGraph {
        val home = ObfBoard(
            format = "open-board-0.1",
            id = "home",
            name = "Home",
            buttons = listOf(
                ObfButton(id = "to-food", label = "Food", loadBoard = ObfLoadBoard(id = "food"))
            ),
            grid = ObfGrid(rows = 1, columns = 1, order = listOf(listOf("to-food")))
        )
        val food = ObfBoard(
            format = "open-board-0.1",
            id = "food",
            name = "Food",
            grid = ObfGrid(rows = 1, columns = 1, order = listOf(listOf(null)))
        )
        return BoardSetGraph(
            boardSet = ObfBoardSet(
                id = "set",
                name = "Everyday",
                rootBoardId = "home",
                boardIds = listOf("home", "food"),
                createdAt = 1,
                updatedAt = 1
            ),
            boards = listOf(home, food)
        )
    }
}
