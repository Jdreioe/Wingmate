package io.github.jdreioe.wingmate.ui

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.ui.platform.LocalContext
import io.github.jdreioe.wingmate.application.ButtonGestureArbitrator
import io.github.jdreioe.wingmate.application.ButtonGestureDecision
import io.github.jdreioe.wingmate.application.DEFAULT_ALTERNATE_HOLD_MILLIS
import io.github.jdreioe.wingmate.application.resolveButtonGesturePolicy
import io.github.jdreioe.wingmate.domain.obf.ButtonActionSlot
import io.github.jdreioe.wingmate.domain.obf.ButtonActionTrigger
import io.github.jdreioe.wingmate.domain.obf.alternateActions
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.FilterQuality
import io.github.jdreioe.wingmate.domain.obf.PageBackgroundFit
import io.github.jdreioe.wingmate.domain.obf.backgroundImage
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import coil3.compose.AsyncImage
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.ObfGrid
import io.github.jdreioe.wingmate.domain.obf.ObfImage
import io.github.jdreioe.wingmate.domain.obf.ObfLoadBoard
import io.github.jdreioe.wingmate.domain.obf.ObfMediaSource
import io.github.jdreioe.wingmate.domain.obf.obfImageSources
import io.github.jdreioe.wingmate.domain.obf.ObfButtonActionEffect
import io.github.jdreioe.wingmate.domain.obf.ObfButtonType
import io.github.jdreioe.wingmate.domain.obf.parseObfButtonActions
import io.github.jdreioe.wingmate.domain.obf.resolveObfLocalizedString
import io.github.jdreioe.wingmate.domain.obf.fieldItems
import io.github.jdreioe.wingmate.domain.obf.isBoardButtonVisible
import io.github.jdreioe.wingmate.domain.obf.fieldFontScale
import io.github.jdreioe.wingmate.domain.obf.ResolvedBoardSettings
import io.github.jdreioe.wingmate.domain.obf.GridFieldSpan
import io.github.jdreioe.wingmate.domain.obf.resolveBoardSettings
import io.github.jdreioe.wingmate.application.SelectionDebouncer
import kotlin.time.Clock
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import io.github.jdreioe.wingmate.ui.canDwell
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import io.github.jdreioe.wingmate.domain.AacLogger
import io.github.jdreioe.wingmate.domain.Base64Decoder
import io.github.jdreioe.wingmate.domain.CommunicationAction
import io.github.jdreioe.wingmate.domain.CommunicationSession
import io.github.jdreioe.wingmate.domain.MessagePart
import io.github.jdreioe.wingmate.domain.obf.resolvedBackgroundColor
import io.github.jdreioe.wingmate.application.PowerSavingColorPolicy
import io.github.jdreioe.wingmate.application.PowerSavingPolicy
import io.github.jdreioe.wingmate.application.VoiceUseCase
import org.koin.compose.koinInject
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.tooling.preview.Preview
import io.github.jdreioe.wingmate.domain.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import androidx.compose.ui.res.stringResource

import com.hojmoseit.wingmate.R
private enum class PointerGestureOutcome {
    Tapped,
    Cancelled,
}

/**
 * Observes Android's Touch Exploration state (e.g. TalkBack) so direct touch multi-tap/hold
 * alternate gestures yield to screen-reader activation while remaining reachable via custom
 * accessibility actions (#115).
 */
@Composable
internal fun rememberIsTouchExplorationEnabled(): Boolean {
    val context = LocalContext.current
    val accessibilityManager = remember(context) {
        context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }
    var enabled by remember(accessibilityManager) {
        mutableStateOf(accessibilityManager?.isTouchExplorationEnabled == true)
    }
    DisposableEffect(accessibilityManager) {
        if (accessibilityManager == null) return@DisposableEffect onDispose {}
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { active ->
            enabled = active
        }
        accessibilityManager.addTouchExplorationStateChangeListener(listener)
        enabled = accessibilityManager.isTouchExplorationEnabled
        onDispose {
            accessibilityManager.removeTouchExplorationStateChangeListener(listener)
        }
    }
    return enabled
}

@Composable
internal fun ObfButtonContent(
    button: ObfButton,
    image: ObfImage? = null,
    extractedImageBytes: ByteArray? = null,
    onClick: () -> Unit,
    onAlternateAction: ((ButtonActionTrigger) -> Unit)? = null,
    isEditMode: Boolean = false,
    isMaskMode: Boolean = false,
    isTemporarilyRevealed: Boolean = false,
    isHomeLink: Boolean = false,
    isKeyboardBoard: Boolean = false,
    boardStrings: Map<String, Map<String, String>> = emptyMap(),
    locale: String? = null,
    boardSettings: ResolvedBoardSettings? = null,
    labelOverride: String? = null,
    enabled: Boolean = true,
    isSelectionHighlighted: Boolean = false,
    isGuidedHighlighted: Boolean = false,
    guidedDescription: String? = null,
    fieldFontScale: Float = 1f,
    rowSpan: Int = 1,
    onLongClick: (() -> Unit)? = null,
    settings: Settings,
    feedback: BoardFeedback = remember { BoardFeedback() },
    debouncer: SelectionDebouncer? = null,
    isTouchExitActive: Boolean = false,
    isTouchExplorationEnabled: Boolean = false,
    availableBoards: List<ObfBoard> = emptyList(),
) {
    // #118 / #405: per-target activation debounce. When the board supplies a shared
    // SelectionDebouncer, Touch Exit, tap, dwell, switch, and accessibility actions
    // all share one per-Button guard so switching input methods cannot bypass debounce.
    val selectionDebouncer = debouncer ?: remember(button.id) { SelectionDebouncer() }
    // #118: Edit-mode taps are deliberate field/dialog operations and must never be
    // blocked by the run-mode selection debounce.
    val hapticView = LocalView.current
    fun tryActivate(): Boolean {
        if (!enabled) return false
        if (isEditMode) return true
        val accepted = selectionDebouncer.tryActivate(
            button.id,
            Clock.System.now().toEpochMilliseconds(),
            settings.selectionDebounceMillis
        )
        if (!accepted) {
            // Rejected repeat activation inside the debounce window.
            hapticView.performAccessHaptic(AccessHaptic.REJECT)
        } else {
            hapticView.performAccessHaptic(AccessHaptic.CONFIRM)
        }
        return accepted
    }
    val effectiveBoardSettings = boardSettings ?: resolveBoardSettings(
        appShowLabels = settings.showLabels,
        appShowSymbols = settings.showSymbols,
        appLabelAtTop = settings.labelAtTop,
        appShowMessageBar = settings.boardShowMessageBar,
        appShowSpeakButton = settings.boardShowSpeakButton,
        appMessageBarEditable = settings.boardMessageBarEditable,
        appActivationBehavior = settings.boardActivationBehavior,
        appReturnBehavior = settings.boardReturnBehavior
    )
    val displayLabel = labelOverride
        ?: if (button.type == ObfButtonType.NGramPrediction ||
            parseObfButtonActions(button).any { it === ObfButtonActionEffect.Predictions }
        ) "" else resolveObfLocalizedString(boardStrings, locale, button.label)
    val displayVocalization = resolveObfLocalizedString(boardStrings, locale, button.vocalization)
    val temporarilyRevealedDescription = stringResource(R.string.board_workspace_temporarily_revealed)
    val hiddenDescription = stringResource(R.string.board_dialog_hidden)
    val alternateBadgeDescription = stringResource(R.string.board_alternate_badge_description)
    val cellActions = LocalBoardCellActions.current
    val resources = LocalContext.current.resources
    val haptics = LocalHapticFeedback.current
    val configuredAlternates = remember(button.extensions) { button.alternateActions }
    val configuredTriggers = remember(configuredAlternates, onAlternateAction) {
        if (onAlternateAction == null) emptySet()
        else configuredAlternates.mapTo(LinkedHashSet()) { it.trigger }
    }
    val gesturePolicy = remember(
        configuredTriggers,
        isEditMode,
        settings.holdToSelectMillis,
        settings.selectOnTouchDown,
        isTouchExitActive,
        isTouchExplorationEnabled,
    ) {
        resolveButtonGesturePolicy(
            configuredTriggers = configuredTriggers,
            isEditMode = isEditMode,
            holdToSelectMillis = settings.holdToSelectMillis,
            selectOnTouchDown = settings.selectOnTouchDown,
            touchExitActive = isTouchExitActive,
            isTouchExplorationEnabled = isTouchExplorationEnabled,
            hasSecondaryPointerInput = true,
        )
    }
    val boundedFontScale = fieldFontScale.coerceIn(1f, 2f)
    val scaledLabelMedium = MaterialTheme.typography.labelMedium.copy(
        fontSize = MaterialTheme.typography.labelMedium.fontSize * boundedFontScale,
        lineHeight = MaterialTheme.typography.labelMedium.lineHeight * boundedFontScale,
        fontWeight = FontWeight.Bold
    )
    val scaledLabelSmall = MaterialTheme.typography.labelLarge.copy(
        fontSize = MaterialTheme.typography.labelLarge.fontSize * boundedFontScale,
        lineHeight = MaterialTheme.typography.labelLarge.lineHeight * boundedFontScale,
        fontWeight = FontWeight.Medium
    )
    // Text-only Buttons (most Phrases) read like the #299 prototype: sentence
    // text top-left, short words centered and larger.
    val phraseTextStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = MaterialTheme.typography.bodyLarge.fontSize * boundedFontScale,
        lineHeight = MaterialTheme.typography.bodyLarge.fontSize * boundedFontScale * 1.25f,
    )
    val largeWindow = currentWindowWidth().isLarge
    val readingTextStyle = MaterialTheme.typography.titleLarge.copy(
        fontSize = MaterialTheme.typography.titleLarge.fontSize * boundedFontScale,
        lineHeight = MaterialTheme.typography.titleLarge.lineHeight * boundedFontScale,
        fontWeight = FontWeight.Normal,
    )
    val shortWordStyle = MaterialTheme.typography.titleLarge.copy(
        fontSize = MaterialTheme.typography.titleLarge.fontSize * boundedFontScale,
        lineHeight = MaterialTheme.typography.titleLarge.lineHeight * boundedFontScale,
        fontWeight = FontWeight.Medium
    )
    
    // Page links navigate immediately; pulsing the outgoing button makes the
    // destination page appear to animate as the grid composition is reused.
    val powerSaveMode = LocalPowerSaveMode.current
    val animationsEnabled = PowerSavingPolicy.allowAnimations(powerSaveMode)
    val animateSelection = button.loadBoard == null && animationsEnabled
    var isSelected by remember(button.id) { mutableStateOf(false) }
    val scale by if (animationsEnabled) {
        animateFloatAsState(
            targetValue = if (isSelected) 1.1f else 1f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
            finishedListener = { isSelected = false },
            label = "button-selection-scale",
        )
    } else {
        remember { mutableFloatStateOf(1f) }
    }

    val accessHost = LocalAccessInputHost.current
    val accessTargetId = "board:${button.id}"
    var isHovered by remember { mutableStateOf(false) }
    var isPointerDown by remember { mutableStateOf(false) }
    
    val primaryAction = {
        if (tryActivate()) {
            if (animateSelection) isSelected = true
            feedback.onActivated(button, displayLabel.orEmpty())
            onClick()
        }
    }
    val arbitrator = remember(button.id) { ButtonGestureArbitrator() }
    val gestureScope = rememberCoroutineScope()
    var pendingTapJob by remember(button.id) { mutableStateOf<Job?>(null) }
    val currentPrimaryAction by rememberUpdatedState(primaryAction)
    val currentOnAlternateAction by rememberUpdatedState(onAlternateAction)
    DisposableEffect(button.id, gesturePolicy, isEditMode) {
        onDispose {
            pendingTapJob?.cancel()
            pendingTapJob = null
            arbitrator.cancel()
        }
    }
    fun dispatchDecision(decision: ButtonGestureDecision) {
        when (decision) {
            is ButtonGestureDecision.Dispatch -> {
                pendingTapJob?.cancel()
                pendingTapJob = null
                when (val slot = decision.slot) {
                    ButtonActionSlot.Primary -> currentPrimaryAction()
                    is ButtonActionSlot.Alternate -> {
                        if (tryActivate()) {
                            if (animateSelection) isSelected = true
                            currentOnAlternateAction?.invoke(slot.trigger)
                        }
                    }
                }
            }
            is ButtonGestureDecision.WaitForMultiTap -> {
                pendingTapJob?.cancel()
                pendingTapJob = gestureScope.launch {
                    delay(decision.delayMillis)
                    val timeoutDecision = arbitrator.onMultiTapTimeout(
                        policy = gesturePolicy,
                        nowMillis = Clock.System.now().toEpochMilliseconds(),
                    )
                    dispatchDecision(timeoutDecision)
                }
            }
            ButtonGestureDecision.None -> Unit
        }
    }
    val alternateAccessibilityActions = remember(
        configuredAlternates,
        gesturePolicy.accessibilityActionTriggers,
        availableBoards,
        isEditMode,
        configuredTriggers,
    ) {
        if (isEditMode || gesturePolicy.accessibilityActionTriggers.isEmpty()) {
            emptyList()
        } else {
            gesturePolicy.accessibilityActionTriggers.mapNotNull { trigger ->
                val alt = configuredAlternates.firstOrNull { it.trigger == trigger } ?: return@mapNotNull null
                val actionLabel = formatAlternateAccessibilityActionLabel(alt, resources, availableBoards)
                CustomAccessibilityAction(actionLabel) {
                    pendingTapJob?.cancel()
                    pendingTapJob = null
                    val decision = arbitrator.onAccessibilityAction(
                        slot = ButtonActionSlot.Alternate(trigger),
                        configuredTriggers = configuredTriggers,
                        isEditMode = isEditMode,
                    )
                    if (decision is ButtonGestureDecision.Dispatch) {
                        dispatchDecision(decision)
                        true
                    } else {
                        false
                    }
                }
            }
        }
    }
    val combinedCustomActions = cellActions + alternateAccessibilityActions
    if (!isEditMode && enabled) RegisterAccessTarget(accessTargetId, primaryAction)
    val dwellProgress = if (accessHost?.state?.currentTargetId == accessTargetId) accessHost.state.dwellProgress else 0f

    LaunchedEffect(isHovered, settings.auditoryFishingEnabled) {
        val label = displayLabel ?: displayVocalization ?: ""
        if (isHovered && accessHost?.state?.isPaused != true && settings.auditoryFishingEnabled && label.isNotBlank()) {
            feedback.onAuditoryCue(button, label)
        }
    }

    // High Contrast Overrides
    val highContrastContainer = if (MaterialTheme.colorScheme.surface == Color.Black || settings.forceDarkTheme == true) Color.Black else Color.White
    val highContrastContent = if (highContrastContainer == Color.Black) Color.White else Color.Black
    
    val resolvedBackgroundColor = button.resolvedBackgroundColor(
        settings.wordTypeColorScheme,
        locale,
        displayLabel
    )
    val powerSavingColors = remember(powerSaveMode, settings.highContrastMode, resolvedBackgroundColor, button.borderColor, button.loadBoard, isHomeLink) {
        if (powerSaveMode && !settings.highContrastMode) {
            PowerSavingColorPolicy.resolveButtonColors(
                resolvedBackgroundHex = resolvedBackgroundColor,
                explicitBorderHex = button.borderColor,
                isPageLink = button.loadBoard != null || isHomeLink,
            )
        } else {
            null
        }
    }
    val bgColor = when {
        settings.highContrastMode -> highContrastContainer
        powerSavingColors != null -> Color.Black
        else -> resolvedBackgroundColor?.let { runCatching { parseHexToColor(it) }.getOrNull() }
            ?: MaterialTheme.colorScheme.surfaceContainerHigh
    }
    
    val borderColor = when {
        settings.highContrastMode -> highContrastContent
        powerSavingColors != null -> runCatching { parseHexToColor(powerSavingColors.borderHex) }.getOrNull()
            ?: Color(0xFF6E6E73)
        else -> button.borderColor?.let { runCatching { parseHexToColor(it) }.getOrNull() }
    }
    
    val contentColor = when {
        settings.highContrastMode -> highContrastContent
        powerSavingColors != null -> runCatching { parseHexToColor(powerSavingColors.contentHex) }.getOrNull()
            ?: Color(0xFFF5F5F5)
        resolvedBackgroundColor != null -> contrastingContentColor(bgColor, backdrop = MaterialTheme.colorScheme.background)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val symbolColorFilter = remember(powerSaveMode, settings.highContrastMode) {
        if (powerSaveMode && !settings.highContrastMode) {
            ColorFilter.colorMatrix(
                ColorMatrix(PowerSavingPolicy.symbolColorMatrixValues())
            )
        } else {
            null
        }
    }
    val buttonShape = button.shape.toShape()

    
    // Spec priority: data → path → url → symbol (extracted zip bytes count as path).
    val imageSources = remember(image) { obfImageSources(image) }
    val localBitmapCacheKey = remember(imageSources, extractedImageBytes, image?.id) {
        imageSources.firstNotNullOfOrNull { source ->
            when (source) {
                is ObfMediaSource.Data -> {
                    val value = source.value
                    "data:${value.length}:${value.take(32)}:${value.takeLast(32)}"
                }
                is ObfMediaSource.Path -> extractedImageBytes?.let { bytes ->
                    "path:${image?.id.orEmpty()}:${source.value}:${ObfBitmapCache.fastBytesFingerprint(bytes)}"
                }
                is ObfMediaSource.Url, is ObfMediaSource.Symbol -> null
            }
        }
    }
    val cachedLocalBitmap = remember(localBitmapCacheKey) {
        localBitmapCacheKey?.let { ObfBitmapCache.get(it) }
    }
    val localDecodeState by produceState(
        initialValue = LocalBitmapDecodeState(
            bitmap = cachedLocalBitmap,
            finished = localBitmapCacheKey == null || cachedLocalBitmap != null
        ),
        key1 = localBitmapCacheKey,
        key2 = imageSources,
        key3 = extractedImageBytes
    ) {
        if (localBitmapCacheKey == null) {
            value = LocalBitmapDecodeState(bitmap = null, finished = true)
            return@produceState
        }
        val hit = ObfBitmapCache.get(localBitmapCacheKey)
        if (hit != null) {
            value = LocalBitmapDecodeState(bitmap = hit, finished = true)
            return@produceState
        }
        value = LocalBitmapDecodeState(bitmap = null, finished = false)
        val decoded = withContext(Dispatchers.Default) {
            imageSources.firstNotNullOfOrNull { source ->
                when (source) {
                    is ObfMediaSource.Data -> runCatching {
                        val base64 = source.value.substringAfter("base64,", source.value)
                        val bytes = Base64Decoder.decode(base64)
                        ObfBitmapCache.decodeAndCache(localBitmapCacheKey, bytes)
                    }.getOrNull()
                    is ObfMediaSource.Path -> extractedImageBytes?.let { bytes ->
                        ObfBitmapCache.decodeAndCache(localBitmapCacheKey, bytes)
                    }
                    is ObfMediaSource.Url, is ObfMediaSource.Symbol -> null
                }
            }
        }
        value = LocalBitmapDecodeState(bitmap = decoded, finished = true)
    }
    val imageBitmap = cachedLocalBitmap ?: localDecodeState.bitmap
    val isDecodingLocalBitmap = localBitmapCacheKey != null && imageBitmap == null && !localDecodeState.finished
    val imageModel = if (imageBitmap == null && !isDecodingLocalBitmap) {
        imageSources.firstNotNullOfOrNull { source ->
            when (source) {
                is ObfMediaSource.Url -> source.value
                // Local paths are decoded above; if decoding failed, continue to the URL fallback.
                is ObfMediaSource.Path -> null
                else -> null
            }
        }
    } else null
    val symbolUnavailable = imageSources.any { it is ObfMediaSource.Symbol } &&
        imageBitmap == null &&
        !isDecodingLocalBitmap &&
        imageModel == null
    val symbolSet = (imageSources.firstOrNull { it is ObfMediaSource.Symbol } as? ObfMediaSource.Symbol)?.value?.set
    
    Card(
        modifier = Modifier
            .fillMaxSize()
            .padding(if (settings.highContrastMode) 2.dp else 0.dp)
            .scale(scale)
            .alpha(if (!enabled || (button.hidden && isEditMode)) 0.5f else 1f)
            .semantics {
                role = Role.Button
                if (!enabled) disabled()
                // The visible label is already read; state only adds what sight alone shows.
                val stateParts = buildList {
                    if (isTemporarilyRevealed) add(temporarilyRevealedDescription)
                    else if (button.hidden && isEditMode) add(hiddenDescription)
                    if (isEditMode && !isMaskMode && configuredAlternates.isNotEmpty()) add(alternateBadgeDescription)
                    if (isGuidedHighlighted && !guidedDescription.isNullOrBlank()) add(guidedDescription)
                }
                if (stateParts.isNotEmpty()) stateDescription = stateParts.joinToString(", ")
                if (combinedCustomActions.isNotEmpty()) customActions = combinedCustomActions
            }
            // Right click dispatches a configured SecondaryClick alternate action (or falls back to onLongClick)
            // before hold-to-select, touch-down, or Touch Exit sees the press.
            .onSecondaryClick(enabled && (gesturePolicy.recognizesSecondaryClick || onLongClick != null)) {
                if (gesturePolicy.recognizesSecondaryClick) {
                    pendingTapJob?.cancel()
                    pendingTapJob = null
                    dispatchDecision(arbitrator.onSecondaryClick(gesturePolicy))
                } else {
                    onLongClick?.invoke()
                }
            }
            .let { baseModifier ->
                if (!enabled) baseModifier else baseModifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> { isHovered = true; if (!isEditMode && event.canDwell) accessHost?.enter(accessTargetId) }
                            PointerEventType.Exit -> { isHovered = false; accessHost?.exit(accessTargetId) }
                            PointerEventType.Press -> { isPointerDown = true; accessHost?.exit(accessTargetId) }
                            PointerEventType.Release -> { isPointerDown = false; if (isHovered && !isEditMode && event.canDwell) accessHost?.enter(accessTargetId) }
                        }
                    }
                }
            }
            }
            .let { baseModifier ->
                if (!enabled) {
                    baseModifier
                } else if (settings.holdToSelectMillis > 0 && !isEditMode) {
                    // A screen reader's double-tap is already deliberate, so it activates without the hold.
                    baseModifier.semantics(mergeDescendants = true) {
                        onClick { primaryAction(); true }
                    }.pointerInput(settings.holdToSelectMillis) {
                        detectTapGestures(
                            onLongPress = { onLongClick?.invoke() },
                            onPress = {
                                val completed = withTimeoutOrNull(settings.holdToSelectMillis) {
                                    tryAwaitRelease()
                                    false
                                } ?: true
                                if (completed) {
                                    primaryAction()
                                    tryAwaitRelease()
                                }
                            }
                        )
                    }
                } else if (settings.selectOnTouchDown && !isEditMode) {
                    baseModifier.semantics(mergeDescendants = true) {
                        onClick { primaryAction(); true }
                    }.selectOnTouchDown(enabled = true) { primaryAction() }
                } else if (!isEditMode && !isTouchExitActive && (gesturePolicy.needsMultiTapDelay || gesturePolicy.recognizesDirectHold)) {
                    // Configured direct alternate gestures: arbitrate multi-tap and hold cleanly so
                    // exactly one intended action fires. Screen readers and Switch Access still
                    // activate Primary via semantics onClick and alternates via customActions.
                    baseModifier.semantics(mergeDescendants = true) {
                        onClick {
                            pendingTapJob?.cancel()
                            pendingTapJob = null
                            arbitrator.cancel()
                            currentPrimaryAction()
                            true
                        }
                    }.pointerInput(button.id, gesturePolicy) {
                        val slop = viewConfiguration.touchSlop
                        val holdTimeoutMs = viewConfiguration.longPressTimeoutMillis
                            .coerceAtLeast(DEFAULT_ALTERNATE_HOLD_MILLIS)
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            if (isSecondaryPress()) return@awaitEachGesture
                            pendingTapJob?.cancel()
                            pendingTapJob = null
                            arbitrator.onPressDown(Clock.System.now().toEpochMilliseconds())
                            if (gesturePolicy.recognizesDirectHold) {
                                val outcome = withTimeoutOrNull(holdTimeoutMs) {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: return@withTimeoutOrNull PointerGestureOutcome.Cancelled
                                        if (change.isConsumed) {
                                            return@withTimeoutOrNull PointerGestureOutcome.Cancelled
                                        }
                                        if (!change.pressed) {
                                            change.consume()
                                            return@withTimeoutOrNull PointerGestureOutcome.Tapped
                                        }
                                        if ((change.position - down.position).getDistance() > slop) {
                                            return@withTimeoutOrNull PointerGestureOutcome.Cancelled
                                        }
                                    }
                                    @Suppress("UNREACHABLE_CODE")
                                    PointerGestureOutcome.Cancelled
                                }
                                when (outcome) {
                                    null -> {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        dispatchDecision(arbitrator.onHoldTriggered(gesturePolicy))
                                        do {
                                            val event = awaitPointerEvent()
                                            event.changes.forEach { it.consume() }
                                        } while (event.changes.any { it.pressed })
                                        arbitrator.onTapUp(gesturePolicy, Clock.System.now().toEpochMilliseconds())
                                    }
                                    PointerGestureOutcome.Tapped -> {
                                        dispatchDecision(
                                            arbitrator.onTapUp(gesturePolicy, Clock.System.now().toEpochMilliseconds())
                                        )
                                    }
                                    PointerGestureOutcome.Cancelled -> arbitrator.cancel()
                                }
                            } else {
                                var tapped = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.isConsumed) break
                                    if (!change.pressed) {
                                        change.consume()
                                        tapped = true
                                        break
                                    }
                                    if ((change.position - down.position).getDistance() > slop) break
                                }
                                if (tapped) {
                                    dispatchDecision(
                                        arbitrator.onTapUp(gesturePolicy, Clock.System.now().toEpochMilliseconds())
                                    )
                                } else {
                                    arbitrator.cancel()
                                }
                            }
                        }
                    }
                } else {
                    baseModifier.combinedClickable(
                        onClick = { primaryAction() },
                        onLongClick = onLongClick
                    )
                }
            }
            .accessTargetFocus(accessTargetId, if (isEditMode || !enabled) null else accessHost),
        shape = buttonShape,
        colors = CardDefaults.elevatedCardColors(containerColor = bgColor),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 0.dp),
        border = if (borderColor != null || settings.highContrastMode) {
            val borderWidth = when {
                settings.highContrastMode -> 3.dp
                powerSavingColors != null -> 2.5.dp
                else -> 2.dp
            }
            androidx.compose.foundation.BorderStroke(borderWidth, borderColor ?: highContrastContent)
        } else null,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            // Compact keys (e.g. an 11-column phone keyboard in portrait or landscape) use tight
            // padding and fit font size to both width and height so single letters never truncate
            // to "..." and landscape rows never clip vertically.
            val compactCell = maxWidth < 56.dp || maxHeight < 52.dp
            val outerPadding = if (compactCell) 2.dp else 6.dp
            val innerWidthDp = (maxWidth.value - outerPadding.value * 2f).coerceAtLeast(12f)
            val innerHeightDp = (maxHeight.value - outerPadding.value * 2f).coerceAtLeast(12f)
            // Labels follow the height of one grid cell so they scale up cleanly on tablets
            // and larger grids instead of staying at a fixed small point size.
            val unitHeightDp = innerHeightDp / rowSpan.coerceAtLeast(1)
            val symbolLabelSp = (unitHeightDp * 0.16f).coerceIn(if (compactCell) 10f else 14f, 32f) * boundedFontScale
            val dynamicSymbolLabelStyle = MaterialTheme.typography.titleMedium.copy(
                fontSize = symbolLabelSp.sp,
                lineHeight = (symbolLabelSp * 1.15f).sp,
                fontWeight = FontWeight.SemiBold,
            )
            val shortWordSp = (unitHeightDp * 0.22f).coerceIn(16f, 40f) * boundedFontScale
            val dynamicShortWordStyle = shortWordStyle.copy(
                fontSize = shortWordSp.sp,
                lineHeight = (shortWordSp * 1.15f).sp,
                fontWeight = FontWeight.SemiBold,
            )
            Box(modifier = Modifier.fillMaxSize().padding(outerPadding), contentAlignment = Alignment.Center) {
            if (isTemporarilyRevealed) {
                Icon(
                    Icons.Default.Visibility,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopEnd).size(18.dp)
                )
            } else if (isEditMode && (button.hidden || isMaskMode)) {
                Surface(
                    shape = CircleShape,
                    color = if (button.hidden) {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                    } else {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
                    },
                    modifier = Modifier.align(Alignment.TopEnd).size(24.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (button.hidden) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = null,
                            tint = if (button.hidden) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            // Dwell Progress Overlay
            if (dwellProgress > 0f) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeWidth = 4.dp.toPx()
                    drawArc(
                        color = contentColor.copy(alpha = 0.3f),
                        startAngle = -90f,
                        sweepAngle = 360f * dwellProgress,
                        useCenter = false,
                        style = Stroke(width = strokeWidth)
                    )
                }
            }
            
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxSize()
            ) {
                val showImg = effectiveBoardSettings.showSymbols &&
                    (imageBitmap != null || isDecodingLocalBitmap || !imageModel.isNullOrBlank() || symbolUnavailable)
                val showLbl = effectiveBoardSettings.showLabels &&
                    !(displayLabel.isNullOrBlank() && displayVocalization.isNullOrBlank())

                if (showLbl && !showImg) {
                    // A label that is a "…" cut of what the Button says (a Speech Screen's
                    // paragraph cue) shows the whole text, so the speaker can read along; it
                    // wraps to fill the cell. The saved label is unchanged.
                    val fullText = expandedButtonText(displayLabel, displayVocalization)
                    val labelText = fullText ?: displayLabel ?: displayVocalization ?: ""
                    // One rule for every text-only Button: a word or short phrase ("all done",
                    // "Hvordan går det?") is centred in the large style; a sentence reads from
                    // the top start, like text.
                    val shortLabel = isShortButtonLabel(labelText)
                    val textBoxPadding = if (compactCell) {
                        PaddingValues(horizontal = 2.dp, vertical = 1.dp)
                    } else {
                        PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    }
                    val compactShortStyle = if (compactCell && shortLabel) {
                        val availW = (innerWidthDp - 4f).coerceAtLeast(10f)
                        val availH = (innerHeightDp - 2f).coerceAtLeast(10f)
                        val heightFit = (availH * 0.50f).coerceIn(10f, 22f)
                        val chars = labelText.length.coerceAtLeast(1)
                        val widthFit = if (chars <= 6) {
                            (availW / (chars * 0.68f)).coerceIn(9f, 22f)
                        } else {
                            heightFit
                        }
                        val fittedSp = minOf(heightFit, widthFit)
                        shortWordStyle.copy(
                            fontSize = fittedSp.sp,
                            lineHeight = (fittedSp * 1.12f).sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else {
                        dynamicShortWordStyle
                    }
                    Box(
                        modifier = Modifier.fillMaxSize().padding(textBoxPadding),
                        contentAlignment = if (shortLabel) Alignment.Center else Alignment.TopStart,
                    ) {
                        Text(
                            text = labelText,
                            style = when {
                                shortLabel -> compactShortStyle
                                // Larger reading text where a tablet's cells have room for it.
                                fullText != null && largeWindow -> readingTextStyle
                                else -> phraseTextStyle
                            },
                            textAlign = if (shortLabel) TextAlign.Center else TextAlign.Start,
                            color = contentColor,
                            softWrap = !(compactCell && shortLabel),
                            maxLines = when {
                                compactCell && shortLabel -> 1
                                shortLabel -> 2
                                fullText != null -> Int.MAX_VALUE
                                else -> 3
                            },
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else if (effectiveBoardSettings.labelAtTop && showImg && showLbl) {
                    val labelText = displayLabel ?: displayVocalization ?: ""
                    Text(
                        text = labelText,
                        style = dynamicSymbolLabelStyle,
                        textAlign = TextAlign.Center,
                        color = contentColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    if (symbolUnavailable) {
                        SymbolUnavailablePlaceholder(
                            symbolSet = symbolSet,
                            modifier = Modifier.weight(1f).fillMaxWidth().padding(2.dp),
                            contentColor = contentColor
                        )
                    } else {
                        BoardSymbolImage(
                            bitmap = imageBitmap,
                            model = imageModel,
                            // The label above already names the Button.
                            contentDescription = null,
                            modifier = Modifier.weight(1f).fillMaxWidth().padding(2.dp).clip(buttonShape),
                            colorFilter = symbolColorFilter,
                        )
                    }
                } else {
                    // Normal order (Image at Top)
                    if (showImg) {
                        if (symbolUnavailable) {
                            SymbolUnavailablePlaceholder(
                                symbolSet = symbolSet,
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(2.dp),
                                contentColor = contentColor
                            )
                        } else {
                            BoardSymbolImage(
                                bitmap = imageBitmap,
                                model = imageModel,
                                // Only symbol-only Buttons need the image to carry their name.
                                contentDescription = if (showLbl) null else displayLabel,
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(2.dp).clip(buttonShape),
                                colorFilter = symbolColorFilter,
                            )
                        }
                    }
                    if (showLbl) {
                        val labelText = displayLabel ?: displayVocalization ?: ""
                        Text(
                            text = labelText,
                            style = dynamicSymbolLabelStyle,
                            textAlign = TextAlign.Center,
                            color = contentColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            if (button.soundId != null && button.loadBoard == null && !isHomeLink && !isTemporarilyRevealed) {
                // Marks a Phrase that plays its own recording.
                Icon(
                    Icons.Default.Mic,
                    contentDescription = null,
                    tint = contentColor.copy(alpha = 0.7f),
                    modifier = Modifier.align(Alignment.TopEnd).size(16.dp)
                )
            }
            if (!isKeyboardBoard && (button.loadBoard != null || isHomeLink)) {
                val destinationDescription = if (isHomeLink) {
                    stringResource(R.string.board_workspace_home)
                } else {
                    stringResource(
                        R.string.board_cell_opens_board,
                        button.loadBoard?.name.orEmpty()
                    )
                }
                Surface(
                    modifier = Modifier.align(Alignment.TopEnd).size(28.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    tonalElevation = 3.dp
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isHomeLink) {
                                Icons.Default.Home
                            } else {
                                Icons.AutoMirrored.Filled.ArrowForward
                            },
                            contentDescription = destinationDescription,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            if (isEditMode && !isMaskMode && configuredAlternates.isNotEmpty()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.align(Alignment.BottomEnd).size(22.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.TouchApp,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
            if (isGuidedHighlighted) {
                val pulseAlpha = if (animationsEnabled) {
                    val guidedPulse = rememberInfiniteTransition(label = "word-finder-guidance")
                    val animatedAlpha by guidedPulse.animateFloat(
                        initialValue = 0.65f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse,
                        ),
                        label = "word-finder-alpha",
                    )
                    animatedAlpha
                } else {
                    1f
                }
                val ringColor = if (settings.highContrastMode) highContrastContent else MaterialTheme.colorScheme.tertiary
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .testTag("word-finder-guided-button")
                        .alpha(pulseAlpha)
                        .border(5.dp, ringColor, buttonShape)
                        .padding(3.dp)
                        .border(2.dp, Color.White, buttonShape),
                ) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopStart).padding(2.dp).size(26.dp),
                        shape = CircleShape,
                        color = ringColor,
                        contentColor = if (settings.highContrastMode) highContrastContainer else MaterialTheme.colorScheme.onTertiary,
                        tonalElevation = 4.dp,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Explore,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
            if (isSelectionHighlighted) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .testTag("selection-highlight")
                        .padding(8.dp)
                ) {
                    Box(Modifier.matchParentSize().border(6.dp, Color.Black, buttonShape))
                    Box(Modifier.matchParentSize().padding(2.dp).border(2.dp, Color.White, buttonShape))
                }
            }
            if (accessHost?.state?.currentTargetId == accessTargetId &&
                settings.pointerEmphasisStyle != io.github.jdreioe.wingmate.domain.PointerEmphasisStyle.System
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .padding((6.dp / settings.pointerEmphasisScale.coerceIn(1f, 3f)))
                        .border(
                            (3.dp * settings.pointerEmphasisScale.coerceIn(1f, 3f)),
                            MaterialTheme.colorScheme.primary,
                            RoundedCornerShape(if (settings.pointerEmphasisStyle == io.github.jdreioe.wingmate.domain.PointerEmphasisStyle.Ring) 24.dp else 2.dp)
                        )
                )
            }
            }
        }
    }
}

@Composable
internal fun BoxWithConstraintsScope.RenderAbsoluteButtons(
    board: ObfBoard,
    imagesById: Map<String, ObfImage>,
    extractedImages: Map<String, ByteArray>,
    isEditMode: Boolean,
    isMaskMode: Boolean = false,
    onButtonClick: (ObfButton) -> Unit,
    homeBoardId: String?,
    boardSettings: ResolvedBoardSettings,
    showHiddenButtons: Boolean,
    predictionLabels: Map<String, String>,
    highlightedButtonId: String? = null,
    guidedButtonId: String? = null,
    guidedButtonDescription: String? = null,
    onButtonLongClick: ((ObfButton) -> Unit)? = null,
    onButtonAlternateAction: ((ObfButton, ButtonActionTrigger) -> Unit)? = null,
    availableBoards: List<ObfBoard> = emptyList(),
    isTouchExplorationEnabled: Boolean = false,
    settings: Settings,
    feedback: BoardFeedback,
) {
    val containerWidth = maxWidth
    val containerHeight = maxHeight
    board.buttons.forEach { button ->
        val left = (button.left ?: 0.0) * containerWidth.value
        val top = (button.top ?: 0.0) * containerHeight.value
        val w = (button.width ?: 0.1) * containerWidth.value
        val h = (button.height ?: 0.1) * containerHeight.value
        if (isBoardButtonVisible(button, isEditMode, showHiddenButtons)) {
            val image = button.imageId?.let { imagesById[it] }
            Box(
                modifier = Modifier
                    .offset(x = left.dp, y = top.dp)
                    .size(width = w.dp, height = h.dp)
            ) {
                ObfButtonContent(
                    settings = settings,
                    feedback = feedback,
                    button = button,
                    image = image,
                    extractedImageBytes = button.imageId?.let {
                        image?.path?.let { path -> extractedImages[path] }
                    },
                    onClick = { onButtonClick(button) },
                    onAlternateAction = onButtonAlternateAction?.let { cb -> { trigger -> cb(button, trigger) } },
                    onLongClick = onButtonLongClick?.let { cb -> ({ cb(button) }) },
                    isTouchExplorationEnabled = isTouchExplorationEnabled,
                    availableBoards = availableBoards,
                    isEditMode = isEditMode,
                    isMaskMode = isMaskMode,
                    isTemporarilyRevealed = button.hidden && !isEditMode && showHiddenButtons,
                    isHomeLink = button.isHomeNavigation(homeBoardId),
                    boardSettings = boardSettings,
                    labelOverride = predictionLabels[button.id],
                    isSelectionHighlighted = button.id == highlightedButtonId,
                    isGuidedHighlighted = button.id == guidedButtonId,
                    guidedDescription = guidedButtonDescription,
                )
            }
        }
    }
}

internal fun ObfButton.isHomeNavigation(homeBoardId: String?): Boolean =
    resolvedActions().any { it.trim().equals(":home", ignoreCase = true) } ||
        (homeBoardId != null && loadBoard?.id == homeBoardId)

private data class LocalBitmapDecodeState(
    val bitmap: ImageBitmap?,
    val finished: Boolean,
)

@Composable
internal fun BoardSymbolImage(
    bitmap: ImageBitmap?,
    model: String?,
    contentDescription: String?,
    modifier: Modifier,
    colorFilter: ColorFilter? = null,
) {
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            colorFilter = colorFilter,
            modifier = modifier
        )
    } else if (!model.isNullOrBlank()) {
        AsyncImage(
            model = model,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            colorFilter = colorFilter,
            modifier = modifier
        )
    } else {
        Spacer(modifier = modifier)
    }
}

@Composable
internal fun SymbolUnavailablePlaceholder(
    symbolSet: String?,
    modifier: Modifier,
    contentColor: Color
) {
    val message = if (symbolSet.isNullOrBlank()) {
        stringResource(R.string.board_symbol_unavailable)
    } else {
        stringResource(R.string.board_symbol_unavailable_set, symbolSet)
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(
            text = message,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** A word or short phrase, shown centred and large on a text-only Button: up to 3 words and 24 characters. */
internal fun isShortButtonLabel(label: String): Boolean {
    val text = label.trim()
    return text.length <= 24 && text.split(Regex("\\s+")).size <= 3
}

/**
 * The whole spoken text when [label] is a shortened cue for it ("Good evening, everyone…"), as
 * Speech Screens store long paragraphs; otherwise null and the label shows as it is.
 */
internal fun expandedButtonText(label: String?, vocalization: String?): String? {
    if (label == null || vocalization == null) return null
    val trimmedLabel = label.trim()
    val cue = when {
        trimmedLabel.endsWith("…") -> trimmedLabel.removeSuffix("…").trimEnd()
        trimmedLabel.endsWith("...") -> trimmedLabel.removeSuffix("...").trimEnd()
        else -> return null
    }
    val spoken = vocalization.replace(Regex("\\s+"), " ").trim()
    return spoken.takeIf { cue.isNotEmpty() && it.length > cue.length && it.startsWith(cue) }
}
