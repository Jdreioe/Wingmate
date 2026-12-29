package io.github.jdreioe.wingmate.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.backupVoiceFor
import io.github.jdreioe.wingmate.domain.backupVoiceLanguages
import io.github.jdreioe.wingmate.domain.backupVoicesFor
import io.github.jdreioe.wingmate.domain.withBackupVoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The device voices for one language. [selected] is null while the device chooses the voice. */
internal data class BackupVoiceLanguage(
    val languageTag: String,
    val voices: List<Voice>,
    val selected: String?,
)

internal sealed interface BackupVoiceUiState {
    data object Loading : BackupVoiceUiState
    data object LoadFailed : BackupVoiceUiState
    data class Ready(
        val languages: List<BackupVoiceLanguage>,
        val saveFailed: Boolean = false,
        val preview: VoicePreview = VoicePreview.Idle,
    ) : BackupVoiceUiState
}

internal sealed interface BackupVoiceAction {
    /** Sent each time the page is shown; the languages or installed voices may have changed. */
    data object Load : BackupVoiceAction

    /** A null [voiceName] goes back to the device's default voice. */
    data class VoiceSelected(val languageTag: String, val voiceName: String?) : BackupVoiceAction

    /** Plays [text] with [voice], or stops it if that voice is already playing. */
    data class PreviewToggled(val voice: Voice, val text: String) : BackupVoiceAction
    data object PreviewStopped : BackupVoiceAction
}

/** Chooses the device voice that speaks when the cloud voice cannot, one for each language in use. */
internal class BackupVoiceViewModel(private val operations: VoiceSelectionOperations) : ViewModel() {
    private val mutableState = MutableStateFlow<BackupVoiceUiState>(BackupVoiceUiState.Loading)
    val state: StateFlow<BackupVoiceUiState> = mutableState.asStateFlow()

    private var loadJob: Job? = null
    private var previewJob: Job? = null

    fun onAction(action: BackupVoiceAction) {
        when (action) {
            BackupVoiceAction.Load -> load()
            is BackupVoiceAction.VoiceSelected -> select(action.languageTag, action.voiceName)
            is BackupVoiceAction.PreviewToggled -> togglePreview(action.voice, action.text)
            BackupVoiceAction.PreviewStopped -> stopPreview()
        }
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            mutableState.value = try {
                BackupVoiceUiState.Ready(operations.settings().backupLanguages(operations.systemVoices()))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                BackupVoiceUiState.LoadFailed
            }
        }
    }

    private fun Settings.backupLanguages(voices: List<Voice>) = backupVoiceLanguages().map { language ->
        val matching = voices.backupVoicesFor(language)
        // A voice that is no longer installed is not what would speak.
        BackupVoiceLanguage(language, matching, backupVoiceFor(language)?.takeIf { name -> matching.any { it.name == name } })
    }

    private fun select(languageTag: String, voiceName: String?) {
        viewModelScope.launch {
            val saved = try {
                operations.updateSettings { it.withBackupVoice(languageTag, voiceName) }
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            updateReady { ready ->
                if (!saved) return@updateReady ready.copy(saveFailed = true)
                ready.copy(
                    saveFailed = false,
                    languages = ready.languages.map { if (it.languageTag == languageTag) it.copy(selected = voiceName) else it },
                )
            }
        }
    }

    private fun togglePreview(voice: Voice, text: String) {
        val name = voice.name ?: return
        val wasPlaying = playingVoice() == name
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            runCatching { operations.stopPreview() }.onFailure { if (it is CancellationException) throw it }
            if (wasPlaying) {
                updateReady { it.copy(preview = VoicePreview.Idle) }
                return@launch
            }
            updateReady { it.copy(preview = VoicePreview.Playing(name)) }
            val outcome = try {
                // The backup voice speaks at the cloud voice's speed and pitch.
                val cloud = operations.selectedVoice()
                operations.previewVoice(voice.copy(rate = cloud?.rate, pitch = cloud?.pitch), TtsEngine.SYSTEM, text)
                VoicePreview.Idle
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                VoicePreview.Failed(name)
            }
            updateReady { it.copy(preview = outcome) }
        }
    }

    private fun stopPreview() {
        // Only a preview this page started is stopped, never other speech.
        if (playingVoice() == null) return
        previewJob?.cancel()
        updateReady { it.copy(preview = VoicePreview.Idle) }
        viewModelScope.launch { runCatching { operations.stopPreview() } }
    }

    private fun playingVoice(): String? =
        ((state.value as? BackupVoiceUiState.Ready)?.preview as? VoicePreview.Playing)?.voiceName

    private fun updateReady(transform: (BackupVoiceUiState.Ready) -> BackupVoiceUiState.Ready) {
        mutableState.update { if (it is BackupVoiceUiState.Ready) transform(it) else it }
    }
}
