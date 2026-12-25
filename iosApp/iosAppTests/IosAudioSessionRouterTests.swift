import XCTest
import AVFAudio
import Shared
@testable import Wingmate

final class IosAudioSessionRouterTests: XCTestCase {
    func testHeadphonesAndSpeakerExposeDualOutputsAndRoutePreviewVsMessage() {
        let backend = FakeAudioSessionBackend(outputs: [.bluetoothA2DP])
        let router = IosAudioSessionRouter(
            backend: backend,
            hasBuiltInSpeaker: true,
            dispatchOffMainThread: false
        )

        let capabilities = router.currentCapabilities()
        XCTAssertTrue(capabilities.hasHeadphonesOrEarpiece)
        XCTAssertTrue(capabilities.hasSpeaker)

        let previewDecision = AudioPreviewRoutingPolicy.shared.resolve(
            role: .auditorypreview,
            routePreviewToHeadphones: true,
            capabilities: capabilities,
            speechOutput: ""
        )
        router.prepareRoute(decision: previewDecision)
        XCTAssertEqual(backend.lastCategory, .playback)
        XCTAssertEqual(backend.lastOverride, .none)
        XCTAssertTrue(router.hasActiveOverride)

        let speakerDecision = AudioPreviewRoutingPolicy.shared.resolve(
            role: .primarymessage,
            routePreviewToHeadphones: true,
            capabilities: capabilities,
            speechOutput: ""
        )
        router.prepareRoute(decision: speakerDecision)
        XCTAssertEqual(backend.lastCategory, .playAndRecord)
        XCTAssertEqual(backend.lastOverride, .speaker)

        router.restoreRoute()
        XCTAssertFalse(router.hasActiveOverride)
        XCTAssertEqual(backend.lastCategory, .playback)
        XCTAssertEqual(backend.lastOverride, .none)
    }

    func testChosenSpeakerIsAppliedEvenWhenTheRouteAlreadyShowsTheSpeaker() {
        // Right after an override ends, iOS can still report the speaker while headphones are connected.
        let backend = FakeAudioSessionBackend(outputs: [.builtInSpeaker])
        let router = IosAudioSessionRouter(
            backend: backend,
            hasBuiltInSpeaker: true,
            dispatchOffMainThread: false
        )

        let decision = AudioPreviewRoutingPolicy.shared.resolve(
            role: .primarymessage,
            routePreviewToHeadphones: false,
            capabilities: router.currentCapabilities(),
            speechOutput: SpeechOutputSelection.shared.SPEAKER
        )
        router.prepareRoute(decision: decision)
        XCTAssertEqual(backend.lastOverride, .speaker)

        router.restoreRoute()
        XCTAssertEqual(backend.lastCategory, .playback)
        XCTAssertEqual(backend.lastOverride, .none)
    }

    func testSpeakerOnlySingleOutputFallbackDucksPreviewAndRestoresCleanly() {
        let backend = FakeAudioSessionBackend(outputs: [.builtInSpeaker])
        let router = IosAudioSessionRouter(
            backend: backend,
            hasBuiltInSpeaker: true,
            dispatchOffMainThread: false
        )

        let capabilities = router.currentCapabilities()
        XCTAssertFalse(capabilities.hasHeadphonesOrEarpiece)
        XCTAssertTrue(capabilities.hasSpeaker)

        let previewDecision = AudioPreviewRoutingPolicy.shared.resolve(
            role: .auditorypreview,
            routePreviewToHeadphones: true,
            capabilities: capabilities,
            speechOutput: ""
        )
        XCTAssertEqual(previewDecision.route, .systemdefault)
        XCTAssertTrue(previewDecision.duckAudio)

        router.prepareRoute(decision: previewDecision)
        XCTAssertEqual(backend.lastCategory, .playback)
        XCTAssertTrue(backend.lastOptions.contains(.duckOthers))
        XCTAssertEqual(backend.lastOverride, .none)

        router.restoreRoute()
        XCTAssertFalse(router.hasActiveOverride)
        XCTAssertEqual(backend.lastCategory, .playback)
        XCTAssertFalse(backend.lastOptions.contains(.duckOthers))
    }

    func testBluetoothHfpEarpieceUsesPlayAndRecordAllowBluetoothForPreview() {
        let backend = FakeAudioSessionBackend(outputs: [.bluetoothHFP])
        let router = IosAudioSessionRouter(
            backend: backend,
            hasBuiltInSpeaker: true,
            dispatchOffMainThread: false
        )

        router.prepareRoute(decision: AudioRouteDecision(
            route: .headphonesorearpiece,
            duckAudio: false,
            requiresRouteOverride: true, outputKey: ""
        ))

        XCTAssertEqual(backend.lastCategory, .playAndRecord)
        XCTAssertTrue(backend.lastOptions.contains(.allowBluetooth))
        XCTAssertEqual(backend.lastOverride, .none)
    }

    func testAudioSessionFailureFallsBackGracefullyWithoutCrashing() {
        let backend = FakeAudioSessionBackend(outputs: [.headphones])
        backend.failSpeakerOverride = true
        let router = IosAudioSessionRouter(
            backend: backend,
            hasBuiltInSpeaker: true,
            dispatchOffMainThread: false
        )

        router.prepareRoute(decision: AudioRouteDecision(
            route: .speaker,
            duckAudio: false,
            requiresRouteOverride: true, outputKey: ""
        ))

        XCTAssertEqual(backend.lastCategory, .playback)
        XCTAssertEqual(backend.lastOverride, .none)
    }

    func testActiveCallInjectsPrimarySpeechWithMixWithOthersAndBlocksPrivatePreviews() {
        let backend = FakeAudioSessionBackend(outputs: [.bluetoothA2DP])
        let router = IosAudioSessionRouter(
            backend: backend,
            hasBuiltInSpeaker: true,
            dispatchOffMainThread: false
        )

        router.updateCallAudioState(granted: true, callAvailable: true)
        XCTAssertEqual(backend.lastInjectionPreference, .spokenAudio)

        // Primary message during a call stays on `.playback` + `.mixWithOthers` + `.spokenAudio`
        // rather than switching to `.playAndRecord` + `.speaker`, so the call route is never disrupted.
        router.prepareRoute(decision: AudioRouteDecision(
            route: .speaker,
            duckAudio: false,
            requiresRouteOverride: true, outputKey: ""
        ))
        XCTAssertEqual(backend.lastCategory, .playback)
        XCTAssertTrue(backend.lastOptions.contains(.mixWithOthers))
        XCTAssertEqual(backend.lastOverride, .none)
        XCTAssertEqual(backend.lastInjectionPreference, .spokenAudio)

        // Private auditory-fishing preview MUST disable microphone injection so it stays local.
        router.prepareRoute(decision: AudioRouteDecision(
            route: .headphonesorearpiece,
            duckAudio: false,
            requiresRouteOverride: true, outputKey: ""
        ))
        XCTAssertEqual(backend.lastCategory, .playback)
        XCTAssertTrue(backend.lastOptions.contains(.mixWithOthers))
        XCTAssertEqual(backend.lastInjectionPreference, .none)

        // A live call-state update mid-preview must not leak `.spokenAudio` before `restoreRoute`.
        router.updateCallAudioState(granted: true, callAvailable: true)
        XCTAssertEqual(backend.lastInjectionPreference, .none)

        // Restoring after preview re-enables `.spokenAudio` for the next committed Message.
        router.restoreRoute()
        XCTAssertEqual(backend.lastInjectionPreference, .spokenAudio)
        XCTAssertTrue(backend.lastOptions.contains(.mixWithOthers))

        // Once the call ends, default playback clears `.mixWithOthers` while keeping `.spokenAudio` ready.
        router.updateCallAudioState(granted: true, callAvailable: false)
        router.activateDefaultPlayback(respectActiveOverride: false)
        XCTAssertEqual(backend.lastCategory, .playback)
        XCTAssertFalse(backend.lastOptions.contains(.mixWithOthers))
        XCTAssertEqual(backend.lastInjectionPreference, .spokenAudio)
    }

    func testDuckedPreviewDisablesMicrophoneInjectionAndRestoresIt() {
        let backend = FakeAudioSessionBackend(outputs: [.builtInSpeaker])
        let router = IosAudioSessionRouter(
            backend: backend,
            hasBuiltInSpeaker: true,
            dispatchOffMainThread: false
        )

        router.updateCallAudioState(granted: true, callAvailable: true)
        router.prepareRoute(decision: AudioRouteDecision(
            route: .systemdefault,
            duckAudio: true,
            requiresRouteOverride: false, outputKey: ""
        ))

        XCTAssertEqual(backend.lastInjectionPreference, .none)
        XCTAssertTrue(backend.lastOptions.contains(.duckOthers))
        XCTAssertTrue(backend.lastOptions.contains(.mixWithOthers))

        router.restoreRoute()
        XCTAssertEqual(backend.lastInjectionPreference, .spokenAudio)
        XCTAssertFalse(backend.lastOptions.contains(.duckOthers))
    }

    func testIdleDeactivationReleasesAudioSessionAfterSpeechEnds() {
        let backend = FakeAudioSessionBackend(outputs: [.builtInSpeaker])
        let deactivated = expectation(description: "audio session deactivated after idle grace period")
        backend.onSetActive = { active, options in
            if !active && options.contains(.notifyOthersOnDeactivation) {
                deactivated.fulfill()
            }
        }
        let router = IosAudioSessionRouter(
            backend: backend,
            hasBuiltInSpeaker: true,
            dispatchOffMainThread: false,
            isPowerSavingProvider: { true },
            idleDeactivationDelayProvider: { _ in 0.02 }
        )

        router.activateDefaultPlayback(respectActiveOverride: false)
        XCTAssertEqual(backend.lastActive, true)

        router.restoreRoute()
        wait(for: [deactivated], timeout: 1.0)
        XCTAssertEqual(backend.lastActive, false)
    }

    func testActiveCallPreventsIdleAudioSessionDeactivation() {
        let backend = FakeAudioSessionBackend(outputs: [.bluetoothA2DP])
        let router = IosAudioSessionRouter(
            backend: backend,
            hasBuiltInSpeaker: true,
            dispatchOffMainThread: false,
            isPowerSavingProvider: { true },
            idleDeactivationDelayProvider: { _ in 0.01 }
        )

        router.updateCallAudioState(granted: true, callAvailable: true)
        router.activateDefaultPlayback(respectActiveOverride: false)
        router.restoreRoute()
        router.deactivateIfIdle()

        XCTAssertEqual(backend.lastActive, true)
    }
}

private enum FakeAudioSessionError: Error {
    case overrideUnsupported
}

private final class FakeAudioSessionBackend: AudioSessionBackend {
    var currentOutputPortTypes: [AVAudioSession.Port]
    var currentCategory: AVAudioSession.Category = .playback
    var lastCategory: AVAudioSession.Category = .playback
    var lastOptions: AVAudioSession.CategoryOptions = []
    var lastOverride: AVAudioSession.PortOverride = .none
    var lastInjectionPreference: AudioMicrophoneInjectionPreference = .none
    var lastActive: Bool?
    var onSetActive: ((Bool, AVAudioSession.SetActiveOptions) -> Void)?
    var failSpeakerOverride = false

    init(outputs: [AVAudioSession.Port]) {
        self.currentOutputPortTypes = outputs
    }

    func setCategory(
        _ category: AVAudioSession.Category,
        mode: AVAudioSession.Mode,
        options: AVAudioSession.CategoryOptions
    ) throws {
        currentCategory = category
        lastCategory = category
        lastOptions = options
    }

    func overrideOutputAudioPort(_ portOverride: AVAudioSession.PortOverride) throws {
        if failSpeakerOverride && portOverride == .speaker {
            throw FakeAudioSessionError.overrideUnsupported
        }
        lastOverride = portOverride
    }

    func setActive(_ active: Bool, options: AVAudioSession.SetActiveOptions) throws {
        lastActive = active
        onSetActive?(active, options)
    }

    func setPreferredMicrophoneInjection(_ preference: AudioMicrophoneInjectionPreference) throws {
        lastInjectionPreference = preference
    }
}
