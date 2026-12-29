package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.domain.Message
import io.github.jdreioe.wingmate.domain.Phrase
import io.github.jdreioe.wingmate.domain.PronunciationEntry
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.domain.obf.ObfButtonActionEffect
import io.github.jdreioe.wingmate.domain.obf.parseObfButtonAction
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class LinuxErrorBody(
    val kind: String,
    val message: String,
    val retryable: Boolean = false,
)

@Serializable
data class LinuxSessionDto(
    val activeMessage: Message,
    val activeText: String,
    val heldMessage: Message?,
    val heldText: String,
    val playback: String,
    val notice: String?,
    val isSaving: Boolean,
    val isLoaded: Boolean,
)

/** Usage record state for Settings. [eventCount] is null when the record exists but cannot be read. */
@Serializable
data class LinuxUsageLogDto(
    val enabled: Boolean,
    val eventCount: Int?,
    val folder: String,
    val writeFailed: Boolean,
)

@Serializable
data class LinuxCategoryDto(
    val id: String,
    val name: String,
    val phraseCount: Int,
)

@Serializable
data class LinuxTypingStateDto(
    val phrases: List<Phrase>,
    val categories: List<LinuxCategoryDto>,
    val history: List<Phrase>,
    val likelyNext: List<Phrase>,
    val gridColumns: Int,
    val phraseColumns: Int,
    val activationBehavior: String,
    val actions: List<LinuxTypingActionDto> = emptyList(),
)

@Serializable
data class LinuxPredictionDto(
    val loading: Boolean,
    val words: List<String>,
    val letters: List<String>,
)

@Serializable
data class LinuxBoardCellDto(
    val row: Int,
    val col: Int,
    val buttonId: String,
    val label: String?,
    val vocalization: String?,
    val backgroundColor: String?,
    val resolvedBackgroundColor: String?,
    val wordType: String?,
    val borderColor: String?,
    val linkedBoardId: String?,
    val imageId: String?,
    val imageUrl: String?,
    val hidden: Boolean,
    val actions: List<String>,
    val effects: List<JsonObject>,
    val predictionIndex: Int,
    /** [actions] in order, classified by the shared OBF action parser for the Button inspector. */
    val actionDetails: List<LinuxButtonActionDto> = emptyList(),
    val soundPath: String? = null,
    val shape: String = "rounded",
    val language: String? = null,
    val mathMode: Boolean = false,
)

/**
 * How the shared OBF action parser reads one raw Button action. The inspector edits only the kinds the
 * mobile editor offers; every other kind, including [Unsupported], is shown read-only and saved verbatim.
 */
@Serializable
enum class LinuxButtonActionKind {
    Insert, Space, Backspace, Clear, Speak, Home, Prediction,
    Wrap, NativeKeyboard, Pause, Resume, Stop, SecondaryLanguage, HoldMessage,
    Unsupported,
}

/** One raw Button action string (whitespace intact) with its shared-parser [kind]. */
@Serializable
data class LinuxButtonActionDto(val raw: String, val kind: LinuxButtonActionKind)

internal fun describeButtonAction(raw: String): LinuxButtonActionDto {
    val kind = when (parseObfButtonAction(raw)) {
        is ObfButtonActionEffect.AppendText ->
            if (raw.startsWith("+")) LinuxButtonActionKind.Insert else LinuxButtonActionKind.Space
        is ObfButtonActionEffect.WrapSelection -> LinuxButtonActionKind.Wrap
        ObfButtonActionEffect.Backspace -> LinuxButtonActionKind.Backspace
        ObfButtonActionEffect.Clear -> LinuxButtonActionKind.Clear
        ObfButtonActionEffect.Speak -> LinuxButtonActionKind.Speak
        ObfButtonActionEffect.Home -> LinuxButtonActionKind.Home
        ObfButtonActionEffect.NativeKeyboard -> LinuxButtonActionKind.NativeKeyboard
        ObfButtonActionEffect.Predictions -> LinuxButtonActionKind.Prediction
        ObfButtonActionEffect.Pause -> LinuxButtonActionKind.Pause
        ObfButtonActionEffect.Resume -> LinuxButtonActionKind.Resume
        ObfButtonActionEffect.Stop -> LinuxButtonActionKind.Stop
        ObfButtonActionEffect.ToggleSecondaryLanguage -> LinuxButtonActionKind.SecondaryLanguage
        ObfButtonActionEffect.SwapHeldMessage -> LinuxButtonActionKind.HoldMessage
        is ObfButtonActionEffect.Unsupported -> LinuxButtonActionKind.Unsupported
    }
    return LinuxButtonActionDto(raw, kind)
}

@Serializable
data class LinuxBoardFieldDto(
    val row: Int,
    val column: Int,
    val rowSpan: Int,
    val columnSpan: Int,
    val buttonId: String? = null,
)

@Serializable
data class LinuxResolvedBoardSettingsDto(
    val showLabels: Boolean,
    val showSymbols: Boolean,
    val labelAtTop: Boolean,
    val showMessageBar: Boolean,
    val showSpeakButton: Boolean,
    val messageBarEditable: Boolean,
    val activationBehavior: String,
    val returnBehavior: String,
    val speechPolicy: String? = null,
    val messageBarActions: List<String> = emptyList(),
    val cellGapDp: Int? = null,
    val outerMarginDp: Int? = null,
)

/**
 * The Screen or Page choices the Qt settings editor owns. Booleans are `inherit`, `on` or `off`;
 * activation and return use the shared `BoardsFacade` names, or `inherit`. Keyguard spacing is a
 * size in dp (Qt logical pixels), where null inherits and 0 is an explicit choice.
 */
@Serializable
data class LinuxBoardSettingsChoicesDto(
    val cacheSpeech: String = "inherit",
    val showLabels: String = "inherit",
    val showSymbols: String = "inherit",
    val labelAtTop: String = "inherit",
    val showMessageBar: String = "inherit",
    val messageBarEditable: String = "inherit",
    val activationBehavior: String = "inherit",
    val returnBehavior: String = "inherit",
    val cellGapDp: Int? = null,
    val outerMarginDp: Int? = null,
)

/**
 * One inheritance level opened for editing. [inherited] is what `inherit` resolves to at this
 * level: app settings for a Screen, the Screen's effective settings for a Page. Its keyguard
 * spacing is never null: without a Screen value it is the Qt default.
 */
@Serializable
data class LinuxBoardSettingsEditorDto(
    val forPage: Boolean,
    val boardSetId: String,
    val boardId: String,
    val screenName: String,
    val pageName: String,
    val isLocked: Boolean,
    val choices: LinuxBoardSettingsChoicesDto,
    val inherited: LinuxResolvedBoardSettingsDto,
    val inheritedCacheSpeech: Boolean,
    /** The Page's saved background. Only set when [forPage]; a Screen has no background of its own. */
    val background: LinuxPageBackgroundDto? = null,
    val maxCellGapDp: Int,
    val maxOuterMarginDp: Int,
)

/**
 * A Page's background as Qt draws it. [imageUrl] is a local `file://` or `data:` URL, or null when
 * the Page has no image. [fit] is a `PageBackgroundFit` name.
 */
@Serializable
data class LinuxPageBackgroundDto(
    val color: String? = null,
    val imageUrl: String? = null,
    val fit: String = "Fill",
)

/**
 * Where a Page's grid sits in a viewport, in Qt logical pixels. Button `(row, column)` with spans
 * starts at `outerMargin + column * (cellWidth + columnGap)` and covers whole cells plus the gaps
 * between them, so drawing, focus and pointer hit testing all share these numbers.
 */
@Serializable
data class LinuxGridLayoutDto(
    val outerMargin: Double,
    val columnGap: Double,
    val rowGap: Double,
    val cellWidth: Double,
    val cellHeight: Double,
)

@Serializable
data class LinuxBoardSnapshotDto(
    val board: ObfBoard,
    val settings: LinuxResolvedBoardSettingsDto,
    val cells: List<LinuxBoardCellDto>,
    val fieldItems: List<LinuxBoardFieldDto>,
    val rows: Int,
    val columns: Int,
    val background: LinuxPageBackgroundDto,
)

@Serializable
data class LinuxWordFinderStepDto(
    val boardId: String,
    val boardName: String,
    val buttonId: String,
    val buttonLabel: String,
    val targetBoardId: String? = null,
    val isHidden: Boolean = false,
)

@Serializable
data class LinuxWordFinderMatchDto(
    val targetBoardId: String,
    val targetBoardName: String,
    val buttonId: String,
    val label: String,
    val vocalization: String? = null,
    val isHidden: Boolean = false,
    val startsFromRoot: Boolean = false,
    val formattedPath: String,
    val steps: List<LinuxWordFinderStepDto>,
)

/** Backup voice for one language. An empty [selected] means the system default for that language. */
@Serializable
data class LinuxBackupVoiceChoiceDto(
    val language: String,
    val selected: String,
    val voices: List<Voice>,
)

@Serializable
data class LinuxSpeechConfigsDto(
    val azureEndpoint: String,
    val azureConfigured: Boolean,
    val googleConfigured: Boolean,
    val elevenLabsConfigured: Boolean,
    val activeEngine: String,
)

@Serializable
data class LinuxElevenLabsUsageDto(
    val creditsUsed: Long,
    val includedCredits: Long,
    val creditsRemaining: Long,
    val estimatedSpeechMinutesRemaining: Double,
    val resetAtEpochSeconds: Long?,
)

@Serializable
data class LinuxVoicePreviewDto(
    val previewId: String,
    val audioPath: String,
)

@Serializable
data class LinuxSymbolDto(
    val id: String,
    val name: String,
    val imageUrl: String?,
    val source: String,
)

@Serializable
data class LinuxEditingAccessDto(
    val enabled: Boolean,
    val unlocked: Boolean,
    val supported: Boolean,
    val failedAttempts: Int,
    val retryNotBeforeMillis: Long,
    val unlockedExpiresAtMillis: Long = 0L,
)

@Serializable
data class LinuxStarterCatalogItemDto(
    val cells: Int,
    val languageCode: String,
    val title: String,
    val subtitle: String,
)

@Serializable
data class LinuxStarterPreviewDto(
    val boardName: String,
    val pageCount: Int,
    val wordCount: Int,
    val rows: Int,
    val columns: Int,
    val cells: List<LinuxBoardCellDto>,
    val fieldItems: List<LinuxBoardFieldDto>,
)

@Serializable
data class LinuxSpeechImportPageDto(
    val title: String,
    val paragraphs: List<String>,
)

@Serializable
data class LinuxAccessStateDto(
    val isPaused: Boolean,
    val currentTargetId: String?,
    val dwellProgress: Float,
    val activatedTargetId: String? = null,
)

@Serializable
data class LinuxKRunnerMatchDto(
    val id: String,
    val text: String,
    val subtext: String,
    val icon: String,
    val category: String,
    val relevance: Double,
    val actionKind: String, // "speak", "phrase", "history", "screen_word", "open_screen", "toggle_call_audio", "open_partner"
    val payload: String,
    val extraText: String = "",
)

@Serializable
data class LinuxScreenSummaryDto(
    val boardSet: ObfBoardSet,
    val syncConflict: Boolean,
    val pageCount: Int,
    val pages: List<LinuxPageSummaryDto>,
    /** The starting Page was generated from a speech, so the library offers Edit Speech. */
    val isSpeech: Boolean,
)

@Serializable
data class LinuxPageSummaryDto(
    val id: String,
    val name: String,
    val rows: Int,
    val columns: Int,
    val isRoot: Boolean,
)

@Serializable
data class LinuxPrintedCellDto(
    val row: Int,
    val column: Int,
    val rowSpan: Int,
    val columnSpan: Int,
    val label: String,
    val backgroundColor: String?,
    val borderColor: String?,
    val isLink: Boolean,
    val imageUrl: String? = null,
)

@Serializable
data class LinuxPrintedPageDto(
    val boardId: String,
    val title: String,
    val rows: Int,
    val columns: Int,
    val cells: List<LinuxPrintedCellDto>,
)

@Serializable
data class LinuxBootstrapDto(
    val session: LinuxSessionDto,
    val settings: Settings,
    val typing: LinuxTypingStateDto,
    val screens: List<LinuxScreenSummaryDto>,
    val voices: List<Voice>,
    val selectedVoice: Voice?,
    val speechConfigs: LinuxSpeechConfigsDto,
    val pronunciations: List<PronunciationEntry>,
    val editingAccess: LinuxEditingAccessDto,
    val recentFiles: List<String>,
    val krunnerIncludeHistory: Boolean = false,
    val hideToTrayOnClose: Boolean = false,
    val auditoryScanningEnabled: Boolean = false,
    val dbusExternalControlEnabled: Boolean = true,
    val stateCorruptBackupPath: String? = null,
    val secretsCorruptBackupPath: String? = null,
)

/**
 * A Screen's Message bar actions as the Qt editor sees them. [actions] is `null` while the
 * Screen uses its defaults and empty when a Supporter chose no controls. [defaultActions] is
 * what the defaults resolve to. Pages in [pagesWithOwnActions] keep their own imported list.
 */
@Serializable
data class LinuxMessageBarActionsEditorDto(
    val boardSetId: String,
    val screenName: String,
    val isLocked: Boolean,
    val actions: List<String>?,
    val defaultActions: List<String>,
    val pagesWithOwnActions: List<String>,
)
