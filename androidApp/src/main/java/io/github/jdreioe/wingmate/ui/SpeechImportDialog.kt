package io.github.jdreioe.wingmate.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentFailure
import io.github.jdreioe.wingmate.domain.obf.SpeechScreenImport

@Composable
internal fun SpeechImportDialog(state: BoardSetManagerState, onAction: (BoardSetManagerAction) -> Unit) {
    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { onAction(BoardSetManagerAction.SpeechDocumentPicked(it.toString())) }
    }
    SpeechImportDialogContent(state, onAction, onOpenDocument = { openDocument.launch(SPEECH_DOCUMENT_MIME_TYPES) })
}

@Composable
private fun SpeechImportDialogContent(
    state: BoardSetManagerState,
    onAction: (BoardSetManagerAction) -> Unit,
    onOpenDocument: () -> Unit,
) {
    val draft = state.speechDraft
    // Typing waits while a document fills the fields, so neither overwrites the other.
    val canEdit = !state.isCreating && state.speechDocument != SpeechDocumentStatus.Loading
    // A tablet's width fits two paragraphs side by side, so a Page holds 8 (2 x 4) by default.
    // Chosen once here and saved with the Screen; the Page never reflows with the window.
    val columns = if (currentWindowWidth().isLarge) 2 else 1
    LaunchedEffect(columns) {
        if (columns == 2 && draft.text.isEmpty() && draft.paragraphsPerPage == SpeechScreenImport.DEFAULT_PARAGRAPHS_PER_PAGE) {
            onAction(BoardSetManagerAction.SpeechCountChanged(SpeechScreenImport.MAX_PARAGRAPHS_PER_PAGE))
        }
    }
    val previous = stringResource(R.string.speech_import_previous)
    val next = stringResource(R.string.speech_import_next)
    AlertDialog(
        onDismissRequest = { onAction(BoardSetManagerAction.SpeechImportDismissed) },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.speech_import_title))
                if (state.speechImportFailed) {
                    Text(
                        stringResource(R.string.speech_import_error),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        text = {
            LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Text(stringResource(R.string.speech_import_help))
                }
                item {
                    SpeechDocumentSection(
                        link = draft.link,
                        status = state.speechDocument,
                        enabled = canEdit,
                        onOpenDocument = onOpenDocument,
                        onAction = onAction,
                    )
                }
                item {
                    OutlinedTextField(
                        value = draft.name,
                        onValueChange = { onAction(BoardSetManagerAction.SpeechNameChanged(it)) },
                        label = { Text(stringResource(R.string.speech_import_name)) },
                        enabled = canEdit, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    OutlinedTextField(
                        value = draft.text,
                        onValueChange = { onAction(BoardSetManagerAction.SpeechTextChanged(it)) },
                        label = { Text(stringResource(R.string.speech_import_text)) },
                        enabled = canEdit, minLines = 5, maxLines = 10,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Text(stringResource(R.string.speech_import_count, draft.paragraphsPerPage))
                    Row {
                        TextButton(
                            onClick = { onAction(BoardSetManagerAction.SpeechCountChanged(draft.paragraphsPerPage - 1)) },
                            enabled = canEdit && draft.paragraphsPerPage > 1,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.speech_import_fewer)) }
                        TextButton(
                            onClick = { onAction(BoardSetManagerAction.SpeechCountChanged(draft.paragraphsPerPage + 1)) },
                            enabled = canEdit && draft.paragraphsPerPage < SpeechScreenImport.MAX_PARAGRAPHS_PER_PAGE,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.speech_import_more)) }
                    }
                    Text(stringResource(R.string.speech_import_preview, draft.pages.size))
                }
                itemsIndexed(draft.pages) { index, page ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${index + 1}. ${page.name}", style = MaterialTheme.typography.titleSmall)
                        page.paragraphs.forEach { paragraph -> Text(paragraph) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAction(BoardSetManagerAction.SpeechImportSubmitted(previous, next, columns)) },
                enabled = draft.canImport && canEdit,
            ) {
                if (state.isCreating) CircularProgressIndicator()
                else Text(stringResource(R.string.speech_import_create))
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onAction(BoardSetManagerAction.SpeechImportDismissed) },
                enabled = !state.isCreating,
            ) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

/** Fills the speech from a Word document or Google Docs link, with loading and failure shown as text. */
@Composable
private fun SpeechDocumentSection(
    link: String,
    status: SpeechDocumentStatus,
    enabled: Boolean,
    onOpenDocument: () -> Unit,
    onAction: (BoardSetManagerAction) -> Unit,
) {
    val submitLink = { onAction(BoardSetManagerAction.SpeechLinkSubmitted) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.speech_import_document_help))
        OutlinedButton(
            onClick = onOpenDocument,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) { Text(stringResource(R.string.speech_import_open_document)) }
        OutlinedTextField(
            value = link,
            onValueChange = { onAction(BoardSetManagerAction.SpeechLinkChanged(it)) },
            label = { Text(stringResource(R.string.speech_import_link)) },
            supportingText = { Text(stringResource(R.string.speech_import_link_hint)) },
            enabled = enabled,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (link.isNotBlank()) submitLink() }),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = submitLink,
            enabled = enabled && link.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) { Text(stringResource(R.string.speech_import_link_submit)) }
        when (status) {
            SpeechDocumentStatus.Idle -> Unit
            SpeechDocumentStatus.Loading -> Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            ) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text(stringResource(R.string.speech_import_loading))
            }
            is SpeechDocumentStatus.Failed -> {
                Text(
                    stringResource(status.failure.messageRes()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (status.failure.isRetryable) {
                    TextButton(onClick = submitLink, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.common_retry))
                    }
                }
            }
        }
    }
}

@StringRes
private fun SpeechDocumentFailure.messageRes(): Int = when (this) {
    SpeechDocumentFailure.NotDocx -> R.string.speech_import_error_not_docx
    SpeechDocumentFailure.TooLarge -> R.string.speech_import_error_too_large
    SpeechDocumentFailure.Unreadable -> R.string.speech_import_error_unreadable
    SpeechDocumentFailure.NoText -> R.string.speech_import_error_no_text
    SpeechDocumentFailure.NotGoogleDocsLink -> R.string.speech_import_error_not_google_docs
    SpeechDocumentFailure.NotSharedPublicly -> R.string.speech_import_error_not_shared
    SpeechDocumentFailure.Network -> R.string.speech_import_error_network
}

@Preview
@Composable
private fun SpeechImportPreview() {
    MaterialTheme {
        SpeechImportDialogContent(
            BoardSetManagerState(
                speechDraft = SpeechImportDraft("My speech", "Hello everyone.\n\nThank you for coming."),
                speechDocument = SpeechDocumentStatus.Failed(SpeechDocumentFailure.NotSharedPublicly),
            ),
            onAction = {},
            onOpenDocument = {},
        )
    }
}
