import Foundation
import Shared

/// Protocol seam around `Shared.MessageStatsFacade` so `MessageStatsModel` can be unit-tested.
protocol MessageStatsService {
    func preferences() async throws -> Shared.MessageStatsPreferences
    func setEnabled(_ enabled: Bool) async throws
    func setIncludeText(_ include: Bool) async throws
    func report(dayCount: Int32, utcOffsetMillis: Int64) async throws -> Shared.MessageStatsReport
    func export(includeText: Bool) async throws -> String
    func deleteAll() async throws
}

struct SharedMessageStatsService: MessageStatsService {
    private var facade: Shared.MessageStatsFacade { IosDiBridge().messageStatsFacade() }

    func preferences() async throws -> Shared.MessageStatsPreferences { try await facade.preferences() }
    func setEnabled(_ enabled: Bool) async throws { try await facade.setEnabled(enabled: enabled) }
    func setIncludeText(_ include: Bool) async throws { try await facade.setIncludeText(include: include) }
    func report(dayCount: Int32, utcOffsetMillis: Int64) async throws -> Shared.MessageStatsReport {
        try await facade.report(dayCount: dayCount, utcOffsetMillis: utcOffsetMillis)
    }
    func export(includeText: Bool) async throws -> String { try await facade.export(includeText: includeText) }
    func deleteAll() async throws { try await facade.deleteAll() }
}

/// State of the Stats page. Lives only while the page is open, so it costs nothing otherwise.
@MainActor
final class MessageStatsModel: ObservableObject {
    enum Notice: Equatable {
        case failed, exported, exportFailed
    }

    /// Nil until loaded; an off switch before then would be a guess.
    @Published private(set) var enabled: Bool?
    @Published private(set) var includeText = true
    @Published private(set) var report: Shared.MessageStatsReport?
    @Published private(set) var dayCount = 7
    @Published var notice: Notice?

    private let service: any MessageStatsService
    private let temporaryDirectory: URL

    init(
        service: any MessageStatsService = SharedMessageStatsService(),
        temporaryDirectory: URL = FileManager.default.temporaryDirectory
    ) {
        self.service = service
        self.temporaryDirectory = temporaryDirectory
    }

    static func exportFilename(on date: Date = .now) -> String {
        exportFilenamePrefix + date.formatted(.iso8601.year().month().day())
    }

    private static let exportFilenamePrefix = "wingmate-stats-"

    /// The system's save sheet writes the export to a temporary file first and leaves it there when
    /// cancelled. It can hold everything the Communicator wrote, so it must not outlive the sheet.
    func removeTemporaryExports() {
        let files = FileManager.default.enumerator(at: temporaryDirectory, includingPropertiesForKeys: nil)
        let exports = (files?.compactMap { $0 as? URL } ?? [])
            .filter { $0.lastPathComponent.hasPrefix(Self.exportFilenamePrefix) }
        for export in exports { try? FileManager.default.removeItem(at: export) }
    }

    func refresh() async {
        do {
            let preferences = try await service.preferences()
            enabled = preferences.enabled
            includeText = preferences.includeText
            let requested = dayCount
            let loaded = try await service.report(
                dayCount: Int32(requested),
                utcOffsetMillis: Int64(TimeZone.current.secondsFromGMT()) * 1000
            )
            // A newer period may have been chosen while this one loaded.
            if requested == dayCount { report = loaded }
        } catch is CancellationError {
        } catch {
            notice = .failed
        }
    }

    func selectPeriod(_ days: Int) async {
        dayCount = days
        await refresh()
    }

    func setEnabled(_ value: Bool) async { await change { try await $0.setEnabled(value) } }
    func setIncludeText(_ value: Bool) async {
        if !value { removeTemporaryExports() }
        await change { try await $0.setIncludeText(value) }
    }
    func deleteAll() async {
        removeTemporaryExports()
        await change { try await $0.deleteAll() }
    }

    func export(includeText: Bool) async -> String? {
        notice = nil
        do {
            return try await service.export(includeText: includeText)
        } catch {
            notice = .exportFailed
            return nil
        }
    }

    private func change(_ action: (any MessageStatsService) async throws -> Void) async {
        notice = nil
        do {
            try await action(service)
            await refresh()
        } catch {
            await refresh()
            notice = .failed
        }
    }
}
