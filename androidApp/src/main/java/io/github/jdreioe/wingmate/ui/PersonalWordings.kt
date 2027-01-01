package io.github.jdreioe.wingmate.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.application.SettingsStateManager
import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.PersonalWording
import io.github.jdreioe.wingmate.domain.WordingDraft
import io.github.jdreioe.wingmate.domain.loggingClassName
import io.github.jdreioe.wingmate.domain.withWording
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** Opens a small editor for how the current selection should be said, now and next time. */
@Composable
internal fun WordingButton(draft: WordingDraft?, onUse: (WordingDraft, String) -> Unit) {
    if (draft == null) return
    var editing by rememberSaveable { mutableStateOf(false) }
    // 48 dp is the button's minimum touch target.
    OutlinedIconButton(onClick = { editing = true }) {
        Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.wording_title))
    }
    if (!editing) return

    val settings = koinInject<SettingsStateManager>()
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    val selection = draft.selection.displayText.trim()
    WordingDialog(
        selection = selection,
        initialWording = draft.wording,
        failed = failed,
        onSave = { wording ->
            scope.launch {
                try {
                    settings.updateSettings { it.withWording(selection, wording) }
                    onUse(draft, wording)
                    editing = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    failed = true
                    OperationalLogger.warn("wording.storage", "failed", exceptionClass = failure.loggingClassName())
                }
            }
        },
        onDismiss = { editing = false },
    )
}

/** Everything Wingmate has remembered, newest first. Tap one to edit or forget it. */
@Composable
internal fun PersonalWordingsPage(
    wordings: List<PersonalWording>,
    onSave: (selection: String, wording: String) -> Unit,
    onForget: (selection: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    if (wordings.isEmpty()) {
        Text(
            stringResource(R.string.wording_empty),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(24.dp),
        )
        return
    }
    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = 8.dp)) {
        items(wordings, key = { it.selection }) { entry ->
            ListItem(
                headlineContent = { Text(entry.wording) },
                supportingContent = { Text(stringResource(R.string.wording_selection, entry.selection)) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { editing = entry.selection },
            )
            HorizontalDivider()
        }
    }
    wordings.firstOrNull { it.selection == editing }?.let { entry ->
        WordingDialog(
            selection = entry.selection,
            initialWording = entry.wording,
            onSave = { onSave(entry.selection, it); editing = null },
            onForget = { onForget(entry.selection); editing = null },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun WordingDialog(
    selection: String,
    initialWording: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    failed: Boolean = false,
    onForget: (() -> Unit)? = null,
) {
    var wording by rememberSaveable { mutableStateOf(initialWording) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wording_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.wording_selection, selection))
                OutlinedTextField(
                    value = wording,
                    onValueChange = { wording = it },
                    label = { Text(stringResource(R.string.wording_label)) },
                    supportingText = { Text(stringResource(R.string.wording_help)) },
                    modifier = Modifier.fillMaxWidth().then(Modifier.showKeyboardOnFocus()),
                )
                if (failed) {
                    Text(stringResource(R.string.wording_save_failed), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(wording) }, enabled = wording.isNotBlank()) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            if (onForget != null) {
                TextButton(onClick = onForget) {
                    Text(stringResource(R.string.wording_forget), color = MaterialTheme.colorScheme.error)
                }
            }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}
