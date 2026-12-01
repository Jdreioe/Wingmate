import XCTest
@testable import Wingmate

@MainActor
final class CallAudioManagerTests: XCTestCase {
    func testPermissionStatesMapToExpectedStatusAndRouterSync() {
        let backend = FakeCallAudioBackend(permission: .serviceDisabled, available: false)
        var syncedStates: [(Bool, Bool)] = []
        let manager = CallAudioManager(backend: backend) { granted, available in
            syncedStates.append((granted, available))
        }

        XCTAssertEqual(manager.status, .serviceDisabled)
        XCTAssertFalse(manager.isPermissionGranted)
        XCTAssertFalse(manager.isSpeakingIntoCall)
        XCTAssertEqual(syncedStates.last?.0, false)
        XCTAssertEqual(syncedStates.last?.1, false)

        backend.permission = .undetermined
        manager.refresh()
        XCTAssertEqual(manager.status, .permissionRequired)

        backend.permission = .denied
        manager.refresh()
        XCTAssertEqual(manager.status, .permissionDenied)

        backend.permission = .granted
        backend.available = false
        manager.refresh()
        XCTAssertEqual(manager.status, .ready)
        XCTAssertTrue(manager.isPermissionGranted)
        XCTAssertFalse(manager.isSpeakingIntoCall)
        XCTAssertEqual(syncedStates.last?.0, true)
        XCTAssertEqual(syncedStates.last?.1, false)

        backend.available = true
        manager.refresh()
        XCTAssertEqual(manager.status, .inCall)
        XCTAssertTrue(manager.isSpeakingIntoCall)
        XCTAssertEqual(syncedStates.last?.0, true)
        XCTAssertEqual(syncedStates.last?.1, true)
    }

    func testUnsupportedIosNeverReportsGrantedOrInCall() {
        let backend = FakeCallAudioBackend(permission: .unsupportedIos, available: true)
        let manager = CallAudioManager(backend: backend) { _, _ in }

        XCTAssertEqual(manager.status, .unsupportedIos)
        XCTAssertFalse(manager.isPermissionGranted)
        XCTAssertFalse(manager.isSpeakingIntoCall)
    }

    func testRequestPermissionTransitionsFromRequiredToReadyOrInCall() async {
        let backend = FakeCallAudioBackend(permission: .undetermined, available: false)
        backend.nextRequestResult = .granted
        backend.available = true
        var syncedStates: [(Bool, Bool)] = []
        let manager = CallAudioManager(backend: backend) { granted, available in
            syncedStates.append((granted, available))
        }

        XCTAssertEqual(manager.status, .permissionRequired)

        await manager.requestPermission()

        XCTAssertEqual(backend.requestPermissionCalls, 1)
        XCTAssertEqual(manager.status, .inCall)
        XCTAssertFalse(manager.isRequestingPermission)
        XCTAssertEqual(syncedStates.last?.0, true)
        XCTAssertEqual(syncedStates.last?.1, true)
    }

    func testOpenSystemSettingsDelegatesToBackend() async {
        let backend = FakeCallAudioBackend(permission: .serviceDisabled, available: false)
        let manager = CallAudioManager(backend: backend) { _, _ in }

        await manager.openSystemSettings()

        XCTAssertEqual(backend.openSettingsCalls, 1)
    }

    func testAvailabilityNotificationUpdatesInCallStatusLive() async {
        let backend = FakeCallAudioBackend(permission: .granted, available: false)
        var syncedStates: [(Bool, Bool)] = []
        let manager = CallAudioManager(backend: backend) { granted, available in
            syncedStates.append((granted, available))
        }

        XCTAssertEqual(manager.status, .ready)

        backend.emitAvailability(true)
        await Task.yield()
        await Task.yield()

        XCTAssertEqual(manager.status, .inCall)
        XCTAssertEqual(syncedStates.last?.0, true)
        XCTAssertEqual(syncedStates.last?.1, true)

        backend.emitAvailability(false)
        await Task.yield()
        await Task.yield()

        XCTAssertEqual(manager.status, .ready)
        XCTAssertEqual(syncedStates.last?.0, true)
        XCTAssertEqual(syncedStates.last?.1, false)
    }
}

private final class FakeCallAudioBackend: CallAudioBackend {
    var permission: CallAudioPermission
    var available: Bool
    var nextRequestResult: CallAudioPermission?
    var requestPermissionCalls = 0
    var openSettingsCalls = 0
    var stoppedObservers = 0
    private var observerCallback: (@Sendable (Bool) -> Void)?

    init(permission: CallAudioPermission, available: Bool) {
        self.permission = permission
        self.available = available
    }

    func currentPermission() -> CallAudioPermission {
        permission
    }

    func isMicrophoneInjectionAvailable() -> Bool {
        available
    }

    func requestPermission() async -> CallAudioPermission {
        requestPermissionCalls += 1
        let resolved = nextRequestResult ?? permission
        permission = resolved
        return resolved
    }

    func openSystemSettings() async throws {
        openSettingsCalls += 1
    }

    func observeAvailabilityChanges(_ onChange: @escaping @Sendable (Bool) -> Void) -> NSObjectProtocol? {
        observerCallback = onChange
        return NSObject()
    }

    func stopObserving(_ token: NSObjectProtocol) {
        stoppedObservers += 1
        observerCallback = nil
    }

    func emitAvailability(_ value: Bool) {
        available = value
        observerCallback?(value)
    }
}
