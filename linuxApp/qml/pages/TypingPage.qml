import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard
import org.kde.kirigamiaddons.components as Components

import "../components"
import "../dialogs"

Kirigami.Page {
    id: typingRoot
    title: i18n("Typing")
    padding: 0
    Kirigami.Theme.colorSet: Kirigami.Theme.View

    property var symbolSearchDialog
    property var editingAccessDialog
    property var appHost: null

    readonly property bool focusMode: appHost ? appHost.focusMode : false
    readonly property real fontScale: (wingmate.settings && wingmate.settings.fontSizeScale) ? wingmate.settings.fontSizeScale : 1.0

    // Active Typing Screen Page: "all", "history", "likely", or a Category id
    property string selectedPage: "all"
    property bool editPhrasesMode: false
    property bool searchVisible: false
    property string searchQuery: ""
    property var pendingDeletePhrase: null
    property real savedScrollY: 0
    property string focusedPhraseId: ""
    property string scanGroupKey: ""
    property string scanItemKey: ""
    property bool scanInGroup: false
    property int scanGroupLoops: 0

    readonly property bool hasOpenDialog: phraseDialog.opened
                                          || addCategoryDialog.opened
                                          || renameCategoryDialog.opened
                                          || deleteCategoryConfirm.opened
                                          || clearHistoryConfirm.opened
                                          || deletePhraseConfirm.opened
    readonly property bool scanningEnabled: !!(wingmate.settings && wingmate.settings.scanningEnabled)
    readonly property string scanSelectKey: wingmate.normalizedScanSelectKey
    readonly property int scanIntervalMs: Math.max(400, Math.round(((wingmate.settings && wingmate.settings.scanAutoAdvanceSeconds) ? wingmate.settings.scanAutoAdvanceSeconds : 1.2) * 1000))
    // 2-level Row/Group -> Item scan model built in C++ (includes wingmate.predictions.words & stable keys!)
    readonly property var scanGroups: {
        // Bind reactively to session, predictions, undoClear, nav items, phrases, gridCols
        const _s = wingmate.session
        const _p = wingmate.predictions
        const _u = wingmate.canUndoClear
        return wingmate.buildTypingScanGroups(pageNavItems, displayedPhrases, gridCols, actionStrip.actions)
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
    readonly property bool isActionGroupScanned: !!(scanningActive && !scanInGroup && activeScanGroup && activeScanGroup.key === "actions")
    readonly property string currentScannedActionId: (activeScanItem && activeScanItem.kind === "action") ? activeScanItem.action.id : ""
    readonly property bool isNavGroupScanned: !!(scanningActive && !scanInGroup && activeScanGroup && activeScanGroup.key === "nav")
    readonly property int scannedRowGroupIndex: (scanningActive && !scanInGroup && activeScanGroup && activeScanGroup.rowIndex !== undefined) ? activeScanGroup.rowIndex : -1
    readonly property var messageBarActions: messageBar.actions
    readonly property string currentScannedBarAction: (activeScanItem && activeScanItem.kind === "bar") ? activeScanItem.action : ""
    readonly property string currentScannedNavId: (activeScanItem && activeScanItem.kind === "nav") ? activeScanItem.id : ""
    readonly property int currentScannedPhraseIndex: (activeScanItem && activeScanItem.kind === "phrase") ? activeScanItem.phraseIndex : -1
    readonly property bool isScreensButtonScanned: !!(activeScanItem && activeScanItem.kind === "workspace" && activeScanItem.workspace === "screens")
    // Rest mode stops scanning; resuming restarts it from the top.
    readonly property bool scanningActive: scanningEnabled
                                           && !wingmate.accessPaused
                                           && typingRoot.isCurrentPage
                                           && !typingRoot.editPhrasesMode
                                           && !typingRoot.hasOpenDialog
                                           && !(appHost && appHost.anyOverlayOpen)
                                           && scanGroups.length > 0

    function announceCurrentScan() {
        const lbl = scanInGroup
                    ? (activeScanItem ? activeScanItem.label : "")
                    : (activeScanGroup ? activeScanGroup.label : "")
        if (lbl && lbl.length > 0) {
            typingRoot.Accessible.announce(lbl, Accessible.Polite)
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
            const nextG = scanGroups[(gIdx + 1) % scanGroups.length]
            scanGroupKey = nextG.key
            if (nextG.rowIndex !== undefined) {
                phraseGridView.positionViewAtIndex(nextG.rowIndex * gridCols, GridView.Contain)
            }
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
                    // Auto-exit row/group after 2 full passes so single-switch users never get stuck
                    scanInGroup = false
                    scanGroupLoops = 0
                    scanItemKey = ""
                    announceCurrentScan()
                    return
                }
            }
            const nextItem = items[nextIdx]
            scanItemKey = nextItem.key
            if (nextItem.kind === "phrase") {
                phraseGridView.positionViewAtIndex(nextItem.phraseIndex, GridView.Contain)
            } else if (nextItem.kind === "nav") {
                navChipList.positionViewAtIndex(nextItem.navIndex, ListView.Contain)
            }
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
                // Single-item group activates immediately without an extra switch press
                triggerScanItem(items[0])
                resetScanToTop()
                return
            }
            scanInGroup = true
            scanGroupLoops = 0
            scanItemKey = items[0].key
            switchScanTimer.restart()
            announceCurrentScan()
            return
        }
        const item = activeScanItem
        if (item) triggerScanItem(item)
        resetScanToTop()
    }

    function triggerScanItem(t) {
        if (t.kind === "bar") {
            messageBar.triggerScannedAction(t.action)
        } else if (t.kind === "action") {
            actionStrip.run(t.action)
        } else if (t.kind === "workspace" && t.workspace === "screens") {
            if (appHost) appHost.openScreensWorkspace()
        } else if (t.kind === "nav") {
            selectedPage = t.id
        } else if (t.kind === "phrase") {
            const phrase = displayedPhrases[t.phraseIndex]
            if (phrase && wingmate.acceptSelection(phraseSelectionKey(phrase))) wingmate.activatePhrase(phrase.id)
        }
    }

    // Shared repeat-suppression key, so switch, pointer and dwell selections of one Phrase match.
    function phraseSelectionKey(phrase) {
        return "phrase:" + phrase.id
    }

    Timer {
        id: switchScanTimer
        interval: typingRoot.scanIntervalMs
        repeat: true
        running: typingRoot.scanningActive
        onTriggered: typingRoot.advanceScan()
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

    onScanningActiveChanged: {
        if (scanningActive) {
            resetScanToTop()
            messageBar.blurComposer()
            gridFocusScope.forceActiveFocus()
        }
    }

    Shortcut {
        sequence: typingRoot.scanSelectKey
        enabled: typingRoot.scanningActive && !typingRoot.searchVisible
        onActivated: typingRoot.activateCurrentScanTarget()
    }

    Shortcut {
        sequence: "F9"
        enabled: typingRoot.scanningActive && !typingRoot.searchVisible
        onActivated: {
            switchScanTimer.restart()
            typingRoot.advanceScan()
        }
    }

    Shortcut {
        sequence: "Escape"
        enabled: typingRoot.scanningActive && typingRoot.scanInGroup && !typingRoot.searchVisible
        onActivated: {
            typingRoot.scanInGroup = false
            typingRoot.scanGroupLoops = 0
            typingRoot.scanItemKey = ""
            typingRoot.announceCurrentScan()
        }
    }

    readonly property var allPhrases: (wingmate.typing && wingmate.typing.phrases) ? wingmate.typing.phrases : []
    readonly property var categories: (wingmate.typing && wingmate.typing.categories) ? wingmate.typing.categories : []
    readonly property var historyPhrases: (wingmate.typing && wingmate.typing.history) ? wingmate.typing.history : []
    readonly property var likelyNextPhrases: (wingmate.typing && wingmate.typing.likelyNext) ? wingmate.typing.likelyNext : []
    readonly property int gridCols: Math.max(2, Math.min(6, (wingmate.settings && wingmate.settings.gridColumns) ? wingmate.settings.gridColumns : 4))
    readonly property bool historyEnabled: !!(wingmate.settings && wingmate.settings.historyVisible !== false)
    readonly property bool likelyNextEnabled: !!(historyEnabled && wingmate.settings && wingmate.settings.likelyNextPageEnabled)
    readonly property bool isCategorySelected: selectedPage !== "all" && selectedPage !== "history" && selectedPage !== "likely"
    readonly property bool isReadOnlyPage: selectedPage === "history" || selectedPage === "likely"

    readonly property int selectedCategoryIndex: categories.findIndex(category => category.id === selectedPage)
    readonly property string selectedCategoryName: selectedCategoryIndex >= 0 ? categories[selectedCategoryIndex].name : ""

    function moveItem(items, index, delta) {
        const source = items[index]
        const target = items[index + delta]
        if (source && target) canEditNow(() => wingmate.movePhraseById(source.id, target.id))
    }

    // Unified horizontal ListView model for Page navigation chips (CONTEXT.md: horizontally scrolling row of chips)
    readonly property var pageNavItems: {
        let items = [{ id: "all", label: i18n("All Phrases"), icon: "" }]
        for (let i = 0; i < categories.length; i++) {
            items.push({ id: categories[i].id, label: categories[i].name, icon: "folder-symbolic" })
        }
        if (historyEnabled) {
            items.push({ id: "history", label: i18n("History"), icon: "view-history" })
        }
        if (likelyNextEnabled) {
            items.push({ id: "likely", label: i18n("Likely next"), icon: "favorite" })
        }
        return items
    }

    readonly property var displayedPhrases: {
        let list
        if (selectedPage === "history") list = historyPhrases
        else if (selectedPage === "likely") list = likelyNextPhrases
        else list = allPhrases.filter(p => (editPhrasesMode || !p.isHidden)
                                          && (selectedPage === "all" || p.parentId === selectedPage))

        const q = searchQuery.trim().toLowerCase()
        if (q.length === 0) return list
        return list.filter(function(p) {
            return (p.text || "").toLowerCase().indexOf(q) >= 0
                || (p.name || "").toLowerCase().indexOf(q) >= 0
        })
    }

    function triggerFind() {
        searchVisible = !searchVisible
        if (searchVisible) {
            phraseSearchField.forceActiveFocus()
        } else {
            searchQuery = ""
            phraseSearchField.text = ""
        }
    }

    onSelectedCategoryIndexChanged: {
        if (selectedCategoryIndex >= 0) Qt.callLater(function() {
            navChipList.positionViewAtIndex(typingRoot.selectedCategoryIndex + 1, ListView.Contain)
        })
    }

    onSelectedPageChanged: {
        for (let i = 0; i < pageNavItems.length; i++) {
            if (pageNavItems[i].id === selectedPage) {
                navChipList.positionViewAtIndex(i, ListView.Contain)
                break
            }
        }
    }

    onHistoryEnabledChanged: {
        if (!historyEnabled && (selectedPage === "history" || selectedPage === "likely")) {
            selectedPage = "all"
        }
    }
    onLikelyNextEnabledChanged: {
        if (!likelyNextEnabled && selectedPage === "likely") {
            selectedPage = "all"
        }
    }

    Connections {
        target: wingmate
        function onEditingAccessChanged() {
            if (wingmate.editingAccess && wingmate.editingAccess.enabled && !wingmate.editingAccess.unlocked) {
                typingRoot.editPhrasesMode = false
            }
        }
        function onTypingChanged() {
            // Preserve GridView scroll position AND keyboard focus index by phrase id
            typingRoot.savedScrollY = phraseGridView.contentY
            const cur = typingRoot.displayedPhrases[phraseGridView.currentIndex]
            if (cur && cur.id) typingRoot.focusedPhraseId = cur.id
            Qt.callLater(function() {
                if (typingRoot.focusedPhraseId.length > 0) {
                    for (let i = 0; i < typingRoot.displayedPhrases.length; i++) {
                        if (typingRoot.displayedPhrases[i].id === typingRoot.focusedPhraseId) {
                            phraseGridView.currentIndex = i
                            break
                        }
                    }
                }
                const maxY = Math.max(0, phraseGridView.contentHeight - phraseGridView.height)
                phraseGridView.contentY = Math.min(typingRoot.savedScrollY, maxY)
            })
        }
    }

    function canEditNow(onUnlocked) {
        if (wingmate.editingAccess && wingmate.editingAccess.enabled && !wingmate.editingAccess.unlocked) {
            editingAccessDialog.openWithCallback(onUnlocked || null)
            return false
        }
        if (onUnlocked) onUnlocked()
        return true
    }

    // Single top header: Dwell- and Switch-accessible Workspace Switcher inside Kirigami's globalToolBar
    titleDelegate: RowLayout {
        spacing: Kirigami.Units.smallSpacing
        Controls.ButtonGroup { id: typingWsGroup; exclusive: true }
        Controls.ToolButton {
            id: typingWsBtn
            Controls.ButtonGroup.group: typingWsGroup
            text: i18n("Typing")
            icon.name: "input-keyboard-symbolic"
            checkable: true
            checked: true
            onClicked: if (typingRoot.appHost) typingRoot.appHost.openTypingWorkspace()
            DwellArea { target: typingWsBtn }
        }
        Controls.ToolButton {
            id: screensWsBtn
            Controls.ButtonGroup.group: typingWsGroup
            text: i18n("Screens")
            icon.name: "view-grid-symbolic"
            checkable: true
            checked: false
            onClicked: if (typingRoot.appHost) typingRoot.appHost.openScreensWorkspace()
            DwellArea { target: screensWsBtn }
            Rectangle {
                anchors.fill: parent
                anchors.margins: -2
                radius: Kirigami.Units.cornerRadius + 2
                color: "transparent"
                border.color: Kirigami.Theme.focusColor
                border.width: 4
                visible: typingRoot.isScreensButtonScanned
            }
        }
    }

    actions: [
        Kirigami.Action {
            text: i18n("Add Phrase")
            icon.name: "list-add-symbolic"
            visible: !typingRoot.focusMode
            displayHint: Kirigami.DisplayHint.KeepVisible
            onTriggered: {
                typingRoot.canEditNow(function() {
                    const defaultCat = typingRoot.isCategorySelected ? typingRoot.selectedPage : ""
                    phraseDialog.openForAdd(defaultCat)
                })
            }
        },
        Kirigami.Action {
            text: typingRoot.editPhrasesMode ? i18n("Done Editing") : i18n("Edit")
            icon.name: typingRoot.editPhrasesMode ? "dialog-ok-apply" : "document-edit-symbolic"
            visible: !typingRoot.focusMode
            displayHint: Kirigami.DisplayHint.KeepVisible
            onTriggered: {
                if (typingRoot.editPhrasesMode) {
                    typingRoot.editPhrasesMode = false
                } else {
                    typingRoot.canEditNow(function() { typingRoot.editPhrasesMode = true })
                }
            }
        },
        Kirigami.Action {
            text: i18n("Call Mic Active")
            icon.name: "audio-input-microphone-symbolic"
            visible: wingmate.callAudioEnabled
            displayHint: Kirigami.DisplayHint.KeepVisible
            onTriggered: if (typingRoot.appHost) typingRoot.appHost.openCallMicMenu(null)
        },
        RestAction {},
        Kirigami.Action {
            text: i18n("Menu")
            icon.name: "application-menu-symbolic"
            displayHint: Kirigami.DisplayHint.IconOnly | Kirigami.DisplayHint.KeepVisible
            onTriggered: if (typingRoot.appHost) typingRoot.appHost.openAppMenu(null)
        },
        Kirigami.Action {
            text: i18n("Search Phrases")
            icon.name: "edit-find-symbolic"
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: typingRoot.triggerFind()
        },
        Kirigami.Action {
            text: i18n("New Category…")
            icon.name: "folder-new-symbolic"
            visible: !typingRoot.focusMode
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: {
                typingRoot.canEditNow(function() {
                    catNameField.text = ""
                    addCategoryDialog.open()
                })
            }
        },
        Kirigami.Action {
            text: i18n("Rename Category…")
            icon.name: "edit-rename"
            visible: !typingRoot.focusMode && typingRoot.editPhrasesMode && typingRoot.isCategorySelected
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: {
                renameCatField.text = typingRoot.selectedCategoryName
                renameCategoryDialog.open()
            }
        },
        Kirigami.Action {
            text: i18n("Delete Category…")
            icon.name: "edit-delete-symbolic"
            visible: !typingRoot.focusMode && typingRoot.editPhrasesMode && typingRoot.isCategorySelected
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: deleteCategoryConfirm.open()
        },
        Kirigami.Action {
            text: i18n("Clear Spoken History…")
            icon.name: "edit-clear-history-symbolic"
            visible: typingRoot.selectedPage === "history" && typingRoot.historyPhrases.length > 0
            displayHint: Kirigami.DisplayHint.AlwaysHide
            onTriggered: clearHistoryConfirm.open()
        }
    ]

    AddEditPhraseDialog {
        id: phraseDialog
        categories: typingRoot.categories
        symbolSearchDialog: typingRoot.symbolSearchDialog
    }

    FormCard.FormCardDialog {
        id: addCategoryDialog
        title: i18n("New Category")
        standardButtons: Controls.Dialog.Ok | Controls.Dialog.Cancel
        onOpened: {
            const okBtn = standardButton(Controls.Dialog.Ok)
            if (okBtn) okBtn.enabled = Qt.binding(() => catNameField.text.trim().length > 0)
            catNameField.forceActiveFocus()
        }
        onAccepted: {
            const name = catNameField.text.trim()
            if (name.length > 0) {
                wingmate.addCategory(name)
                catNameField.text = ""
            }
        }
        FormCard.FormTextFieldDelegate {
            id: catNameField
            label: i18n("Category name")
            placeholderText: i18n("e.g. Meetings, Daily, Dining")
            onAccepted: if (text.trim().length > 0) addCategoryDialog.accept()
        }
    }

    FormCard.FormCardDialog {
        id: renameCategoryDialog
        title: i18n("Rename Category")
        standardButtons: Controls.Dialog.Ok | Controls.Dialog.Cancel
        onOpened: {
            const okBtn = standardButton(Controls.Dialog.Ok)
            if (okBtn) okBtn.enabled = Qt.binding(() => renameCatField.text.trim().length > 0)
            renameCatField.forceActiveFocus()
        }
        onAccepted: {
            const name = renameCatField.text.trim()
            if (name.length > 0) {
                wingmate.renameCategory(typingRoot.selectedPage, name)
            }
        }
        FormCard.FormTextFieldDelegate {
            id: renameCatField
            label: i18n("Category name")
            onAccepted: if (text.trim().length > 0) renameCategoryDialog.accept()
        }
    }

    Kirigami.PromptDialog {
        id: deleteCategoryConfirm
        title: i18n("Delete Category?")
        subtitle: i18n("Phrases inside \"%1\" will remain in All Phrases.", typingRoot.selectedCategoryName)
        standardButtons: Kirigami.Dialog.NoButton
        RowLayout {
            Layout.fillWidth: true
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: delCatCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                onClicked: deleteCategoryConfirm.close()
                DwellArea { target: delCatCancelBtn }
            }
            Controls.Button {
                id: delCatConfirmBtn
                text: i18n("Delete Category")
                icon.name: "edit-delete-symbolic"
                onClicked: {
                    wingmate.deleteCategory(typingRoot.selectedPage)
                    typingRoot.selectedPage = "all"
                    deleteCategoryConfirm.close()
                }
                DwellArea { target: delCatConfirmBtn }
            }
        }
    }

    Kirigami.PromptDialog {
        id: clearHistoryConfirm
        title: i18n("Clear Spoken History?")
        subtitle: i18n("This removes all locally stored spoken history entries.")
        standardButtons: Kirigami.Dialog.NoButton
        RowLayout {
            Layout.fillWidth: true
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: clearHistCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                onClicked: clearHistoryConfirm.close()
                DwellArea { target: clearHistCancelBtn }
            }
            Controls.Button {
                id: clearHistConfirmBtn
                text: i18n("Clear History")
                icon.name: "edit-clear-history-symbolic"
                onClicked: {
                    wingmate.clearHistory()
                    clearHistoryConfirm.close()
                }
                DwellArea { target: clearHistConfirmBtn }
            }
        }
    }

    Kirigami.PromptDialog {
        id: deletePhraseConfirm
        title: i18n("Delete Phrase?")
        subtitle: typingRoot.pendingDeletePhrase ? i18n("Remove \"%1\" from your saved phrases?", typingRoot.pendingDeletePhrase.text || "") : ""
        standardButtons: Kirigami.Dialog.NoButton
        RowLayout {
            Layout.fillWidth: true
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: delPhraseCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                onClicked: {
                    typingRoot.pendingDeletePhrase = null
                    deletePhraseConfirm.close()
                }
                DwellArea { target: delPhraseCancelBtn }
            }
            Controls.Button {
                id: delPhraseConfirmBtn
                text: i18n("Delete")
                icon.name: "edit-delete-symbolic"
                onClicked: {
                    if (typingRoot.pendingDeletePhrase && typingRoot.pendingDeletePhrase.id) {
                        wingmate.deletePhrase(typingRoot.pendingDeletePhrase.id)
                    }
                    typingRoot.pendingDeletePhrase = null
                    deletePhraseConfirm.close()
                }
                DwellArea { target: delPhraseConfirmBtn }
            }
        }
    }

    Components.ConvergentContextMenu {
        id: phraseContextMenu
        property var targetPhrase: null
        readonly property int targetIndex: targetPhrase
            ? typingRoot.displayedPhrases.findIndex(p => p.id === targetPhrase.id) : -1
        readonly property bool canMove: !typingRoot.isReadOnlyPage && !typingRoot.searchQuery.length && targetIndex >= 0

        Kirigami.Action {
            text: wingmate.speechAvailable ? i18n("Speak or Insert") : i18n("Insert")
            visible: !!phraseContextMenu.targetPhrase && !phraseContextMenu.targetPhrase.isHidden
            icon.name: "audio-speakers-symbolic"
            onTriggered: if (phraseContextMenu.targetPhrase) wingmate.activatePhrase(phraseContextMenu.targetPhrase.id)
        }
        Kirigami.Action {
            text: i18n("Edit Phrase…")
            icon.name: "document-edit-symbolic"
            visible: !typingRoot.isReadOnlyPage
            onTriggered: {
                const target = phraseContextMenu.targetPhrase
                if (target) typingRoot.canEditNow(function() { phraseDialog.openForEdit(target) })
            }
        }
        Kirigami.Action {
            text: i18n("Move Earlier")
            icon.name: "arrow-left"
            visible: phraseContextMenu.canMove && phraseContextMenu.targetIndex > 0
            onTriggered: typingRoot.moveItem(typingRoot.displayedPhrases, phraseContextMenu.targetIndex, -1)
        }
        Kirigami.Action {
            text: i18n("Move Later")
            icon.name: "arrow-right"
            visible: phraseContextMenu.canMove && phraseContextMenu.targetIndex + 1 < typingRoot.displayedPhrases.length
            onTriggered: typingRoot.moveItem(typingRoot.displayedPhrases, phraseContextMenu.targetIndex, 1)
        }
        Kirigami.Action {
            text: i18n("Delete Phrase…")
            icon.name: "edit-delete-symbolic"
            visible: !typingRoot.isReadOnlyPage
            onTriggered: {
                const target = phraseContextMenu.targetPhrase
                if (target) {
                    typingRoot.canEditNow(function() {
                        typingRoot.pendingDeletePhrase = target
                        deletePhraseConfirm.open()
                    })
                }
            }
        }
    }

    Component.onCompleted: {
        Qt.callLater(function() {
            if (typingRoot.scanningEnabled) {
                gridFocusScope.forceActiveFocus()
            } else {
                messageBar.focusComposer()
            }
        })
    }

    // Docked Message Bar + Horizontally scrolling Page Navigation Chips (per CONTEXT.md)
    header: ColumnLayout {
        spacing: 0

        MessageBar {
            id: messageBar
            Layout.fillWidth: true
            actions: wingmate.typingMessageBarActions()
            scannedAction: typingRoot.currentScannedBarAction
            groupScanned: typingRoot.isBarGroupScanned
        }

        // Inline phrase search bar (Ctrl+F)
        Controls.ToolBar {
            Layout.fillWidth: true
            visible: typingRoot.searchVisible
            RowLayout {
                anchors.fill: parent
                anchors.leftMargin: Kirigami.Units.smallSpacing
                anchors.rightMargin: Kirigami.Units.smallSpacing
                Kirigami.SearchField {
                    id: phraseSearchField
                    Layout.fillWidth: true
                    placeholderText: i18n("Filter phrases…")
                    onTextChanged: typingRoot.searchQuery = text
                    Keys.onEscapePressed: typingRoot.triggerFind()
                }
                Controls.ToolButton {
                    icon.name: "dialog-close"
                    text: i18n("Close search")
                    display: Controls.AbstractButton.IconOnly
                    onClicked: typingRoot.triggerFind()
                }
            }
        }

        Rectangle {
            Layout.fillWidth: true
            Kirigami.Theme.colorSet: Kirigami.Theme.Window
            Kirigami.Theme.inherit: false
            color: Kirigami.Theme.backgroundColor
            border.color: typingRoot.isNavGroupScanned ? Kirigami.Theme.highlightColor : "transparent"
            border.width: typingRoot.isNavGroupScanned ? 4 : 0
            readonly property int chipHeight: Math.round(Kirigami.Units.gridUnit * 2.1 * Math.max(1.0, typingRoot.fontScale * 0.85))
            implicitHeight: chipHeight + Kirigami.Units.smallSpacing * 2

            RowLayout {
                anchors.fill: parent
                anchors.leftMargin: Kirigami.Units.largeSpacing
                anchors.rightMargin: Kirigami.Units.largeSpacing
                spacing: Kirigami.Units.smallSpacing

                ListView {
                    id: navChipList
                    Layout.fillWidth: true
                    Layout.preferredHeight: parent.parent.chipHeight
                    orientation: ListView.Horizontal
                    spacing: Kirigami.Units.smallSpacing
                    clip: true
                    boundsBehavior: Flickable.StopAtBounds
                    model: typingRoot.pageNavItems

                    Controls.ButtonGroup {
                        id: navChipGroup
                        exclusive: true
                    }

                    delegate: Kirigami.Chip {
                        id: navChip
                        required property var modelData
                        Controls.ButtonGroup.group: navChipGroup
                        text: modelData.label
                        icon.name: modelData.icon
                        font.pointSize: Kirigami.Theme.defaultFont.pointSize * typingRoot.fontScale
                        closable: false
                        checkable: true
                        checked: typingRoot.selectedPage === modelData.id
                        height: navChipList.height
                        onClicked: typingRoot.selectedPage = modelData.id
                        Connections {
                            target: typingRoot
                            function onSelectedPageChanged() {
                                navChip.checked = (typingRoot.selectedPage === navChip.modelData.id)
                            }
                        }
                        DwellArea { target: navChip }
                        Rectangle {
                            anchors.fill: parent
                            anchors.margins: -2
                            radius: Kirigami.Units.cornerRadius + 2
                            color: "transparent"
                            border.color: Kirigami.Theme.focusColor
                            border.width: 4
                            visible: typingRoot.scanningActive && typingRoot.currentScannedNavId === navChip.modelData.id
                        }
                    }
                }

                Controls.ToolButton {
                    id: earlierCategory
                    visible: typingRoot.editPhrasesMode && !typingRoot.focusMode && typingRoot.selectedCategoryIndex >= 0 && typingRoot.categories.length > 1
                    enabled: typingRoot.selectedCategoryIndex > 0
                    text: i18n("Move Category Earlier")
                    icon.name: "arrow-left"
                    display: Controls.AbstractButton.IconOnly
                    Controls.ToolTip.visible: hovered && !earlierCategoryDwell.dwellMillis
                    Controls.ToolTip.text: text
                    onClicked: typingRoot.moveItem(typingRoot.categories, typingRoot.selectedCategoryIndex, -1)
                    DwellArea { id: earlierCategoryDwell; target: earlierCategory }
                }
                Controls.ToolButton {
                    id: laterCategory
                    visible: earlierCategory.visible
                    enabled: typingRoot.selectedCategoryIndex + 1 < typingRoot.categories.length
                    text: i18n("Move Category Later")
                    icon.name: "arrow-right"
                    display: Controls.AbstractButton.IconOnly
                    Controls.ToolTip.visible: hovered && !laterCategoryDwell.dwellMillis
                    Controls.ToolTip.text: text
                    onClicked: typingRoot.moveItem(typingRoot.categories, typingRoot.selectedCategoryIndex, 1)
                    DwellArea { id: laterCategoryDwell; target: laterCategory }
                }

                Controls.ToolButton {
                    visible: typingRoot.editPhrasesMode && !typingRoot.focusMode
                    text: i18n("New Category")
                    icon.name: "folder-new-symbolic"
                    onClicked: {
                        typingRoot.canEditNow(function() {
                            catNameField.text = ""
                            addCategoryDialog.open()
                        })
                    }
                }

                // Dwell-accessible quick controls for Partner Display & Call Virtual Mic
                Controls.ToolButton {
                    id: typingPartnerDwellBtn
                    visible: !!(wingmate.settings && wingmate.settings.dwellToSelectMillis > 0)
                    icon.name: "view-presentation-symbolic"
                    text: i18n("Partner Display")
                    display: Controls.AbstractButton.IconOnly
                    checked: !!(typingRoot.appHost && typingRoot.appHost.partnerWindowOpen)
                    onClicked: if (typingRoot.appHost) typingRoot.appHost.partnerWindowOpen = !typingRoot.appHost.partnerWindowOpen
                    DwellArea { target: typingPartnerDwellBtn }
                }

                Controls.ToolButton {
                    id: typingCallMicDwellBtn
                    visible: wingmate.callAudioAvailable && !!(wingmate.settings && wingmate.settings.dwellToSelectMillis > 0)
                    icon.name: "audio-input-microphone-symbolic"
                    text: wingmate.callAudioEnabled ? i18n("Disable Call Virtual Mic") : i18n("Enable Call Virtual Mic")
                    display: Controls.AbstractButton.IconOnly
                    enabled: !wingmate.callAudioBusy
                    checked: wingmate.callAudioEnabled
                    onClicked: wingmate.setCallAudioEnabled(!wingmate.callAudioEnabled)
                    DwellArea { target: typingCallMicDwellBtn }
                }
            }
        }

        // Stays until Undo, Dismiss or the next deletion, so slower access methods never miss it.
        Rectangle {
            id: phraseUndoBar
            readonly property bool failed: wingmate.phraseUndoState === "failed"
            readonly property string message: failed
                ? i18n("Could not restore \"%1\". Try again.", wingmate.deletedPhraseText)
                : i18n("Deleted \"%1\".", wingmate.deletedPhraseText)
            Layout.fillWidth: true
            visible: wingmate.phraseUndoState !== "none"
            implicitHeight: phraseUndoRow.implicitHeight + Kirigami.Units.smallSpacing * 2
            color: Kirigami.ColorUtils.tintWithAlpha(Kirigami.Theme.backgroundColor,
                                                     failed ? Kirigami.Theme.negativeTextColor : Kirigami.Theme.highlightColor, 0.18)
            Accessible.role: Accessible.AlertMessage
            Accessible.name: message
            Connections {
                target: wingmate
                function onPhraseUndoChanged() {
                    const state = wingmate.phraseUndoState
                    if (state === "ready" || state === "failed") {
                        typingRoot.Accessible.announce(phraseUndoBar.message, state === "failed" ? Accessible.Assertive : Accessible.Polite)
                    }
                }
            }

            RowLayout {
                id: phraseUndoRow
                anchors.fill: parent
                anchors.margins: Kirigami.Units.smallSpacing
                anchors.leftMargin: Kirigami.Units.largeSpacing
                anchors.rightMargin: Kirigami.Units.largeSpacing
                spacing: Kirigami.Units.smallSpacing

                Kirigami.Icon {
                    source: phraseUndoBar.failed ? "dialog-error" : "edit-delete-symbolic"
                    Layout.preferredWidth: Kirigami.Units.iconSizes.smallMedium
                    Layout.preferredHeight: Kirigami.Units.iconSizes.smallMedium
                }
                Controls.Label {
                    Layout.fillWidth: true
                    wrapMode: Text.WordWrap
                    text: phraseUndoBar.message
                }
                Controls.Button {
                    id: phraseUndoBtn
                    objectName: "phraseUndoButton"
                    text: phraseUndoBar.failed ? i18n("Retry") : i18n("Undo")
                    icon.name: "edit-undo-symbolic"
                    enabled: wingmate.phraseUndoState !== "restoring"
                    Accessible.name: phraseUndoBar.failed
                        ? i18n("Retry restoring \"%1\"", wingmate.deletedPhraseText)
                        : i18n("Undo deleting \"%1\"", wingmate.deletedPhraseText)
                    onClicked: typingRoot.canEditNow(function() { wingmate.undoDeletePhrase() })
                    DwellArea { target: phraseUndoBtn }
                }
                Controls.Button {
                    id: phraseUndoDismissBtn
                    text: i18n("Dismiss")
                    icon.name: "dialog-close"
                    enabled: wingmate.phraseUndoState !== "restoring"
                    onClicked: wingmate.dismissPhraseUndo()
                    DwellArea { target: phraseUndoDismissBtn }
                }
            }
        }

        Kirigami.InlineMessage {
            Layout.fillWidth: true
            position: Kirigami.InlineMessage.Position.Header
            visible: typingRoot.scanningActive
            type: Kirigami.MessageType.Information
            text: i18n("Switch scanning active — press %1 to select the highlighted item.", typingRoot.scanSelectKey)
        }

        Kirigami.Separator { Layout.fillWidth: true }
    }

    Connections {
        target: wingmate
        // Action-strip edits keep the composer editable at the edit's cursor.
        function onComposerFocusRequested(cursor) {
            if (typingRoot.isCurrentPage) messageBar.focusComposerAt(cursor)
        }
    }

    footer: TypingActionStrip {
        id: actionStrip
        messageBar: messageBar
        scannedActionId: typingRoot.currentScannedActionId
        groupScanned: typingRoot.isActionGroupScanned
    }

    // Virtualized Breeze GridView inside a FocusScope: single Tab stop + real active focus on the
    // current tile so AT-SPI / Orca announces every phrase when navigating with arrow keys.
    FocusScope {
        id: gridFocusScope
        anchors.fill: parent
        visible: typingRoot.displayedPhrases.length > 0
        activeFocusOnTab: true

        onActiveFocusChanged: {
            if (activeFocus) {
                Qt.callLater(phraseGridView.focusCurrentTile)
            }
        }

        Keys.onLeftPressed: function(event) {
            if (phraseGridView.count > 0 && phraseGridView.currentIndex > 0) {
                phraseGridView.currentIndex -= 1
                phraseGridView.focusCurrentTile()
            }
            event.accepted = true
        }
        Keys.onRightPressed: function(event) {
            if (phraseGridView.count > 0 && phraseGridView.currentIndex < phraseGridView.count - 1) {
                phraseGridView.currentIndex += 1
                phraseGridView.focusCurrentTile()
            }
            event.accepted = true
        }
        Keys.onUpPressed: function(event) {
            if (phraseGridView.count > 0) {
                phraseGridView.currentIndex = Math.max(0, phraseGridView.currentIndex - typingRoot.gridCols)
                phraseGridView.focusCurrentTile()
            }
            event.accepted = true
        }
        Keys.onDownPressed: function(event) {
            if (phraseGridView.count > 0) {
                phraseGridView.currentIndex = Math.min(phraseGridView.count - 1, phraseGridView.currentIndex + typingRoot.gridCols)
                phraseGridView.focusCurrentTile()
            }
            event.accepted = true
        }
        Keys.onMenuPressed: phraseGridView.openContextMenuForCurrent()
        Keys.onPressed: function(event) {
            if (event.key === Qt.Key_F10 && (event.modifiers & Qt.ShiftModifier)) {
                event.accepted = true
                phraseGridView.openContextMenuForCurrent()
                return
            }
            if (event.text.length > 0 && event.key !== Qt.Key_Space && !(event.modifiers & (Qt.ControlModifier | Qt.AltModifier | Qt.MetaModifier))) {
                const ch = event.text
                if (ch > " ") {
                    event.accepted = true
                    messageBar.focusAndAppend(ch)
                }
            }
        }

        Controls.ScrollView {
            anchors.fill: parent
            clip: true

            GridView {
                id: phraseGridView
                leftMargin: Kirigami.Units.largeSpacing
                rightMargin: Kirigami.Units.largeSpacing
                topMargin: Kirigami.Units.largeSpacing
                bottomMargin: Kirigami.Units.largeSpacing
                activeFocusOnTab: false
                keyNavigationEnabled: false
                readonly property real usableWidth: Math.max(200, width - leftMargin - rightMargin)
                cellWidth: Math.floor(usableWidth / typingRoot.gridCols)
                cellHeight: Math.round(Kirigami.Units.gridUnit * 5.4 * ((wingmate.settings && wingmate.settings.buttonScale) ? wingmate.settings.buttonScale : 1.0))
                model: typingRoot.displayedPhrases

                function focusCurrentTile() {
                    if (count <= 0) return
                    if (currentIndex < 0 || currentIndex >= count) currentIndex = 0
                    positionViewAtIndex(currentIndex, GridView.Contain)
                    if (currentItem && currentItem.tileButton) {
                        currentItem.tileButton.forceActiveFocus(Qt.TabFocusReason)
                    }
                }

                function openContextMenuForCurrent() {
                    const phrase = typingRoot.displayedPhrases[currentIndex]
                    if (!phrase) return
                    phraseContextMenu.targetPhrase = phrase
                    phraseContextMenu.popup(currentItem)
                }

                delegate: Item {
                    id: phraseDelegateRoot
                    required property int index
                    required property var modelData
                    readonly property alias tileButton: phraseButton
                    width: phraseGridView.cellWidth
                    height: phraseGridView.cellHeight
                    readonly property bool isGridCurrent: GridView.isCurrentItem && gridFocusScope.activeFocus

                    AacTileButton {
                        id: phraseButton
                        anchors.fill: parent
                        anchors.margins: Math.round(Kirigami.Units.smallSpacing / 2)
                        activeFocusOnTab: false
                        focusPolicy: Qt.ClickFocus
                        isSelected: phraseDelegateRoot.isGridCurrent || activeFocus
                        isScanned: typingRoot.scanningActive && (
                                       phraseDelegateRoot.index === typingRoot.currentScannedPhraseIndex
                                       || (typingRoot.scannedRowGroupIndex >= 0 && Math.floor(phraseDelegateRoot.index / typingRoot.gridCols) === typingRoot.scannedRowGroupIndex)
                                   )
                        labelText: phraseDelegateRoot.modelData.text || ""
                        spokenText: phraseDelegateRoot.modelData.name || phraseDelegateRoot.modelData.text || ""
                        imageSource: phraseDelegateRoot.modelData.imageUrl || ""
                        customBackgroundColor: phraseDelegateRoot.modelData.backgroundColor || ""
                        showLabel: !wingmate.settings || wingmate.settings.showLabels !== false
                        showSymbol: !wingmate.settings || wingmate.settings.showSymbols !== false
                        labelAtTop: !!(wingmate.settings && wingmate.settings.labelAtTop)
                        allowPreview: !typingRoot.editPhrasesMode
                        allowDwell: !typingRoot.editPhrasesMode
                        selectionKey: (typingRoot.editPhrasesMode && !typingRoot.isReadOnlyPage)
                                      ? "" : typingRoot.phraseSelectionKey(phraseDelegateRoot.modelData)
                        isDimmed: !!phraseDelegateRoot.modelData.isHidden
                        Accessible.description: isDimmed ? i18n("Hidden Phrase") : ""

                        onSelectionAccepted: {
                            phraseGridView.currentIndex = phraseDelegateRoot.index
                            if (typingRoot.editPhrasesMode && !typingRoot.isReadOnlyPage) {
                                phraseDialog.openForEdit(phraseDelegateRoot.modelData)
                            } else {
                                wingmate.activatePhrase(phraseDelegateRoot.modelData.id)
                            }
                        }

                        onPressAndHold: {
                            phraseContextMenu.targetPhrase = phraseDelegateRoot.modelData
                            phraseContextMenu.popup()
                        }

                        TapHandler {
                            acceptedButtons: Qt.RightButton
                            onTapped: {
                                phraseContextMenu.targetPhrase = phraseDelegateRoot.modelData
                                phraseContextMenu.popup()
                            }
                        }

                        Kirigami.Icon {
                            visible: typingRoot.editPhrasesMode && !typingRoot.isReadOnlyPage
                            source: phraseButton.isDimmed ? "object-hidden-symbolic" : "document-edit-symbolic"
                            color: phraseButton.fgColor
                            isMask: true
                            anchors.top: parent.top
                            anchors.right: parent.right
                            anchors.margins: Kirigami.Units.smallSpacing
                            width: Kirigami.Units.iconSizes.small
                            height: Kirigami.Units.iconSizes.small
                        }
                    }
                }
            }
        }
    }

    Kirigami.PlaceholderMessage {
        anchors.centerIn: parent
        width: parent.width - Kirigami.Units.gridUnit * 4
        visible: typingRoot.displayedPhrases.length === 0
        icon.name: typingRoot.searchQuery.length > 0 ? "edit-find-symbolic"
                   : typingRoot.selectedPage === "history" ? "view-history"
                   : "view-conversation-balloon"
        text: typingRoot.searchQuery.length > 0
              ? i18n("No matching phrases")
              : typingRoot.selectedPage === "history"
                ? i18n("No spoken history yet")
                : typingRoot.selectedPage === "likely"
                  ? i18n("Speak a few messages to see likely next suggestions")
                  : i18n("No saved phrases here yet")
        explanation: typingRoot.searchQuery.length === 0 && typingRoot.selectedPage === "all"
                     ? i18n("Save phrases you say often, or start typing in the message bar above.")
                     : ""
        helpfulAction: Kirigami.Action {
            visible: typingRoot.searchQuery.length === 0 && !typingRoot.isReadOnlyPage && !typingRoot.focusMode
            text: i18n("Add Phrase")
            icon.name: "list-add-symbolic"
            onTriggered: {
                typingRoot.canEditNow(function() {
                    phraseDialog.openForAdd(typingRoot.isCategorySelected ? typingRoot.selectedPage : "")
                })
            }
        }
    }
}
