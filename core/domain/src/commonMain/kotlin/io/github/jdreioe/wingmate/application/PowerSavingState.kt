package io.github.jdreioe.wingmate.application

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide system power-saving and foreground state, fed by Android's
 * PowerManager / lifecycle and iOS's ProcessInfo.isLowPowerModeEnabled / ScenePhase.
 */
class PowerSavingState(
    initialPowerSaving: Boolean = false,
    initialForeground: Boolean = true,
) {
    private val _isPowerSaving = MutableStateFlow(initialPowerSaving)
    val isPowerSaving: StateFlow<Boolean> = _isPowerSaving.asStateFlow()

    private val _isAppInForeground = MutableStateFlow(initialForeground)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    fun setPowerSaving(enabled: Boolean) {
        _isPowerSaving.value = enabled
    }

    fun setAppInForeground(inForeground: Boolean) {
        _isAppInForeground.value = inForeground
    }
}
