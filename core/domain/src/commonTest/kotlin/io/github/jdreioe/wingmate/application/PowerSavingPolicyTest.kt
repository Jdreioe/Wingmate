package io.github.jdreioe.wingmate.application

import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.domain.obf.contrastRatio
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PowerSavingPolicyTest {

    @Test
    fun disablesBackgroundWorkAnimationsAndBlursInPowerSavingMode() {
        assertTrue(PowerSavingPolicy.allowPeriodicAutoSync(powerSaving = false, appInForeground = true))
        assertFalse(PowerSavingPolicy.allowPeriodicAutoSync(powerSaving = true, appInForeground = true))
        assertFalse(PowerSavingPolicy.allowPeriodicAutoSync(powerSaving = false, appInForeground = false))

        assertTrue(PowerSavingPolicy.allowAutomaticSync(powerSaving = false, force = false))
        assertFalse(PowerSavingPolicy.allowAutomaticSync(powerSaving = true, force = false))
        assertTrue(PowerSavingPolicy.allowAutomaticSync(powerSaving = true, force = true))

        assertEquals(1_500L, PowerSavingPolicy.autoPushDebounceMillis(powerSaving = false, defaultMillis = 1_500L))
        assertEquals(
            PowerSavingPolicy.POWER_SAVING_AUTO_PUSH_DEBOUNCE_MILLIS,
            PowerSavingPolicy.autoPushDebounceMillis(powerSaving = true, defaultMillis = 1_500L),
        )

        assertFalse(PowerSavingPolicy.allowBackgroundSpeechPreload(powerSaving = true))
        assertTrue(PowerSavingPolicy.allowBackgroundSpeechPreload(powerSaving = false))

        assertFalse(PowerSavingPolicy.allowFeatureUsageReporting(powerSaving = true))
        assertTrue(PowerSavingPolicy.allowFeatureUsageReporting(powerSaving = false))

        assertFalse(PowerSavingPolicy.allowAnimations(powerSaving = true))
        assertTrue(PowerSavingPolicy.allowAnimations(powerSaving = false))

        assertFalse(PowerSavingPolicy.allowCursorBlink(powerSaving = true))
        assertTrue(PowerSavingPolicy.allowCursorBlink(powerSaving = false))

        assertFalse(PowerSavingPolicy.allowTranslucentMaterials(powerSaving = true))
        assertTrue(PowerSavingPolicy.allowTranslucentMaterials(powerSaving = false))

        assertFalse(PowerSavingPolicy.allowPageBackgroundImage(powerSaving = true, highContrastMode = false))
        assertFalse(PowerSavingPolicy.allowPageBackgroundImage(powerSaving = false, highContrastMode = true))
        assertTrue(PowerSavingPolicy.allowPageBackgroundImage(powerSaving = false, highContrastMode = false))

        assertFalse(PowerSavingPolicy.keepExternalScreenOn(powerSaving = true))
        assertTrue(PowerSavingPolicy.keepExternalScreenOn(powerSaving = false))
    }

    @Test
    fun reducesTimerFrequenciesDuringPowerSaving() {
        assertEquals(16L, PowerSavingPolicy.dwellTickIntervalMillis(powerSaving = false))
        assertEquals(33L, PowerSavingPolicy.dwellTickIntervalMillis(powerSaving = true))
        assertTrue(
            PowerSavingPolicy.dwellTickIntervalMillis(powerSaving = true) >=
                PowerSavingPolicy.dwellTickIntervalMillis(powerSaving = false) * 2
        )

        assertEquals(50L, PowerSavingPolicy.playbackPollIntervalMillis(powerSaving = false, isPaused = false))
        assertEquals(100L, PowerSavingPolicy.playbackPollIntervalMillis(powerSaving = true, isPaused = false))
        assertEquals(150L, PowerSavingPolicy.playbackPollIntervalMillis(powerSaving = false, isPaused = true))

        assertEquals(2_000L, PowerSavingPolicy.callBridgePollIntervalMillis(powerSaving = false))
        assertEquals(5_000L, PowerSavingPolicy.callBridgePollIntervalMillis(powerSaving = true))

        assertEquals(1.0f, PowerSavingPolicy.symbolBrightnessScale(powerSaving = false))
        assertEquals(0.78f, PowerSavingPolicy.symbolBrightnessScale(powerSaving = true))

        // Verify hue-preserving luminance invert color matrix on black, white, and red.
        val m = PowerSavingPolicy.symbolColorMatrixValues(0.78f)
        fun applyRgb(r: Float, g: Float, b: Float): Triple<Float, Float, Float> = Triple(
            (m[0] * r + m[1] * g + m[2] * b + m[4]).coerceIn(0f, 255f),
            (m[5] * r + m[6] * g + m[7] * b + m[9]).coerceIn(0f, 255f),
            (m[10] * r + m[11] * g + m[12] * b + m[14]).coerceIn(0f, 255f),
        )
        val (br, bg, bb) = applyRgb(0f, 0f, 0f)
        assertTrue(br > 190f && bg > 190f && bb > 190f, "Black line-art should become light strokes")
        val (wr, wg, wb) = applyRgb(255f, 255f, 255f)
        assertTrue(wr < 1f && wg < 1f && wb < 1f, "White background should become OLED black")
        val (rr, rg, rb) = applyRgb(255f, 0f, 0f)
        assertTrue(rr > rg * 2f && rr > rb * 2f, "Red should stay red")

        assertEquals(250L, PowerSavingPolicy.predictionDebounceMillis(powerSaving = false))
        assertEquals(600L, PowerSavingPolicy.predictionDebounceMillis(powerSaving = true))

        assertTrue(PowerSavingPolicy.allowStartupWarmUp(powerSaving = false))
        assertFalse(PowerSavingPolicy.allowStartupWarmUp(powerSaving = true))

        assertEquals(12_000L, PowerSavingPolicy.audioSessionIdleDeactivationMillis(powerSaving = false))
        assertEquals(4_000L, PowerSavingPolicy.audioSessionIdleDeactivationMillis(powerSaving = true))
    }

    @Test
    fun colorPolicyUsesOledBlackFillAndPreservesFitzgeraldColorsAsHighContrastBorders() {
        for (wordType in WordType.entries) {
            val resolved = PowerSavingColorPolicy.resolveButtonColors(
                resolvedBackgroundHex = wordType.fitzgeraldColor,
                explicitBorderHex = null,
            )
            assertEquals("#000000", resolved.containerHex)
            assertEquals(PowerSavingColorPolicy.OLED_TEXT_HEX, resolved.contentHex)
            assertEquals(wordType.fitzgeraldColor.uppercase(), resolved.borderHex)
            assertTrue(contrastRatio(resolved.contentHex, resolved.containerHex) >= 15.0)
            assertTrue(
                contrastRatio(resolved.borderHex, resolved.containerHex) >=
                    PowerSavingColorPolicy.MIN_OLED_BORDER_CONTRAST
            )
        }
    }

    @Test
    fun colorPolicyLiftsVeryDarkColorsAndHandlesMultipleFormats() {
        val liftedDark = PowerSavingColorPolicy.resolveButtonColors(
            resolvedBackgroundHex = "#101030",
            explicitBorderHex = null,
        )
        assertEquals("#000000", liftedDark.containerHex)
        assertTrue(
            contrastRatio(liftedDark.borderHex, "#000000") >= PowerSavingColorPolicy.MIN_OLED_BORDER_CONTRAST
        )

        val rgbParsed = PowerSavingColorPolicy.resolveButtonColors(
            resolvedBackgroundHex = "rgb(129, 212, 250)",
            explicitBorderHex = null,
        )
        assertEquals("#81D4FA", rgbParsed.borderHex)

        val shortHex = PowerSavingColorPolicy.resolveButtonColors(
            resolvedBackgroundHex = "#fa0",
            explicitBorderHex = null,
        )
        assertEquals("#FFAA00", shortHex.borderHex)

        val defaultNormal = PowerSavingColorPolicy.resolveButtonColors(
            resolvedBackgroundHex = null,
            explicitBorderHex = null,
            isPageLink = false,
        )
        assertEquals(PowerSavingColorPolicy.OLED_DEFAULT_BORDER_HEX, defaultNormal.borderHex)

        val defaultLink = PowerSavingColorPolicy.resolveButtonColors(
            resolvedBackgroundHex = null,
            explicitBorderHex = null,
            isPageLink = true,
        )
        assertEquals(PowerSavingColorPolicy.OLED_LINK_BORDER_HEX, defaultLink.borderHex)
    }

    @Test
    fun accessInputNeedsDwellTickOnlyWhileActiveTargetIsUnconsumed() {
        val controller = AccessInputController()
        assertFalse(controller.state.needsDwellTick)

        controller.targetEntered("btn-1", nowMillis = 0)
        assertTrue(controller.state.needsDwellTick)

        // Pausing (rest mode) stops dwell ticking completely.
        controller.setPaused(true, nowMillis = 100)
        assertFalse(controller.state.needsDwellTick)

        controller.setPaused(false, nowMillis = 200)
        assertTrue(controller.state.needsDwellTick)

        // Activating via dwell consumes the target, so ticking can pause until target changes.
        val effect = controller.tick(nowMillis = 1_500, dwellMillis = 500)
        assertEquals(AccessInputEffect.Activate("btn-1"), effect)
        assertFalse(controller.state.needsDwellTick)

        controller.targetExited("btn-1", nowMillis = 1_600)
        assertFalse(controller.state.needsDwellTick)
    }

    @Test
    fun powerSavingStateRequiresBothSystemPowerSavingAndOptInPreference() {
        val state = PowerSavingState(initialPowerSaving = false, initialOptimizationsEnabled = true)
        assertFalse(state.isPowerSaving.value)

        state.setSystemPowerSaving(true)
        assertTrue(state.isSystemPowerSaving.value)
        assertTrue(state.optimizationsEnabled.value)
        assertTrue(state.isPowerSaving.value)

        // Turning off the Power setting disables optimizations even while OS Battery Saver is active.
        state.setOptimizationsEnabled(false)
        assertTrue(state.isSystemPowerSaving.value)
        assertFalse(state.optimizationsEnabled.value)
        assertFalse(state.isPowerSaving.value)

        // Turning it back on restores power saving while OS Battery Saver is still active.
        state.setOptimizationsEnabled(true)
        assertTrue(state.isPowerSaving.value)

        state.setSystemPowerSaving(false)
        assertFalse(state.isPowerSaving.value)
    }
}
