package io.github.jdreioe.wingmate.ui

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.application.SettingsStateManager
import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.SpeechOutputSelection
import io.github.jdreioe.wingmate.domain.loggingClassName
import io.github.jdreioe.wingmate.infrastructure.AndroidAudioOutputDevice
import io.github.jdreioe.wingmate.infrastructure.AndroidAudioPreviewRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** Opens the list of speech outputs from any Play button or from Settings. */
@Immutable
internal class SpeechOutputPicker(
    /** Name of the output in use, for the Settings row. */
    val currentLabel: String,
    val open: () -> Unit,
)

/** Null in previews and tests that do not host the picker; Play buttons then have no long press. */
internal val LocalSpeechOutputPicker = staticCompositionLocalOf<SpeechOutputPicker?> { null }

internal data class SpeechOutputOption(
    val selection: String,
    val label: String,
    val icon: ImageVector,
    val connected: Boolean = true,
)

/** Hosts the one speech-output picker, so both workspaces and Settings open the same list. */
@Composable
internal fun SpeechOutputHost(content: @Composable () -> Unit) {
    val settingsManager = koinInject<SettingsStateManager>()
    val router = koinInject<AndroidAudioPreviewRouter>()
    val settings by settingsManager.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showing by remember { mutableStateOf(false) }
    var devices by remember { mutableStateOf(router.selectableOutputs()) }

    DisposableEffect(router, context) {
        val audioManager = context.getSystemService(AudioManager::class.java)
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) { devices = router.selectableOutputs() }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) { devices = router.selectableOutputs() }
        }
        audioManager?.registerAudioDeviceCallback(callback, null)
        onDispose { audioManager?.unregisterAudioDeviceCallback(callback) }
    }

    val options = speechOutputOptions(devices, settings.speechOutput)
    val currentLabel = options.first { it.selection == settings.speechOutput }.label
    val picker = remember(currentLabel) { SpeechOutputPicker(currentLabel) { showing = true } }

    CompositionLocalProvider(LocalSpeechOutputPicker provides picker, content = content)

    if (showing) {
        SpeechOutputDialog(
            options = options,
            selected = settings.speechOutput,
            onSelect = { selection ->
                showing = false
                scope.launch {
                    try {
                        settingsManager.updateSettings { it.copy(speechOutput = selection) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        OperationalLogger.warn(
                            "speech.audio_route",
                            "save_output_failed",
                            exceptionClass = failure.loggingClassName(),
                        )
                    }
                }
            },
            onDismiss = { showing = false },
        )
    }
}

/** Automatic, the built-in speaker, and what is connected. A chosen device stays listed while away. */
@Composable
private fun speechOutputOptions(devices: List<AndroidAudioOutputDevice>, selected: String): List<SpeechOutputOption> {
    val fixed = listOf(
        SpeechOutputOption(
            SpeechOutputSelection.AUTOMATIC,
            stringResource(R.string.speech_output_automatic),
            Icons.AutoMirrored.Filled.VolumeUp,
        ),
        SpeechOutputOption(
            SpeechOutputSelection.SPEAKER,
            stringResource(R.string.speech_output_speaker),
            Icons.Filled.PhoneAndroid,
        ),
    )
    val connected = devices.map { SpeechOutputOption(it.key, deviceLabel(it.type, it.name), deviceIcon(it.type)) }
    if ((fixed + connected).any { it.selection == selected }) return fixed + connected
    val type = selected.substringBefore(':').toIntOrNull() ?: AudioDeviceInfo.TYPE_UNKNOWN
    val away = SpeechOutputOption(
        selection = selected,
        label = deviceLabel(type, selected.substringAfter(':', "")),
        icon = deviceIcon(type),
        connected = false,
    )
    return fixed + connected + away
}

/** Wired outputs report the phone's own model name, so only wireless and USB devices use theirs. */
@Composable
private fun deviceLabel(type: Int, name: String): String = when (type) {
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET ->
        stringResource(R.string.speech_output_wired_headphones)
    AudioDeviceInfo.TYPE_LINE_ANALOG -> stringResource(R.string.speech_output_line_out)
    AudioDeviceInfo.TYPE_HDMI -> stringResource(R.string.speech_output_hdmi)
    else -> name.ifBlank { stringResource(R.string.speech_output_other_device) }
}

private fun deviceIcon(type: Int): ImageVector = when (type) {
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_LINE_ANALOG,
    AudioDeviceInfo.TYPE_HDMI,
    AudioDeviceInfo.TYPE_USB_DEVICE,
    -> Icons.Filled.Speaker
    else -> Icons.Filled.Headphones
}

@Composable
internal fun SpeechOutputDialog(
    options: List<SpeechOutputOption>,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.speech_output_title)) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                options.forEach { option ->
                    val isSelected = option.selection == selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .selectable(selected = isSelected, role = Role.RadioButton) { onSelect(option.selection) }
                            .testTag("speech-output-${option.selection.ifEmpty { "automatic" }}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Icon(option.icon, contentDescription = null)
                        Column(Modifier.weight(1f)) {
                            Text(option.label, style = MaterialTheme.typography.titleMedium)
                            if (!option.connected) {
                                Text(
                                    stringResource(R.string.speech_output_not_connected),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        if (isSelected) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        },
    )
}

/**
 * Holding a Play button opens the speech-output picker instead of speaking. The hold is longer than
 * a normal long press, so slow presses still speak. With touch-down selection the button has already
 * acted on contact, so there the picker is reached from Settings or a screen reader action.
 */
@Composable
internal fun Modifier.speechOutputLongPress(selectOnTouchDown: Boolean): Modifier {
    val picker = LocalSpeechOutputPicker.current ?: return this
    val label = stringResource(R.string.speech_output_title)
    val haptics = LocalHapticFeedback.current
    val open by rememberUpdatedState(picker.open)
    val described = semantics { onLongClick(label) { open(); true } }
    if (selectOnTouchDown) return described
    return described.pointerInput(haptics) {
        awaitEachGesture {
            // Initial pass: the wrapped button must not see the release that ends a hold.
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val endedEarly = withTimeoutOrNull(SpeechOutputSelection.HOLD_MILLIS) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.any { !it.pressed || it.isOutOfBounds(size, extendedTouchPadding) }) break
                }
                true
            }
            if (endedEarly == null) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                open()
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
    }
}
