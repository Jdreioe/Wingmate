package io.github.jdreioe.wingmate.ui

import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceSelectionViewModelTest {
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
    fun `failed cloud refresh still shows cached voices`() = runTest {
        val operations = FakeVoiceSelectionOperations(
            settings = Settings(ttsEngine = TtsEngine.AZURE_USER_RESOURCE),
            cached = listOf(Voice(name = "da-DK-Christel", primaryLanguage = "da-DK")),
        ).apply { refreshFails = true }
        val viewModel = VoiceSelectionViewModel(operations)

        viewModel.onAction(VoiceSelectionAction.Load)

        val ready = viewModel.state.value as VoiceSelectionUiState.Ready
        assertEquals(listOf("da-DK-Christel"), ready.voices.map { it.name })
    }

    @Test
    fun `failed cloud refresh with no cached voices is retryable`() = runTest {
        val operations = FakeVoiceSelectionOperations(
            settings = Settings(ttsEngine = TtsEngine.AZURE_USER_RESOURCE),
        ).apply { refreshFails = true }
        val viewModel = VoiceSelectionViewModel(operations)

        viewModel.onAction(VoiceSelectionAction.Load)
        assertEquals(VoiceSelectionUiState.LoadFailed, viewModel.state.value)

        operations.refreshFails = false
        operations.refreshed = listOf(Voice(name = "en-US-Jenny", primaryLanguage = "en-US"))
        viewModel.onAction(VoiceSelectionAction.Load)

        assertTrue(viewModel.state.value is VoiceSelectionUiState.Ready)
    }

    @Test
    fun `choosing a multilingual voice prefers the filter language and aligns the primary language`() = runTest {
        val multilingual = Voice(
            name = "en-US-AvaMultilingual",
            primaryLanguage = "en-US",
            supportedLanguages = listOf("en-US", "da-DK"),
        )
        val operations = FakeVoiceSelectionOperations(
            settings = Settings(ttsEngine = TtsEngine.AZURE_USER_RESOURCE, primaryLanguage = "en-US"),
            refreshed = listOf(multilingual),
        )
        val viewModel = VoiceSelectionViewModel(operations)
        viewModel.onAction(VoiceSelectionAction.Load)

        viewModel.onAction(VoiceSelectionAction.VoiceSelected(multilingual, filterLanguage = "da-DK"))

        assertEquals("da-DK", operations.selected?.selectedLanguage)
        assertEquals("da-DK", operations.settings.primaryLanguage)
        assertEquals(VoiceSelectionEvent.VoiceChosen, viewModel.events.first())
    }

    @Test
    fun `setup lists the chosen engine and saves it only together with the voice`() = runTest {
        val voice = Voice(name = "en-US-Jenny", primaryLanguage = "en-US")
        val operations = FakeVoiceSelectionOperations(
            settings = Settings(ttsEngine = TtsEngine.SYSTEM),
            refreshed = listOf(voice),
        )
        val viewModel = VoiceSelectionViewModel(operations, engineToSave = TtsEngine.AZURE_USER_RESOURCE)

        viewModel.onAction(VoiceSelectionAction.Load)
        assertEquals(listOf(voice), (viewModel.state.value as VoiceSelectionUiState.Ready).voices)
        assertEquals(TtsEngine.SYSTEM, operations.settings.ttsEngine)

        viewModel.onAction(VoiceSelectionAction.VoiceSelected(voice, filterLanguage = null))

        assertEquals(voice.name, operations.selected?.name)
        assertEquals(TtsEngine.AZURE_USER_RESOURCE, operations.settings.ttsEngine)
    }

    @Test
    fun `saving a voice's settings in setup also saves its engine`() = runTest {
        val voice = Voice(name = "en-US-Neural2-A", primaryLanguage = "en-US")
        val operations = FakeVoiceSelectionOperations(settings = Settings(ttsEngine = TtsEngine.SYSTEM), refreshed = listOf(voice))
        val viewModel = VoiceSelectionViewModel(operations, engineToSave = TtsEngine.GOOGLE_CLOUD)
        viewModel.onAction(VoiceSelectionAction.Load)

        viewModel.onAction(VoiceSelectionAction.VoiceSettingsSaved(voice))

        assertEquals(TtsEngine.GOOGLE_CLOUD, operations.settings.ttsEngine)
    }

    @Test
    fun `a failed preview is shown on that voice and does not choose it`() = runTest {
        val voice = Voice(name = "en-US-Jenny", primaryLanguage = "en-US")
        val operations = FakeVoiceSelectionOperations(
            settings = Settings(ttsEngine = TtsEngine.AZURE_USER_RESOURCE),
            refreshed = listOf(voice),
        ).apply { previewFails = true }
        val viewModel = VoiceSelectionViewModel(operations)
        viewModel.onAction(VoiceSelectionAction.Load)

        viewModel.onAction(VoiceSelectionAction.PreviewToggled(voice, "Hello"))

        val ready = viewModel.state.value as VoiceSelectionUiState.Ready
        assertEquals(VoicePreview.Failed("en-US-Jenny"), ready.preview)
        assertEquals(null, operations.selected)
    }

    @Test
    fun `choosing the saved voice again keeps its speed and pitch`() = runTest {
        val listed = Voice(name = "system-default", primaryLanguage = "en-US")
        val operations = FakeVoiceSelectionOperations(
            settings = Settings(),
            system = listOf(listed),
            selected = listed.copy(rate = 1.2, pitch = 0.9),
        )
        val viewModel = VoiceSelectionViewModel(operations)
        viewModel.onAction(VoiceSelectionAction.Load)

        viewModel.onAction(VoiceSelectionAction.VoiceSelected(listed, filterLanguage = null))

        assertEquals(1.2, operations.selected?.rate)
        assertEquals(0.9, operations.selected?.pitch)
    }

    @Test
    fun `failed selection keeps the list and reports the failure`() = runTest {
        val voice = Voice(name = "system-default", primaryLanguage = "en-US")
        val operations = FakeVoiceSelectionOperations(settings = Settings(), system = listOf(voice))
            .apply { selectFails = true }
        val viewModel = VoiceSelectionViewModel(operations)
        viewModel.onAction(VoiceSelectionAction.Load)

        viewModel.onAction(VoiceSelectionAction.VoiceSelected(voice, filterLanguage = null))

        val ready = viewModel.state.value as VoiceSelectionUiState.Ready
        assertTrue(ready.saveFailed)
        assertEquals(listOf(voice), ready.voices)
    }

    @Test
    fun `switching engines clears stale voices to Loading before loading the new engine`() = runTest {
        val azureVoice = Voice(name = "azure-voice", primaryLanguage = "en-US")
        val googleVoice = Voice(name = "google-voice", primaryLanguage = "en-US")
        val observedStates = mutableListOf<VoiceSelectionUiState>()
        lateinit var viewModel: VoiceSelectionViewModel
        val operations = object : VoiceSelectionOperations by FakeVoiceSelectionOperations(
            settings = Settings(ttsEngine = TtsEngine.AZURE_USER_RESOURCE),
            refreshed = listOf(azureVoice),
        ) {
            var currentEngine = TtsEngine.AZURE_USER_RESOURCE
            override suspend fun settings(): Settings = Settings(ttsEngine = currentEngine)
            override suspend fun refreshCloudVoices(engine: TtsEngine): List<Voice> {
                observedStates += viewModel.state.value
                return if (engine == TtsEngine.GOOGLE_CLOUD) listOf(googleVoice) else listOf(azureVoice)
            }
            override suspend fun cachedVoices(engine: TtsEngine): List<Voice> = emptyList()
        }
        viewModel = VoiceSelectionViewModel(operations)
        viewModel.onAction(VoiceSelectionAction.Load)
        assertEquals(TtsEngine.AZURE_USER_RESOURCE, (viewModel.state.value as VoiceSelectionUiState.Ready).engine)

        observedStates.clear()
        operations.currentEngine = TtsEngine.GOOGLE_CLOUD
        viewModel.onAction(VoiceSelectionAction.Load)

        assertEquals(listOf(VoiceSelectionUiState.Loading), observedStates)
        val ready = viewModel.state.value as VoiceSelectionUiState.Ready
        assertEquals(TtsEngine.GOOGLE_CLOUD, ready.engine)
        assertEquals(listOf(googleVoice), ready.voices)
    }

    @Test
    fun `first cloud load shows cached voices immediately before network refresh completes`() = runTest {
        val cachedVoice = Voice(name = "en-US-Cached", primaryLanguage = "en-US")
        val freshVoice = Voice(name = "en-US-Fresh", primaryLanguage = "en-US")
        val networkGate = CompletableDeferred<List<Voice>>()
        val operations = object : VoiceSelectionOperations by FakeVoiceSelectionOperations(
            settings = Settings(ttsEngine = TtsEngine.GOOGLE_CLOUD),
            cached = listOf(cachedVoice),
        ) {
            override suspend fun refreshCloudVoices(engine: TtsEngine): List<Voice> = networkGate.await()
        }
        val viewModel = VoiceSelectionViewModel(operations)

        viewModel.onAction(VoiceSelectionAction.Load)

        val immediate = viewModel.state.value as VoiceSelectionUiState.Ready
        assertEquals(listOf(cachedVoice), immediate.voices)

        networkGate.complete(listOf(freshVoice))

        val updated = viewModel.state.value as VoiceSelectionUiState.Ready
        assertEquals(listOf(freshVoice, cachedVoice), updated.voices)
    }

    @Test
    fun `fresh cached cloud catalog skips network refresh`() = runTest {
        val cachedVoice = Voice(name = "en-US-Cached", primaryLanguage = "en-US")
        var refreshCalls = 0
        val operations = object : VoiceSelectionOperations by FakeVoiceSelectionOperations(
            settings = Settings(ttsEngine = TtsEngine.AZURE_USER_RESOURCE),
            cached = listOf(cachedVoice),
        ) {
            override fun isCloudCatalogFresh(engine: TtsEngine): Boolean = true
            override suspend fun refreshCloudVoices(engine: TtsEngine): List<Voice> {
                refreshCalls++
                return emptyList()
            }
        }
        val viewModel = VoiceSelectionViewModel(operations)

        viewModel.onAction(VoiceSelectionAction.Load)

        val ready = viewModel.state.value as VoiceSelectionUiState.Ready
        assertEquals(listOf(cachedVoice), ready.voices)
        assertEquals(0, refreshCalls)
    }

    @Test
    fun `manual refresh bypasses a fresh cache and keeps voices visible while offline`() = runTest {
        val cachedVoice = Voice(name = "cached", primaryLanguage = "en-US")
        val freshVoice = Voice(name = "fresh", primaryLanguage = "da-DK")
        var request = CompletableDeferred<List<Voice>>()
        var refreshCalls = 0
        val operations = object : VoiceSelectionOperations by FakeVoiceSelectionOperations(
            settings = Settings(ttsEngine = TtsEngine.ELEVENLABS),
        ) {
            var catalog = listOf(cachedVoice)
            override suspend fun cachedVoices(engine: TtsEngine): List<Voice> = catalog
            override fun isCloudCatalogFresh(engine: TtsEngine): Boolean = true
            override suspend fun refreshCloudVoices(engine: TtsEngine): List<Voice> {
                refreshCalls++
                return request.await().also { catalog = it }
            }
        }
        val viewModel = VoiceSelectionViewModel(operations)
        viewModel.onAction(VoiceSelectionAction.Load)

        viewModel.onAction(VoiceSelectionAction.Refresh)
        viewModel.onAction(VoiceSelectionAction.Refresh)

        val refreshing = viewModel.state.value as VoiceSelectionUiState.Ready
        assertTrue(refreshing.isRefreshing)
        assertEquals(listOf(cachedVoice), refreshing.voices)
        assertEquals(1, refreshCalls)

        request.completeExceptionally(IllegalStateException("offline"))
        assertEquals(refreshing.copy(isRefreshing = false), viewModel.state.value)

        request = CompletableDeferred()
        viewModel.onAction(VoiceSelectionAction.Refresh)
        request.complete(listOf(freshVoice))

        val updated = viewModel.state.value as VoiceSelectionUiState.Ready
        assertEquals(listOf(freshVoice), updated.voices)
        assertEquals(listOf("da-DK"), updated.languages)
        assertEquals(false, updated.isRefreshing)
    }
}

internal class FakeVoiceSelectionOperations(
    var settings: Settings = Settings(),
    var system: List<Voice> = emptyList(),
    var refreshed: List<Voice> = emptyList(),
    var cached: List<Voice> = emptyList(),
    var selected: Voice? = null,
) : VoiceSelectionOperations {
    var refreshFails = false
    var selectFails = false
    var settingsWriteFails = false

    override suspend fun settings(): Settings = settings
    override suspend fun updateSettings(transform: (Settings) -> Settings) {
        check(!settingsWriteFails) { "write failed" }
        settings = transform(settings)
    }
    override suspend fun systemVoices(forceRefresh: Boolean): List<Voice> = system
    override suspend fun refreshCloudVoices(engine: TtsEngine): List<Voice> {
        check(!refreshFails) { "offline" }
        return refreshed
    }
    override suspend fun cachedVoices(engine: TtsEngine): List<Voice> = cached
    override suspend fun selectedVoice(): Voice? = selected
    override suspend fun selectVoice(voice: Voice) {
        check(!selectFails) { "write failed" }
        selected = voice
    }
    var previewFails = false
    override suspend fun previewVoice(voice: Voice, engine: TtsEngine, text: String) {
        check(!previewFails) { "offline" }
    }
    override suspend fun stopPreview() = Unit
    override fun reportEvent(event: String, vararg metadata: Pair<String, String>) = Unit
}
