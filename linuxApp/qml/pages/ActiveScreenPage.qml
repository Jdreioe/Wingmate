import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../components"
import "../dialogs"

Kirigami.Page {
    id: activeScreenPage
    title: (activeScreenSummary && activeScreenSummary.boardSet && activeScreenSummary.boardSet.name)
           ? activeScreenSummary.boardSet.name : i18n("Screen")
    padding: 0
    Kirigami.Theme.colorSet: Kirigami.Theme.View
    // Sliding across Buttons must not swipe this page out of the window.
    Kirigami.ColumnView.preventStealing: true

    property string ownedScreenId: ""
    property var symbolSearchDialog
    property var wordFinderDialog
    property var editingAccessDialog
    property var appHost: null

    readonly property bool focusMode: appHost ? appHost.focusMode : false
    readonly property int navButtonHeight: Math.round(Kirigami.Units.gridUnit * 2.5)

    readonly property bool editMode: wingmate.editingScreen && ownedScreenId === wingmate.activeScreenId
    readonly property bool accessLocked: !!(wingmate.editingAccess && wingmate.editingAccess.enabled && !wingmate.editingAccess.unlocked)
    readonly property bool canDirectEdit: editMode && !accessLocked && !activeScreenLocked && !wingmate.changingScreenEdit
    enabled: !wingmate.changingScreenEdit
    onBackRequested: function(event) {
        if (appHost && appHost.deferScreenExit(function() { appHost.openScreensWorkspace() })) event.accepted = true
    }
    function flushScreenEdit() {
        gridEditor.cancelDrag()
        inspectorPanel.flushPendingEdits()
    }
    onEditModeChanged: {
        gridEditor.cancelDrag()
        inspectorVisible = editMode
        if (!editMode) clearSelection()
    }
    property bool inspectorVisible: false
    property int selectedRow: -1
    property int selectedCol: -1
    property string selectedButtonId: ""
    property int focusedFieldIndex: 0
    property string scanGroupKey: ""
    property string scanItemKey: ""
    property bool scanInGroup: false
    property int scanGroupLoops: 0
    property string selectionBoardId: ""
    property var pendingSelectCell: null
    property string highlightedButtonId: ""

    readonly property bool hasOpenDialog: messageBarActionsDialog.opened || addPageDialog.opened
                                          || renamePageDialog.opened
                                          || deletePageConfirm.opened
                                          || boardSettingsDialog.opened
    readonly property bool scanningEnabled: !!(wingmate.settings && wingmate.settings.scanningEnabled)
    readonly property string scanSelectKey: wingmate.normalizedScanSelectKey
    readonly property int scanIntervalMs: Math.max(400, Math.round(((wingmate.settings && wingmate.settings.scanAutoAdvanceSeconds) ? wingmate.settings.scanAutoAdvanceSeconds : 1.2) * 1000))
    readonly property var navigableFieldIndices: {
        let out = []
        for (let i = 0; i < snapFields.length; i++) {
            const f = snapFields[i]
            const c = findCellAt(f.row, f.column)
            if (editMode || (c && !c.hidden)) {
                out.push(i)
            }
        }
        return out
    }
    // 2-level Row/Group -> Item scan model built in C++ (includes wingmate.predictions.words & stable keys!)
    readonly property var scanGroups: {
        const _s = wingmate.session
        const _p = wingmate.predictions
        const _u = wingmate.canUndoClear
        const _st = wingmate.boardStack
        const _stay = [wingmate.canStayOnCurrentPage, wingmate.stayOnCurrentPage]
        return wingmate.buildScreenScanGroups(snapFields, snapCells, snapSettings, screenPages.length)
    }
    readonly property var activeScanGroup: {
        if (!scanningActive || scanGroups.length === 0) return null
        for (let i = 0; i < scanGroups.length; i++) {
            if (scanGroups[i].key === scanGroupKey) return scanGroups[i]
        }
        return scanGroups[0]
    }
    readonly property var activeScanItem: {
        if (!scanningActive || !scanInGroup || !activeScanGroup) return null
        const items = activeScanGroup.items || []
        for (let i = 0; i < items.length; i++) {
            if (items[i].key === scanItemKey) return items[i]
        }
        return items.length > 0 ? items[0] : null
    }
    readonly property bool isBarGroupScanned: !!(scanningActive && !scanInGroup && activeScanGroup && activeScanGroup.key === "bar")
    readonly property bool isNavGroupScanned: !!(scanningActive && !scanInGroup && activeScanGroup && activeScanGroup.key === "nav")
    readonly property int scannedRowGroupIndex: (scanningActive && !scanInGroup && activeScanGroup && activeScanGroup.rowIndex !== undefined) ? activeScanGroup.rowIndex : -1
    readonly property var messageBarActions: screenMessageBar.shownActions
    readonly property string currentScannedBarAction: (activeScanItem && activeScanItem.kind === "bar") ? activeScanItem.action : ""
    readonly property string currentScannedNavAction: (activeScanItem && activeScanItem.kind === "nav") ? activeScanItem.action : ""
    readonly property int currentScannedFieldIndex: (activeScanItem && activeScanItem.kind === "field") ? activeScanItem.fieldIndex : -1
    // Rest mode stops scanning; resuming restarts it from the top.
    readonly property bool scanningActive: scanningEnabled
                                           && !wingmate.accessPaused
                                           && activeScreenPage.isCurrentPage
                                           && !activeScreenPage.editMode
                                           && !activeScreenPage.hasOpenDialog
                                           && !(appHost && appHost.anyOverlayOpen)
                                           && scanGroups.length > 0

    function announceCurrentScan() {
        const lbl = scanInGroup
                    ? (activeScanItem ? activeScanItem.label : "")
                    : (activeScanGroup ? activeScanGroup.label : "")
        if (lbl && lbl.length > 0) {
            activeScreenPage.Accessible.announce(lbl, Accessible.Polite)
            wingmate.announceScanCue(lbl)
        }
    }

    function resetScanToTop() {
        scanInGroup = false
        scanGroupLoops = 0
        scanGroupKey = scanGroups.length > 0 ? scanGroups[0].key : ""
        scanItemKey = ""
        if (scanningActive) announceCurrentScan()
    }

    function advanceScan() {
        if (scanGroups.length === 0) return
        if (!scanInGroup) {
            let gIdx = 0
            for (let i = 0; i < scanGroups.length; i++) {
                if (scanGroups[i].key === scanGroupKey) { gIdx = i; break }
            }
            scanGroupKey = scanGroups[(gIdx + 1) % scanGroups.length].key
            announceCurrentScan()
        } else {
            const grp = activeScanGroup
            const items = grp ? (grp.items || []) : []
            if (items.length === 0) {
                resetScanToTop()
                return
            }
            let iIdx = 0
            for (let i = 0; i < items.length; i++) {
                if (items[i].key === scanItemKey) { iIdx = i; break }
            }
            const nextIdx = (iIdx + 1) % items.length
            if (nextIdx === 0) {
                scanGroupLoops += 1
                if (scanGroupLoops >= 2) {
                    scanInGroup = false
                    scanGroupLoops = 0
                    scanItemKey = ""
                    announceCurrentScan()
                    return
                }
            }
            scanItemKey = items[nextIdx].key
            announceCurrentScan()
        }
    }

    function activateCurrentScanTarget() {
        if (!scanInGroup) {
            const grp = activeScanGroup
            if (!grp) return
            const items = grp.items || []
            if (items.length === 0) return
            if (items.length === 1) {
                triggerScanItem(items[0])
                resetScanToTop()
                return
            }
            scanInGroup = true
            scanGroupLoops = 0
            scanItemKey = items[0].key
            screenScanTimer.restart()
            announceCurrentScan()
            return
        }
        const item = activeScanItem
        if (item) triggerScanItem(item)
        resetScanToTop()
    }

    function triggerScanItem(t) {
        if (t.kind === "bar") {
            screenMessageBar.triggerScannedAction(t.action)
        } else if (t.kind === "nav") {
            if (t.action === "allScreens" && appHost) {
                appHost.openScreensWorkspace()
            } else if (t.action === "homePage") {
                wingmate.navigateHomeBoard()
            } else if (t.action === "prevPage") {
                wingmate.navigateBackBoard()
            } else if (t.action === "stayHere") {
                wingmate.toggleStayOnCurrentPage()
            }
        } else if (t.kind === "field") {
            const f = snapFields[t.fieldIndex]
            const c = f ? findCellAt(f.row, f.column) : null
            if (c && !c.hidden && wingmate.acceptSelection(buttonSelectionKey(c))) {
                highlightedButtonId = ""
                activateCell(c)
            }
        }
    }

    // Shared repeat-suppression key, so switch, pointer and dwell selections of one Button match.
    function buttonSelectionKey(cell) {
        return "button:" + wingmate.activeBoardId + ":" + (cell.buttonId || (cell.row + "," + cell.col))
    }

    Timer {
        id: screenScanTimer
        interval: activeScreenPage.scanIntervalMs
        repeat: true
        running: activeScreenPage.scanningActive
        onTriggered: activeScreenPage.advanceScan()
    }

    onScanGroupsChanged: {
        // Stable key reconciliation: never jump to a neighbor when playback inserts/removes bar items!
        if (scanGroups.length === 0) {
            scanGroupKey = ""
            scanItemKey = ""
            scanInGroup = false
            return
        }
        let foundGroup = null
        for (let i = 0; i < scanGroups.length; i++) {
            if (scanGroups[i].key === scanGroupKey) { foundGroup = scanGroups[i]; break }
        }
        if (!foundGroup) {
            scanGroupKey = scanGroups[0].key
            scanInGroup = false
            scanItemKey = ""
            return
        }
        if (scanInGroup) {
            const items = foundGroup.items || []
            let foundItem = false
            for (let i = 0; i < items.length; i++) {
                if (items[i].key === scanItemKey) { foundItem = true; break }
            }
            if (!foundItem) {
                if (items.length > 0) scanItemKey = items[0].key
                else { scanInGroup = false; scanItemKey = "" }
            }
        }
    }

    onNavigableFieldIndicesChanged: {
        if (navigableFieldIndices.indexOf(focusedFieldIndex) < 0) {
            focusedFieldIndex = navigableFieldIndices.length > 0 ? navigableFieldIndices[0] : -1
        }
    }

    onScanningActiveChanged: {
        if (scanningActive) {
            resetScanToTop()
            screenMessageBar.blurComposer()
            gridHost.forceActiveFocus()
        }
    }

    Shortcut {
        sequence: activeScreenPage.scanSelectKey
        enabled: activeScreenPage.scanningActive
        onActivated: activeScreenPage.activateCurrentScanTarget()
    }

    Shortcut {
        sequence: "F9"
        enabled: activeScreenPage.scanningActive
        onActivated: {
            screenScanTimer.restart()
            activeScreenPage.advanceScan()
        }
    }

    Shortcut {
        sequence: "Escape"
        enabled: activeScreenPage.scanningActive && activeScreenPage.scanInGroup
        onActivated: {
            activeScreenPage.scanInGroup = false
            activeScreenPage.scanGroupLoops = 0
            activeScreenPage.scanItemKey = ""
            activeScreenPage.announceCurrentScan()
        }
    }

    readonly property var activeScreenSummary: {
        for (let i = 0; i < wingmate.screens.length; i++) {
            const s = wingmate.screens[i]
            if (s.boardSet && s.boardSet.id === wingmate.activeScreenId) return s
        }
        return null
    }
    readonly property var screenPages: (activeScreenSummary && activeScreenSummary.pages) ? activeScreenSummary.pages : []
    readonly property string activePageName: {
        for (let i = 0; i < screenPages.length; i++) {
            if (screenPages[i].id === wingmate.activeBoardId) return screenPages[i].name
        }
        return ""
    }
    readonly property bool activeScreenLocked: !!(activeScreenSummary && activeScreenSummary.boardSet && activeScreenSummary.boardSet.isLocked)
    readonly property var snap: wingmate.activeBoardSnapshot || {}
    readonly property var snapSettings: snap.settings || {}
    // Pointer, keyboard and switch input share the same live labels and availability.
    readonly property var snapCells: {
        const cells = snap.cells || []
        if (editMode) return cells
        const words = wingmate.predictions.words || []
        return cells.map(function(cell) {
            if (!(cell.predictionIndex >= 0)) return cell
            const word = words[cell.predictionIndex] || ""
            return Object.assign({}, cell, {label: word, vocalization: word, hidden: cell.hidden || !word.trim()})
        })
    }

    function activateCell(cell) {
        wingmate.activateScreenButton(cell, screenMessageBar.selectionStart, screenMessageBar.selectionEnd)
    }

    readonly property var snapFields: snap.fieldItems || []
    readonly property int gridRows: Math.max(1, snap.rows || 4)
    readonly property int gridCols: Math.max(1, snap.columns || 4)
    readonly property var snapBackground: snap.background || {}
    readonly property bool hasButtons: snapCells.length > 0
    readonly property bool hasVisibleButtons: {
        for (let i = 0; i < snapCells.length; i++) {
            if (!snapCells[i].hidden) return true
        }
        return false
    }

    Component.onDestruction: {
        wingmate.closeActiveScreen(ownedScreenId)
    }

    function triggerFind() {
        if (wordFinderDialog && wingmate.activeScreenId.length > 0) {
            wordFinderDialog.openForScreen(wingmate.activeScreenId)
        }
    }

    function clearSelection() {
        selectedRow = -1
        selectedCol = -1
        selectedButtonId = ""
        selectionBoardId = ""
        pendingSelectCell = null
    }

    function syncPageSelector() {
        const pages = screenPages || []
        for (let i = 0; i < pages.length; i++) {
            if (pages[i].id === wingmate.activeBoardId) {
                pageSelector.currentIndex = i
                return
            }
        }
        pageSelector.currentIndex = 0
    }

    function findCellAt(r, c) {
        for (let i = 0; i < snapCells.length; i++) {
            if (snapCells[i].row === r && snapCells[i].col === c) return snapCells[i]
        }
        return null
    }

    function findFieldAt(r, c) {
        for (let i = 0; i < snapFields.length; i++) {
            if (snapFields[i].row === r && snapFields[i].column === c) return snapFields[i]
        }
        return null
    }

    function selectCellForEdit(r, c) {
        inspectorPanel.flushPendingEdits()
        const boardId = wingmate.activeBoardId
        const cell = findCellAt(r, c)
        inspectorPanel.loadingCell = true
        selectedRow = r
        selectedCol = c
        selectedButtonId = cell && cell.buttonId ? cell.buttonId : ""
        selectionBoardId = boardId
        inspectorPanel.loadCell(boardId, r, c, cell, findFieldAt(r, c))
        inspectorVisible = true
    }

    function selectButtonById(buttonId) {
        if (!buttonId || buttonId.length === 0) return false
        for (let i = 0; i < snapCells.length; i++) {
            if (snapCells[i].buttonId === buttonId) {
                const c = snapCells[i]
                selectedRow = c.row
                selectedCol = c.col
                selectedButtonId = buttonId
                selectionBoardId = wingmate.activeBoardId
                inspectorPanel.loadingCell = true
                inspectorPanel.loadCell(wingmate.activeBoardId, c.row, c.col, c, findFieldAt(c.row, c.col))
                return true
            }
        }
        return false
    }

    function canEditNow(onUnlocked) {
        if (activeScreenLocked) return false
        if (wingmate.editingAccess && wingmate.editingAccess.enabled && !wingmate.editingAccess.unlocked) {
            editingAccessDialog.openWithCallback(onUnlocked || null)
            return false
        }
        if (onUnlocked) onUnlocked()
        return true
    }

    function openBoardSettings(forPage) {
        inspectorPanel.flushPendingEdits()
        canEditNow(function() {
            boardSettingsDialog.openFor(wingmate.activeScreenId, wingmate.activeBoardId, forPage)
        })
    }

    function openButtonVisibility(scope) {
        inspectorPanel.flushPendingEdits()
        canEditNow(function() {
            buttonVisibilityDialog.openFor(wingmate.activeScreenId, wingmate.activeBoardId, scope, activeScreenPage.title, activePageName)
        })
    }

    ButtonVisibilityDialog {
        id: buttonVisibilityDialog
        editingAccessDialog: activeScreenPage.editingAccessDialog
        screenLocked: activeScreenPage.activeScreenLocked
        onChangeApplied: function(message) {
            if (activeScreenPage.appHost) activeScreenPage.appHost.announceAndNotify(message)
        }
    }

    BoardSettingsDialog {
        id: boardSettingsDialog
        editingAccessDialog: activeScreenPage.editingAccessDialog
        pageAspect: pageArea.height > 0 ? pageArea.width / pageArea.height : 4 / 3
        pageRows: activeScreenPage.gridRows
        pageColumns: activeScreenPage.gridCols
    }

    Timer {
        id: wordFinderClearTimer
        interval: 6000
        repeat: false
        onTriggered: activeScreenPage.highlightedButtonId = ""
    }

    Connections {
        target: activeScreenPage.wordFinderDialog
        function onMatchSelected(targetBoardId, buttonId) {
            activeScreenPage.highlightedButtonId = buttonId
            wordFinderClearTimer.restart()
            wingmate.navigateToBoard(targetBoardId, true)
        }
    }

    Connections {
        target: wingmate
        function onActiveBoardChanged() {
            screenPointer.cancelGesture()
            gridEditor.cancelDrag()
            activeScreenPage.syncPageSelector()
            activeScreenPage.resetScanToTop()
            if (activeScreenPage.navigableFieldIndices.indexOf(activeScreenPage.focusedFieldIndex) < 0) {
                activeScreenPage.focusedFieldIndex = activeScreenPage.navigableFieldIndices.length > 0
                                                     ? activeScreenPage.navigableFieldIndices[0] : -1
            }
            // Clear stale inspector selection whenever navigating to a different Page
            if (activeScreenPage.selectionBoardId.length > 0 && activeScreenPage.selectionBoardId !== wingmate.activeBoardId) {
                activeScreenPage.pendingSelectCell = null
                activeScreenPage.clearSelection()
                return
            }
            // Preserve selection by Button identity across moves, swaps, resizes, and undos
            if (activeScreenPage.selectedButtonId.length > 0) {
                activeScreenPage.pendingSelectCell = null
                if (activeScreenPage.selectButtonById(activeScreenPage.selectedButtonId)) {
                    return
                }
                activeScreenPage.clearSelection()
                return
            }
            // Apply deferred moveCell selection only when the reply matches the same Page
            if (activeScreenPage.pendingSelectCell) {
                const target = activeScreenPage.pendingSelectCell
                activeScreenPage.pendingSelectCell = null
                if (!target.boardId || target.boardId === wingmate.activeBoardId) {
                    activeScreenPage.selectCellForEdit(target.row, target.col)
                    return
                }
            }
            // If a new Button was created in a selected empty cell, bind its Button identity
            if (activeScreenPage.editMode && activeScreenPage.selectedRow >= 0 && activeScreenPage.selectedCol >= 0) {
                const created = activeScreenPage.findCellAt(activeScreenPage.selectedRow, activeScreenPage.selectedCol)
                if (created && created.buttonId) {
                    activeScreenPage.selectButtonById(created.buttonId)
                }
            }
        }
        function onEditingAccessChanged() {
            if (wingmate.editingAccess && wingmate.editingAccess.enabled && !wingmate.editingAccess.unlocked) {
                gridEditor.cancelDrag()
                activeScreenPage.inspectorVisible = false
                activeScreenPage.clearSelection()
            }
        }
    }

    // Focused KDE toolbar (Word Finder, Edit, Call Mic active indicator, App Menu + Edit overflow)
    actions: [
        Kirigami.Action {
            text: i18n("Word Finder")
            icon.name: "edit-find-symbolic"
            tooltip: i18n("Find any word or button in this Screen (Ctrl+F)")
            displayHint: Kirigami.DisplayHint.KeepVisible
            onTriggered: activeScreenPage.triggerFind()
        },
        Kirigami.Action {
            text: activeScreenPage.editMode ? i18n("Done Editing") : i18n("Edit")
            icon.name: activeScreenPage.editMode ? "dialog-ok-apply" : "document-edit-symbolic"
            visible: !activeScreenPage.focusMode
            enabled: activeScreenPage.editMode || !activeScreenPage.activeScreenLocked
            tooltip: activeScreenPage.activeScreenLocked
                     ? i18n("This Screen is locked. Unlock it from the Screens library to edit.")
                     : i18n("Edit buttons and pages in this Screen")
            displayHint: Kirigami.DisplayHint.KeepVisible
            onTriggered: {
                if (activeScreenPage.editMode) {
                    if (activeScreenPage.appHost) activeScreenPage.appHost.deferScreenExit(function() {})
                    else {
                        activeScreenPage.flushScreenEdit()
                        wingmate.finishScreenEdit("check")
                    }
                } else {
                    activeScreenPage.canEditNow(function() { wingmate.beginScreenEdit() })
                }
            }
        },
        Kirigami.Action {
            text: i18n("Unlock editing")
            icon.name: "object-unlocked"
            visible: activeScreenPage.editMode && activeScreenPage.accessLocked
            displayHint: Kirigami.DisplayHint.KeepVisible
            onTriggered: activeScreenPage.canEditNow(function() { activeScreenPage.inspectorVisible = true })
        },
        Kirigami.Action {
            objectName: "undoScreenEditAction"
            text: i18n("Undo Screen edit")
            icon.name: "edit-undo"
            visible: activeScreenPage.editMode
            enabled: wingmate.canUndoScreenEdit && !wingmate.changingScreenEdit && !activeScreenPage.accessLocked && !activeScreenPage.activeScreenLocked
            displayHint: Kirigami.DisplayHint.KeepVisible
            onTriggered: {
                activeScreenPage.flushScreenEdit()
                wingmate.undoScreenEdit()
            }
        },
        Kirigami.Action {
            text: i18n("Call Mic Active")
            icon.name: "audio-input-microphone-symbolic"
            visible: wingmate.callAudioEnabled
            displayHint: Kirigami.DisplayHint.KeepVisible
            onTriggered: if (activeScreenPage.appHost) activeScreenPage.appHost.openCallMicMenu(null)
        },
        RestAction {},
        Kirigami.Action {
            text: i18n("Menu")
            icon.name: "application-menu-symbolic"
            displayHint: Kirigami.DisplayHint.IconOnly | Kirigami.DisplayHint.KeepVisible
            onTriggered: if (activeScreenPage.appHost) activeScreenPage.appHost.openAppMenu(null)
        },
        Kirigami.Action {
            text: i18n("Add Page…")
            icon.name: "list-add-symbolic"
            visible: activeScreenPage.editMode && !activeScreenPage.accessLocked
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: {
                newPageName.text = ""
                addPageDialog.open()
            }
        },
        Kirigami.Action {
            text: i18n("Rename Page…")
            icon.name: "edit-rename"
            visible: activeScreenPage.editMode && !activeScreenPage.accessLocked
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: {
                renamePageField.text = activeScreenPage.activePageName
                renamePageDialog.open()
            }
        },
        Kirigami.Action {
            text: i18n("Page Settings…")
            icon.name: "document-properties-symbolic"
            tooltip: i18n("Change settings for this Page only")
            visible: activeScreenPage.editMode && !activeScreenPage.accessLocked
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: activeScreenPage.openBoardSettings(true)
        },
        Kirigami.Action {
            text: i18n("Screen Settings…")
            icon.name: "configure-symbolic"
            tooltip: i18n("Change the defaults for every Page in this Screen")
            visible: activeScreenPage.editMode && !activeScreenPage.accessLocked
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: activeScreenPage.openBoardSettings(false)
        },
        Kirigami.Action {
            text: i18n("Hide or Show All on This Page…")
            icon.name: "view-hidden-symbolic"
            tooltip: i18n("Hide or show every Button on this Page only")
            visible: activeScreenPage.editMode && !activeScreenPage.accessLocked
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: activeScreenPage.openButtonVisibility("page")
        },
        Kirigami.Action {
            text: i18n("Hide or Show All on This Screen…")
            icon.name: "view-hidden-symbolic"
            tooltip: i18n("Hide or show every Button on every Page of this Screen")
            visible: activeScreenPage.editMode && !activeScreenPage.accessLocked
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: activeScreenPage.openButtonVisibility("screen")
        },
        Kirigami.Action {
            text: i18n("Set as Starting Page")
            icon.name: "go-home-symbolic"
            visible: activeScreenPage.editMode && !activeScreenPage.accessLocked
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: wingmate.setStartPage(wingmate.activeScreenId, wingmate.activeBoardId)
        },
        Kirigami.Action {
            text: i18n("Delete Page…")
            icon.name: "edit-delete-symbolic"
            visible: activeScreenPage.editMode && !activeScreenPage.accessLocked && activeScreenPage.screenPages.length > 1
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: deletePageConfirm.open()
        },
        Kirigami.Action {
            text: i18n("Message Bar Controls…")
            icon.name: "configure-toolbars-symbolic"
            tooltip: i18n("Choose and order the controls beside the Message on this Screen")
            visible: activeScreenPage.editMode && !activeScreenPage.accessLocked
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: {
                inspectorPanel.flushPendingEdits()
                activeScreenPage.canEditNow(function() {
                    messageBarActionsDialog.openFor(wingmate.activeScreenId, wingmate.activeBoardId)
                })
            }
        },
        Kirigami.Action {
            text: activeScreenPage.inspectorVisible ? i18n("Hide Inspector") : i18n("Show Inspector")
            icon.name: "view-right-new-symbolic"
            visible: activeScreenPage.editMode && !activeScreenPage.accessLocked
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: activeScreenPage.inspectorVisible = !activeScreenPage.inspectorVisible
        }
    ]

    FormDialog {
        id: addPageDialog
        title: i18n("Add Page to Screen")
        standardButtons: Controls.Dialog.Ok | Controls.Dialog.Cancel
        onOpened: newPageName.forceActiveFocus()
        onAccepted: {
            wingmate.addPage(wingmate.activeScreenId, newPageName.text.trim() || i18n("New Page"), newPageRows.value, newPageCols.value)
            newPageName.text = ""
        }
        FormCard.FormTextFieldDelegate {
            id: newPageName
            label: i18n("Page name")
            placeholderText: i18n("e.g. Food & Drink")
            onAccepted: addPageDialog.accept()
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormSpinBoxDelegate {
            id: newPageRows
            label: i18n("Grid rows")
            from: 1; to: 12; value: activeScreenPage.gridRows
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormSpinBoxDelegate {
            id: newPageCols
            label: i18n("Grid columns")
            from: 1; to: 12; value: activeScreenPage.gridCols
        }
    }

    FormDialog {
        id: renamePageDialog
        title: i18n("Rename Page")
        standardButtons: Controls.Dialog.Ok | Controls.Dialog.Cancel
        onOpened: {
            const okBtn = standardButton(Controls.Dialog.Ok)
            if (okBtn) okBtn.enabled = Qt.binding(() => renamePageField.text.trim().length > 0)
            renamePageField.forceActiveFocus()
        }
        onAccepted: {
            const name = renamePageField.text.trim()
            if (name.length > 0) {
                wingmate.renamePage(wingmate.activeScreenId, wingmate.activeBoardId, name)
            }
        }
        FormCard.FormTextFieldDelegate {
            id: renamePageField
            label: i18n("Page name")
            onAccepted: if (text.trim().length > 0) renamePageDialog.accept()
        }
    }

    Kirigami.PromptDialog {
        id: deletePageConfirm
        title: i18n("Delete Page?")
        subtitle: i18n("Remove page \"%1\" from this Screen?", activeScreenPage.activePageName)
        standardButtons: Kirigami.Dialog.NoButton
        RowLayout {
            Layout.fillWidth: true
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: delPageCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                onClicked: deletePageConfirm.close()
                DwellArea { target: delPageCancelBtn }
            }
            Controls.Button {
                id: delPageConfirmBtn
                text: i18n("Delete Page")
                icon.name: "edit-delete-symbolic"
                onClicked: {
                    wingmate.deletePage(wingmate.activeScreenId, wingmate.activeBoardId)
                    deletePageConfirm.close()
                }
                DwellArea { target: delPageConfirmBtn }
            }
        }
    }

    MessageBarActionsDialog {
        id: messageBarActionsDialog
        editingAccessDialog: activeScreenPage.editingAccessDialog
    }

    // Message Bar + Large, Dwell-enabled in-Screen Page Navigation strip
    header: ColumnLayout {
        spacing: 0

        MessageBar {
            id: screenMessageBar
            objectName: "screenMessageBar"
            Layout.fillWidth: true
            visible: activeScreenPage.snapSettings.showMessageBar !== false
            editable: activeScreenPage.snapSettings.messageBarEditable !== false
            actions: wingmate.screenMessageBarActions(activeScreenPage.snapSettings)
            scannedAction: activeScreenPage.currentScannedBarAction
            groupScanned: activeScreenPage.isBarGroupScanned
            showPredictions: true
        }

        Rectangle {
            Layout.fillWidth: true
            visible: true
            Kirigami.Theme.colorSet: Kirigami.Theme.Window
            Kirigami.Theme.inherit: false
            color: Kirigami.Theme.backgroundColor
            border.color: activeScreenPage.isNavGroupScanned ? Kirigami.Theme.highlightColor : "transparent"
            border.width: activeScreenPage.isNavGroupScanned ? 4 : 0
            implicitHeight: pageNavRow.implicitHeight + Kirigami.Units.smallSpacing * 2

            RowLayout {
                id: pageNavRow
                anchors.fill: parent
                anchors.leftMargin: Kirigami.Units.largeSpacing
                anchors.rightMargin: Kirigami.Units.largeSpacing
                spacing: Kirigami.Units.smallSpacing

                Controls.Button {
                    id: allScreensBtn
                    Layout.preferredHeight: activeScreenPage.navButtonHeight
                    icon.name: "view-grid-symbolic"
                    text: i18n("All Screens")
                    onClicked: {
                        inspectorPanel.flushPendingEdits()
                        if (activeScreenPage.appHost) activeScreenPage.appHost.openScreensWorkspace()
                    }
                    DwellArea { target: allScreensBtn }
                    Rectangle {
                        anchors.fill: parent
                        anchors.margins: -2
                        radius: Kirigami.Units.cornerRadius + 2
                        color: "transparent"
                        border.color: Kirigami.Theme.focusColor
                        border.width: 4
                        visible: activeScreenPage.currentScannedNavAction === "allScreens"
                    }
                }

                Controls.Button {
                    id: homePageBtn
                    visible: activeScreenPage.screenPages.length > 1 || activeScreenPage.editMode
                    Layout.preferredHeight: activeScreenPage.navButtonHeight
                    icon.name: "go-home-symbolic"
                    text: i18n("Starting Page")
                    onClicked: wingmate.navigateHomeBoard()
                    DwellArea { target: homePageBtn }
                    Rectangle {
                        anchors.fill: parent
                        anchors.margins: -2
                        radius: Kirigami.Units.cornerRadius + 2
                        color: "transparent"
                        border.color: Kirigami.Theme.focusColor
                        border.width: 4
                        visible: activeScreenPage.currentScannedNavAction === "homePage"
                    }
                }

                Controls.Button {
                    id: prevPageBtn
                    visible: activeScreenPage.screenPages.length > 1 || activeScreenPage.editMode
                    Layout.preferredHeight: activeScreenPage.navButtonHeight
                    icon.name: "go-previous-symbolic"
                    text: i18n("Previous Page")
                    enabled: wingmate.boardStack.length > 0
                    onClicked: wingmate.navigateBackBoard()
                    DwellArea { target: prevPageBtn }
                    Rectangle {
                        anchors.fill: parent
                        anchors.margins: -2
                        radius: Kirigami.Units.cornerRadius + 2
                        color: "transparent"
                        border.color: Kirigami.Theme.focusColor
                        border.width: 4
                        visible: activeScreenPage.currentScannedNavAction === "prevPage"
                    }
                }

                // Temporary Stay Here for this visit: suppresses only the automatic return after a
                // selection. Shown only when a selection would otherwise leave this Page.
                Controls.Button {
                    id: stayHereBtn
                    visible: wingmate.canStayOnCurrentPage && !activeScreenPage.editMode
                    Layout.preferredHeight: activeScreenPage.navButtonHeight
                    // Not checkable: the controller owns the state, so a click never desyncs it.
                    checked: wingmate.stayOnCurrentPage
                    highlighted: checked
                    icon.name: checked ? "window-pin" : "window-unpin"
                    text: checked ? i18n("Staying Here") : i18n("Stay Here")
                    Accessible.role: Accessible.CheckBox
                    Accessible.name: i18n("Stay Here")
                    Accessible.checkable: true
                    Accessible.checked: checked
                    Accessible.description: checked
                                            ? i18n("On: selections keep this Page until you leave it")
                                            : i18n("Off: selections return as usual")
                    onClicked: wingmate.toggleStayOnCurrentPage()
                    DwellArea { target: stayHereBtn }
                    Rectangle {
                        anchors.fill: parent
                        anchors.margins: -2
                        radius: Kirigami.Units.cornerRadius + 2
                        color: "transparent"
                        border.color: Kirigami.Theme.focusColor
                        border.width: 4
                        visible: activeScreenPage.currentScannedNavAction === "stayHere"
                    }
                }

                Controls.Label {
                    visible: !activeScreenPage.editMode && activeScreenPage.activePageName.length > 0
                    text: activeScreenPage.activePageName
                    font.bold: true
                    opacity: 0.78
                    elide: Text.ElideRight
                    Layout.fillWidth: true
                }

                Controls.ComboBox {
                    id: pageSelector
                    visible: activeScreenPage.editMode
                    Layout.minimumWidth: Kirigami.Units.gridUnit * 9
                    Layout.maximumWidth: Kirigami.Units.gridUnit * 16
                    model: activeScreenPage.screenPages
                    textRole: "name"
                    Component.onCompleted: activeScreenPage.syncPageSelector()
                    onActivated: function(idx) {
                        if (model && model[idx]) wingmate.navigateToBoard(model[idx].id, true)
                    }
                }

                Item {
                    visible: activeScreenPage.editMode
                    Layout.fillWidth: true
                }

                Controls.Button {
                    id: focusWordFinderBtn
                    visible: activeScreenPage.focusMode
                    Layout.preferredHeight: activeScreenPage.navButtonHeight
                    icon.name: "edit-find-symbolic"
                    text: i18n("Word Finder")
                    onClicked: activeScreenPage.triggerFind()
                    DwellArea { target: focusWordFinderBtn }
                }

                Controls.ToolButton {
                    id: screenPartnerDwellBtn
                    visible: !!(wingmate.settings && wingmate.settings.dwellToSelectMillis > 0)
                    Layout.preferredHeight: activeScreenPage.navButtonHeight
                    icon.name: "view-presentation-symbolic"
                    text: i18n("Partner Display")
                    display: Controls.AbstractButton.IconOnly
                    checked: !!(activeScreenPage.appHost && activeScreenPage.appHost.partnerWindowOpen)
                    onClicked: if (activeScreenPage.appHost) activeScreenPage.appHost.partnerWindowOpen = !activeScreenPage.appHost.partnerWindowOpen
                    DwellArea { target: screenPartnerDwellBtn }
                }

                Controls.ToolButton {
                    id: screenCallMicDwellBtn
                    visible: wingmate.callAudioAvailable && !!(wingmate.settings && wingmate.settings.dwellToSelectMillis > 0)
                    Layout.preferredHeight: activeScreenPage.navButtonHeight
                    icon.name: "audio-input-microphone-symbolic"
                    text: wingmate.callAudioEnabled ? i18n("Disable Call Virtual Mic") : i18n("Enable Call Virtual Mic")
                    display: Controls.AbstractButton.IconOnly
                    enabled: !wingmate.callAudioBusy
                    checked: wingmate.callAudioEnabled
                    onClicked: wingmate.setCallAudioEnabled(!wingmate.callAudioEnabled)
                    DwellArea { target: screenCallMicDwellBtn }
                }
            }
        }

        Kirigami.InlineMessage {
            Layout.fillWidth: true
            position: Kirigami.InlineMessage.Position.Header
            visible: activeScreenPage.scanningActive
            type: Kirigami.MessageType.Information
            text: i18n("Switch scanning active — press %1 to select the highlighted item.", activeScreenPage.scanSelectKey)
        }

        Kirigami.Separator {
            Layout.fillWidth: true
            visible: true
        }
    }

    // In-page Split Layout (becomes narrower automatically on tiled/compact widths)
    RowLayout {
        anchors.fill: parent
        spacing: 0

        Item {
            id: pageArea
            Layout.fillWidth: true
            Layout.fillHeight: true

            PageBackgroundView {
                id: pageBackground
                objectName: "activePageBackground"
                anchors.fill: parent
                background: activeScreenPage.snapBackground
                visible: !isEmpty
            }

            Flickable {
                id: gridFlickable
                objectName: "screenGridFlickable"
                anchors.fill: parent
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                interactive: !gridEditor.dragActive && !screenPointer.tracking && !screenPointer.pressed && contentHeight > height + 1
                contentWidth: width
                // Only scroll tall grids so keyguard spacing can still compress gaps in small windows.
                contentHeight: Math.max(height, activeScreenPage.gridRows * 52)
                Controls.ScrollBar.vertical: Controls.ScrollBar {
                    policy: gridFlickable.contentHeight > gridFlickable.height + 1 ? Controls.ScrollBar.AsNeeded : Controls.ScrollBar.AlwaysOff
                }

            // FocusScope: single Tab stop + real active focus on the current button so Orca announces
            // every Screen button and arrow navigation skips hidden, empty, and span-covered cells.
            FocusScope {
                id: gridHost
                objectName: "screenGrid"
                width: gridFlickable.width
                height: gridFlickable.contentHeight
                visible: activeScreenPage.editMode || activeScreenPage.hasVisibleButtons
                activeFocusOnTab: true
                focus: true

                // Keyguard geometry from the shared rules. Tiles cover exactly their cells and the gaps
                // between spanned cells, so drawing, focus outlines and hit testing line up with the
                // keyguard's openings and a press in a gap selects nothing.
                readonly property var layout: wingmate.screenGridLayout(width, height,
                                                                         activeScreenPage.gridCols, activeScreenPage.gridRows,
                                                                         activeScreenPage.snapSettings.cellGapDp,
                                                                         activeScreenPage.snapSettings.outerMarginDp)
                readonly property real outerMargin: layout.outerMargin || 0
                readonly property real columnGap: layout.columnGap || 0
                readonly property real rowGap: layout.rowGap || 0
                readonly property real cellW: layout.cellWidth !== undefined ? layout.cellWidth : width / activeScreenPage.gridCols
                readonly property real cellH: layout.cellHeight !== undefined ? layout.cellHeight : height / activeScreenPage.gridRows

                function focusCurrentTile() {
                    const nav = activeScreenPage.navigableFieldIndices
                    if (nav.length === 0) return
                    let targetIdx = activeScreenPage.focusedFieldIndex
                    if (nav.indexOf(targetIdx) < 0) {
                        targetIdx = nav[0]
                        activeScreenPage.focusedFieldIndex = targetIdx
                    }
                    const item = tileRepeater.itemAt(targetIdx)
                    if (item) item.forceActiveFocus(Qt.TabFocusReason)
                }

                function moveFocusDirection(dr, dc) {
                    const nav = activeScreenPage.navigableFieldIndices
                    if (nav.length === 0) return
                    const curIdx = activeScreenPage.focusedFieldIndex
                    const curField = (curIdx >= 0 && curIdx < activeScreenPage.snapFields.length)
                                     ? activeScreenPage.snapFields[curIdx]
                                     : activeScreenPage.snapFields[nav[0]]
                    if (!curField) return
                    const curR = curField.row + (Math.max(1, curField.rowSpan || 1) - 1) * 0.5
                    const curC = curField.column + (Math.max(1, curField.columnSpan || 1) - 1) * 0.5

                    let bestIdx = -1
                    let bestScore = 1e9
                    for (let i = 0; i < nav.length; i++) {
                        const idx = nav[i]
                        if (idx === curIdx) continue
                        const f = activeScreenPage.snapFields[idx]
                        const r = f.row + (Math.max(1, f.rowSpan || 1) - 1) * 0.5
                        const c = f.column + (Math.max(1, f.columnSpan || 1) - 1) * 0.5
                        const deltaR = r - curR
                        const deltaC = c - curC
                        if (dc < 0 && deltaC >= -0.05) continue
                        if (dc > 0 && deltaC <= 0.05) continue
                        if (dr < 0 && deltaR >= -0.05) continue
                        if (dr > 0 && deltaR <= 0.05) continue
                        const primary = (dc !== 0) ? Math.abs(deltaC) : Math.abs(deltaR)
                        const secondary = (dc !== 0) ? Math.abs(deltaR) : Math.abs(deltaC)
                        const score = primary + secondary * 3.0
                        if (score < bestScore) {
                            bestScore = score
                            bestIdx = idx
                        }
                    }
                    if (bestIdx >= 0) {
                        activeScreenPage.focusedFieldIndex = bestIdx
                        focusCurrentTile()
                    }
                }

                onActiveFocusChanged: {
                    if (activeFocus) Qt.callLater(focusCurrentTile)
                }

                Keys.onLeftPressed: function(event) { moveFocusDirection(0, -1); event.accepted = true }
                Keys.onRightPressed: function(event) { moveFocusDirection(0, 1); event.accepted = true }
                Keys.onUpPressed: function(event) { moveFocusDirection(-1, 0); event.accepted = true }
                Keys.onDownPressed: function(event) { moveFocusDirection(1, 0); event.accepted = true }
                Keys.onEscapePressed: function(event) {
                    if (gridEditor.dragActive) {
                        gridEditor.cancelDrag()
                        event.accepted = true
                    }
                }

                ScreenPointer {
                    id: screenPointer
                    anchors.fill: parent
                    z: 1
                    tiles: tileRepeater
                    editing: activeScreenPage.editMode
                }

                ScreenGridEditor {
                    id: gridEditor
                    anchors.fill: parent
                    z: 20
                    canDirectEdit: activeScreenPage.canDirectEdit
                    gridRows: activeScreenPage.gridRows
                    gridCols: activeScreenPage.gridCols
                    outerMargin: gridHost.outerMargin
                    columnGap: gridHost.columnGap
                    rowGap: gridHost.rowGap
                    cellW: gridHost.cellW
                    cellH: gridHost.cellH
                    snapFields: activeScreenPage.snapFields
                    snapCells: activeScreenPage.snapCells
                    selectedRow: activeScreenPage.selectedRow
                    selectedCol: activeScreenPage.selectedCol
                    selectedButtonId: activeScreenPage.selectedButtonId
                    onCellClicked: function(row, col) {
                        if (activeScreenPage.accessLocked) return
                        for (let i = 0; i < activeScreenPage.snapFields.length; i++) {
                            const f = activeScreenPage.snapFields[i]
                            if (f.row === row && f.column === col) {
                                activeScreenPage.focusedFieldIndex = i
                                break
                            }
                        }
                        activeScreenPage.selectCellForEdit(row, col)
                    }
                    onDragStarted: function(row, col) {
                        wingmate.previews.cancel()
                        wingmate.clearDwellLatch()
                        activeScreenPage.selectCellForEdit(row, col)
                    }
                    onMoveCommitted: function(fromRow, fromCol, toRow, toCol) {
                        wingmate.moveCell(wingmate.activeBoardId, fromRow, fromCol, toRow, toCol)
                    }
                    onResizeCommitted: function(row, col, rowSpan, columnSpan) {
                        wingmate.resizeCell(wingmate.activeBoardId, row, col, rowSpan, columnSpan)
                    }
                    onPlacementRejected: function(reason) {
                        const msg = reason === "bounds"
                                    ? i18n("Cannot place button outside the grid.")
                                    : i18n("Cannot place button here: space is occupied.")
                        activeScreenPage.Accessible.announce(msg, Accessible.Polite)
                    }
                }

                Repeater {
                    id: tileRepeater
                    model: activeScreenPage.snapFields
                    delegate: AacTileButton {
                        id: screenTile
                        required property int index
                        required property var modelData
                        readonly property var cellData: activeScreenPage.findCellAt(modelData.row, modelData.column)
                        readonly property bool isEmpty: !cellData
                        readonly property bool isHidden: !!(cellData && cellData.hidden)
                        readonly property bool isLinked: !!(cellData && cellData.linkedBoardId && cellData.linkedBoardId.length > 0)
                        readonly property bool isKeyboardFocused: activeFocus || (gridHost.activeFocus && activeScreenPage.focusedFieldIndex === index)
                        readonly property bool isScanTarget: activeScreenPage.scanningActive && (
                                                                 activeScreenPage.currentScannedFieldIndex === index
                                                                 || (!isEmpty && !isHidden && activeScreenPage.scannedRowGroupIndex === modelData.row)
                                                             )

                        activeFocusOnTab: false
                        focusPolicy: Qt.ClickFocus
                        visible: activeScreenPage.editMode || (!isEmpty && !isHidden)
                        readonly property int columnSpan: Math.max(1, modelData.columnSpan || 1)
                        readonly property int rowSpan: Math.max(1, modelData.rowSpan || 1)
                        x: gridHost.outerMargin + modelData.column * (gridHost.cellW + gridHost.columnGap)
                        y: gridHost.outerMargin + modelData.row * (gridHost.cellH + gridHost.rowGap)
                        width: columnSpan * gridHost.cellW + (columnSpan - 1) * gridHost.columnGap
                        height: rowSpan * gridHost.cellH + (rowSpan - 1) * gridHost.rowGap

                        isEmptyCell: isEmpty
                        isDimmed: isHidden
                        isSelected: isKeyboardFocused || (activeScreenPage.editMode && activeScreenPage.selectedRow === modelData.row && activeScreenPage.selectedCol === modelData.column)
                        isScanned: isScanTarget
                        isHighlightedMatch: !!(cellData && activeScreenPage.highlightedButtonId.length > 0 && cellData.buttonId === activeScreenPage.highlightedButtonId)
                        showFolderBadge: isLinked
                        buttonShape: cellData && cellData.shape ? cellData.shape : "rounded"
                        overPageBackground: pageBackground.visible
                        allowPreview: !activeScreenPage.editMode
                        sliding: screenPointer.tracking
                        slideTarget: screenPointer.currentTile === screenTile
                        allowDwell: !activeScreenPage.editMode && !screenPointer.pressed
                        selectionKey: (!activeScreenPage.editMode && cellData) ? activeScreenPage.buttonSelectionKey(cellData) : ""

                        labelText: cellData ? (cellData.label || "") : ""
                        spokenText: cellData ? (cellData.vocalization || cellData.label || "") : ""
                        imageSource: (cellData && cellData.imageUrl) ? cellData.imageUrl : ""
                        showLabel: activeScreenPage.snapSettings.showLabels !== false || !!(cellData && cellData.predictionIndex >= 0)
                        showSymbol: activeScreenPage.snapSettings.showSymbols !== false
                        labelAtTop: activeScreenPage.snapSettings.labelAtTop === true
                        customBorderColor: (cellData && cellData.borderColor) ? cellData.borderColor : ""
                        customBackgroundColor: {
                            if (isEmpty) return ""
                            const c = cellData.resolvedBackgroundColor || cellData.backgroundColor || ""
                            if (c.length > 0) return c
                            if (isLinked) {
                                return Kirigami.ColorUtils.tintWithAlpha(Kirigami.Theme.backgroundColor, Kirigami.Theme.highlightColor, 0.22).toString()
                            }
                            return ""
                        }

                        onSelectionAccepted: {
                            activeScreenPage.focusedFieldIndex = index
                            if (activeScreenPage.editMode) {
                                if (activeScreenPage.accessLocked) return
                                activeScreenPage.selectCellForEdit(modelData.row, modelData.column)
                            } else if (cellData) {
                                activeScreenPage.highlightedButtonId = ""
                                activeScreenPage.activateCell(cellData)
                            }
                        }
                    }
                }
            }
            }

            // Keeps the empty-Page message readable over a background photo.
            Rectangle {
                anchors.fill: emptyPageMessage
                anchors.margins: -Kirigami.Units.largeSpacing
                visible: emptyPageMessage.visible && pageBackground.visible
                radius: Kirigami.Units.cornerRadius
                color: Kirigami.Theme.backgroundColor
            }

            Kirigami.PlaceholderMessage {
                id: emptyPageMessage
                objectName: "emptyPageMessage"
                anchors.centerIn: parent
                width: parent.width - Kirigami.Units.gridUnit * 4
                visible: !activeScreenPage.editMode && !activeScreenPage.hasVisibleButtons
                icon.name: "view-grid-symbolic"
                // A Page whose Buttons are all hidden still offers a way back to editing, or to the
                // library when this Screen is locked.
                text: activeScreenPage.hasButtons ? i18n("Every button on this page is hidden")
                                                  : i18n("This page has no buttons yet")
                explanation: activeScreenPage.activeScreenLocked
                             ? i18n("This Screen is locked. Unlock it from the Screens library to edit.")
                             : activeScreenPage.hasButtons
                               ? i18n("Switch to Edit mode to show buttons again.")
                               : i18n("Switch to Edit mode to add buttons, symbols, and page links.")
                helpfulAction: Kirigami.Action {
                    visible: !activeScreenPage.focusMode
                    text: activeScreenPage.activeScreenLocked ? i18n("Open Screens Library") : i18n("Edit Page")
                    icon.name: activeScreenPage.activeScreenLocked ? "view-list-icons-symbolic" : "document-edit-symbolic"
                    onTriggered: {
                        if (activeScreenPage.activeScreenLocked) {
                            if (activeScreenPage.appHost) activeScreenPage.appHost.openScreensWorkspace()
                            return
                        }
                        activeScreenPage.canEditNow(function() {
                            wingmate.beginScreenEdit()
                        })
                    }
                }
            }
        }

        Kirigami.Separator {
            Layout.fillHeight: true
            visible: activeScreenPage.editMode && !activeScreenPage.accessLocked && activeScreenPage.inspectorVisible
        }

        ScreenInspectorPanel {
            id: inspectorPanel
            visible: activeScreenPage.editMode && !activeScreenPage.accessLocked && activeScreenPage.inspectorVisible
            Layout.preferredWidth: Math.min(Kirigami.Units.gridUnit * 20, Math.round(activeScreenPage.width * 0.42))
            Layout.fillHeight: true
            recordingCell: activeScreenPage.findCellAt(selectedRow, selectedCol)
            activeScreenSummary: activeScreenPage.activeScreenSummary
            symbolSearchDialog: activeScreenPage.symbolSearchDialog
            gridRows: activeScreenPage.gridRows
            gridCols: activeScreenPage.gridCols
            selectedRow: activeScreenPage.selectedRow
            selectedCol: activeScreenPage.selectedCol
            onCellMoveRequested: function(newRow, newCol) {
                // Defer loading until async moveCell snapshot arrives for this exact Page
                activeScreenPage.pendingSelectCell = { boardId: wingmate.activeBoardId, row: newRow, col: newCol }
            }
            onSelectionCleared: activeScreenPage.clearSelection()
            onCloseRequested: activeScreenPage.inspectorVisible = false
        }
    }
}
