package io.github.jdreioe.wingmate.ui

import android.content.Context
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.application.MessageStatsFacade
import io.github.jdreioe.wingmate.domain.MessageStatsEvent
import io.github.jdreioe.wingmate.domain.MessageStatsOutcome
import io.github.jdreioe.wingmate.domain.MessageStatsReport
import io.github.jdreioe.wingmate.domain.MessageStatsSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.io.IOException
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class StatsDialog { Export, RemoveText, Delete }

@Composable
internal fun StatsSection(facade: MessageStatsFacade = koinInject()) {
    val viewModel: StatsViewModel = viewModel(
        factory = remember(facade) { viewModelFactory { initializer { StatsViewModel(facade) } } },
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.refresh() }

    val context = LocalContext.current
    var exportText by rememberSaveable { mutableStateOf(false) }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.export(exportText) { context.writeText(uri, it) }
    }
    StatsContent(
        state = state,
        onEnabledChange = viewModel::setEnabled,
        onIncludeTextChange = viewModel::setIncludeText,
        onPeriodChange = viewModel::selectPeriod,
        onExport = { includeText ->
            exportText = includeText
            saveFile.launch("wingmate-stats-${SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())}.json")
        },
        onDelete = viewModel::deleteAll,
    )
}

/** The separate Open Board Logging record for clinicians; Stats neither read nor delete it. */
@Composable
internal fun UsageLoggingSection(enabled: Boolean, onEnabledChange: (Boolean) -> Unit) {
    SettingsGroup(title = stringResource(R.string.stats_logging_title)) {
        SettingsSwitch(
            checked = enabled,
            onCheckedChange = onEnabledChange,
            title = stringResource(R.string.ui_settings_usage_logging_title),
            description = stringResource(R.string.ui_settings_usage_logging_desc),
        )
    }
}

private suspend fun Context.writeText(uri: Uri, text: String) = withContext(Dispatchers.IO) {
    val stream = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("No output stream")
    stream.bufferedWriter().use { it.write(text) }
}

@Composable
internal fun StatsContent(
    state: StatsUiState,
    onEnabledChange: (Boolean) -> Unit,
    onIncludeTextChange: (Boolean) -> Unit,
    onPeriodChange: (Int) -> Unit,
    onExport: (includeText: Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val preferences = state.preferences
    var dialog by rememberSaveable { mutableStateOf<StatsDialog?>(null) }

    // Until the choice is loaded, an off switch would be a guess.
    if (preferences != null) {
        SettingsGroup(title = stringResource(R.string.stats_recording_title)) {
            SettingsSwitch(
                checked = preferences.enabled,
                onCheckedChange = onEnabledChange,
                title = stringResource(R.string.stats_enable_title),
                description = stringResource(R.string.stats_enable_desc),
            )
            SettingsGroupDivider()
            SettingsSwitch(
                checked = preferences.includeText,
                onCheckedChange = { if (it) onIncludeTextChange(true) else dialog = StatsDialog.RemoveText },
                title = stringResource(R.string.stats_text_title),
                description = stringResource(R.string.stats_text_desc),
            )
            Spacer(Modifier.height(12.dp))
        }
    }

    state.notice?.let { notice ->
        Text(
            stringResource(
                when (notice) {
                    StatsNotice.Failed -> R.string.stats_failed
                    StatsNotice.Exported -> R.string.stats_exported
                    StatsNotice.ExportFailed -> R.string.stats_export_failed
                }
            ),
            color = if (notice == StatsNotice.Exported) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
    }

    val report = state.report
    if (report == null) {
        if (state.notice != StatsNotice.Failed) DelayedLoadingIndicator(Modifier.fillMaxWidth())
        return
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(7, 30, 90).forEach { days ->
            FilterChip(
                selected = days == state.dayCount,
                onClick = { onPeriodChange(days) },
                label = { Text(pluralStringResource(R.plurals.stats_period_days, days, days)) },
            )
        }
    }
    if (report.sessions.isEmpty()) {
        Text(
            stringResource(R.string.stats_empty),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
    } else {
        StatsReportContent(report)
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { dialog = StatsDialog.Export }) { Text(stringResource(R.string.stats_export)) }
        TextButton(onClick = { dialog = StatsDialog.Delete }) {
            Text(stringResource(R.string.stats_delete), color = MaterialTheme.colorScheme.error)
        }
    }

    val close = { dialog = null }
    when (dialog) {
        StatsDialog.Export -> AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.stats_export)) },
            text = { Text(stringResource(R.string.stats_export_desc)) },
            confirmButton = {
                TextButton(onClick = { close(); onExport(false) }) { Text(stringResource(R.string.stats_export_without_text)) }
            },
            dismissButton = {
                TextButton(onClick = { close(); onExport(true) }) { Text(stringResource(R.string.stats_export_with_text)) }
            },
        )
        StatsDialog.RemoveText -> StatsConfirmDialog(
            title = stringResource(R.string.stats_text_remove_title),
            text = stringResource(R.string.stats_text_remove_desc),
            action = stringResource(R.string.stats_text_remove_action),
            onConfirm = { close(); onIncludeTextChange(false) },
            onDismiss = close,
        )
        StatsDialog.Delete -> StatsConfirmDialog(
            title = stringResource(R.string.stats_delete_title),
            text = stringResource(R.string.stats_delete_desc),
            action = stringResource(R.string.stats_delete_action),
            onConfirm = { close(); onDelete() },
            onDismiss = close,
        )
        null -> Unit
    }
}

@Composable
private fun StatsConfirmDialog(title: String, text: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(action, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun StatsReportContent(report: MessageStatsReport) {
    val summary = report.summary
    val number = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 } }
    val none = stringResource(R.string.stats_no_value)

    SettingsGroup(title = stringResource(R.string.stats_messages_title)) {
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            StatsTile(stringResource(R.string.stats_spoken), number.format(summary.spoken), Modifier.weight(1f))
            StatsTile(
                stringResource(R.string.stats_deleted),
                summary.recordedDeletions?.let(number::format) ?: none,
                Modifier.weight(1f),
            )
        }
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            StatsTile(
                stringResource(R.string.stats_restarted),
                summary.recordedRestarts?.let(number::format) ?: none,
                Modifier.weight(1f),
            )
            StatsTile(
                stringResource(R.string.stats_deleted_share),
                summary.deletedWordsPercent?.let { stringResource(R.string.stats_percent, it) } ?: none,
                Modifier.weight(1f),
            )
        }
        val colors = statsColors()
        StatsChart(
            days = report.days,
            series = listOf(
                StatsSeries(stringResource(R.string.stats_spoken), colors.spoken) { it.summary.spoken.toDouble() },
                StatsSeries(stringResource(R.string.stats_deleted), colors.deleted) { it.summary.recordedDeletions?.toDouble() },
            ),
            form = StatsChartForm.StackedColumns,
            format = { number.format(it) },
        )
        if (summary.spokenFromHistory > 0) {
            Text(
                stringResource(R.string.stats_history_note, number.format(summary.spokenFromHistory)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
    }

    SettingsGroup(title = stringResource(R.string.stats_time_title)) {
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            StatsTile(
                stringResource(R.string.stats_time_label),
                summary.medianComposeMillis?.let { durationText(it) } ?: none,
                Modifier.weight(1f),
            )
            StatsTile(
                stringResource(R.string.stats_finished_label),
                summary.medianFinishedMillis?.let { durationText(it) } ?: none,
                Modifier.weight(1f),
            )
        }
        StatsChart(
            days = report.days,
            series = listOf(
                StatsSeries(stringResource(R.string.stats_time_label), statsColors().spoken) { day ->
                    day.summary.medianComposeMillis?.let { it / 1000.0 }
                },
            ),
            form = StatsChartForm.Line,
            format = { durationText((it * 1000).toLong()) },
        )
    }

    SettingsGroup(title = stringResource(R.string.stats_speed_title)) {
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            StatsTile(
                stringResource(R.string.stats_speed_label),
                summary.wordsPerMinute?.let(number::format) ?: none,
                Modifier.weight(1f),
            )
            StatsTile(
                stringResource(R.string.stats_words_label),
                summary.averageWords?.let(number::format) ?: none,
                Modifier.weight(1f),
            )
        }
        StatsChart(
            days = report.days,
            series = listOf(
                StatsSeries(stringResource(R.string.stats_speed_label), statsColors().spoken) { it.summary.wordsPerMinute },
            ),
            form = StatsChartForm.Line,
            format = { number.format(it) },
        )
    }

    SettingsGroup(title = stringResource(R.string.stats_sessions_title)) {
        report.sessions.take(MAX_SESSIONS).forEachIndexed { index, session ->
            if (index > 0) SettingsGroupDivider()
            StatsSessionRow(session, initiallyOpen = index == 0)
        }
    }
}

@Composable
private fun StatsTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StatsSessionRow(session: MessageStatsSession, initiallyOpen: Boolean) {
    var open by rememberSaveable(session.startedAt) { mutableStateOf(initiallyOpen) }
    val context = LocalContext.current
    val count = session.events.size
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                onClickLabel = stringResource(if (open) R.string.stats_session_hide else R.string.stats_session_show),
            ) { open = !open }
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                DateUtils.formatDateRange(
                    context, session.startedAt, session.endedAt + 1,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                pluralStringResource(R.plurals.stats_session_messages, count, count),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null, Modifier.size(24.dp))
    }
    if (open) {
        // Settings scrolls as one column, so a very long session shows its end; the export has it all.
        session.events.takeLast(MAX_SESSION_MESSAGES).asReversed().forEach { StatsMessageRow(it) }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun StatsMessageRow(event: MessageStatsEvent) {
    val duration = event.composeMillis?.let { durationText(it) }
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(
            event.text?.trim() ?: pluralStringResource(R.plurals.stats_words, event.words, event.words),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            when {
                event.repeated -> stringResource(R.string.stats_event_repeated)
                event.outcome == MessageStatsOutcome.Deleted && duration != null ->
                    stringResource(R.string.stats_event_deleted_after, duration)
                event.outcome == MessageStatsOutcome.Deleted -> stringResource(R.string.stats_deleted)
                event.outcome == MessageStatsOutcome.SpokenInParts -> stringResource(R.string.stats_event_spoken_in_parts)
                event.fromHistory -> stringResource(R.string.stats_event_from_history)
                duration != null -> stringResource(R.string.stats_event_spoken_after, duration)
                else -> stringResource(R.string.stats_spoken)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun durationText(millis: Long): String {
    val seconds = (millis / 1000.0).roundToInt()
    return when {
        seconds < 60 -> stringResource(R.string.stats_duration_seconds, seconds)
        seconds < 3600 -> stringResource(R.string.stats_duration_minutes, seconds / 60, seconds % 60)
        else -> stringResource(R.string.stats_duration_hours, seconds / 3600, seconds % 3600 / 60)
    }
}

private const val MAX_SESSIONS = 10
private const val MAX_SESSION_MESSAGES = 50
