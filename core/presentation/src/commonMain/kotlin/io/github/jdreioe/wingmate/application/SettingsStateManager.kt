package io.github.jdreioe.wingmate.application

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.SettingsRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Reactive settings state manager that provides live updates to UI components
 * when settings change, enabling hot reload of UI settings without app restart.
 */
class SettingsStateManager(
    private val settingsRepository: SettingsRepository,
    private val powerSavingState: PowerSavingState? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    init {
        scope.launch {
            try {
                val loaded = settingsRepository.get()
                _settings.value = loaded
                powerSavingState?.setOptimizationsEnabled(loaded.powerSavingOptimizationsEnabled)
            } catch (e: Exception) {
                // Fall back to default settings if loading fails
                val fallback = Settings()
                _settings.value = fallback
                powerSavingState?.setOptimizationsEnabled(fallback.powerSavingOptimizationsEnabled)
            }
        }
    }

    /**
     * Persist settings and notify all observers immediately. If persisting fails
     * the exception propagates and the current state is kept.
     */
    suspend fun updateSettings(settings: Settings): Settings {
        val updatedSettings = settingsRepository.update(settings)
        _settings.value = updatedSettings
        powerSavingState?.setOptimizationsEnabled(updatedSettings.powerSavingOptimizationsEnabled)
        return updatedSettings
    }
    
    /**
     * Update settings using a transform function
     */
    suspend fun updateSettings(transform: (Settings) -> Settings): Settings {
        val currentSettings = _settings.value
        val newSettings = transform(currentSettings)
        return updateSettings(newSettings)
    }
    
    /**
     * Get current settings value synchronously
     */
    fun getCurrentSettings(): Settings = _settings.value

    /** Applies settings that another trusted startup/restore read already loaded. */
    fun applyLoadedSettings(settings: Settings) {
        _settings.value = settings
        powerSavingState?.setOptimizationsEnabled(settings.powerSavingOptimizationsEnabled)
    }
}
