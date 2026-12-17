import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../components"

// Hides or shows every Button on one Page or on a whole Screen in a single change. The scope and
// affected count come from the core before anything is applied; Cancel leaves the Screen untouched.
FormCard.FormCardDialog {
    id: dlg
    objectName: "buttonVisibilityDialog"
    title: scope === "screen" ? i18n("Hide or Show All Buttons on This Screen")
                              : i18n("Hide or Show All Buttons on This Page")
    standardButtons: Controls.Dialog.NoButton
    closePolicy: applying ? Controls.Popup.NoAutoClose : (Controls.Popup.CloseOnEscape | Controls.Popup.CloseOnPressOutside)

    property var editingAccessDialog: null
    property bool screenLocked: false

    property string screenId: ""
    property string boardId: ""
    property string screenName: ""
    property string pageName: ""
    // "page" or "screen".
    property string scope: "page"
    // "loading" until the counts arrive, "loadFailed" offers Retry, "ready" offers the change.
    property string phase: "loading"
    property bool applying: false
    property string errorText: ""
    property var summary: ({})
    // The confirmation for the change in flight, counted before it was applied.
    property string pendingMessage: ""
    // The confirmation for the change in flight, counted before it was applied.
    readonly property bool editingLocked: !!(wingmate.editingAccess && wingmate.editingAccess.enabled && !wingmate.editingAccess.unlocked)
    readonly property int total: scope === "screen" ? (summary.screenButtons || 0) : (summary.pageButtons || 0)
    readonly property int hiddenCount: scope === "screen" ? (summary.screenHidden || 0) : (summary.pageHidden || 0)
    readonly property int hideCount: total - hiddenCount
    readonly property bool canApply: phase === "ready" && !applying && !screenLocked

    // Emitted after a successful change closes the dialog, with a confirmation to announce.
    signal changeApplied(string message)

    function openFor(targetScreenId, targetBoardId, targetScope, targetScreenName, targetPageName) {
        screenId = targetScreenId
        boardId = targetBoardId
        scope = targetScope
        screenName = targetScreenName
        pageName = targetPageName
        summary = ({})
        errorText = ""
        applying = false
        open()
        reload()
    }

    function reload() {
        phase = "loading"
        errorText = ""
        wingmate.loadButtonVisibility(screenId, boardId)
    }

    function apply(hidden) {
        if (!canApply) return
        if (editingLocked && editingAccessDialog) {
            editingAccessDialog.openWithCallback(function() { dlg.apply(hidden) })
            return
        }
        applying = true
        errorText = ""
        pendingMessage = hidden
            ? i18np("1 Button hidden.", "%1 Buttons hidden.", hideCount)
            : i18np("1 Button shown.", "%1 Buttons shown.", hiddenCount)
        wingmate.setButtonsHidden(screenId, boardId, scope, hidden)
    }

    Connections {
        target: wingmate
        function onButtonVisibilityLoaded(loaded) {
            // A warm core answers before the popup finishes opening. Dropping that
            // reply left the dialog on "Counting Buttons…" forever.
            if (dlg.phase !== "loading") return
            dlg.summary = loaded
            dlg.phase = "ready"
        }
        function onButtonVisibilitySaved() {
            if (!dlg.applying) return
            dlg.applying = false
            dlg.close()
            dlg.changeApplied(dlg.pendingMessage)
        }
        function onButtonVisibilityFailed(message) {
            if (dlg.phase === "loading") {
                dlg.phase = "loadFailed"
                dlg.errorText = message
            } else if (dlg.applying) {
                // The change is one write, so a failure means nothing was changed.
                dlg.applying = false
                dlg.errorText = i18n("No Buttons were changed. %1", message)
            }
        }
    }

    FormCard.FormTextDelegate {
        objectName: "buttonVisibilityScope"
        visible: dlg.phase === "ready"
        text: dlg.scope === "screen"
              ? i18np("Every Page in Screen “%2” (1 Page)", "Every Page in Screen “%2” (%1 Pages)", dlg.summary.screenPages || 0, dlg.screenName)
              : i18n("Page “%1” only", dlg.pageName)
        description: i18np("1 Button, %2 hidden now.", "%1 Buttons, %2 hidden now.", dlg.total, dlg.hiddenCount)
                     + " " + i18n("Hidden Buttons keep their labels, symbols, links and actions. They stay dimmed in Edit and are skipped when communicating, including dwell and scanning.")
        textItem.wrapMode: Text.WordWrap
        descriptionItem.wrapMode: Text.WordWrap
    }

    FormCard.FormTextDelegate {
        visible: dlg.phase === "loading"
        text: i18n("Counting Buttons…")
        leading: Controls.BusyIndicator { running: dlg.phase === "loading" }
    }

    Kirigami.InlineMessage {
        objectName: "buttonVisibilityError"
        Layout.fillWidth: true
        Layout.margins: Kirigami.Units.smallSpacing
        visible: dlg.errorText.length > 0
        type: Kirigami.MessageType.Error
        text: dlg.errorText
        actions: [
            Kirigami.Action {
                text: i18n("Retry")
                icon.name: "view-refresh-symbolic"
                visible: dlg.phase === "loadFailed"
                onTriggered: dlg.reload()
            }
        ]
    }

    Kirigami.InlineMessage {
        Layout.fillWidth: true
        Layout.margins: Kirigami.Units.smallSpacing
        visible: dlg.phase === "ready" && dlg.screenLocked
        type: Kirigami.MessageType.Information
        text: i18n("This Screen is locked. Unlock it from the Screens library to edit.")
    }

    Kirigami.InlineMessage {
        Layout.fillWidth: true
        Layout.margins: Kirigami.Units.smallSpacing
        visible: dlg.phase === "ready" && dlg.hideCount > 0 && !dlg.screenLocked
        type: Kirigami.MessageType.Information
        text: dlg.scope === "screen"
              ? i18n("Pages with every Button hidden show a message with Edit Page in place of the grid.")
              : i18n("With every Button hidden this Page shows a message with Edit Page in place of the grid.")
    }

    RowLayout {
        Layout.fillWidth: true
        Layout.margins: Kirigami.Units.smallSpacing
        spacing: Kirigami.Units.smallSpacing

        Item { Layout.fillWidth: true }
        Controls.Button {
            id: cancelBtn
            objectName: "buttonVisibilityCancel"
            text: i18n("Cancel")
            icon.name: "dialog-cancel"
            enabled: !dlg.applying
            onClicked: dlg.close()
            DwellArea { target: cancelBtn }
        }
        Controls.Button {
            id: showBtn
            objectName: "buttonVisibilityShow"
            text: i18np("Show 1 Button", "Show %1 Buttons", dlg.hiddenCount)
            icon.name: "view-visible-symbolic"
            visible: dlg.phase === "ready"
            enabled: dlg.canApply && dlg.hiddenCount > 0
            onClicked: dlg.apply(false)
            DwellArea { target: showBtn }
        }
        Controls.Button {
            id: hideBtn
            objectName: "buttonVisibilityHide"
            text: i18np("Hide 1 Button", "Hide %1 Buttons", dlg.hideCount)
            icon.name: "view-hidden-symbolic"
            visible: dlg.phase === "ready"
            enabled: dlg.canApply && dlg.hideCount > 0
            onClicked: dlg.apply(true)
            DwellArea { target: hideBtn }
        }
    }
}
