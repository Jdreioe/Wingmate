import Foundation
import Shared

/// Protocol seam around `Shared.AbbreviationFacade` so `AbbreviationsModel` can be
/// unit-tested with deterministic fakes.
protocol AbbreviationService {
    func list() async throws -> [Shared.AbbreviationEntry]
    func add(shortcut: String, expansion: String) async throws -> [Shared.AbbreviationEntry]
    func delete(shortcut: String) async throws -> [Shared.AbbreviationEntry]
}

struct SharedAbbreviationService: AbbreviationService {
    private let resolveFacade: () -> Shared.AbbreviationFacade

    init(resolveFacade: @escaping () -> Shared.AbbreviationFacade = { IosDiBridge().abbreviationFacade() }) {
        self.resolveFacade = resolveFacade
    }

    func list() async throws -> [Shared.AbbreviationEntry] { try await resolveFacade().list() }

    func add(shortcut: String, expansion: String) async throws -> [Shared.AbbreviationEntry] {
        try await resolveFacade().add(shortcut: shortcut, expansion: expansion)
    }

    func delete(shortcut: String) async throws -> [Shared.AbbreviationEntry] {
        try await resolveFacade().delete(shortcut: shortcut)
    }
}

/// Feature-scoped observable model for the Communicator's typing abbreviations (#410).
/// Changes run one after another, so a quick second change is never lost.
@MainActor
final class AbbreviationsModel: ObservableObject {
    @Published private(set) var entries: [Shared.AbbreviationEntry] = []
    @Published private(set) var errorMessage: String? = nil

    private let service: any AbbreviationService
    private let localize: (String) -> String
    private var lastTask: Task<Bool, Never>?

    init(
        service: any AbbreviationService = SharedAbbreviationService(),
        localize: @escaping (String) -> String = { NSLocalizedString($0, comment: "") }
    ) {
        self.service = service
        self.localize = localize
    }

    func load() async {
        _ = await enqueue(failureKey: "abbreviations.error.load_failed") { try await $0.list() }.value
    }

    @discardableResult
    func add(shortcut: String, expansion: String) -> Task<Bool, Never> {
        enqueue(failureKey: "abbreviations.error.save_failed") {
            try await $0.add(shortcut: shortcut, expansion: expansion)
        }
    }

    @discardableResult
    func delete(shortcut: String) -> Task<Bool, Never> {
        enqueue(failureKey: "abbreviations.error.save_failed") { try await $0.delete(shortcut: shortcut) }
    }

    private func enqueue(
        failureKey: String,
        _ operation: @escaping (any AbbreviationService) async throws -> [Shared.AbbreviationEntry]
    ) -> Task<Bool, Never> {
        let previous = lastTask
        let task = Task<Bool, Never> { [weak self] in
            _ = await previous?.value
            guard let self else { return false }
            do {
                self.entries = try await operation(self.service)
                self.errorMessage = nil
                return true
            } catch {
                if error.isNativeCancellation { return false }
                self.errorMessage = self.localize(failureKey)
                return false
            }
        }
        lastTask = task
        return task
    }
}
