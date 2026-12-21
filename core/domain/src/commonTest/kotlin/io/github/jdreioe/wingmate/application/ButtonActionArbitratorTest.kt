package io.github.jdreioe.wingmate.application

import io.github.jdreioe.wingmate.domain.obf.ButtonActionSlot
import io.github.jdreioe.wingmate.domain.obf.ButtonActionTrigger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ButtonActionArbitratorTest {

    @Test
    fun unconfiguredButton_dispatchesPrimaryWithZeroLatency() {
        val policy = resolveButtonGesturePolicy(
            configuredTriggers = emptySet(),
            isEditMode = false,
            holdToSelectMillis = 0L,
            selectOnTouchDown = false,
            touchExitActive = false,
        )
        assertFalse(policy.needsMultiTapDelay)
        assertEquals(1, policy.maxDirectTapCount)
        assertFalse(policy.recognizesDirectHold)
        assertFalse(policy.recognizesSecondaryClick)
        assertTrue(policy.accessibilityActionTriggers.isEmpty())

        val arbitrator = ButtonGestureArbitrator(multiTapWindowMillis = 300L)
        arbitrator.onPressDown(nowMillis = 0L)
        assertEquals(
            ButtonGestureDecision.Dispatch(ButtonActionSlot.Primary),
            arbitrator.onTapUp(policy, nowMillis = 40L),
        )
    }

    @Test
    fun holdOnlyButton_keepsZeroTapLatencyAndFiresHoldOnceWithoutPrimaryOnRelease() {
        val policy = resolveButtonGesturePolicy(
            configuredTriggers = setOf(ButtonActionTrigger.Hold),
            isEditMode = false,
            holdToSelectMillis = 0L,
            selectOnTouchDown = false,
            touchExitActive = false,
        )
        assertFalse(policy.needsMultiTapDelay)
        assertTrue(policy.recognizesDirectHold)

        val arbitrator = ButtonGestureArbitrator()
        // Quick tap dispatches primary immediately.
        arbitrator.onPressDown(nowMillis = 0L)
        assertEquals(
            ButtonGestureDecision.Dispatch(ButtonActionSlot.Primary),
            arbitrator.onTapUp(policy, nowMillis = 50L),
        )

        // Hold dispatches Hold once, and lifting afterward dispatches nothing.
        arbitrator.onPressDown(nowMillis = 1_000L)
        assertEquals(
            ButtonGestureDecision.Dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.Hold)),
            arbitrator.onHoldTriggered(policy),
        )
        assertEquals(ButtonGestureDecision.None, arbitrator.onHoldTriggered(policy))
        assertEquals(ButtonGestureDecision.None, arbitrator.onTapUp(policy, nowMillis = 1_650L))
    }

    @Test
    fun doubleTapButton_dispatchesExactlyOneActionForSingleOrDoubleTap() {
        val policy = resolveButtonGesturePolicy(
            configuredTriggers = setOf(ButtonActionTrigger.DoubleTap),
            isEditMode = false,
            holdToSelectMillis = 0L,
            selectOnTouchDown = false,
            touchExitActive = false,
        )
        assertTrue(policy.needsMultiTapDelay)
        assertEquals(2, policy.maxDirectTapCount)

        val arbitrator = ButtonGestureArbitrator(multiTapWindowMillis = 300L)

        // Single tap waits, then dispatches Primary once on timeout.
        arbitrator.onPressDown(nowMillis = 0L)
        assertEquals(
            ButtonGestureDecision.WaitForMultiTap(pendingTapCount = 1, delayMillis = 300L),
            arbitrator.onTapUp(policy, nowMillis = 40L),
        )
        assertEquals(ButtonGestureDecision.None, arbitrator.onMultiTapTimeout(policy, nowMillis = 200L))
        assertEquals(
            ButtonGestureDecision.Dispatch(ButtonActionSlot.Primary),
            arbitrator.onMultiTapTimeout(policy, nowMillis = 340L),
        )
        // Duplicate timeout fires nothing.
        assertEquals(ButtonGestureDecision.None, arbitrator.onMultiTapTimeout(policy, nowMillis = 500L))

        // Double tap within window dispatches DoubleTap immediately with no extra wait.
        arbitrator.onPressDown(nowMillis = 1_000L)
        assertEquals(
            ButtonGestureDecision.WaitForMultiTap(pendingTapCount = 1, delayMillis = 300L),
            arbitrator.onTapUp(policy, nowMillis = 1_030L),
        )
        arbitrator.onPressDown(nowMillis = 1_120L)
        assertEquals(
            ButtonGestureDecision.Dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.DoubleTap)),
            arbitrator.onTapUp(policy, nowMillis = 1_150L),
        )
        // Stale timer callback fires nothing.
        assertEquals(ButtonGestureDecision.None, arbitrator.onMultiTapTimeout(policy, nowMillis = 1_500L))
    }

    @Test
    fun tripleTapAndDoubleTap_dispatchesSingleIntendedActionForEachTapCount() {
        val policy = resolveButtonGesturePolicy(
            configuredTriggers = setOf(ButtonActionTrigger.DoubleTap, ButtonActionTrigger.TripleTap),
            isEditMode = false,
            holdToSelectMillis = 0L,
            selectOnTouchDown = false,
            touchExitActive = false,
        )
        assertEquals(3, policy.maxDirectTapCount)

        val arbitrator = ButtonGestureArbitrator(multiTapWindowMillis = 300L)

        // 2 taps + timeout -> DoubleTap
        arbitrator.onPressDown(0L)
        assertEquals(ButtonGestureDecision.WaitForMultiTap(1, 300L), arbitrator.onTapUp(policy, 30L))
        arbitrator.onPressDown(100L)
        assertEquals(ButtonGestureDecision.WaitForMultiTap(2, 300L), arbitrator.onTapUp(policy, 130L))
        assertEquals(
            ButtonGestureDecision.Dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.DoubleTap)),
            arbitrator.onMultiTapTimeout(policy, 430L),
        )

        // 3 taps -> immediate TripleTap
        arbitrator.onPressDown(1_000L)
        assertEquals(ButtonGestureDecision.WaitForMultiTap(1, 300L), arbitrator.onTapUp(policy, 1_020L))
        arbitrator.onPressDown(1_080L)
        assertEquals(ButtonGestureDecision.WaitForMultiTap(2, 300L), arbitrator.onTapUp(policy, 1_100L))
        arbitrator.onPressDown(1_160L)
        assertEquals(
            ButtonGestureDecision.Dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.TripleTap)),
            arbitrator.onTapUp(policy, 1_180L),
        )
    }

    @Test
    fun tripleTapOnly_twoTapsFallbackSafelyToSinglePrimary() {
        val policy = resolveButtonGesturePolicy(
            configuredTriggers = setOf(ButtonActionTrigger.TripleTap),
            isEditMode = false,
            holdToSelectMillis = 0L,
            selectOnTouchDown = false,
            touchExitActive = false,
        )
        val arbitrator = ButtonGestureArbitrator(multiTapWindowMillis = 300L)
        arbitrator.onPressDown(0L)
        assertEquals(ButtonGestureDecision.WaitForMultiTap(1, 300L), arbitrator.onTapUp(policy, 20L))
        arbitrator.onPressDown(90L)
        assertEquals(ButtonGestureDecision.WaitForMultiTap(2, 300L), arbitrator.onTapUp(policy, 110L))
        assertEquals(
            ButtonGestureDecision.Dispatch(ButtonActionSlot.Primary),
            arbitrator.onMultiTapTimeout(policy, 410L),
        )
    }

    @Test
    fun tapThenHold_cancelsPendingTapAndDispatchesOnlyHoldOnce() {
        val policy = resolveButtonGesturePolicy(
            configuredTriggers = setOf(ButtonActionTrigger.DoubleTap, ButtonActionTrigger.Hold),
            isEditMode = false,
            holdToSelectMillis = 0L,
            selectOnTouchDown = false,
            touchExitActive = false,
        )
        val arbitrator = ButtonGestureArbitrator(multiTapWindowMillis = 300L)

        arbitrator.onPressDown(0L)
        assertEquals(ButtonGestureDecision.WaitForMultiTap(1, 300L), arbitrator.onTapUp(policy, 30L))

        // Second press starts within window and turns into a hold.
        arbitrator.onPressDown(120L)
        // Pending timer firing while finger is held down must NOT dispatch Primary.
        assertEquals(ButtonGestureDecision.None, arbitrator.onMultiTapTimeout(policy, 400L))
        assertEquals(
            ButtonGestureDecision.Dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.Hold)),
            arbitrator.onHoldTriggered(policy),
        )
        assertEquals(ButtonGestureDecision.None, arbitrator.onTapUp(policy, 700L))
    }

    @Test
    fun secondaryClick_cancelsPendingTapAndDispatchesOnce() {
        val policy = resolveButtonGesturePolicy(
            configuredTriggers = setOf(ButtonActionTrigger.DoubleTap, ButtonActionTrigger.SecondaryClick),
            isEditMode = false,
            holdToSelectMillis = 0L,
            selectOnTouchDown = false,
            touchExitActive = false,
        )
        val arbitrator = ButtonGestureArbitrator(multiTapWindowMillis = 300L)
        arbitrator.onPressDown(0L)
        assertEquals(ButtonGestureDecision.WaitForMultiTap(1, 300L), arbitrator.onTapUp(policy, 30L))
        assertEquals(
            ButtonGestureDecision.Dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.SecondaryClick)),
            arbitrator.onSecondaryClick(policy),
        )
        assertEquals(ButtonGestureDecision.None, arbitrator.onMultiTapTimeout(policy, 500L))
    }

    @Test
    fun conflictResolution_suppressesConflictingTouchGesturesWhilePreservingAccessibilityFallbacks() {
        val allTriggers = ButtonActionTrigger.entries.toSet()

        // Edit mode suppresses everything.
        val editPolicy = resolveButtonGesturePolicy(
            configuredTriggers = allTriggers,
            isEditMode = true,
            holdToSelectMillis = 0L,
            selectOnTouchDown = false,
            touchExitActive = false,
        )
        assertTrue(editPolicy.directTriggers.isEmpty())
        assertTrue(editPolicy.accessibilityActionTriggers.isEmpty())
        assertEquals(allTriggers, editPolicy.suppressedTriggers)

        // Hold-to-select suppresses touch multi-tap & hold, keeps SecondaryClick, exposes all accessibility actions.
        val holdToSelectPolicy = resolveButtonGesturePolicy(
            configuredTriggers = allTriggers,
            isEditMode = false,
            holdToSelectMillis = 400L,
            selectOnTouchDown = false,
            touchExitActive = false,
        )
        assertEquals(setOf(ButtonActionTrigger.SecondaryClick), holdToSelectPolicy.directTriggers)
        assertFalse(holdToSelectPolicy.recognizesDirectHold)
        assertFalse(holdToSelectPolicy.needsMultiTapDelay)
        assertEquals(ButtonActionTrigger.entries, holdToSelectPolicy.accessibilityActionTriggers)

        // Select-on-touch-down suppresses touch alternates, keeps SecondaryClick, exposes all accessibility actions.
        val touchDownPolicy = resolveButtonGesturePolicy(
            configuredTriggers = allTriggers,
            isEditMode = false,
            holdToSelectMillis = 0L,
            selectOnTouchDown = true,
            touchExitActive = false,
        )
        assertEquals(setOf(ButtonActionTrigger.SecondaryClick), touchDownPolicy.directTriggers)
        assertEquals(ButtonActionTrigger.entries, touchDownPolicy.accessibilityActionTriggers)

        // Touch Exit suppresses touch alternates, keeps SecondaryClick, exposes all accessibility actions.
        val touchExitPolicy = resolveButtonGesturePolicy(
            configuredTriggers = allTriggers,
            isEditMode = false,
            holdToSelectMillis = 0L,
            selectOnTouchDown = false,
            touchExitActive = true,
        )
        assertEquals(setOf(ButtonActionTrigger.SecondaryClick), touchExitPolicy.directTriggers)
        assertEquals(ButtonActionTrigger.entries, touchExitPolicy.accessibilityActionTriggers)

        // Screen-reader touch exploration (TalkBack / VoiceOver) suppresses touch alternates so default
        // activation remains instant, while exposing all alternates as custom accessibility actions.
        val touchExplorationPolicy = resolveButtonGesturePolicy(
            configuredTriggers = allTriggers,
            isEditMode = false,
            holdToSelectMillis = 0L,
            selectOnTouchDown = false,
            touchExitActive = false,
            isTouchExplorationEnabled = true,
        )
        assertEquals(setOf(ButtonActionTrigger.SecondaryClick), touchExplorationPolicy.directTriggers)
        assertFalse(touchExplorationPolicy.needsMultiTapDelay)
        assertEquals(ButtonActionTrigger.entries, touchExplorationPolicy.accessibilityActionTriggers)

        // Touch-only hardware without secondary pointer input moves SecondaryClick to suppressedTriggers
        // while keeping it available via custom accessibility actions.
        val touchOnlyPolicy = resolveButtonGesturePolicy(
            configuredTriggers = setOf(ButtonActionTrigger.SecondaryClick),
            isEditMode = false,
            holdToSelectMillis = 0L,
            selectOnTouchDown = false,
            touchExitActive = false,
            hasSecondaryPointerInput = false,
        )
        assertFalse(touchOnlyPolicy.recognizesSecondaryClick)
        assertEquals(setOf(ButtonActionTrigger.SecondaryClick), touchOnlyPolicy.suppressedTriggers)
        assertEquals(listOf(ButtonActionTrigger.SecondaryClick), touchOnlyPolicy.accessibilityActionTriggers)
    }

    @Test
    fun accessibilityActions_dispatchConfiguredAlternatesEvenWhenDirectTouchIsSuppressed() {
        val configured = setOf(ButtonActionTrigger.Hold, ButtonActionTrigger.SecondaryClick)
        val arbitrator = ButtonGestureArbitrator()

        assertEquals(
            ButtonGestureDecision.Dispatch(ButtonActionSlot.Alternate(ButtonActionTrigger.Hold)),
            arbitrator.onAccessibilityAction(
                slot = ButtonActionSlot.Alternate(ButtonActionTrigger.Hold),
                configuredTriggers = configured,
                isEditMode = false,
            ),
        )
        assertEquals(
            ButtonGestureDecision.None,
            arbitrator.onAccessibilityAction(
                slot = ButtonActionSlot.Alternate(ButtonActionTrigger.DoubleTap),
                configuredTriggers = configured,
                isEditMode = false,
            ),
        )
        assertEquals(
            ButtonGestureDecision.None,
            arbitrator.onAccessibilityAction(
                slot = ButtonActionSlot.Alternate(ButtonActionTrigger.Hold),
                configuredTriggers = configured,
                isEditMode = true,
            ),
        )
    }
}
