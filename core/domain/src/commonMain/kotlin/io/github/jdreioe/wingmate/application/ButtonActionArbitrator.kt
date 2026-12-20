package io.github.jdreioe.wingmate.application

import io.github.jdreioe.wingmate.domain.obf.ButtonActionSlot
import io.github.jdreioe.wingmate.domain.obf.ButtonActionTrigger

/** Default window (ms) to distinguish single, double, and triple taps when configured. */
const val DEFAULT_MULTI_TAP_WINDOW_MILLIS: Long = 300L

/** Default hold duration (ms) for an alternate Hold gesture when direct touch hold is active. */
const val DEFAULT_ALTERNATE_HOLD_MILLIS: Long = 500L

/**
 * Effective gesture-recognition policy for a communication Button in the current mode (#115).
 *
 * Shared across Android and iOS so conflict resolution with Edit mode, hold-to-select,
 * select-on-touch-down, Touch Exit, screen-reader touch exploration, dwell, and switch access
 * behaves identically on every client.
 */
data class ButtonGesturePolicy(
    /** Triggers active for direct touch/pointer recognition right now. */
    val directTriggers: Set<ButtonActionTrigger>,
    /** Configured triggers suppressed in the current mode; reachable via [accessibilityActionTriggers]. */
    val suppressedTriggers: Set<ButtonActionTrigger>,
    /** Configured alternate triggers exposed as equivalent custom accessibility actions in Run mode. */
    val accessibilityActionTriggers: List<ButtonActionTrigger>,
    /** Whether single taps must wait for [DEFAULT_MULTI_TAP_WINDOW_MILLIS] before dispatching Primary. */
    val needsMultiTapDelay: Boolean,
    /** Maximum taps recognized before immediate dispatch (`1` = zero delay, `2` = double-tap, `3` = triple-tap). */
    val maxDirectTapCount: Int,
    /** Whether a direct touch/pointer hold should trigger [ButtonActionTrigger.Hold]. */
    val recognizesDirectHold: Boolean,
    /** Whether secondary click (right-click / context key) should trigger [ButtonActionTrigger.SecondaryClick]. */
    val recognizesSecondaryClick: Boolean,
)

/**
 * Resolves which alternate triggers may fire directly versus via accessibility fallbacks.
 *
 * Precedence rules:
 * 1. **Unconfigured Buttons** (`configuredTriggers.isEmpty()`): zero multi-tap delay, zero overhead.
 * 2. **Edit mode**: all run-mode alternate triggers and alternate accessibility actions are disabled so
 *    selection, drag-to-move, resize, and edit context menus are never hijacked.
 * 3. **Hold-to-select, Select-on-touch-down, Touch Exit, or Touch Exploration (TalkBack / VoiceOver)**:
 *    direct touch multi-tap and touch hold are suppressed so primary activation keeps its exact
 *    timing and semantics. Every configured alternate remains reachable via custom accessibility actions.
 * 4. **Secondary click (right-click)**: does not conflict with primary touch modes, so it stays active
 *    whenever [hasSecondaryPointerInput] is true; on touch-only platforms it moves to [suppressedTriggers]
 *    and stays reachable through custom accessibility actions.
 */
fun resolveButtonGesturePolicy(
    configuredTriggers: Set<ButtonActionTrigger>,
    isEditMode: Boolean,
    holdToSelectMillis: Long,
    selectOnTouchDown: Boolean,
    touchExitActive: Boolean,
    isTouchExplorationEnabled: Boolean = false,
    hasSecondaryPointerInput: Boolean = true,
): ButtonGesturePolicy {
    if (isEditMode || configuredTriggers.isEmpty()) {
        return ButtonGesturePolicy(
            directTriggers = emptySet(),
            suppressedTriggers = if (isEditMode) configuredTriggers else emptySet(),
            accessibilityActionTriggers = emptyList(),
            needsMultiTapDelay = false,
            maxDirectTapCount = 1,
            recognizesDirectHold = false,
            recognizesSecondaryClick = false,
        )
    }

    val accessibilityTriggers = ButtonActionTrigger.entries.filter { it in configuredTriggers }
    val suppressTouchAlternates = holdToSelectMillis > 0L ||
        selectOnTouchDown ||
        touchExitActive ||
        isTouchExplorationEnabled

    val direct = LinkedHashSet<ButtonActionTrigger>()
    if (!suppressTouchAlternates) {
        if (ButtonActionTrigger.DoubleTap in configuredTriggers) direct += ButtonActionTrigger.DoubleTap
        if (ButtonActionTrigger.TripleTap in configuredTriggers) direct += ButtonActionTrigger.TripleTap
        if (ButtonActionTrigger.Hold in configuredTriggers) direct += ButtonActionTrigger.Hold
    }
    if (hasSecondaryPointerInput && ButtonActionTrigger.SecondaryClick in configuredTriggers) {
        direct += ButtonActionTrigger.SecondaryClick
    }

    val suppressed = configuredTriggers - direct
    val maxTaps = when {
        ButtonActionTrigger.TripleTap in direct -> 3
        ButtonActionTrigger.DoubleTap in direct -> 2
        else -> 1
    }

    return ButtonGesturePolicy(
        directTriggers = direct,
        suppressedTriggers = suppressed,
        accessibilityActionTriggers = accessibilityTriggers,
        needsMultiTapDelay = maxTaps > 1,
        maxDirectTapCount = maxTaps,
        recognizesDirectHold = ButtonActionTrigger.Hold in direct,
        recognizesSecondaryClick = ButtonActionTrigger.SecondaryClick in direct,
    )
}

/** Swift-friendly wrapper accepting trigger wire values (`"double_tap"`, `"triple_tap"`, `"hold"`, `"secondary_click"`). */
fun resolveButtonGesturePolicyForWireTriggers(
    configuredWireTriggers: List<String>,
    isEditMode: Boolean,
    holdToSelectMillis: Long,
    selectOnTouchDown: Boolean,
    touchExitActive: Boolean,
    isTouchExplorationEnabled: Boolean = false,
    hasSecondaryPointerInput: Boolean = true,
): ButtonGesturePolicy {
    val triggers = configuredWireTriggers.mapNotNullTo(LinkedHashSet(), ButtonActionTrigger::fromWireValue)
    return resolveButtonGesturePolicy(
        configuredTriggers = triggers,
        isEditMode = isEditMode,
        holdToSelectMillis = holdToSelectMillis,
        selectOnTouchDown = selectOnTouchDown,
        touchExitActive = touchExitActive,
        isTouchExplorationEnabled = isTouchExplorationEnabled,
        hasSecondaryPointerInput = hasSecondaryPointerInput,
    )
}

/** Outcome of feeding one gesture event into [ButtonGestureArbitrator]. */
sealed interface ButtonGestureDecision {
    /** Dispatch exactly this slot now. */
    data class Dispatch(val slot: ButtonActionSlot) : ButtonGestureDecision

    /** Wait up to [delayMillis] for a subsequent tap before calling [ButtonGestureArbitrator.onMultiTapTimeout]. */
    data class WaitForMultiTap(val pendingTapCount: Int, val delayMillis: Long) : ButtonGestureDecision

    /** No dispatch. */
    data object None : ButtonGestureDecision
}

/**
 * Deterministic single-dispatch state machine for a Button's primary and alternate gestures.
 *
 * Callers supply monotonic timestamps ([nowMillis]) so timing is 100% deterministic in tests.
 * Guarantees:
 * - Unconfigured Buttons (and Hold/SecondaryClick-only Buttons) dispatch Primary with zero delay.
 * - A completed hold never fires Primary on finger release.
 * - Multi-tap sequences fire exactly one slot (immediately on reaching `maxDirectTapCount`, or on timeout).
 * - A hold or secondary click cancels any pending tap sequence so two actions never fire from one gesture.
 */
class ButtonGestureArbitrator(
    val multiTapWindowMillis: Long = DEFAULT_MULTI_TAP_WINDOW_MILLIS,
) {
    private var pendingTapCount: Int = 0
    private var lastTapAtMillis: Long? = null
    private var holdDispatchedInCurrentPress: Boolean = false
    private var pressInProgress: Boolean = false

    val hasPendingMultiTap: Boolean
        get() = pendingTapCount > 0

    /**
     * Records pointer press down. Callers should also cancel any active multi-tap timer while
     * the pointer is pressed so a pending single-tap cannot expire mid-press.
     */
    fun onPressDown(nowMillis: Long) {
        pressInProgress = true
        holdDispatchedInCurrentPress = false
        val previous = lastTapAtMillis
        if (previous != null && nowMillis - previous > multiTapWindowMillis) {
            pendingTapCount = 0
            lastTapAtMillis = null
        }
    }

    /** Records that the current press crossed the hold threshold while staying on the Button. */
    fun onHoldTriggered(policy: ButtonGesturePolicy): ButtonGestureDecision {
        if (!policy.recognizesDirectHold || holdDispatchedInCurrentPress) {
            return ButtonGestureDecision.None
        }
        holdDispatchedInCurrentPress = true
        pendingTapCount = 0
        lastTapAtMillis = null
        return ButtonGestureDecision.Dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.Hold))
    }

    /** Records a clean tap release (inside touch slop, not cancelled). */
    fun onTapUp(policy: ButtonGesturePolicy, nowMillis: Long): ButtonGestureDecision {
        pressInProgress = false
        if (holdDispatchedInCurrentPress) {
            holdDispatchedInCurrentPress = false
            return ButtonGestureDecision.None
        }
        if (!policy.needsMultiTapDelay) {
            pendingTapCount = 0
            lastTapAtMillis = null
            return ButtonGestureDecision.Dispatch(ButtonActionSlot.Primary)
        }
        val previous = lastTapAtMillis
        val nextCount = if (pendingTapCount > 0 && previous != null && nowMillis - previous <= multiTapWindowMillis) {
            pendingTapCount + 1
        } else {
            1
        }
        if (nextCount >= policy.maxDirectTapCount) {
            pendingTapCount = 0
            lastTapAtMillis = null
            return ButtonGestureDecision.Dispatch(resolveSlotForTapCount(nextCount, policy))
        }
        pendingTapCount = nextCount
        lastTapAtMillis = nowMillis
        return ButtonGestureDecision.WaitForMultiTap(
            pendingTapCount = nextCount,
            delayMillis = multiTapWindowMillis,
        )
    }

    /** Called when the multi-tap disambiguation timer elapses. */
    fun onMultiTapTimeout(policy: ButtonGesturePolicy, nowMillis: Long): ButtonGestureDecision {
        if (pressInProgress || pendingTapCount <= 0) return ButtonGestureDecision.None
        val last = lastTapAtMillis ?: return ButtonGestureDecision.None
        if (nowMillis - last < multiTapWindowMillis) return ButtonGestureDecision.None
        val count = pendingTapCount
        pendingTapCount = 0
        lastTapAtMillis = null
        return ButtonGestureDecision.Dispatch(resolveSlotForTapCount(count, policy))
    }

    /** Records a mouse/trackpad secondary (right) click or keyboard context/menu shortcut. */
    fun onSecondaryClick(policy: ButtonGesturePolicy): ButtonGestureDecision {
        clearState()
        if (!policy.recognizesSecondaryClick) return ButtonGestureDecision.None
        return ButtonGestureDecision.Dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.SecondaryClick))
    }

    /**
     * Records an explicit accessibility action (TalkBack / VoiceOver / Switch Control / Switch Access).
     * Always bypasses touch-gesture suppression and multi-tap waiting in Run mode.
     */
    fun onAccessibilityAction(
        slot: ButtonActionSlot,
        configuredTriggers: Set<ButtonActionTrigger>,
        isEditMode: Boolean,
    ): ButtonGestureDecision {
        clearState()
        if (isEditMode) return ButtonGestureDecision.None
        return when (slot) {
            ButtonActionSlot.Primary -> ButtonGestureDecision.Dispatch(ButtonActionSlot.Primary)
            is ButtonActionSlot.Alternate -> {
                if (slot.trigger in configuredTriggers) ButtonGestureDecision.Dispatch(slot)
                else ButtonGestureDecision.None
            }
        }
    }

    /** Cancels any active press or pending multi-tap sequence (e.g. pointer dragged off or Page changed). */
    fun cancel() {
        clearState()
    }

    private fun clearState() {
        pendingTapCount = 0
        lastTapAtMillis = null
        holdDispatchedInCurrentPress = false
        pressInProgress = false
    }

    private fun resolveSlotForTapCount(tapCount: Int, policy: ButtonGesturePolicy): ButtonActionSlot = when {
        tapCount >= 3 && ButtonActionTrigger.TripleTap in policy.directTriggers ->
            ButtonActionSlot.Alternate(ButtonActionTrigger.TripleTap)
        tapCount == 2 && ButtonActionTrigger.DoubleTap in policy.directTriggers ->
            ButtonActionSlot.Alternate(ButtonActionTrigger.DoubleTap)
        else -> ButtonActionSlot.Primary
    }
}
