package io.github.jdreioe.wingmate.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.application.NativeFailure
import io.github.jdreioe.wingmate.application.SpeechFacade
import io.github.jdreioe.wingmate.domain.ElevenLabsSubscriptionUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

@Composable
fun ElevenLabsSetupScreen(
    onDone: () -> Unit,
    onBack: () -> Unit,
    showVoiceCreation: Boolean = false,
) {
    val facade = koinInject<SpeechFacade>()
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var voiceCreation by remember { mutableStateOf<ElevenLabsVoiceCreation?>(null) }
    voiceCreation?.let { mode ->
        ElevenLabsVoiceCreationDialog(mode, facade) { voiceCreation = null }
    }
    var key by remember { mutableStateOf("") }
    var configured by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(facade) {
        try { configured = facade.getElevenLabsSpeechConfig().credentialConfigured }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    Column(Modifier.fillMaxSize()) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            stringResource(R.string.elevenlabs_setup),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        if (configured) {
            ElevenLabsUsageRow(facade)
            if (showVoiceCreation) {
                SetupActionButton(
                    label = stringResource(R.string.elevenlabs_design),
                    enabled = !busy,
                    onClick = { voiceCreation = ElevenLabsVoiceCreation.Design },
                )
                SetupActionButton(
                    label = stringResource(R.string.elevenlabs_clone),
                    enabled = !busy,
                    onClick = { voiceCreation = ElevenLabsVoiceCreation.Clone },
                )
            }
        }
        Text(stringResource(R.string.elevenlabs_description))
        Text(stringResource(R.string.elevenlabs_help))
        SetupActionButton(
            label = stringResource(R.string.elevenlabs_get_key),
            onClick = { uri.openUri("https://elevenlabs.io/app/settings/api-keys") },
            opensBrowser = true,
        )
        OutlinedTextField(value = key, onValueChange = { key = it; failed = false }, enabled = !busy,
            label = { Text(stringResource(R.string.elevenlabs_key)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        if (failed) Text(stringResource(R.string.elevenlabs_error), color = MaterialTheme.colorScheme.error)
        if (configured) SetupActionButton(label = stringResource(R.string.elevenlabs_clear), enabled = !busy, onClick = {
            scope.launch {
                busy = true; failed = false
                try { facade.clearElevenLabsSpeechConfig(); configured = false; key = "" }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
                finally { busy = false }
            }
        })
    }
    SetupBottomBar(
        onBack = onBack,
        backEnabled = !busy,
        primaryLabel = stringResource(R.string.common_save),
        primaryEnabled = key.isNotBlank(),
        primaryBusy = busy,
        onPrimary = {
            scope.launch {
                busy = true; failed = false
                try {
                    withContext(Dispatchers.Default) { facade.saveValidatedElevenLabsCredential(key) }
                    key = ""; configured = true; onDone()
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
                finally { busy = false }
            }
        },
    )
    }
}

@Composable
private fun ElevenLabsUsageRow(facade: SpeechFacade) {
    val model: ElevenLabsUsageViewModel = viewModel { ElevenLabsUsageViewModel(facade) }
    val state by model.state.collectAsStateWithLifecycle()
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(model, attempt) { model.load() }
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
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(
                    stringResource(R.string.elevenlabs_subscription_usage),
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    stringResource(
                        R.string.elevenlabs_usage_credits,
                        numbers.format(usage.creditsUsed),
                        numbers.format(usage.includedCredits),
                    ),
                )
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
