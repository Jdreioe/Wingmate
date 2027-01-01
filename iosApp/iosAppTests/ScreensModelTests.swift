import XCTest
import Shared
@testable import Wingmate

@MainActor
final class ScreensModelTests: XCTestCase {
    private func makeModel(
        service: FakeScreensService = FakeScreensService(),
        editingAccessService: FakeScreensEditingAccessService = FakeScreensEditingAccessService(),
        onSpeak: @escaping (String) -> Void = { _ in }
    ) -> ScreensModel {
        let settings = AppSettingsModel(service: StubScreensAppSettingsService())
        let editingAccess = EditingAccessModel(service: editingAccessService)
        return ScreensModel(
            service: service,
            settings: settings,
            editingAccess: editingAccess,
            onSpeak: onSpeak
        )
    }

    func testStarterInstallReportsOfflineAndSelectsTheInstalledScreen() async {
        let service = FakeScreensService()
        service.starterDownloadFails = true
        let model = makeModel(service: service)

        await model.installStarterScreen(cells: 6, languageCode: "da")
        XCTAssertEqual(model.boardStatusMessage, NSLocalizedString("boardset.starter.download_failed", comment: ""))
        XCTAssertFalse(model.isCreatingBoardSet)

        service.starterDownloadFails = false
        await model.installStarterScreen(cells: 6, languageCode: "da")
        XCTAssertEqual(service.starterRequests, ["6-da", "6-da"])
        XCTAssertEqual(model.selectedBoardSetId, "starter-1")
        XCTAssertEqual(model.boardStatusMessage, NSLocalizedString("boardset.starter.installed", comment: ""))
        XCTAssertFalse(model.isDownloadingStarter)
    }

    func testScreenFileImportSelectsTheScreenOrSaysWhyItWasRefused() async {
        let service = FakeScreensService()
        let model = makeModel(service: service)
        let file = URL(fileURLWithPath: "/tmp/home.obz")

        service.importStatus = .encrypted
        let refused = await model.importBoardSet(from: file)
        XCTAssertNil(refused)
        XCTAssertEqual(model.boardStatusMessage, NSLocalizedString("board_import.error.encrypted", comment: ""))

        service.importStatus = .success
        model.pushBoardNavigationStack("page-in-another-screen")
        let imported = await model.importBoardSet(from: file)
        XCTAssertEqual(imported, "imported-1")
        XCTAssertEqual(model.selectedBoardSetId, "imported-1")
        XCTAssertFalse(model.canNavigateBoardBack)
        XCTAssertNil(model.boardStatusMessage)
        XCTAssertFalse(model.isCreatingBoardSet)
    }

    func testSpeechDocumentLinkReturnsTheTextOrWhySharingMustChange() async {
        let service = FakeScreensService()
        let model = makeModel(service: service)
        let link = "https://docs.google.com/document/d/1AbCdEfGhIjKlMnOp/edit?usp=sharing"

        service.speechDocumentResult = SpeechDocumentResultFailed(failure: .notsharedpublicly)
        let notShared = await model.speechDocument(fromLink: link)
        XCTAssertEqual(notShared, .failed(.notsharedpublicly))

        service.speechDocumentResult = SpeechDocumentResultImported(title: "Min tale", text: "# Velkommen\n\nHej.")
        let imported = await model.speechDocument(fromLink: link)
        XCTAssertEqual(imported, .imported(title: "Min tale", text: "# Velkommen\n\nHej."))
        XCTAssertEqual(service.speechLinks, [link, link])
    }

    func testEditedSpeechSavesOnlyAfterLosingCustomizedButtonsIsAllowed() async {
        let service = FakeScreensService()
        let model = makeModel(service: service)
        let missing = await model.speechDraft(id: "set-1")
        XCTAssertNil(missing)
        XCTAssertNotNil(model.boardStatusMessage)

        service.speechSource = SpeechScreenSource(name: "Min tale", text: "Hej.", paragraphsPerPage: 4)
        service.customizedButtons = 2
        let loaded = await model.speechDraft(id: "speech-7")
        XCTAssertEqual(loaded, SpeechDraft(name: "Min tale", text: "Hej.", paragraphsPerPage: 4))

        let draft = SpeechDraft(name: "Min tale", text: "Hej alle.", paragraphsPerPage: 4)
        let first = await model.updateSpeech(id: "speech-7", draft: draft, allowLostButtons: false)
        XCTAssertEqual(first, .wouldLoseButtons(2))
        XCTAssertTrue(service.updatedSpeeches.isEmpty)
        let second = await model.updateSpeech(id: "speech-7", draft: draft, allowLostButtons: true)
        XCTAssertEqual(second, .saved)
        XCTAssertEqual(service.updatedSpeeches, ["speech-7: Hej alle."])
    }

    func testLoadBoardSetsSortsByUpdatedAtSelectsNewestAndLoadsRootPage() async {
        let service = FakeScreensService()
        let older = FakeScreensService.makeBoardSet(id: "set-old", name: "Older", rootBoardId: "b-old", boardIds: ["b-old"], updatedAt: 1_000)
        let newer = FakeScreensService.makeBoardSet(id: "set-new", name: "Newer", rootBoardId: "b-home", boardIds: ["b-home", "b-food"], updatedAt: 5_000)
        service.boardSets = [older, newer]
        service.boardsById["b-home"] = FakeScreensService.makeBoard(id: "b-home", name: "Home")
        service.boardsById["b-food"] = FakeScreensService.makeBoard(id: "b-food", name: "Food")
        service.cellsByBoardId["b-home"] = [
            FakeScreensService.makeCell(row: 0, col: 0, buttonId: "btn-1", label: "Hello")
        ]

        let model = makeModel(service: service)
        await model.loadBoardSets()

        XCTAssertEqual(model.boardSets.map(\.id), ["set-new", "set-old"])
        XCTAssertEqual(model.selectedBoardSetId, "set-new")
        XCTAssertEqual(model.selectedBoardId, "b-home")
        XCTAssertEqual(model.boardDisplayName(id: "b-food"), "Food")
        XCTAssertEqual(model.boardCells.count, 1)
        XCTAssertEqual(model.cellAt(row: 0, col: 0)?.label, "Hello")
    }

    func testEnsureBoardSetsLoadedSelectsPreferredStartupScreenAndAvoidsDuplicateLoads() async {
        let service = FakeScreensService()
        let older = FakeScreensService.makeBoardSet(id: "set-startup", name: "Core 6x6", rootBoardId: "b-core", boardIds: ["b-core", "b-sub"], updatedAt: 1_000)
        let newer = FakeScreensService.makeBoardSet(id: "set-new", name: "Newer", rootBoardId: "b-new", boardIds: ["b-new"], updatedAt: 5_000)
        service.boardSets = [older, newer]
        service.boardsById["b-core"] = FakeScreensService.makeBoard(id: "b-core", name: "Core Home")
        service.boardsById["b-sub"] = FakeScreensService.makeBoard(id: "b-sub", name: "Food")
        service.boardsById["b-new"] = FakeScreensService.makeBoard(id: "b-new", name: "New Home")

        let model = makeModel(service: service)
        await model.loadBoardSets(preferredBoardSetId: "set-startup")
        await model.ensureBoardSetsLoaded(preferredBoardSetId: "set-startup")

        XCTAssertEqual(service.listBoardSetsCallCount, 1)
        XCTAssertEqual(service.loadedSnapshotBoardIds, ["b-core"])
        XCTAssertEqual(model.selectedBoardSetId, "set-startup")
        XCTAssertEqual(model.selectedBoardId, "b-core")
        XCTAssertEqual(model.boardDisplayName(id: "b-sub"), "Food")
    }

    func testLoadBoardSetsFailureSurfacesLocalizedErrorAndClearsSelection() async {
        let service = FakeScreensService()
        service.listBoardSetsError = FakeScreensError.persistence
        let model = makeModel(service: service)

        await model.loadBoardSets()

        XCTAssertTrue(model.boardSets.isEmpty)
        XCTAssertNil(model.selectedBoardSetId)
        XCTAssertNil(model.selectedBoardId)
        XCTAssertEqual(model.boardStatusMessage, NSLocalizedString("board_sets.error.load_failed", comment: ""))
    }

    func testBoardNavigationStackBackHomeAndReturnBehavior() async {
        let service = FakeScreensService()
        let set = FakeScreensService.makeBoardSet(id: "set-1", name: "Core", rootBoardId: "home", boardIds: ["home", "food", "drinks"], updatedAt: 2_000)
        service.boardSets = [set]
        service.boardsById["home"] = FakeScreensService.makeBoard(id: "home", name: "Home")
        service.boardsById["food"] = FakeScreensService.makeBoard(id: "food", name: "Food")
        service.boardsById["drinks"] = FakeScreensService.makeBoard(id: "drinks", name: "Drinks")
        service.resolvedSettings = Shared.IosResolvedBoardSettings(
            showLabels: true,
            showSymbols: true,
            labelAtTop: false,
            showMessageBar: true,
            showSpeakButton: true,
            messageBarEditable: false,
            activationBehavior: "SpeakAndAdd",
            returnBehavior: "Previous",
            speechPolicy: nil,
            messageBarActions: ["Speak"],
            cellGapDp: nil,
            outerMarginDp: nil
        )

        let model = makeModel(service: service)
        await model.loadBoardSets()
        XCTAssertTrue(model.isOnStartPage)
        XCTAssertFalse(model.canNavigateBoardBack)

        model.pushBoardNavigationStack("home")
        await model.selectBoard(id: "food")
        XCTAssertFalse(model.isOnStartPage)
        XCTAssertTrue(model.canNavigateBoardBack)

        model.pushBoardNavigationStack("food")
        await model.selectBoard(id: "drinks")
        XCTAssertEqual(model.boardStack, ["home", "food"])

        await model.applyBoardReturnBehavior()
        XCTAssertEqual(model.selectedBoardId, "food")
        XCTAssertEqual(model.boardStack, ["home"])

        await model.navigateBoardBack()
        XCTAssertEqual(model.selectedBoardId, "home")
        XCTAssertTrue(model.boardStack.isEmpty)

        model.pushBoardNavigationStack("home")
        await model.selectBoard(id: "drinks")
        await model.navigateBoardHome()
        XCTAssertEqual(model.selectedBoardId, "home")
        XCTAssertTrue(model.boardStack.isEmpty)
    }

    func testStayOnCurrentPageOverridesReturnBehaviorAndResetsOnPageExit() async {
        let service = FakeScreensService()
        let set = FakeScreensService.makeBoardSet(id: "set-1", name: "Core", rootBoardId: "home", boardIds: ["home", "food", "drinks"], updatedAt: 2_000)
        service.boardSets = [set]
        service.boardsById["home"] = FakeScreensService.makeBoard(id: "home", name: "Home")
        service.boardsById["food"] = FakeScreensService.makeBoard(id: "food", name: "Food")
        service.boardsById["drinks"] = FakeScreensService.makeBoard(id: "drinks", name: "Drinks")
        service.resolvedSettings = Shared.IosResolvedBoardSettings(
            showLabels: true,
            showSymbols: true,
            labelAtTop: false,
            showMessageBar: true,
            showSpeakButton: true,
            messageBarEditable: false,
            activationBehavior: "SpeakAndAdd",
            returnBehavior: "Previous",
            speechPolicy: nil,
            messageBarActions: ["Speak"],
            cellGapDp: nil,
            outerMarginDp: nil
        )

        let model = makeModel(service: service)
        await model.loadBoardSets()
        XCTAssertFalse(model.canStayOnCurrentPage)
        XCTAssertFalse(model.stayOnCurrentPage)

        model.pushBoardNavigationStack("home")
        await model.selectBoard(id: "food")
        XCTAssertTrue(model.canStayOnCurrentPage)
        XCTAssertFalse(model.stayOnCurrentPage)

        model.toggleStayOnCurrentPage()
        XCTAssertTrue(model.stayOnCurrentPage)

        await model.applyBoardReturnBehavior()
        XCTAssertEqual(model.selectedBoardId, "food")
        XCTAssertEqual(model.boardStack, ["home"])
        XCTAssertTrue(model.stayOnCurrentPage)

        await model.navigateBoardBack()
        XCTAssertEqual(model.selectedBoardId, "home")
        XCTAssertFalse(model.stayOnCurrentPage)

        // Visiting the Page again restores its configured self-returning behavior.
        model.pushBoardNavigationStack("home")
        await model.selectBoard(id: "food")
        XCTAssertFalse(model.stayOnCurrentPage)
        await model.applyBoardReturnBehavior()
        XCTAssertEqual(model.selectedBoardId, "home")
    }

    func testLockedScreenBlocksEditsAndSetsLockedStatus() async {
        let service = FakeScreensService()
        let lockedSet = FakeScreensService.makeBoardSet(id: "set-locked", name: "Locked", rootBoardId: "home", boardIds: ["home"], isLocked: true, updatedAt: 1_000)
        service.boardSets = [lockedSet]
        service.boardsById["home"] = FakeScreensService.makeBoard(id: "home", name: "Home")

        let model = makeModel(service: service)
        await model.loadBoardSets()
        XCTAssertFalse(model.canEditSelectedBoardSet)

        await model.upsertSelectedBoardCell(
            row: 0,
            col: 0,
            label: "Water",
            vocalization: nil,
            backgroundColor: nil,
            borderColor: nil,
            linkedBoardId: nil,
            imageUrl: nil,
            clearImage: false,
            actions: [],
            wordType: nil
        )
        XCTAssertEqual(model.boardStatusMessage, NSLocalizedString("boardset.error.locked", comment: ""))
        XCTAssertEqual(service.upsertCalls, 0)

        await model.clearSelectedBoardCell(row: 0, col: 0)
        XCTAssertEqual(service.clearCalls, 0)

        await model.toggleButtonHidden(buttonId: "btn-1")
        await model.setSelectedPageButtonsHidden(true)
        await model.setSelectedScreenButtonsHidden(true)
        XCTAssertEqual(service.toggleHiddenCalls, 0)
        XCTAssertEqual(service.setPageHiddenCalls, 0)
        XCTAssertEqual(service.setScreenHiddenCalls, 0)
    }

    func testBulkMaskingActionsInvokeServiceAndRespectEditingAccess() async {
        let service = FakeScreensService()
        let set = FakeScreensService.makeBoardSet(id: "set-1", name: "Core", rootBoardId: "home", boardIds: ["home", "food"], updatedAt: 1_000)
        service.boardSets = [set]
        service.boardsById["home"] = FakeScreensService.makeBoard(id: "home", name: "Home")
        service.boardsById["food"] = FakeScreensService.makeBoard(id: "food", name: "Food")
        service.cellsByBoardId["home"] = [FakeScreensService.makeCell(row: 0, col: 0, buttonId: "btn-1", label: "More")]

        let editingAccessService = FakeScreensEditingAccessService()
        let model = makeModel(service: service, editingAccessService: editingAccessService)
        await model.loadBoardSets()

        await model.toggleButtonHidden(buttonId: "btn-1")
        await model.setSelectedPageButtonsHidden(true)
        await model.setSelectedScreenButtonsHidden(false)
        XCTAssertEqual(service.toggleHiddenCalls, 1)
        XCTAssertEqual(service.setPageHiddenCalls, 1)
        XCTAssertEqual(service.setScreenHiddenCalls, 1)

        editingAccessService.enabled = true
        editingAccessService.unlocked = false
        await model.toggleButtonHidden(buttonId: "btn-1")
        await model.setSelectedPageButtonsHidden(true)
        await model.setSelectedScreenButtonsHidden(true)
        XCTAssertEqual(service.toggleHiddenCalls, 1)
        XCTAssertEqual(service.setPageHiddenCalls, 1)
        XCTAssertEqual(service.setScreenHiddenCalls, 1)
    }

    func testSetBoardSetSentenceCachingRollsBackAndSurfacesErrorOnFailure() async {
        let service = FakeScreensService()
        let set = FakeScreensService.makeBoardSet(id: "set-1", name: "Core", rootBoardId: "home", boardIds: ["home"], cacheWholeSentences: true, updatedAt: 1_000)
        service.boardSets = [set]
        service.boardsById["home"] = FakeScreensService.makeBoard(id: "home", name: "Home")
        service.sentenceCachingError = FakeScreensError.persistence

        let model = makeModel(service: service)
        await model.loadBoardSets()
        XCTAssertTrue(model.boardSets.first?.cacheWholeSentences == true)

        await model.setBoardSetSentenceCaching(id: "set-1", enabled: false).value

        XCTAssertEqual(model.boardSets.first?.cacheWholeSentences, true)
        XCTAssertEqual(model.boardStatusMessage, NSLocalizedString("boardset.error.save_failed", comment: ""))
    }

    func testSetPageBackgroundRequiresEditingAccessAndSurfacesFailure() async {
        let service = FakeScreensService()
        let set = FakeScreensService.makeBoardSet(id: "set-1", name: "Core", rootBoardId: "home", boardIds: ["home"], updatedAt: 1_000)
        service.boardSets = [set]
        service.boardsById["home"] = FakeScreensService.makeBoard(id: "home", name: "Home")

        let editingAccess = FakeScreensEditingAccessService(enabled: true, unlocked: false)
        let model = makeModel(service: service, editingAccessService: editingAccess)
        await model.loadBoardSets()

        // Locked editing access must not invoke background mutation.
        await model.setPageBackground(imageUrl: "file:///bg.png", fit: "Fill")
        XCTAssertEqual(service.backgroundImageCalls, 0)

        // Authorized editing access invokes mutation and surfaces failure.
        editingAccess.unlocked = true
        service.backgroundImageError = FakeScreensError.persistence
        await model.setPageBackground(imageUrl: "file:///bg.png", fit: "Fill")
        XCTAssertEqual(service.backgroundImageCalls, 1)
        XCTAssertEqual(model.boardStatusMessage, NSLocalizedString("boardset.background_failed", comment: ""))
    }

    func testBoardPredictionsObserveReplaceAndCancelSubscription() async {
        let service = FakeScreensService()
        let set = FakeScreensService.makeBoardSet(id: "set-1", name: "Core", rootBoardId: "home", boardIds: ["home"], updatedAt: 1_000)
        service.boardSets = [set]
        service.boardsById["home"] = FakeScreensService.makeBoard(id: "home", name: "Home")
        service.cellsByBoardId["home"] = [
            FakeScreensService.makeCell(row: 0, col: 0, buttonId: "pred-1", label: "", actions: [":prediction"]),
            FakeScreensService.makeCell(row: 0, col: 1, buttonId: "pred-2", label: "", actions: [":predictions"])
        ]

        let model = makeModel(service: service)
        await model.loadBoardSets()

        await model.refreshBoardPredictions(context: "I want")
        XCTAssertEqual(service.predictionSubscriptions.count, 1)

        service.emitPrediction(words: ["water", "food"])
        XCTAssertEqual(model.boardPrediction(for: "pred-1"), "water")
        XCTAssertEqual(model.boardPrediction(for: "pred-2"), "food")

        await model.refreshBoardPredictions(context: "I want to")
        XCTAssertTrue(service.predictionSubscriptions[0].cancelled)
        XCTAssertEqual(service.predictionSubscriptions.count, 2)

        model.stopBoardPredictions()
        XCTAssertTrue(service.predictionSubscriptions[1].cancelled)
        XCTAssertNil(model.boardPrediction(for: "pred-1"))
    }

    func testExportBoardSetSurfacesSuccessAndFailureStatus() async {
        let service = FakeScreensService()
        service.exportResult = Shared.BoardSetExportResult(status: .success, fileName: "Core.obz")
        let model = makeModel(service: service)

        await model.exportBoardSetAsObz(id: "set-1")
        XCTAssertEqual(
            model.boardStatusMessage,
            String(format: NSLocalizedString("boardset.export_obz_done", comment: ""), "Core.obz")
        )

        service.exportError = FakeScreensError.persistence
        await model.exportBoardSetAsGridset(id: "set-1")
        XCTAssertEqual(model.boardStatusMessage, NSLocalizedString("boardset.export_obz_failed", comment: ""))
    }

    func testCancelPendingTasksCancelsInFlightSentenceCachingWithoutError() async {
        let service = FakeScreensService()
        let set = FakeScreensService.makeBoardSet(id: "set-1", name: "Core", rootBoardId: "home", boardIds: ["home"], cacheWholeSentences: true, updatedAt: 1_000)
        service.boardSets = [set]
        service.boardsById["home"] = FakeScreensService.makeBoard(id: "home", name: "Home")

        let started = expectation(description: "sentence caching started")
        service.sentenceCachingHook = {
            started.fulfill()
            try await Task.sleep(nanoseconds: 5_000_000_000)
        }

        let model = makeModel(service: service)
        await model.loadBoardSets()

        let task = model.setBoardSetSentenceCaching(id: "set-1", enabled: false)
        await fulfillment(of: [started], timeout: 2)
        model.cancelPendingTasks()
        await task.value

        XCTAssertNil(model.boardStatusMessage)
    }

    func testWordFinderSearchAndStepByStepGuidanceWithRootFallback() async {
        let service = FakeScreensService()
        let set = FakeScreensService.makeBoardSet(
            id: "set-1",
            name: "Core",
            rootBoardId: "home",
            boardIds: ["home", "food", "drinks"],
            updatedAt: 2_000
        )
        service.boardSets = [set]
        service.boardsById["home"] = FakeScreensService.makeBoard(id: "home", name: "Home")
        service.boardsById["food"] = FakeScreensService.makeBoard(id: "food", name: "Food")
        service.boardsById["drinks"] = FakeScreensService.makeBoard(id: "drinks", name: "Drinks")
        service.wordFinderMatches = [
            Shared.IosWordFinderMatch(
                targetBoardId: "food",
                targetBoardName: "Food",
                buttonId: "btn-apple",
                label: "Apple",
                vocalization: nil,
                isHidden: false,
                startsFromRoot: true,
                steps: [
                    Shared.IosWordFinderStep(
                        boardId: "home",
                        boardName: "Home",
                        buttonId: "btn-food",
                        buttonLabel: "Food",
                        targetBoardId: "food",
                        isHidden: false
                    ),
                    Shared.IosWordFinderStep(
                        boardId: "food",
                        boardName: "Food",
                        buttonId: "btn-apple",
                        buttonLabel: "Apple",
                        targetBoardId: nil,
                        isHidden: false
                    )
                ],
                formattedPath: "Home → Food → Apple"
            )
        ]

        let model = makeModel(service: service)
        await model.loadBoardSets()
        model.pushBoardNavigationStack("home")
        await model.selectBoard(id: "drinks")
        XCTAssertEqual(model.selectedBoardId, "drinks")

        let results = await model.findWords(query: "apple", includeHidden: false)
        XCTAssertEqual(service.lastFindWordsQuery, "apple")
        XCTAssertEqual(service.lastFindWordsCurrentBoardId, "drinks")
        XCTAssertEqual(service.lastFindWordsIncludeHidden, false)
        XCTAssertEqual(results.count, 1)
        XCTAssertEqual(results.first?.formattedPath, "Home → Food → Apple")

        // Selecting a root-fallback match navigates to Home first and highlights Food.
        await model.startWordFinderGuidance(results[0])
        XCTAssertEqual(model.selectedBoardId, "home")
        XCTAssertTrue(model.boardStack.isEmpty)
        XCTAssertEqual(model.guidedWordFinderButtonId, "btn-food")

        // Activating Food advances guidance and navigating to Food highlights Apple.
        model.advanceWordFinderGuidanceIfMatching(boardId: "home", buttonId: "btn-food")
        model.pushBoardNavigationStack("home")
        await model.selectBoard(id: "food")
        XCTAssertEqual(model.guidedWordFinderButtonId, "btn-apple")

        // Going back to Home re-syncs guidance to step 0 (Food).
        await model.navigateBoardBack()
        XCTAssertEqual(model.selectedBoardId, "home")
        XCTAssertEqual(model.guidedWordFinderButtonId, "btn-food")

        // Returning to Food and activating Apple completes and clears guidance.
        await model.selectBoard(id: "food")
        XCTAssertEqual(model.guidedWordFinderButtonId, "btn-apple")
        model.advanceWordFinderGuidanceIfMatching(boardId: "food", buttonId: "btn-apple")
        XCTAssertNil(model.wordFinderGuidance)
        XCTAssertNil(model.guidedWordFinderButtonId)
    }

    func testWordFinderGuidanceCanBeStoppedAndBlankQuerySkipsService() async {
        let service = FakeScreensService()
        let set = FakeScreensService.makeBoardSet(id: "set-1", name: "Core", rootBoardId: "home", boardIds: ["home"], updatedAt: 1_000)
        service.boardSets = [set]
        service.boardsById["home"] = FakeScreensService.makeBoard(id: "home", name: "Home")

        let model = makeModel(service: service)
        await model.loadBoardSets()

        let emptyResults = await model.findWords(query: "   ", includeHidden: true)
        XCTAssertTrue(emptyResults.isEmpty)
        XCTAssertNil(service.lastFindWordsQuery)

        let match = WordFinderMatchInfo(
            targetBoardId: "home",
            targetBoardName: "Home",
            buttonId: "btn-yes",
            label: "Yes",
            vocalization: nil,
            isHidden: true,
            startsFromRoot: false,
            steps: [
                WordFinderStepInfo(
                    boardId: "home",
                    boardName: "Home",
                    buttonId: "btn-yes",
                    buttonLabel: "Yes",
                    targetBoardId: nil,
                    isHidden: true
                )
            ],
            formattedPath: "Home → Yes"
        )
        await model.startWordFinderGuidance(match)
        XCTAssertEqual(model.guidedWordFinderButtonId, "btn-yes")

        model.stopWordFinderGuidance()
        XCTAssertNil(model.wordFinderGuidance)
        XCTAssertNil(model.guidedWordFinderButtonId)
    }
}

private enum FakeScreensError: Error {
    case persistence
}

private final class TrackingScreensSubscription: CancellableSubscription {
    var cancelled = false
    func cancel() {
        cancelled = true
    }
}

private final class FakeScreensEditingAccessService: EditingAccessService {
    var enabled: Bool
    var unlocked: Bool

    init(enabled: Bool = false, unlocked: Bool = true) {
        self.enabled = enabled
        self.unlocked = unlocked
    }

    func state() async throws -> EditingAccessSnapshot {
        EditingAccessSnapshot(enabled: enabled, unlocked: unlocked, supported: true, retryNotBefore: 0)
    }
    func unlock(code: String) async throws -> Bool { true }
    func configure(code: String) async throws {}
    func disable(code: String) async throws -> Bool { true }
    func lock() { unlocked = false }
}

private final class StubScreensAppSettingsService: AppSettingsService {
    func loadSnapshot(fallbackUseSystemTts: Bool) async throws -> AppSettingsSnapshot { AppSettingsSnapshot() }
    func updateLikelyNextPageEnabled(_ enabled: Bool) async throws {}
    func updateSymbolSearchEnabled(_ enabled: Bool) async throws {}
    func updateShowSensitiveSymbols(_ enabled: Bool) async throws {}
    func updateSelectOnTouchDown(_ enabled: Bool) async throws {}
    func updateSelectOnTouchExit(_ enabled: Bool) async throws {}
    func updateSwipeBetweenPages(_ enabled: Bool) async throws {}
    func updateScanningEnabled(_ enabled: Bool) async throws {}
    func updateScanPlaybackAreaEnabled(_ enabled: Bool) async throws {}
    func updateScanInputFieldEnabled(_ enabled: Bool) async throws {}
    func updateScanPhraseGridEnabled(_ enabled: Bool) async throws {}
    func updateScanCategoryItemsEnabled(_ enabled: Bool) async throws {}
    func updateScanTopBarEnabled(_ enabled: Bool) async throws {}
    func updateScanPhraseGridOrder(_ order: String) async throws {}
    func updateScanDwellTimeSeconds(_ seconds: Float) async throws {}
    func updateScanAutoAdvanceSeconds(_ seconds: Float) async throws {}
    func updateShowLabels(_ enabled: Bool) async throws {}
    func updateShowSymbols(_ enabled: Bool) async throws {}
    func updateLabelAtTop(_ enabled: Bool) async throws {}
    func updateGridColumns(_ columns: Int32) async throws {}
    func updateHighContrastMode(_ enabled: Bool) async throws {}
    func updateSmartGrammarEnabled(_ enabled: Bool) async throws {}
    func saveWording(selection: String, wording: String) async throws {}
    func forgetWording(selection: String) async throws {}
    func personalWordings() async throws -> [Shared.PersonalWording] { [] }
    func updateWordTypeColorScheme(_ scheme: String) async throws {}
    func updateHoldToSelectMillis(_ millis: Int64) async throws {}
    func updateDwellToSelectMillis(_ millis: Int64) async throws {}
    func updateDwellRearmDelayMillis(_ millis: Int64) async throws {}
    func updateSelectKeyBinding(_ binding: String) async throws {}
    func updateRestModeKeyBinding(_ binding: String) async throws {}
    func updatePointerEmphasis(style: String, scale: Float) async throws {}
    func updateSelectionHighlightMillis(_ millis: Int64) async throws {}
    func updateSelectionDebounceMillis(_ millis: Int64) async throws {}
    func updateSelectionSoundEnabled(_ enabled: Bool) async throws {}
    func updateAuditoryFishingEnabled(_ enabled: Bool) async throws {}
    func updateRouteAuditoryPreviewToHeadphones(_ enabled: Bool) async throws {}
    func updateSpeechOutput(_ output: String) async throws {}
    func updateSpeechPolicy(_ policy: String) async throws {}
    func updateBoardShowMessageBar(_ enabled: Bool) async throws {}
    func updateBoardShowSpeakButton(_ enabled: Bool) async throws {}
    func updateUsageLoggingEnabled(_ enabled: Bool) async throws {}
    func updateHistoryVisible(_ visible: Bool) async throws {}
    func updateFeatureUsageReportingEnabled(_ enabled: Bool) async throws {}
    func updateStartupUsesScreens(_ enabled: Bool) async throws {}
    func updateStartupBoardSetId(_ id: String?) async throws {}
    func updateUserName(_ userName: String) async throws {}
    func updatePowerSavingOptimizationsEnabled(_ enabled: Bool) async throws {}
    func speechPolicySpeaksSelection(policy: String, behavior: String) -> Bool { true }
}

private final class FakeScreensService: ScreensService {
    var boardSets: [Shared.ObfBoardSet] = []
    var boardsById: [String: Shared.ObfBoard] = [:]
    var cellsByBoardId: [String: [Shared.IosBoardCell]] = [:]
    var fieldsByBoardId: [String: [Shared.IosBoardFieldItem]] = [:]
    var resolvedSettings = Shared.IosResolvedBoardSettings(
        showLabels: true,
        showSymbols: true,
        labelAtTop: false,
        showMessageBar: true,
        showSpeakButton: true,
        messageBarEditable: false,
        activationBehavior: "SpeakAndAdd",
        returnBehavior: "Stay",
        speechPolicy: nil,
        messageBarActions: ["Speak"],
        cellGapDp: nil,
        outerMarginDp: nil
    )
    var listBoardSetsError: Error? = nil
    var sentenceCachingError: Error? = nil
    var sentenceCachingHook: (() async throws -> Void)? = nil
    var backgroundImageError: Error? = nil
    var exportError: Error? = nil
    var exportResult = Shared.BoardSetExportResult(status: .success, fileName: "Screen.obz")

    var upsertCalls = 0
    var lastUpsertedAlternateActions: [Shared.IosAlternateButtonAction]? = nil
    var clearCalls = 0
    var toggleHiddenCalls = 0
    var setPageHiddenCalls = 0
    var setScreenHiddenCalls = 0
    var backgroundImageCalls = 0
    var predictionObserver: ((Shared.PredictionUpdate) -> Void)?
    var predictionSubscriptions: [TrackingScreensSubscription] = []
    var wordFinderMatches: [Shared.IosWordFinderMatch] = []
    var lastFindWordsQuery: String? = nil
    var lastFindWordsCurrentBoardId: String? = nil
    var lastFindWordsIncludeHidden: Bool? = nil

    static func makeBoardSet(
        id: String,
        name: String,
        rootBoardId: String,
        boardIds: [String],
        isLocked: Bool = false,
        cacheWholeSentences: Bool = true,
        updatedAt: Int64
    ) -> Shared.ObfBoardSet {
        Shared.ObfBoardSet(
            id: id,
            name: name,
            rootBoardId: rootBoardId,
            boardIds: boardIds,
            isLocked: isLocked,
            cacheWholeSentences: cacheWholeSentences,
            screenSettings: Shared.BoardSettingsOverrides(
                showLabels: nil,
                showSymbols: nil,
                labelAtTop: nil,
                showMessageBar: nil,
                showSpeakButton: nil,
                messageBarEditable: nil,
                activationBehavior: nil,
                returnBehavior: nil,
                speechPolicy: nil,
                cacheSpeech: nil,
                messageBarActions: nil,
                cellGapDp: nil,
                outerMarginDp: nil
            ),
            kind: .user,
            remoteLink: nil,
            createdAt: updatedAt,
            updatedAt: updatedAt
        )
    }

    static func makeBoard(id: String, name: String) -> Shared.ObfBoard {
        Shared.ObfBoard(
            format: "open-board-0.1",
            id: id,
            locale: "en-US",
            url: nil,
            name: name,
            descriptionHtml: nil,
            backgroundColor: nil,
            buttons: [],
            images: [],
            grid: Shared.ObfGrid(rows: 2, columns: 2, order: [[NSNull(), NSNull()], [NSNull(), NSNull()]]),
            sounds: [],
            strings: [:],
            license: nil,
            extensions: [:]
        )
    }

    static func makeCell(
        row: Int32,
        col: Int32,
        buttonId: String,
        label: String?,
        actions: [String] = [],
        alternateActions: [Shared.IosAlternateButtonAction] = []
    ) -> Shared.IosBoardCell {
        Shared.IosBoardCell(
            row: row,
            col: col,
            buttonId: buttonId,
            label: label,
            vocalization: nil,
            backgroundColor: nil,
            resolvedBackgroundColor: nil,
            wordType: nil,
            borderColor: nil,
            linkedBoardId: nil,
            imageId: nil,
            imageUrl: nil,
            hidden: false,
            actions: actions,
            soundId: nil,
            soundDataUrl: nil,
            soundPath: nil,
            shape: "rounded",
            language: nil,
            mathMode: false,
            alternateActions: alternateActions
        )
    }

    func emitPrediction(words: [String]) {
        predictionObserver?(
            Shared.PredictionUpdate(
                status: .success,
                predictions: Shared.PredictionResult(words: words, letters: [])
            )
        )
    }

    var listBoardSetsCallCount = 0
    var loadedSnapshotBoardIds: [String] = []

    func listBoardSets() async throws -> [Shared.ObfBoardSet] {
        listBoardSetsCallCount += 1
        if let listBoardSetsError { throw listBoardSetsError }
        return boardSets
    }

    func getBoard(id: String) async throws -> Shared.ObfBoard? { boardsById[id] }
    func loadBoardSnapshot(boardId: String) async throws -> Shared.IosBoardSnapshot? {
        loadedSnapshotBoardIds.append(boardId)
        guard let board = boardsById[boardId] else { return nil }
        return Shared.IosBoardSnapshot(
            board: board,
            settings: resolvedSettings,
            cells: cellsByBoardId[boardId] ?? [],
            fieldItems: fieldsByBoardId[boardId] ?? []
        )
    }
    func listBoardCells(boardId: String) async throws -> [Shared.IosBoardCell] { cellsByBoardId[boardId] ?? [] }
    func listBoardFieldItems(boardId: String) async throws -> [Shared.IosBoardFieldItem] { fieldsByBoardId[boardId] ?? [] }
    func resolveBoardSettings(boardId: String) async throws -> Shared.IosResolvedBoardSettings { resolvedSettings }
    func availableFieldSpans(boardId: String, row: Int32, col: Int32) async throws -> [Shared.IosGridFieldSpan] { [] }
    func resizeBoardField(boardId: String, row: Int32, col: Int32, rowSpan: Int32, columnSpan: Int32) async throws {}
    func moveBoardField(boardId: String, fromRow: Int32, fromCol: Int32, toRow: Int32, toCol: Int32) async throws -> Bool { true }

    func updateBoardSetSentenceCaching(id: String, enabled: Bool) async throws -> Shared.ObfBoardSet {
        if let sentenceCachingHook { try await sentenceCachingHook() }
        if let sentenceCachingError { throw sentenceCachingError }
        return boardSets.first(where: { $0.id == id }) ?? Self.makeBoardSet(id: id, name: "Screen", rootBoardId: "home", boardIds: ["home"], cacheWholeSentences: enabled, updatedAt: 1)
    }

    func previewSpeech(name: String, text: String, paragraphsPerPage: Int32) throws -> [Shared.SpeechImportPage] { [] }
    func importSpeech(name: String, text: String, paragraphsPerPage: Int32, previousLabel: String, nextLabel: String) async throws -> Shared.ObfBoardSet {
        Self.makeBoardSet(id: "speech-1", name: name, rootBoardId: "home", boardIds: ["home"], updatedAt: 1)
    }
    var importStatus: Shared.BoardSetImportStatus = .success
    func importBoardSet(path: String) async throws -> Shared.BoardSetImportResult {
        guard importStatus == .success else { return Shared.BoardSetImportResult(status: importStatus, boardSet: nil) }
        let set = Self.makeBoardSet(id: "imported-1", name: "Hjem", rootBoardId: "home", boardIds: ["home"], updatedAt: 9_000)
        boardSets.append(set)
        return Shared.BoardSetImportResult(status: .success, boardSet: set)
    }
    var speechSource: Shared.SpeechScreenSource?
    var customizedButtons: Int32 = 0
    var updatedSpeeches: [String] = []
    func speechSource(id: String) async throws -> Shared.SpeechScreenSource? { speechSource }
    func updateSpeech(
        id: String,
        edited: Shared.SpeechScreenSource,
        previousLabel: String,
        nextLabel: String,
        allowLostButtons: Bool
    ) async throws -> any Shared.SpeechUpdateResult {
        if customizedButtons > 0 && !allowLostButtons {
            return SpeechUpdateResultWouldLoseButtons(count: customizedButtons)
        }
        updatedSpeeches.append("\(id): \(edited.text)")
        return SpeechUpdateResultSaved(
            boardSet: Self.makeBoardSet(id: id, name: edited.name, rootBoardId: "home", boardIds: ["home"], updatedAt: 1)
        )
    }
    var speechDocumentResult: any Shared.SpeechDocumentResult =
        SpeechDocumentResultFailed(failure: .unreadable)
    var speechLinks: [String] = []
    func speechFromDocxFile(path: String, fileName: String?) async throws -> any Shared.SpeechDocumentResult {
        speechDocumentResult
    }
    func speechFromLink(link: String) async throws -> any Shared.SpeechDocumentResult {
        speechLinks.append(link)
        return speechDocumentResult
    }
    func createBoardSet(name: String, rows: Int32, columns: Int32, rootBoardName: String) async throws -> Shared.ObfBoardSet {
        Self.makeBoardSet(id: "new-1", name: name, rootBoardId: "home", boardIds: ["home"], updatedAt: 1)
    }
    func createKeyboardBoardSet(name: String, preset: String) async throws -> Shared.ObfBoardSet {
        Self.makeBoardSet(id: "kb-1", name: name, rootBoardId: "home", boardIds: ["home"], updatedAt: 1)
    }
    var starterDownloadFails = false
    var starterRequests: [String] = []
    func previewStarterScreen(cells: Int32, languageCode: String) async throws -> Shared.IosStarterScreenPreview {
        throw URLError(.notConnectedToInternet)
    }
    func installStarterScreen(cells: Int32, languageCode: String) async throws -> Shared.StarterScreenInstallResultInstalled {
        starterRequests.append("\(cells)-\(languageCode)")
        if starterDownloadFails { throw URLError(.notConnectedToInternet) }
        let set = Self.makeBoardSet(id: "starter-1", name: "Kerneord 6×6", rootBoardId: "home", boardIds: ["home"], updatedAt: 9_000)
        boardSets.append(set)
        return Shared.StarterScreenInstallResultInstalled(boardSet: set, missingSymbols: 0)
    }
    func createBoard(boardSetId: String, name: String, rows: Int32, columns: Int32) async throws -> Shared.ObfBoard {
        Self.makeBoard(id: "new-page", name: name)
    }
    func createKeyboardBoard(boardSetId: String, name: String, rows: Int32, columns: Int32, layout: String) async throws -> Shared.ObfBoard {
        Self.makeBoard(id: "new-kb-page", name: name)
    }
    func setBoardBackgroundImage(boardSetId: String, boardId: String, imageUrl: String?, fit: String) async throws -> Shared.ObfBoard {
        backgroundImageCalls += 1
        if let backgroundImageError { throw backgroundImageError }
        return boardsById[boardId] ?? Self.makeBoard(id: boardId, name: "Page")
    }
    func backgroundImageUrl(board: Shared.ObfBoard) -> String? { nil }
    func backgroundImageFit(board: Shared.ObfBoard) -> String { "Fill" }
    func boardKeyboardLayout(board: Shared.ObfBoard) -> String? { nil }
    func boardUsesSpellingMode(board: Shared.ObfBoard) -> Bool { false }
    func upsertBoardCellButton(
        boardId: String,
        row: Int32,
        col: Int32,
        label: String?,
        vocalization: String?,
        backgroundColor: String?,
        borderColor: String?,
        linkedBoardId: String?,
        imageUrl: String?,
        clearImage: Bool,
        actions: [String],
        wordType: String?,
        applyAppearance: Bool,
        hidden: Bool,
        shape: String?,
        language: String?,
        mathMode: Bool,
        recordingPath: String?,
        clearRecording: Bool,
        applyAlternateActions: Bool,
        alternateActions: [Shared.IosAlternateButtonAction]
    ) async throws -> Shared.ObfBoard {
        upsertCalls += 1
        lastUpsertedAlternateActions = applyAlternateActions ? alternateActions : nil
        return boardsById[boardId] ?? Self.makeBoard(id: boardId, name: "Page")
    }
    func clearBoardCellButton(boardId: String, row: Int32, col: Int32) async throws -> Shared.ObfBoard {
        clearCalls += 1
        return boardsById[boardId] ?? Self.makeBoard(id: boardId, name: "Page")
    }
    func toggleButtonHidden(boardSetId: String, boardId: String, buttonId: String) async throws -> Shared.ObfBoard {
        toggleHiddenCalls += 1
        return boardsById[boardId] ?? Self.makeBoard(id: boardId, name: "Page")
    }
    func setPageButtonsHidden(boardSetId: String, boardId: String, hidden: Bool) async throws -> Shared.ObfBoard {
        setPageHiddenCalls += 1
        return boardsById[boardId] ?? Self.makeBoard(id: boardId, name: "Page")
    }
    func setScreenButtonsHidden(boardSetId: String, hidden: Bool) async throws -> Bool {
        setScreenHiddenCalls += 1
        return true
    }
    func touchBoardSet(id: String) async throws -> Shared.ObfBoardSet {
        boardSets.first(where: { $0.id == id }) ?? Self.makeBoardSet(id: id, name: "Screen", rootBoardId: "home", boardIds: ["home"], updatedAt: 1)
    }
    func renameBoardSet(boardSetId: String, name: String) async throws -> Shared.ObfBoardSet {
        Self.makeBoardSet(id: boardSetId, name: name, rootBoardId: "home", boardIds: ["home"], updatedAt: 1)
    }
    func renameBoard(boardSetId: String, boardId: String, name: String) async throws -> Shared.ObfBoard {
        Self.makeBoard(id: boardId, name: name)
    }
    func resizeBoard(boardSetId: String, boardId: String, rows: Int32, columns: Int32) async throws -> Shared.ObfBoard {
        Self.makeBoard(id: boardId, name: "Page")
    }
    func setBoardBackgroundColor(boardSetId: String, boardId: String, backgroundColor: String?) async throws -> Shared.ObfBoard {
        Self.makeBoard(id: boardId, name: "Page")
    }
    func boardSettingsDraft(boardSetId: String, boardId: String, forPage: Bool) async throws -> Shared.IosBoardSettingsDraft {
        Shared.IosBoardSettingsDraft(
            showLabels: "inherit",
            showSymbols: "inherit",
            labelAtTop: "inherit",
            showMessageBar: "inherit",
            showSpeakButton: "inherit",
            messageBarEditable: "inherit",
            activationBehavior: "inherit",
            returnBehavior: "inherit",
            cacheSpeech: "inherit",
            cellGapDp: nil,
            outerMarginDp: nil
        )
    }
    func updateMessageBarActions(boardSetId: String, actions: [String]) async throws {}
    func updateBoardSettings(
        boardSetId: String,
        boardId: String,
        forPage: Bool,
        showLabels: String,
        showSymbols: String,
        labelAtTop: String,
        showMessageBar: String,
        showSpeakButton: String,
        messageBarEditable: String,
        activationBehavior: String,
        returnBehavior: String,
        cacheSpeech: String,
        cellGapDp: Int32?,
        outerMarginDp: Int32?
    ) async throws {}
    func setRootBoard(boardSetId: String, boardId: String) async throws -> Shared.ObfBoardSet {
        Self.makeBoardSet(id: boardSetId, name: "Screen", rootBoardId: boardId, boardIds: [boardId], updatedAt: 1)
    }
    func deleteBoard(boardSetId: String, boardId: String) async throws -> Shared.ObfBoardSet {
        Self.makeBoardSet(id: boardSetId, name: "Screen", rootBoardId: "home", boardIds: ["home"], updatedAt: 1)
    }
    func toggleBoardSetLocked(id: String) async throws -> Shared.ObfBoardSet {
        Self.makeBoardSet(id: id, name: "Screen", rootBoardId: "home", boardIds: ["home"], isLocked: true, updatedAt: 1)
    }
    func deleteBoardSet(id: String) async throws {}
    func deleteRemoteScreen(screenId: String) async throws -> Shared.RemoteScreenResult {
        Shared.RemoteScreenResult(status: "ok", message: "Deleted")
    }
    func duplicateBoardSet(id: String) async throws -> Shared.ObfBoardSet {
        Self.makeBoardSet(id: "dup-1", name: "Copy", rootBoardId: "home", boardIds: ["home"], updatedAt: 1)
    }
    func shareBoardSetAsObz(id: String) async throws -> Shared.BoardSetExportResult {
        if let exportError { throw exportError }
        return exportResult
    }
    func shareBoardSetAsGridset(id: String) async throws -> Shared.BoardSetExportResult {
        if let exportError { throw exportError }
        return exportResult
    }
    func syncRemoteScreensAutomatic(force: Bool) async throws -> Bool { false }
    func updateBoardSetSpeechCacheOnline(online: Bool) {}
    func cacheAllBoardSetFields() async throws {}
    func retryBoardSetSpeechCaching() async throws {}
    func boardReturnBehavior(behavior: String, currentBoardId: String?, boardStack: [String], rootBoardId: String, stayOnCurrentPage: Bool) -> Shared.IosBoardReturnResult {
        if stayOnCurrentPage {
            return Shared.IosBoardReturnResult(boardId: currentBoardId, boardStack: boardStack)
        }
        if behavior == "Previous", let prev = boardStack.last {
            return Shared.IosBoardReturnResult(boardId: prev, boardStack: Array(boardStack.dropLast()))
        }
        if behavior == "StartPage" {
            return Shared.IosBoardReturnResult(boardId: rootBoardId, boardStack: [])
        }
        return Shared.IosBoardReturnResult(boardId: currentBoardId, boardStack: boardStack)
    }
    func canStayOnCurrentPage(behavior: String, currentBoardId: String?, boardStack: [String], rootBoardId: String) -> Bool {
        guard behavior != "Stay", let currentBoardId else { return false }
        let result = boardReturnBehavior(
            behavior: behavior,
            currentBoardId: currentBoardId,
            boardStack: boardStack,
            rootBoardId: rootBoardId,
            stayOnCurrentPage: false
        )
        return result.boardId != nil && result.boardId != currentBoardId
    }
    func nGramPredictionInsertion(sentence: String, suggestion: String) -> String { suggestion }
    func boardButtonIsVisible(hidden: Bool, isEditMode: Bool, showHiddenButtons: Bool) -> Bool {
        !hidden || isEditMode || showHiddenButtons
    }
    func boardFieldFontScale(rowSpan: Int32, columnSpan: Int32) -> Float { 1.0 }
    func findWords(
        boardSetId: String,
        query: String,
        currentBoardId: String?,
        includeHidden: Bool
    ) async throws -> [Shared.IosWordFinderMatch] {
        lastFindWordsQuery = query
        lastFindWordsCurrentBoardId = currentBoardId
        lastFindWordsIncludeHidden = includeHidden
        return wordFinderMatches
    }
    func observePredictions(context: String, maxWords: Int32, maxLetters: Int32, onChange: @escaping (Shared.PredictionUpdate) -> Void) -> any CancellableSubscription {
        predictionObserver = onChange
        let sub = TrackingScreensSubscription()
        predictionSubscriptions.append(sub)
        return sub
    }
}
