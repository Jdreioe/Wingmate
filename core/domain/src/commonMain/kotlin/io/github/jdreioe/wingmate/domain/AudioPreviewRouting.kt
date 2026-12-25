package io.github.jdreioe.wingmate.domain

/** Classification of a speech request for audio-output routing (#406). */
enum class SpeechOutputRole {
    /** Spoken Messages, single-Button vocalizations, recordings, and all non-preview speech. */
    PrimaryMessage,

    /** Auditory fishing preview cues (hover / Touch Exit explore). Never recorded in History. */
    AuditoryPreview,
}

/** Values of [Settings.speechOutput]. Anything else is a platform key for one connected device. */
object SpeechOutputSelection {
    /** Follow the system's own audio output. */
    const val AUTOMATIC: String = ""

    /** Always the device's built-in speaker, even with headphones connected. */
    const val SPEAKER: String = "speaker"

    /** How long a Play button is held to choose the output. Longer than usual, so slow presses speak. */
    const val HOLD_MILLIS: Long = 800
}

/** Snapshot of currently available audio outputs on the device. */
data class AudioOutputCapabilities(
    val hasHeadphonesOrEarpiece: Boolean,
    val hasSpeaker: Boolean,
    /**
     * Whether sound could currently go somewhere other than the built-in speaker, so choosing the
     * speaker needs an override. Platforms that cannot tell report true.
     */
    val hasExternalOutput: Boolean = hasHeadphonesOrEarpiece,
)

/** Resolved output target for a speech request. */
enum class AudioOutputRoute {
    /** Leave system/default audio routing untouched. */
    SystemDefault,

    /** Explicitly route primary Messages to the built-in speaker while headphones/earpiece are connected. */
    Speaker,

    /** Route auditory fishing previews privately to connected headphones or an earpiece. */
    HeadphonesOrEarpiece,

    /** Play on the device the Communicator chose, named by [AudioRouteDecision.outputKey]. */
    SelectedDevice,
}

/** Decision returned by [AudioPreviewRoutingPolicy.resolve]. */
data class AudioRouteDecision(
    val route: AudioOutputRoute,
    /**
     * True on single-output fallback when private headphone previews were requested but no
     * secondary output is connected, so the platform can gently duck/soften preview playback
     * without failing or dropping speech.
     */
    val duckAudio: Boolean = false,
    /**
     * True when the platform must actively override routing for this utterance and restore it
     * once the utterance finishes, cancels, or fails.
     */
    val requiresRouteOverride: Boolean = route != AudioOutputRoute.SystemDefault,
    /** The chosen device when [route] is [AudioOutputRoute.SelectedDevice], otherwise empty. */
    val outputKey: String = "",
) {
    companion object {
        val SystemDefault: AudioRouteDecision = AudioRouteDecision(
            route = AudioOutputRoute.SystemDefault,
            duckAudio = false,
            requiresRouteOverride = false,
        )
    }
}

/**
 * Pure policy for routing auditory fishing preview prompts versus primary spoken Messages (#406).
 *
 * - When [routePreviewToHeadphones] is false, all speech uses [AudioOutputRoute.SystemDefault]
 *   with no route overrides and no ducking.
 * - When [routePreviewToHeadphones] is true and both headphones/earpiece and speaker are available:
 *   - [SpeechOutputRole.AuditoryPreview] routes privately to [AudioOutputRoute.HeadphonesOrEarpiece].
 *   - [SpeechOutputRole.PrimaryMessage] routes to [AudioOutputRoute.Speaker].
 * - When [routePreviewToHeadphones] is true and only one (or neither) output is available:
 *   - Both roles fall back cleanly to [AudioOutputRoute.SystemDefault] so speech never fails or drops.
 *   - [SpeechOutputRole.AuditoryPreview] requests [AudioRouteDecision.duckAudio] = true for clean
 *     single-output ducking.
 * - A chosen [SpeechOutputSelection] decides where everything else is spoken. Private previews keep
 *   their own routing, so choosing an output never sends them to the room.
 */
object AudioPreviewRoutingPolicy {
    fun resolve(
        role: SpeechOutputRole,
        routePreviewToHeadphones: Boolean,
        capabilities: AudioOutputCapabilities,
        speechOutput: String = SpeechOutputSelection.AUTOMATIC,
    ): AudioRouteDecision {
        val isPrivatePreview = routePreviewToHeadphones && role == SpeechOutputRole.AuditoryPreview
        if (!isPrivatePreview && speechOutput != SpeechOutputSelection.AUTOMATIC) {
            return when {
                speechOutput != SpeechOutputSelection.SPEAKER ->
                    AudioRouteDecision(route = AudioOutputRoute.SelectedDevice, outputKey = speechOutput)
                capabilities.hasSpeaker && capabilities.hasExternalOutput ->
                    AudioRouteDecision(route = AudioOutputRoute.Speaker)
                else -> AudioRouteDecision.SystemDefault
            }
        }
        if (!routePreviewToHeadphones) {
            return AudioRouteDecision.SystemDefault
        }

        val hasDualOutputs = capabilities.hasHeadphonesOrEarpiece && capabilities.hasSpeaker
        if (!hasDualOutputs) {
            return AudioRouteDecision(
                route = AudioOutputRoute.SystemDefault,
                duckAudio = role == SpeechOutputRole.AuditoryPreview,
                requiresRouteOverride = false,
            )
        }

        return when (role) {
            SpeechOutputRole.AuditoryPreview -> AudioRouteDecision(
                route = AudioOutputRoute.HeadphonesOrEarpiece,
                duckAudio = false,
                requiresRouteOverride = true,
            )
            SpeechOutputRole.PrimaryMessage -> AudioRouteDecision(
                route = AudioOutputRoute.Speaker,
                duckAudio = false,
                requiresRouteOverride = true,
            )
        }
    }
}

/**
 * Platform seam for querying audio output capabilities and applying/restoring per-utterance
 * audio routing overrides.
 */
interface SpeechAudioRouter {
    fun currentCapabilities(): AudioOutputCapabilities
    fun prepareRoute(decision: AudioRouteDecision)
    fun restoreRoute()
}

object NoopSpeechAudioRouter : SpeechAudioRouter {
    override fun currentCapabilities(): AudioOutputCapabilities =
        AudioOutputCapabilities(hasHeadphonesOrEarpiece = false, hasSpeaker = true)

    override fun prepareRoute(decision: AudioRouteDecision) = Unit
    override fun restoreRoute() = Unit
}
