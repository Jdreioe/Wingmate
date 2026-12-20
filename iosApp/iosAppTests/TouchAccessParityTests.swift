import Combine
import XCTest
import Shared
@testable import Wingmate

final class TouchAccessParityTests: XCTestCase {

    func testTouchExitSlideExploreActivateAndCancelOutside() {
        let controller = TouchExitController()

        let begin = controller.begin(targetId: "btn-1")
        XCTAssertEqual((begin as? TouchExitEffectPreview)?.targetId, "btn-1")
        XCTAssertEqual(controller.state.activeTargetId, "btn-1")

        // Moving inside the same Button does not re-emit preview.
        XCTAssertNil(controller.move(targetId: "btn-1"))

        // Sliding to a neighbor updates highlight and emits preview.
        let moved = controller.move(targetId: "btn-2")
        XCTAssertEqual((moved as? TouchExitEffectPreview)?.targetId, "btn-2")
        XCTAssertEqual(controller.state.activeTargetId, "btn-2")

        // Lifting on the Button activates it and clears highlight.
        let release = controller.release(targetId: "btn-2")
        XCTAssertEqual((release as? TouchExitEffectActivate)?.targetId, "btn-2")
        XCTAssertFalse(controller.state.isTracking)
        XCTAssertNil(controller.state.activeTargetId)

        // Sliding off and lifting outside cancels safely.
        _ = controller.begin(targetId: "btn-1")
        _ = controller.move(targetId: nil)
        XCTAssertNil(controller.state.activeTargetId)
        XCTAssertTrue(controller.release(targetId: nil) is TouchExitEffectCancelled)
        XCTAssertFalse(controller.state.isTracking)
    }

    func testTouchExitHeldFingerIsIgnoredAfterLayoutChangeUntilLift() {
        let controller = TouchExitController()
        var latch = TouchExitLiftLatch()

        // Finger down on btn-1, then the grid layout changes under it.
        _ = controller.begin(targetId: "btn-1")
        _ = controller.cancel()
        latch.cancel(fingerDown: true)
        XCTAssertTrue(latch.ignoresFinger)

        // The held finger slides onto the Button now under it: no highlight, no preview.
        XCTAssertNil(controller.move(targetId: "btn-2"))
        XCTAssertNil(controller.state.activeTargetId)

        // Lifting is ignored and clears the latch.
        XCTAssertTrue(latch.lift())
        XCTAssertTrue(controller.release(targetId: "btn-2") is TouchExitEffectCancelled)
        XCTAssertFalse(latch.ignoresFinger)

        // A fresh touch works normally.
        XCTAssertFalse(latch.lift())
        XCTAssertEqual((controller.begin(targetId: "btn-2") as? TouchExitEffectPreview)?.targetId, "btn-2")
        XCTAssertEqual((controller.release(targetId: "btn-2") as? TouchExitEffectActivate)?.targetId, "btn-2")

        // Cancelling with no finger down never latches the next touch.
        latch.cancel(fingerDown: false)
        XCTAssertFalse(latch.ignoresFinger)

        // Page switch while held: the old grid unmounts before its gesture ends, so the new
        // grid resets the latch and the first touch on the new Page activates.
        _ = controller.begin(targetId: "btn-1")
        _ = controller.cancel()
        latch.cancel(fingerDown: true)
        latch.reset()
        XCTAssertFalse(latch.ignoresFinger)
        XCTAssertEqual((controller.begin(targetId: "page-b-btn") as? TouchExitEffectPreview)?.targetId, "page-b-btn")
        XCTAssertFalse(latch.lift())
        XCTAssertEqual((controller.release(targetId: "page-b-btn") as? TouchExitEffectActivate)?.targetId, "page-b-btn")
    }

    func testKeyguardSpacingCustomGapLeavesGutterUnselectable() {
        let layout = BoardFoldLayout.compute(
            rows: 2,
            columns: 2,
            contentWidth: 400,
            contentHeight: 300,
            gap: 24,
            gridInset: 20,
            division: nil
        )
        let leftCell = layout.frame(row: 0, column: 0, rowSpan: 1, columnSpan: 1)
        let rightCell = layout.frame(row: 0, column: 1, rowSpan: 1, columnSpan: 1)
        XCTAssertEqual(rightCell.minX - leftCell.maxX, 24, accuracy: 0.01)

        // Point inside the 24pt keyguard gap hits neither cell.
        let gutterPoint = CGPoint(x: leftCell.maxX + 12, y: leftCell.midY)
        XCTAssertNil(layout.cellAddress(at: gutterPoint))
        XCTAssertFalse(leftCell.contains(gutterPoint))
        XCTAssertFalse(rightCell.contains(gutterPoint))
    }

    func testDwellRearmDelayAppliesToSharedAccessInputController() {
        let controller = AccessInputController()
        controller.rearmDelayMillis = 200
        controller.targetEntered(targetId: "board:btn-1", nowMillis: 0)

        XCTAssertNil(controller.tick(nowMillis: 600, dwellMillis: 500))
        let activated = controller.tick(nowMillis: 700, dwellMillis: 500)
        XCTAssertEqual(activated?.targetId, "board:btn-1")
    }

    func testPhraseSubtreeCapturesCategoryAndChildrenInParentFirstOrderForUndo() {
        let category = Phrase(
            id: "cat-1",
            text: "Food",
            name: nil,
            backgroundColor: nil,
            imageUrl: nil,
            parentId: nil,
            linkedBoardId: "cat-1",
            createdAt: 1,
            recordingPath: nil,
            isGridItem: KotlinBoolean(value: false),
            isHidden: false
        )
        let child = Phrase(
            id: "p-1",
            text: "Apple",
            name: nil,
            backgroundColor: nil,
            imageUrl: nil,
            parentId: "cat-1",
            linkedBoardId: nil,
            createdAt: 2,
            recordingPath: "/tmp/apple.m4a",
            isGridItem: KotlinBoolean(value: true),
            isHidden: false
        )
        let subtree = PhraseTreeKt.phraseSubtree(phrases: [category, child], rootId: "cat-1")
        XCTAssertEqual(subtree.map(\.id), ["cat-1", "p-1"])
    }

    func testTouchExitPrecedenceAndPageSwipeGating() {
        XCTAssertTrue(
            TouchExitControllerKt.touchExitIsActive(
                isEditMode: false,
                holdToSelectMillis: 0,
                selectOnTouchDown: false,
                selectOnTouchExit: true
            )
        )
        XCTAssertFalse(
            TouchExitControllerKt.touchExitIsActive(
                isEditMode: true,
                holdToSelectMillis: 0,
                selectOnTouchDown: false,
                selectOnTouchExit: true
            )
        )
        XCTAssertFalse(
            TouchExitControllerKt.touchExitIsActive(
                isEditMode: false,
                holdToSelectMillis: 200,
                selectOnTouchDown: false,
                selectOnTouchExit: true
            )
        )
        XCTAssertFalse(
            TouchExitControllerKt.pageSwipeIsActive(
                isEditMode: false,
                swipeBetweenPages: true,
                holdToSelectMillis: 0,
                selectOnTouchDown: false,
                selectOnTouchExit: true,
                disableOnHoldToSelect: true
            )
        )
        XCTAssertTrue(
            TouchExitControllerKt.pageSwipeIsActive(
                isEditMode: false,
                swipeBetweenPages: true,
                holdToSelectMillis: 200,
                selectOnTouchDown: false,
                selectOnTouchExit: true,
                disableOnHoldToSelect: false
            )
        )
    }

    func testEffectiveKeyguardSpacingClampsNarrowViewportAndPreservesPageZeroOverride() {
        let narrow = BoardSettingsKt.effectiveKeyguardSpacing(
            viewportWidthDp: 390,
            viewportHeightDp: 600,
            columns: 7,
            rows: 4,
            desiredHorizontalGapDp: Double(BoardSettingsKt.MAX_KEYGUARD_CELL_GAP_DP),
            desiredVerticalGapDp: Double(BoardSettingsKt.MAX_KEYGUARD_CELL_GAP_DP),
            desiredOuterMarginDp: Double(BoardSettingsKt.MAX_KEYGUARD_OUTER_MARGIN_DP),
            minimumCellSizeDp: BoardSettingsKt.MIN_KEYGUARD_CELL_SIZE_DP,
            heightFraction: 1.0,
            constrainHeight: true
        )
        let gap = min(narrow.horizontalGapDp, narrow.verticalGapDp)
        let cellWidth = (390 - narrow.outerMarginDp * 2 - gap * 6) / 7
        XCTAssertGreaterThanOrEqual(cellWidth, BoardSettingsKt.MIN_KEYGUARD_CELL_SIZE_DP - 0.001)

        // Saved gridHeightFraction (50% of 400pt with 6 rows and 48pt gap) clamps against final grid height.
        let halfHeight = BoardSettingsKt.effectiveKeyguardSpacing(
            viewportWidthDp: 400,
            viewportHeightDp: 400,
            columns: 4,
            rows: 6,
            desiredHorizontalGapDp: Double(BoardSettingsKt.MAX_KEYGUARD_CELL_GAP_DP),
            desiredVerticalGapDp: Double(BoardSettingsKt.MAX_KEYGUARD_CELL_GAP_DP),
            desiredOuterMarginDp: 8,
            minimumCellSizeDp: BoardSettingsKt.MIN_KEYGUARD_CELL_SIZE_DP,
            heightFraction: 0.5,
            constrainHeight: true
        )
        let halfGap = min(halfHeight.horizontalGapDp, halfHeight.verticalGapDp)
        let halfContentHeight = (400 - halfHeight.outerMarginDp * 2) * halfHeight.effectiveHeightFraction
        let halfCellHeight = (halfContentHeight - halfGap * 5) / 6
        XCTAssertGreaterThanOrEqual(halfCellHeight, BoardSettingsKt.MIN_KEYGUARD_CELL_SIZE_DP - 0.001)

        // Small saved fraction (0.30 on 400pt with 6 rows) lifts effectiveHeightFraction so cells stay >= 24pt.
        let tinyFraction = BoardSettingsKt.effectiveKeyguardSpacing(
            viewportWidthDp: 400,
            viewportHeightDp: 400,
            columns: 4,
            rows: 6,
            desiredHorizontalGapDp: 16,
            desiredVerticalGapDp: 16,
            desiredOuterMarginDp: 8,
            minimumCellSizeDp: BoardSettingsKt.MIN_KEYGUARD_CELL_SIZE_DP,
            heightFraction: 0.30,
            constrainHeight: true
        )
        let tinyGap = min(tinyFraction.horizontalGapDp, tinyFraction.verticalGapDp)
        let tinyContentHeight = (400 - tinyFraction.outerMarginDp * 2) * tinyFraction.effectiveHeightFraction
        let tinyCellHeight = (tinyContentHeight - tinyGap * 5) / 6
        XCTAssertGreaterThanOrEqual(tinyCellHeight, BoardSettingsKt.MIN_KEYGUARD_CELL_SIZE_DP - 0.001)

        let tabletFraction = BoardSettingsKt.effectiveKeyguardSpacing(
            viewportWidthDp: 1000,
            viewportHeightDp: 1000,
            columns: 4,
            rows: 6,
            desiredHorizontalGapDp: 16,
            desiredVerticalGapDp: 16,
            desiredOuterMarginDp: 8,
            minimumCellSizeDp: BoardSettingsKt.MIN_KEYGUARD_CELL_SIZE_DP,
            heightFraction: 0.30,
            constrainHeight: true
        )
        XCTAssertEqual(tabletFraction.effectiveHeightFraction, 0.30, accuracy: 0.001)

        // Explicit 0 pt on a Page overrides a non-zero Screen keyguard spacing.
        let screen = BoardSettingsOverrides(
            showLabels: nil, showSymbols: nil, labelAtTop: nil,
            showMessageBar: nil, showSpeakButton: nil, messageBarEditable: nil,
            activationBehavior: nil, returnBehavior: nil, speechPolicy: nil,
            cacheSpeech: nil, messageBarActions: nil,
            cellGapDp: KotlinInt(int: 20), outerMarginDp: KotlinInt(int: 24)
        )
        let page = BoardSettingsOverrides(
            showLabels: nil, showSymbols: nil, labelAtTop: nil,
            showMessageBar: nil, showSpeakButton: nil, messageBarEditable: nil,
            activationBehavior: nil, returnBehavior: nil, speechPolicy: nil,
            cacheSpeech: nil, messageBarActions: nil,
            cellGapDp: KotlinInt(int: 0), outerMarginDp: KotlinInt(int: 0)
        )
        let resolved = BoardSettingsKt.resolveBoardSettings(
            appShowLabels: true,
            appShowSymbols: true,
            appLabelAtTop: false,
            appShowMessageBar: true,
            appShowSpeakButton: true,
            appMessageBarEditable: true,
            appActivationBehavior: .speakandadd,
            appReturnBehavior: .stay,
            screen: screen,
            page: page
        )
        XCTAssertEqual(resolved.cellGapDp?.intValue, 0)
        XCTAssertEqual(resolved.outerMarginDp?.intValue, 0)
    }

    @MainActor
    func testIosViewModelSyncsRearmDelayAtInit() {
        let model = IosViewModel()
        XCTAssertEqual(model.settings.accessInput.rearmDelayMillis, ModelKt.DEFAULT_DWELL_REARM_DELAY_MILLIS)
        model.settings.setDwellRearmDelayMillis(250)
        XCTAssertEqual(model.settings.accessInput.rearmDelayMillis, 250)
    }

    @MainActor
    func testIosPhraseUndoRemainsRecoverableAfterFailedRestore() {
        let model = IosViewModel()
        let idleUndo = Shared.PhraseListStoreDeletedPhraseUndo(
            id: 42,
            phrases: [],
            originalIndices: [],
            includesSubItems: false,
            restoreStatus: .idle
        )
        let deletedState = Shared.PhraseListStoreState(
            phrases: [],
            categories: [],
            selectedCategoryId: nil,
            isLoading: false,
            error: nil,
            lastDeletedUndo: idleUndo
        )
        model.communication.syncPhraseUndo(from: deletedState)
        XCTAssertEqual(model.communication.pendingPhraseUndo, PendingPhraseUndo(id: 42, includesSubItems: false, isRestoring: false))

        // Tapping Undo disables Undo and Dismiss while restore is in flight and keeps the banner visible.
        model.communication.undoPendingPhraseDeletion()
        XCTAssertEqual(model.communication.pendingPhraseUndo, PendingPhraseUndo(id: 42, includesSubItems: false, isRestoring: true))

        // Dismiss is ignored while restore is in flight.
        model.communication.dismissPendingPhraseUndo()
        XCTAssertEqual(model.communication.pendingPhraseUndo, PendingPhraseUndo(id: 42, includesSubItems: false, isRestoring: true))

        // An unrelated store error while restoreStatus is still .restoring must NOT re-enable Undo.
        let restoringUndo = Shared.PhraseListStoreDeletedPhraseUndo(
            id: 42,
            phrases: [],
            originalIndices: [],
            includesSubItems: false,
            restoreStatus: .restoring
        )
        let unrelatedErrorState = Shared.PhraseListStoreState(
            phrases: [],
            categories: [],
            selectedCategoryId: nil,
            isLoading: false,
            error: "unrelated update error",
            lastDeletedUndo: restoringUndo
        )
        model.communication.syncPhraseUndo(from: unrelatedErrorState)
        XCTAssertEqual(model.communication.pendingPhraseUndo, PendingPhraseUndo(id: 42, includesSubItems: false, isRestoring: true))

        // A restore failure scoped to this undo entry re-enables Undo so the Communicator can retry.
        let failedUndo = Shared.PhraseListStoreDeletedPhraseUndo(
            id: 42,
            phrases: [],
            originalIndices: [],
            includesSubItems: false,
            restoreStatus: .failed
        )
        let failedState = Shared.PhraseListStoreState(
            phrases: [],
            categories: [],
            selectedCategoryId: nil,
            isLoading: false,
            error: "disk full",
            lastDeletedUndo: failedUndo
        )
        model.communication.syncPhraseUndo(from: failedState)
        XCTAssertEqual(model.communication.pendingPhraseUndo, PendingPhraseUndo(id: 42, includesSubItems: false, isRestoring: false))

        // Retrying and succeeding clears lastDeletedUndo and hides the banner.
        model.communication.undoPendingPhraseDeletion()
        let restoredState = Shared.PhraseListStoreState(
            phrases: [],
            categories: [],
            selectedCategoryId: nil,
            isLoading: false,
            error: nil,
            lastDeletedUndo: nil
        )
        model.communication.syncPhraseUndo(from: restoredState)
        XCTAssertNil(model.communication.pendingPhraseUndo)
    }

    @MainActor
    func testIosTouchExitBlocksStalePageHandoffUntilNewPageCellsLoad() async {
        let model = IosViewModel()
        model.settings.selectionDebounceMillis = 500
        let pageA = ObfBoard(
            format: "open-board-0.1",
            id: "page-a",
            locale: "en",
            url: nil,
            name: "Page A",
            descriptionHtml: nil,
            backgroundColor: nil,
            buttons: [],
            images: [],
            grid: ObfGrid(rows: 1, columns: 2, order: [["b1", "b2"]]),
            sounds: [],
            strings: [:],
            license: nil,
            extensions: [:]
        )
        let pageB = ObfBoard(
            format: "open-board-0.1",
            id: "page-b",
            locale: "en",
            url: nil,
            name: "Page B",
            descriptionHtml: nil,
            backgroundColor: nil,
            buttons: [],
            images: [],
            grid: ObfGrid(rows: 1, columns: 2, order: [["b1", "b2"]]),
            sounds: [],
            strings: [:],
            license: nil,
            extensions: [:]
        )
        let pageACell = BoardCellInfo(
            row: 0,
            col: 0,
            buttonId: "b1",
            label: "Old Button",
            vocalization: nil,
            backgroundColor: nil,
            resolvedBackgroundColor: nil,
            wordType: nil,
            borderColor: nil,
            linkedBoardId: nil,
            imageId: nil,
            imageUrl: nil,
            hidden: false,
            actions: [],
            soundId: nil,
            soundDataUrl: nil,
            soundPath: nil,
            shape: "rectangle",
            language: nil,
            mathMode: false
        )
        let pageBCell = BoardCellInfo(
            row: 0,
            col: 0,
            buttonId: "b1",
            label: "New Button",
            vocalization: nil,
            backgroundColor: nil,
            resolvedBackgroundColor: nil,
            wordType: nil,
            borderColor: nil,
            linkedBoardId: nil,
            imageId: nil,
            imageUrl: nil,
            hidden: false,
            actions: [],
            soundId: nil,
            soundDataUrl: nil,
            soundPath: nil,
            shape: "rectangle",
            language: nil,
            mathMode: false
        )

        var activatedTargets: [(String, String)] = []
        model.screens.selectedBoardId = "page-a"
        model.screens.selectedBoard = pageA
        model.screens.boardCells = [pageACell]
        model.screens.loadedBoardCellsPageId = "page-a"
        XCTAssertTrue(model.screens.boardCellsReady(for: "page-a"))
        XCTAssertFalse(model.screens.boardCellsReady(for: "page-b"))

        let pageATargetId = model.screens.screenButtonAccessTargetId(pageId: "page-a", buttonId: "b1")
        model.screens.registerScreenButtonAccessTarget(pageId: "page-a", row: 0, col: 0, buttonId: "b1") { cell in
            activatedTargets.append(("page-a", cell.label ?? ""))
        }

        // Starting navigation to page-b immediately invalidates page-a before page-b loads.
        model.screens.loadedBoardCellsPageId = nil
        model.screens.selectedBoardId = "page-b"
        XCTAssertFalse(model.screens.boardCellsReady(for: "page-a"))
        XCTAssertFalse(model.screens.boardCellsReady(for: "page-b"))

        // Attempting activation of an old cell or registered dwell/switch target during handoff
        // must be ignored before debounce or speech.
        await model.screens.activateBoardCell(pageACell, onPageId: "page-a", checkDebounce: true)
        model.settings.applyAccessInput(AccessInputEffectActivate(targetId: pageATargetId))
        XCTAssertTrue(activatedTargets.isEmpty)

        // Rendering page-b before its cells arrive still keeps activation and registered targets gated.
        model.screens.selectedBoard = pageB
        XCTAssertFalse(model.screens.boardCellsReady(for: "page-b"))
        let pageBTargetId = model.screens.screenButtonAccessTargetId(pageId: "page-b", buttonId: "b1")
        model.screens.registerScreenButtonAccessTarget(pageId: "page-b", row: 0, col: 0, buttonId: "b1") { cell in
            activatedTargets.append(("page-b", cell.label ?? ""))
        }
        await model.screens.activateBoardCell(pageACell, onPageId: "page-b", checkDebounce: true)
        model.settings.applyAccessInput(AccessInputEffectActivate(targetId: pageBTargetId))
        XCTAssertTrue(activatedTargets.isEmpty)

        // Neither stale attempt consumed the debounce slot for page-a or page-b.
        XCTAssertTrue(model.settings.acceptActivation(targetId: model.screens.screenButtonDebounceKey(pageId: "page-a", buttonId: "b1")))
        XCTAssertTrue(model.settings.acceptActivation(targetId: model.screens.screenButtonDebounceKey(pageId: "page-b", buttonId: "b1")))

        // Once page-b's cells finish loading with the same Button ID ("b1") and different text,
        // page-a's old registered callback stays inert and page-b's callback resolves page-b's live Button.
        model.screens.boardCells = [pageBCell]
        model.screens.loadedBoardCellsPageId = "page-b"
        XCTAssertTrue(model.screens.boardCellsReady(for: "page-b"))
        model.settings.applyAccessInput(AccessInputEffectActivate(targetId: pageATargetId))
        XCTAssertTrue(activatedTargets.isEmpty)
        model.settings.applyAccessInput(AccessInputEffectActivate(targetId: pageBTargetId))
        XCTAssertEqual(activatedTargets.count, 1)
        XCTAssertEqual(activatedTargets.first?.0, "page-b")
        XCTAssertEqual(activatedTargets.first?.1, "New Button")

        // If the cell at (0, 0) changes Button ID, an older registered target ID must not fire it.
        var replacedCell = pageBCell
        replacedCell.buttonId = "b2"
        replacedCell.label = "Replaced Button"
        model.screens.boardCells = [replacedCell]
        model.settings.applyAccessInput(AccessInputEffectActivate(targetId: pageBTargetId))
        XCTAssertEqual(activatedTargets.count, 1)
    }

    @MainActor
    func testIosBoardLayoutRevisionTracksOnlyRealLayoutChanges() {
        let model = IosViewModel()
        let field = BoardFieldItem(row: 0, column: 0, rowSpan: 1, columnSpan: 1, buttonId: "btn-1")
        model.screens.boardFieldItems = [field]
        let rendered = model.screens.boardLayoutRevision

        // Republishing identical data (e.g. a no-op background sync) keeps a held gesture valid.
        model.screens.boardFieldItems = [field]
        model.screens.resolvedBoardCellGapDp = nil
        XCTAssertEqual(model.screens.boardLayoutRevision, rendered)

        // A same-Page update that moves Buttons invalidates the revision a gesture captured at render.
        model.screens.boardFieldItems = [BoardFieldItem(row: 0, column: 0, rowSpan: 1, columnSpan: 2, buttonId: "btn-1")]
        XCTAssertNotEqual(model.screens.boardLayoutRevision, rendered)

        let afterSpan = model.screens.boardLayoutRevision
        model.screens.resolvedBoardCellGapDp = 12
        XCTAssertNotEqual(model.screens.boardLayoutRevision, afterSpan)
    }

    @MainActor
    func testIosScreenButtonDebounceIsScopedByPageId() {
        let model = IosViewModel()
        model.settings.selectionDebounceMillis = 500
        model.screens.selectedBoardId = "page-a"

        XCTAssertTrue(model.settings.acceptActivation(targetId: model.screens.screenButtonDebounceKey(buttonId: "btn-1")))
        // Immediate repeat on the same Page is debounced.
        XCTAssertFalse(model.settings.acceptActivation(targetId: model.screens.screenButtonDebounceKey(buttonId: "btn-1")))

        // Navigating to another Page with the same Button ID allows legitimate activation immediately.
        model.screens.selectedBoardId = "page-b"
        XCTAssertTrue(model.settings.acceptActivation(targetId: model.screens.screenButtonDebounceKey(buttonId: "btn-1")))
    }

    @MainActor
    func testIosSamePageReloadPreservesReadinessAndFailedLoadSetsRetryState() async throws {
        let model = IosViewModel()
        let boardsFacade = IosDiBridge().boardsFacade()
        let createdSet = try await boardsFacade.createBoardSet(
            name: "Reload Test Screen",
            rows: 1,
            columns: 2,
            rootBoardName: "Home"
        )
        let pageId = createdSet.rootBoardId
        model.screens.selectedBoardId = pageId
        await model.screens.loadSelectedBoard()
        XCTAssertTrue(model.screens.boardCellsReady(for: pageId))
        XCTAssertNil(model.screens.boardCellsLoadFailedPageId)

        // Reloading the same Page (e.g. settings save, lock toggle, sync) must not clear
        // loadedBoardCellsPageId or unmount the grid.
        var observedLoadedIds: [String?] = []
        let cancellable = model.screens.$loadedBoardCellsPageId
            .dropFirst()
            .sink { observedLoadedIds.append($0) }
        defer { cancellable.cancel() }

        await model.screens.loadSelectedBoard()
        XCTAssertTrue(model.screens.boardCellsReady(for: pageId))
        XCTAssertFalse(observedLoadedIds.contains(nil), "Same-Page reload must not clear readiness")

        // A missing/failed Page load must mark boardCellsLoadFailedPageId so retry UI appears
        // without polluting the shared workspace status banner.
        let missingPageId = "missing-page-\(UUID().uuidString)"
        model.screens.selectedBoardId = missingPageId
        await model.screens.loadSelectedBoard()
        XCTAssertFalse(model.screens.boardCellsReady(for: missingPageId))
        XCTAssertEqual(model.screens.boardCellsLoadFailedPageId, missingPageId)
        XCTAssertNil(model.screens.boardStatusMessage)

        try? await boardsFacade.deleteBoardSet(id: createdSet.id)
    }

    func testAlternateActionArbitratorZeroLatencyAndSingleDispatch() {
        // Unconfigured Button keeps zero multi-tap delay.
        let unconfiguredPolicy = resolveIosButtonGesturePolicy(
            alternateActions: [],
            isEditMode: false,
            holdToSelectMillis: 0,
            selectOnTouchDown: false,
            touchExitActive: false,
            isVoiceOverRunning: false
        )
        XCTAssertFalse(unconfiguredPolicy.needsMultiTapDelay)
        XCTAssertFalse(unconfiguredPolicy.recognizesDirectHold)
        XCTAssertFalse(unconfiguredPolicy.recognizesSecondaryClick)
        XCTAssertTrue(unconfiguredPolicy.accessibilityActionTriggers.isEmpty())

        let arbitrator = ButtonGestureArbitrator(multiTapWindowMillis: 300)
        arbitrator.onPressDown(nowMillis: 0)
        let primaryDecision = arbitrator.onTapUp(policy: unconfiguredPolicy, nowMillis: 40)
        XCTAssertTrue((primaryDecision as? ButtonGestureDecisionDispatch)?.slot is ButtonActionSlotPrimary)

        // Configured DoubleTap + Hold + SecondaryClick dispatches exactly one action per gesture.
        let configured = [
            AlternateButtonActionInfo(trigger: "double_tap", vocalization: "More"),
            AlternateButtonActionInfo(trigger: "hold", linkedBoardId: "food"),
            AlternateButtonActionInfo(trigger: "secondary_click", actions: [":clear"]),
        ]
        let policy = resolveIosButtonGesturePolicy(
            alternateActions: configured,
            isEditMode: false,
            holdToSelectMillis: 0,
            selectOnTouchDown: false,
            touchExitActive: false,
            isVoiceOverRunning: false
        )
        XCTAssertTrue(policy.needsMultiTapDelay)
        XCTAssertTrue(policy.recognizesDirectHold)
        XCTAssertTrue(policy.recognizesSecondaryClick)
        XCTAssertEqual(policy.accessibilityActionTriggers.count, 3)

        // Double tap fires DoubleTap immediately once; stale timeout does nothing.
        arbitrator.onPressDown(nowMillis: 1_000)
        XCTAssertTrue(arbitrator.onTapUp(policy: policy, nowMillis: 1_030) is ButtonGestureDecisionWaitForMultiTap)
        arbitrator.onPressDown(nowMillis: 1_100)
        let doubleTap = arbitrator.onTapUp(policy: policy, nowMillis: 1_130) as? ButtonGestureDecisionDispatch
        XCTAssertEqual((doubleTap?.slot as? ButtonActionSlotAlternate)?.trigger, .doubletap)
        XCTAssertTrue(arbitrator.onMultiTapTimeout(policy: policy, nowMillis: 1_500) is ButtonGestureDecisionNone)

        // Hold cancels tap release so Primary never fires after Hold.
        arbitrator.onPressDown(nowMillis: 2_000)
        let hold = arbitrator.onHoldTriggered(policy: policy) as? ButtonGestureDecisionDispatch
        XCTAssertEqual((hold?.slot as? ButtonActionSlotAlternate)?.trigger, .hold)
        XCTAssertTrue(arbitrator.onTapUp(policy: policy, nowMillis: 2_600) is ButtonGestureDecisionNone)

        // VoiceOver, hold-to-select, touch-down, Touch Exit, and touch-only fallback preserve accessibility actions.
        let voiceOverPolicy = resolveIosButtonGesturePolicy(
            alternateActions: configured,
            isEditMode: false,
            holdToSelectMillis: 0,
            selectOnTouchDown: false,
            touchExitActive: false,
            isVoiceOverRunning: true,
            hasSecondaryPointerInput: false
        )
        XCTAssertFalse(voiceOverPolicy.needsMultiTapDelay)
        XCTAssertFalse(voiceOverPolicy.recognizesDirectHold)
        XCTAssertFalse(voiceOverPolicy.recognizesSecondaryClick)
        XCTAssertEqual(voiceOverPolicy.accessibilityActionTriggers.count, 3)

        let holdConflictPolicy = resolveIosButtonGesturePolicy(
            alternateActions: configured,
            isEditMode: false,
            holdToSelectMillis: 400,
            selectOnTouchDown: false,
            touchExitActive: false,
            isVoiceOverRunning: false
        )
        XCTAssertFalse(holdConflictPolicy.recognizesDirectHold)
        XCTAssertFalse(holdConflictPolicy.needsMultiTapDelay)
        XCTAssertTrue(holdConflictPolicy.recognizesSecondaryClick)
        XCTAssertEqual(holdConflictPolicy.accessibilityActionTriggers.count, 3)

        let editPolicy = resolveIosButtonGesturePolicy(
            alternateActions: configured,
            isEditMode: true,
            holdToSelectMillis: 0,
            selectOnTouchDown: false,
            touchExitActive: false,
            isVoiceOverRunning: false
        )
        XCTAssertTrue(editPolicy.directTriggers.isEmpty)
        XCTAssertTrue(editPolicy.accessibilityActionTriggers.isEmpty)
    }

    @MainActor
    func testIosBoardsFacadePersistsAndRemovesAlternateActionsWithoutChangingPrimary() async throws {
        let facade = IosDiBridge().boardsFacade()
        let createdSet = try await facade.createBoardSet(
            name: "Synthetic Alternate Actions",
            rows: 1,
            columns: 2,
            rootBoardName: "Home"
        )
        defer {
            Task { try? await facade.deleteBoardSet(id: createdSet.id) }
        }
        let targetPage = try await facade.createBoard(
            boardSetId: createdSet.id,
            name: "Food",
            rows: 1,
            columns: 1
        )
        _ = try await facade.upsertBoardCellButton(
            boardId: createdSet.rootBoardId,
            row: 0,
            col: 0,
            label: "Eat",
            vocalization: "eat",
            backgroundColor: nil,
            borderColor: nil,
            linkedBoardId: nil,
            imageUrl: nil,
            clearImage: false,
            actions: [],
            wordType: nil,
            applyAppearance: true,
            hidden: false,
            shape: "rounded",
            language: nil,
            mathMode: false,
            recordingPath: nil,
            clearRecording: false,
            applyAlternateActions: true,
            alternateActions: [
                Shared.IosAlternateButtonAction(
                    trigger: "double_tap",
                    label: "More",
                    vocalization: "More food",
                    linkedBoardId: nil,
                    actions: []
                ),
                Shared.IosAlternateButtonAction(
                    trigger: "hold",
                    label: nil,
                    vocalization: nil,
                    linkedBoardId: targetPage.id,
                    actions: []
                ),
            ]
        )

        let snapshot = try await facade.loadBoardSnapshot(boardId: createdSet.rootBoardId)
        let cell = try XCTUnwrap(snapshot?.cells.first)
        XCTAssertEqual(cell.label, "Eat")
        XCTAssertEqual(cell.vocalization, "eat")
        XCTAssertEqual(cell.alternateActions.count, 2)
        XCTAssertEqual(cell.alternateActions[0].trigger, "double_tap")
        XCTAssertEqual(cell.alternateActions[0].vocalization, "More food")
        XCTAssertEqual(cell.alternateActions[1].linkedBoardId, targetPage.id)

        // Removing alternate actions preserves primary Button fields.
        _ = try await facade.upsertBoardCellButton(
            boardId: createdSet.rootBoardId,
            row: 0,
            col: 0,
            label: "Eat",
            vocalization: "eat",
            backgroundColor: nil,
            borderColor: nil,
            linkedBoardId: nil,
            imageUrl: nil,
            clearImage: false,
            actions: [],
            wordType: nil,
            applyAppearance: true,
            hidden: false,
            shape: "rounded",
            language: nil,
            mathMode: false,
            recordingPath: nil,
            clearRecording: false,
            applyAlternateActions: true,
            alternateActions: []
        )
        let cleared = try await facade.listBoardCells(boardId: createdSet.rootBoardId)
        XCTAssertEqual(cleared.first?.label, "Eat")
        XCTAssertTrue(cleared.first?.alternateActions.isEmpty == true)
    }
}
