import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../components"

FormCard.FormCardDialog {
    id: dlg
    objectName: "phraseEditor"
    title: editingId.length > 0 ? i18n("Edit Phrase") : i18n("Add Phrase")
    standardButtons: Controls.Dialog.NoButton

    property var categories: []
    property var symbolSearchDialog
    property string editingId: ""
    property string currentImageUrl: ""
    property bool userTouchedText: false

    // Fitzgerald Key AAC color presets
    readonly property var colorPresets: [
        { name: i18n("Default"), hex: "" },
        { name: i18n("Pronoun"), hex: "#ffd966" },
        { name: i18n("Verb"), hex: "#93c47d" },
        { name: i18n("Noun"), hex: "#f6b26b" },
        { name: i18n("Adjective"), hex: "#6fa8dc" },
        { name: i18n("Social"), hex: "#e06666" },
        { name: i18n("Preposition"), hex: "#c27ba0" }
    ]

    function openForAdd(defaultCategoryId) {
        recording.savedPath = ""
        hiddenSwitch.checked = false
        editingId = ""
        userTouchedText = false
        textField.text = ""
        vocField.text = ""
        colorDelegate.color = "transparent"
        currentImageUrl = ""
        selectCategoryById(defaultCategoryId || "")
        open()
    }

    function openForEdit(phrase) {
        recording.savedPath = phrase.recordingPath || ""
        hiddenSwitch.checked = !!phrase.isHidden
        editingId = phrase.id || ""
        userTouchedText = true
        textField.text = phrase.text || ""
        vocField.text = phrase.name || ""
        colorDelegate.color = (phrase.backgroundColor && phrase.backgroundColor.length > 0 && phrase.backgroundColor !== "#00000000")
                              ? Qt.color(phrase.backgroundColor) : "transparent"
        currentImageUrl = phrase.imageUrl || ""
        selectCategoryById(phrase.parentId || "")
        open()
    }

    function selectCategoryById(catId) {
        let idx = 0
        for (let i = 0; i < categories.length; i++) {
            if (categories[i].id === catId) { idx = i + 1; break }
        }
        catCombo.currentIndex = idx
    }

    onOpened: textField.forceActiveFocus()
    onAboutToHide: recording.recorder.cancel()
    onClosed: {
        recording.reset()
        photoPicker.reset()
        currentImageUrl = ""
    }

    onAccepted: {
        const text = textField.text.trim()
        if (text.length === 0) return
        const catId = (catCombo.currentIndex > 0 && categories[catCombo.currentIndex - 1])
                      ? categories[catCombo.currentIndex - 1].id : ""
        const bgHex = colorDelegate.color.a > 0 ? colorDelegate.color.toString() : ""
        if (editingId.length > 0) {
            wingmate.updatePhrase(editingId, text, vocField.text.trim(), catId, bgHex, currentImageUrl.trim(), hiddenSwitch.checked, recording.take)
        } else {
            wingmate.addPhrase(text, vocField.text.trim(), catId, bgHex, currentImageUrl.trim(), hiddenSwitch.checked, recording.take)
        }
    }

    FormCard.FormTextFieldDelegate {
        id: textField
        label: i18n("Phrase text")
        placeholderText: i18n("What appears on the tile and gets spoken")
        status: Kirigami.MessageType.Error
        statusMessage: (dlg.userTouchedText && text.trim().length === 0) ? i18n("Please enter phrase text") : ""
        onTextEdited: dlg.userTouchedText = true
        onAccepted: if (phraseSaveBtn.enabled) dlg.accept()
    }

    FormCard.FormDelegateSeparator {}

    FormCard.FormTextFieldDelegate {
        id: vocField
        label: i18n("Spoken override (optional)")
        placeholderText: i18n("Leave empty to speak the exact display text")
    }

    FormCard.FormDelegateSeparator {}

    // Recording needs local playback to preview takes; without an audio backend it can only fail.
    RecordingEditor { id: recording; objectName: "phraseRecording"; visible: wingmate.speechAvailable }
    FormCard.FormDelegateSeparator { visible: recording.visible }

    FormCard.FormComboBoxDelegate {
        id: catCombo
        text: i18n("Category")
        model: {
            let list = [i18n("All Phrases (none)")]
            for (let i = 0; i < dlg.categories.length; i++) list.push(dlg.categories[i].name)
            return list
        }
    }

    FormCard.FormDelegateSeparator {}

    FormCard.AbstractFormDelegate {
        background: null
        contentItem: RowLayout {
            spacing: Kirigami.Units.smallSpacing
            Rectangle {
                Layout.preferredWidth: Kirigami.Units.iconSizes.large
                Layout.preferredHeight: Kirigami.Units.iconSizes.large
                radius: Kirigami.Units.cornerRadius
                color: Kirigami.Theme.backgroundColor
                border.width: 1
                border.color: Kirigami.ColorUtils.linearInterpolation(Kirigami.Theme.backgroundColor, Kirigami.Theme.textColor, Kirigami.Theme.frameContrast)

                Image {
                    anchors.fill: parent
                    anchors.margins: 3
                    visible: dlg.currentImageUrl.length > 0
                    source: dlg.currentImageUrl
                    sourceSize.width: 64
                    sourceSize.height: 64
                    fillMode: Image.PreserveAspectFit
                    asynchronous: true
                }
                Kirigami.Icon {
                    anchors.centerIn: parent
                    visible: dlg.currentImageUrl.length === 0
                    source: "insert-image-symbolic"
                    width: Kirigami.Units.iconSizes.smallMedium
                    height: Kirigami.Units.iconSizes.smallMedium
                    opacity: 0.5
                }
            }
            Controls.Button {
                enabled: !photoPicker.busy
                text: dlg.currentImageUrl.length > 0 ? i18n("Change Symbol…") : i18n("Choose Symbol…")
                icon.name: "edit-find-symbolic"
                Layout.fillWidth: true
                onClicked: {
                    if (dlg.symbolSearchDialog) {
                        dlg.symbolSearchDialog.openWithCallback(textField.text, function(url) {
                            dlg.currentImageUrl = url
                        })
                    }
                }
            }
            Controls.ToolButton {
                visible: dlg.currentImageUrl.length > 0
                enabled: !photoPicker.busy
                icon.name: "edit-clear-symbolic"
                text: i18n("Remove symbol")
                display: Controls.AbstractButton.IconOnly
                Controls.ToolTip.visible: hovered
                Controls.ToolTip.text: text
                onClicked: dlg.currentImageUrl = ""
            }
        }
    }

    FormCard.FormDelegateSeparator {}

    PhotoPicker {
        id: photoPicker
        objectName: "phrasePhotoPicker"
        onPicked: dataUrl => dlg.currentImageUrl = dataUrl
    }

    FormCard.FormDelegateSeparator {}

    FormCard.FormSwitchDelegate {
        id: hiddenSwitch
        text: i18n("Hide Phrase")
        description: wingmate.plasmaAvailable ? i18n("Show this Phrase only while editing. Exclude it from KRunner.")
                                               : i18n("Show this Phrase only while editing.")
    }

    FormCard.FormDelegateSeparator {}

    FormCard.AbstractFormDelegate {
        background: null
        contentItem: ColumnLayout {
            spacing: Kirigami.Units.smallSpacing
            Controls.Label { text: i18n("AAC Color Presets") }
            Flow {
                Layout.fillWidth: true
                spacing: Kirigami.Units.smallSpacing
                Repeater {
                    model: dlg.colorPresets
                    delegate: Controls.ToolButton {
                        text: modelData.name
                        onClicked: colorDelegate.color = modelData.hex.length > 0 ? Qt.color(modelData.hex) : "transparent"
                        contentItem: RowLayout {
                            spacing: 6
                            Rectangle {
                                Layout.preferredWidth: 14
                                Layout.preferredHeight: 14
                                radius: 7
                                color: modelData.hex.length > 0 ? modelData.hex : Kirigami.Theme.backgroundColor
                                border.width: 1
                                border.color: Kirigami.ColorUtils.linearInterpolation(Kirigami.Theme.backgroundColor, Kirigami.Theme.textColor, Kirigami.Theme.frameContrast)
                            }
                            Controls.Label { text: modelData.name }
                        }
                    }
                }
            }
        }
    }

    FormCard.FormDelegateSeparator {}

    FormCard.FormColorDelegate {
        id: colorDelegate
        text: i18n("Custom Tile Color")
        color: "transparent"
    }

    FormCard.FormDelegateSeparator {}

    FormCard.AbstractFormDelegate {
        background: null
        contentItem: RowLayout {
            spacing: Kirigami.Units.smallSpacing
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: phraseCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                onClicked: dlg.reject()
                DwellArea { target: phraseCancelBtn }
            }
            Controls.Button {
                id: phraseSaveBtn
                text: i18n("Save")
                icon.name: "document-save-symbolic"
                highlighted: true
                enabled: !recording.capturing && !photoPicker.busy && textField.text.trim().length > 0
                onClicked: dlg.accept()
                DwellArea { target: phraseSaveBtn }
            }
        }
    }
}
