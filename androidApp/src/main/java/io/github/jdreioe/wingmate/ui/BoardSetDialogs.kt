package io.github.jdreioe.wingmate.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfButtonShape
import io.github.jdreioe.wingmate.domain.obf.ObfKeyboardLayout
import io.github.jdreioe.wingmate.domain.obf.SpeechScreenImport
import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.application.KeyboardPreset
import io.github.jdreioe.wingmate.application.StarterScreenLanguage
import io.github.jdreioe.wingmate.application.StarterScreenSize
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.produceState
import io.github.jdreioe.wingmate.application.StarterScreenPreview
import java.util.Locale
import io.github.jdreioe.wingmate.domain.PhraseRecordingService
import io.github.jdreioe.wingmate.infrastructure.ImageCacher
import kotlinx.coroutines.launch
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import org.koin.compose.getKoin

import com.hojmoseit.wingmate.R
internal data class FieldLanguageOption(val tag: String, val label: String)

@StringRes
private fun ObfButtonShape.labelRes(): Int = when (this) {
    ObfButtonShape.Rounded -> R.string.board_dialog_shape_rounded
    ObfButtonShape.Square -> R.string.board_dialog_shape_square
    ObfButtonShape.Pill -> R.string.board_dialog_shape_pill
    ObfButtonShape.Speech -> R.string.board_dialog_shape_speech
    ObfButtonShape.Thought -> R.string.board_dialog_shape_thought
}

@StringRes
private fun WordType.labelRes(): Int = when (this) {
    WordType.Pronoun -> R.string.board_dialog_word_type_pronoun
    WordType.Verb -> R.string.board_dialog_word_type_verb
    WordType.Descriptor -> R.string.board_dialog_word_type_descriptor
    WordType.Noun -> R.string.board_dialog_word_type_noun
    WordType.Question -> R.string.board_dialog_word_type_question
    WordType.Social -> R.string.board_dialog_word_type_social
    WordType.Other -> R.string.board_dialog_word_type_other
}

/** Small, literal previews make the authoring choice understandable without
 * requiring someone to save the field and leave the editor to inspect it. */
@Composable
private fun ButtonShapePreview(shape: ObfButtonShape, selected: Boolean) {
    val resolvedShape = shape.toShape()
    val fill = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val outline = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Box(
        modifier = Modifier
            .size(width = 28.dp, height = 20.dp)
            .background(fill, resolvedShape)
            .border(1.dp, outline, resolvedShape)
    )
}
internal enum class BoardSetTemplate {
    Blank,
    Speech,
    Calculator,
    Keyboard,
    Starter,
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun CreateBoardSetDialog(
    state: BoardSetManagerState,
    defaultBoardName: String,
    /** Downloads the chosen starter's Pages and returns its Home Page, or null when offline. */
    loadStarterPreview: suspend (StarterScreenSize, StarterScreenLanguage) -> StarterScreenPreview?,
    onAction: (BoardSetManagerAction) -> Unit,
) {
    val draft = state.createDraft
    val speechDraft = state.speechDraft
    val calculatorName = stringResource(R.string.calculator_default_name)
    val keyboardName = stringResource(R.string.keyboard_default_name)
    val previous = stringResource(R.string.speech_import_previous)
    val next = stringResource(R.string.speech_import_next)

    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { onAction(BoardSetManagerAction.SpeechDocumentPicked(it.toString())) }
    }

    var inDetailStep by rememberSaveable { mutableStateOf(state.showSpeechImport) }
    var showLinkInput by rememberSaveable { mutableStateOf(speechDraft.link.isNotBlank()) }
    var showTextEditor by rememberSaveable { mutableStateOf(true) }
    var wasLoadingDocument by remember { mutableStateOf(false) }

    // Typing waits while a document fills the fields, so neither overwrites the other.
    val canEditSpeech = !state.isCreating && state.speechDocument != SpeechDocumentStatus.Loading
    // A tablet's width fits two paragraphs side by side, so a Page holds 8 (2 x 4) by default.
    // Chosen once here and saved with the Screen; the Page never reflows with the window.
    val speechColumns = if (currentWindowWidth().isLarge) 2 else 1
    LaunchedEffect(speechColumns, draft.template, inDetailStep) {
        if (
            inDetailStep &&
            draft.template == BoardSetTemplate.Speech &&
            speechColumns == 2 &&
            speechDraft.text.isEmpty() &&
            speechDraft.paragraphsPerPage == SpeechScreenImport.DEFAULT_PARAGRAPHS_PER_PAGE
        ) {
            onAction(BoardSetManagerAction.SpeechCountChanged(SpeechScreenImport.MAX_PARAGRAPHS_PER_PAGE))
        }
    }
    LaunchedEffect(state.speechDocument) {
        if (state.speechDocument == SpeechDocumentStatus.Loading) {
            wasLoadingDocument = true
        } else {
            if (wasLoadingDocument && state.speechDocument == SpeechDocumentStatus.Idle) {
                showLinkInput = false
                showTextEditor = false
            }
            wasLoadingDocument = false
        }
    }

    fun selectTemplate(template: BoardSetTemplate, suggestedName: String? = null) {
        onAction(BoardSetManagerAction.CreateTemplateSelected(template, suggestedName))
        inDetailStep = true
    }

    val handleBack = {
        if (!state.isCreating) {
            if (inDetailStep && !state.showSpeechImport) {
                inDetailStep = false
            } else {
                onAction(BoardSetManagerAction.CreateDismissed)
            }
        }
    }
    BackHandler(enabled = true, onBack = handleBack)

    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val isSpeech = draft.template == BoardSetTemplate.Speech
    val topBarTitle = stringResource(
        if (!inDetailStep) {
            R.string.board_dialog_new_set
        } else when (draft.template) {
            BoardSetTemplate.Speech -> R.string.new_screen_speech_title
            BoardSetTemplate.Starter -> R.string.board_dialog_template_starter
            BoardSetTemplate.Blank -> R.string.board_dialog_template_blank
            BoardSetTemplate.Keyboard -> R.string.board_dialog_template_keyboard
            BoardSetTemplate.Calculator -> R.string.board_dialog_template_calculator
        }
    )
    val primaryEnabled = if (isSpeech) {
        speechDraft.canImport && canEditSpeech
    } else {
        draft.canCreate && !state.isCreating
    }
    val primaryLabel = stringResource(
        when (draft.template) {
            BoardSetTemplate.Starter -> R.string.board_dialog_download
            BoardSetTemplate.Speech -> R.string.speech_import_create
            else -> R.string.board_dialog_create
        }
    )

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = surfaceColor,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(topBarTitle) },
                navigationIcon = {
                    IconButton(onClick = handleBack, enabled = !state.isCreating) {
                        if (inDetailStep && !state.showSpeechImport) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.common_back),
                            )
                        } else {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource(R.string.common_close),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = surfaceColor),
            )
        },
        bottomBar = {
            if (inDetailStep) {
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
                            onClick = {
                                if (isSpeech) {
                                    onAction(BoardSetManagerAction.SpeechImportSubmitted(previous, next, speechColumns))
                                } else {
                                    onAction(
                                        BoardSetManagerAction.CreateSubmitted(
                                            name = draft.name,
                                            rows = draft.rowsText.toIntOrNull() ?: 4,
                                            columns = draft.columnsText.toIntOrNull() ?: 8,
                                            template = draft.template,
                                            keyboardPreset = draft.keyboardPreset,
                                            defaultBoardName = defaultBoardName,
                                            starterSize = draft.starterSize,
                                            starterLanguage = draft.starterLanguage,
                                        )
                                    )
                                }
                            },
                            enabled = primaryEnabled,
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
                                Text(primaryLabel)
                            }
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
            if (!inDetailStep) {
                NewScreenGallery(
                    onSpeechWord = {
                        showLinkInput = false
                        showTextEditor = false
                        selectTemplate(BoardSetTemplate.Speech)
                        openDocument.launch(SPEECH_DOCUMENT_MIME_TYPES)
                    },
                    onSpeechLink = {
                        showLinkInput = true
                        showTextEditor = false
                        selectTemplate(BoardSetTemplate.Speech)
                    },
                    onSpeechPaste = {
                        showLinkInput = false
                        showTextEditor = true
                        selectTemplate(BoardSetTemplate.Speech)
                    },
                    onStarter = { selectTemplate(BoardSetTemplate.Starter) },
                    onBlank = { selectTemplate(BoardSetTemplate.Blank) },
                    onKeyboard = { selectTemplate(BoardSetTemplate.Keyboard, keyboardName) },
                    onCalculator = { selectTemplate(BoardSetTemplate.Calculator, calculatorName) },
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (draft.template) {
                        BoardSetTemplate.Speech -> speechImportFormItems(
                            state = state,
                            canEdit = canEditSpeech,
                            showLinkInput = showLinkInput,
                            showTextEditor = showTextEditor,
                            onToggleLinkInput = { showLinkInput = !showLinkInput },
                            onToggleTextEditor = { showTextEditor = !showTextEditor },
                            onOpenDocument = { openDocument.launch(SPEECH_DOCUMENT_MIME_TYPES) },
                            onAction = onAction,
                        )
                        BoardSetTemplate.Starter -> item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(stringResource(R.string.board_dialog_starter_size), style = MaterialTheme.typography.labelLarge)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    StarterScreenSize.entries.forEach { size ->
                                        FilterChip(
                                            selected = draft.starterSize == size,
                                            onClick = { onAction(BoardSetManagerAction.CreateStarterSizeSelected(size)) },
                                            label = { Text("${size.cells}×${size.cells}") }
                                        )
                                    }
                                }
                                Text(stringResource(R.string.board_dialog_starter_language), style = MaterialTheme.typography.labelLarge)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    StarterScreenLanguage.entries.forEach { language ->
                                        FilterChip(
                                            selected = draft.starterLanguage == language,
                                            onClick = { onAction(BoardSetManagerAction.CreateStarterLanguageSelected(language)) },
                                            // Language names stay in their own language, as in language pickers.
                                            label = { Text(Locale.forLanguageTag(language.code).let { it.getDisplayLanguage(it) }.replaceFirstChar(Char::uppercase)) }
                                        )
                                    }
                                }
                                StarterScreenPreviewCard(draft.starterSize, draft.starterLanguage, loadStarterPreview)
                                Text(
                                    stringResource(
                                        if (draft.starterSize == StarterScreenSize.Grid4x4) R.string.board_dialog_starter_note_small
                                        else R.string.board_dialog_starter_note_large
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        BoardSetTemplate.Blank, BoardSetTemplate.Keyboard, BoardSetTemplate.Calculator -> {
                            item {
                                OutlinedTextField(
                                    value = draft.name,
                                    onValueChange = { onAction(BoardSetManagerAction.CreateNameChanged(it)) },
                                    label = { Text(stringResource(R.string.board_dialog_set_name)) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (draft.template == BoardSetTemplate.Keyboard) {
                                item {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        FilterChip(
                                            selected = draft.keyboardPreset == KeyboardPreset.Qwerty,
                                            onClick = { onAction(BoardSetManagerAction.CreateKeyboardPresetSelected(KeyboardPreset.Qwerty)) },
                                            label = { Text(stringResource(R.string.board_dialog_keyboard_preset_qwerty)) }
                                        )
                                        FilterChip(
                                            selected = draft.keyboardPreset == KeyboardPreset.Alphabetical,
                                            onClick = { onAction(BoardSetManagerAction.CreateKeyboardPresetSelected(KeyboardPreset.Alphabetical)) },
                                            label = { Text(stringResource(R.string.board_dialog_keyboard_preset_alphabetical)) }
                                        )
                                    }
                                }
                            }
                            if (draft.template == BoardSetTemplate.Blank) {
                                item {
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        OutlinedTextField(
                                            value = draft.rowsText,
                                            onValueChange = { onAction(BoardSetManagerAction.CreateRowsChanged(it)) },
                                            label = { Text(stringResource(R.string.board_dialog_rows)) },
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                        OutlinedTextField(
                                            value = draft.columnsText,
                                            onValueChange = { onAction(BoardSetManagerAction.CreateColumnsChanged(it)) },
                                            label = { Text(stringResource(R.string.board_dialog_columns)) },
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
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

@Composable
private fun NewScreenGallery(
    onSpeechWord: () -> Unit,
    onSpeechLink: () -> Unit,
    onSpeechPaste: () -> Unit,
    onStarter: () -> Unit,
    onBlank: () -> Unit,
    onKeyboard: () -> Unit,
    onCalculator: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .widthIn(max = 640.dp)
            .fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.new_screen_section_speech),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Mic, contentDescription = null)
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.new_screen_speech_title),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = stringResource(R.string.new_screen_speech_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SpeechQuickActionChip(
                            icon = Icons.Default.Description,
                            label = stringResource(R.string.new_screen_speech_action_word),
                            onClick = onSpeechWord,
                            modifier = Modifier.weight(1f),
                        )
                        SpeechQuickActionChip(
                            icon = Icons.Default.Link,
                            label = stringResource(R.string.new_screen_speech_action_link),
                            onClick = onSpeechLink,
                            modifier = Modifier.weight(1f),
                        )
                        SpeechQuickActionChip(
                            icon = Icons.Default.ContentPaste,
                            label = stringResource(R.string.new_screen_speech_action_paste),
                            onClick = onSpeechPaste,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        item {
            Text(
                text = stringResource(R.string.new_screen_section_templates),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TemplateGalleryCard(
                    title = stringResource(R.string.board_dialog_template_starter),
                    subtitle = stringResource(R.string.new_screen_starter_subtitle),
                    onClick = onStarter,
                    modifier = Modifier.weight(1f),
                ) {
                    TemplateMiniGridThumbnail(
                        rows = 2,
                        columns = 3,
                        cellColors = listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.secondaryContainer,
                            MaterialTheme.colorScheme.tertiaryContainer,
                            MaterialTheme.colorScheme.tertiaryContainer,
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.secondaryContainer,
                        ),
                    )
                }
                TemplateGalleryCard(
                    title = stringResource(R.string.board_dialog_template_blank),
                    subtitle = stringResource(R.string.new_screen_blank_subtitle),
                    onClick = onBlank,
                    modifier = Modifier.weight(1f),
                ) {
                    TemplateMiniGridThumbnail(rows = 2, columns = 2)
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TemplateGalleryCard(
                    title = stringResource(R.string.board_dialog_template_keyboard),
                    subtitle = stringResource(R.string.new_screen_keyboard_subtitle),
                    onClick = onKeyboard,
                    modifier = Modifier.weight(1f),
                ) {
                    TemplateMiniGridThumbnail(rows = 2, columns = 4)
                }
                TemplateGalleryCard(
                    title = stringResource(R.string.board_dialog_template_calculator),
                    subtitle = stringResource(R.string.new_screen_calculator_subtitle),
                    onClick = onCalculator,
                    modifier = Modifier.weight(1f),
                ) {
                    val accent = MaterialTheme.colorScheme.primaryContainer
                    val neutral = MaterialTheme.colorScheme.surface
                    TemplateMiniGridThumbnail(
                        rows = 2,
                        columns = 3,
                        cellColors = listOf(neutral, neutral, accent, neutral, neutral, accent),
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeechQuickActionChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TemplateGalleryCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    thumbnail: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            thumbnail()
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TemplateMiniGridThumbnail(
    rows: Int,
    columns: Int,
    cellColors: List<Color> = emptyList(),
) {
    val defaultCell = MaterialTheme.colorScheme.surface
    val cellBorder = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().height(68.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (r in 0 until rows) {
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (c in 0 until columns) {
                        val color = cellColors.getOrElse(r * columns + c) { defaultCell }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(5.dp))
                                .background(color)
                                .border(0.75.dp, cellBorder, RoundedCornerShape(5.dp)),
                        )
                    }
                }
            }
        }
    }
}

private sealed interface StarterPreviewState {
    data object Loading : StarterPreviewState
    data class Loaded(val preview: StarterScreenPreview) : StarterPreviewState
    data object Failed : StarterPreviewState
}

/** The chosen starter vocabulary's Home Page, shown before anything is installed. */
@Composable
private fun StarterScreenPreviewCard(
    size: StarterScreenSize,
    language: StarterScreenLanguage,
    load: suspend (StarterScreenSize, StarterScreenLanguage) -> StarterScreenPreview?,
) {
    var attempt by remember { mutableStateOf(0) }
    val state by produceState<StarterPreviewState>(StarterPreviewState.Loading, size, language, attempt) {
        value = StarterPreviewState.Loading
        value = load(size, language)?.let(StarterPreviewState::Loaded) ?: StarterPreviewState.Failed
    }
    when (val current = state) {
        StarterPreviewState.Loading -> Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
        StarterPreviewState.Failed -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.starter_preview_failed),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = { attempt++ }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.common_retry))
            }
        }
        is StarterPreviewState.Loaded -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ScreenLibraryPreview(
                board = current.preview.home,
                isLocked = false,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            )
            Text(
                stringResource(R.string.starter_preview_summary, current.preview.pageCount, current.preview.wordCount),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
internal fun CreateBoardDialog(
    initialKeyboardLayout: ObfKeyboardLayout? = null,
    onDismiss: () -> Unit,
    onCreate: (name: String, rows: Int, columns: Int, keyboardLayout: ObfKeyboardLayout?) -> Unit
) {
    val defaultBoardName = stringResource(R.string.board_dialog_default_board_name)
    var name by remember { mutableStateOf(defaultBoardName) }
    var rowsText by remember { mutableStateOf("4") }
    var columnsText by remember { mutableStateOf("8") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.board_dialog_new_board)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.board_workspace_board_name)) },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = rowsText,
                        onValueChange = { rowsText = it.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.board_dialog_rows)) },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = columnsText,
                        onValueChange = { columnsText = it.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.board_dialog_columns)) },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onCreate(
                        name,
                        rowsText.toIntOrNull() ?: 4,
                        columnsText.toIntOrNull() ?: 8,
                        initialKeyboardLayout
                    )
                },
                enabled = name.isNotBlank()
            ) { Text(stringResource(R.string.board_dialog_create)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditBoardCellDialog(
    boardName: String,
    row: Int,
    column: Int,
    initialLabel: String,
    initialVocalization: String,
    initialImageUrl: String,
    initialRecordingPath: String? = null,
    initialBackgroundColor: String? = null,
    availableLanguages: List<FieldLanguageOption> = emptyList(),
    initialLanguage: String? = null,
    initialMathMode: Boolean = false,
    initialHidden: Boolean = false,
    initialShape: ObfButtonShape = ObfButtonShape.Rounded,
    initialWordType: WordType? = null,
    isKeyboardBoard: Boolean = false,
    showMathMode: Boolean = true,
    availableBoards: List<ObfBoard> = emptyList(),
    initialLinkedBoardId: String? = null,
    initialAction: String? = null,
    initialActions: List<String> = emptyList(),
    hasExistingValue: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        label: String,
        vocalization: String?,
        imageUrl: String?,
        recordingPath: String?,
        backgroundColor: String?,
        language: String?,
        mathMode: Boolean,
        hidden: Boolean,
        linkedBoardId: String?,
        action: String?,
        actions: List<String>,
        shape: ObfButtonShape,
        wordType: WordType?
    ) -> Unit,
    onClearCell: () -> Unit
) {
    var label by remember { mutableStateOf(initialLabel) }
    var vocalization by remember { mutableStateOf(initialVocalization) }
    var imageUrl by remember { mutableStateOf(initialImageUrl) }
    var recordingPath by remember { mutableStateOf(initialRecordingPath.orEmpty()) }
    var recordingInProgress by remember { mutableStateOf(false) }
    var recordingError by remember { mutableStateOf<String?>(null) }
    var backgroundColor by remember { mutableStateOf(initialBackgroundColor) }
    var shape by remember { mutableStateOf(initialShape) }
    var wordType by remember { mutableStateOf(initialWordType) }
    var language by remember { mutableStateOf(initialLanguage) }
    var mathMode by remember { mutableStateOf(initialMathMode) }
    var hidden by remember { mutableStateOf(initialHidden) }
    var linkedBoardId by remember { mutableStateOf(initialLinkedBoardId) }
    val initialInsertedText = (listOfNotNull(initialAction) + initialActions)
        .firstOrNull { it.startsWith("+") }
        ?.removePrefix("+")
        .orEmpty()
    var insertedText by remember { mutableStateOf(initialInsertedText) }
    var insertedTextFollowsLabel by remember {
        mutableStateOf(
            initialInsertedText.isNotEmpty() &&
                initialInsertedText == initialVocalization.ifBlank { initialLabel }
        )
    }
    val knownActions = listOf(
        ":spell", ":space", ":backspace", ":clear", ":home", ":speak", ":prediction",
        ":pause", ":resume", ":stop", ":secondary-language", ":hold-message",
    )
    var actions by remember {
        mutableStateOf(
            (listOfNotNull(initialAction) + initialActions)
                .filter { it.isNotBlank() && !it.startsWith("+") }
                .distinct()
        )
    }

    fun toggleAction(value: String) {
        actions = if (value in actions) actions - value else actions + value
    }

    fun moveAction(index: Int, direction: Int) {
        val target = index + direction
        if (target !in actions.indices) return
        actions = actions.toMutableList().apply {
            val tmp = this[index]
            this[index] = this[target]
            this[target] = tmp
        }
    }
    var opensPage by remember { mutableStateOf(initialLinkedBoardId != null) }
    var showLanguageMenu by remember { mutableStateOf(false) }
    var showBoardMenu by remember { mutableStateOf(false) }
    var showSymbolSearch by remember { mutableStateOf(false) }
    var showImageSourcePicker by remember { mutableStateOf(false) }
    var showColorPicker by remember { mutableStateOf(false) }
    val koin = getKoin()
    val imageCacher = remember(koin) { koin.getOrNull<ImageCacher>() }
    val recordingService = remember(koin) { koin.getOrNull<PhraseRecordingService>() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(label, vocalization, insertedTextFollowsLabel) {
        if (insertedTextFollowsLabel) insertedText = vocalization.ifBlank { label }
    }
    val micState = rememberMicrophonePermissionState()
    var waitingForMicPermission by remember { mutableStateOf(false) }
    val recordingStartFailed = stringResource(R.string.phrase_recording_start_failed)
    val recordingFinalizeFailed = stringResource(R.string.phrase_recording_finalize_failed)

    val startRecording: () -> Unit = {
        if (micState.isGranted) {
            scope.launch {
                recordingError = null
                recordingService?.startRecording("field-${row + 1}-${column + 1}")
                    ?.onSuccess { recordingInProgress = true }
                    ?.onFailure { recordingError = it.message ?: recordingStartFailed }
            }
        } else {
            waitingForMicPermission = true
            micState.request()
        }
    }

    LaunchedEffect(micState.isGranted, waitingForMicPermission) {
        if (micState.isGranted && waitingForMicPermission) {
            waitingForMicPermission = false
            startRecording()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.board_dialog_edit_cell, row + 1, column + 1)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    boardName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(R.string.board_dialog_label)) },
                    singleLine = true
                )
                OutlinedTextField(
                    value = vocalization,
                    onValueChange = { vocalization = it },
                    label = { Text(stringResource(R.string.board_dialog_vocalization)) },
                    singleLine = true
                )
                if (showMathMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.speech_math_mode),
                                style = MaterialTheme.typography.labelLarge
                            )
                            Text(
                                stringResource(R.string.speech_math_mode_description),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = mathMode, onCheckedChange = { mathMode = it })
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.board_dialog_hidden),
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(
                            stringResource(R.string.board_dialog_hidden_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = hidden, onCheckedChange = { hidden = it })
                }

                Text(
                    stringResource(R.string.board_dialog_word_type),
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = wordType == null,
                        onClick = { wordType = null },
                        label = { Text(stringResource(R.string.board_dialog_word_type_automatic)) }
                    )
                    WordType.entries.forEach { type ->
                        FilterChip(
                            selected = wordType == type,
                            onClick = { wordType = type },
                            label = { Text(stringResource(type.labelRes())) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showImageSourcePicker = true }) {
                        Text(stringResource(R.string.phrase_image_label))
                    }
                    if (imageUrl.isNotBlank()) {
                        OutlinedButton(onClick = { imageUrl = "" }) {
                            Text(stringResource(R.string.board_dialog_clear_image))
                        }
                    }
                }
                if (recordingService?.isSupported == true || recordingPath.isNotBlank()) {
                    Text(
                        stringResource(R.string.phrase_recording_label),
                        style = MaterialTheme.typography.labelMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!recordingInProgress && recordingService?.isSupported == true) {
                            OutlinedButton(onClick = startRecording) {
                                Text(stringResource(if (recordingPath.isBlank()) R.string.phrase_record_button else R.string.phrase_replace_button))
                            }
                        }
                        if (recordingInProgress) {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    recordingService?.stopRecording()
                                        ?.onSuccess { recordingPath = it }
                                        ?.onFailure { recordingError = it.message ?: recordingFinalizeFailed }
                                    recordingInProgress = false
                                }
                            }) { Text(stringResource(R.string.phrase_stop_button)) }
                        }
                        if (recordingPath.isNotBlank()) {
                            TextButton(onClick = { recordingPath = "" }) {
                                Text(stringResource(R.string.phrase_clear_button))
                            }
                        }
                    }
                    if (recordingInProgress) {
                        Text(stringResource(R.string.phrase_recording_in_progress))
                    }
                    recordingError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.board_dialog_color),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge
                    )
                    val previewColor = backgroundColor
                        ?.let { runCatching { parseHexToColor(it) }.getOrNull() }
                        ?: MaterialTheme.colorScheme.surfaceVariant
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(previewColor)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant,
                                CircleShape
                            )
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { showColorPicker = true }) {
                        Text(stringResource(R.string.board_dialog_pick_color))
                    }
                    if (backgroundColor != null) {
                        TextButton(onClick = { backgroundColor = null }) {
                            Text(stringResource(R.string.common_clear))
                        }
                    }
                }

                Text(
                    stringResource(R.string.board_dialog_shape),
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ObfButtonShape.entries.forEach { entry ->
                        FilterChip(
                            selected = shape == entry,
                            onClick = { shape = entry },
                            label = {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ButtonShapePreview(entry, selected = shape == entry)
                                    Text(stringResource(entry.labelRes()))
                                }
                            }
                        )
                    }
                }
                Text(
                    stringResource(R.string.board_dialog_language),
                    style = MaterialTheme.typography.labelLarge
                )
                Box {
                    OutlinedButton(
                        onClick = { showLanguageMenu = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            availableLanguages.firstOrNull { it.tag == language }?.label
                                ?: stringResource(R.string.board_dialog_language_default)
                        )
                    }
                    DropdownMenu(
                        expanded = showLanguageMenu,
                        onDismissRequest = { showLanguageMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.board_dialog_language_default)) },
                            onClick = { language = null; showLanguageMenu = false }
                        )
                        availableLanguages.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = { language = option.tag; showLanguageMenu = false }
                            )
                        }
                    }
                }

                Text(
                    stringResource(R.string.board_dialog_action),
                    style = MaterialTheme.typography.labelLarge
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(
                        selected = !opensPage,
                        onClick = {
                            opensPage = false
                            linkedBoardId = null
                        },
                        label = { Text(stringResource(R.string.board_dialog_action_speak)) }
                    )
                    androidx.compose.material3.FilterChip(
                        selected = opensPage,
                        onClick = {
                            opensPage = true
                        },
                        enabled = availableBoards.isNotEmpty(),
                        label = { Text(stringResource(R.string.board_dialog_action_open_page)) }
                    )
                }
                if (opensPage && availableBoards.isNotEmpty()) {
                    Text(
                        stringResource(R.string.board_dialog_destination_page),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Box {
                        OutlinedButton(
                            onClick = { showBoardMenu = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val targetName = availableBoards.firstOrNull { it.id == linkedBoardId }?.name
                            Text(
                                targetName?.let { stringResource(R.string.board_cell_opens_board, it) }
                                    ?: stringResource(R.string.board_dialog_choose_page)
                            )
                        }
                        DropdownMenu(
                            expanded = showBoardMenu,
                            onDismissRequest = { showBoardMenu = false }
                        ) {
                            availableBoards.forEach { board ->
                                DropdownMenuItem(
                                    text = {
                                        Text(board.name ?: stringResource(R.string.board_workspace_board_fallback))
                                    },
                                    onClick = { linkedBoardId = board.id; showBoardMenu = false }
                                )
                            }
                        }
                    }
                }

                Text(
                    stringResource(R.string.board_dialog_special_actions),
                    style = MaterialTheme.typography.labelLarge
                )
                if (isKeyboardBoard) {
                    OutlinedTextField(
                        value = insertedText,
                        onValueChange = {
                            insertedText = it
                            insertedTextFollowsLabel = false
                        },
                        label = { Text(stringResource(R.string.board_dialog_insert_text)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
                Text(
                    stringResource(R.string.board_dialog_special_actions_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    knownActions.forEach { value ->
                        val labelRes = when (value) {
                            ":spell" -> R.string.board_dialog_action_spell
                            ":space" -> R.string.board_dialog_action_space
                            ":backspace" -> R.string.board_dialog_action_erase
                            ":clear" -> R.string.board_dialog_action_clear
                            ":home" -> R.string.board_dialog_action_home
                            ":speak" -> R.string.board_dialog_action_speak_sentence
                            ":prediction" -> R.string.board_dialog_action_prediction
                            else -> return@forEach
                        }
                        FilterChip(
                            selected = value in actions,
                            onClick = {
                                if (value !in actions) {
                                    insertedText = ""
                                    insertedTextFollowsLabel = false
                                }
                                toggleAction(value)
                            },
                            label = { Text(stringResource(labelRes)) }
                        )
                    }
                }
                if (actions.size > 1) {
                    Text(
                        stringResource(R.string.board_dialog_action_order),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    actions.forEachIndexed { index, value ->
                        val labelRes = when (value) {
                            ":spell" -> R.string.board_dialog_action_spell
                            ":space" -> R.string.board_dialog_action_space
                            ":backspace" -> R.string.board_dialog_action_erase
                            ":clear" -> R.string.board_dialog_action_clear
                            ":home" -> R.string.board_dialog_action_home
                            ":speak" -> R.string.board_dialog_action_speak_sentence
                            ":prediction" -> R.string.board_dialog_action_prediction
                            else -> null
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    stringResource(R.string.board_dialog_action_order_position, index + 1),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    labelRes?.let { stringResource(it) } ?: value,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                IconButton(
                                    onClick = { moveAction(index, -1) },
                                    enabled = index > 0
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.KeyboardArrowUp,
                                        contentDescription = stringResource(R.string.board_dialog_action_order_up)
                                    )
                                }
                                IconButton(
                                    onClick = { moveAction(index, 1) },
                                    enabled = index < actions.lastIndex
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.KeyboardArrowDown,
                                        contentDescription = stringResource(R.string.board_dialog_action_order_down)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
TextButton(
                        onClick = {
                            val normalized = actions
                                .plus(insertedText.takeIf { isKeyboardBoard && it.isNotEmpty() }?.let { "+$it" })
                                .filterNotNull()
                                .map { it.trim() }
                                .filter { it.isNotBlank() }
                                .distinct()
                            onSave(
                                label.trim(),
                                vocalization.trim().ifBlank { null },
                                imageUrl.trim().ifBlank { null },
                                recordingPath.trim().ifBlank { null },
                                backgroundColor,
                                language,
                                mathMode,
                                hidden,
                                linkedBoardId.takeIf { opensPage },
                                normalized.singleOrNull(),
                                if (normalized.size > 1) normalized else emptyList(),
                                shape,
                                wordType
                            )
                        },
                enabled = label.isNotBlank() && (!opensPage || linkedBoardId != null)
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (hasExistingValue) {
                    TextButton(onClick = onClearCell) {
                        Text(stringResource(R.string.board_dialog_clear_cell))
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
            }
        }
    )

    if (showSymbolSearch) {
        OpenSymbolsSearchDialog(
            onDismiss = { showSymbolSearch = false },
            onSelect = { selectedUrl ->
                if (imageCacher != null) {
                    scope.launch { imageUrl = imageCacher.getCachedImagePath(selectedUrl) }
                } else {
                    imageUrl = selectedUrl
                }
                showSymbolSearch = false
            }
        )
    }

    if (showImageSourcePicker) {
        ImageSourcePickerDialog(
            onDismiss = { showImageSourcePicker = false },
            onPhoto = { pickedImage ->
                imageUrl = pickedImage
                showImageSourcePicker = false
            },
            onSymbol = {
                showImageSourcePicker = false
                showSymbolSearch = true
            }
        )
    }

    if (showColorPicker) {
        ColorPickerDialog(
            initialColor = backgroundColor
                ?.let { runCatching { parseHexToColor(it) }.getOrNull() }
                ?: Color(0xFF81D4FA),
            initialUse = backgroundColor != null,
            onDismiss = { showColorPicker = false },
            onPick = { color ->
                backgroundColor = color?.let {
                    "#" + (it.toArgb() and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()
                }
                showColorPicker = false
            }
        )
    }
}
