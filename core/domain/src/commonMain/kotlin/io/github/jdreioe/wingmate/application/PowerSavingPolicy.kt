package io.github.jdreioe.wingmate.application

import io.github.jdreioe.wingmate.domain.obf.contrastRatio
import kotlin.math.roundToInt

/**
 * Pure policies governing how Wingmate reduces display, CPU, GPU, and radio
 * energy consumption when system Power Saving / Low Power Mode is active,
 * while keeping core AAC communication and accessibility intact.
 */
object PowerSavingPolicy {
    const val POWER_SAVING_AUTO_PUSH_DEBOUNCE_MILLIS: Long = 15_000L
    const val NORMAL_DWELL_TICK_MILLIS: Long = 16L
    const val POWER_SAVING_DWELL_TICK_MILLIS: Long = 33L
    const val NORMAL_PLAYBACK_POLL_MILLIS: Long = 50L
    const val POWER_SAVING_PLAYBACK_POLL_MILLIS: Long = 100L
    const val PAUSED_PLAYBACK_POLL_MILLIS: Long = 150L
    const val NORMAL_CALL_POLL_MILLIS: Long = 2_000L
    const val POWER_SAVING_CALL_POLL_MILLIS: Long = 5_000L
    const val NORMAL_SYMBOL_BRIGHTNESS: Float = 1.0f
    const val POWER_SAVING_SYMBOL_BRIGHTNESS: Float = 0.78f
    const val NORMAL_PREDICTION_DEBOUNCE_MILLIS: Long = 250L
    const val POWER_SAVING_PREDICTION_DEBOUNCE_MILLIS: Long = 600L
    const val NORMAL_AUDIO_SESSION_IDLE_DEACTIVATION_MILLIS: Long = 12_000L
    const val POWER_SAVING_AUDIO_SESSION_IDLE_DEACTIVATION_MILLIS: Long = 4_000L

    /** Periodic background Screen sync pauses during power saving or while backgrounded. */
    fun allowPeriodicAutoSync(powerSaving: Boolean, appInForeground: Boolean = true): Boolean =
        !powerSaving && appInForeground

    /** Explicit manual sync ([force] = true) always runs; automatic sync pauses during power saving. */
    fun allowAutomaticSync(powerSaving: Boolean, force: Boolean): Boolean =
        force || !powerSaving

    /** Coalesces local Screen edits longer during power saving to avoid repeated radio wakeups. */
    fun autoPushDebounceMillis(powerSaving: Boolean, defaultMillis: Long): Long =
        if (powerSaving) maxOf(defaultMillis, POWER_SAVING_AUTO_PUSH_DEBOUNCE_MILLIS) else defaultMillis

    /** Background cloud TTS audio preloading pauses during power saving; cached audio still plays. */
    fun allowBackgroundSpeechPreload(powerSaving: Boolean): Boolean = !powerSaving

    /** Optional feature usage telemetry defers network flushes during power saving. */
    fun allowFeatureUsageReporting(powerSaving: Boolean): Boolean = !powerSaving

    /** Non-essential animations (pulses, springs, fly-ins) turn off so displays drop to idle refresh. */
    fun allowAnimations(powerSaving: Boolean): Boolean = !powerSaving

    /** Disables periodic text cursor blinking in power saving so idle focused fields render 0 frames/s. */
    fun allowCursorBlink(powerSaving: Boolean): Boolean = !powerSaving

    /** Real-time translucent blur materials turn off during power saving to avoid GPU blur passes. */
    fun allowTranslucentMaterials(powerSaving: Boolean): Boolean = !powerSaving

    /** Decorative page background photos hide during power saving (and high contrast) to keep OLED pixels off. */
    fun allowPageBackgroundImage(powerSaving: Boolean, highContrastMode: Boolean): Boolean =
        !powerSaving && !highContrastMode

    /** Avoid forcing external/partner displays awake continuously during power saving. */
    fun keepExternalScreenOn(powerSaving: Boolean): Boolean = !powerSaving

    /** Cuts active dwell timer wakeups and canvas redraws in half (60 Hz -> 30 Hz) during power saving. */
    fun dwellTickIntervalMillis(powerSaving: Boolean): Long =
        if (powerSaving) POWER_SAVING_DWELL_TICK_MILLIS else NORMAL_DWELL_TICK_MILLIS

    /** Reduces playback polling frequency during power saving and while paused. */
    fun playbackPollIntervalMillis(powerSaving: Boolean, isPaused: Boolean): Long = when {
        isPaused -> PAUSED_PLAYBACK_POLL_MILLIS
        powerSaving -> POWER_SAVING_PLAYBACK_POLL_MILLIS
        else -> NORMAL_PLAYBACK_POLL_MILLIS
    }

    /** Slows setup polling in Phone Call settings during power saving. */
    fun callBridgePollIntervalMillis(powerSaving: Boolean): Long =
        if (powerSaving) POWER_SAVING_CALL_POLL_MILLIS else NORMAL_CALL_POLL_MILLIS

    /**
     * Dims symbol image RGB channels during power saving so bright symbols do not dominate
     * OLED screen power.
     */
    fun symbolBrightnessScale(powerSaving: Boolean): Float =
        if (powerSaving) POWER_SAVING_SYMBOL_BRIGHTNESS else NORMAL_SYMBOL_BRIGHTNESS

    /**
     * 4×5 RGBA color matrix performing hue-preserving luminance inversion (invert + 180° RGB
     * hue rotation) scaled by [brightnessScale]:
     * - Black line-art outlines (`#000000`) become legible light strokes on OLED-black Buttons.
     * - White symbol backgrounds (`#FFFFFF`) become pure OLED black (`#000000`).
     * - Saturated hues (red, green, blue, yellow, orange) preserve their hue.
     * - Alpha is untouched.
     */
    fun symbolColorMatrixValues(brightnessScale: Float = POWER_SAVING_SYMBOL_BRIGHTNESS): FloatArray {
        val s = brightnessScale.coerceIn(0f, 1f)
        val diag = (1f / 3f) * s
        val off = (-2f / 3f) * s
        val offset = 255f * s
        return floatArrayOf(
            diag, off, off, 0f, offset,
            off, diag, off, 0f, offset,
            off, off, diag, 0f, offset,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** Increases typing prediction debounce during power saving to cut per-keystroke CPU work. */
    fun predictionDebounceMillis(powerSaving: Boolean): Long =
        if (powerSaving) POWER_SAVING_PREDICTION_DEBOUNCE_MILLIS else NORMAL_PREDICTION_DEBOUNCE_MILLIS

    /** Defers non-essential cold-start warm-up (voice discovery, eager board decoding) in power saving. */
    fun allowStartupWarmUp(powerSaving: Boolean): Boolean = !powerSaving

    /** Grace period after speech ends before releasing an idle audio session (shorter in power saving). */
    fun audioSessionIdleDeactivationMillis(powerSaving: Boolean): Long =
        if (powerSaving) POWER_SAVING_AUDIO_SESSION_IDLE_DEACTIVATION_MILLIS else NORMAL_AUDIO_SESSION_IDLE_DEACTIVATION_MILLIS
}

/** OLED-friendly colors for a Screen Button during system Power Saving Mode. */
data class PowerSavingButtonColors(
    val containerHex: String,
    val contentHex: String,
    val borderHex: String,
)

/**
 * Converts bright Button fills (e.g. Fitzgerald pastels or white OBF tiles) into
 * true OLED-black interiors with high-contrast colored borders, preserving word-type
 * color coding while turning off the vast majority of OLED subpixels.
 */
object PowerSavingColorPolicy {
    const val OLED_BLACK_HEX = "#000000"
    const val OLED_TEXT_HEX = "#F5F5F5"
    const val OLED_DEFAULT_BORDER_HEX = "#6E6E73"
    const val OLED_LINK_BORDER_HEX = "#8E8E93"
    const val MIN_OLED_BORDER_CONTRAST = 3.0

    fun resolveButtonColors(
        resolvedBackgroundHex: String?,
        explicitBorderHex: String?,
        isPageLink: Boolean = false,
    ): PowerSavingButtonColors {
        val accentHex = normalizeRgbHex(resolvedBackgroundHex)
            ?: normalizeRgbHex(explicitBorderHex)
        val borderHex = accentHex?.let(::ensureVisibleOnBlack)
            ?: if (isPageLink) OLED_LINK_BORDER_HEX else OLED_DEFAULT_BORDER_HEX
        return PowerSavingButtonColors(
            containerHex = OLED_BLACK_HEX,
            contentHex = OLED_TEXT_HEX,
            borderHex = borderHex,
        )
    }

    internal fun normalizeRgbHex(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
        if (trimmed.startsWith("rgb", ignoreCase = true)) {
            val parts = trimmed.substringAfter('(', "")
                .substringBefore(')', "")
                .split(',')
                .map { it.trim().toDoubleOrNull() }
            if (parts.size >= 3 && parts[0] != null && parts[1] != null && parts[2] != null) {
                val r = parts[0]!!.roundToInt().coerceIn(0, 255)
                val g = parts[1]!!.roundToInt().coerceIn(0, 255)
                val b = parts[2]!!.roundToInt().coerceIn(0, 255)
                return formatRgbHex(r, g, b)
            }
            return null
        }
        val cleaned = trimmed.removePrefix("#")
        return when (cleaned.length) {
            3 -> {
                if (!cleaned.all { it.isHexDigit() }) return null
                val r = cleaned[0]
                val g = cleaned[1]
                val b = cleaned[2]
                "#$r$r$g$g$b$b".uppercase()
            }
            6 -> {
                if (!cleaned.all { it.isHexDigit() }) return null
                "#${cleaned.uppercase()}"
            }
            8 -> {
                if (!cleaned.all { it.isHexDigit() }) return null
                // #AARRGGBB -> take RGB channels
                "#${cleaned.substring(2).uppercase()}"
            }
            else -> null
        }
    }

    private fun ensureVisibleOnBlack(hex: String): String {
        if (contrastRatio(hex, OLED_BLACK_HEX) >= MIN_OLED_BORDER_CONTRAST) return hex
        val r = hex.substring(1, 3).toInt(16)
        val g = hex.substring(3, 5).toInt(16)
        val b = hex.substring(5, 7).toInt(16)
        val maxChannel = maxOf(r, g, b)
        if (maxChannel == 0) return OLED_DEFAULT_BORDER_HEX
        // Blend toward white in small steps until WCAG 3:1 non-text contrast against #000000 is met.
        for (step in 1..20) {
            val t = step / 20.0
            val liftedR = (r + (255 - r) * t).roundToInt().coerceIn(0, 255)
            val liftedG = (g + (255 - g) * t).roundToInt().coerceIn(0, 255)
            val liftedB = (b + (255 - b) * t).roundToInt().coerceIn(0, 255)
            val candidate = formatRgbHex(liftedR, liftedG, liftedB)
            if (contrastRatio(candidate, OLED_BLACK_HEX) >= MIN_OLED_BORDER_CONTRAST) return candidate
        }
        return OLED_DEFAULT_BORDER_HEX
    }

    private fun formatRgbHex(r: Int, g: Int, b: Int): String =
        "#${r.toHexByte()}${g.toHexByte()}${b.toHexByte()}"

    private fun Int.toHexByte(): String = toString(16).uppercase().padStart(2, '0')

    private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
}
