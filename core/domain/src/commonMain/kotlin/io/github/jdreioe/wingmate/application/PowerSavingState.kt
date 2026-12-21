package io.github.jdreioe.wingmate.application

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide system power-saving, user opt-in preference, and foreground state,
 * fed by Android's PowerManager / lifecycle, iOS's ProcessInfo.isLowPowerModeEnabled / ScenePhase,
 * and `Settings.powerSavingOptimizationsEnabled`.
 *
 * [isPowerSaving] is true only when BOTH the OS is in Power Saving / Low Power Mode
 * and the user has enabled Wingmate's power-saving optimizations.
 */
class PowerSavingState(
    initialPowerSaving: Boolean = false,
    initialForeground: Boolean = true,
    initialOptimizationsEnabled: Boolean = true,
) {
    private val _isSystemPowerSaving = MutableStateFlow(initialPowerSaving)
    val isSystemPowerSaving: StateFlow<Boolean> = _isSystemPowerSaving.asStateFlow()

    private val _optimizationsEnabled = MutableStateFlow(initialOptimizationsEnabled)
    val optimizationsEnabled: StateFlow<Boolean> = _optimizationsEnabled.asStateFlow()

    private val _isPowerSaving = MutableStateFlow(initialPowerSaving && initialOptimizationsEnabled)
    val isPowerSaving: StateFlow<Boolean> = _isPowerSaving.asStateFlow()

    private val _isAppInForeground = MutableStateFlow(initialForeground)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    fun setSystemPowerSaving(enabled: Boolean) {
        _isSystemPowerSaving.value = enabled
        _isPowerSaving.value = enabled && _optimizationsEnabled.value
    }

    fun setPowerSaving(enabled: Boolean) {
        setSystemPowerSaving(enabled)
    }

    fun setOptimizationsEnabled(enabled: Boolean) {
        _optimizationsEnabled.value = enabled
        _isPowerSaving.value = _isSystemPowerSaving.value && enabled
    }

    fun setAppInForeground(inForeground: Boolean) {
        _isAppInForeground.value = inForeground
    }
}
