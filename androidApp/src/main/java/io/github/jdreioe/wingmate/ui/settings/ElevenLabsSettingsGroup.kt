package io.github.jdreioe.wingmate.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.application.SpeechFacade
import org.koin.compose.koinInject
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Calendar
import java.util.Date
import java.util.TimeZone

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ElevenLabsSettingsGroup(usage: ElevenLabsUsageState, onRefreshUsage: () -> Unit) {
    val facade = koinInject<SpeechFacade>()
    var showUsage by remember { mutableStateOf(false) }
    var voiceCreation by remember { mutableStateOf<ElevenLabsVoiceCreation?>(null) }

    SettingsGroup(title = stringResource(R.string.elevenlabs_title)) {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    showUsage = true
                    if (usage !is ElevenLabsUsageState.Loaded) onRefreshUsage()
                }) {
                    Text(stringResource(R.string.elevenlabs_usage_title))
                }
                OutlinedButton(onClick = { voiceCreation = ElevenLabsVoiceCreation.Design }) {
                    Text(stringResource(R.string.elevenlabs_design))
                }
                OutlinedButton(onClick = { voiceCreation = ElevenLabsVoiceCreation.Clone }) {
                    Text(stringResource(R.string.elevenlabs_clone))
                }
            }
        }
    }

    if (showUsage) {
        AlertDialog(
            onDismissRequest = { showUsage = false },
            title = { Text(stringResource(R.string.elevenlabs_usage_title)) },
            text = { ElevenLabsUsageRow(usage, onRefreshUsage) },
            confirmButton = {
                TextButton(onClick = { showUsage = false }) { Text(stringResource(R.string.common_done)) }
            },
        )
    }

    voiceCreation?.let { mode ->
        ElevenLabsVoiceCreationDialog(mode, facade) {
            voiceCreation = null
            onRefreshUsage()
        }
    }
}

@Composable
private fun ElevenLabsUsageRow(usageState: ElevenLabsUsageState, onRetry: () -> Unit) {
    when (usageState) {
        ElevenLabsUsageState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
        ElevenLabsUsageState.Unavailable -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.elevenlabs_usage_unavailable), modifier = Modifier.weight(1f))
            TextButton(onClick = onRetry) { Text(stringResource(R.string.common_retry)) }
        }
        is ElevenLabsUsageState.Loaded -> {
            val usage = usageState.usage
            val locale = LocalConfiguration.current.locales[0]
            val numbers = NumberFormat.getIntegerInstance(locale)
            val usageLabel = stringResource(R.string.elevenlabs_subscription_usage)
            val pace = usage.refreshPeriod?.let { period ->
                usage.resetAtEpochSeconds?.let { reset ->
                    val start = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                        timeInMillis = reset * 1000
                        add(Calendar.MONTH, -period.months)
                    }
                    usage.pace(System.currentTimeMillis() / 1000, start.timeInMillis / 1000)
                }
            }
            val fraction = if (usage.includedCredits > 0) {
                usage.creditsRemaining.toDouble() / usage.includedCredits
            } else {
                null
            }

            Column(
                modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = usageLabel },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(
                            R.string.elevenlabs_credits_left,
                            numbers.format(usage.creditsRemaining),
                            numbers.format(usage.includedCredits),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    if (fraction != null) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(NumberFormat.getPercentInstance(locale).format(fraction))
                            pace?.let {
                                Text(
                                    stringResource(
                                        if (it.isAhead) R.string.elevenlabs_ahead_of_pace else R.string.elevenlabs_on_pace,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (fraction != null) {
                    BoxWithConstraints(
                        modifier = Modifier.fillMaxWidth().height(12.dp).clearAndSetSemantics {},
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Spacer(
                            Modifier.fillMaxWidth().height(8.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                        )
                        Spacer(
                            Modifier.fillMaxWidth(fraction.toFloat()).height(8.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                        )
                        pace?.let {
                            Spacer(
                                Modifier.offset(x = (maxWidth - 2.dp) * it.expectedRemainingFraction.toFloat())
                                    .width(2.dp)
                                    .fillMaxHeight()
                                    .background(MaterialTheme.colorScheme.onSurface, CircleShape),
                            )
                        }
                    }
                }
                val speechMinutes = usage.estimatedSpeechMinutesRemaining
                val showHours = speechMinutes >= 60
                val duration = if (showHours) speechMinutes / 60 else speechMinutes
                val durationFormat = NumberFormat.getNumberInstance(locale).apply {
                    maximumFractionDigits = if (showHours) 1 else 0
                }
                Text(
                    stringResource(
                        if (showHours) R.string.elevenlabs_speech_hours_left else R.string.elevenlabs_speech_minutes_left,
                        durationFormat.format(duration),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                usage.resetAtEpochSeconds?.let { seconds ->
                    val date = DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(seconds * 1000))
                    Text(stringResource(R.string.elevenlabs_usage_resets, date), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
