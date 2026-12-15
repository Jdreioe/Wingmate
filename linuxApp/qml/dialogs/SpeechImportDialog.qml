import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami

import "../components"

Kirigami.Dialog {
    id: speechDlg
    title: i18n("Import Prepared Speech as Screen")
    preferredWidth: Kirigami.Units.gridUnit * 34
    padding: Kirigami.Units.largeSpacing
    standardButtons: Kirigami.Dialog.NoButton

    onOpened: titleField.forceActiveFocus()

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
                placeholderText: i18n("# Opening\n\nHello everyone, thank you for coming today.\n\n# Main Point\n\nWingmate keeps all communication local-first.")
                wrapMode: TextEdit.Wrap
                onTextChanged: previewDebounce.restart()
            }
        }

        Controls.Label {
            text: i18np("Preview: 1 page will be created", "Preview: %1 pages will be created", wingmate.speechImportPreview.length)
            font.bold: true
        }

        RowLayout {
            Layout.fillWidth: true
            spacing: Kirigami.Units.smallSpacing
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: speechCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                onClicked: speechDlg.reject()
                DwellArea { target: speechCancelBtn }
            }
            Controls.Button {
                id: speechImportBtn
                text: i18n("Create Screen")
                icon.name: "dialog-ok-apply"
                highlighted: true
                enabled: titleField.text.trim().length > 0 && speechArea.text.trim().length > 0
                onClicked: speechDlg.accept()
                DwellArea { target: speechImportBtn }
            }
        }
    }
}
