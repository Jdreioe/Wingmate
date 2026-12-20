import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import QtQuick.Dialogs
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.settings as KirigamiSettings

import "components"
import "pages"
import "dialogs"

Kirigami.ApplicationWindow {
    id: root
    readonly property var activePage: pageStack.currentItem
    // Message bar controls on the current page; shortcuts may only run these.
    readonly property var activeMessageBarActions: (activePage && activePage.messageBarActions) ? activePage.messageBarActions : []
    title: (activePage && activePage.title ? activePage.title + " — " : "") + i18n("Wingmate")
    width: 1180
    height: 760
    minimumWidth: 640
    minimumHeight: 500
    visible: !startHidden

    property string currentWorkspace: "typing" // "typing" | "screens"
    property bool focusMode: false
    property int preFocusVisibility: Window.Windowed
    property bool partnerWindowOpen: false
    property bool welcomeChecked: false
    property bool startupDestinationApplied: false
    property bool startupScreenMissing: false
    property bool startupMissingNoticeShown: false
    property var afterScreenEdit: null

    readonly property bool anyModalOpen: editDecision.visible
                                         || welcomeDialog.opened
                                         || editingAccessDialog.opened
                                         || symbolSearchDialog.opened
                                         || wordFinderDialog.opened
                                         || starterScreensDialog.opened
                                         || speechImportDialog.opened
                                         || startFreshConfirm.opened

    readonly property bool anyOverlayOpen: anyModalOpen
                                           || !!(settingsView.configViewItem)
                                           || !!(activePage && activePage.hasOpenDialog === true)

    // Fluent WinUI 3 controls use a fixed font size. The Windows build sets the application
    // font from the system text size, so give it to every window's controls too.
    readonly property bool fluentStyle: Kirigami.Settings.style === "FluentWinUI3"
    Binding { target: root; property: "font"; value: Application.font; when: root.fluentStyle }
    Binding {
        target: settingsView.configViewItem
        property: "font"
        value: Application.font
        when: root.fluentStyle && !!settingsView.configViewItem
    }

    readonly property bool activePageSearchOpen: !!(activePage && activePage.searchVisible === true)
    readonly property bool activePageInScanGroup: !!(activePage && activePage.scanningActive === true && activePage.scanInGroup === true)

    Binding {
        target: wingmate
        property: "folderPaused"
        value: wingmate.editingScreen || (root.currentWorkspace === "screens" && !!(root.activePage &&
               (root.activePage.editMode === true || root.activePage.hasOpenDialog === true)))
    }

    Timer {
        id: pushChanges
        interval: 1500
        onTriggered: {
            if (wingmate.folderSyncing) restart()
            else wingmate.refreshFolder()
        }
    }

    function checkFolder() {
        if (wingmate.syncConnected && !pushChanges.running) wingmate.refreshFolder()
    }

    Timer {
        interval: 45000
        running: root.currentWorkspace === "screens" && wingmate.syncConnected
        repeat: true
        onTriggered: root.checkFolder()
    }

    onActiveChanged: if (active) checkFolder()

    // The Focus Mode button mirrors this; page toolbars use their own RestAction.
    RestAction { id: restAction }

    // Any page, workspace or Focus Mode change starts input timing fresh.
    onActivePageChanged: wingmate.resetAccessInput()
    onFocusModeChanged: wingmate.resetAccessInput()

    function maybeShowWelcome() {
        if (wingmate.bootstrapped && root.visible && !root.welcomeChecked) {
            root.welcomeChecked = true
            if (wingmate.settings && wingmate.settings.welcomeFlowCompleted === false && !welcomeDialog.opened) {
                welcomeDialog.open()
            }
        }
    }

    // One launch decision per process, after startup state is loaded and onboarding is done.
    // Raising this window later must not run it again.
    function applyStartupDestination() {
        if (root.startupDestinationApplied || !wingmate.bootstrapped) return
        if (wingmate.settings && wingmate.settings.welcomeFlowCompleted === false) return
        root.startupDestinationApplied = true
        const dest = wingmate.startupDestination()
        if (dest.workspace === "screen" && dest.screenId) {
            root.openScreenPage(dest.screenId, dest.rootBoardId || "")
            return
        }
        if (dest.workspace === "library") {
            root.openScreensWorkspace()
            if (dest.missing) root.noteMissingStartupScreen()
        }
    }

    function noteMissingStartupScreen() {
        root.startupScreenMissing = true
        root.offerStartupScreenChange()
    }

    function offerStartupScreenChange() {
        if (!root.startupScreenMissing || root.startupMissingNoticeShown || !root.visible) return
        root.startupMissingNoticeShown = true
        root.showPassiveNotification(
            i18n("The Screen chosen for startup is no longer available."),
            "long",
            i18n("Change"),
            function() { root.openSettingsModule("general") }
        )
    }

    onVisibleChanged: {
        maybeShowWelcome()
        if (visible) offerStartupScreenChange()
    }

    Component.onCompleted: Qt.callLater(function() { root.applyStartupDestination() })

    // Every way out of the editor resumes its original navigation only on success.
    function deferScreenExit(resume) {
        if (!wingmate.editingScreen) return false
        if (!afterScreenEdit && !wingmate.changingScreenEdit) {
            afterScreenEdit = resume
            if (activePage && typeof activePage.flushScreenEdit === "function") {
                activePage.flushScreenEdit()
            }
            wingmate.finishScreenEdit("check")
        }
        return true
    }

    onClosing: function(close) {
        if (deferScreenExit(function() { root.close() })) {
            close.accepted = false
            return
        }
        if (!wingmate.quitting && hasSystemTray && wingmate.hideToTrayOnClose) {
            close.accepted = false
            root.hide()
            wingmate.notifyWindowHiddenToTray()
        }
    }

    function announceAndNotify(msg, duration, actionText, actionCb) {
        if (msg && msg.length > 0 && root.contentItem) {
            root.contentItem.Accessible.announce(msg, Accessible.Polite)
        }
        if (actionText && actionCb) {
            root.showPassiveNotification(msg, duration || "long", actionText, actionCb)
        } else {
            root.showPassiveNotification(msg)
        }
    }

    Kirigami.PagePool {
        id: workspacePool
    }

    pageStack {
        initialPage: workspacePool.loadPageWithProperties(Qt.resolvedUrl("pages/TypingPage.qml"), {
            symbolSearchDialog: symbolSearchDialog,
            editingAccessDialog: editingAccessDialog,
            appHost: root
        })
        columnView.interactive: !wingmate.editingScreen
        columnView.columnResizeMode: Kirigami.ColumnView.SingleColumn
        globalToolBar {
            style: root.focusMode
                   ? Kirigami.ApplicationHeaderStyle.None
                   : Kirigami.ApplicationHeaderStyle.ToolBar
            showNavigationButtons: pageStack.depth > 1
                                   ? Kirigami.ApplicationHeaderStyle.ShowBackButton
                                   : Kirigami.ApplicationHeaderStyle.NoNavigationButtons
        }
    }

    function setFocusMode(enabled) {
        if (focusMode === enabled) return
        focusMode = enabled
        if (enabled) {
            preFocusVisibility = (root.visibility === Window.Maximized) ? Window.Maximized : Window.Windowed
            root.showFullScreen()
            root.announceAndNotify(i18n("Focus mode active — press Esc or F11 to restore"))
        } else {
            if (preFocusVisibility === Window.Maximized) {
                root.showMaximized()
            } else {
                root.showNormal()
            }
        }
    }

    function openTypingWorkspace() {
        if (deferScreenExit(function() { root.openTypingWorkspace() })) return
        currentWorkspace = "typing"
        const page = workspacePool.loadPageWithProperties(Qt.resolvedUrl("pages/TypingPage.qml"), {
            symbolSearchDialog: symbolSearchDialog,
            editingAccessDialog: editingAccessDialog,
            appHost: root
        })
        if (pageStack.currentItem !== page) {
            pageStack.clear()
            pageStack.push(page)
        }
    }

    function openScreensWorkspace() {
        if (deferScreenExit(function() { root.openScreensWorkspace() })) return
        currentWorkspace = "screens"
        const page = workspacePool.loadPageWithProperties(Qt.resolvedUrl("pages/ScreensLibraryPage.qml"), {
            starterScreensDialog: starterScreensDialog,
            speechImportDialog: speechImportDialog,
            editingAccessDialog: editingAccessDialog,
            appHost: root
        })
        if (pageStack.currentItem !== page) {
            pageStack.clear()
            pageStack.push(page)
        }
    }

    function openScreenPage(screenId, rootBoardId) {
        if (deferScreenExit(function() { root.openScreenPage(screenId, rootBoardId) })) return
        wingmate.openScreen(screenId, rootBoardId)
        if (currentWorkspace !== "screens") {
            openScreensWorkspace()
        }
        while (pageStack.depth > 1) {
            pageStack.pop()
        }
        pageStack.push(Qt.resolvedUrl("pages/ActiveScreenPage.qml"), {
            ownedScreenId: screenId,
            symbolSearchDialog: symbolSearchDialog,
            wordFinderDialog: wordFinderDialog,
            editingAccessDialog: editingAccessDialog,
            appHost: root
        })
    }

    function switchExistingSettingsModule(cfgWin: var, moduleId: string): bool {
        if (cfgWin && typeof cfgWin.openModule === "function" && typeof cfgWin.getModuleByName === "function") {
            const mod = cfgWin.getModuleByName(moduleId)
            if (mod) {
                cfgWin.openModule(mod)
                if (typeof cfgWin.requestActivate === "function") {
                    cfgWin.requestActivate()
                }
                return true
            }
        }
        return false
    }

    function openSettingsModule(moduleId) {
        if (!moduleId || moduleId === "speech") {
            moduleId = wingmate.speechAvailable ? "speech" : "display"
        }
        if (switchExistingSettingsModule(settingsView.configViewItem, moduleId)) {
            return
        }
        settingsView.open(moduleId)
    }

    function openAppMenu(anchorItem) {
        if (anchorItem) {
            appMenu.popup(anchorItem, 0, anchorItem.height)
        } else {
            appMenu.popup()
        }
    }

    function openCallMicMenu(anchorItem) {
        if (anchorItem) {
            callMicMenu.popup(anchorItem, 0, anchorItem.height)
        } else {
            callMicMenu.popup()
        }
    }

    Controls.Dialog {
        id: editDecision
        objectName: "screenEditDecision"
        width: Math.min(360, root.width - 40)
        anchors.centerIn: parent
        modal: true
        title: i18n("Save changes to this Screen?")
        onRejected: root.afterScreenEdit = null
        contentItem: ColumnLayout {
            Controls.Button {
                objectName: "saveScreenChangesBtn"
                enabled: (!wingmate.editingAccess || !wingmate.editingAccess.enabled || wingmate.editingAccess.unlocked)
                         && !(root.activePage && root.activePage.activeScreenLocked === true)
                text: i18n("Save changes")
                icon.name: "document-save"
                Layout.fillWidth: true
                onClicked: {
                    editDecision.close()
                    wingmate.finishScreenEdit("save")
                }
                DwellArea {}
            }
            Controls.Button {
                objectName: "discardScreenChangesBtn"
                text: i18n("Discard")
                icon.name: "edit-delete"
                Layout.fillWidth: true
                onClicked: {
                    editDecision.close()
                    wingmate.finishScreenEdit("discard")
                }
                DwellArea {}
            }
            Controls.Button {
                objectName: "continueScreenEditingBtn"
                text: i18n("Continue editing")
                icon.name: "document-edit"
                Layout.fillWidth: true
                onClicked: editDecision.reject()
                DwellArea {}
            }
        }
    }

    // Shared dialogs
    WelcomeDialog {
        id: welcomeDialog
        objectName: "welcomeDialog"
    }
    EditingAccessDialog { id: editingAccessDialog }
    SymbolSearchDialog { id: symbolSearchDialog }
    WordFinderDialog { id: wordFinderDialog }
    StarterScreensDialog { id: starterScreensDialog }
    SpeechImportDialog { id: speechImportDialog }

    Kirigami.PromptDialog {
        id: startFreshConfirm
        title: i18n("Start With a Fresh Workspace?")
        subtitle: i18n("This clears any temporary draft and starts empty so you can save new data. Your unreadable data file stays preserved at %1.", wingmate.corruptStoragePath)
        standardButtons: Kirigami.Dialog.NoButton
        RowLayout {
            Layout.fillWidth: true
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: startFreshCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                onClicked: startFreshConfirm.close()
                DwellArea { target: startFreshCancelBtn }
            }
            Controls.Button {
                id: startFreshOkBtn
                text: i18n("Start Fresh")
                icon.name: "document-new-symbolic"
                onClicked: {
                    startFreshConfirm.close()
                    wingmate.acknowledgeCorruptStorage()
                }
                DwellArea { target: startFreshOkBtn }
            }
        }
    }

    FittedMenu {
        id: callMicMenu
        Controls.MenuItem {
            text: i18n("Turn Off Call Virtual Mic")
            icon.name: "microphone-sensitivity-muted-symbolic"
            onTriggered: wingmate.setCallAudioEnabled(false)
        }
        Controls.MenuItem {
            text: i18n("Speech & Call Audio Settings…")
            icon.name: "audio-speakers-symbolic"
            onTriggered: root.openSettingsModule("speech")
        }
    }

    FileDialog {
        id: audioFile
        title: i18n("Save Audio")
        fileMode: FileDialog.SaveFile
        defaultSuffix: "wav"
        nameFilters: [i18n("WAV audio (*.wav)")]
        onAccepted: wingmate.saveAudio(selectedFile)
        onRejected: wingmate.cancelAudioExport()
    }

    Controls.Dialog {
        id: cloudExport
        width: Math.min(420, root.width - 40)
        property string provider
        anchors.centerIn: parent
        modal: true
        title: i18n("Use cloud speech?")
        standardButtons: Controls.Dialog.Ok | Controls.Dialog.Cancel
        contentItem: Controls.Label {
            wrapMode: Text.Wrap
            text: i18n("Saving audio sends the spoken text of unrecorded parts to %1 for synthesis. Your provider may charge for this. Recordings stay on this device.", cloudExport.provider)
        }
        onAccepted: audioFile.open()
        onRejected: wingmate.cancelAudioExport()
    }

    Controls.Dialog {
        id: shareAudio
        anchors.centerIn: parent
        title: i18n("Share Audio")
        modal: true
        width: Math.min(480, root.width - 40)
        height: Math.min(420, root.height - 40)
        standardButtons: Controls.Dialog.Close
        onClosed: shareLoader.sourceComponent = null
        contentItem: Loader {
            id: shareLoader
            readonly property var alternatives: item
            Connections {
                target: shareLoader.item
                ignoreUnknownSignals: true
                function onFinished(output, error, message) {
                    shareAudio.close()
                    if (error) root.announceAndNotify(i18n("Could not share the saved audio."))
                }
            }
        }
        function offer(file) {
            // Purpose is optional. Only hand off the saved file on an explicit Share.
            const view = Qt.createComponent("org.kde.purpose", "AlternativesView")
            if (view.status !== Component.Ready) {
                root.announceAndNotify(i18n("Audio saved."))
                return
            }
            root.announceAndNotify(i18n("Audio saved."), "long", i18n("Share…"), function() {
                shareLoader.sourceComponent = view
                shareLoader.alternatives.pluginType = "Export"
                shareLoader.alternatives.inputData = { urls: [file.toString()], mimeType: "audio/x-wav" }
                shareAudio.open()
            })
        }
    }

    onPartnerWindowOpenChanged: partnerMenuItem.checked = partnerWindowOpen

    FittedMenu {
        id: appMenu
        objectName: "appMenu"
        Controls.MenuItem {
            objectName: "saveAudioMenuItem"
            visible: wingmate.speechAvailable
            height: visible ? implicitHeight : 0
            text: wingmate.exportingAudio ? i18n("Cancel Audio Export") : i18n("Save Audio…")
            icon.name: wingmate.exportingAudio ? "process-stop" : "document-save-as"
            enabled: wingmate.exportingAudio || (wingmate.session.activeText || "").trim().length > 0
            onTriggered: wingmate.exportingAudio ? wingmate.cancelAudioExport() : wingmate.prepareAudioExport()
        }
        Controls.MenuItem {
            id: partnerMenuItem
            text: i18n("Partner Display")
            icon.name: "view-presentation-symbolic"
            checkable: true
            checked: root.partnerWindowOpen
            onTriggered: root.partnerWindowOpen = checked
        }
        Controls.MenuItem {
            visible: wingmate.callAudioAvailable
            height: visible ? implicitHeight : 0
            text: wingmate.callAudioEnabled ? i18n("Disable Call Virtual Mic") : i18n("Enable Call Virtual Mic")
            icon.name: "audio-input-microphone-symbolic"
            enabled: !wingmate.callAudioBusy
            onTriggered: wingmate.setCallAudioEnabled(!wingmate.callAudioEnabled)
        }
        Controls.MenuItem {
            text: i18n("Focus Mode (Full Screen)")
            icon.name: "view-fullscreen-symbolic"
            onTriggered: root.setFocusMode(true)
        }
        Controls.MenuSeparator {}
        Controls.MenuItem {
            text: i18n("Editing Access Lock…")
            icon.name: (wingmate.editingAccess && wingmate.editingAccess.enabled && !wingmate.editingAccess.unlocked)
                       ? "object-locked-symbolic" : "object-unlocked-symbolic"
            onTriggered: editingAccessDialog.open()
        }
        Controls.MenuItem {
            text: i18n("Configure Wingmate…")
            icon.name: "configure-symbolic"
            onTriggered: root.openSettingsModule("speech")
        }
        Controls.MenuSeparator {}
        Controls.MenuItem {
            text: i18n("About Wingmate")
            icon.name: "help-about-symbolic"
            onTriggered: root.openSettingsModule("about")
        }
        Controls.MenuItem {
            text: i18n("Quit")
            icon.name: "application-exit"
            onTriggered: wingmate.requestQuit()
        }
    }

    PartnerDisplayWindow {
        id: partnerWindow
        visible: root.partnerWindowOpen
        onClosing: root.partnerWindowOpen = false
    }

    // Official KDE Plasma 6 Settings Window (KirigamiAddons ConfigurationView)
    KirigamiSettings.ConfigurationView {
        id: settingsView
        objectName: "settingsView"
        window: root
        title: i18n("Configure Wingmate")

        modules: [
            KirigamiSettings.ConfigurationModule {
                moduleId: "speech"
                visible: wingmate.speechAvailable
                text: i18n("Speech")
                icon.name: "audio-speakers-symbolic"
                category: i18n("Communication")
                keywords: ["speech", "voice", "tts", "system", "elevenlabs", "azure", "google", "rate", "policy", "pipewire", "call", "mic"]
                page: () => Qt.createComponent(Qt.resolvedUrl("pages/settings/SpeechSettingsTab.qml"))
                initialProperties: () => ({
                    openModuleCallback: function(id) { root.openSettingsModule(id) }
                })
            },
            KirigamiSettings.ConfigurationModule {
                moduleId: "display"
                text: i18n("Display")
                icon.name: "dialog-text-and-font-symbolic"
                category: i18n("Communication")
                keywords: ["display", "layout", "grid", "columns", "labels", "symbols", "contrast", "fitzgerald", "language", "text", "size", "button"]
                page: () => Qt.createComponent(Qt.resolvedUrl("pages/settings/DisplaySettingsTab.qml"))
            },
            KirigamiSettings.ConfigurationModule {
                moduleId: "pronunciation"
                visible: wingmate.speechAvailable
                text: i18n("Pronunciation")
                icon.name: "accessories-dictionary-symbolic"
                category: i18n("Communication")
                keywords: ["pronunciation", "dictionary", "phoneme", "alias", "ipa", "words", "acronyms"]
                page: () => Qt.createComponent(Qt.resolvedUrl("pages/settings/PronunciationSettingsTab.qml"))
            },
            KirigamiSettings.ConfigurationModule {
                moduleId: "accessibility"
                text: i18n("Accessibility")
                icon.name: "preferences-desktop-accessibility-symbolic"
                category: i18n("Access & Data")
                keywords: ["accessibility", "dwell", "hover", "tremor", "highlight", "sound", "pin", "editing", "lock", "rest", "pause", "select", "key"]
                page: () => Qt.createComponent(Qt.resolvedUrl("pages/settings/AccessibilitySettingsTab.qml"))
            },
            KirigamiSettings.ConfigurationModule {
                moduleId: "sync"
                text: i18n("Sync, Backup & Restore")
                icon.name: "folder-sync-symbolic"
                category: i18n("Access & Data")
                keywords: ["sync", "folder", "backup", "restore", "export", "import", "wingmate-backup", "obz", "gridset", "local"]
                page: () => Qt.createComponent(Qt.resolvedUrl("pages/settings/SyncBackupSettingsTab.qml"))
            },
            KirigamiSettings.ConfigurationModule {
                moduleId: "privacy"
                text: i18n("Privacy")
                icon.name: "security-high-symbolic"
                category: i18n("Access & Data")
                keywords: ["privacy", "history", "likely next", "clear", "local-first", "secrets"]
                page: () => Qt.createComponent(Qt.resolvedUrl("pages/settings/PrivacySettingsTab.qml"))
            },
            KirigamiSettings.ConfigurationModule {
                moduleId: "general"
                text: i18n("Desktop Integration")
                icon.name: "configure-symbolic"
                category: i18n("Desktop")
                keywords: wingmate.plasmaAvailable
                          ? ["kde", "plasma", "krunner", "dbus", "launcher", "shortcuts", "welcome", "startup", "typing", "screen"]
                          : ["shortcuts", "welcome", "startup", "typing", "screen"]
                page: () => Qt.createComponent(Qt.resolvedUrl("pages/settings/GeneralKdeSettingsTab.qml"))
            },
            KirigamiSettings.ConfigurationModule {
                moduleId: "about"
                text: i18n("About Wingmate")
                icon.name: "help-about-symbolic"
                category: i18n("About")
                searchable: false
                page: () => Qt.createComponent("org.kde.kirigamiaddons.formcard", "AboutPage")
                initialProperties: () => ({
                    aboutData: wingmateAboutData
                })
            },
            KirigamiSettings.ConfigurationModule {
                moduleId: "aboutkde"
                text: i18n("About KDE")
                icon.name: "kde-symbolic"
                category: i18n("About")
                searchable: false
                page: () => Qt.createComponent("org.kde.kirigamiaddons.formcard", "AboutKDEPage")
            }
        ]
    }

    Connections {
        target: wingmate.previews
        function onWarningChanged() {
            if (wingmate.previews.warning) root.announceAndNotify(wingmate.previews.warning)
        }
    }

    Connections {
        target: wingmate
        function onQuitRequested() {
            root.show()
            root.raise()
            root.deferScreenExit(function() { wingmate.requestQuit() })
        }
        function onScreenEditDecisionNeeded() { editDecision.open() }
        function onScreenEditFinished(success) {
            const resume = root.afterScreenEdit
            root.afterScreenEdit = null
            if (success && resume) resume()
        }
        function onAudioExportReady(provider) {
            audioFile.selectedFile = wingmate.defaultExportFileUrl("Wingmate", "wav")
            if (provider.length) {
                cloudExport.provider = provider
                cloudExport.open()
            } else audioFile.open()
        }
        function onAudioSaved(destination) { shareAudio.offer(destination) }
        function onTypingWorkspaceRequested() { root.openTypingWorkspace() }
        function onScreenEdited() {
            if (wingmate.syncConnected || wingmate.folderSyncing) pushChanges.restart()
        }
        function onFolderPausedChanged() {
            if (!wingmate.folderPaused && wingmate.syncConnected) pushChanges.restart()
        }
        function onActiveBoardChanged() {
            if (!wingmate.activeScreenId && wingmate.folderStatus === "Deferred") root.checkFolder()
        }
        function onPartnerDisplayRequested() {
            // Do not call requestActivate() so Partner Display never steals keyboard focus from the composer
            root.partnerWindowOpen = true
            partnerWindow.raise()
        }
        function onScreenCreated(screenId, rootBoardId) {
            root.openScreenPage(screenId, rootBoardId)
        }
        function onScreenInvalidated() {
            while (root.pageStack.depth > 1) {
                root.pageStack.pop()
            }
        }
        function onAccessPausedChanged() {
            if (wingmate.accessPaused) {
                if (root.contentItem) root.contentItem.Accessible.announce(i18n("Resting: dwell and Select are paused"), Accessible.Polite)
            } else {
                root.announceAndNotify(i18n("Input resumed"))
            }
        }
        function onBootstrappedChanged() {
            root.maybeShowWelcome()
            root.applyStartupDestination()
        }
        function onSettingsChanged() {
            root.applyStartupDestination()
        }
        function onCorruptStoragePathChanged() {
            if (wingmate.corruptStoragePath.length > 0 && root.contentItem) {
                root.contentItem.Accessible.announce(
                    i18n("Local data could not be read and was preserved at %1. Restore a backup or start fresh before saving changes.", wingmate.corruptStoragePath),
                    Accessible.Assertive
                )
            }
        }
        function onStatusBannerChanged() {
            if (wingmate.statusBanner.length > 0) {
                if (wingmate.statusIsError) {
                    if (root.contentItem) {
                        root.contentItem.Accessible.announce(wingmate.statusBanner, Accessible.Assertive)
                    }
                } else {
                    root.announceAndNotify(wingmate.statusBanner)
                    wingmate.dismissBanner()
                }
            }
        }
        function onMessageCleared(previousText) {
            root.announceAndNotify(
                i18n("Message cleared"),
                "long",
                i18n("Undo"),
                function() { wingmate.undoClearMessage() }
            )
        }
    }

    // Standard KDE desktop shortcuts (disabled while dialogs or settings overlays are open)
    Shortcut { sequence: "Ctrl+Return"; enabled: wingmate.speechAvailable && !root.anyOverlayOpen && root.activeMessageBarActions.indexOf("speak") >= 0; onActivated: wingmate.speakActiveMessage() }
    Shortcut { sequence: "Ctrl+Enter"; enabled: wingmate.speechAvailable && !root.anyOverlayOpen && root.activeMessageBarActions.indexOf("speak") >= 0; onActivated: wingmate.speakActiveMessage() }
    Shortcut { sequence: "Ctrl+H"; enabled: !root.anyOverlayOpen && root.activeMessageBarActions.indexOf("hold") >= 0; onActivated: wingmate.holdOrSwapMessage() }
    Shortcut { sequence: "Ctrl+L"; enabled: !root.anyOverlayOpen && root.activeMessageBarActions.indexOf("clear") >= 0; onActivated: wingmate.clearMessage() }
    Shortcut { sequence: "Ctrl+1"; enabled: !root.anyOverlayOpen; onActivated: root.openTypingWorkspace() }
    Shortcut { sequence: "Ctrl+2"; enabled: !root.anyOverlayOpen; onActivated: root.openScreensWorkspace() }
    Shortcut { sequence: "Ctrl+,"; enabled: !root.anyOverlayOpen; onActivated: root.openSettingsModule("speech") }
    Shortcut { sequence: "Ctrl+Shift+,"; enabled: !root.anyOverlayOpen; onActivated: root.openSettingsModule("speech") }
    Shortcut { sequence: "Ctrl+Shift+D"; enabled: !root.anyOverlayOpen; onActivated: root.partnerWindowOpen = !root.partnerWindowOpen }
    Shortcut { sequence: "Ctrl+Q"; onActivated: wingmate.requestQuit() }
    Shortcut { sequence: "F11"; enabled: !root.anyOverlayOpen; onActivated: root.setFocusMode(!root.focusMode) }
    Shortcut { sequence: "Ctrl+Shift+F"; enabled: !root.anyOverlayOpen; onActivated: root.setFocusMode(!root.focusMode) }
    Shortcut {
        sequence: "Escape"
        enabled: root.focusMode && !root.anyOverlayOpen && !root.activePageSearchOpen && !root.activePageInScanGroup
        onActivated: root.setFocusMode(false)
    }
    Shortcut {
        sequence: "Ctrl+F"
        enabled: !root.anyOverlayOpen
        onActivated: {
            if (root.activePage && typeof root.activePage.triggerFind === "function") {
                root.activePage.triggerFind()
            }
        }
    }

    // Window header holds ONLY Focus Mode exit bar (when in Focus Mode), error banner, and busy bar.
    // Normal navigation lives directly in each page's single native Kirigami globalToolBar!
    header: ColumnLayout {
        spacing: 0

        Controls.ToolBar {
            Layout.fillWidth: true
            visible: root.focusMode
            Kirigami.Theme.colorSet: Kirigami.Theme.Header
            Kirigami.Theme.inherit: false

            RowLayout {
                anchors.fill: parent
                anchors.leftMargin: Kirigami.Units.largeSpacing
                anchors.rightMargin: Kirigami.Units.smallSpacing
                spacing: Kirigami.Units.smallSpacing

                Controls.ToolButton {
                    id: focusBackBtn
                    visible: root.pageStack.depth > 1
                    icon.name: "go-previous-symbolic"
                    text: i18n("Screens")
                    onClicked: root.pageStack.goBack()
                    DwellArea { target: focusBackBtn }
                }

                Kirigami.Heading {
                    text: root.activePage && root.activePage.title ? root.activePage.title : i18n("Wingmate")
                    level: 3
                    elide: Text.ElideRight
                    Layout.fillWidth: true
                }

                Controls.ToolButton {
                    id: focusRestBtn
                    objectName: "focusRestButton"
                    text: restAction.text
                    icon.name: restAction.icon.name
                    display: Controls.AbstractButton.TextBesideIcon
                    onClicked: restAction.trigger()
                    Controls.ToolTip.text: restAction.tooltip
                    Controls.ToolTip.visible: hovered
                    Controls.ToolTip.delay: Kirigami.Units.toolTipDelay
                    DwellArea { target: focusRestBtn; worksWhileResting: true }
                }

                Controls.ToolButton {
                    id: focusCallMicBtn
                    visible: wingmate.callAudioEnabled
                    icon.name: "audio-input-microphone-symbolic"
                    text: i18n("Call Mic Active")
                    checked: true
                    onClicked: root.openCallMicMenu(this)
                    DwellArea { target: focusCallMicBtn }
                }

                Controls.Button {
                    id: focusExitBtn
                    text: i18n("Exit Focus Mode")
                    icon.name: "view-restore-symbolic"
                    flat: true
                    onClicked: root.setFocusMode(false)
                    DwellArea { target: focusExitBtn }
                }
            }
        }

        // Rest mode banner: icon and text, not color alone, and a Resume button that still dwells.
        Rectangle {
            objectName: "restingBanner"
            Layout.fillWidth: true
            visible: wingmate.accessPaused
            implicitHeight: restingColumn.implicitHeight + Kirigami.Units.smallSpacing * 2
            color: Kirigami.ColorUtils.tintWithAlpha(Kirigami.Theme.backgroundColor, Kirigami.Theme.neutralTextColor, 0.22)
            Accessible.role: Accessible.AlertMessage
            Accessible.name: restingLabel.text

            ColumnLayout {
                id: restingColumn
                anchors.fill: parent
                anchors.margins: Kirigami.Units.smallSpacing
                anchors.leftMargin: Kirigami.Units.largeSpacing
                anchors.rightMargin: Kirigami.Units.largeSpacing
                spacing: Kirigami.Units.smallSpacing

                RowLayout {
                    Layout.fillWidth: true
                    spacing: Kirigami.Units.smallSpacing

                    Kirigami.Icon {
                        source: "media-playback-pause-symbolic"
                        Layout.preferredWidth: Kirigami.Units.iconSizes.medium
                        Layout.preferredHeight: Kirigami.Units.iconSizes.medium
                    }

                    Controls.Label {
                        id: restingLabel
                        Layout.fillWidth: true
                        wrapMode: Text.WordWrap
                        text: wingmate.accessSelectKey.length > 0
                              ? i18n("Resting: dwell and Select are paused. Choose Resume or hold %1 for two seconds.", wingmate.accessSelectKey)
                              : i18n("Resting: dwell and Select are paused. Choose Resume to continue.")
                    }

                    Controls.Button {
                        id: restingResumeBtn
                        objectName: "restingResumeButton"
                        text: i18n("Resume")
                        icon.name: "media-playback-start-symbolic"
                        Layout.minimumHeight: Kirigami.Units.gridUnit * 2.5
                        onClicked: wingmate.setAccessPaused(false)
                        DwellArea { target: restingResumeBtn; worksWhileResting: true }
                    }
                }

                Controls.ProgressBar {
                    Layout.fillWidth: true
                    visible: wingmate.accessResumeHoldActive
                    from: 0
                    to: 1
                    Accessible.name: i18n("Keep holding to resume")
                    NumberAnimation on value {
                        running: wingmate.accessResumeHoldActive
                        from: 0
                        to: 1
                        duration: wingmate.accessResumeHoldMillis
                    }
                }
            }
        }
        Kirigami.Separator {
            Layout.fillWidth: true
            visible: wingmate.accessPaused
        }

        // Corrupt local storage quarantine banner (prevents silent data loss; dwell-accessible actions)
        Rectangle {
            Layout.fillWidth: true
            visible: wingmate.corruptStoragePath.length > 0
            implicitHeight: corruptRow.implicitHeight + Kirigami.Units.smallSpacing * 2
            color: Kirigami.ColorUtils.tintWithAlpha(Kirigami.Theme.backgroundColor, Kirigami.Theme.negativeTextColor, 0.22)
            Accessible.role: Accessible.AlertMessage
            Accessible.name: i18n("Local data could not be read and was preserved at %1. Restore a backup or start fresh before saving changes.", wingmate.corruptStoragePath)

            RowLayout {
                id: corruptRow
                anchors.fill: parent
                anchors.margins: Kirigami.Units.smallSpacing
                anchors.leftMargin: Kirigami.Units.largeSpacing
                anchors.rightMargin: Kirigami.Units.largeSpacing
                spacing: Kirigami.Units.smallSpacing

                Kirigami.Icon {
                    source: "dialog-error"
                    Layout.preferredWidth: Kirigami.Units.iconSizes.smallMedium
                    Layout.preferredHeight: Kirigami.Units.iconSizes.smallMedium
                }

                Controls.Label {
                    Layout.fillWidth: true
                    wrapMode: Text.WordWrap
                    text: i18n("Local data could not be read and was preserved at %1. Restore a backup or start fresh before saving changes.", wingmate.corruptStoragePath)
                }

                Controls.Button {
                    id: corruptRestoreBtn
                    text: i18n("Restore Backup…")
                    icon.name: "document-open-symbolic"
                    onClicked: root.openSettingsModule("sync")
                    DwellArea { target: corruptRestoreBtn }
                }

                Controls.Button {
                    id: corruptFreshBtn
                    text: i18n("Start Fresh…")
                    icon.name: "document-new-symbolic"
                    onClicked: startFreshConfirm.open()
                    DwellArea { target: corruptFreshBtn }
                }
            }
        }
        Kirigami.Separator {
            Layout.fillWidth: true
            visible: wingmate.corruptStoragePath.length > 0
        }

        RowLayout {
            Layout.fillWidth: true
            visible: wingmate.preloadFailed
            Controls.Label {
                Layout.fillWidth: true
                Layout.leftMargin: Kirigami.Units.smallSpacing
                text: i18n("Could not preload cloud speech. Check your connection and voice settings.")
                wrapMode: Text.WordWrap
                Accessible.role: Accessible.AlertMessage
            }
            Controls.Button {
                id: retryPreloadButton
                text: i18n("Retry preloading")
                onClicked: wingmate.retryPreload()
                DwellArea { target: retryPreloadButton }
            }
        }

        // Dwell-accessible global error banner
        Rectangle {
            Layout.fillWidth: true
            visible: wingmate.statusBanner.length > 0 && wingmate.statusIsError
            implicitHeight: globalErrRow.implicitHeight + Kirigami.Units.smallSpacing * 2
            color: Kirigami.ColorUtils.tintWithAlpha(Kirigami.Theme.backgroundColor, Kirigami.Theme.negativeTextColor, 0.18)
            Accessible.role: Accessible.AlertMessage
            Accessible.name: wingmate.statusBanner

            RowLayout {
                id: globalErrRow
                anchors.fill: parent
                anchors.margins: Kirigami.Units.smallSpacing
                anchors.leftMargin: Kirigami.Units.largeSpacing
                anchors.rightMargin: Kirigami.Units.largeSpacing
                spacing: Kirigami.Units.smallSpacing

                Kirigami.Icon {
                    source: "dialog-error"
                    Layout.preferredWidth: Kirigami.Units.iconSizes.smallMedium
                    Layout.preferredHeight: Kirigami.Units.iconSizes.smallMedium
                }

                Controls.Label {
                    Layout.fillWidth: true
                    wrapMode: Text.WordWrap
                    text: wingmate.statusBanner
                }

                Controls.Button {
                    id: globalErrDismissBtn
                    text: i18n("Dismiss")
                    icon.name: "dialog-close"
                    onClicked: wingmate.dismissBanner()
                    DwellArea { target: globalErrDismissBtn }
                }
            }
        }
        Kirigami.Separator {
            Layout.fillWidth: true
            visible: wingmate.statusBanner.length > 0 && wingmate.statusIsError
        }

        Controls.ProgressBar {
            Layout.fillWidth: true
            indeterminate: true
            visible: wingmate.busy
            implicitHeight: 3
        }
    }
}
