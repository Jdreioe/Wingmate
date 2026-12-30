package io.github.jdreioe.wingmate.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.application.OBF_PHRASE_ID_EXTENSION
import io.github.jdreioe.wingmate.application.OBF_HISTORY_ID_EXTENSION
import io.github.jdreioe.wingmate.application.TYPING_ALL_PAGE_ID
import io.github.jdreioe.wingmate.application.TYPING_HISTORY_PAGE_ID
import io.github.jdreioe.wingmate.application.TYPING_LIKELY_NEXT_PAGE_ID
import io.github.jdreioe.wingmate.application.TypingScreenPage
import io.github.jdreioe.wingmate.application.TypingScreenProjector
import io.github.jdreioe.wingmate.application.isVisibleForTtsEngine
import io.github.jdreioe.wingmate.application.pageSwipeIsActive
import io.github.jdreioe.wingmate.application.typingCategoryPageId
import io.github.jdreioe.wingmate.domain.CategoryItem
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.Phrase
import io.github.jdreioe.wingmate.domain.SaidText
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.ObfButtonActionEffect
import io.github.jdreioe.wingmate.domain.obf.PageElement
import io.github.jdreioe.wingmate.domain.obf.PageElementContent
import io.github.jdreioe.wingmate.domain.obf.pageElements
import io.github.jdreioe.wingmate.domain.obf.parseObfButtonActions
import kotlinx.serialization.json.jsonPrimitive

private const val ADD_PHRASE_BUTTON_ID = "typing:add-phrase"

sealed interface TypingPageSelection {
    data object AllPhrases : TypingPageSelection
    data class Category(val category: CategoryItem) : TypingPageSelection
    data object History : TypingPageSelection
    /** Experimental (#213): Messages likely to follow the last spoken one. */
    data object LikelyNext : TypingPageSelection
}

private fun ObfButton.projectedPhraseId(): String? =
    extensions[OBF_PHRASE_ID_EXTENSION]?.jsonPrimitive?.content

private fun ObfButton.projectedHistoryId(): String? =
    extensions[OBF_HISTORY_ID_EXTENSION]?.jsonPrimitive?.content

private fun SaidText.typingHistoryId(index: Int): String =
    id?.toString() ?: (date ?: createdAt ?: index.toLong()).toString()

internal fun SaidText.toTypingHistoryPhrase(index: Int = 0) = Phrase(
    id = "history_${id ?: "row_$index"}",
    text = saidText.orEmpty(),
    createdAt = date ?: createdAt ?: 0L,
    recordingPath = audioFilePath,
)

/** Full Typing Screen Page rendered inside the OSK-alternate tray. */
@Composable
internal fun TypingScreenTray(
    template: ObfBoard,
    phrases: List<Phrase>,
    categories: List<CategoryItem>,
    selection: TypingPageSelection,
    showHistory: Boolean,
    history: List<SaidText>,
    showLikelyNext: Boolean,
    likelyNext: List<SaidText>,
    onSelectionChanged: (TypingPageSelection) -> Unit,
    onOpenCategoryMenu: (CategoryItem) -> Unit,
    onAddCategory: () -> Unit,
    onAddPhrase: () -> Unit,
    onPhraseActivated: (Phrase) -> Unit,
    onEditPhrase: (Phrase) -> Unit,
    onDeletePhrase: (Phrase) -> Unit,
    onMovePhrase: (moved: Phrase, target: Phrase) -> Unit,
    onHistoryActivated: (SaidText) -> Unit,
    onAction: (ObfButtonActionEffect) -> Unit,
    isActionEnabled: (ObfButtonActionEffect) -> Boolean,
    vocabularyMutationsEnabled: Boolean,
    modifier: Modifier = Modifier,
    settings: Settings,
    feedback: BoardFeedback = remember { BoardFeedback() },
    focusedCell: Pair<Int, Int>? = null,
    onFocusCell: (Pair<Int, Int>?) -> Unit = {},
    /**
     * A fixed Phrase row height, pinned to the top, instead of fitting rows to the tray. The wide
     * layout uses it so rows keep their size and place when the keyboard shortens the view.
     */
    phraseRowHeight: Dp? = null,
    /** False when the Action strip is shown elsewhere (the wide layout's side panel). */
    showActionStrip: Boolean = true,
) {
    // Match the navigation chips, excluding the Add category action.
    val pages = remember(categories, showHistory, showLikelyNext) {
        buildList {
            add(TypingPageSelection.AllPhrases)
            categories.mapTo(this) { TypingPageSelection.Category(it) }
            if (showHistory) add(TypingPageSelection.History)
            if (showLikelyNext) add(TypingPageSelection.LikelyNext)
        }
    }
    val selectedIndex = pages.indexOf(selection)
    val page = remember(selection) {
        when (selection) {
            TypingPageSelection.AllPhrases -> TypingScreenPage(TYPING_ALL_PAGE_ID, "All Phrases")
            is TypingPageSelection.Category -> TypingScreenPage(
                id = typingCategoryPageId(selection.category.id),
                name = selection.category.name ?: "Category",
                categoryId = selection.category.id,
            )
            TypingPageSelection.History -> TypingScreenPage(TYPING_HISTORY_PAGE_ID, "History", isHistory = true)
            TypingPageSelection.LikelyNext -> TypingScreenPage(TYPING_LIKELY_NEXT_PAGE_ID, "Likely next", isHistory = true)
        }
    }
    // History and Likely next are read-only Pages of History entries.
    val readOnly = page.isHistory
    val pageHistory = if (selection == TypingPageSelection.LikelyNext) likelyNext else history
    val elements = remember(template) {
        template.pageElements().sortedWith(compareBy({ it.row }, { it.column }))
    }
    val phraseColumns = remember(elements, settings.gridColumns) {
        elements.map(PageElement::content)
            .filterIsInstance<PageElementContent.PhraseCollection>()
            .firstOrNull()
            ?.configuration
            ?.columns
            ?.coerceIn(1, 12)
            ?: settings.gridColumns
    }
    val projectedBoard = remember(template, page, phrases, pageHistory, phraseColumns) {
        if (readOnly) {
            TypingScreenProjector.projectHistoryPage(template, page, pageHistory, phraseColumns)
        } else {
            TypingScreenProjector.projectPhrasePage(template, page, phrases, phraseColumns)
        }
    }
    val addPhraseLabel = stringResource(R.string.phrase_add_title)
    val board = remember(projectedBoard, selection, addPhraseLabel, vocabularyMutationsEnabled) {
        if (readOnly) projectedBoard
        else if (vocabularyMutationsEnabled) projectedBoard.withAppendedGridButton(
            ObfButton(id = ADD_PHRASE_BUTTON_ID, label = addPhraseLabel)
        ) else projectedBoard
    }
    val phrasesById = remember(phrases) { phrases.associateBy(Phrase::id) }
    val selectionHighlight = rememberSelectionHighlightState(settings.selectionHighlightMillis)
    val historyById = remember(pageHistory) {
        pageHistory.mapIndexed { index, item -> item.typingHistoryId(index) to item }.toMap()
    }

    val currentPhrasesById by rememberUpdatedState(phrasesById)
    val currentMovePhrase by rememberUpdatedState(onMovePhrase)
    val currentEditPhrase by rememberUpdatedState(onEditPhrase)
    val currentDeletePhrase by rememberUpdatedState(onDeletePhrase)
    val reorder = remember(selection, vocabularyMutationsEnabled, settings.holdToSelectMillis, settings.selectOnTouchDown) {
        if (!readOnly && vocabularyMutationsEnabled) {
            BoardReorder(
                canMove = { button -> button.projectedPhraseId()?.let(currentPhrasesById::get) != null },
                onMove = { moved, target ->
                    val movedPhrase = moved.projectedPhraseId()?.let(currentPhrasesById::get)
                    val targetPhrase = target.projectedPhraseId()?.let(currentPhrasesById::get)
                    if (movedPhrase != null && targetPhrase != null) currentMovePhrase(movedPhrase, targetPhrase)
                },
                // Hold-to-select and touch-down own touch gestures; Touch Exit is disabled on the
                // Typing Phrase tray (allowTouchExit = false) so finger-only Edit/Delete/Reorder stay available.
                gesturesEnabled = settings.holdToSelectMillis <= 0 && !settings.selectOnTouchDown,
                menu = { button, dismiss ->
                    val phrase = button.projectedPhraseId()?.let(currentPhrasesById::get)
                    DropdownMenu(expanded = phrase != null, onDismissRequest = dismiss) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.phrase_item_edit)) },
                            leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                            onClick = {
                                dismiss()
                                phrase?.let(currentEditPhrase)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.common_delete)) },
                            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                            onClick = {
                                dismiss()
                                phrase?.let(currentDeletePhrase)
                            },
                        )
                    }
                },
            )
        } else null
    }

    TypingPageElementLayout(
        elements = elements.filter { it.isSupported && (showActionStrip || it.content !is PageElementContent.ActionStrip) },
        columns = template.grid?.columns ?: phraseColumns,
        modifier = modifier,
    ) { element ->
        when (val content = element.content) {
            is PageElementContent.PageNavigation -> TypingPageNavigation(
                    categories,
                    selection,
                    showHistory,
                    showLikelyNext,
                    onSelectionChanged,
                    onOpenCategoryMenu,
                    onAddCategory,
                    addCategoryEnabled = vocabularyMutationsEnabled,
                    selectedIndex = selectedIndex,
                    modifier = Modifier.fillMaxSize(),
                )

            is PageElementContent.PhraseCollection -> key(page.id) {
                PageSwipeBox(
                    enabled = pages.size > 1 && selectedIndex >= 0 && pageSwipeIsActive(
                        isEditMode = false,
                        swipeBetweenPages = settings.swipeBetweenPages,
                        holdToSelectMillis = settings.holdToSelectMillis,
                        selectOnTouchDown = settings.selectOnTouchDown,
                        selectOnTouchExit = settings.selectOnTouchExit,
                    ),
                    onSwipe = { step -> pages.getOrNull(selectedIndex + step)?.let(onSelectionChanged) },
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                ) {
                    ObfBoardContent(
                        state = ObfBoardUiState(
                            board = board,
                            extractedImages = emptyMap(),
                            showMessageBar = false,
                            messageText = "",
                            showSpeakControl = false,
                            showDeleteControl = false,
                            showClearControl = false,
                            // Fit whole rows to the keyboard-height tray without shrinking
                            // below the Communicator's preferred minimum button size.
                            scrollingMinimumCellHeight = phraseRowHeight ?: (72.dp * settings.inputFieldScale.coerceIn(0.75f, 2f)),
                            scrollingMaximumCellHeight = phraseRowHeight,
                            composesVisibleRowsOnly = readOnly,
                            // Keep the Typing Phrase tray scrollable with finger-only long-press Edit/Delete/Reorder menus.
                            allowTouchExit = false,
                            settings = settings,
                            focusedCell = focusedCell,
                            highlightedButtonId = selectionHighlight.buttonId,
                        ),
                        feedback = feedback,
                        onFocusCell = onFocusCell,
                        onButtonClick = { button ->
                            if (button.id == ADD_PHRASE_BUTTON_ID) {
                                onAddPhrase()
                            } else {
                                selectionHighlight.select(button.id)
                                button.projectedPhraseId()?.let(phrasesById::get)?.let(onPhraseActivated)
                                    ?: button.projectedHistoryId()?.let(historyById::get)?.let(onHistoryActivated)
                            }
                        },
                        // Long-press for Edit / Delete, keep holding and drag to reorder,
                        // like app icons on the home screen. History is read-only.
                        reorder = reorder,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            is PageElementContent.ActionStrip -> {
                    val ids = content.configuration.buttonIds
                    val buttons = remember(template, ids, settings.ttsEngine) {
                        ids.mapNotNull { id -> template.buttons.firstOrNull { it.id == id } }
                            .filter { it.isVisibleForTtsEngine(settings.ttsEngine) }
                    }
                    Column(Modifier.fillMaxSize()) {
                        HorizontalDivider()
                        TypingActionStrip(
                            settings = settings, feedback = feedback,
                            buttons = buttons,
                            onAction = onAction,
                            isActionEnabled = isActionEnabled,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

            is PageElementContent.Unsupported -> Unit
            }
        }
}

@Composable
private fun TypingPageNavigation(
    categories: List<CategoryItem>,
    selection: TypingPageSelection,
    showHistory: Boolean,
    showLikelyNext: Boolean,
    onSelectionChanged: (TypingPageSelection) -> Unit,
    onOpenCategoryMenu: (CategoryItem) -> Unit,
    onAddCategory: () -> Unit,
    addCategoryEnabled: Boolean,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
) {
    val row = rememberLazyListState()
    LaunchedEffect(selectedIndex) {
        val layout = row.layoutInfo
        val visible = layout.visibleItemsInfo.any {
            it.index == selectedIndex && it.offset >= layout.viewportStartOffset &&
                it.offset + it.size <= layout.viewportEndOffset
        }
        if (selectedIndex >= 0 && !visible) row.scrollToItem(selectedIndex)
    }
    val historyLabel = stringResource(R.string.category_history)
    val optionsLabel = stringResource(R.string.category_open_options)
    LazyRow(
        modifier = modifier,
        state = row,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    ) {
        item("all") {
            FilterChip(
                selected = selection == TypingPageSelection.AllPhrases,
                onClick = { onSelectionChanged(TypingPageSelection.AllPhrases) },
                label = { Text(stringResource(R.string.category_all)) },
            )
        }
        itemsIndexed(categories, key = { _, category -> category.id }) { _, category ->
            val selected = (selection as? TypingPageSelection.Category)?.category?.id == category.id
            FilterChip(
                selected = selected,
                // Tapping the open Category again opens its menu (move, delete).
                onClick = {
                    if (selected) onOpenCategoryMenu(category)
                    else onSelectionChanged(TypingPageSelection.Category(category))
                },
                label = { Text(category.name ?: stringResource(R.string.category_all)) },
                // Right click opens the menu directly, open Category or not.
                modifier = Modifier
                    .semantics { if (selected) onClick(label = optionsLabel, action = null) }
                    .onSecondaryClick(enabled = true) { onOpenCategoryMenu(category) },
            )
        }
        if (showHistory) {
            item("history") {
                FilterChip(
                    selected = selection == TypingPageSelection.History,
                    onClick = { onSelectionChanged(TypingPageSelection.History) },
                    label = { Text(historyLabel) },
                )
            }
        }
        if (showLikelyNext) {
            item("likely-next") {
                FilterChip(
                    selected = selection == TypingPageSelection.LikelyNext,
                    onClick = { onSelectionChanged(TypingPageSelection.LikelyNext) },
                    label = { Text(stringResource(R.string.category_likely_next)) },
                )
            }
        }
        item("add") {
            val addCategoryLabel = stringResource(R.string.category_add_title)
            FilterChip(
                selected = false,
                enabled = addCategoryEnabled,
                onClick = onAddCategory,
                label = {
                    Text(
                        text = "+",
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                },
                modifier = Modifier.semantics { contentDescription = addCategoryLabel },
            )
        }
    }
}

/**
 * Every Action-strip Button of the Typing Screen in one row, in template order.
 * Used where there is room for a single row (landscape while typing); [leading]
 * goes first, for example the Held message's Swap.
 */
@Composable
internal fun TypingActionRow(
    template: ObfBoard,
    onAction: (ObfButtonActionEffect) -> Unit,
    isActionEnabled: (ObfButtonActionEffect) -> Boolean,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    settings: Settings,
    feedback: BoardFeedback = remember { BoardFeedback() },
) {
    val buttons = remember(template, settings.ttsEngine) { template.typingActionButtons(settings.ttsEngine) }
    TypingActionStrip(
                            settings = settings, feedback = feedback,
        buttons = buttons,
        onAction = onAction,
        isActionEnabled = isActionEnabled,
        modifier = modifier.height(56.dp),
        leading = leading,
    )
}

/** The Typing Screen's Action-strip Buttons applicable to [ttsEngine], in template order. */
private fun ObfBoard.typingActionButtons(ttsEngine: TtsEngine): List<ObfButton> =
    pageElements()
        .sortedWith(compareBy({ it.row }, { it.column }))
        .map(PageElement::content)
        .filterIsInstance<PageElementContent.ActionStrip>()
        .flatMap { it.configuration.buttonIds }
        .distinct()
        .mapNotNull { id -> buttons.firstOrNull { it.id == id } }
        .filter { it.isVisibleForTtsEngine(ttsEngine) }

/**
 * The Action strip as a two-column grid, for the wide layout's side panel. Same Buttons, order
 * and behaviour as the strip, in fixed cells sized by the Communicator's input scale. Not lazy:
 * the caller scrolls it together with what sits beside it.
 */
@Composable
internal fun TypingActionGrid(
    template: ObfBoard,
    onAction: (ObfButtonActionEffect) -> Unit,
    isActionEnabled: (ObfButtonActionEffect) -> Boolean,
    settings: Settings,
    modifier: Modifier = Modifier,
    feedback: BoardFeedback = remember { BoardFeedback() },
    /** Applied to each row, e.g. so a pager can stop at whole rows. */
    rowModifier: (row: Int) -> Modifier = { Modifier },
) {
    val buttons = remember(template, settings.ttsEngine) { template.typingActionButtons(settings.ttsEngine) }
    val unsupportedDescription = stringResource(R.string.typing_screen_unsupported_action)
    val unavailableDescription = stringResource(R.string.typing_screen_unavailable_action)
    val cellHeight = 56.dp * settings.inputFieldScale.coerceIn(0.75f, 2f)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        buttons.chunked(2).forEachIndexed { row, pair ->
            Row(rowModifier(row).fillMaxWidth().height(cellHeight), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { button ->
                    key(button.id) {
                        val effects = remember(button) { parseObfButtonActions(button) }
                        val enabled = effects.isNotEmpty() &&
                            effects.none { it is ObfButtonActionEffect.Unsupported } &&
                            effects.all(isActionEnabled)
                        val disabledDescription = when {
                            effects.any { it is ObfButtonActionEffect.Unsupported } -> unsupportedDescription
                            !enabled -> unavailableDescription
                            else -> null
                        }
                        TypingActionButton(
                            settings = settings, feedback = feedback,
                            button = button,
                            effects = effects,
                            enabled = enabled,
                            disabledDescription = disabledDescription,
                            onClick = { effects.forEach(onAction) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                // A lone last Button keeps the width of the others.
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TypingActionStrip(
    buttons: List<ObfButton>,
    onAction: (ObfButtonActionEffect) -> Unit,
    isActionEnabled: (ObfButtonActionEffect) -> Boolean,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    settings: Settings,
    feedback: BoardFeedback = remember { BoardFeedback() },
) {
    val unsupportedDescription = stringResource(R.string.typing_screen_unsupported_action)
    val unavailableDescription = stringResource(R.string.typing_screen_unavailable_action)
    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    ) {
        if (leading != null) item("leading") { leading() }
        items(buttons, key = ObfButton::id) { button ->
            val effects = remember(button) { parseObfButtonActions(button) }
            val enabled = effects.isNotEmpty() &&
                effects.none { it is ObfButtonActionEffect.Unsupported } &&
                effects.all(isActionEnabled)
            val disabledDescription = when {
                effects.any { it is ObfButtonActionEffect.Unsupported } -> unsupportedDescription
                !enabled -> unavailableDescription
                else -> null
            }
            TypingActionButton(
                            settings = settings, feedback = feedback,
                button = button,
                effects = effects,
                enabled = enabled,
                disabledDescription = disabledDescription,
                onClick = { effects.forEach(onAction) },
            )
        }
    }
}

/** The translated label of a default Action-strip Button the user has not renamed. */
@Composable
private fun defaultTypingActionLabel(button: ObfButton): String? {
    val resource = when (TypingScreenProjector.defaultActionLabelKey(button)) {
        "typing:playback:hold" -> R.string.typing_action_hold
        "typing:playback:secondary" -> R.string.typing_action_language
        "typing:tag:whispers" -> R.string.typing_action_whisper
        "typing:tag:laughs" -> R.string.typing_action_laugh
        "typing:tag:sighs" -> R.string.typing_action_sigh
        "typing:tag:happy" -> R.string.typing_action_happy
        "typing:tag:sad" -> R.string.typing_action_sad
        "typing:tag:excited" -> R.string.typing_action_excited
        "typing:tag:angry" -> R.string.typing_action_angry
        "typing:tag:sarcastic" -> R.string.typing_action_sarcastic
        "typing:ssml:emphasis-reduced" -> R.string.typing_action_emphasis_reduced
        "typing:ssml:emphasis-moderate" -> R.string.typing_action_emphasis_moderate
        "typing:ssml:emphasis-strong" -> R.string.typing_action_emphasis_strong
        "typing:ssml:spell" -> R.string.typing_action_spell
        "typing:ssml:number" -> R.string.typing_action_number
        "typing:ssml:date" -> R.string.typing_action_date
        "typing:ssml:time" -> R.string.typing_action_time
        "typing:ssml:telephone" -> R.string.typing_action_telephone
        "typing:ssml:currency" -> R.string.typing_action_currency
        else -> null
    } ?: return null
    return stringResource(resource)
}

/**
 * One Action-strip Button, styled by what it does (#299 prototype): SSML
 * insertions are compact outlined chips in a monospace face; Message controls
 * are tonal buttons with an icon, and the language toggle shows the secondary
 * language's code. Registers with switch scanning and dwell like board Buttons.
 */
@Composable
private fun TypingActionButton(
    button: ObfButton,
    effects: List<ObfButtonActionEffect>,
    enabled: Boolean,
    disabledDescription: String?,
    onClick: () -> Unit,
    settings: Settings,
    feedback: BoardFeedback = remember { BoardFeedback() },
    modifier: Modifier = Modifier,
) {
    val single = effects.singleOrNull()
    val isSsml = effects.isNotEmpty() && effects.all {
        it is ObfButtonActionEffect.AppendText || it is ObfButtonActionEffect.WrapSelection
    }
    val label = when {
        single == ObfButtonActionEffect.ToggleSecondaryLanguage && settings.secondaryLanguage.isNotBlank() ->
            settings.secondaryLanguage.substringBefore('-').uppercase()
        else -> defaultTypingActionLabel(button) ?: button.label.orEmpty()
    }
    val icon = when (single) {
        ObfButtonActionEffect.SwapHeldMessage -> Icons.Filled.Bookmark
        ObfButtonActionEffect.ToggleSecondaryLanguage -> Icons.Filled.Translate
        ObfButtonActionEffect.Pause -> Icons.Filled.Pause
        ObfButtonActionEffect.Resume, ObfButtonActionEffect.Speak -> Icons.Filled.PlayArrow
        ObfButtonActionEffect.Stop -> Icons.Filled.Stop
        ObfButtonActionEffect.Backspace -> Icons.AutoMirrored.Filled.Backspace
        ObfButtonActionEffect.Clear -> Icons.Filled.Clear
        ObfButtonActionEffect.NativeKeyboard -> Icons.Filled.Keyboard
        else -> null
    }
    val shape = RoundedCornerShape(if (isSsml) 12.dp else 16.dp)
    val buttonModifier = modifier
        .fillMaxHeight()
        .typingAccessTarget("board:${button.id}", enabled, shape, onClick)
        .selectOnTouchDown(enabled && settings.selectOnTouchDown, onClick)
        .semantics {
            if (disabledDescription != null) stateDescription = disabledDescription
        }
    if (isSsml) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            contentPadding = PaddingValues(horizontal = 14.dp),
            modifier = buttonModifier,
        ) {
            Text(label, fontFamily = FontFamily.Monospace, maxLines = 1)
        }
    } else {
        val language = single == ObfButtonActionEffect.ToggleSecondaryLanguage
        val powerSaveMode = LocalPowerSaveMode.current
        FilledTonalButton(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            contentPadding = PaddingValues(horizontal = 16.dp),
            border = if (powerSaveMode) {
                androidx.compose.foundation.BorderStroke(
                    width = 1.5.dp,
                    color = if (language) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant,
                )
            } else null,
            colors = if (language) {
                ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            } else {
                ButtonDefaults.filledTonalButtonColors()
            },
            modifier = buttonModifier,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(label, maxLines = 1)
        }
    }
}

/**
 * Makes a Material button reachable by switch scanning and dwell, the same way
 * board Buttons are: registered as an access target, focusable for scanning,
 * entered/left on hover for dwell, and outlined while the scanner is on it.
 */
@Composable
internal fun Modifier.typingAccessTarget(
    targetId: String,
    enabled: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
    action: () -> Unit,
): Modifier {
    val host = LocalAccessInputHost.current
    if (enabled) RegisterAccessTarget(targetId, action)
    val highlighted = enabled && host?.state?.currentTargetId == targetId
    val highlight = MaterialTheme.colorScheme.tertiary
    return this
        .then(
            if (host != null && enabled) {
                Modifier.pointerInput(targetId, host) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            when (event.type) {
                                PointerEventType.Enter -> if (event.canDwell) host.enter(targetId)
                                PointerEventType.Exit, PointerEventType.Press -> host.exit(targetId)
                            }
                        }
                    }
                }
            } else Modifier
        )
        .accessTargetFocus(targetId, if (enabled) host else null)
        .then(if (highlighted) Modifier.border(3.dp, highlight, shape) else Modifier)
}

/**
 * Places Page elements on the template's grid. Page navigation and Action strips
 * get at least their minimum height so chips and Buttons stay full-size touch
 * targets; rows holding only the Phrase collection share the remaining height.
 * If the tray is too short for that (landscape), it scrolls instead of shrinking.
 */
@Composable
private fun TypingPageElementLayout(
    elements: List<PageElement>,
    columns: Int,
    modifier: Modifier = Modifier,
    content: @Composable (PageElement) -> Unit,
) {
    val safeColumns = columns.coerceAtLeast(1)
    val rows = elements.maxOfOrNull { it.row + it.rowSpan }?.coerceAtLeast(1) ?: 1
    val minimumRowHeights = remember(elements, rows) {
        val heights = Array(rows) { 0.dp }
        for (element in elements) {
            val span = element.rowSpan.coerceAtLeast(1)
            val perRow = element.content.minimumHeight() / span
            for (row in element.row until (element.row + span).coerceAtMost(rows)) {
                heights[row] = maxOf(heights[row], perRow)
            }
        }
        heights.toList()
    }
    val hasFlexibleRows = minimumRowHeights.any { it == 0.dp }
    val requiredHeight = minimumRowHeights.fold(0.dp) { sum, height -> sum + height } +
        if (hasFlexibleRows) MINIMUM_PHRASE_AREA_HEIGHT else 0.dp
    BoxWithConstraints(modifier) {
        val scrolls = maxHeight < requiredHeight
        Layout(
            modifier = if (scrolls) {
                Modifier.verticalScroll(rememberScrollState()).height(requiredHeight)
            } else {
                Modifier.fillMaxSize()
            },
            content = {
                for (element in elements) {
                    // Keyed so scroll state stays with its element when the layout changes.
                    key(element.id) { content(element) }
                }
            },
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val rowHeights = typingRowHeights(minimumRowHeights.map { it.roundToPx() }, height)
            val rowTops = rowHeights.runningFold(0) { top, rowHeight -> top + rowHeight }
            val placeables = measurables.zip(elements).map { (measurable, element) ->
                val left = width * element.column / safeColumns
                val right = width * (element.column + element.columnSpan).coerceAtMost(safeColumns) / safeColumns
                val top = rowTops[element.row.coerceIn(0, rows)]
                val bottom = rowTops[(element.row + element.rowSpan).coerceIn(0, rows)]
                element to measurable.measure(
                    Constraints.fixed(
                        width = (right - left).coerceAtLeast(0),
                        height = (bottom - top).coerceAtLeast(0),
                    )
                )
            }
            layout(width, height) {
                placeables.forEach { (element, placeable) ->
                    placeable.placeRelative(
                        x = width * element.column / safeColumns,
                        y = rowTops[element.row.coerceIn(0, rows)],
                    )
                }
            }
        }
    }
}

/**
 * Splits [height] across grid rows. Rows with a minimum keep exactly that; rows
 * without one (the Phrase collection) share what is left. With no flexible rows,
 * the spare height is spread over all rows.
 */
internal fun typingRowHeights(minimums: List<Int>, height: Int): List<Int> {
    val remaining = (height - minimums.sum()).coerceAtLeast(0)
    val flexibleRows = minimums.count { it == 0 }
    var flexibleIndex = 0
    return minimums.map { minimum ->
        when {
            flexibleRows == 0 -> minimum + remaining / minimums.size
            minimum > 0 -> minimum
            else -> {
                val share = remaining * (flexibleIndex + 1) / flexibleRows -
                    remaining * flexibleIndex / flexibleRows
                flexibleIndex++
                share
            }
        }
    }
}

/** Height kept for the Phrase collection before the tray starts scrolling. */
private val MINIMUM_PHRASE_AREA_HEIGHT = 72.dp

private fun PageElementContent.minimumHeight(): Dp = when (this) {
    is PageElementContent.PageNavigation -> 48.dp
    is PageElementContent.ActionStrip -> 64.dp
    is PageElementContent.PhraseCollection,
    is PageElementContent.Unsupported -> 0.dp
}

/** Compact presentation retained while the Typing Screen tray is closed. */
@Composable
internal fun CompactPhraseRow(
    template: ObfBoard,
    phrases: List<Phrase>,
    onPhraseActivated: (Phrase) -> Unit,
    onPhraseLongPress: ((Phrase) -> Unit)? = null,
    modifier: Modifier = Modifier,
    rowHeight: Dp = 88.dp,
    settings: Settings,
    feedback: BoardFeedback = remember { BoardFeedback() },
) {
    val board = remember(template, phrases, settings.gridColumns) {
        TypingScreenProjector.projectPhrasePage(
            template,
            TypingScreenPage(TYPING_ALL_PAGE_ID, "All Phrases"),
            phrases,
            settings.gridColumns,
        )
    }
    val phrasesById = remember(phrases) { phrases.associateBy(Phrase::id) }
    val projectedButtons = remember(board) { board.buttons.filter { it.projectedPhraseId() != null } }
    val selectionHighlight = rememberSelectionHighlightState(settings.selectionHighlightMillis)
    LazyRow(
        modifier = modifier.height(rowHeight),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
    ) {
        items(projectedButtons, key = ObfButton::id) { button ->
            Box(modifier = Modifier.size(width = 128.dp, height = rowHeight - 8.dp)) {
                ObfButtonContent(
                            settings = settings, feedback = feedback,
                    button = button,
                    isSelectionHighlighted = selectionHighlight.buttonId == button.id,
                    image = button.imageId?.let { id -> board.images.firstOrNull { it.id == id } },
                    onClick = {
                        selectionHighlight.select(button.id)
                        button.projectedPhraseId()?.let(phrasesById::get)?.let(onPhraseActivated)
                    },
                    onLongClick = onPhraseLongPress?.let { longPress ->
                        {
                            button.projectedPhraseId()?.let(phrasesById::get)?.let(longPress)
                            Unit
                        }
                    },
                )
            }
        }
    }
}

private fun ObfBoard.withAppendedGridButton(button: ObfButton): ObfBoard {
    val currentGrid = grid ?: return copy(buttons = buttons + button)
    val flat = currentGrid.order.flatten() + button.id
    val rows = ((flat.size + currentGrid.columns - 1) / currentGrid.columns).coerceAtLeast(1)
    return copy(
        buttons = buttons + button,
        grid = currentGrid.copy(
            rows = rows,
            order = List(rows) { row ->
                List(currentGrid.columns) { column -> flat.getOrNull(row * currentGrid.columns + column) }
            },
        ),
    )
}
