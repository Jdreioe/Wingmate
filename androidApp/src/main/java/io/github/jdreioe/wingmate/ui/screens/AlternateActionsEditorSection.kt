package io.github.jdreioe.wingmate.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.domain.obf.AlternateButtonAction
import io.github.jdreioe.wingmate.domain.obf.ButtonActionTrigger
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfLoadBoard

@StringRes
internal fun ButtonActionTrigger.labelRes(): Int = when (this) {
    ButtonActionTrigger.DoubleTap -> R.string.board_dialog_alternate_trigger_double_tap
    ButtonActionTrigger.TripleTap -> R.string.board_dialog_alternate_trigger_triple_tap
    ButtonActionTrigger.Hold -> R.string.board_dialog_alternate_trigger_hold
    ButtonActionTrigger.SecondaryClick -> R.string.board_dialog_alternate_trigger_secondary_click
}

@StringRes
internal fun specialActionLabelRes(action: String): Int? = when (action.trim().lowercase()) {
    ":spell" -> R.string.board_dialog_action_spell
    ":space" -> R.string.board_dialog_action_space
    ":backspace" -> R.string.board_dialog_action_erase
    ":clear" -> R.string.board_dialog_action_clear
    ":home" -> R.string.board_dialog_action_home
    ":speak" -> R.string.board_dialog_action_speak_sentence
    ":prediction", ":predictions" -> R.string.board_dialog_action_prediction
    ":hold-message" -> R.string.board_dialog_action_hold_message
    ":pause" -> R.string.board_dialog_action_pause
    ":resume" -> R.string.board_dialog_action_resume
    ":stop" -> R.string.board_dialog_action_stop
    ":native-keyboard" -> R.string.board_dialog_action_native_keyboard
    else -> null
}

internal fun summarizeAlternateAction(
    alternate: AlternateButtonAction,
    resources: Resources,
    availableBoards: List<ObfBoard> = emptyList(),
): String {
    val customName = alternate.label?.trim()?.takeIf(String::isNotEmpty)
    val resolvedActions = alternate.resolvedActions()
    if (resolvedActions.isNotEmpty()) {
        val actionSummary = resolvedActions.joinToString(" → ") { raw ->
            if (raw.startsWith("+")) raw.removePrefix("+")
            else specialActionLabelRes(raw)?.let(resources::getString) ?: raw
        }
        return customName ?: actionSummary
    }
    val link = alternate.loadBoard
    if (link != null && !link.id.isNullOrBlank()) {
        val pageName = availableBoards.firstOrNull { it.id == link.id }?.name
            ?: link.name
            ?: resources.getString(R.string.board_workspace_board_fallback)
        return customName ?: resources.getString(R.string.board_cell_opens_board, pageName)
    }
    return customName
        ?: alternate.vocalization?.trim()?.takeIf(String::isNotEmpty)
        ?: resources.getString(R.string.board_dialog_alternate_not_set)
}

internal fun formatAlternateAccessibilityActionLabel(
    alternate: AlternateButtonAction,
    resources: Resources,
    availableBoards: List<ObfBoard> = emptyList(),
): String {
    val triggerLabel = resources.getString(alternate.trigger.labelRes())
    val summary = summarizeAlternateAction(alternate, resources, availableBoards)
    return resources.getString(R.string.board_alternate_accessibility_action, triggerLabel, summary)
}

private enum class AlternateActionEditMode {
    Text,
    OpenPage,
    Special,
}

private val ALTERNATE_SPECIAL_ACTIONS = listOf(
    ":speak",
    ":clear",
    ":backspace",
    ":space",
    ":home",
    ":hold-message",
    ":pause",
    ":resume",
    ":stop",
    ":native-keyboard",
)

@Composable
internal fun AlternateActionsEditorSection(
    alternateActions: List<AlternateButtonAction>,
    availableBoards: List<ObfBoard>,
    onAlternateActionsChange: (List<AlternateButtonAction>) -> Unit,
) {
    val resources = androidx.compose.ui.platform.LocalContext.current.resources
    var editingTrigger by remember { mutableStateOf<ButtonActionTrigger?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.board_dialog_alternate_actions),
            style = MaterialTheme.typography.labelLarge,
        )
        Text(
            stringResource(R.string.board_dialog_alternate_actions_help),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ButtonActionTrigger.entries.forEach { trigger ->
            val current = alternateActions.firstOrNull { it.trigger == trigger }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(trigger.labelRes()),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            text = current?.let { summarizeAlternateAction(it, resources, availableBoards) }
                                ?: stringResource(R.string.board_dialog_alternate_not_set),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { editingTrigger = trigger }) {
                            Text(
                                stringResource(
                                    if (current == null) R.string.board_dialog_alternate_add
                                    else R.string.board_dialog_alternate_edit
                                )
                            )
                        }
                        if (current != null) {
                            TextButton(
                                onClick = {
                                    onAlternateActionsChange(
                                        alternateActions.filterNot { it.trigger == trigger }
                                    )
                                }
                            ) {
                                Text(
                                    stringResource(R.string.board_dialog_alternate_remove),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val activeTrigger = editingTrigger
    if (activeTrigger != null) {
        EditAlternateActionDialog(
            trigger = activeTrigger,
            initial = alternateActions.firstOrNull { it.trigger == activeTrigger },
            availableBoards = availableBoards,
            onDismiss = { editingTrigger = null },
            onSave = { updated ->
                val without = alternateActions.filterNot { it.trigger == activeTrigger }
                onAlternateActionsChange(if (updated != null) without + updated else without)
                editingTrigger = null
            },
            onRemove = {
                onAlternateActionsChange(alternateActions.filterNot { it.trigger == activeTrigger })
                editingTrigger = null
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditAlternateActionDialog(
    trigger: ButtonActionTrigger,
    initial: AlternateButtonAction?,
    availableBoards: List<ObfBoard>,
    onDismiss: () -> Unit,
    onSave: (AlternateButtonAction?) -> Unit,
    onRemove: () -> Unit,
) {
    val initialActions = initial?.resolvedActions().orEmpty()
    val initialMode = when {
        initialActions.isNotEmpty() -> AlternateActionEditMode.Special
        !initial?.loadBoard?.id.isNullOrBlank() -> AlternateActionEditMode.OpenPage
        else -> AlternateActionEditMode.Text
    }
    var mode by remember(trigger, initial) { mutableStateOf(initialMode) }
    var customName by remember(trigger, initial) { mutableStateOf(initial?.label.orEmpty()) }
    var vocalization by remember(trigger, initial) {
        mutableStateOf(initial?.vocalization ?: initial?.label.orEmpty())
    }
    var linkedBoardId by remember(trigger, initial) { mutableStateOf(initial?.loadBoard?.id) }
    var selectedSpecialActions by remember(trigger, initial) {
        mutableStateOf(initialActions.filterNot { it.startsWith("+") })
    }
    var insertedText by remember(trigger, initial) {
        mutableStateOf(initialActions.firstOrNull { it.startsWith("+") }?.removePrefix("+").orEmpty())
    }
    var showBoardMenu by remember { mutableStateOf(false) }

    val canSave = when (mode) {
        AlternateActionEditMode.Text -> vocalization.isNotBlank()
        AlternateActionEditMode.OpenPage -> !linkedBoardId.isNullOrBlank()
        AlternateActionEditMode.Special -> selectedSpecialActions.isNotEmpty() || insertedText.isNotEmpty()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(trigger.labelRes())) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = mode == AlternateActionEditMode.Text,
                        onClick = { mode = AlternateActionEditMode.Text },
                        label = { Text(stringResource(R.string.board_dialog_alternate_mode_text)) },
                    )
                    FilterChip(
                        selected = mode == AlternateActionEditMode.OpenPage,
                        onClick = { mode = AlternateActionEditMode.OpenPage },
                        enabled = availableBoards.isNotEmpty(),
                        label = { Text(stringResource(R.string.board_dialog_alternate_mode_page)) },
                    )
                    FilterChip(
                        selected = mode == AlternateActionEditMode.Special,
                        onClick = { mode = AlternateActionEditMode.Special },
                        label = { Text(stringResource(R.string.board_dialog_alternate_mode_special)) },
                    )
                }

                when (mode) {
                    AlternateActionEditMode.Text -> {
                        OutlinedTextField(
                            value = vocalization,
                            onValueChange = { vocalization = it },
                            label = { Text(stringResource(R.string.board_dialog_alternate_text_label)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    }
                    AlternateActionEditMode.OpenPage -> {
                        Box {
                            OutlinedButton(
                                onClick = { showBoardMenu = true },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                val targetName = availableBoards.firstOrNull { it.id == linkedBoardId }?.name
                                Text(
                                    targetName?.let { stringResource(R.string.board_cell_opens_board, it) }
                                        ?: stringResource(R.string.board_dialog_choose_page)
                                )
                            }
                            DropdownMenu(
                                expanded = showBoardMenu,
                                onDismissRequest = { showBoardMenu = false },
                            ) {
                                availableBoards.forEach { board ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(board.name ?: stringResource(R.string.board_workspace_board_fallback))
                                        },
                                        onClick = {
                                            linkedBoardId = board.id
                                            showBoardMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                    AlternateActionEditMode.Special -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ALTERNATE_SPECIAL_ACTIONS.forEach { action ->
                                val labelRes = specialActionLabelRes(action) ?: return@forEach
                                FilterChip(
                                    selected = action in selectedSpecialActions,
                                    onClick = {
                                        selectedSpecialActions = if (action in selectedSpecialActions) {
                                            selectedSpecialActions - action
                                        } else {
                                            selectedSpecialActions + action
                                        }
                                    },
                                    label = { Text(stringResource(labelRes)) },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = insertedText,
                            onValueChange = { insertedText = it },
                            label = { Text(stringResource(R.string.board_dialog_insert_text)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    }
                }

                OutlinedTextField(
                    value = customName,
                    onValueChange = { customName = it },
                    label = { Text(stringResource(R.string.board_dialog_alternate_name_optional)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )

                Text(
                    text = stringResource(
                        if (trigger == ButtonActionTrigger.SecondaryClick) {
                            R.string.board_dialog_alternate_secondary_click_note
                        } else {
                            R.string.board_dialog_alternate_touch_fallback_note
                        }
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmedLabel = customName.trim().ifBlank { null }
                    val result = when (mode) {
                        AlternateActionEditMode.Text -> AlternateButtonAction(
                            trigger = trigger,
                            label = trimmedLabel,
                            vocalization = vocalization.trim().ifBlank { null },
                        )
                        AlternateActionEditMode.OpenPage -> {
                            val targetId = linkedBoardId?.trim()?.ifBlank { null }
                            val targetName = availableBoards.firstOrNull { it.id == targetId }?.name
                            AlternateButtonAction(
                                trigger = trigger,
                                label = trimmedLabel,
                                loadBoard = targetId?.let { ObfLoadBoard(id = it, name = targetName) },
                            )
                        }
                        AlternateActionEditMode.Special -> {
                            val normalized = selectedSpecialActions
                                .plus(insertedText.takeIf(String::isNotEmpty)?.let { "+$it" })
                                .filterNotNull()
                                .distinct()
                            AlternateButtonAction(
                                trigger = trigger,
                                label = trimmedLabel,
                                action = normalized.singleOrNull(),
                                actions = if (normalized.size > 1) normalized else emptyList(),
                            )
                        }
                    }
                    onSave(result.normalized())
                },
                enabled = canSave,
            ) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (initial != null) {
                    TextButton(onClick = onRemove) {
                        Text(
                            stringResource(R.string.board_dialog_alternate_remove),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        },
    )
}
