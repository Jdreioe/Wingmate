package io.github.jdreioe.wingmate.ui

import androidx.compose.foundation.layout.*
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.application.NativeFailure
import io.github.jdreioe.wingmate.application.SpeechFacade
import io.github.jdreioe.wingmate.domain.ElevenLabsSubscriptionUsage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.koin.compose.koinInject
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ElevenLabsSettingsGroup() {
    val facade = koinInject<SpeechFacade>()
    var voiceCreation by remember { mutableStateOf<ElevenLabsVoiceCreation?>(null) }
    var usageRevision by remember { mutableIntStateOf(0) }

    SettingsGroup(title = stringResource(R.string.elevenlabs_title)) {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ElevenLabsUsageRow(facade, usageRevision)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { voiceCreation = ElevenLabsVoiceCreation.Design }) {
                    Text(stringResource(R.string.elevenlabs_design))
                }
                OutlinedButton(onClick = { voiceCreation = ElevenLabsVoiceCreation.Clone }) {
                    Text(stringResource(R.string.elevenlabs_clone))
                }
            }
        }
    }

    voiceCreation?.let { mode ->
        ElevenLabsVoiceCreationDialog(mode, facade) {
            voiceCreation = null
            usageRevision++
        }
    }
}

@Composable
private fun ElevenLabsUsageRow(facade: SpeechFacade, usageRevision: Int) {
    val model: ElevenLabsUsageViewModel = viewModel { ElevenLabsUsageViewModel(facade) }
    val state by model.state.collectAsStateWithLifecycle()
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(model, attempt, usageRevision) { model.load() }
    when (val usageState = state) {
        ElevenLabsUsageState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
        ElevenLabsUsageState.Unavailable -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.elevenlabs_usage_unavailable), modifier = Modifier.weight(1f))
            TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.common_retry)) }
        }
        is ElevenLabsUsageState.Loaded -> {
            val usage = usageState.usage
            val locale = LocalConfiguration.current.locales[0]
            val numbers = NumberFormat.getIntegerInstance(locale)
            val usageLabel = stringResource(R.string.elevenlabs_subscription_usage)
            val fraction = if (usage.includedCredits > 0) {
                usage.creditsUsed.toDouble() / usage.includedCredits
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
                            R.string.elevenlabs_usage_credits,
                            numbers.format(usage.creditsUsed),
                            numbers.format(usage.includedCredits),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    if (fraction != null) {
                        Text(NumberFormat.getPercentInstance(locale).format(fraction))
                    }
                }
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0.0, 1.0).toFloat() },
                        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
                    )
                }
                usage.resetAtEpochSeconds?.let { seconds ->
                    val date = DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(seconds * 1000))
                    Text(stringResource(R.string.elevenlabs_usage_resets, date), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private sealed interface ElevenLabsUsageState {
    data object Loading : ElevenLabsUsageState
    data object Unavailable : ElevenLabsUsageState
    data class Loaded(val usage: ElevenLabsSubscriptionUsage) : ElevenLabsUsageState
}

private class ElevenLabsUsageViewModel(private val facade: SpeechFacade) : ViewModel() {
    private val mutableState = MutableStateFlow<ElevenLabsUsageState>(ElevenLabsUsageState.Loading)
    val state = mutableState.asStateFlow()

    suspend fun load() {
        mutableState.value = ElevenLabsUsageState.Loading
        mutableState.value = try {
            facade.loadElevenLabsSubscriptionUsage()?.let { ElevenLabsUsageState.Loaded(it) }
                ?: ElevenLabsUsageState.Unavailable
        } catch (_: NativeFailure) {
            ElevenLabsUsageState.Unavailable
        }
    }
}
