import Foundation
import Shared

/// Feature-scoped observable model for the Screens workspace: Screen library, Page navigation,
/// Grid cells/fields, Screen & Page editing, exports, predictions, and speech cache sync (#187).
@MainActor
final class ScreensModel: ObservableObject {
    @Published private(set) var isCreatingBoardSet: Bool = false
    /// A Screen file is being read and saved.
    @Published private(set) var isImportingBoardSet: Bool = false
    /// A starter vocabulary is downloading, which takes longer than creating a Screen.
    @Published private(set) var isDownloadingStarter: Bool = false
    @Published var boardSets: [BoardSetInfo] = []
    @Published var selectedBoardSetId: String? = nil
    @Published var selectedBoardId: String? = nil
    @Published var selectedBoard: Shared.ObfBoard? = nil {
        didSet { if oldValue != selectedBoard { boardLayoutRevision &+= 1 } }
    }
    @Published var loadedBoardCellsPageId: String? = nil
    @Published var boardCellsLoadFailedPageId: String? = nil
    /// Bumped whenever anything that positions Screen Buttons changes (board, cells, fields,
    /// keyguard spacing). A Touch Exit gesture captures it at render and rejects moves and lifts
    /// once the model has moved past the layout the Communicator was looking at.
    var boardLayoutRevision: Int = 0
    /// Bumped by every Page load so an older same-Page completion cannot overwrite a newer one.
    private var boardLoadGeneration: Int = 0
    @Published var boardCells: [BoardCellInfo] = [] {
        didSet { if oldValue != boardCells { boardLayoutRevision &+= 1 } }
    }
    @Published var boardFieldItems: [BoardFieldItem] = [] {
        didSet { if oldValue != boardFieldItems { boardLayoutRevision &+= 1 } }
    }
    @Published private(set) var selectedBoardKeyboardLayout: String? = nil
    @Published private(set) var selectedBoardUsesSpellingMode: Bool = false
    @Published private(set) var boardPredictionsByButtonId: [String: String] = [:]
    @Published var boardNamesById: [String: String] = [:]
    @Published var boardStatusMessage: String? = nil
    @Published private(set) var boardBackgroundImageUrl: String? = nil
    @Published private(set) var boardBackgroundImageFit: String = "Fill"
    @Published private(set) var resolvedBoardShowLabels: Bool? = nil
    @Published private(set) var resolvedBoardShowSymbols: Bool? = nil
    @Published private(set) var resolvedBoardLabelAtTop: Bool? = nil
    @Published private(set) var resolvedBoardShowMessageBar: Bool? = nil
    @Published private(set) var resolvedBoardShowSpeakButton: Bool? = nil
    @Published private(set) var resolvedBoardMessageBarActions: [String]? = nil
    @Published private(set) var resolvedBoardSpeechPolicy: String? = nil
    @Published private(set) var resolvedBoardActivationBehavior: String? = nil
    @Published private(set) var resolvedBoardReturnBehavior: String? = nil
    @Published var resolvedBoardCellGapDp: Int? = nil {
        didSet { if oldValue != resolvedBoardCellGapDp { boardLayoutRevision &+= 1 } }
    }
    @Published var resolvedBoardOuterMarginDp: Int? = nil {
        didSet { if oldValue != resolvedBoardOuterMarginDp { boardLayoutRevision &+= 1 } }
    }
    @Published private(set) var boardStack: [String] = []
    @Published private(set) var stayOnCurrentPage: Bool = false
    @Published private(set) var wordFinderGuidance: WordFinderGuidanceState? = nil

    let service: any ScreensService
    private let settings: AppSettingsModel
    let editingAccess: EditingAccessModel
    private let onSpeak: (String) -> Void
    private let onRememberButtonLooks: (String, [(buttonId: String, label: String?, vocalization: String?, imageUrl: String?)]) -> Void

    private var boardPredictionSubscription: (any CancellableSubscription)?
    var sentenceCachingTasks: [String: Task<Void, Never>] = [:]
    var lockToggleTask: Task<Void, Never>?
    private var speechCacheTask: Task<Void, Never>?
    private var boardSetsLoadTask: Task<Void, Never>?
    private(set) var hasLoadedBoardSets: Bool = false
    private var hasStartedConnectivityMonitor = false

    init(
        service: any ScreensService = SharedScreensService(),
        settings: AppSettingsModel,
        editingAccess: EditingAccessModel,
        onSpeak: @escaping (String) -> Void = { _ in },
        onRememberButtonLooks: @escaping (String, [(buttonId: String, label: String?, vocalization: String?, imageUrl: String?)]) -> Void = { _, _ in }
    ) {
        self.service = service
        self.settings = settings
        self.editingAccess = editingAccess
        self.onSpeak = onSpeak
        self.onRememberButtonLooks = onRememberButtonLooks
    }

    deinit {
        boardPredictionSubscription?.cancel()
        sentenceCachingTasks.values.forEach { $0.cancel() }
        lockToggleTask?.cancel()
        speechCacheTask?.cancel()
        boardSetsLoadTask?.cancel()
    }

    func cancelPendingTasks() {
        stopBoardPredictions()
        sentenceCachingTasks.values.forEach { $0.cancel() }
        sentenceCachingTasks.removeAll()
        lockToggleTask?.cancel()
        lockToggleTask = nil
        speechCacheTask?.cancel()
        speechCacheTask = nil
        boardSetsLoadTask?.cancel()
        boardSetsLoadTask = nil
    }

    // MARK: - Resolved Screen & Page State

    var boardShowLabels: Bool { resolvedBoardShowLabels ?? settings.showButtonLabels }
    var boardShowSymbols: Bool { resolvedBoardShowSymbols ?? settings.showButtonSymbols }
    var boardLabelAtTop: Bool { resolvedBoardLabelAtTop ?? settings.labelAtTop }
    var boardMessageBarVisible: Bool { resolvedBoardShowMessageBar ?? settings.boardShowMessageBar }
    var boardSpeakButtonVisible: Bool { resolvedBoardShowSpeakButton ?? settings.boardShowSpeakButton }

    /// The Screen's message bar buttons in order (`Speak`, `Hold`, `DeleteLast`, `Clear`).
    var boardMessageBarActions: [String] {
        resolvedBoardMessageBarActions ?? (settings.boardShowSpeakButton ? ["Speak"] : [])
    }

    var boardActivationBehavior: String { resolvedBoardActivationBehavior ?? "SpeakAndAdd" }
    var boardReturnBehavior: String { resolvedBoardReturnBehavior ?? "Stay" }

    var shouldSpeakSelectionImmediately: Bool {
        settings.shouldSpeakSelectionImmediately(
            resolvedBoardSpeechPolicy: resolvedBoardSpeechPolicy,
            activationBehavior: boardActivationBehavior
        )
    }

    var selectedBoardSet: BoardSetInfo? {
        guard let id = selectedBoardSetId else { return nil }
        return boardSets.first(where: { $0.id == id })
    }

    var selectedBoardSetLocked: Bool {
        selectedBoardSet?.isLocked ?? false
    }

    var canEditSelectedBoardSet: Bool {
        !selectedBoardSetLocked
    }

    var isKeyboardBoard: Bool {
        selectedBoardKeyboardLayout != nil
    }

    var canNavigateBoardBack: Bool { !boardStack.isEmpty }

    var isOnStartPage: Bool {
        guard let root = selectedBoardSet?.rootBoardId else { return true }
        return selectedBoardId == root
    }

    var canStayOnCurrentPage: Bool {
        service.canStayOnCurrentPage(
            behavior: boardReturnBehavior,
            currentBoardId: selectedBoardId,
            boardStack: boardStack,
            rootBoardId: selectedBoardSet?.rootBoardId ?? ""
        )
    }

    func toggleStayOnCurrentPage() {
        if stayOnCurrentPage {
            stayOnCurrentPage = false
        } else if canStayOnCurrentPage {
            stayOnCurrentPage = true
        }
    }

    func resetStayOnCurrentPage() {
        stayOnCurrentPage = false
    }

    // MARK: - Word Finder

    var guidedWordFinderButtonId: String? {
        wordFinderGuidance?.highlightedButtonId(for: selectedBoardId)
    }

    func findWords(query: String, includeHidden: Bool) async -> [WordFinderMatchInfo] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let boardSetId = selectedBoardSetId else { return [] }
        do {
            let matches = try await service.findWords(
                boardSetId: boardSetId,
                query: trimmed,
                currentBoardId: selectedBoardId,
                includeHidden: includeHidden
            )
            return matches.map { match in
                WordFinderMatchInfo(
                    targetBoardId: match.targetBoardId,
                    targetBoardName: match.targetBoardName,
                    buttonId: match.buttonId,
                    label: match.label,
                    vocalization: match.vocalization,
                    isHidden: match.isHidden,
                    startsFromRoot: match.startsFromRoot,
                    steps: match.steps.map { step in
                        WordFinderStepInfo(
                            boardId: step.boardId,
                            boardName: step.boardName,
                            buttonId: step.buttonId,
                            buttonLabel: step.buttonLabel,
                            targetBoardId: step.targetBoardId,
                            isHidden: step.isHidden
                        )
                    },
                    formattedPath: match.formattedPath
                )
            }
        } catch {
            return []
        }
    }

    func startWordFinderGuidance(_ match: WordFinderMatchInfo) async {
        guard !match.steps.isEmpty else {
            wordFinderGuidance = nil
            return
        }
        wordFinderGuidance = WordFinderGuidanceState(match: match, currentStepIndex: 0)
        if let entryBoardId = match.startingBoardId, entryBoardId != selectedBoardId {
            if match.startsFromRoot {
                await selectBoard(id: entryBoardId, resetStack: true)
            } else {
                await selectBoard(id: entryBoardId)
            }
        } else {
            syncWordFinderGuidance(for: selectedBoardId)
        }
    }

    func advanceWordFinderGuidanceIfMatching(boardId: String, buttonId: String) {
        guard var guidance = wordFinderGuidance,
              let step = guidance.currentStep,
              step.boardId == boardId,
              step.buttonId == buttonId else { return }
        let nextIndex = guidance.currentStepIndex + 1
        if nextIndex >= guidance.match.steps.count {
            wordFinderGuidance = nil
        } else {
            guidance.currentStepIndex = nextIndex
            wordFinderGuidance = guidance
        }
    }

    func stopWordFinderGuidance() {
        wordFinderGuidance = nil
    }

    func syncWordFinderGuidance(for boardId: String?) {
        guard let boardId, var guidance = wordFinderGuidance else { return }
        if let index = guidance.match.steps.firstIndex(where: { $0.boardId == boardId }),
           index != guidance.currentStepIndex {
            guidance.currentStepIndex = index
            wordFinderGuidance = guidance
        }
    }

    func boardDisplayName(id: String) -> String {
        if let selectedBoard, selectedBoard.id == id {
            let selectedName = selectedBoard.name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !selectedName.isEmpty {
                return selectedName
            }
        }
        if let cachedName = boardNamesById[id], !cachedName.isEmpty {
            return cachedName
        }
        return id
    }

    func cellAt(row: Int, col: Int) -> BoardCellInfo? {
        boardCells.first(where: { $0.row == row && $0.col == col })
    }

    // MARK: - Connectivity & Speech Cache

    func startSpeechCacheConnectivityMonitoring() {
        guard !hasStartedConnectivityMonitor else { return }
        hasStartedConnectivityMonitor = true
        ConnectivityMonitor.shared.onChange { [weak self] online in
            guard let self else { return }
            self.handleConnectivityChanged(online: online)
        }
    }

    func handleConnectivityChanged(online: Bool) {
        service.updateBoardSetSpeechCacheOnline(online: online)
        speechCacheTask?.cancel()
        guard online else {
            speechCacheTask = nil
            return
        }
        speechCacheTask = Task { [weak self] in
            guard let self else { return }
            await self.warmSpeechCache(retryPending: true)
        }
    }

    func warmSpeechCache(retryPending: Bool = false) async {
        do {
            try await service.cacheAllBoardSetFields()
            if retryPending {
                try await service.retryBoardSetSpeechCaching()
            }
        } catch {
            if error.isNativeCancellation || Task.isCancelled { return }
            // Speech cache warming is best-effort background work; offline or transient network
            // failures are retried automatically when connectivity changes.
        }
    }

    // MARK: - Screen Library & Navigation

    /// Ensures the Screen library has loaded at least once without kicking off a duplicate load
    /// when app startup is already loading it.
    func ensureBoardSetsLoaded(preferredBoardSetId: String? = nil) async {
        if let existing = boardSetsLoadTask {
            await existing.value
        } else if !hasLoadedBoardSets {
            await loadBoardSets(preferredBoardSetId: preferredBoardSetId)
            return
        }
        if let preferredId = preferredBoardSetId,
           !preferredId.isEmpty,
           selectedBoardSetId != preferredId,
           boardSets.contains(where: { $0.id == preferredId }) {
            await selectBoardSet(id: preferredId)
        }
    }

    func loadBoardSets(preferredBoardSetId: String? = nil) async {
        let task = Task<Void, Never> { @MainActor [weak self] in
            guard let self else { return }
            await self.performLoadBoardSets(preferredBoardSetId: preferredBoardSetId)
        }
        boardSetsLoadTask = task
        await task.value
        if boardSetsLoadTask == task {
            boardSetsLoadTask = nil
        }
    }

    private func performLoadBoardSets(preferredBoardSetId: String?) async {
        do {
            let sharedSets = try await service.listBoardSets()
            boardSets = sharedSets
                .map { boardSetInfo(from: $0) }
                .sorted { $0.updatedAt > $1.updatedAt }
            hasLoadedBoardSets = true
        } catch {
            if error.isNativeCancellation || Task.isCancelled { return }
            boardSets = []
            boardStatusMessage = NSLocalizedString("board_sets.error.load_failed", comment: "")
        }

        if let preferredId = preferredBoardSetId,
           !preferredId.isEmpty,
           boardSets.contains(where: { $0.id == preferredId }) {
            selectedBoardSetId = preferredId
        } else if selectedBoardSetId == nil || !boardSets.contains(where: { $0.id == selectedBoardSetId }) {
            selectedBoardSetId = boardSets.first?.id
        }

        if let set = selectedBoardSet {
            if selectedBoardId == nil || !set.boardIds.contains(selectedBoardId ?? "") {
                selectedBoardId = set.rootBoardId
                stayOnCurrentPage = false
            }
            async let namesLoad: Void = refreshBoardNames(for: set)
            async let boardLoad: Void = loadSelectedBoard()
            _ = await (boardLoad, namesLoad)
        } else {
            selectedBoardId = nil
            stayOnCurrentPage = false
            clearSelectedBoardState()
            boardNamesById = [:]
        }
    }

    func loadScreenPreview(rootBoardId: String) async -> ScreenPreview? {
        do {
            guard let board = try await service.getBoard(id: rootBoardId) else { return nil }
            let fields = try await service.listBoardFieldItems(boardId: rootBoardId)
            let cells = try await service.listBoardCells(boardId: rootBoardId)
            return Self.screenPreview(board: board, fields: fields, cells: cells)
        } catch {
            return nil
        }
    }

    /// A starter vocabulary's Home Page and size before installing, or nil when offline.
    func loadStarterPreview(cells: Int, languageCode: String) async -> StarterScreenPreviewInfo? {
        do {
            let preview = try await service.previewStarterScreen(cells: Int32(cells), languageCode: languageCode)
            return StarterScreenPreviewInfo(
                preview: Self.screenPreview(board: preview.board, fields: preview.fields, cells: preview.cells),
                pageCount: Int(preview.pageCount),
                wordCount: Int(preview.wordCount)
            )
        } catch {
            return nil
        }
    }

    /// Reduces a Page to what a thumbnail draws. Hidden Buttons and empty cells stay blank.
    static func screenPreview(board: Shared.ObfBoard, fields: [Shared.IosBoardFieldItem], cells: [Shared.IosBoardCell]) -> ScreenPreview {
        struct AnchorCell {
            var label: String?
            var imageUrl: String?
            var color: String?
            var hidden: Bool
        }
        var byAnchor: [String: AnchorCell] = [:]
        for cell in cells {
            byAnchor["\(Int(cell.row)):\(Int(cell.col))"] = AnchorCell(
                label: cell.label,
                imageUrl: cell.imageUrl,
                color: cell.resolvedBackgroundColor ?? cell.backgroundColor,
                hidden: cell.hidden
            )
        }
        let visible = fields.compactMap { field -> ScreenPreviewCell? in
            guard let buttonId = field.buttonId, !buttonId.isEmpty,
                  let cell = byAnchor["\(Int(field.row)):\(Int(field.column))"],
                  !cell.hidden else { return nil }
            let label = cell.label?.trimmingCharacters(in: .whitespacesAndNewlines)
            let image = cell.imageUrl?.trimmingCharacters(in: .whitespacesAndNewlines)
            return ScreenPreviewCell(
                row: Int(field.row),
                column: Int(field.column),
                rowSpan: max(1, Int(field.rowSpan)),
                columnSpan: max(1, Int(field.columnSpan)),
                colorHex: cell.color,
                label: (label?.isEmpty == false) ? label : nil,
                imageUrl: (image?.isEmpty == false) ? image : nil
            )
        }
        return ScreenPreview(
            rows: max(1, Int(board.grid?.rows ?? 1)),
            columns: max(1, Int(board.grid?.columns ?? 1)),
            backgroundHex: board.backgroundColor,
            cells: visible,
            isSpeech: SpeechScreenEdit.shared.isSpeechPage(board: board)
        )
    }

    func previewSpeech(name: String, text: String, paragraphsPerPage: Int) -> [SpeechImportPage] {
        do {
            return try service.previewSpeech(name: name, text: text, paragraphsPerPage: Int32(paragraphsPerPage))
        } catch {
            return []
        }
    }

    /// Reads speech text from a .docx picked with `.fileImporter`, holding its security scope while reading.
    func speechDocument(fromFile url: URL) async -> SpeechDocumentOutcome {
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }
        return await speechDocumentOutcome(otherwise: .unreadable) {
            try await self.service.speechFromDocxFile(path: url.path, fileName: url.lastPathComponent)
        }
    }

    /// Downloads a Google Doc shared as "Anyone with the link" and reads its speech text.
    func speechDocument(fromLink link: String) async -> SpeechDocumentOutcome {
        await speechDocumentOutcome(otherwise: .network) { try await self.service.speechFromLink(link: link) }
    }

    private func speechDocumentOutcome(
        otherwise failure: SpeechDocumentFailure,
        _ load: () async throws -> any SpeechDocumentResult
    ) async -> SpeechDocumentOutcome {
        do {
            let result = try await load()
            if Task.isCancelled { return .cancelled }
            if let imported = result as? SpeechDocumentResultImported {
                return .imported(title: imported.title, text: imported.text)
            }
            return .failed((result as? SpeechDocumentResultFailed)?.failure ?? failure)
        } catch {
            // The facade returns failures instead of throwing; only cancellation is expected here.
            if error.isNativeCancellation || Task.isCancelled { return .cancelled }
            return .failed(failure)
        }
    }

    func importSpeech(name: String, text: String, paragraphsPerPage: Int) async -> String? {
        guard !isCreatingBoardSet else { return nil }
        isCreatingBoardSet = true
        defer { isCreatingBoardSet = false }
        do {
            let set = try await service.importSpeech(
                name: name,
                text: text,
                paragraphsPerPage: Int32(paragraphsPerPage),
                previousLabel: NSLocalizedString("speech_import.previous", comment: ""),
                nextLabel: NSLocalizedString("speech_import.next", comment: "")
            )
            await loadBoardSets()
            selectedBoardSetId = set.id
            selectedBoardId = set.rootBoardId
            await loadSelectedBoard()
            return set.id
        } catch {
            if error.isNativeCancellation || Task.isCancelled { return nil }
            boardStatusMessage = NSLocalizedString("speech_import.error", comment: "")
            return nil
        }
    }

    /// Imports an .obf or .obz file picked with `.fileImporter` and selects the new Screen.
    /// Returns its id, or nil after saying in the library why the file was refused.
    func importBoardSet(from url: URL) async -> String? {
        guard !isCreatingBoardSet else { return nil }
        isCreatingBoardSet = true
        isImportingBoardSet = true
        defer {
            isCreatingBoardSet = false
            isImportingBoardSet = false
        }
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }
        do {
            let result = try await service.importBoardSet(path: url.path)
            guard let set = result.boardSet else {
                boardStatusMessage = NSLocalizedString(boardImportErrorKey(result.status), comment: "")
                return nil
            }
            await loadBoardSets()
            selectedBoardSetId = set.id
            selectedBoardId = set.rootBoardId
            await loadSelectedBoard()
            boardStatusMessage = nil
            return set.id
        } catch {
            if error.isNativeCancellation || Task.isCancelled { return nil }
            boardStatusMessage = NSLocalizedString("board_import.error.not_saved", comment: "")
            return nil
        }
    }

    private func boardImportErrorKey(_ status: BoardSetImportStatus) -> String {
        switch status {
        case .notaboard: "board_import.error.not_a_board"
        case .damaged: "board_import.error.damaged"
        case .incomplete: "board_import.error.incomplete"
        case .unsafeentry: "board_import.error.unsafe"
        case .encrypted: "board_import.error.encrypted"
        case .toolarge: "board_import.error.too_large"
        case .mediamissing: "board_import.error.media"
        case .notsaved: "board_import.error.not_saved"
        default: "board_import.error.unreadable"
        }
    }

    /// The speech Screen's text for editing. Explains itself in the library when there is none.
    func speechDraft(id: String) async -> SpeechDraft? {
        do {
            if let source = try await service.speechSource(id: id) {
                return SpeechDraft(
                    name: source.name, text: source.text, paragraphsPerPage: Int(source.paragraphsPerPage)
                )
            }
            boardStatusMessage = NSLocalizedString("speech_edit.unavailable", comment: "")
        } catch {
            if error.isNativeCancellation || Task.isCancelled { return nil }
            boardStatusMessage = NSLocalizedString("speech_edit.unavailable", comment: "")
        }
        return nil
    }

    /// Saves an edited speech into its own Screen, keeping the Screen's settings and sync link.
    func updateSpeech(id: String, draft: SpeechDraft, allowLostButtons: Bool) async -> SpeechUpdateOutcome {
        guard !isCreatingBoardSet else { return .failed }
        isCreatingBoardSet = true
        defer { isCreatingBoardSet = false }
        do {
            let result = try await service.updateSpeech(
                id: id,
                edited: SpeechScreenSource(
                    name: draft.name, text: draft.text, paragraphsPerPage: Int32(draft.paragraphsPerPage)
                ),
                previousLabel: NSLocalizedString("speech_import.previous", comment: ""),
                nextLabel: NSLocalizedString("speech_import.next", comment: ""),
                allowLostButtons: allowLostButtons
            )
            if let lost = result as? SpeechUpdateResultWouldLoseButtons {
                return .wouldLoseButtons(Int(lost.count))
            }
            guard result is SpeechUpdateResultSaved else { return .failed }
            await loadBoardSets()
            if selectedBoardSetId == id { await selectBoardSet(id: id) }
            return .saved
        } catch {
            return .failed
        }
    }

    /// Pulls and pushes linked Screens in the background; communication never waits on it.
    func syncRemoteScreensAutomatic(force: Bool = false) async {
        do {
            let changed = try await service.syncRemoteScreensAutomatic(force: force)
            if changed {
                await loadBoardSets()
            }
        } catch {
            if error.isNativeCancellation || Task.isCancelled { return }
            // Automatic sync is non-blocking; communication continues offline.
        }
    }

    func createBoardSet(name: String, rows: Int, columns: Int) async {
        isCreatingBoardSet = true
        defer { isCreatingBoardSet = false }
        let boardsetName = normalizedBoardsetName(name)
        let safeRows = min(max(rows, 1), 12)
        let safeColumns = min(max(columns, 1), 12)

        do {
            let sharedSet = try await service.createBoardSet(
                name: boardsetName,
                rows: Int32(safeRows),
                columns: Int32(safeColumns),
                rootBoardName: NSLocalizedString("boardset.default_root_page", comment: "")
            )
            let set = boardSetInfo(from: sharedSet)
            await loadBoardSets()
            selectedBoardSetId = set.id
            selectedBoardId = set.rootBoardId
            await loadSelectedBoard()
            boardStatusMessage = NSLocalizedString("boardset.status.created", comment: "")
        } catch {
            if error.isNativeCancellation || Task.isCancelled { return }
            boardStatusMessage = NSLocalizedString("boardset.error.create_failed", comment: "")
        }
    }

    func createKeyboardBoardSet(name: String, preset: String) async {
        isCreatingBoardSet = true
        defer { isCreatingBoardSet = false }
        let boardsetName = normalizedBoardsetName(name)
        do {
            let sharedSet = try await service.createKeyboardBoardSet(name: boardsetName, preset: preset)
            let set = boardSetInfo(from: sharedSet)
            await loadBoardSets()
            selectedBoardSetId = set.id
            selectedBoardId = set.rootBoardId
            await loadSelectedBoard()
            boardStatusMessage = NSLocalizedString("boardset.status.created", comment: "")
        } catch {
            if error.isNativeCancellation || Task.isCancelled { return }
            boardStatusMessage = NSLocalizedString("boardset.error.create_failed", comment: "")
        }
    }

    /// Downloads and installs a starter vocabulary of `cells`×`cells` in `languageCode` (`en`, `da`, `de`).
    func installStarterScreen(cells: Int, languageCode: String) async {
        isCreatingBoardSet = true
        isDownloadingStarter = true
        defer {
            isCreatingBoardSet = false
            isDownloadingStarter = false
        }
        do {
            let installed = try await service.installStarterScreen(cells: Int32(cells), languageCode: languageCode)
            let set = boardSetInfo(from: installed.boardSet)
            await loadBoardSets()
            selectedBoardSetId = set.id
            selectedBoardId = set.rootBoardId
            await loadSelectedBoard()
            boardStatusMessage = NSLocalizedString(
                installed.missingSymbols > 0 ? "boardset.starter.installed_some_online" : "boardset.starter.installed",
                comment: ""
            )
        } catch {
            if error.isNativeCancellation || Task.isCancelled { return }
            boardStatusMessage = NSLocalizedString(
                error.nativeFailure?.kind == NativeFailureKind.persistence
                    ? "boardset.error.create_failed" : "boardset.starter.download_failed",
                comment: ""
            )
        }
    }

    func addBoardToSelectedSet(name: String, rows: Int, columns: Int) async {
        guard let set = selectedBoardSet else { return }
        guard !set.isLocked else {
            boardStatusMessage = NSLocalizedString("boardset.error.locked", comment: "")
            return
        }

        let boardName = normalizedBoardsetName(name)
        let safeRows = min(max(rows, 1), 12)
        let safeColumns = min(max(columns, 1), 12)

        do {
            let board = try await service.createBoard(
                boardSetId: set.id,
                name: boardName,
                rows: Int32(safeRows),
                columns: Int32(safeColumns)
            )
            await loadBoardSets()
            selectedBoardSetId = set.id
            selectedBoardId = board.id
            await loadSelectedBoard()
            boardStatusMessage = NSLocalizedString("boardset.status.board_added", comment: "")
        } catch {
            await reportBoardFailure(error, messageKey: "boardset.error.create_failed")
        }
    }

    func addKeyboardBoardToSelectedSet(name: String, rows: Int, columns: Int, layout: String) async {
        guard let set = selectedBoardSet, !set.isLocked else {
            boardStatusMessage = NSLocalizedString("boardset.error.locked", comment: "")
            return
        }
        do {
            let board = try await service.createKeyboardBoard(
                boardSetId: set.id,
                name: normalizedBoardsetName(name),
                rows: Int32(min(max(rows, 1), 12)),
                columns: Int32(min(max(columns, 1), 12)),
                layout: layout
            )
            await loadBoardSets()
            selectedBoardSetId = set.id
            selectedBoardId = board.id
            await loadSelectedBoard()
            boardStatusMessage = NSLocalizedString("boardset.status.board_added", comment: "")
        } catch {
            await reportBoardFailure(error, messageKey: "boardset.error.create_failed")
        }
    }

    func selectBoardSet(id: String) async {
        guard boardSets.contains(where: { $0.id == id }) else { return }
        if selectedBoardSetId != id {
            wordFinderGuidance = nil
        }
        selectedBoardSetId = id
        boardStack = []
        stayOnCurrentPage = false
        if let set = selectedBoardSet {
            if selectedBoardId == nil || !set.boardIds.contains(selectedBoardId ?? "") {
                selectedBoardId = set.rootBoardId
            }
            async let namesLoad: Void = refreshBoardNames(for: set)
            async let boardLoad: Void = loadSelectedBoard()
            _ = await (boardLoad, namesLoad)
        }
    }

    func selectBoard(id: String, resetStack: Bool = false) async {
        if let set = selectedBoardSet, !set.boardIds.contains(id) {
            return
        }
        if resetStack { boardStack = [] }
        stayOnCurrentPage = false
        if loadedBoardCellsPageId != id {
            loadedBoardCellsPageId = nil
        }
        boardCellsLoadFailedPageId = nil
        selectedBoardId = id
        syncWordFinderGuidance(for: id)
        await loadSelectedBoard()
    }

    /// Pops the Page the Communicator opened this one from.
    func navigateBoardBack() async {
        guard let previous = boardStack.last else { return }
        boardStack.removeLast()
        await selectBoard(id: previous)
    }

    /// Returns to the Screen's start Page and forgets the path taken to get here.
    func navigateBoardHome() async {
        guard let root = selectedBoardSet?.rootBoardId else { return }
        boardStack = []
        stayOnCurrentPage = false
        guard root != selectedBoardId else { return }
        await selectBoard(id: root)
    }

    func pushBoardNavigationStack(_ boardId: String) {
        guard !boardStack.contains(boardId) else { return }
        boardStack.append(boardId)
    }

    func applyBoardReturnBehavior() async {
        let result = service.boardReturnBehavior(
            behavior: boardReturnBehavior,
            currentBoardId: selectedBoardId,
            boardStack: boardStack,
            rootBoardId: selectedBoardSet?.rootBoardId ?? "",
            stayOnCurrentPage: stayOnCurrentPage
        )
        let nextBoardId = result.boardId
        boardStack = result.boardStack
        guard let nextBoardId, nextBoardId != selectedBoardId else { return }
        stayOnCurrentPage = false
        selectedBoardId = nextBoardId
        syncWordFinderGuidance(for: nextBoardId)
        await loadSelectedBoard()
    }

    func swipePage(by offset: Int, touchExitOwnsGrid: Bool = false) async {
        guard TouchExitControllerKt.pageSwipeIsActive(
                isEditMode: false,
                swipeBetweenPages: settings.swipeBetweenPages,
                holdToSelectMillis: Int64(settings.holdToSelectMillis),
                selectOnTouchDown: settings.selectOnTouchDown,
                selectOnTouchExit: touchExitOwnsGrid,
                disableOnHoldToSelect: true
              ),
              let ids = selectedBoardSet?.boardIds, let id = selectedBoardId,
              let index = ids.firstIndex(of: id), ids.indices.contains(index + offset) else { return }
        await selectBoard(id: ids[index + offset])
    }

    /// True only when the rendered board and its loaded cells both belong to the currently selected Page.
    func boardCellsReady(for pageId: String) -> Bool {
        selectedBoardId == pageId &&
            selectedBoard?.id == pageId &&
            loadedBoardCellsPageId == pageId
    }

    /// Scopes Screen Button debounce to `(pageId, buttonId)` so Pages that reuse the same
    /// OBF Button ID do not wrongly debounce legitimate selections after navigation.
    func screenButtonDebounceKey(pageId: String? = nil, buttonId: String) -> String {
        "board:\(pageId ?? selectedBoardId ?? ""):\(buttonId)"
    }

    /// Scopes Screen Button hover, dwell, and switch access targets to `(pageId, buttonId)`.
    func screenButtonAccessTargetId(pageId: String, buttonId: String) -> String {
        "board:\(pageId):\(buttonId)"
    }

    /// Registers a dwell/switch access target that resolves the live Screen Button at activation
    /// time and verifies both Page readiness and Button identity before invoking [action].
    func registerScreenButtonAccessTarget(
        pageId: String,
        row: Int,
        col: Int,
        buttonId: String,
        action: @escaping (BoardCellInfo) -> Void
    ) {
        let targetId = screenButtonAccessTargetId(pageId: pageId, buttonId: buttonId)
        settings.registerAccessTarget(targetId, handlesHaptics: true) { [weak self] in
            guard let self,
                  self.boardCellsReady(for: pageId),
                  let current = self.cellAt(row: row, col: col),
                  current.buttonId == buttonId else { return }
            action(current)
        }
    }

    // MARK: - Page Loading & Predictions

    func loadSelectedBoard() async {
        guard let id = selectedBoardId else {
            boardLoadGeneration &+= 1
            clearSelectedBoardState(failedPageId: nil)
            return
        }
        // Preserve readiness across same-Page reloads (settings save, lock toggle, background sync)
        // so the grid stays mounted and keeps dwell/switch focus; invalidate only on Page switch.
        if loadedBoardCellsPageId != id {
            loadedBoardCellsPageId = nil
        }
        boardCellsLoadFailedPageId = nil
        boardLoadGeneration &+= 1
        let generation = boardLoadGeneration
        do {
            // One snapshot from a single board read, so settings, Buttons, and field spans
            // always come from the same Page revision.
            let snapshot = try await service.loadBoardSnapshot(boardId: id)
            // A newer load (or a Page switch) started while this one was suspended.
            guard selectedBoardId == id, boardLoadGeneration == generation else { return }
            guard let snapshot else {
                clearSelectedBoardState(failedPageId: id)
                return
            }
            applyBoardSnapshot(snapshot, pageId: id)
        } catch {
            if error.isNativeCancellation || Task.isCancelled { return }
            guard selectedBoardId == id, boardLoadGeneration == generation else { return }
            clearSelectedBoardState(failedPageId: id)
        }
    }

    func refreshBoardCells() async {
        guard let boardId = selectedBoardId else {
            boardLoadGeneration &+= 1
            loadedBoardCellsPageId = nil
            boardCellsLoadFailedPageId = nil
            boardCells = []
            boardFieldItems = []
            return
        }

        boardLoadGeneration &+= 1
        let generation = boardLoadGeneration
        do {
            let snapshot = try await service.loadBoardSnapshot(boardId: boardId)
            guard selectedBoardId == boardId, boardLoadGeneration == generation else { return }
            guard let snapshot else {
                clearSelectedBoardState(failedPageId: boardId)
                return
            }
            applyBoardSnapshot(snapshot, pageId: boardId)
        } catch {
            if error.isNativeCancellation || Task.isCancelled { return }
            guard selectedBoardId == boardId, boardLoadGeneration == generation else { return }
            loadedBoardCellsPageId = nil
            boardCellsLoadFailedPageId = boardId
            boardCells = []
            boardFieldItems = []
        }
    }

    /// Publishes every piece of a Page snapshot with no suspension in between, so SwiftUI
    /// never renders new grid geometry against stale Buttons or settings.
    private func applyBoardSnapshot(_ snapshot: Shared.IosBoardSnapshot, pageId id: String) {
        let loadedBoard = snapshot.board
        let resolved = snapshot.settings
        selectedBoard = loadedBoard
        boardBackgroundImageUrl = service.backgroundImageUrl(board: loadedBoard)
        boardBackgroundImageFit = service.backgroundImageFit(board: loadedBoard)
        selectedBoardKeyboardLayout = service.boardKeyboardLayout(board: loadedBoard)
        selectedBoardUsesSpellingMode = service.boardUsesSpellingMode(board: loadedBoard)
        resolvedBoardShowLabels = resolved.showLabels
        resolvedBoardShowSymbols = resolved.showSymbols
        resolvedBoardLabelAtTop = resolved.labelAtTop
        resolvedBoardShowMessageBar = resolved.showMessageBar
        resolvedBoardShowSpeakButton = resolved.showSpeakButton
        resolvedBoardMessageBarActions = resolved.messageBarActions
        resolvedBoardActivationBehavior = resolved.activationBehavior
        resolvedBoardSpeechPolicy = resolved.speechPolicy
        resolvedBoardReturnBehavior = resolved.returnBehavior
        resolvedBoardCellGapDp = resolved.cellGapDp?.intValue
        resolvedBoardOuterMarginDp = resolved.outerMarginDp?.intValue
        let boardName = loadedBoard.name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !boardName.isEmpty {
            boardNamesById[id] = boardName
        }
        boardCells = snapshot.cells.map { cell in
            BoardCellInfo(
                row: Int(cell.row),
                col: Int(cell.col),
                buttonId: cell.buttonId,
                label: cell.label,
                vocalization: cell.vocalization,
                backgroundColor: cell.backgroundColor,
                resolvedBackgroundColor: cell.resolvedBackgroundColor,
                wordType: cell.wordType,
                borderColor: cell.borderColor,
                linkedBoardId: cell.linkedBoardId,
                imageId: cell.imageId,
                imageUrl: cell.imageUrl,
                hidden: cell.hidden,
                actions: cell.actions,
                soundId: cell.soundId,
                soundDataUrl: cell.soundDataUrl,
                soundPath: cell.soundPath,
                shape: cell.shape,
                language: cell.language,
                mathMode: cell.mathMode,
                alternateActions: cell.alternateActions.map { alt in
                    AlternateButtonActionInfo(
                        trigger: alt.trigger,
                        label: alt.label,
                        vocalization: alt.vocalization,
                        linkedBoardId: alt.linkedBoardId,
                        actions: alt.actions
                    )
                }
            )
        }
        boardFieldItems = snapshot.fieldItems.map { field in
            BoardFieldItem(
                row: Int(field.row),
                column: Int(field.column),
                rowSpan: Int(field.rowSpan),
                columnSpan: Int(field.columnSpan),
                buttonId: field.buttonId
            )
        }
        loadedBoardCellsPageId = id
        boardCellsLoadFailedPageId = nil
        if boardShowSymbols {
            let localSymbolUrls = boardCells.compactMap { cell -> URL? in
                guard !cell.hidden,
                      let raw = normalizedOptionalText(cell.imageUrl) else { return nil }
                return URL(string: raw)
            }
            SymbolImageCache.shared.prefetchLocal(urls: localSymbolUrls)
        }
        onRememberButtonLooks(
            id,
            boardCells.map { ($0.buttonId, $0.label, $0.vocalization, $0.imageUrl) }
        )
    }

    /// Executes a resolved Screen Button's deferred navigation or speech only while [pageId]
    /// still owns the active loaded cells, preventing stale-Page activations during async handoff.
    func activateBoardCell(_ cell: BoardCellInfo, onPageId pageId: String, checkDebounce: Bool = true) async {
        guard boardCellsReady(for: pageId) else { return }

        if let linkedBoardId = normalizedOptionalText(cell.linkedBoardId),
           let set = selectedBoardSet,
           set.boardIds.contains(linkedBoardId) {
            await selectBoard(id: linkedBoardId)
            return
        }

        // #118: navigation is an explicit action; speech insertion is debounced per Page and Button.
        if checkDebounce && !settings.acceptActivation(targetId: screenButtonDebounceKey(pageId: pageId, buttonId: cell.buttonId)) {
            return
        }

        if let textToSpeak = normalizedOptionalText(cell.vocalization) ?? normalizedOptionalText(cell.label) {
            onSpeak(textToSpeak)
        }
    }

    func activateBoardSelectionHighlight(buttonId: String) async {
        settings.triggerSelectionHighlight(buttonId: buttonId)
    }

    func refreshBoardPredictions(context: String) async {
        stopBoardPredictions()
        var seenIds = Set<String>()
        let predictorIds = boardCells
            .filter { cell in cell.actions.contains { $0.lowercased() == ":prediction" || $0.lowercased() == ":predictions" } }
            .map(\.buttonId)
            .filter { seenIds.insert($0).inserted }
        guard !predictorIds.isEmpty else { return }
        boardPredictionSubscription = service.observePredictions(
            context: context,
            maxWords: Int32(predictorIds.count),
            maxLetters: 0
        ) { [weak self] update in
            // Unavailable predictions leave the predictor Buttons empty rather than stale.
            self?.boardPredictionsByButtonId = Dictionary(
                uniqueKeysWithValues: zip(predictorIds, update.predictions.words).map { ($0.0, $0.1) }
            )
        }
    }

    func stopBoardPredictions() {
        boardPredictionSubscription?.cancel()
        boardPredictionSubscription = nil
        // Publishing an unchanged value still re-renders the whole Screen.
        if !boardPredictionsByButtonId.isEmpty { boardPredictionsByButtonId = [:] }
    }

    func boardPrediction(for buttonId: String) -> String? {
        boardPredictionsByButtonId[buttonId]
    }

    func nGramPredictionInsertion(sentence: String, suggestion: String) -> String {
        service.nGramPredictionInsertion(sentence: sentence, suggestion: suggestion)
    }

    func boardButtonIsVisible(hidden: Bool, isEditMode: Bool, showHiddenButtons: Bool) -> Bool {
        service.boardButtonIsVisible(hidden: hidden, isEditMode: isEditMode, showHiddenButtons: showHiddenButtons)
    }

    func boardFieldFontScale(rowSpan: Int, columnSpan: Int) -> CGFloat {
        CGFloat(service.boardFieldFontScale(rowSpan: Int32(rowSpan), columnSpan: Int32(columnSpan)))
    }

    // MARK: - Helpers

    /// Shows why a Screen edit failed. A Screen or Page that no longer exists reloads the list instead.
    func reportBoardFailure(_ error: Error, messageKey: String) async {
        if error.isNativeCancellation || Task.isCancelled { return }
        if error.nativeFailure?.kind == NativeFailureKind.notfound {
            await loadBoardSets()
            boardStatusMessage = NSLocalizedString("boardset.error.not_found", comment: "")
            return
        }
        boardStatusMessage = NSLocalizedString(messageKey, comment: "")
    }

    func applyExportResult(_ result: Shared.BoardSetExportResult) {
        if result.isSuccess, let fileName = result.fileName {
            boardStatusMessage = String(format: NSLocalizedString("boardset.export_obz_done", comment: ""), fileName)
        } else {
            boardStatusMessage = NSLocalizedString("boardset.export_obz_failed", comment: "")
        }
    }

    func boardSetInfo(from set: Shared.ObfBoardSet) -> BoardSetInfo {
        BoardSetInfo(
            id: set.id,
            name: set.name,
            rootBoardId: set.rootBoardId,
            boardIds: set.boardIds,
            isLocked: set.isLocked,
            cacheWholeSentences: set.cacheWholeSentences,
            updatedAt: TimeInterval(set.updatedAt) / 1_000,
            remoteName: set.remoteLink?.resolvedDisplayName(),
            remoteWritable: set.remoteLink?.isWritable == true,
            remoteConflict: set.remoteLink?.hasConflict == true,
            remoteKind: set.remoteLink?.kind.wireValue,
            remoteLocation: set.remoteLink?.location,
            remoteOwnership: set.remoteLink?.resolvedOwnership?.wireValue,
            remoteOwnerName: set.remoteLink?.ownerName,
            remoteOffersDelete: set.remoteLink?.offersRemoteDelete == true
        )
    }

    func updateBoardSet(_ updated: BoardSetInfo) {
        guard let idx = boardSets.firstIndex(where: { $0.id == updated.id }) else { return }
        boardSets[idx] = updated
    }

    func normalizedBoardsetName(_ input: String) -> String {
        let trimmed = input.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? NSLocalizedString("boardset.default_name", comment: "") : trimmed
    }

    func normalizedOptionalText(_ input: String?) -> String? {
        let trimmed = (input ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    func touchBoardSetIfSelected() async {
        guard let setId = selectedBoardSetId else { return }
        do {
            _ = try await service.touchBoardSet(id: setId)
        } catch {
            if error.isNativeCancellation || Task.isCancelled { return }
            // BoardsFacade already touches the containing Screen on cell edits; keep the save status intact.
        }
    }

    func touchSelectedBoardSet(statusKey: String) {
        if var set = selectedBoardSet {
            set.updatedAt = Date().timeIntervalSince1970
            updateBoardSet(set)
        }
        boardStatusMessage = NSLocalizedString(statusKey, comment: "")
    }

    private func refreshBoardNames(for set: BoardSetInfo?) async {
        guard let set else {
            boardNamesById = [:]
            return
        }

        let idsToFetch = set.boardIds.filter { $0 != selectedBoard?.id }
        var fetched: [String: String] = [:]
        if !idsToFetch.isEmpty {
            do {
                fetched = try await service.boardNames(ids: idsToFetch)
                guard !Task.isCancelled else { return }
            } catch {
                if error.isNativeCancellation || Task.isCancelled { return }
                // Keep existing cache values if name lookup fails.
            }
        }

        var cache = boardNamesById
        if let selectedBoard, set.boardIds.contains(selectedBoard.id) {
            let selectedName = selectedBoard.name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !selectedName.isEmpty {
                cache[selectedBoard.id] = selectedName
            }
        }
        for (boardId, name) in fetched {
            let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty {
                cache[boardId] = trimmed
            }
        }

        if cache != boardNamesById {
            boardNamesById = cache
        }
    }

    private func refreshSelectedBoardMetadata() {
        guard let board = selectedBoard else {
            selectedBoardKeyboardLayout = nil
            selectedBoardUsesSpellingMode = false
            return
        }
        selectedBoardKeyboardLayout = service.boardKeyboardLayout(board: board)
        selectedBoardUsesSpellingMode = service.boardUsesSpellingMode(board: board)
    }

    func clearSelectedBoardState(failedPageId: String? = nil) {
        selectedBoard = nil
        stayOnCurrentPage = false
        loadedBoardCellsPageId = nil
        boardCellsLoadFailedPageId = failedPageId
        boardCells = []
        boardFieldItems = []
        selectedBoardKeyboardLayout = nil
        selectedBoardUsesSpellingMode = false
        boardPredictionsByButtonId = [:]
        boardBackgroundImageUrl = nil
        boardBackgroundImageFit = "Fill"
        clearResolvedBoardSettings()
    }

    private func clearResolvedBoardSettings() {
        resolvedBoardShowLabels = nil
        resolvedBoardShowSymbols = nil
        resolvedBoardLabelAtTop = nil
        resolvedBoardShowMessageBar = nil
        resolvedBoardShowSpeakButton = nil
        resolvedBoardMessageBarActions = nil
        resolvedBoardActivationBehavior = nil
        resolvedBoardSpeechPolicy = nil
        resolvedBoardReturnBehavior = nil
        resolvedBoardCellGapDp = nil
        resolvedBoardOuterMarginDp = nil
    }
}
