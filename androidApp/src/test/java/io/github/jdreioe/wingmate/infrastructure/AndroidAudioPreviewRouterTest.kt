package io.github.jdreioe.wingmate.infrastructure

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import io.github.jdreioe.wingmate.domain.AudioOutputRoute
import io.github.jdreioe.wingmate.domain.AudioPreviewRoutingPolicy
import io.github.jdreioe.wingmate.domain.AudioRouteDecision
import io.github.jdreioe.wingmate.domain.SpeechOutputRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidAudioPreviewRouterTest {
    @Test
    fun `wired previews and spoken messages both use media on Android 9`() {
        val backend = FakeAndroidAudioBackend(
            sdkInt = Build.VERSION_CODES.P,
            devices = listOf(
                AndroidAudioOutputDevice(id = 1, type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER),
                AndroidAudioOutputDevice(id = 2, type = AudioDeviceInfo.TYPE_WIRED_HEADPHONES),
            ),
        )
        val router = AndroidAudioPreviewRouter(backend)

        val capabilities = router.currentCapabilities()
        assertTrue(capabilities.hasHeadphonesOrEarpiece)
        assertTrue(capabilities.hasSpeaker)

        val previewDecision = AudioPreviewRoutingPolicy.resolve(
            role = SpeechOutputRole.AuditoryPreview,
            routePreviewToHeadphones = true,
            capabilities = capabilities,
        )
        assertEquals(AudioOutputRoute.HeadphonesOrEarpiece, previewDecision.route)
        router.prepareRoute(previewDecision)
        assertFalse(router.hasActiveOverride())
        assertFalse(router.requiresRenderedSpeech(previewDecision))
        assertEquals(AudioAttributes.USAGE_MEDIA, router.audioAttributesUsageFor(previewDecision))
        assertEquals(1.0f, router.volumeFor(previewDecision), 0.001f)

        val speakerDecision = AudioPreviewRoutingPolicy.resolve(
            role = SpeechOutputRole.PrimaryMessage,
            routePreviewToHeadphones = true,
            capabilities = capabilities,
        )
        assertEquals(AudioOutputRoute.Speaker, speakerDecision.route)
        router.prepareRoute(speakerDecision)
        assertFalse(router.hasActiveOverride())
        assertEquals(0, backend.modeChanges)
        assertTrue(router.requiresRenderedSpeech(speakerDecision))
        assertFalse(backend.currentSpeakerphoneOn)
        assertEquals(AudioAttributes.USAGE_MEDIA, router.audioAttributesUsageFor(speakerDecision))
    }

    @Test
    fun `before Android 9 the speakerphone fallback restores the original mode`() {
        val backend = FakeAndroidAudioBackend(
            sdkInt = Build.VERSION_CODES.O_MR1,
            devices = listOf(
                AndroidAudioOutputDevice(id = 10, type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER),
                AndroidAudioOutputDevice(id = 20, type = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP),
            ),
        )
        val router = AndroidAudioPreviewRouter(backend)

        val speaker = AudioRouteDecision(AudioOutputRoute.Speaker)
        router.prepareRoute(speaker)
        assertFalse(router.requiresRenderedSpeech(speaker))
        assertEquals(AudioAttributes.USAGE_VOICE_COMMUNICATION, router.audioAttributesUsageFor(speaker))
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, backend.currentMode)
        assertTrue(backend.currentSpeakerphoneOn)

        router.restoreRoute()
        assertEquals(AudioManager.MODE_NORMAL, backend.currentMode)
        assertFalse(backend.currentSpeakerphoneOn)
    }

    @Test
    fun `bluetooth sco earpiece activates communication device for preview and restores cleanly`() {
        val backend = FakeAndroidAudioBackend(
            sdkInt = Build.VERSION_CODES.S,
            devices = listOf(
                AndroidAudioOutputDevice(id = 1, type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER),
                AndroidAudioOutputDevice(id = 7, type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO),
            ),
        )
        val router = AndroidAudioPreviewRouter(backend)

        val previewDecision = AudioRouteDecision(AudioOutputRoute.HeadphonesOrEarpiece)
        router.prepareRoute(previewDecision)

        assertTrue(router.hasActiveOverride())
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, backend.currentMode)
        assertEquals(7, backend.communicationDeviceId)
        assertEquals(AudioAttributes.USAGE_VOICE_COMMUNICATION, router.audioAttributesUsageFor(previewDecision))

        val message = AudioRouteDecision(AudioOutputRoute.Speaker)
        router.prepareRoute(message)
        assertEquals(AudioAttributes.USAGE_MEDIA, router.audioAttributesUsageFor(message))
        assertFalse(router.hasActiveOverride())
        assertEquals(AudioManager.MODE_NORMAL, backend.currentMode)
        assertEquals(null, backend.communicationDeviceId)
        router.restoreRoute()
        assertEquals(1, backend.clearCommunicationDeviceCalls)
    }

    @Test
    fun `selectable outputs list each connected device once with a key that survives reconnects`() {
        fun outputs(a2dpId: Int, sdk: Int = Build.VERSION_CODES.S) = AndroidAudioPreviewRouter(
            FakeAndroidAudioBackend(
                sdkInt = sdk,
                devices = listOf(
                    AndroidAudioOutputDevice(id = 1, type = AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, name = "Pixel"),
                    AndroidAudioOutputDevice(id = 2, type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, name = "Pixel"),
                    AndroidAudioOutputDevice(id = 3, type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO, name = "Buds"),
                    AndroidAudioOutputDevice(id = a2dpId, type = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, name = "Buds"),
                ),
            ),
        ).selectableOutputs().map { it.key }

        assertEquals(listOf("${AudioDeviceInfo.TYPE_BLUETOOTH_A2DP}:Buds"), outputs(a2dpId = 4))
        assertEquals(outputs(a2dpId = 4), outputs(a2dpId = 9))
        assertTrue(outputs(a2dpId = 4, sdk = Build.VERSION_CODES.O).isEmpty())
    }

    @Test
    fun `choosing speaker or Bluetooth keeps media quality and leaves calls alone`() {
        val backend = FakeAndroidAudioBackend(
            sdkInt = Build.VERSION_CODES.S,
            devices = listOf(
                AndroidAudioOutputDevice(id = 1, type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER),
                AndroidAudioOutputDevice(id = 2, type = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, name = "Buds"),
            ),
        )
        val router = AndroidAudioPreviewRouter(backend)
        fun decide(output: String) = AudioPreviewRoutingPolicy.resolve(
            SpeechOutputRole.PrimaryMessage, false, router.currentCapabilities(), output,
        )

        val speaker = decide("speaker")
        assertEquals(AudioOutputRoute.Speaker, speaker.route)
        router.prepareRoute(speaker)
        assertEquals(AudioAttributes.USAGE_MEDIA, router.audioAttributesUsageFor(speaker))
        assertEquals(0, backend.modeChanges)
        assertEquals(null, backend.communicationDeviceId)
        router.preferredOutputDeviceFor(speaker)
        assertEquals(1, backend.requestedOutputId)

        val device = decide(router.selectableOutputs().single().key)
        router.prepareRoute(device)
        assertTrue(router.requiresRenderedSpeech(device))
        assertEquals(0, backend.modeChanges)
        assertEquals(AudioAttributes.USAGE_MEDIA, router.audioAttributesUsageFor(device))

        router.preferredOutputDeviceFor(device)
        assertEquals(2, backend.requestedOutputId)

        backend.currentMode = AudioManager.MODE_IN_CALL
        assertEquals(AudioOutputRoute.SystemDefault, decide("speaker").route)
    }

    @Test
    fun `phone without connected headphones ignores built-in handset receiver and ducks preview cleanly`() {
        val backend = FakeAndroidAudioBackend(
            sdkInt = Build.VERSION_CODES.S,
            devices = listOf(
                AndroidAudioOutputDevice(id = 1, type = AudioDeviceInfo.TYPE_BUILTIN_EARPIECE),
                AndroidAudioOutputDevice(id = 2, type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER),
            ),
        )
        val router = AndroidAudioPreviewRouter(backend)

        val capabilities = router.currentCapabilities()
        assertFalse(capabilities.hasHeadphonesOrEarpiece)
        assertTrue(capabilities.hasSpeaker)

        val previewDecision = AudioPreviewRoutingPolicy.resolve(
            role = SpeechOutputRole.AuditoryPreview,
            routePreviewToHeadphones = true,
            capabilities = capabilities,
        )
        assertEquals(AudioOutputRoute.SystemDefault, previewDecision.route)
        assertTrue(previewDecision.duckAudio)

        router.prepareRoute(previewDecision)
        assertFalse(router.hasActiveOverride())
        assertEquals(0, backend.modeChanges)
        assertEquals(AndroidAudioPreviewRouter.PREVIEW_DUCKED_VOLUME, router.volumeFor(previewDecision), 0.001f)
    }
}

private class FakeAndroidAudioBackend(
    override val sdkInt: Int,
    private val devices: List<AndroidAudioOutputDevice>,
) : AndroidAudioBackend {
    var currentMode: Int = AudioManager.MODE_NORMAL
    var currentSpeakerphoneOn: Boolean = false
    var communicationDeviceId: Int? = null
    var clearCommunicationDeviceCalls: Int = 0
    var modeChanges: Int = 0
    var requestedOutputId: Int? = null

    override fun findPlatformDevice(deviceId: Int): AudioDeviceInfo? {
        requestedOutputId = deviceId
        return null
    }

    override fun availableOutputDevices(): List<AndroidAudioOutputDevice> = devices

    override fun getMode(): Int = currentMode

    override fun setMode(mode: Int) {
        currentMode = mode
        modeChanges++
    }

    override fun isSpeakerphoneOn(): Boolean = currentSpeakerphoneOn

    override fun setSpeakerphoneOn(on: Boolean) {
        currentSpeakerphoneOn = on
    }

    override fun setCommunicationDevice(deviceId: Int): Boolean {
        communicationDeviceId = deviceId
        return true
    }

    override fun clearCommunicationDevice() {
        communicationDeviceId = null
        clearCommunicationDeviceCalls++
    }
}
