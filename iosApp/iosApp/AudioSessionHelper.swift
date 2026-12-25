import Foundation
import AVFAudio
import Shared

/// Platform-version-safe representation of `AVAudioSession.MicrophoneInjectionMode`.
enum AudioMicrophoneInjectionPreference: Equatable {
    case none
    case spokenAudio
}

/// Thin seam over `AVAudioSession` so iOS audio-preview routing can be unit-tested without hardware.
protocol AudioSessionBackend {
    var currentOutputPortTypes: [AVAudioSession.Port] { get }
    var currentCategory: AVAudioSession.Category { get }
    func setCategory(
        _ category: AVAudioSession.Category,
        mode: AVAudioSession.Mode,
        options: AVAudioSession.CategoryOptions
    ) throws
    func overrideOutputAudioPort(_ portOverride: AVAudioSession.PortOverride) throws
    func setActive(_ active: Bool, options: AVAudioSession.SetActiveOptions) throws
    func setPreferredMicrophoneInjection(_ preference: AudioMicrophoneInjectionPreference) throws
}

final class SystemAudioSessionBackend: AudioSessionBackend {
    private let session: AVAudioSession

    init(session: AVAudioSession = .sharedInstance()) {
        self.session = session
    }

    var currentOutputPortTypes: [AVAudioSession.Port] {
        session.currentRoute.outputs.map(\.portType)
    }

    var currentCategory: AVAudioSession.Category {
        session.category
    }

    func setCategory(
        _ category: AVAudioSession.Category,
        mode: AVAudioSession.Mode,
        options: AVAudioSession.CategoryOptions
    ) throws {
        try session.setCategory(category, mode: mode, options: options)
    }

    func overrideOutputAudioPort(_ portOverride: AVAudioSession.PortOverride) throws {
        try session.overrideOutputAudioPort(portOverride)
    }

    func setActive(_ active: Bool, options: AVAudioSession.SetActiveOptions) throws {
        try session.setActive(active, options: options)
    }

    func setPreferredMicrophoneInjection(_ preference: AudioMicrophoneInjectionPreference) throws {
        guard #available(iOS 18.2, *) else { return }
        let mode: AVAudioSession.MicrophoneInjectionMode = preference == .spokenAudio ? .spokenAudio : .none
        try session.setPreferredMicrophoneInjectionMode(mode)
    }
}

/// iOS `SpeechAudioRouter` backed by `AVAudioSession` (#406, #436).
///
/// Keeps standard `.playback` untouched when the preference is disabled or when only a single
/// audio output exists. When headphones/earpiece and the built-in speaker are both available and
/// the Communicator enables private preview routing, previews stay on headphones/earpiece while
/// primary spoken Messages override output to the speaker, restoring cleanly after each utterance.
///
/// When "Add Audio in Calls" is granted (iOS 18.2+), primary spoken Messages set preferred
/// microphone injection to `.spokenAudio` and mix cleanly with active Phone, FaceTime, and VoIP
/// calls, while private auditory-fishing previews always force `.none` so previews never leak
/// into a call.
final class IosAudioSessionRouter: NSObject, SpeechAudioRouter {
    static let shared = IosAudioSessionRouter(
        isPowerSavingProvider: { IosDiBridge().isPowerSavingActive() }
    )
    static let duckedPreviewVolume: Float = 0.55

    static let privateOutputPortTypes: Set<AVAudioSession.Port> = [
        .headphones,
        .bluetoothA2DP,
        .bluetoothHFP,
        .bluetoothLE,
        .usbAudio,
    ]

    private let backend: any AudioSessionBackend
    private let hasBuiltInSpeaker: Bool
    private let dispatchOffMainThread: Bool
    private let isPowerSavingProvider: () -> Bool
    private let idleDeactivationDelayProvider: (Bool) -> TimeInterval
    private let idleDeactivationQueue: DispatchQueue
    private let lock = NSLock()
    private var routeModified = false
    private var callAudioGranted = false
    private var callAudioAvailable = false
    private var privatePreviewActive = false
    private var mixWithOthersActive = false
    private var sessionActive = false
    private var idleDeactivationWorkItem: DispatchWorkItem?

    init(
        backend: any AudioSessionBackend = SystemAudioSessionBackend(),
        hasBuiltInSpeaker: Bool = true,
        dispatchOffMainThread: Bool = true,
        isPowerSavingProvider: @escaping () -> Bool = { ProcessInfo.processInfo.isLowPowerModeEnabled },
        idleDeactivationDelayProvider: ((Bool) -> TimeInterval)? = nil,
        idleDeactivationQueue: DispatchQueue = DispatchQueue.global(qos: .utility)
    ) {
        self.backend = backend
        self.hasBuiltInSpeaker = hasBuiltInSpeaker
        self.dispatchOffMainThread = dispatchOffMainThread
        self.isPowerSavingProvider = isPowerSavingProvider
        self.idleDeactivationDelayProvider = idleDeactivationDelayProvider ?? { powerSaving in
            Double(PowerSavingPolicy.shared.audioSessionIdleDeactivationMillis(powerSaving: powerSaving)) / 1_000.0
        }
        self.idleDeactivationQueue = idleDeactivationQueue
        super.init()
    }

    /// Synchronizes iOS "Add Audio in Calls" state from `CallAudioManager` (#436).
    func updateCallAudioState(granted: Bool, callAvailable: Bool) {
        runSessionWork {
            self.lock.lock()
            self.callAudioGranted = granted
            self.callAudioAvailable = granted && callAvailable
            let suppressInjection = self.privatePreviewActive
            self.lock.unlock()

            let targetPreference: AudioMicrophoneInjectionPreference =
                (granted && !suppressInjection) ? .spokenAudio : .none
            do {
                try self.backend.setPreferredMicrophoneInjection(targetPreference)
            } catch {
                // Best effort: system may reject before a session is configured or on simulator.
            }
        }
    }

    func currentCapabilities() -> AudioOutputCapabilities {
        let outputs = backend.currentOutputPortTypes
        let hasPrivate = outputs.contains { Self.privateOutputPortTypes.contains($0) }
        let hasSpeaker = hasBuiltInSpeaker || outputs.contains(.builtInSpeaker)
        return AudioOutputCapabilities(
            hasHeadphonesOrEarpiece: hasPrivate,
            hasSpeaker: hasSpeaker,
            // The current route can still show the speaker right after an earlier override ends, so
            // a chosen speaker is always applied rather than trusting this snapshot.
            hasExternalOutput: true
        )
    }

    func prepareRoute(decision: AudioRouteDecision) {
        applyRoute(decision)
    }

    func restoreRoute() {
        runSessionWork {
            self.lock.lock()
            let shouldRestore = self.routeModified || self.privatePreviewActive
            self.routeModified = false
            self.privatePreviewActive = false
            let callGranted = self.callAudioGranted
            let inCall = self.callAudioAvailable
            self.lock.unlock()

            if shouldRestore {
                do {
                    try self.backend.overrideOutputAudioPort(.none)
                    try self.backend.setCategory(
                        .playback,
                        mode: .default,
                        options: inCall ? [.mixWithOthers] : []
                    )
                    self.setMixWithOthersActive(inCall)
                    self.applyMicrophoneInjection(callGranted ? .spokenAudio : .none)
                    try self.backend.setActive(true, options: [])
                    self.markSessionActive()
                } catch {
                    print("AudioSessionHelper restore error: \(error.localizedDescription)")
                }
            }
            self.scheduleIdleDeactivation()
        }
    }

    func activate(for decision: AudioRouteDecision) {
        if decision.requiresRouteOverride || decision.duckAudio {
            applyRoute(decision)
        } else {
            activateDefaultPlayback(respectActiveOverride: false)
        }
    }

    func activateDefaultPlayback(respectActiveOverride: Bool = true) {
        runSessionWork {
            self.lock.lock()
            let isOverridden = self.routeModified
            let callGranted = self.callAudioGranted
            let inCall = self.callAudioAvailable
            let needsOptionReset = !inCall && self.mixWithOthersActive
            if !respectActiveOverride || !isOverridden {
                self.privatePreviewActive = false
            }
            self.idleDeactivationWorkItem?.cancel()
            self.idleDeactivationWorkItem = nil
            self.lock.unlock()

            if respectActiveOverride && isOverridden {
                return
            }

            do {
                if inCall {
                    try self.backend.setCategory(.playback, mode: .default, options: [.mixWithOthers])
                    self.setMixWithOthersActive(true)
                } else if self.backend.currentCategory != .playback || needsOptionReset {
                    try self.backend.setCategory(.playback, mode: .default, options: [])
                    self.setMixWithOthersActive(false)
                }
                self.applyMicrophoneInjection(callGranted ? .spokenAudio : .none)
                try self.backend.setActive(true, options: [])
                self.markSessionActive()
            } catch {
                print("AudioSessionHelper error: \(error.localizedDescription)")
            }
        }
    }

    var hasActiveOverride: Bool {
        lock.lock()
        defer { lock.unlock() }
        return routeModified
    }

    private func applyRoute(_ decision: AudioRouteDecision) {
        runSessionWork {
            let isPrivatePreview = decision.route == .headphonesorearpiece || decision.duckAudio
            self.lock.lock()
            let callGranted = self.callAudioGranted
            let inCall = self.callAudioAvailable
            self.privatePreviewActive = isPrivatePreview
            self.idleDeactivationWorkItem?.cancel()
            self.idleDeactivationWorkItem = nil
            self.lock.unlock()

            let injectionPreference: AudioMicrophoneInjectionPreference =
                (callGranted && !isPrivatePreview) ? .spokenAudio : .none

            do {
                if inCall {
                    // During an active call, keep `.playback` with `.mixWithOthers` so Wingmate
                    // never hijacks the call's audio route via `.playAndRecord`. Private previews
                    // stay local by forcing microphone injection off (`.none`).
                    let options: AVAudioSession.CategoryOptions = decision.duckAudio
                        ? [.mixWithOthers, .duckOthers]
                        : [.mixWithOthers]
                    try self.backend.setCategory(.playback, mode: .default, options: options)
                    try self.backend.overrideOutputAudioPort(.none)
                    self.setMixWithOthersActive(true)
                    self.applyMicrophoneInjection(injectionPreference)
                    try self.backend.setActive(true, options: [])
                    self.markSessionActive()
                    self.setRouteModified(isPrivatePreview || decision.requiresRouteOverride)
                    return
                }

                self.setMixWithOthersActive(false)

                switch decision.route {
                case .speaker:
                    // Only this category can force the speaker. Without `.allowBluetooth`, a connected
                    // headset is not switched to its call mode, which would delay every Message.
                    try self.backend.setCategory(
                        .playAndRecord,
                        mode: .default,
                        options: [.defaultToSpeaker, .allowBluetoothA2DP]
                    )
                    try self.backend.overrideOutputAudioPort(.speaker)
                    self.applyMicrophoneInjection(injectionPreference)
                    try self.backend.setActive(true, options: [])
                    self.markSessionActive()
                    self.setRouteModified(true)

                case .headphonesorearpiece:
                    let outputs = self.backend.currentOutputPortTypes
                    let isHfpOnly = outputs.contains(.bluetoothHFP) && !outputs.contains {
                        $0 == .headphones || $0 == .bluetoothA2DP || $0 == .bluetoothLE || $0 == .usbAudio
                    }
                    if isHfpOnly {
                        try self.backend.setCategory(.playAndRecord, mode: .default, options: [.allowBluetooth])
                    } else {
                        try self.backend.setCategory(.playback, mode: .default, options: [])
                    }
                    try self.backend.overrideOutputAudioPort(.none)
                    self.applyMicrophoneInjection(.none)
                    try self.backend.setActive(true, options: [])
                    self.markSessionActive()
                    self.setRouteModified(true)

                case .systemdefault:
                    if decision.duckAudio {
                        try self.backend.setCategory(.playback, mode: .default, options: [.duckOthers])
                        try self.backend.overrideOutputAudioPort(.none)
                        self.applyMicrophoneInjection(.none)
                        try self.backend.setActive(true, options: [])
                        self.markSessionActive()
                        self.setRouteModified(true)
                    } else {
                        if self.backend.currentCategory != .playback {
                            try self.backend.setCategory(.playback, mode: .default, options: [])
                        }
                        self.applyMicrophoneInjection(injectionPreference)
                        try self.backend.setActive(true, options: [])
                        self.markSessionActive()
                    }

                default:
                    if self.backend.currentCategory != .playback {
                        try self.backend.setCategory(.playback, mode: .default, options: [])
                    }
                    self.applyMicrophoneInjection(injectionPreference)
                    try self.backend.setActive(true, options: [])
                    self.markSessionActive()
                }
            } catch {
                // Fall back gracefully to standard playback so speech never fails or drops.
                print("AudioSessionHelper route fallback: \(error.localizedDescription)")
                try? self.backend.overrideOutputAudioPort(.none)
                try? self.backend.setCategory(
                    .playback,
                    mode: .default,
                    options: inCall ? [.mixWithOthers] : []
                )
                self.applyMicrophoneInjection(injectionPreference)
                if (try? self.backend.setActive(true, options: [])) != nil {
                    self.markSessionActive()
                }
            }
        }
    }

    /// Releases the hardware audio DSP and Bluetooth audio link after speech has been idle.
    func deactivateIfIdle() {
        lock.lock()
        let shouldDeactivate = sessionActive && !callAudioAvailable
        if shouldDeactivate {
            sessionActive = false
            idleDeactivationWorkItem?.cancel()
            idleDeactivationWorkItem = nil
        }
        lock.unlock()
        guard shouldDeactivate else { return }
        try? backend.setActive(false, options: .notifyOthersOnDeactivation)
    }

    private func markSessionActive() {
        lock.lock()
        sessionActive = true
        lock.unlock()
    }

    private func scheduleIdleDeactivation() {
        let delay = max(0, idleDeactivationDelayProvider(isPowerSavingProvider()))
        lock.lock()
        idleDeactivationWorkItem?.cancel()
        if !sessionActive || callAudioAvailable {
            idleDeactivationWorkItem = nil
            lock.unlock()
            return
        }
        let work = DispatchWorkItem { [weak self] in
            self?.deactivateIfIdle()
        }
        idleDeactivationWorkItem = work
        lock.unlock()
        idleDeactivationQueue.asyncAfter(deadline: .now() + delay, execute: work)
    }

    private func applyMicrophoneInjection(_ preference: AudioMicrophoneInjectionPreference) {
        try? backend.setPreferredMicrophoneInjection(preference)
    }

    private func setRouteModified(_ value: Bool) {
        lock.lock()
        routeModified = value
        lock.unlock()
    }

    private func setMixWithOthersActive(_ value: Bool) {
        lock.lock()
        mixWithOthersActive = value
        lock.unlock()
    }

    // Activate the playback session off the main thread. On macOS (iOS-on-Mac / Catalyst),
    // AVAudioSession.setActive on the main thread logs:
    //   SessionCore_macOS_Legacy.mm:822 This method can lead to UI unresponsiveness...
    // and can stall the UI. We run it on a background queue and wait so callers still
    // get a synchronous guarantee that activation finished before audio starts.
    private func runSessionWork(_ work: @escaping () -> Void) {
        guard dispatchOffMainThread && Thread.isMainThread else {
            work()
            return
        }
        let semaphore = DispatchSemaphore(value: 0)
        DispatchQueue.global(qos: .userInitiated).async {
            work()
            semaphore.signal()
        }
        semaphore.wait()
    }
}

enum AudioSessionHelper {
    static var duckedPreviewVolume: Float { IosAudioSessionRouter.duckedPreviewVolume }

    static func activatePlayback() {
        IosAudioSessionRouter.shared.activateDefaultPlayback(respectActiveOverride: true)
    }

    static func activate(for decision: AudioRouteDecision) {
        IosAudioSessionRouter.shared.activate(for: decision)
    }
}
