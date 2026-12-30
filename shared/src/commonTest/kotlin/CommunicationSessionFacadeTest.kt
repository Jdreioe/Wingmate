import io.github.jdreioe.wingmate.application.CommunicationSessionFacade
import io.github.jdreioe.wingmate.application.QueuedCommunicationSession
import io.github.jdreioe.wingmate.application.SessionNotice
import io.github.jdreioe.wingmate.application.SettingsStateManager
import io.github.jdreioe.wingmate.domain.CommunicationSessionDataSource
import io.github.jdreioe.wingmate.domain.CommunicationSessionSnapshot
import io.github.jdreioe.wingmate.domain.CommunicationStorageError
import io.github.jdreioe.wingmate.domain.CommunicationStorageResult
import io.github.jdreioe.wingmate.domain.MessagePartSource
import io.github.jdreioe.wingmate.domain.Phrase
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.obf.BoardActivationBehavior
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.domain.obf.withWordType
import io.github.jdreioe.wingmate.infrastructure.InMemoryCommunicationSessionDataSource
import io.github.jdreioe.wingmate.infrastructure.InMemorySaidTextRepository
import io.github.jdreioe.wingmate.infrastructure.InMemorySettingsRepository
import io.github.jdreioe.wingmate.infrastructure.NoopSpeechService
import io.github.jdreioe.wingmate.infrastructure.OfflineSentenceGrammar
import io.github.jdreioe.wingmate.domain.withWording
import io.github.jdreioe.wingmate.domain.withoutWording
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class CommunicationSessionFacadeTest {
    @Test
    fun addedPhrasesAreSeparatedAndKeepTheirRecording() = facadeTest { facade ->
        val hello = Phrase(id = "hello", text = "Hello", recordingPath = "/hello.m4a", createdAt = 0)
        val world = Phrase(id = "world", text = "world", createdAt = 0)

        val afterHello = facade.activatePhrase(hello, 0, 0, BoardActivationBehavior.SpeakAndAdd)
        val afterWorld = facade.activatePhrase(world, afterHello.cursor, afterHello.cursor, BoardActivationBehavior.SpeakAndAdd)

        val message = facade.state().activeMessage
        assertEquals("Hello world ", message.displayText)
        assertEquals(message.displayText.length, afterWorld.cursor)
        assertEquals(true, afterWorld.shouldSpeak)
        val helloPart = message.parts.first()
        assertEquals(MessagePartSource.Phrase("hello"), helloPart.source)
        assertEquals("/hello.m4a", helloPart.recordingPath)
    }

    @Test
    fun aPhraseReplacesTheSelectedText() = facadeTest { facade ->
        facade.editText("I want coffee")
        val water = Phrase(id = "water", text = "water", createdAt = 0)

        facade.activatePhrase(water, start = 7, endExclusive = 13, BoardActivationBehavior.AddOnly)

        assertEquals("I want water ", facade.state().activeMessage.displayText)
    }

    @Test
    fun speakOnlyPhrasesLeaveTheMessageAlone() = facadeTest { facade ->
        val hello = Phrase(id = "hello", text = "Hello", createdAt = 0)

        val activation = facade.activatePhrase(hello, 0, 0, BoardActivationBehavior.SpeakOnly)

        assertEquals("", facade.state().activeMessage.displayText)
        assertEquals(true, activation.shouldSpeak)
    }

    @Test
    fun aMessageThatCannotBeLoadedAsksForRetry() = facadeTest(FailingDataSource()) { facade ->
        assertEquals(SessionNotice.StorageFailed, facade.state().notice)
    }

    private val page = ObfBoard(
        format = "open-board-0.1",
        id = "travel",
        locale = "da-DK",
        buttons = listOf(ObfButton(id = "walk", label = "gå").withWordType(WordType.Verb)),
    )

    @Test
    fun optInGrammarKeepsTheButtonAndChangesOnlyTheLastWord() = facadeTest(
        settings = Settings(smartGrammarEnabled = true)
    ) { facade ->
        facade.editText("Jeg")
        facade.appendScreenPart("gå", "core", page.id, "walk", false, vocabularyPage = page)
        val selected = facade.state().activeMessage.parts.last()
        assertEquals("Jeg går", facade.state().activeMessage.spokenText)
        assertEquals(listOf("gå", "går", "gik", "gået"), selected.screenWord?.forms)
        facade.selectWordForm(selected, "gik")
        val past = facade.state().activeMessage
        assertEquals("Jeg gik", past.displayText)
        assertEquals(past.displayText, past.spokenText)
        assertEquals(selected.source, past.parts.last().source)
        facade.selectWordForm(selected, "gå")
        facade.selectWordForm(past.parts.last(), "invalid")
        assertEquals(past, facade.state().activeMessage)
        facade.swapHeldMessage()
        facade.swapHeldMessage()
        facade.selectWordForm(past.parts.last(), "gå")
        assertEquals("Jeg gå", facade.state().activeMessage.spokenText)
    }

    @Test
    fun danishStarterButtonErCanChangeTenseWithoutAddingAnotherButton() = facadeTest(
        settings = Settings(smartGrammarEnabled = true)
    ) { facade ->
        val home = page.copy(buttons = listOf(ObfButton(id = "is", label = "er").withWordType(WordType.Verb)))
        facade.editText("Jeg")
        facade.appendScreenPart("er", "core", home.id, "is", false, vocabularyPage = home)
        val message = facade.state().activeMessage
        assertEquals("Jeg er", message.spokenText)
        val selected = message.parts.last()
        assertEquals(listOf("er", "var", "været", "være"), selected.screenWord?.forms)

        facade.selectWordForm(selected, "var")
        assertEquals("Jeg var", facade.state().activeMessage.displayText)
        assertEquals("Jeg var", facade.state().activeMessage.spokenText)
    }

    @Test
    fun choosingADefiniteNounUpdatesSpeechWithoutChangingTheButton() = facadeTest(
        settings = Settings(smartGrammarEnabled = true)
    ) { facade ->
        val button = ObfButton(id = "chair", label = "kørestol").withWordType(WordType.Noun)
        val home = page.copy(buttons = listOf(button))
        facade.editText("Hent")
        facade.appendScreenPart("kørestol", "core", home.id, button.id, false, vocabularyPage = home)
        val selected = facade.state().activeMessage.parts.last()
        assertEquals(listOf("kørestol", "kørestolen", "kørestole", "kørestols"), selected.screenWord?.forms)
        facade.selectWordForm(selected, "kørestolen")
        val message = facade.state().activeMessage
        assertEquals("Hent kørestolen", message.displayText)
        assertEquals(message.displayText, message.spokenText)
        assertEquals(selected.source, message.parts.last().source)
    }

    @Test
    fun aMultiwordComparisonCanBeReplacedAndRestoredAsOneSelection() = facadeTest(
        settings = Settings(smartGrammarEnabled = true)
    ) { facade ->
        val button = ObfButton(id = "afraid", label = "bange").withWordType(WordType.Descriptor)
        val home = page.copy(buttons = listOf(button))
        facade.editText("Jeg er")
        facade.appendScreenPart("bange", "core", home.id, button.id, false, vocabularyPage = home)
        val original = facade.state().activeMessage
        facade.selectWordForm(original.parts.last(), "mere bange")
        val changed = facade.state().activeMessage
        assertEquals("Jeg er mere bange", changed.displayText)
        assertEquals(changed.displayText, changed.spokenText)
        assertEquals(original.parts.size, changed.parts.size)
        facade.selectWordForm(changed.parts.last(), "bange")
        assertEquals(original, facade.state().activeMessage)
    }

    @Test
    fun sentencePreviewIsOptionalReversibleAndCannotOverwriteNewerEdits() = facadeTest(
        settings = Settings(smartGrammarEnabled = true)
    ) { facade ->
        val apple = ObfButton(id = "apple", label = "apple").withWordType(WordType.Noun)
        val home = page.copy(locale = "en", buttons = listOf(apple))
        facade.editText("He want two")
        facade.appendScreenPart("apple", "core", home.id, apple.id, false, vocabularyPage = home)
        runCurrent()
        val original = facade.state().activeMessage
        assertEquals("He want two apple", original.displayText)
        val preview = requireNotNull(facade.state().sentenceEdit)
        assertEquals("He wants two apples", preview.replacement.displayText)
        facade.applySentenceEdit(preview)
        runCurrent()
        val applied = facade.state()
        assertEquals(original.parts.last().source, applied.activeMessage.parts.last().source)
        assertEquals("He wants two apples", applied.activeMessage.spokenText)
        val undo = requireNotNull(applied.sentenceEdit)
        assertEquals(true, undo.isUndo)
        facade.applySentenceEdit(undo)
        runCurrent()
        assertEquals(original, facade.state().activeMessage)
        facade.applySentenceEdit(preview)
        assertEquals(original, facade.state().activeMessage)
        facade.editText("Something else")
        facade.applySentenceEdit(undo)
        assertEquals("Something else", facade.state().activeMessage.displayText)
    }

    @Test
    fun undoFixRestoresTheExactAbbreviatedDraft() = facadeTest(
        settings = Settings(smartGrammarEnabled = true)
    ) { facade ->
        facade.editText("cn u hlp me pls?")
        runCurrent()
        val original = facade.state().activeMessage
        assertEquals("cn u hlp me pls?", original.spokenText)
        facade.applySentenceEdit(requireNotNull(facade.state().sentenceEdit))
        runCurrent()
        val fixed = facade.state()
        assertEquals("Can you help me please?", fixed.activeMessage.spokenText)
        facade.applySentenceEdit(requireNotNull(fixed.sentenceEdit))
        runCurrent()
        assertEquals(original, facade.state().activeMessage)
    }

    @Test
    fun grammarIsOffByDefault() = facadeTest { facade ->
        facade.editText("I tired")
        runCurrent()
        assertEquals(null, facade.state().sentenceEdit)
        facade.editText("Jeg")
        facade.appendScreenPart("gå", "core", page.id, "walk", false, vocabularyPage = page)
        assertEquals("Jeg gå", facade.state().activeMessage.displayText)
        assertEquals(null, facade.state().activeMessage.parts.last().screenWord)
    }

    @Test
    fun grammarSkipsRecordingsSpellingAndActionText() = facadeTest(
        settings = Settings(smartGrammarEnabled = true)
    ) { facade ->
        val recorded = page.copy(buttons = listOf(page.buttons.single().copy(soundId = "personal")))
        facade.appendScreenPart("gå", "core", page.id, "walk", false, vocabularyPage = recorded)
        facade.appendScreenPart("gå", "core", page.id, "walk", true, vocabularyPage = page)
        facade.appendScreenPart("gå", "core", page.id, "walk", false)
        val message = facade.state().activeMessage
        assertEquals("gågå gå", message.spokenText)
        assertEquals(emptyList(), message.parts.mapNotNull { it.screenWord })
    }

    @Test
    fun aRememberedWordingIsOfferedInsteadOfTheGrammarSuggestion() = facadeTest(
        settings = Settings(smartGrammarEnabled = true)
    ) { facade ->
        facade.editText("me hungry")
        runCurrent()
        val draft = requireNotNull(facade.state().wordingDraft)
        assertEquals("I am hungry", draft.wording)

        settingsManager.updateSettings { it.withWording(draft.selection.displayText, "I could eat a horse") }
        facade.useWording(draft, "I could eat a horse")
        runCurrent()
        assertEquals("I could eat a horse", facade.state().activeMessage.spokenText)
        facade.applySentenceEdit(requireNotNull(facade.state().sentenceEdit))
        runCurrent()
        assertEquals(draft.selection, facade.state().activeMessage)
        assertEquals("I could eat a horse", facade.state().sentenceEdit?.replacement?.displayText)

        settingsManager.updateSettings { it.withoutWording("me hungry") }
        runCurrent()
        assertEquals("I am hungry", facade.state().sentenceEdit?.replacement?.displayText)
    }

    @Test
    fun rewordingAnAppliedFixStillStartsFromTheOriginalSelection() = facadeTest(
        settings = Settings(smartGrammarEnabled = true)
    ) { facade ->
        facade.editText("me hungry")
        runCurrent()
        facade.applySentenceEdit(requireNotNull(facade.state().sentenceEdit))
        runCurrent()
        val draft = requireNotNull(facade.state().wordingDraft)
        assertEquals("me hungry", draft.selection.displayText)
        assertEquals("I am hungry", draft.wording)

        facade.useWording(draft, "Feed me")
        assertEquals("Feed me", facade.state().activeMessage.displayText)
        facade.applySentenceEdit(requireNotNull(facade.state().sentenceEdit))
        assertEquals("me hungry", facade.state().activeMessage.displayText)
        facade.editText("Something else")
        facade.useWording(draft, "Feed me")
        assertEquals("Something else", facade.state().activeMessage.displayText)
    }

    @Test
    fun savingTheSelectionUnchangedStopsTheSuggestion() = facadeTest(
        settings = Settings(smartGrammarEnabled = true)
    ) { facade ->
        facade.editText("me hungry")
        runCurrent()
        settingsManager.updateSettings { it.withWording("me hungry", "me hungry") }
        facade.useWording(requireNotNull(facade.state().wordingDraft), "me hungry")
        runCurrent()
        assertEquals("me hungry", facade.state().activeMessage.displayText)
        assertEquals(null, facade.state().sentenceEdit)
    }

    @Test
    fun twoButtonsCanBeRewordedWithoutASuggestion() = facadeTest(
        settings = Settings(smartGrammarEnabled = true)
    ) { facade ->
        facade.appendScreenPart("mom", "core", page.id, "mom", false)
        assertEquals(null, facade.state().wordingDraft)
        facade.appendScreenPart("hospital", "core", page.id, "hospital", false)
        runCurrent()
        assertEquals(null, facade.state().sentenceEdit)
        assertEquals("mom hospital", facade.state().wordingDraft?.wording)
    }

    private lateinit var settingsManager: SettingsStateManager

    /** Runs [block] once the session has loaded its Message. */
    private fun facadeTest(
        dataSource: CommunicationSessionDataSource = InMemoryCommunicationSessionDataSource(),
        settings: Settings = Settings(),
        block: suspend TestScope.(CommunicationSessionFacade) -> Unit,
    ) = runTest {
        // SettingsStateManager loads on Dispatchers.Main.
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val session = QueuedCommunicationSession(
                dataSource = dataSource,
                speechService = NoopSpeechService(),
                saidTextRepository = InMemorySaidTextRepository(),
                currentSettings = { settings },
                scope = backgroundScope,
            )
            runCurrent()
            val repository = InMemorySettingsRepository().apply { update(settings) }
            val manager = SettingsStateManager(repository).also { settingsManager = it }
            session.observeSentenceSuggestions(manager.settings, OfflineSentenceGrammar::suggest)
            block(CommunicationSessionFacade(session, manager))
        } finally {
            Dispatchers.resetMain()
        }
    }

    private class FailingDataSource : CommunicationSessionDataSource {
        override suspend fun load(): CommunicationStorageResult<CommunicationSessionSnapshot> =
            CommunicationStorageResult.Failure(CommunicationStorageError.Unavailable)

        override suspend fun save(snapshot: CommunicationSessionSnapshot): CommunicationStorageResult<Unit> =
            CommunicationStorageResult.Failure(CommunicationStorageError.WriteFailed)
    }
}
