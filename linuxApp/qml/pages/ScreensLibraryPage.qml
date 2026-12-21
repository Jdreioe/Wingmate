import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Dialogs
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../components"

Kirigami.Page {
    id: libPage
    title: i18n("Screens")
    padding: 0
    Kirigami.Theme.colorSet: Kirigami.Theme.View

    property var starterScreensDialog
    property var speechImportDialog
    property var editingAccessDialog
    property var appHost: null

    readonly property bool focusMode: appHost ? appHost.focusMode : false
    readonly property bool hasOpenDialog: newScreenDialog.opened
                                          || renameScreenDialog.opened
                                          || deleteScreenConfirm.opened

    property string pendingExportScreenId: ""
    property string pendingExportScreenName: ""
    property string pendingExportFormat: "obz"
    property var pendingDeleteScreen: null
    property var pendingRenameScreen: null
    property int scanIndex: 0
    // Key of the selected entry in newScreenTemplates.
    property string newScreenTemplate: "blank"
    readonly property var newScreenTemplates: [
        {
            key: "blank",
            label: i18n("Blank Grid"),
            defaultName: i18n("My Screen"),
            description: i18n("An empty grid with the rows and columns you choose.")
        },
        {
            key: "qwerty",
            label: i18n("QWERTY Keyboard"),
            defaultName: i18n("QWERTY Keyboard"),
            description: i18n("Lowercase, uppercase and numbers & symbols Pages in QWERTY order. Keys spell letter by letter below a row of Predictions, Delete and Say. Shift and 123 switch Pages.")
        },
        {
            key: "alphabetical",
            label: i18n("Alphabetical Keyboard"),
            defaultName: i18n("Alphabetical Keyboard"),
            description: i18n("Lowercase, uppercase and numbers & symbols Pages in A–Z order. Keys spell letter by letter below a row of Predictions, Delete and Say. Shift and 123 switch Pages.")
        },
        {
            key: "calculator",
            label: i18n("Calculator"),
            defaultName: i18n("Calculator"),
            description: i18n("Regular, Scientific and Engineering Pages linked by a mode row. Keys write a calculation into the Message, and Speak reads it aloud as math.")
        }
    ]
    readonly property var selectedNewScreenTemplate: newScreenTemplates.find(t => t.key === newScreenTemplate)

    /** Creates the chosen template as a new Screen; Wingmate opens it once the core has saved it. */
    function createNewScreen() {
        const name = newScreenName.text.trim() || selectedNewScreenTemplate.defaultName
        if (newScreenTemplate === "calculator") {
            wingmate.createCalculatorScreen(name)
        } else if (newScreenTemplate === "qwerty" || newScreenTemplate === "alphabetical") {
            wingmate.createKeyboardScreen(name, newScreenTemplate)
        } else {
            wingmate.createScreen(name, newScreenRows.value, newScreenCols.value, i18n("Home"))
        }
    }

    readonly property bool scanningEnabled: !!(wingmate.settings && wingmate.settings.scanningEnabled)
    readonly property string scanSelectKey: wingmate.normalizedScanSelectKey
    readonly property int scanIntervalMs: Math.max(400, Math.round(((wingmate.settings && wingmate.settings.scanAutoAdvanceSeconds) ? wingmate.settings.scanAutoAdvanceSeconds : 1.2) * 1000))
    readonly property int totalScanSlots: 1 + wingmate.screens.length // 0 = Typing switcher, 1..N = Screen cards
    // Rest mode stops scanning; resuming restarts it from the top.
    readonly property bool scanningActive: scanningEnabled
                                           && !wingmate.accessPaused
                                           && libPage.isCurrentPage
                                           && !libPage.hasOpenDialog
                                           && !(appHost && appHost.anyOverlayOpen)
                                           && totalScanSlots > 0

    function announceLibScan() {
        const lbl = scanIndex === 0
                    ? i18n("Typing")
                    : (wingmate.screens[scanIndex - 1] && wingmate.screens[scanIndex - 1].boardSet
                       ? wingmate.screens[scanIndex - 1].boardSet.name : "")
        if (lbl && lbl.length > 0) {
            libPage.Accessible.announce(lbl, Accessible.Polite)
            wingmate.announceScanCue(lbl)
        }
    }

    Timer {
        id: libScanTimer
        interval: libPage.scanIntervalMs
        repeat: true
        running: libPage.scanningActive
        onTriggered: {
            libPage.scanIndex = (libPage.scanIndex + 1) % libPage.totalScanSlots
            libPage.announceLibScan()
        }
    }

    onTotalScanSlotsChanged: if (scanIndex >= totalScanSlots) scanIndex = 0
    onScanningActiveChanged: if (scanningActive) { scanIndex = 0; announceLibScan() }

    Shortcut {
        sequence: libPage.scanSelectKey
        enabled: libPage.scanningActive
        onActivated: {
            if (libPage.scanIndex === 0) {
                if (libPage.appHost) libPage.appHost.openTypingWorkspace()
            } else {
                const s = wingmate.screens[libPage.scanIndex - 1]
                if (s && s.boardSet && libPage.appHost) {
                    libPage.appHost.openScreenPage(s.boardSet.id, s.boardSet.rootBoardId)
                }
            }
            libPage.scanIndex = 0
        }
    }

    Shortcut {
        sequence: "F9"
        enabled: libPage.scanningActive
        onActivated: {
            libScanTimer.restart()
            libPage.scanIndex = (libPage.scanIndex + 1) % libPage.totalScanSlots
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

    function openExportDialog(screenId, screenName, fmt) {
        pendingExportScreenId = screenId
        pendingExportScreenName = screenName || i18n("Screen")
        pendingExportFormat = fmt
        exportFileDialog.defaultSuffix = fmt
        exportFileDialog.currentFolder = wingmate.defaultExportFolderUrl()
        exportFileDialog.selectedFile = wingmate.defaultExportFileUrl(pendingExportScreenName, fmt)
        exportFileDialog.open()
    }

    // Single top header: Dwell- and switch-accessible Workspace Switcher inside Kirigami's globalToolBar!
    titleDelegate: RowLayout {
        spacing: Kirigami.Units.smallSpacing
        Controls.ButtonGroup { id: screensWsGroup; exclusive: true }
        Controls.ToolButton {
            id: libTypingWsBtn
            Controls.ButtonGroup.group: screensWsGroup
            text: i18n("Typing")
            icon.name: "input-keyboard-symbolic"
            checkable: true
            checked: false
            onClicked: if (libPage.appHost) libPage.appHost.openTypingWorkspace()
            Rectangle {
                anchors.fill: parent; anchors.margins: -3; radius: Kirigami.Units.cornerRadius + 2
                color: "transparent"; border.color: Kirigami.Theme.highlightColor; border.width: 4
                visible: libPage.scanningActive && libPage.scanIndex === 0
            }
            DwellArea { target: libTypingWsBtn }
        }
        Controls.ToolButton {
            id: libScreensWsBtn
            Controls.ButtonGroup.group: screensWsGroup
            text: i18n("Screens")
            icon.name: "view-grid-symbolic"
            checkable: true
            checked: true
            highlighted: true
            onClicked: if (libPage.appHost) libPage.appHost.openScreensWorkspace()
            DwellArea { target: libScreensWsBtn }
        }
    }

    actions: [
        Kirigami.Action {
            text: i18n("New Screen…")
            icon.name: "document-new-symbolic"
            visible: !libPage.focusMode
            displayHint: Kirigami.DisplayHint.KeepVisible
            onTriggered: {
                libPage.canEditNow(function() {
                    libPage.newScreenTemplate = "blank"
                    newScreenName.text = ""
                    newScreenDialog.open()
                })
            }
        },
        Kirigami.Action {
            text: i18n("Import")
            icon.name: "document-import-symbolic"
            visible: !libPage.focusMode
            Kirigami.Action {
                text: i18n("Import OBF / OBZ File…")
                icon.name: "document-import-symbolic"
                onTriggered: libPage.canEditNow(function() { importFileDialog.open() })
            }
            Kirigami.Action {
                text: i18n("Import Prepared Speech…")
                icon.name: "insert-text-symbolic"
                onTriggered: libPage.canEditNow(function() { libPage.speechImportDialog.open() })
            }
        },
        Kirigami.Action {
            text: i18n("Starter Vocabularies…")
            icon.name: "download-symbolic"
            visible: !libPage.focusMode
            onTriggered: libPage.canEditNow(function() { libPage.starterScreensDialog.open() })
        },
        Kirigami.Action {
            text: i18n("Call Mic Active")
            icon.name: "audio-input-microphone-symbolic"
            visible: wingmate.callAudioEnabled
            displayHint: Kirigami.DisplayHint.KeepVisible
            onTriggered: if (libPage.appHost) libPage.appHost.openCallMicMenu(null)
        },
        RestAction {},
        Kirigami.Action {
            text: i18n("Menu")
            icon.name: "application-menu-symbolic"
            displayHint: Kirigami.DisplayHint.IconOnly | Kirigami.DisplayHint.KeepVisible
            onTriggered: if (libPage.appHost) libPage.appHost.openAppMenu(null)
        }
    ]

    FileDialog {
        id: importFileDialog
        title: i18n("Import Screen (OBF, OBZ, or Gridset)")
        nameFilters: [i18n("AAC Screen Packages (*.obz *.obf *.gridset *.json)"), i18n("All files (*)")]
        onAccepted: wingmate.importScreenFile(selectedFile.toString())
    }

    FileDialog {
        id: exportFileDialog
        fileMode: FileDialog.SaveFile
        defaultSuffix: "obz"
        title: libPage.pendingExportFormat === "pdf" ? i18n("Export Printable PDF — %1", libPage.pendingExportScreenName)
             : libPage.pendingExportFormat === "gridset" ? i18n("Export Grid 3 Gridset — %1", libPage.pendingExportScreenName)
             : i18n("Export OBZ Vocabulary Package — %1", libPage.pendingExportScreenName)
        nameFilters: libPage.pendingExportFormat === "pdf" ? [i18n("PDF Document (*.pdf)")]
                   : libPage.pendingExportFormat === "gridset" ? [i18n("Gridset (*.gridset)")]
                   : [i18n("Open Board Archive (*.obz)")]
        onAccepted: {
            const p = selectedFile.toString()
            if (libPage.pendingExportFormat === "pdf") {
                wingmate.exportScreenPdf(libPage.pendingExportScreenId, libPage.pendingExportScreenName, p)
            } else if (libPage.pendingExportFormat === "gridset") {
                wingmate.exportScreenGridset(libPage.pendingExportScreenId, p)
            } else {
                wingmate.exportScreenObz(libPage.pendingExportScreenId, p)
            }
        }
    }

    FormDialog {
        id: newScreenDialog
        objectName: "newScreenDialog"
        title: i18n("Create New Screen")
        standardButtons: Controls.Dialog.Ok | Controls.Dialog.Cancel
        onOpened: newScreenName.forceActiveFocus()
        onAccepted: {
            libPage.createNewScreen()
            newScreenName.text = ""
        }

        FormCard.FormTextFieldDelegate {
            id: newScreenName
            label: i18n("Screen name")
            placeholderText: libPage.newScreenTemplate === "blank"
                             ? i18n("e.g. Core Vocabulary")
                             : libPage.selectedNewScreenTemplate.defaultName
            onAccepted: newScreenDialog.accept()
        }
        FormCard.FormDelegateSeparator {}
        Repeater {
            model: libPage.newScreenTemplates
            delegate: FormCard.FormRadioDelegate {
                id: templateOption
                required property var modelData
                objectName: "newScreenTemplate-" + modelData.key
                text: modelData.label
                description: modelData.description
                checked: libPage.newScreenTemplate === modelData.key
                // Dwell emits clicked() without toggling, so select from the click itself.
                onClicked: libPage.newScreenTemplate = modelData.key
                DwellArea { target: templateOption }
            }
        }
        FormCard.FormDelegateSeparator { visible: libPage.newScreenTemplate === "blank" }
        FormCard.FormSpinBoxDelegate {
            id: newScreenRows
            visible: libPage.newScreenTemplate === "blank"
            label: i18n("Grid rows")
            from: 1; to: 12; value: 4
        }
        FormCard.FormDelegateSeparator { visible: libPage.newScreenTemplate === "blank" }
        FormCard.FormSpinBoxDelegate {
            id: newScreenCols
            visible: libPage.newScreenTemplate === "blank"
            label: i18n("Grid columns")
            from: 1; to: 12; value: 4
        }
    }

    FormDialog {
        id: renameScreenDialog
        title: i18n("Rename Screen")
        standardButtons: Controls.Dialog.Ok | Controls.Dialog.Cancel
        onOpened: {
            const okBtn = standardButton(Controls.Dialog.Ok)
            if (okBtn) okBtn.enabled = Qt.binding(() => renameScreenField.text.trim().length > 0)
            renameScreenField.forceActiveFocus()
        }
        onAccepted: {
            const name = renameScreenField.text.trim()
            if (name.length > 0 && libPage.pendingRenameScreen && libPage.pendingRenameScreen.id) {
                wingmate.renameScreen(libPage.pendingRenameScreen.id, name)
            }
            libPage.pendingRenameScreen = null
        }
        FormCard.FormTextFieldDelegate {
            id: renameScreenField
            label: i18n("Screen name")
            onAccepted: if (text.trim().length > 0) renameScreenDialog.accept()
        }
    }

    Kirigami.PromptDialog {
        id: deleteScreenConfirm
        title: i18n("Delete Screen?")
        subtitle: libPage.pendingDeleteScreen ? i18n("Permanently delete \"%1\" and all of its pages?", libPage.pendingDeleteScreen.name || i18n("Untitled Screen")) : ""
        standardButtons: Kirigami.Dialog.NoButton
        RowLayout {
            Layout.fillWidth: true
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: delScreenCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                onClicked: {
                    libPage.pendingDeleteScreen = null
                    deleteScreenConfirm.close()
                }
                DwellArea { target: delScreenCancelBtn }
            }
            Controls.Button {
                id: delScreenConfirmBtn
                text: i18n("Delete Screen")
                icon.name: "edit-delete-symbolic"
                onClicked: {
                    if (libPage.pendingDeleteScreen && libPage.pendingDeleteScreen.id) {
                        wingmate.deleteScreen(libPage.pendingDeleteScreen.id)
                    }
                    libPage.pendingDeleteScreen = null
                    deleteScreenConfirm.close()
                }
                DwellArea { target: delScreenConfirmBtn }
            }
        }
    }

    Controls.ScrollView {
        anchors.fill: parent
        visible: wingmate.screens.length > 0
        clip: true
        contentWidth: availableWidth

        Item {
            width: parent.width
            implicitHeight: cardsLayout.implicitHeight + Kirigami.Units.largeSpacing * 2

            Kirigami.CardsLayout {
                id: cardsLayout
                anchors {
                    left: parent.left
                    right: parent.right
                    top: parent.top
                    margins: Kirigami.Units.largeSpacing
                }
                maximumColumns: 4
                minimumColumnWidth: Kirigami.Units.gridUnit * 14
                maximumColumnWidth: Kirigami.Units.gridUnit * 22

                Repeater {
                    model: wingmate.screens
                    delegate: Kirigami.Card {
                        id: screenCard
                        required property int index
                        required property var modelData
                        readonly property var bs: modelData.boardSet || {}
                        readonly property int pCount: modelData.pageCount || 1

                        readonly property string conflictNotice: wingmate.folderConnected && modelData.syncConflict
                                                                 ? i18n("Sync conflict. Both copies kept.") : ""
                        Accessible.description: conflictNotice
                        showClickFeedback: true
                        activeFocusOnTab: true
                        Accessible.name: i18np("%2, 1 page", "%2, %1 pages", pCount, bs.name || i18n("Untitled Screen"))
                        onClicked: if (libPage.appHost) libPage.appHost.openScreenPage(bs.id, bs.rootBoardId)

                        Rectangle {
                            anchors.fill: parent
                            anchors.margins: -3
                            radius: Kirigami.Units.cornerRadius + 2
                            color: "transparent"
                            border.color: Kirigami.Theme.highlightColor
                            border.width: 4
                            z: 50
                            visible: libPage.scanningActive && libPage.scanIndex === (screenCard.index + 1)
                        }

                        DwellArea { target: screenCard }

                        banner {
                            title: bs.name || i18n("Untitled Screen")
                            titleIcon: bs.isLocked ? "object-locked-symbolic" : "view-grid-symbolic"
                        }

                        contentItem: Controls.Label {
                            readonly property string pageCountText: screenCard.bs.isLocked
                                  ? i18np("1 page · Locked", "%1 pages · Locked", screenCard.pCount)
                                  : i18np("1 page", "%1 pages", screenCard.pCount)
                            text: screenCard.conflictNotice ? pageCountText + "\n" + screenCard.conflictNotice : pageCountText
                            wrapMode: Text.WordWrap
                            opacity: 0.72
                        }

                        actions: [
                            Kirigami.Action {
                                text: i18n("Open")
                                icon.name: "document-open-symbolic"
                                onTriggered: if (libPage.appHost) libPage.appHost.openScreenPage(screenCard.bs.id, screenCard.bs.rootBoardId)
                            },
                            Kirigami.Action {
                                text: i18n("Rename…")
                                icon.name: "edit-rename"
                                enabled: !screenCard.bs.isLocked
                                displayHint: Kirigami.DisplayHint.AlwaysHide
                                onTriggered: {
                                    const target = screenCard.bs
                                    libPage.canEditNow(function() {
                                        libPage.pendingRenameScreen = target
                                        renameScreenField.text = target.name || ""
                                        renameScreenDialog.open()
                                    })
                                }
                            },
                            Kirigami.Action {
                                text: i18n("Edit Speech…")
                                icon.name: "document-edit"
                                visible: screenCard.modelData.isSpeech === true
                                enabled: !screenCard.bs.isLocked
                                displayHint: Kirigami.DisplayHint.AlwaysHide
                                onTriggered: {
                                    const id = screenCard.bs.id
                                    libPage.canEditNow(function() { wingmate.loadSpeechSource(id) })
                                }
                            },
                            Kirigami.Action {
                                text: screenCard.bs.isLocked ? i18n("Unlock Screen") : i18n("Lock Screen")
                                icon.name: screenCard.bs.isLocked ? "object-unlocked-symbolic" : "object-locked-symbolic"
                                displayHint: Kirigami.DisplayHint.AlwaysHide
                                onTriggered: {
                                    const id = screenCard.bs.id
                                    libPage.canEditNow(function() { wingmate.toggleScreenLock(id) })
                                }
                            },
                            Kirigami.Action {
                                text: i18n("Duplicate Screen")
                                icon.name: "edit-copy-symbolic"
                                displayHint: Kirigami.DisplayHint.AlwaysHide
                                onTriggered: {
                                    const id = screenCard.bs.id
                                    libPage.canEditNow(function() { wingmate.duplicateScreen(id) })
                                }
                            },
                            Kirigami.Action {
                                text: i18n("Export OBZ Package (.obz)…")
                                icon.name: "document-export-symbolic"
                                displayHint: Kirigami.DisplayHint.AlwaysHide
                                onTriggered: libPage.openExportDialog(screenCard.bs.id, screenCard.bs.name, "obz")
                            },
                            Kirigami.Action {
                                text: i18n("Export Grid 3 Gridset (.gridset)…")
                                icon.name: "document-export-symbolic"
                                displayHint: Kirigami.DisplayHint.AlwaysHide
                                onTriggered: libPage.openExportDialog(screenCard.bs.id, screenCard.bs.name, "gridset")
                            },
                            Kirigami.Action {
                                text: i18n("Export Printable PDF (.pdf)…")
                                icon.name: "application-pdf"
                                displayHint: Kirigami.DisplayHint.AlwaysHide
                                onTriggered: libPage.openExportDialog(screenCard.bs.id, screenCard.bs.name, "pdf")
                            },
                            Kirigami.Action {
                                text: i18n("Delete Screen…")
                                icon.name: "edit-delete-symbolic"
                                enabled: !screenCard.bs.isLocked
                                displayHint: Kirigami.DisplayHint.AlwaysHide
                                onTriggered: {
                                    const target = screenCard.bs
                                    libPage.canEditNow(function() {
                                        libPage.pendingDeleteScreen = target
                                        deleteScreenConfirm.open()
                                    })
                                }
                            }
                        ]
                    }
                }
            }
        }
    }

    Kirigami.PlaceholderMessage {
        anchors.centerIn: parent
        width: parent.width - Kirigami.Units.gridUnit * 4
        visible: wingmate.screens.length === 0
        icon.name: "view-grid-symbolic"
        text: i18n("No Screens yet")
        explanation: i18n("Download a Starter Vocabulary with ARASAAC symbols, import an OBF/OBZ file, or create a new Screen.")
        helpfulAction: Kirigami.Action {
            text: i18n("Browse Starter Vocabularies")
            icon.name: "download-symbolic"
            onTriggered: libPage.canEditNow(function() { libPage.starterScreensDialog.open() })
        }
    }
}
