import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami

import "../components"

Kirigami.Dialog {
    id: speechDlg
    objectName: "speechImportDialog"

    /// The Screen whose text is being edited; empty creates a new Screen.
    property string screenId: ""
    readonly property bool editing: screenId.length > 0
    property var savedSpeech: null
    /// An unfinished new speech, put back when editing an existing one ends.
    property var newSpeech: null
    readonly property bool hasChanges: editing && savedSpeech !== null
        && (titleField.text !== savedSpeech.name || speechArea.text !== savedSpeech.text || perPageSpin.value !== savedSpeech.perPage)
    property bool saving: false
    property int lostButtons: 0
    property bool confirmingDiscard: false

    title: editing ? i18n("Edit Speech") : i18n("Import Prepared Speech as Screen")
    // Unsaved text is only given up through Cancel, which asks first.
    closePolicy: hasChanges ? Controls.Popup.NoAutoClose : (Controls.Popup.CloseOnEscape | Controls.Popup.CloseOnPressOutside)
    showCloseButton: !hasChanges
    preferredWidth: Kirigami.Units.gridUnit * 34
    padding: Kirigami.Units.largeSpacing
    standardButtons: Kirigami.Dialog.NoButton

    onOpened: titleField.forceActiveFocus()

    onClosed: {
        if (!editing) return
        screenId = ""
        savedSpeech = null
        saving = false
        lostButtons = 0
        confirmingDiscard = false
        titleField.text = newSpeech.name
        speechArea.text = newSpeech.text
        perPageSpin.value = newSpeech.perPage
    }

    function saveEdit(allowLostButtons) {
        saving = true
        lostButtons = 0
        wingmate.updateSpeech(screenId, titleField.text.trim(), speechArea.text, perPageSpin.value, allowLostButtons)
    }

    Connections {
        target: wingmate
        function onSpeechSourceLoaded(screenId, name, text, paragraphsPerPage) {
            speechDlg.newSpeech = { name: titleField.text, text: speechArea.text, perPage: perPageSpin.value }
            titleField.text = name
            speechArea.text = text
            perPageSpin.value = paragraphsPerPage
            speechDlg.savedSpeech = { name: titleField.text, text: speechArea.text, perPage: perPageSpin.value }
            speechDlg.screenId = screenId
            speechDlg.open()
        }
        function onSpeechUpdateFinished(saved, lostButtons) {
            speechDlg.saving = false
            if (saved) speechDlg.close()
            else speechDlg.lostButtons = lostButtons
        }
    }

    onAccepted: {
        if (titleField.text.trim().length > 0 && speechArea.text.trim().length > 0) {
            wingmate.commitSpeechImport(titleField.text.trim(), speechArea.text, perPageSpin.value)
            titleField.text = ""
            speechArea.text = ""
        }
    }

    Timer {
        id: previewDebounce
        interval: 250
        repeat: false
        onTriggered: wingmate.previewSpeechImport(titleField.text.trim() || i18n("Speech"), speechArea.text, perPageSpin.value)
    }

    ColumnLayout {
        implicitWidth: Kirigami.Units.gridUnit * 31
        spacing: Kirigami.Units.smallSpacing

        Controls.Label {
            text: i18n("Paste a prepared speech or talk. Blank lines separate buttons and # Headings start new pages. Parsing stays completely local.")
            wrapMode: Text.WordWrap
            opacity: 0.78
            Layout.fillWidth: true
        }

        RowLayout {
            Layout.fillWidth: true
            spacing: Kirigami.Units.smallSpacing
            Controls.TextField {
                id: titleField
                enabled: !speechDlg.saving
                Layout.fillWidth: true
                placeholderText: i18n("Speech title (e.g. Conference Talk)")
            }
            Controls.Label { text: i18n("Buttons per page:") }
            Controls.SpinBox {
                id: perPageSpin
                from: 1; to: 8; value: 4
                onValueModified: previewDebounce.restart()
            }
        }

        Controls.ScrollView {
            Layout.fillWidth: true
            Layout.preferredHeight: Kirigami.Units.gridUnit * 15
            Controls.TextArea {
                id: speechArea
                objectName: "speechTextArea"
                enabled: !speechDlg.saving
                placeholderText: i18n("# Opening\n\nHello everyone, thank you for coming today.\n\n# Main Point\n\nWingmate keeps all communication local-first.")
                wrapMode: TextEdit.Wrap
                onTextChanged: previewDebounce.restart()
            }
        }

        Controls.Label {
            text: speechDlg.editing
                ? i18np("Preview: 1 page", "Preview: %1 pages", wingmate.speechImportPreview.length)
                : i18np("Preview: 1 page will be created", "Preview: %1 pages will be created", wingmate.speechImportPreview.length)
            font.bold: true
        }

        ColumnLayout {
            Layout.fillWidth: true
            visible: speechDlg.confirmingDiscard || speechDlg.lostButtons > 0
            Controls.Label {
                Layout.fillWidth: true
                wrapMode: Text.WordWrap
                text: speechDlg.confirmingDiscard
                    ? i18n("Your changes to this speech have not been saved.")
                    : i18np("1 Button with its own look, recording or action no longer matches the text and will be removed.",
                            "%1 Buttons with their own look, recording or action no longer match the text and will be removed.",
                            speechDlg.lostButtons)
            }
            RowLayout {
                Item { Layout.fillWidth: true }
                Controls.Button {
                    id: speechKeepBtn
                    text: i18n("Keep Editing")
                    icon.name: "document-edit"
                    onClicked: {
                        speechDlg.confirmingDiscard = false
                        speechDlg.lostButtons = 0
                    }
                    DwellArea { target: speechKeepBtn }
                }
                Controls.Button {
                    id: speechConfirmBtn
                    objectName: "speechConfirmBtn"
                    text: speechDlg.confirmingDiscard ? i18n("Discard Changes") : i18n("Save Anyway")
                    icon.name: speechDlg.confirmingDiscard ? "edit-delete-symbolic" : "document-save"
                    onClicked: speechDlg.confirmingDiscard ? speechDlg.close() : speechDlg.saveEdit(true)
                    DwellArea { target: speechConfirmBtn }
                }
            }
        }

        RowLayout {
            visible: !speechDlg.confirmingDiscard && speechDlg.lostButtons === 0
            Layout.fillWidth: true
            spacing: Kirigami.Units.smallSpacing
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: speechCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                enabled: !speechDlg.saving
                onClicked: speechDlg.hasChanges ? speechDlg.confirmingDiscard = true : speechDlg.reject()
                DwellArea { target: speechCancelBtn }
            }
            Controls.Button {
                id: speechImportBtn
                objectName: "speechSaveBtn"
                text: speechDlg.editing ? i18n("Save") : i18n("Create Screen")
                icon.name: speechDlg.editing ? "document-save" : "dialog-ok-apply"
                highlighted: true
                enabled: !speechDlg.saving && titleField.text.trim().length > 0 && speechArea.text.trim().length > 0
                onClicked: speechDlg.editing ? speechDlg.saveEdit(false) : speechDlg.accept()
                DwellArea { target: speechImportBtn }
            }
        }
    }
}
