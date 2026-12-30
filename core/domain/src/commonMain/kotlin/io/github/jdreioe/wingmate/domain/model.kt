package io.github.jdreioe.wingmate.domain

import io.github.jdreioe.wingmate.domain.obf.BoardActivationBehavior
import io.github.jdreioe.wingmate.domain.obf.BoardReturnBehavior
import io.github.jdreioe.wingmate.domain.obf.SyncConnection
import kotlin.jvm.JvmInline
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

/**
 * How selections speak while the user composes, applied as a global access
 * preference across every native client. Prepared speech Screens override it
 * locally to deliver whole paragraphs directly.
 *
 * - [Immediate]: each applicable selection (phrase, board button, recording)
 *   speaks as it is selected.
 * - [SentenceOnly]: composition is silent; speech happens only when the
 *   constructed sentence is explicitly activated (the [`:speak` action] or the
 *   sentence-bar speak button). Helpers such as auditory fishing, button
 *   previews, and scanning prompts are documented exceptions and still speak.
 */
@Serializable
enum class SpeechPolicy {
    @SerialName("immediate")
    Immediate,

    @SerialName("sentence_only")
    SentenceOnly
}

@Serializable
data class Phrase(
    val id: String,
    val text: String,                   // Display label (maps to OBF label)
    val name: String? = null,           // Vocalization - what to speak if different from text (maps to OBF vocalization)
    val backgroundColor: String? = null, // Background and border color
    val imageUrl: String? = null,       // Image URL for visual display
    val parentId: String? = null,       // Parent category ID
    val linkedBoardId: String? = null,  // Link to another board (implements category/folder functionality)
    val createdAt: Long,
    // Optional local recording path for this phrase (platform-specific file path)
    val recordingPath: String? = null,
    // Layout preference: if true, this item (even if it is a folder) appears in the grid.
    // If null, defaults to true for items (linkedBoardId == null) and false for folders (linkedBoardId != null).
    val isGridItem: Boolean? = null,
    val isHidden: Boolean = false
)

/**
 * Typed folder-Phrase: a Phrase that acts as a Category (folder). Categories are
 * persisted in the phrase repository this way rather than as separate CategoryItems.
 * A Phrase is a folder iff `isGridItem == false` or (`isGridItem == null` and `linkedBoardId != null`).
 */
@JvmInline
value class FolderPhrase(val phrase: Phrase) {
    val id: String get() = phrase.id
    val name: String? get() = phrase.text
}

fun Phrase.isFolderPhrase(): Boolean =
    isGridItem == false || (isGridItem == null && linkedBoardId != null)

fun Phrase.isGridPhrase(): Boolean =
    isGridItem == true || (isGridItem == null && linkedBoardId == null)

fun Phrase.toFolderPhrase(): FolderPhrase? =
    if (isFolderPhrase()) FolderPhrase(this) else null

fun FolderPhrase.toCategoryItem(): CategoryItem =
    CategoryItem(id = phrase.id, name = phrase.text)

/**
 * UI view of a folder-Phrase, and the entry type of the `categories` list in older
 * backups. Categories are no longer persisted as CategoryItem; screens could use
 * FolderPhrase directly, but the type must stay to read those backups.
 */
@Serializable
data class CategoryItem(
    val id: String,
    val name: String? = null,
    val isFolder: Boolean = false,
    // selected language for this category (one of the supported languages for the selected voice)
    val selectedLanguage: String? = null
)

@Serializable
enum class StartupMode {
    Keyboard,
    Screens
}

@Serializable
enum class TtsEngine {
    // Profiles from the Android Piper build must still open on builds without that engine.
    @OptIn(ExperimentalSerializationApi::class)
    @JsonNames("PIPER")
    SYSTEM,
    AZURE_USER_RESOURCE,
    AZURE_MANAGED,
    GOOGLE_CLOUD,
    ELEVENLABS,
}

@Serializable
enum class PointerEmphasisStyle {
    System,
    Ring,
    Outline
}

@Serializable
enum class WordTypeColorScheme {
    None,
    Fitzgerald
}

const val DEFAULT_DWELL_REARM_DELAY_MILLIS: Long = 120L

@Serializable
data class Settings(
    val language: String = "en-US",
    val voice: String = "default",
    val speechRate: Float = 1.0f,
    // The primary locale is used by default. An empty secondary locale means it is disabled.
    val primaryLanguage: String = "en-US",
    val secondaryLanguage: String = "",
    // The user's name, used when Wingmate introduces them in a phone call. Blank: "me".
    val userName: String = "",
    // TTS engine selection
    val ttsEngine: TtsEngine = TtsEngine.SYSTEM,
    // Device voice that speaks when a cloud voice fails, by language code ("da"). A missing language,
    // or a voice this device does not have, uses the device's default. iOS keeps its own list.
    val backupVoices: Map<String, String> = emptyMap(),
    // UI scaling settings (multipliers)
    val fontSizeScale: Float = 1.0f,
    val playbackIconScale: Float = 1.0f,
    val categoryChipScale: Float = 1.0f,
    val buttonScale: Float = 1.0f,
    val inputFieldScale: Float = 1.0f,
    // Theme settings (for hot theme switching)
    val forceDarkTheme: Boolean? = null, // null = follow system, true = dark, false = light
    val primaryColor: String? = null, // hex color for custom primary color
    val useCustomColors: Boolean = false, // enable custom color theming
    // Welcome flow completion
    val welcomeFlowCompleted: Boolean = false,
    // Set when this install begins first-run setup, so an unfinished setup is resumed
    // instead of being mistaken for an install from before welcomeFlowCompleted existed.
    val welcomeFlowStarted: Boolean = false,
    // Screen shown after launch once onboarding has been completed.
    val startupMode: StartupMode = StartupMode.Keyboard,
    // Optional screen set opened directly when startupMode is Screens.
    val startupBoardSetId: String? = null,
    // Optional product analytics (Aptabase on Android). Default is opt-out.
    val featureUsageReportingEnabled: Boolean = false,
    // Accessibility settings (OpenAAC)
    val showLabels: Boolean = true,
    val showSymbols: Boolean = true,
    val labelAtTop: Boolean = false,
    // Global defaults inherited by Screens and then Pages.
    val boardShowMessageBar: Boolean = true,
    // Show the speak control in the Screens message bar (unless the page has its own speak button).
    val boardShowSpeakButton: Boolean = true,
    val boardMessageBarEditable: Boolean = true,
    val boardActivationBehavior: BoardActivationBehavior = BoardActivationBehavior.SpeakAndAdd,
    val boardReturnBehavior: BoardReturnBehavior = BoardReturnBehavior.Stay,
    val holdToSelectMillis: Long = 0,
    // #110: communication targets act on first touch instead of on release. Hold-to-select
    // takes precedence; button grids stop scrolling so a touch is never a scroll.
    val selectOnTouchDown: Boolean = false,
    // #405: slide across Buttons to highlight (and preview when auditory fishing is on),
    // activate on finger lift over a Button, or lift outside to cancel safely.
    // Hold-to-select and selectOnTouchDown take precedence.
    val selectOnTouchExit: Boolean = false,
    // #121: swipe sideways to the neighbouring Page in Screen order. Off by default, since a
    // stray slide would otherwise move the whole interface.
    val swipeBetweenPages: Boolean = false,
    val gridColumns: Int = 3,
    val highContrastMode: Boolean = false,
    val smartGrammarEnabled: Boolean = false,
    // How the Communicator wants certain Messages said. Offered while Smart Grammar is on.
    val personalWordings: List<PersonalWording> = emptyList(),
    // Automatically color vocabulary buttons by grammatical word type. Explicit
    // author colors always take precedence.
    val wordTypeColorScheme: WordTypeColorScheme = WordTypeColorScheme.None,
    val dwellToSelectMillis: Long = 0,
    // Tremor filter: after the pointer moves to a different target, the dwell timer
    // only starts counting once this many ms have passed. Filters accidental dwell
    // triggers on neighbors while moving between targets (CP tremor). 0 disables.
    val dwellRearmDelayMillis: Long = DEFAULT_DWELL_REARM_DELAY_MILLIS,
    // Interaction shortcuts use portable tokens such as "Space", "Enter", or "F8".
    // Empty disables the shortcut so ordinary typing is never intercepted by default.
    val selectKeyBinding: String = "",
    val restModeKeyBinding: String = "",
    val pointerEmphasisStyle: PointerEmphasisStyle = PointerEmphasisStyle.System,
    val pointerEmphasisScale: Float = 1.5f,
    val selectionSoundEnabled: Boolean = false,
    val auditoryFishingEnabled: Boolean = false,
    // #406: when enabled and headphones/earpiece + speaker are available, route
    // auditory fishing previews privately to headphones/earpiece while keeping
    // primary spoken Messages on the speaker.
    val routeAuditoryPreviewToHeadphones: Boolean = false,
    // Where Messages are spoken: a [SpeechOutputSelection] constant or a platform device key.
    // A device that is not connected falls back to the system's own output.
    val speechOutput: String = SpeechOutputSelection.AUTOMATIC,
    // #119: immediate speech on each selection versus keeping composition silent
    // until the constructed sentence is activated.
    val speechPolicy: SpeechPolicy = SpeechPolicy.Immediate,
    // #118: ignore repeated activations of the same target inside this window (ms). 0 disables.
    val selectionDebounceMillis: Long = 0,
    // #120: show a time-bounded visual highlight on the last selected target (ms). 0 disables.
    val selectionHighlightMillis: Long = 0,
    val usageLoggingEnabled: Boolean = false,
    // Stats: records how each Message ended, on this device only. Text can be left out.
    // Belongs to the device, so restoring a Backup never turns it on.
    val messageStatsEnabled: Boolean = false,
    val messageStatsIncludeText: Boolean = true,
    // Controls whether cached speech history is exposed in the UI. Recording and
    // local cache reuse continue when this is false.
    val historyVisible: Boolean = true,
    // Experiment (#213): a Typing Screen Page of Messages likely to follow the last
    // one, derived from History in memory. Shown only while History is visible.
    val likelyNextPageEnabled: Boolean = false,
    // Parental controls: whether pictures can be searched for in the online symbol libraries,
    // and whether the results include drawings of nudity and sex.
    val symbolSearchEnabled: Boolean = true,
    val showSensitiveSymbols: Boolean = false,
    // Switch-scanning configuration used by the native iOS accessibility UI.
    val scanningEnabled: Boolean = false,
    val scanPlaybackAreaEnabled: Boolean = true,
    val scanInputFieldEnabled: Boolean = true,
    val scanPhraseGridEnabled: Boolean = true,
    val scanCategoryItemsEnabled: Boolean = true,
    val scanTopBarEnabled: Boolean = true,
    val scanPhraseGridOrder: String = "row-major",
    val scanDwellTimeSeconds: Float = 1.0f,
    val scanAutoAdvanceSeconds: Float = 1.2f,
    // Persistent Sync connections managed in Settings → Sync (credentials stay in platform keystore/keychain).
    val syncConnections: List<SyncConnection> = emptyList(),
    // When enabled, applies OLED-black surfaces, reduced animations/cursor blink, and paused
    // background sync/preloading while system Power Saving / Low Power Mode is active.
    val powerSavingOptimizationsEnabled: Boolean = true,
)

