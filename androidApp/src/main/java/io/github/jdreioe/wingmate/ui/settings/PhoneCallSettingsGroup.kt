package io.github.jdreioe.wingmate.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.application.SettingsStateManager
import io.github.jdreioe.wingmate.call.protocol.CallExtensionStatus
import io.github.jdreioe.wingmate.domain.CallIntroduction
import io.github.jdreioe.wingmate.phonecall.CallBridgeState
import io.github.jdreioe.wingmate.phonecall.WingmateCallBridge
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

private const val EXTENSION_RELEASES_URL = "https://github.com/Jdreioe/Wingmate/releases?q=call-v&expanded=true"
private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

/**
 * Settings → Speak into phone calls (#438). Walks the user through installing the Wingmate Call
 * extension and Shizuku, one step at a time. Polls while visible, because each step is finished
 * in another app.
 */
@Composable
internal fun PhoneCallSettingsGroup() {
    val bridge = koinInject<WingmateCallBridge>()
    val state by bridge.state.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(bridge) {
        while (true) {
            bridge.refresh()
            delay(2_000)
        }
    }

    SettingsGroup(title = stringResource(R.string.phone_call_title)) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.phone_call_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val step = state.toStep()
            Text(stringResource(step.message), style = MaterialTheme.typography.bodyLarge)
            if (state is CallBridgeState.Connected) CallIntroductionNameField()
            step.action?.let { action ->
                Button(
                    onClick = {
                        when (action) {
                            StepAction.DownloadExtension -> context.openUrl(EXTENSION_RELEASES_URL)
                            StepAction.InstallShizuku -> context.openPlayStore(SHIZUKU_PACKAGE)
                            StepAction.OpenShizuku -> context.openApp(SHIZUKU_PACKAGE)
                            StepAction.AllowShizuku -> bridge.requestShizukuPermission()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) {
                    Text(stringResource(action.label))
                }
            }
        }
    }
}

/** The user's name for the in-call introduction, with a preview in their primary language. */
@Composable
private fun CallIntroductionNameField() {
    val settingsManager = koinInject<SettingsStateManager>()
    val settings by settingsManager.settings.collectAsState()
    // Local while typing; saved after a short pause so a slow save can't undo keystrokes.
    var edited by remember { mutableStateOf<String?>(null) }
    val name = edited ?: settings.userName
    LaunchedEffect(edited) {
        val value = edited ?: return@LaunchedEffect
        delay(400)
        runCatching { settingsManager.updateSettings { it.copy(userName = value.trim()) } }
    }
    OutlinedTextField(
        value = name,
        onValueChange = { edited = it },
        label = { Text(stringResource(R.string.phone_call_name_label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        modifier = Modifier.fillMaxWidth(),
    )
    Text(
        stringResource(R.string.phone_call_name_help),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        "“${CallIntroduction.text(settings.primaryLanguage, name)}”",
        style = MaterialTheme.typography.bodyLarge,
        fontStyle = FontStyle.Italic,
    )
}

private enum class StepAction(val label: Int) {
    DownloadExtension(R.string.phone_call_action_download),
    InstallShizuku(R.string.phone_call_action_install_shizuku),
    OpenShizuku(R.string.phone_call_action_open_shizuku),
    AllowShizuku(R.string.phone_call_action_allow),
}

private class Step(val message: Int, val action: StepAction? = null)

private fun CallBridgeState.toStep(): Step = when (this) {
    CallBridgeState.UnsupportedAndroid -> Step(R.string.phone_call_unsupported_android)
    CallBridgeState.NotInstalled -> Step(R.string.phone_call_not_installed, StepAction.DownloadExtension)
    CallBridgeState.Connecting -> Step(R.string.phone_call_connecting)
    is CallBridgeState.Connected -> when (status) {
        CallExtensionStatus.SHIZUKU_NOT_INSTALLED -> Step(R.string.phone_call_shizuku_missing, StepAction.InstallShizuku)
        CallExtensionStatus.SHIZUKU_NOT_RUNNING -> Step(R.string.phone_call_shizuku_not_running, StepAction.OpenShizuku)
        CallExtensionStatus.SHIZUKU_PERMISSION_REQUIRED -> Step(R.string.phone_call_shizuku_permission, StepAction.AllowShizuku)
        CallExtensionStatus.NOT_IN_CALL -> Step(R.string.phone_call_ready)
        CallExtensionStatus.READY -> Step(R.string.phone_call_in_call)
        CallExtensionStatus.UNKNOWN -> Step(R.string.phone_call_update_wingmate)
    }
}

private fun Context.openUrl(url: String) {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

private fun Context.openPlayStore(packageName: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")))
    } catch (_: ActivityNotFoundException) {
        openUrl("https://play.google.com/store/apps/details?id=$packageName")
    }
}

private fun Context.openApp(packageName: String) {
    packageManager.getLaunchIntentForPackage(packageName)?.let { runCatching { startActivity(it) } }
}
