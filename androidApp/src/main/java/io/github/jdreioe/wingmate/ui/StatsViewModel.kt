package io.github.jdreioe.wingmate.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.jdreioe.wingmate.application.MessageStatsFacade
import io.github.jdreioe.wingmate.application.MessageStatsPreferences
import io.github.jdreioe.wingmate.application.NativeFailure
import io.github.jdreioe.wingmate.domain.MessageStatsReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.TimeZone

internal enum class StatsNotice { Failed, Exported, ExportFailed }

internal data class StatsUiState(
    val preferences: MessageStatsPreferences? = null,
    val dayCount: Int = 7,
    val report: MessageStatsReport? = null,
    val notice: StatsNotice? = null,
)

internal class StatsViewModel(private val facade: MessageStatsFacade) : ViewModel() {
    private val _state = MutableStateFlow(StatsUiState())
    val state: StateFlow<StatsUiState> = _state.asStateFlow()
    private var reportJob: Job? = null

    fun refresh() {
        reportJob?.cancel()
        reportJob = launchReporting {
            val preferences = facade.preferences()
            _state.update { it.copy(preferences = preferences) }
            val dayCount = _state.value.dayCount
            val offset = TimeZone.getDefault().getOffset(System.currentTimeMillis()).toLong()
            val report = facade.report(dayCount, offset)
            _state.update { it.copy(report = report) }
        }
    }

    fun selectPeriod(dayCount: Int) {
        _state.update { it.copy(dayCount = dayCount) }
        refresh()
    }

    fun setEnabled(enabled: Boolean) = change { facade.setEnabled(enabled) }
    fun setIncludeText(include: Boolean) = change { facade.setIncludeText(include) }
    fun deleteAll() = change { facade.deleteAll() }

    /** Hands the export to [write], which saves it where the Communicator chose. */
    fun export(includeText: Boolean, write: suspend (String) -> Unit) {
        viewModelScope.launch {
            val notice = try {
                write(facade.export(includeText))
                StatsNotice.Exported
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                StatsNotice.ExportFailed
            }
            _state.update { it.copy(notice = notice) }
        }
    }

    private fun change(action: suspend () -> Unit) {
        launchReporting {
            action()
            refresh()
        }
    }

    private fun launchReporting(action: suspend () -> Unit) = viewModelScope.launch {
        _state.update { it.copy(notice = null) }
        try {
            action()
        } catch (_: NativeFailure) {
            _state.update { it.copy(notice = StatsNotice.Failed) }
        }
    }
}
