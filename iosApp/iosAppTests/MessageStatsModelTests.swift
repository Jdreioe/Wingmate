import XCTest
import Shared
@testable import Wingmate

@MainActor
final class MessageStatsModelTests: XCTestCase {
    func testLoadsPreferencesAndTheChosenPeriod() async {
        let service = FakeMessageStatsService()
        let model = MessageStatsModel(service: service)
        XCTAssertNil(model.enabled)

        await model.refresh()
        await model.selectPeriod(30)

        XCTAssertEqual(model.enabled, false)
        XCTAssertEqual(service.requestedDays, [7, 30])
        XCTAssertNotNil(model.report)
    }

    func testAFailedChangeShowsTheStoredChoice() async {
        let service = FakeMessageStatsService()
        let model = MessageStatsModel(service: service)
        await model.setEnabled(true)
        XCTAssertEqual(model.enabled, true)

        service.failChanges = true
        await model.setEnabled(false)

        XCTAssertEqual(model.enabled, true)
        XCTAssertEqual(model.notice, .failed)
    }

    func testExportPassesOnTheTextChoiceAndReportsFailure() async {
        let service = FakeMessageStatsService()
        let model = MessageStatsModel(service: service)
        let json = await model.export(includeText: false)
        XCTAssertEqual(json, "text:false")

        service.failChanges = true
        let failed = await model.export(includeText: true)
        XCTAssertNil(failed)
        XCTAssertEqual(model.notice, .exportFailed)
    }

    func testDeletingStatsAlsoRemovesTemporaryExports() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let nested = directory.appendingPathComponent("sheet")
        try FileManager.default.createDirectory(at: nested, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let export = nested.appendingPathComponent(MessageStatsModel.exportFilename() + ".json")
        let other = nested.appendingPathComponent("backup.json")
        try Data("{}".utf8).write(to: export)
        try Data("{}".utf8).write(to: other)

        await MessageStatsModel(service: FakeMessageStatsService(), temporaryDirectory: directory).deleteAll()

        XCTAssertFalse(FileManager.default.fileExists(atPath: export.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: other.path))
    }
}

private final class FakeMessageStatsService: MessageStatsService {
    private struct Failure: Error {}
    private var enabled = false
    private var includeText = true
    private(set) var requestedDays: [Int32] = []
    var failChanges = false

    func preferences() async throws -> Shared.MessageStatsPreferences {
        Shared.MessageStatsPreferences(enabled: enabled, includeText: includeText)
    }
    func setEnabled(_ enabled: Bool) async throws {
        if failChanges { throw Failure() }
        self.enabled = enabled
    }
    func setIncludeText(_ include: Bool) async throws { includeText = include }
    func report(dayCount: Int32, utcOffsetMillis: Int64) async throws -> Shared.MessageStatsReport {
        requestedDays.append(dayCount)
        return Shared.MessageStatsReport.companion.of(
            events: [], now: 0, utcOffsetMillis: utcOffsetMillis, dayCount: dayCount
        )
    }
    func export(includeText: Bool) async throws -> String {
        if failChanges { throw Failure() }
        return "text:\(includeText)"
    }
    func deleteAll() async throws {}
}
