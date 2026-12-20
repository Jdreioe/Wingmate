package io.github.jdreioe.wingmate.domain.obf

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * OBF extension key storing per-Button alternate action slots (#115).
 *
 * Stored under `ext_*` so standard OBF/OBZ consumers ignore it safely while
 * Wingmate round-trips it across SQLite/SharedPreferences, iOS storage,
 * backups, and OBZ vocabulary packages.
 */
const val OBF_ALTERNATE_ACTIONS_EXTENSION = "ext_wingmate_alternate_actions"

/**
 * Input trigger that invokes an alternate action slot on a communication Button.
 *
 * Touch and mouse/trackpad multi-click equivalents share a single trigger so an
 * author configures intent once:
 * - [DoubleTap]: touch double-tap or mouse/trackpad double-click
 * - [TripleTap]: touch triple-tap or mouse/trackpad triple-click
 * - [Hold]: touch or pointer long-press (hold)
 * - [SecondaryClick]: mouse/trackpad right-click or keyboard context/menu key
 */
@Serializable
enum class ButtonActionTrigger(val wireValue: String) {
    @SerialName("double_tap")
    DoubleTap("double_tap"),

    @SerialName("triple_tap")
    TripleTap("triple_tap"),

    @SerialName("hold")
    Hold("hold"),

    @SerialName("secondary_click")
    SecondaryClick("secondary_click");

    companion object {
        fun fromWireValue(raw: String?): ButtonActionTrigger? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return when (normalized) {
                "double_tap", "double_click", "doubletap", "doubleclick" -> DoubleTap
                "triple_tap", "triple_click", "tripletap", "tripleclick" -> TripleTap
                "hold", "long_press", "longpress" -> Hold
                "secondary_click", "right_click", "secondaryclick", "rightclick" -> SecondaryClick
                else -> null
            }
        }
    }
}

/**
 * Explicit action slot on a communication Button: either [Primary] (existing OBF
 * button behavior) or an [Alternate] mapped to a [ButtonActionTrigger].
 */
sealed interface ButtonActionSlot {
    data object Primary : ButtonActionSlot
    data class Alternate(val trigger: ButtonActionTrigger) : ButtonActionSlot
}

/**
 * A single configured alternate action slot on an [ObfButton].
 *
 * Mirrors the primary OBF action model so authors can assign custom text/vocalization,
 * a linked Page (`load_board`), or one or more OBF commands (`action` / `actions`)
 * without altering the Button's primary action.
 */
@Serializable
data class AlternateButtonAction(
    val trigger: ButtonActionTrigger,
    val label: String? = null,
    val vocalization: String? = null,
    @SerialName("load_board")
    val loadBoard: ObfLoadBoard? = null,
    val action: String? = null,
    val actions: List<String> = emptyList(),
) {
    fun resolvedActions(): List<String> =
        if (actions.isNotEmpty()) actions else listOfNotNull(action?.takeIf { it.isNotBlank() })

    /** Whether this alternate slot performs a meaningful action. */
    val isConfigured: Boolean
        get() = resolvedActions().isNotEmpty() ||
            !loadBoard?.id.isNullOrBlank() ||
            !loadBoard?.path.isNullOrBlank() ||
            !loadBoard?.url.isNullOrBlank() ||
            !loadBoard?.name.isNullOrBlank() ||
            !vocalization.isNullOrBlank() ||
            !label.isNullOrBlank()

    /** Returns a trimmed, canonical copy, or `null` when nothing is configured. */
    fun normalized(): AlternateButtonAction? {
        val cleanLabel = label?.trim()?.ifBlank { null }
        val cleanVocalization = vocalization?.trim()?.ifBlank { null }
        val cleanLoadBoard = loadBoard?.let { link ->
            val id = link.id?.trim()?.ifBlank { null }
            val name = link.name?.trim()?.ifBlank { null }
            val path = link.path?.trim()?.ifBlank { null }
            val url = link.url?.trim()?.ifBlank { null }
            val dataUrl = link.dataUrl?.trim()?.ifBlank { null }
            if (id == null && name == null && path == null && url == null && dataUrl == null) {
                null
            } else {
                link.copy(id = id, name = name, path = path, url = url, dataUrl = dataUrl)
            }
        }
        val cleanActions = resolvedActions()
            .mapNotNull { raw ->
                if (raw.startsWith("+")) raw.takeIf { it.length > 1 }
                else raw.trim().takeIf { it.isNotEmpty() }
            }
            .distinct()
        val candidate = AlternateButtonAction(
            trigger = trigger,
            label = cleanLabel,
            vocalization = cleanVocalization,
            loadBoard = cleanLoadBoard,
            action = cleanActions.singleOrNull(),
            actions = if (cleanActions.size > 1) cleanActions else emptyList(),
        )
        return candidate.takeIf { it.isConfigured }
    }
}

private val alternateActionsJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

/**
 * Configured alternate actions on this Button, ordered canonically by [ButtonActionTrigger].
 * Malformed or unknown entries are skipped so forward-compatible OBF/OBZ files never crash.
 */
val ObfButton.alternateActions: List<AlternateButtonAction>
    get() {
        val element = extensions[OBF_ALTERNATE_ACTIONS_EXTENSION] ?: return emptyList()
        val array = element as? JsonArray ?: return emptyList()
        val byTrigger = LinkedHashMap<ButtonActionTrigger, AlternateButtonAction>()
        for (item in array) {
            val parsed = parseAlternateActionElement(item) ?: continue
            val normalized = parsed.normalized() ?: continue
            if (normalized.trigger !in byTrigger) {
                byTrigger[normalized.trigger] = normalized
            }
        }
        return ButtonActionTrigger.entries.mapNotNull { byTrigger[it] }
    }

fun ObfButton.alternateAction(trigger: ButtonActionTrigger): AlternateButtonAction? =
    alternateActions.firstOrNull { it.trigger == trigger }

fun ObfButton.hasAlternateActions(): Boolean = alternateActions.isNotEmpty()

fun ObfButton.configuredAlternateTriggers(): Set<ButtonActionTrigger> =
    alternateActions.mapTo(LinkedHashSet()) { it.trigger }

/**
 * Replaces this Button's alternate action slots without altering any primary field
 * (`label`, `vocalization`, `action`, `actions`, `loadBoard`, `soundId`, `imageId`, etc.).
 * Passing an empty list removes the extension key cleanly.
 */
fun ObfButton.withAlternateActions(alternates: List<AlternateButtonAction>): ObfButton {
    val byTrigger = LinkedHashMap<ButtonActionTrigger, AlternateButtonAction>()
    for (entry in alternates) {
        val normalized = entry.normalized()
        if (normalized != null) {
            byTrigger[normalized.trigger] = normalized
        } else {
            byTrigger.remove(entry.trigger)
        }
    }
    val ordered = ButtonActionTrigger.entries.mapNotNull { byTrigger[it] }
    return if (ordered.isEmpty()) {
        copy(extensions = extensions - OBF_ALTERNATE_ACTIONS_EXTENSION)
    } else {
        val encoded = JsonArray(
            ordered.map { alternateActionsJson.encodeToJsonElement(AlternateButtonAction.serializer(), it) }
        )
        copy(extensions = extensions + (OBF_ALTERNATE_ACTIONS_EXTENSION to encoded))
    }
}

/** Assigns or replaces one alternate action slot without modifying the primary action or other slots. */
fun ObfButton.withAlternateAction(alternate: AlternateButtonAction): ObfButton {
    val normalized = alternate.normalized()
    return if (normalized == null) {
        withoutAlternateAction(alternate.trigger)
    } else {
        withAlternateActions(alternateActions.filterNot { it.trigger == normalized.trigger } + normalized)
    }
}

/** Removes one alternate action slot without modifying the primary action or other slots. */
fun ObfButton.withoutAlternateAction(trigger: ButtonActionTrigger): ObfButton =
    withAlternateActions(alternateActions.filterNot { it.trigger == trigger })

/**
 * Removes or clears any alternate action page links pointing to [removedBoardId].
 * If an alternate slot only linked to that page, the slot is removed; if it also has
 * text or OBF commands, only `loadBoard` is cleared.
 */
fun ObfButton.withoutAlternateLinksTo(removedBoardId: String): ObfButton {
    val current = alternateActions
    if (current.none { it.loadBoard?.id == removedBoardId }) return this
    val updated = current.mapNotNull { alt ->
        if (alt.loadBoard?.id == removedBoardId) alt.copy(loadBoard = null).normalized()
        else alt
    }
    return withAlternateActions(updated)
}

/**
 * Remaps alternate action page links using [idMap] (used when duplicating a Screen).
 */
fun ObfButton.remapAlternateBoardLinks(idMap: Map<String, String>): ObfButton {
    val current = alternateActions
    if (current.none { it.loadBoard?.id in idMap }) return this
    val updated = current.map { alt ->
        val link = alt.loadBoard
        val mappedId = link?.id?.let(idMap::get)
        if (link != null && mappedId != null) {
            alt.copy(loadBoard = link.copy(id = mappedId))
        } else {
            alt
        }
    }
    return withAlternateActions(updated)
}

/**
 * Projects this Button for executing [slot]: returns `this` for [ButtonActionSlot.Primary],
 * or a synthetic [ObfButton] carrying the alternate slot's actions/link/text while keeping
 * this Button's identity, language, and math-mode metadata (and clearing primary `soundId`).
 */
fun ObfButton.asEffectiveButtonForSlot(slot: ButtonActionSlot): ObfButton? = when (slot) {
    ButtonActionSlot.Primary -> this
    is ButtonActionSlot.Alternate -> {
        val alt = alternateAction(slot.trigger) ?: return null
        val displayText = alt.label ?: alt.vocalization
        val spokenText = alt.vocalization ?: alt.label
        copy(
            label = displayText,
            vocalization = spokenText,
            soundId = null,
            loadBoard = alt.loadBoard,
            action = alt.action,
            actions = alt.actions,
        )
    }
}

private fun parseAlternateActionElement(element: JsonElement): AlternateButtonAction? {
    val obj = element as? JsonObject ?: return null
    val rawTrigger = (obj["trigger"] as? JsonPrimitive)?.contentOrNull ?: return null
    val trigger = ButtonActionTrigger.fromWireValue(rawTrigger) ?: return null
    val label = (obj["label"] as? JsonPrimitive)?.contentOrNull
    val vocalization = (obj["vocalization"] as? JsonPrimitive)?.contentOrNull
    val action = (obj["action"] as? JsonPrimitive)?.contentOrNull
    val actions = runCatching {
        obj["actions"]?.jsonArray?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    }.getOrDefault(emptyList())
    val loadBoard = obj["load_board"]?.let { loadEl ->
        runCatching {
            alternateActionsJson.decodeFromJsonElement(ObfLoadBoard.serializer(), loadEl.jsonObject)
        }.getOrNull()
    }
    return AlternateButtonAction(
        trigger = trigger,
        label = label,
        vocalization = vocalization,
        loadBoard = loadBoard,
        action = action,
        actions = actions,
    )
}
