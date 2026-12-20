package io.github.jdreioe.wingmate.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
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

@OptIn(ExperimentalMaterial3Api::class)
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
    var showLinkInput by rememberSaveable { mutableStateOf(draft.link.isNotBlank()) }
    var wasLoadingDocument by remember { mutableStateOf(false) }
    LaunchedEffect(state.speechDocument) {
        if (state.speechDocument == SpeechDocumentStatus.Loading) {
            wasLoadingDocument = true
        } else {
            if (wasLoadingDocument && state.speechDocument == SpeechDocumentStatus.Idle) {
                showLinkInput = false
            }
            wasLoadingDocument = false
        }
    }

    val dismiss = { if (!state.isCreating) onAction(BoardSetManagerAction.SpeechImportDismissed) }
    BackHandler(enabled = true, onBack = dismiss)

    val previous = stringResource(R.string.speech_import_previous)
    val next = stringResource(R.string.speech_import_next)
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerLowest

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = surfaceColor,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.speech_import_title)) },
                navigationIcon = {
                    IconButton(onClick = dismiss, enabled = !state.isCreating) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_close))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = surfaceColor),
            )
        },
        bottomBar = {
            Surface(color = surfaceColor, tonalElevation = 2.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Button(
                        onClick = { onAction(BoardSetManagerAction.SpeechImportSubmitted(previous, next, columns)) },
                        enabled = draft.canImport && canEdit,
                        modifier = Modifier
                            .widthIn(max = 640.dp)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .heightIn(min = 52.dp),
                    ) {
                        if (state.isCreating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Text(stringResource(R.string.speech_import_create))
                        }
                    }
                }
            }
        },
    ) { contentPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.speechImportFailed) {
                    item {
                        SpeechErrorBanner(message = stringResource(R.string.speech_import_error))
                    }
                }
                item {
                    SpeechDocumentSection(
                        link = draft.link,
                        status = state.speechDocument,
                        showLinkInput = showLinkInput,
                        onToggleLinkInput = { showLinkInput = !showLinkInput },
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
                        enabled = canEdit,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    OutlinedTextField(
                        value = draft.text,
                        onValueChange = { onAction(BoardSetManagerAction.SpeechTextChanged(it)) },
                        label = { Text(stringResource(R.string.speech_import_text)) },
                        supportingText = { Text(stringResource(R.string.speech_import_help)) },
                        enabled = canEdit,
                        minLines = 4,
                        maxLines = 7,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.speech_import_count, draft.paragraphsPerPage),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalIconButton(
                            onClick = { onAction(BoardSetManagerAction.SpeechCountChanged(draft.paragraphsPerPage - 1)) },
                            enabled = canEdit && draft.paragraphsPerPage > 1,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Default.Remove,
                                contentDescription = stringResource(R.string.speech_import_fewer),
                            )
                        }
                        FilledTonalIconButton(
                            onClick = { onAction(BoardSetManagerAction.SpeechCountChanged(draft.paragraphsPerPage + 1)) },
                            enabled = canEdit && draft.paragraphsPerPage < SpeechScreenImport.MAX_PARAGRAPHS_PER_PAGE,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = stringResource(R.string.speech_import_more),
                            )
                        }
                    }
                }
                if (draft.pages.isNotEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.speech_import_preview, draft.pages.size),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    itemsIndexed(draft.pages) { index, page ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "${index + 1}. ${page.name}",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                )
                                page.paragraphs.forEach { paragraph ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surface,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = paragraph,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Quick buttons for importing a Word file or a Google Docs link, with inline status. */
@Composable
private fun SpeechDocumentSection(
    link: String,
    status: SpeechDocumentStatus,
    showLinkInput: Boolean,
    onToggleLinkInput: () -> Unit,
    enabled: Boolean,
    onOpenDocument: () -> Unit,
    onAction: (BoardSetManagerAction) -> Unit,
) {
    val submitLink = { onAction(BoardSetManagerAction.SpeechLinkSubmitted) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onOpenDocument,
                enabled = enabled,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.speech_import_open_document),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showLinkInput) {
                FilledTonalButton(
                    onClick = onToggleLinkInput,
                    enabled = enabled,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.speech_import_google_docs),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                OutlinedButton(
                    onClick = onToggleLinkInput,
                    enabled = enabled,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.speech_import_google_docs),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        AnimatedVisibility(visible = showLinkInput) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = link,
                        onValueChange = { onAction(BoardSetManagerAction.SpeechLinkChanged(it)) },
                        label = { Text(stringResource(R.string.speech_import_link)) },
                        supportingText = { Text(stringResource(R.string.speech_import_link_hint)) },
                        enabled = enabled,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (link.isNotBlank()) submitLink() }),
                        trailingIcon = {
                            if (link.isNotEmpty() && enabled) {
                                IconButton(onClick = { onAction(BoardSetManagerAction.SpeechLinkChanged("")) }) {
                                    Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.common_clear))
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        FilledTonalButton(
                            onClick = submitLink,
                            enabled = enabled && link.isNotBlank(),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.speech_import_link_submit))
                        }
                    }
                }
            }
        }
        when (status) {
            SpeechDocumentStatus.Idle -> Unit
            SpeechDocumentStatus.Loading -> Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.speech_import_loading), style = MaterialTheme.typography.bodyMedium)
                }
            }
            is SpeechDocumentStatus.Failed -> SpeechErrorBanner(
                message = stringResource(status.failure.messageRes()),
                onRetry = submitLink.takeIf { status.failure.isRetryable },
            )
        }
    }
}

@Composable
private fun SpeechErrorBanner(
    message: String,
    onRetry: (() -> Unit)? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(Icons.Default.ErrorOutline, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(message, style = MaterialTheme.typography.bodyMedium)
            }
            if (onRetry != null) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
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
