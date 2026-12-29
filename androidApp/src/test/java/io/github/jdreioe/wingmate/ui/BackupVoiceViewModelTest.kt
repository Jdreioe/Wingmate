package io.github.jdreioe.wingmate.ui

import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.withBackupVoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackupVoiceViewModelTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val operations = FakeVoiceSelectionOperations(
        settings = Settings(ttsEngine = TtsEngine.ELEVENLABS, primaryLanguage = "da-DK", secondaryLanguage = "en-US"),
        system = listOf(
            Voice(name = "mette", primaryLanguage = "da-DK"),
            Voice(name = "alice", primaryLanguage = "en-GB"),
            Voice(name = "hans", primaryLanguage = "de-DE"),
        ),
    )

    private fun BackupVoiceViewModel.languages() = (state.value as BackupVoiceUiState.Ready).languages

    @Test
    fun `each language in use offers its own voices and saves its own choice`() {
        val viewModel = BackupVoiceViewModel(operations).apply { onAction(BackupVoiceAction.Load) }
        assertEquals(listOf(listOf("mette"), listOf("alice")), viewModel.languages().map { it.voices.map(Voice::name) })

        viewModel.onAction(BackupVoiceAction.VoiceSelected("en-US", "alice"))
        assertEquals(mapOf("en" to "alice"), operations.settings.backupVoices)
        assertEquals(listOf(null, "alice"), viewModel.languages().map { it.selected })

        viewModel.onAction(BackupVoiceAction.VoiceSelected("en-US", null))
        assertTrue(operations.settings.backupVoices.isEmpty())
        // The cloud voice stays the selected voice throughout.
        assertEquals(TtsEngine.ELEVENLABS, operations.settings.ttsEngine)
    }

    @Test
    fun `a voice that is no longer installed is shown as the device default`() {
        operations.settings = operations.settings.withBackupVoice("da-DK", "removed")
        val viewModel = BackupVoiceViewModel(operations).apply { onAction(BackupVoiceAction.Load) }

        assertEquals(null, viewModel.languages().first().selected)
    }

    @Test
    fun `a failed save keeps showing the saved choice`() {
        val viewModel = BackupVoiceViewModel(operations).apply { onAction(BackupVoiceAction.Load) }
        operations.settingsWriteFails = true
        viewModel.onAction(BackupVoiceAction.VoiceSelected("da-DK", "mette"))

        assertTrue((viewModel.state.value as BackupVoiceUiState.Ready).saveFailed)
        assertEquals(null, viewModel.languages().first().selected)
    }
}
