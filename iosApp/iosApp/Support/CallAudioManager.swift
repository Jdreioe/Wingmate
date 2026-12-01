import Foundation
import AVFAudio
import Accessibility

/// Permission and availability states for iOS "Add Audio in Calls" (iOS 18.2+, #436).
enum CallAudioPermission: Equatable {
    case unsupportedIos
    case serviceDisabled
    case undetermined
    case denied
    case granted
}

/// User-facing status of speaking Wingmate's audio into active calls and calling apps.
enum CallAudioStatus: Equatable {
    case unsupportedIos
    case serviceDisabled
    case permissionRequired
    case permissionDenied
    case ready
    case inCall
}

/// Thin seam over `AVAudioApplication`, `AVAudioSession`, and `AccessibilitySettings` so
/// `CallAudioManager` can be unit-tested deterministically without hardware or an active call.
protocol CallAudioBackend: AnyObject {
    func currentPermission() -> CallAudioPermission
    func isMicrophoneInjectionAvailable() -> Bool
    func requestPermission() async -> CallAudioPermission
    func openSystemSettings() async throws
    func observeAvailabilityChanges(_ onChange: @escaping @Sendable (Bool) -> Void) -> NSObjectProtocol?
    func stopObserving(_ token: NSObjectProtocol)
}

final class SystemCallAudioBackend: CallAudioBackend {
    private let session: AVAudioSession
    private let notificationCenter: NotificationCenter

    init(
        session: AVAudioSession = .sharedInstance(),
        notificationCenter: NotificationCenter = .default
    ) {
        self.session = session
        self.notificationCenter = notificationCenter
    }

    func currentPermission() -> CallAudioPermission {
        guard #available(iOS 18.2, *) else { return .unsupportedIos }
        return Self.mapPermission(AVAudioApplication.shared.microphoneInjectionPermission)
    }

    func isMicrophoneInjectionAvailable() -> Bool {
        guard #available(iOS 18.2, *) else { return false }
        return session.isMicrophoneInjectionAvailable
    }

    func requestPermission() async -> CallAudioPermission {
        guard #available(iOS 18.2, *) else { return .unsupportedIos }
        let result = await AVAudioApplication.requestMicrophoneInjectionPermission()
        return Self.mapPermission(result)
    }

    func openSystemSettings() async throws {
        guard #available(iOS 18.2, *) else { return }
        try await AccessibilitySettings.openSettings(for: .allowAppsToAddAudioToCalls)
    }

    func observeAvailabilityChanges(_ onChange: @escaping @Sendable (Bool) -> Void) -> NSObjectProtocol? {
        guard #available(iOS 18.2, *) else { return nil }
        return notificationCenter.addObserver(
            forName: AVAudioSession.microphoneInjectionCapabilitiesChangeNotification,
            object: nil,
            queue: .main
        ) { notification in
            let available = notification.userInfo?[AVAudioSessionMicrophoneInjectionIsAvailableKey] as? Bool ?? false
            onChange(available)
        }
    }

    func stopObserving(_ token: NSObjectProtocol) {
        notificationCenter.removeObserver(token)
    }

    @available(iOS 18.2, *)
    private static func mapPermission(
        _ raw: AVAudioApplication.MicrophoneInjectionPermission
    ) -> CallAudioPermission {
        switch raw {
        case .serviceDisabled:
            return .serviceDisabled
        case .undetermined:
            return .undetermined
        case .denied:
            return .denied
        case .granted:
            return .granted
        @unknown default:
            return .serviceDisabled
        }
    }
}

/// Tracks iOS "Add Audio in Calls" permission and live call availability (#436) and keeps
/// `IosAudioSessionRouter` synchronized so committed speech injects into Phone, FaceTime, and
/// VoIP apps while private auditory-fishing previews stay local.
@MainActor
final class CallAudioManager: ObservableObject {
    @Published private(set) var status: CallAudioStatus = .unsupportedIos
    @Published private(set) var isRequestingPermission: Bool = false

    private let backend: any CallAudioBackend
    private let onStateChanged: (_ granted: Bool, _ callAvailable: Bool) -> Void
    private var availabilityObserver: NSObjectProtocol?

    var isSpeakingIntoCall: Bool {
        status == .inCall
    }

    var isPermissionGranted: Bool {
        status == .ready || status == .inCall
    }

    init(
        backend: any CallAudioBackend = SystemCallAudioBackend(),
        onStateChanged: @escaping (_ granted: Bool, _ callAvailable: Bool) -> Void = { granted, callAvailable in
            IosAudioSessionRouter.shared.updateCallAudioState(granted: granted, callAvailable: callAvailable)
        }
    ) {
        self.backend = backend
        self.onStateChanged = onStateChanged

        availabilityObserver = backend.observeAvailabilityChanges { [weak self] available in
            Task { @MainActor [weak self] in
                self?.handleAvailabilityChange(available)
            }
        }
        refresh()
    }

    deinit {
        if let observer = availabilityObserver {
            backend.stopObserving(observer)
        }
    }

    func refresh() {
        let permission = backend.currentPermission()
        let available = permission == .granted ? backend.isMicrophoneInjectionAvailable() : false
        apply(permission: permission, callAvailable: available)
    }

    func requestPermission() async {
        guard !isRequestingPermission else { return }
        isRequestingPermission = true
        defer { isRequestingPermission = false }

        let permission = await backend.requestPermission()
        let available = permission == .granted ? backend.isMicrophoneInjectionAvailable() : false
        apply(permission: permission, callAvailable: available)
    }

    func openSystemSettings() async {
        do {
            try await backend.openSystemSettings()
        } catch {
            // Best effort: the Settings app may be restricted or unavailable in tests.
        }
    }

    private func handleAvailabilityChange(_ available: Bool) {
        let permission = backend.currentPermission()
        apply(permission: permission, callAvailable: permission == .granted && available)
    }

    private func apply(permission: CallAudioPermission, callAvailable: Bool) {
        let nextStatus: CallAudioStatus
        switch permission {
        case .unsupportedIos:
            nextStatus = .unsupportedIos
        case .serviceDisabled:
            nextStatus = .serviceDisabled
        case .undetermined:
            nextStatus = .permissionRequired
        case .denied:
            nextStatus = .permissionDenied
        case .granted:
            nextStatus = callAvailable ? .inCall : .ready
        }

        if status != nextStatus {
            status = nextStatus
        }
        onStateChanged(permission == .granted, permission == .granted && callAvailable)
    }
}
