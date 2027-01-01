package io.github.jdreioe.wingmate.ui

import androidx.lifecycle.SavedStateHandle
import io.github.jdreioe.wingmate.application.BackupRestoreResult
import io.github.jdreioe.wingmate.application.EditingAccessState
import io.github.jdreioe.wingmate.application.FeatureUsageEvents
import io.github.jdreioe.wingmate.domain.ElevenLabsSubscriptionUsage
import io.github.jdreioe.wingmate.domain.PronunciationEntry
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.withWording
import io.github.jdreioe.wingmate.domain.StartupMode
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.obf.BoardActivationBehavior
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.infrastructure.ArasaacDownloadProgress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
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
    fun `initialize loads settings and status into the ready state`() = runTest {
        val operations = FakeSettingsOperations().apply {
            settings = Settings(ttsEngine = TtsEngine.GOOGLE_CLOUD, gridColumns = 5)
            googleConfigured = true
            elevenLabsConfigured = true
            boardSets += boardSet("set-1")
        }
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)

        viewModel.onAction(SettingsAction.Initialize)

        val state = viewModel.state.value
        assertFalse(state.isLoading)
        assertFalse(state.loadFailed)
        assertEquals(TtsEngine.GOOGLE_CLOUD, state.settings.ttsEngine)
        assertEquals(5, state.settings.gridColumns)
        assertTrue(state.googleCredentialConfigured)
        assertTrue(state.elevenLabsCredentialConfigured)
        assertEquals(listOf("set-1"), state.boardSets.map { it.id })
    }

    @Test
    fun `ElevenLabs tools follow saved and removed credentials`() = runTest {
        val viewModel = SettingsViewModel(SavedStateHandle(), FakeSettingsOperations())
        viewModel.onAction(SettingsAction.Initialize)
        assertFalse(viewModel.state.value.elevenLabsCredentialConfigured)

        viewModel.onAction(SettingsAction.ElevenLabsSetupCompleted)
        assertTrue(viewModel.state.value.elevenLabsCredentialConfigured)

        viewModel.onAction(SettingsAction.ElevenLabsSetupOpened)
        viewModel.onAction(SettingsAction.ElevenLabsCredentialCleared)
        viewModel.onAction(SettingsAction.BackClicked)
        assertEquals(SettingsRoute.Category(SettingsTab.Speech), viewModel.state.value.route)
        assertFalse(viewModel.state.value.elevenLabsCredentialConfigured)
    }

    @Test
    fun `settings prefetches ElevenLabs usage and keeps it visible while refreshing`() = runTest {
        val first = ElevenLabsSubscriptionUsage(creditsUsed = 4, includedCredits = 10, resetAtEpochSeconds = null)
        val operations = FakeSettingsOperations().apply {
            settings = Settings(ttsEngine = TtsEngine.ELEVENLABS)
            elevenLabsConfigured = true
            loadElevenLabsUsage = { first }
        }
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)
        assertEquals(SettingsRoute.Home, viewModel.state.value.route)
        assertEquals(ElevenLabsUsageState.Loaded(first), viewModel.state.value.elevenLabsUsage)

        val response = CompletableDeferred<ElevenLabsSubscriptionUsage?>()
        operations.loadElevenLabsUsage = { response.await() }
        viewModel.onAction(SettingsAction.ElevenLabsUsageRefreshRequested)
        assertEquals(ElevenLabsUsageState.Loaded(first), viewModel.state.value.elevenLabsUsage)

        val updated = first.copy(creditsUsed = 5)
        response.complete(updated)
        assertEquals(ElevenLabsUsageState.Loaded(updated), viewModel.state.value.elevenLabsUsage)

        viewModel.onAction(SettingsAction.ElevenLabsCredentialCleared)
        assertEquals(ElevenLabsUsageState.Loading, viewModel.state.value.elevenLabsUsage)
    }

    @Test
    fun `ElevenLabs usage only loads while ElevenLabs is selected`() = runTest {
        var requests = 0
        val operations = FakeSettingsOperations().apply {
            settings = Settings(ttsEngine = TtsEngine.SYSTEM)
            elevenLabsConfigured = true
            loadElevenLabsUsage = {
                requests++
                null
            }
        }
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)
        assertEquals(0, requests)

        viewModel.onAction(SettingsAction.TtsEngineSelected(TtsEngine.ELEVENLABS))
        assertEquals(1, requests)

        viewModel.onAction(SettingsAction.TtsEngineSelected(TtsEngine.GOOGLE_CLOUD))
        viewModel.onAction(SettingsAction.ElevenLabsUsageRefreshRequested)
        assertEquals(1, requests)
    }

    @Test
    fun `load failure is retryable`() = runTest {
        val operations = FakeSettingsOperations()
        operations.loadError = IllegalStateException("disk broken")
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)

        viewModel.onAction(SettingsAction.Initialize)
        assertTrue(viewModel.state.value.loadFailed)

        operations.loadError = null
        viewModel.onAction(SettingsAction.RetryLoad)
        assertFalse(viewModel.state.value.isLoading)
        assertFalse(viewModel.state.value.loadFailed)
    }

    @Test
    fun `value changes persist and update the shown state`() = runTest {
        val operations = FakeSettingsOperations()
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)

        viewModel.onAction(SettingsAction.SpeechPolicyChanged(
            io.github.jdreioe.wingmate.domain.SpeechPolicy.SentenceOnly
        ))
        viewModel.onAction(SettingsAction.StartupModeChanged(StartupMode.Screens))

        assertEquals(
            io.github.jdreioe.wingmate.domain.SpeechPolicy.SentenceOnly,
            viewModel.state.value.settings.speechPolicy,
        )
        assertEquals(StartupMode.Screens, operations.settings.startupMode)
        assertEquals(StartupMode.Screens, viewModel.state.value.settings.startupMode)
    }

    @Test
    fun `failed save stays visible with the user's choice until retry succeeds`() = runTest {
        val operations = FakeSettingsOperations()
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)

        operations.failNextUpdate = true
        viewModel.onAction(SettingsAction.HighContrastModeChanged(true))
        runCurrent()

        // The choice remains visible and the failure is surfaced for retry.
        assertTrue(viewModel.state.value.saveFailed)
        assertTrue(viewModel.state.value.settings.highContrastMode)
        assertFalse(operations.settings.highContrastMode)

        operations.failNextUpdate = false
        viewModel.onAction(SettingsAction.RetrySave)

        assertFalse(viewModel.state.value.saveFailed)
        assertTrue(operations.settings.highContrastMode)
    }

    @Test
    fun `a chosen voice opens Hear your voice, whose Back returns to the list and Done to Speech`() = runTest {
        val viewModel = SettingsViewModel(SavedStateHandle(), FakeSettingsOperations())
        viewModel.onAction(SettingsAction.Initialize)
        viewModel.onAction(SettingsAction.CategorySelected(SettingsTab.Speech))
        viewModel.onAction(SettingsAction.VoiceSelectionOpened)

        viewModel.onAction(SettingsAction.VoiceChosen)
        assertEquals(SettingsRoute.VoiceTest, viewModel.state.value.route)
        viewModel.onAction(SettingsAction.BackClicked)
        assertEquals(SettingsRoute.VoiceSelection, viewModel.state.value.route)

        viewModel.onAction(SettingsAction.VoiceChosen)
        viewModel.onAction(SettingsAction.VoiceTestDone)
        assertEquals(SettingsRoute.Category(SettingsTab.Speech), viewModel.state.value.route)
    }

    @Test
    fun `back pops speech sub-pages, categories, then closes settings`() = runTest {
        val viewModel = SettingsViewModel(SavedStateHandle(), FakeSettingsOperations())
        viewModel.onAction(SettingsAction.Initialize)

        viewModel.onAction(SettingsAction.CategorySelected(SettingsTab.Display))
        viewModel.onAction(SettingsAction.CategorySelected(SettingsTab.Speech))
        viewModel.onAction(SettingsAction.VoiceSelectionOpened)

        viewModel.onAction(SettingsAction.BackClicked)
        assertEquals(SettingsRoute.Category(SettingsTab.Speech), viewModel.state.value.route)

        viewModel.onAction(SettingsAction.BackClicked)
        assertEquals(SettingsRoute.Home, viewModel.state.value.route)

        viewModel.onAction(SettingsAction.CategorySelected(SettingsTab.Privacy))
        viewModel.onAction(SettingsAction.PronunciationOpened)
        viewModel.onAction(SettingsAction.BackClicked)
        assertEquals(SettingsRoute.Home, viewModel.state.value.route)

        val closed = async { viewModel.events.first() }
        viewModel.onAction(SettingsAction.BackClicked)
        assertEquals(SettingsEvent.Close, closed.await())
    }

    @Test
    fun `category route survives process recreation`() {
        val savedState = SavedStateHandle()
        val first = SettingsViewModel(savedState, FakeSettingsOperations())
        first.onAction(SettingsAction.CategorySelected(SettingsTab.Accessibility))

        val restored = SettingsViewModel(savedState, FakeSettingsOperations())

        assertEquals(
            SettingsRoute.Category(SettingsTab.Accessibility),
            restored.state.value.route,
        )
    }

    @Test
    fun `arasaac download records progress outcome and failures`() = runTest {
        val operations = FakeSettingsOperations().apply {
            downloadResult = ArasaacDownloadProgress(completed = 8, total = 10, failed = 2)
        }
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)

        viewModel.onAction(SettingsAction.DownloadArasaacClicked)

        assertNull(viewModel.state.value.arasaacProgress)
        assertTrue(viewModel.state.value.arasaacDownloadFailed)
        assertEquals(2, viewModel.state.value.arasaacFailedCount)
        assertEquals(8, viewModel.state.value.cachedArasaacSymbols)
    }

    @Test
    fun `dictionary edits reload entries`() = runTest {
        val operations = FakeSettingsOperations()
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)

        viewModel.onAction(SettingsAction.PronunciationOpened)
        viewModel.onAction(SettingsAction.DictionaryEntryAdded("cat", "kæt", "ipa"))

        assertEquals(
            listOf(PronunciationEntry("cat", "kæt", "ipa")),
            viewModel.state.value.dictionaryEntries,
        )

        viewModel.onAction(SettingsAction.DictionaryEntryDeleted("cat"))
        assertTrue(viewModel.state.value.dictionaryEntries.isEmpty())
    }

    @Test
    fun `finishing a slider keeps a wording saved since Settings loaded`() = runTest {
        val operations = FakeSettingsOperations()
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)
        operations.settings = operations.settings.withWording("me tea", "Tea, please")

        viewModel.onAction(SettingsAction.GridColumnsChanged(5))
        viewModel.onAction(SettingsAction.GridColumnsChangeFinished)

        assertEquals(5, operations.settings.gridColumns)
        assertEquals(listOf("Tea, please"), operations.settings.personalWordings.map { it.wording })
    }

    @Test
    fun `labels cannot be turned off while symbols stay visible`() = runTest {
        val operations = FakeSettingsOperations().apply {
            settings = Settings(showLabels = true, showSymbols = false)
        }
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)

        viewModel.onAction(SettingsAction.ShowLabelsChanged(false))

        assertTrue(viewModel.state.value.settings.showLabels)
    }

    @Test
    fun `consent change enables reporting and reports the event`() = runTest {
        val operations = FakeSettingsOperations()
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)

        viewModel.onAction(SettingsAction.FeatureReportingChanged(true))

        assertTrue(viewModel.state.value.settings.featureUsageReportingEnabled)
        assertTrue(operations.reportingEnabled.last())
        assertEquals(
            FeatureUsageEvents.ANALYTICS_CONSENT_CHANGED,
            operations.reportedEvents.last(),
        )
    }

    @Test
    fun `board set sentence caching updates the cached list`() = runTest {
        val original = boardSet("set-1")
        val updated = original.copy(cacheWholeSentences = true)
        val operations = FakeSettingsOperations().apply {
            boardSets += original
            sentenceCachingResult = updated
        }
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)

        viewModel.onAction(SettingsAction.BoardSetSentenceCachingChanged("set-1", true))

        assertEquals(listOf(updated), viewModel.state.value.boardSets)
    }

    @Test
    fun `touch exit and touch down stay mutually exclusive when enabled`() = runTest {
        val operations = FakeSettingsOperations()
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)

        viewModel.onAction(SettingsAction.SelectOnTouchDownChanged(true))
        assertTrue(viewModel.state.value.settings.selectOnTouchDown)
        assertFalse(viewModel.state.value.settings.selectOnTouchExit)

        viewModel.onAction(SettingsAction.SelectOnTouchExitChanged(true))
        assertTrue(viewModel.state.value.settings.selectOnTouchExit)
        assertFalse(viewModel.state.value.settings.selectOnTouchDown)
        assertTrue(operations.settings.selectOnTouchExit)
        assertFalse(operations.settings.selectOnTouchDown)

        viewModel.onAction(SettingsAction.SelectOnTouchDownChanged(true))
        assertTrue(viewModel.state.value.settings.selectOnTouchDown)
        assertFalse(viewModel.state.value.settings.selectOnTouchExit)
    }

    @Test
    fun `auditory preview headphone routing toggles and persists`() = runTest {
        val operations = FakeSettingsOperations()
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)

        assertFalse(viewModel.state.value.settings.routeAuditoryPreviewToHeadphones)

        viewModel.onAction(SettingsAction.RouteAuditoryPreviewToHeadphonesChanged(true))
        assertTrue(viewModel.state.value.settings.routeAuditoryPreviewToHeadphones)
        assertTrue(operations.settings.routeAuditoryPreviewToHeadphones)

        viewModel.onAction(SettingsAction.RouteAuditoryPreviewToHeadphonesChanged(false))
        assertFalse(viewModel.state.value.settings.routeAuditoryPreviewToHeadphones)
        assertFalse(operations.settings.routeAuditoryPreviewToHeadphones)
    }

    @Test
    fun `power saving optimizations toggle persists and defaults to enabled`() = runTest {
        val operations = FakeSettingsOperations()
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)

        assertTrue(viewModel.state.value.settings.powerSavingOptimizationsEnabled)

        viewModel.onAction(SettingsAction.PowerSavingOptimizationsChanged(false))
        assertFalse(viewModel.state.value.settings.powerSavingOptimizationsEnabled)
        assertFalse(operations.settings.powerSavingOptimizationsEnabled)

        viewModel.onAction(SettingsAction.PowerSavingOptimizationsChanged(true))
        assertTrue(viewModel.state.value.settings.powerSavingOptimizationsEnabled)
        assertTrue(operations.settings.powerSavingOptimizationsEnabled)
    }

    @Test
    fun `parental controls save at once without an editing code`() = runTest {
        val operations = FakeSettingsOperations()
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)
        assertTrue(operations.settings.symbolSearchEnabled)
        assertFalse(operations.settings.showSensitiveSymbols)

        viewModel.onAction(SettingsAction.ShowSensitiveSymbolsChanged(true))
        viewModel.onAction(SettingsAction.SymbolSearchEnabledChanged(false))

        assertTrue(operations.settings.showSensitiveSymbols)
        assertFalse(operations.settings.symbolSearchEnabled)
        assertNull(viewModel.state.value.editingAccessDialog)
    }

    @Test
    fun `parental controls ask for the editing code before they change`() = runTest {
        val operations = FakeSettingsOperations()
        operations.editingAccess.value = EditingAccessState(enabled = true, unlocked = false)
        val viewModel = SettingsViewModel(SavedStateHandle(), operations)
        viewModel.onAction(SettingsAction.Initialize)

        viewModel.onAction(SettingsAction.ShowSensitiveSymbolsChanged(true))
        assertEquals(EditingAccessDialogMode.Unlock, viewModel.state.value.editingAccessDialog)
        viewModel.onAction(SettingsAction.EditingAccessDialogDismissed)
        assertFalse(operations.settings.showSensitiveSymbols)

        // A cancelled choice must not be saved by a later unlock.
        operations.editingAccess.value = EditingAccessState(enabled = true, unlocked = true)
        viewModel.onAction(SettingsAction.EditingAccessDialogDismissed)
        assertFalse(operations.settings.showSensitiveSymbols)

        operations.editingAccess.value = EditingAccessState(enabled = true, unlocked = false)
        viewModel.onAction(SettingsAction.ShowSensitiveSymbolsChanged(true))
        operations.editingAccess.value = EditingAccessState(enabled = true, unlocked = true)
        viewModel.onAction(SettingsAction.EditingAccessDialogDismissed)
        assertTrue(operations.settings.showSensitiveSymbols)
        assertTrue(viewModel.state.value.settings.showSensitiveSymbols)
    }

    private fun boardSet(id: String) = ObfBoardSet(
        id = id,
        name = "Set $id",
        rootBoardId = "$id-root",
        boardIds = listOf("$id-root"),
        createdAt = 1L,
        updatedAt = 2L,
    )

    private class FakeSettingsOperations : SettingsOperations {
        override val arasaacAvailable: Boolean = true
        val editingAccess = MutableStateFlow(EditingAccessState())
        override val editingAccessState: StateFlow<EditingAccessState>? = editingAccess

        var settings: Settings = Settings()
        var loadError: Exception? = null
        var failNextUpdate = false
        var googleConfigured = false
        var elevenLabsConfigured = false
        var loadElevenLabsUsage: suspend () -> ElevenLabsSubscriptionUsage? = { null }
        val boardSets = mutableListOf<ObfBoardSet>()
        var sentenceCachingResult: ObfBoardSet? = null
        var downloadResult = ArasaacDownloadProgress(completed = 0, total = 0)
        var downloadError: Exception? = null
        val dictionary = mutableListOf<PronunciationEntry>()
        val reportingEnabled = mutableListOf<Boolean>()
        val reportedEvents = mutableListOf<String>()

        override suspend fun getSettings(): Settings {
            loadError?.let { throw it }
            return settings
        }

        override suspend fun updateSettings(update: (Settings) -> Settings) {
            if (failNextUpdate) throw IllegalStateException("persist failed")
            settings = update(settings)
        }

        override suspend fun googleCredentialConfigured(): Boolean = googleConfigured

        override suspend fun elevenLabsCredentialConfigured(): Boolean = elevenLabsConfigured

        override suspend fun elevenLabsUsage(): ElevenLabsSubscriptionUsage? = loadElevenLabsUsage()

        override suspend fun clearGoogleCredentials() {
            googleConfigured = false
        }

        override suspend fun listBoardSets(): List<ObfBoardSet> = boardSets.toList()

        override suspend fun setSentenceCaching(id: String, enabled: Boolean): ObfBoardSet? =
            sentenceCachingResult

        override suspend fun cachedArasaacSymbolCount(): Int = 0

        override suspend fun downloadArasaacSymbols(
            languageTag: String,
            onProgress: (ArasaacDownloadProgress) -> Unit,
        ): ArasaacDownloadProgress {
            onProgress(ArasaacDownloadProgress(completed = 4, total = 10))
            downloadError?.let { throw it }
            return downloadResult
        }

        override suspend fun dictionaryEntries(): List<PronunciationEntry> = dictionary.toList()

        override suspend fun addDictionaryEntry(entry: PronunciationEntry) {
            dictionary += entry
        }

        override suspend fun deleteDictionaryEntry(word: String) {
            dictionary.removeAll { it.word == word }
        }

        override suspend fun speakPronunciation(word: String, phoneme: String, alphabet: String) = Unit

        override suspend fun guessPronunciation(word: String, languageTag: String): String? = null

        override fun setUsageReportingEnabled(enabled: Boolean) {
            reportingEnabled += enabled
        }

        override fun reportEvent(event: String, metadata: Map<String, String>) {
            reportedEvents += event
        }

        override suspend fun exportBackup(): ByteArray = ByteArray(0)
        override fun shareBackupFile(fileName: String, bytes: ByteArray): Boolean = true
        override suspend fun pickRestoreFile(): String? = null
        override suspend fun restoreBackup(path: String): BackupRestoreResult? = null

        override suspend fun refreshEditingAccess() = Unit
        override fun lockEditingAccess() = Unit
    }
}
