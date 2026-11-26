import Foundation
import Combine
import Shared

/// Root composition container for the iOS app (#187).
/// Owns only app-wide workspace navigation (`boardModeEnabled`) and composes
/// feature-scoped observable models. Feature state, task lifetimes, and error
/// handling live inside each feature model.
@MainActor
final class IosViewModel: ObservableObject {
    private var childModelCancellables: Set<AnyCancellable> = []
    private var startupTask: Task<Void, Never>?
    private var deferredStartupTask: Task<Void, Never>?

    /// App-wide workspace switch (`false` = Typing workspace, `true` = Screens workspace).
    @Published var boardModeEnabled: Bool

    // Feature-scoped observable models (#187)
    let pronunciationDictionary = PronunciationDictionaryModel()
    let abbreviations = AbbreviationsModel()
    let editingAccess = EditingAccessModel()
    let backup = BackupModel()
    let speech = SpeechSettingsModel()
    let settings = AppSettingsModel(startupCacheDefaults: .standard)
    let callAudio = CallAudioManager()

    private(set) lazy var communication: CommunicationModel = CommunicationModel(
        settings: settings,
        speech: speech,
        abbreviations: { [weak self] in self?.abbreviations.entries ?? [] },
        isInScreensMode: { [weak self] in self?.boardModeEnabled ?? false },
        activeScreenContext: { [weak self] in
            guard let self else { return ("", nil, false, [], { _ in true }) }
            return (
                screenId: self.screens.selectedBoardSetId ?? "",
                pageId: self.screens.selectedBoardId,
                spellingMode: self.screens.selectedBoardUsesSpellingMode,
                currentCells: self.screens.boardCells.map { ($0.buttonId, $0.label, $0.vocalization, $0.imageUrl) },
                cacheWholeSentences: { [weak self] id in
                    self?.screens.boardSets.first(where: { $0.id == id })?.cacheWholeSentences ?? true
                }
            )
        }
    )

    private(set) lazy var screens: ScreensModel = ScreensModel(
        settings: settings,
        editingAccess: editingAccess,
        onSpeak: { [weak self] text in
            self?.communication.speak(text)
        },
        onRememberButtonLooks: { [weak self] pageId, cells in
            self?.communication.rememberScreenButtonLooks(pageId: pageId, cells: cells)
        }
    )

    init() {
        self.boardModeEnabled = settings.startupUsesScreens
        // Forward child observable changes for top-level views that observe IosViewModel.
        speech.objectWillChange
            .sink { [weak self] _ in self?.objectWillChange.send() }
            .store(in: &childModelCancellables)
        editingAccess.objectWillChange
            .sink { [weak self] _ in self?.objectWillChange.send() }
            .store(in: &childModelCancellables)
        settings.objectWillChange
            .sink { [weak self] _ in self?.objectWillChange.send() }
            .store(in: &childModelCancellables)
        communication.objectWillChange
            .sink { [weak self] _ in self?.objectWillChange.send() }
            .store(in: &childModelCancellables)
        screens.objectWillChange
            .sink { [weak self] _ in self?.objectWillChange.send() }
            .store(in: &childModelCancellables)
        callAudio.objectWillChange
            .sink { [weak self] _ in self?.objectWillChange.send() }
            .store(in: &childModelCancellables)
    }

    deinit {
        startupTask?.cancel()
        deferredStartupTask?.cancel()
    }

    /// Starts the shared Koin graph. Later calls do nothing. The app calls this at launch,
    /// before any view exists, because views such as the welcome flow resolve facades in
    /// their first `.task`, which can run before `ContentView.onAppear` calls `start()`.
    static func startDependencies() {
        IosDiBridge().start(
            deviceSpeech: SystemTtsManager.shared,
            audioRouter: IosAudioSessionRouter.shared,
            openSymbolsProxyUrl: resolveOpenSymbolsProxyUrl(),
            aptabaseAppKey: Bundle.main.object(forInfoDictionaryKey: "APTABASE_APP_KEY") as? String
        )
        CloudDriveWebAuthentication.register()
    }

    /// Kicks off startup once, as early as `ContentView` creates the model, without blocking
    /// the initial SwiftUI layout pass.
    func beginStartupIfNeeded() {
        guard startupTask == nil else { return }
        startupTask = Task { [weak self] in
            guard let self else { return }
            await self.performStartup()
        }
    }

    func start() async {
        beginStartupIfNeeded()
        await startupTask?.value
    }

    private func performStartup() async {
        Self.startDependencies()
        callAudio.refresh()
        communication.startObserving()

        // Prioritize the workspace the Communicator starts in so frame 1 is interactive
        // immediately, without waiting on history, Keychain cloud-TTS probes, or the other mode.
        let cachedUsesScreens = settings.startupUsesScreens
        let cachedStartupBoardSetId = settings.startupBoardSetId

        if cachedUsesScreens {
            async let boardLoad: Void = screens.loadBoardSets(preferredBoardSetId: cachedStartupBoardSetId)
            async let settingsSnapshot = settings.refresh(fallbackUseSystemTts: speech.useSystemTts)
            let (_, snapshot) = await (boardLoad, settingsSnapshot)
            if let snapshot {
                speech.applyEngineFromSettings(useSystemTts: snapshot.useSystemTts, ttsEngine: snapshot.ttsEngine)
            }
            // The startup workspace applies at launch only. Settings also refresh
            // these values, and must not switch the workspace the user is in later.
            boardModeEnabled = settings.startupUsesScreens
            if settings.startupUsesScreens,
               let authoritativeId = settings.startupBoardSetId,
               authoritativeId != cachedStartupBoardSetId,
               screens.boardSets.contains(where: { $0.id == authoritativeId }) {
                await screens.selectBoardSet(id: authoritativeId)
            }
        } else {
            async let trayLoad: Void = communication.loadTypingTray()
            async let settingsSnapshot = settings.refresh(fallbackUseSystemTts: speech.useSystemTts)
            let (_, snapshot) = await (trayLoad, settingsSnapshot)
            if let snapshot {
                speech.applyEngineFromSettings(useSystemTts: snapshot.useSystemTts, ttsEngine: snapshot.ttsEngine)
            }
            boardModeEnabled = settings.startupUsesScreens
            if settings.startupUsesScreens {
                await screens.loadBoardSets(preferredBoardSetId: settings.startupBoardSetId)
            }
        }

        // Everything not required for the initial screen runs after the first workspace is ready.
        deferredStartupTask?.cancel()
        deferredStartupTask = Task { [weak self] in
            guard let self else { return }
            if PowerSavingPolicy.shared.allowStartupWarmUp(powerSaving: IosDiBridge().isPowerSavingActive()) {
                SystemTtsManager.shared.warmUpVoices()
            }
            self.speech.refreshVoiceAndLanguages()
            await self.abbreviations.load()
            await self.speech.refreshLanguagePreferences()
            await self.communication.loadHistory()
            await self.speech.refreshAllProviderConfigurations()
            self.screens.startSpeechCacheConnectivityMonitoring()
            if self.boardModeEnabled {
                await self.communication.loadTypingTray()
            } else if !self.screens.hasLoadedBoardSets {
                await self.screens.loadBoardSets(preferredBoardSetId: self.settings.startupBoardSetId)
            }
            await self.screens.warmSpeechCache()
        }
    }

    func refreshSettings() async {
        _ = await settings.refresh(fallbackUseSystemTts: speech.useSystemTts) { [weak self] useSystemTts, ttsEngine in
            self?.speech.applyEngineFromSettings(useSystemTts: useSystemTts, ttsEngine: ttsEngine)
        }
        await communication.loadHistory()
    }

    func reloadAfterBackupRestore() async throws {
        try await communication.reloadAfterBackupRestore()
        await refreshSettings()
        await abbreviations.load()
        await speech.refreshAllProviderConfigurations()
        _ = await speech.refreshVoiceAndLanguages().value
        await screens.loadBoardSets()
    }
}

/// The OpenSymbols proxy from Info.plist, or the environment in development builds.
private func resolveOpenSymbolsProxyUrl() -> String? {
    let fromInfoRaw = Bundle.main.object(forInfoDictionaryKey: "OPEN_SYMBOLS_PROXY_URL") as? String
    let fromInfo = fromInfoRaw?.trimmingCharacters(in: .whitespacesAndNewlines)
    if let fromInfo, !fromInfo.isEmpty { return fromInfo }

    let fromEnvRaw = ProcessInfo.processInfo.environment["OPENSYMBOLS_PROXY_URL"]
    let fromEnv = fromEnvRaw?.trimmingCharacters(in: .whitespacesAndNewlines)
    if let fromEnv, !fromEnv.isEmpty { return fromEnv }

    return nil
}
