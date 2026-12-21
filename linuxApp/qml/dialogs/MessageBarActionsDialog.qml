import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../components"

// Chooses and orders the controls beside the Message on one Screen.
// The draft is either null (use the defaults) or an ordered list, where an empty list means
// no controls. Nothing is saved until Save succeeds, so Cancel and failed saves change nothing.
FormDialog {
    id: dlg
    objectName: "messageBarActionsDialog"
    title: i18n("Message Bar Controls")
    standardButtons: Controls.Dialog.NoButton
    closePolicy: saving ? Controls.Popup.NoAutoClose : (Controls.Popup.CloseOnEscape | Controls.Popup.CloseOnPressOutside)

    property var editingAccessDialog: null

    property string screenId: ""
    property string boardId: ""
    // "loading" until the saved list arrives, "loadFailed" offers Retry, "ready" shows the editor.
    property string phase: "loading"
    property bool saving: false
    property string errorText: ""
    property var editor: ({})
    // null = defaults; otherwise the ordered action names chosen for this Screen.
    property var draft: null

    readonly property var allActions: ["Speak", "Hold", "DeleteLast", "Clear"]
    readonly property bool usingDefaults: draft === null
    readonly property var defaultActions: editor.defaultActions || []
    // What the Message bar will show once saved.
    readonly property var shown: usingDefaults ? defaultActions : draft
    readonly property var available: allActions.filter(a => shown.indexOf(a) < 0)
    readonly property var pagesWithOwnActions: editor.pagesWithOwnActions || []
    readonly property bool screenLocked: !!editor.isLocked
    readonly property bool editingLocked: !!(wingmate.editingAccess && wingmate.editingAccess.enabled && !wingmate.editingAccess.unlocked)
    readonly property bool changed: JSON.stringify(draft) !== JSON.stringify(editor.actions === undefined ? null : editor.actions)
    readonly property bool canEdit: phase === "ready" && !saving && !screenLocked
    readonly property bool canSave: canEdit && changed

    function actionTitle(name) {
        switch (name) {
        case "Speak": return i18n("Speak")
        case "Hold": return i18n("Hold")
        case "DeleteLast": return i18n("Delete Last")
        case "Clear": return i18n("Clear")
        }
        return name
    }

    function actionDescription(name) {
        switch (name) {
        case "Speak": return i18n("Speaks the Message, or stops speech while it plays")
        case "Hold": return i18n("Sets the Message aside, or swaps it with the held one")
        case "DeleteLast": return i18n("Removes the last part of the Message (shown as Back)")
        case "Clear": return i18n("Clears the Message, with Undo")
        }
        return ""
    }

    function actionIcon(name) {
        switch (name) {
        case "Speak": return "audio-speakers-symbolic"
        case "Hold": return "pin-symbolic"
        case "DeleteLast": return "edit-clear-locationbar-rtl"
        case "Clear": return "edit-clear-symbolic"
        }
        return ""
    }

    function previewText() {
        if (shown.length === 0) return i18n("No controls. The Message bar shows only the Message.")
        return shown.map(a => actionTitle(a)).join(" → ")
    }

    function openFor(targetScreenId, targetBoardId) {
        screenId = targetScreenId
        boardId = targetBoardId
        editor = ({})
        draft = null
        errorText = ""
        saving = false
        open()
        reload()
    }

    function reload() {
        phase = "loading"
        errorText = ""
        wingmate.loadMessageBarActions(screenId)
    }

    // Edits start from what is shown, so changing the defaults turns them into this Screen's own list.
    function edit(change) {
        const next = shown.slice()
        change(next)
        draft = next
        errorText = ""
    }
    function moveAction(index, delta) {
        edit(list => list.splice(index + delta, 0, list.splice(index, 1)[0]))
    }
    function removeAction(index) { edit(list => list.splice(index, 1)) }
    function addAction(name) { edit(list => list.push(name)) }
    function removeAll() { draft = []; errorText = "" }
    function restoreDefaults() { draft = null; errorText = "" }

    function save() {
        if (!canSave) return
        if (editingLocked && editingAccessDialog) {
            editingAccessDialog.openWithCallback(function() { dlg.save() })
            return
        }
        saving = true
        errorText = ""
        wingmate.saveMessageBarActions(screenId, boardId, draft)
    }

    Connections {
        target: wingmate
        function onMessageBarActionsLoaded(loaded) {
            // Do not require `opened`: it turns true only after the opening animation, and a reply can be faster.
            if (dlg.phase !== "loading" || loaded.boardSetId !== dlg.screenId) return
            dlg.editor = loaded
            dlg.draft = loaded.actions === null || loaded.actions === undefined ? null : loaded.actions.slice()
            dlg.phase = "ready"
        }
        function onMessageBarActionsSaved(saved) {
            if (!dlg.saving) return
            dlg.saving = false
            dlg.close()
        }
        function onMessageBarActionsFailed(message) {
            if (dlg.phase === "loading") {
                dlg.phase = "loadFailed"
                dlg.errorText = message
            } else if (dlg.saving) {
                dlg.saving = false
                dlg.errorText = message
            }
        }
    }

    FormCard.FormTextDelegate {
        visible: dlg.phase === "ready"
        text: i18n("Editing Screen “%1”", dlg.editor.screenName || "")
        description: i18n("Choose which controls appear beside the Message, in order. Switch scanning and keyboard focus follow the same order. Typing and other Screens are not affected.")
        textItem.wrapMode: Text.WordWrap
        descriptionItem.wrapMode: Text.WordWrap
    }

    FormCard.FormTextDelegate {
        visible: dlg.phase === "loading"
        text: i18n("Loading Message bar controls…")
        leading: Controls.BusyIndicator { running: dlg.phase === "loading" }
    }

    Kirigami.InlineMessage {
        objectName: "messageBarActionsError"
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
        text: i18n("This Screen is locked. Unlock it from the Screens library to change its Message bar controls.")
    }

    Kirigami.InlineMessage {
        Layout.fillWidth: true
        Layout.margins: Kirigami.Units.smallSpacing
        visible: dlg.phase === "ready" && dlg.pagesWithOwnActions.length > 0
        type: Kirigami.MessageType.Information
        text: i18n("These Pages keep their own Message bar controls: %1", dlg.pagesWithOwnActions.join(", "))
    }

    // Preview and status are text, so the difference between "defaults" and "no controls" never relies on color.
    FormCard.FormTextDelegate {
        objectName: "messageBarActionsPreview"
        visible: dlg.phase === "ready"
        text: dlg.previewText()
        description: dlg.usingDefaults
                     ? i18n("Using the defaults from the app's speak setting")
                     : (dlg.shown.length === 0 ? i18n("Set on this Screen: no controls") : i18n("Set on this Screen"))
        textItem.wrapMode: Text.WordWrap
        descriptionItem.wrapMode: Text.WordWrap
    }

    Repeater {
        model: dlg.phase === "ready" ? dlg.shown : []
        delegate: ColumnLayout {
            id: rowItem
            required property string modelData
            required property int index
            Layout.fillWidth: true
            spacing: 0

            FormCard.FormDelegateSeparator {}
            RowLayout {
                objectName: "messageBarAction_" + rowItem.modelData
                Layout.fillWidth: true
                Layout.margins: Kirigami.Units.smallSpacing
                spacing: Kirigami.Units.smallSpacing

                Kirigami.Icon {
                    source: dlg.actionIcon(rowItem.modelData)
                    Layout.preferredWidth: Kirigami.Units.iconSizes.medium
                    Layout.preferredHeight: Kirigami.Units.iconSizes.medium
                }
                ColumnLayout {
                    Layout.fillWidth: true
                    spacing: 0
                    Controls.Label {
                        Layout.fillWidth: true
                        text: i18nc("position and Message bar control", "%1. %2", rowItem.index + 1, dlg.actionTitle(rowItem.modelData))
                        font.bold: true
                        wrapMode: Text.WordWrap
                    }
                    Controls.Label {
                        Layout.fillWidth: true
                        text: dlg.actionDescription(rowItem.modelData)
                        opacity: 0.8
                        wrapMode: Text.WordWrap
                    }
                }
                Controls.Button {
                    id: earlierBtn
                    objectName: "moveEarlier"
                    icon.name: "go-up-symbolic"
                    text: i18n("Earlier")
                    enabled: dlg.canEdit && rowItem.index > 0
                    Accessible.name: i18n("Move %1 earlier", dlg.actionTitle(rowItem.modelData))
                    onClicked: dlg.moveAction(rowItem.index, -1)
                    DwellArea { target: earlierBtn }
                }
                Controls.Button {
                    id: laterBtn
                    objectName: "moveLater"
                    icon.name: "go-down-symbolic"
                    text: i18n("Later")
                    enabled: dlg.canEdit && rowItem.index < dlg.shown.length - 1
                    Accessible.name: i18n("Move %1 later", dlg.actionTitle(rowItem.modelData))
                    onClicked: dlg.moveAction(rowItem.index, 1)
                    DwellArea { target: laterBtn }
                }
                Controls.Button {
                    id: removeBtn
                    objectName: "remove"
                    icon.name: "list-remove-symbolic"
                    text: i18n("Remove")
                    enabled: dlg.canEdit
                    Accessible.name: i18n("Remove %1", dlg.actionTitle(rowItem.modelData))
                    onClicked: dlg.removeAction(rowItem.index)
                    DwellArea { target: removeBtn }
                }
            }
        }
    }

    FormCard.FormDelegateSeparator { visible: dlg.phase === "ready" && dlg.available.length > 0 }

    Flow {
        Layout.fillWidth: true
        Layout.margins: Kirigami.Units.smallSpacing
        spacing: Kirigami.Units.smallSpacing
        visible: dlg.phase === "ready" && dlg.available.length > 0

        Repeater {
            model: dlg.phase === "ready" ? dlg.available : []
            delegate: Controls.Button {
                id: addBtn
                required property string modelData
                objectName: "messageBarAdd_" + modelData
                icon.name: "list-add-symbolic"
                text: i18n("Add %1", dlg.actionTitle(modelData))
                enabled: dlg.canEdit
                onClicked: dlg.addAction(modelData)
                DwellArea { target: addBtn }
            }
        }
    }

    RowLayout {
        Layout.fillWidth: true
        Layout.margins: Kirigami.Units.smallSpacing
        spacing: Kirigami.Units.smallSpacing

        Controls.Button {
            id: removeAllBtn
            objectName: "messageBarActionsRemoveAll"
            text: i18n("Remove All")
            icon.name: "edit-clear-all-symbolic"
            visible: dlg.phase === "ready"
            enabled: dlg.canEdit && dlg.shown.length > 0
            Controls.ToolTip.visible: hovered
            Controls.ToolTip.text: i18n("Show no controls beside the Message on this Screen. Nothing changes until you save.")
            onClicked: dlg.removeAll()
            DwellArea { target: removeAllBtn }
        }
        Controls.Button {
            id: restoreBtn
            objectName: "messageBarActionsRestoreDefaults"
            text: i18n("Restore Defaults")
            icon.name: "edit-undo-symbolic"
            visible: dlg.phase === "ready"
            enabled: dlg.canEdit && !dlg.usingDefaults
            Controls.ToolTip.visible: hovered
            Controls.ToolTip.text: i18n("Follow the app's speak setting again. Nothing changes until you save.")
            onClicked: dlg.restoreDefaults()
            DwellArea { target: restoreBtn }
        }
        Item { Layout.fillWidth: true }
        Controls.Button {
            id: cancelBtn
            text: i18n("Cancel")
            icon.name: "dialog-cancel"
            enabled: !dlg.saving
            onClicked: dlg.close()
            DwellArea { target: cancelBtn }
        }
        Controls.Button {
            id: saveBtn
            objectName: "messageBarActionsSave"
            text: dlg.saving ? i18n("Saving…") : i18n("Save")
            icon.name: "document-save-symbolic"
            visible: dlg.phase === "ready"
            enabled: dlg.canSave
            onClicked: dlg.save()
            DwellArea { target: saveBtn }
        }
    }
}
