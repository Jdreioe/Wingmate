import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

FormCard.FormCardPage {
    id: pronTab
    title: i18n("Pronunciation")

    readonly property var alphabetChoices: [
        { value: "alias", label: i18n("Spoken as (plain text)") },
        { value: "ipa", label: i18n("Phonetic (IPA)") }
    ]

    FormCard.FormHeader { title: i18n("Add Pronunciation Rule") }
    FormCard.FormCard {
        FormCard.FormTextDelegate {
            text: i18n("Customize how words sound")
            description: i18n("Applies across System, Azure Speech, Google Cloud, and ElevenLabs voices.")
        }
        FormCard.FormDelegateSeparator {}
        FormCard.AbstractFormDelegate {
            background: null
            contentItem: ColumnLayout {
                spacing: Kirigami.Units.smallSpacing
                RowLayout {
                    Layout.fillWidth: true
                    spacing: Kirigami.Units.smallSpacing
                    Controls.TextField { id: wordField; Layout.fillWidth: true; placeholderText: i18n("Word (e.g. KDE)") }
                    Controls.TextField { id: spokenField; Layout.fillWidth: true; placeholderText: i18n("Sounds like (e.g. Kay Dee Ee)") }
                    Controls.ComboBox {
                        id: alphaCombo
                        model: pronTab.alphabetChoices
                        textRole: "label"
                    }
                }
                RowLayout {
                    Layout.fillWidth: true
                    Controls.Button {
                        text: i18n("Test")
                        icon.name: "audio-speakers-symbolic"
                        enabled: spokenField.text.trim().length > 0
                        onClicked: wingmate.testVoice(spokenField.text.trim())
                    }
                    Item { Layout.fillWidth: true }
                    Controls.Button {
                        text: i18n("Add Rule")
                        icon.name: "list-add-symbolic"
                        highlighted: true
                        enabled: wordField.text.trim().length > 0 && spokenField.text.trim().length > 0
                        onClicked: {
                            const alpha = pronTab.alphabetChoices[alphaCombo.currentIndex].value
                            wingmate.addPronunciation(wordField.text.trim(), spokenField.text.trim(), alpha)
                            wordField.text = ""
                            spokenField.text = ""
                        }
                    }
                }
            }
        }
    }

    FormCard.FormHeader { title: i18np("Saved Rules (1)", "Saved Rules (%1)", wingmate.pronunciations.length) }
    FormCard.FormCard {
        Repeater {
            model: wingmate.pronunciations
            delegate: ColumnLayout {
                Layout.fillWidth: true
                spacing: 0
                FormCard.FormDelegateSeparator { visible: index > 0 }
                FormCard.AbstractFormDelegate {
                    background: null
                    contentItem: RowLayout {
                        spacing: Kirigami.Units.smallSpacing
                        Controls.Label {
                            text: modelData.word
                            font.bold: true
                            Layout.preferredWidth: Kirigami.Units.gridUnit * 8
                            elide: Text.ElideRight
                        }
                        Controls.Label {
                            text: modelData.alphabet === "ipa"
                                  ? i18n("→ %1 (IPA)", modelData.phoneme)
                                  : i18n("→ %1 (Plain text)", modelData.phoneme)
                            Layout.fillWidth: true
                            elide: Text.ElideRight
                        }
                        Controls.ToolButton {
                            icon.name: "audio-speakers-symbolic"
                            text: i18n("Preview pronunciation")
                            display: Controls.AbstractButton.IconOnly
                            Controls.ToolTip.visible: hovered
                            Controls.ToolTip.text: text
                            onClicked: wingmate.testVoice(modelData.word)
                        }
                        Controls.ToolButton {
                            icon.name: "edit-delete-symbolic"
                            text: i18n("Remove rule")
                            display: Controls.AbstractButton.IconOnly
                            Controls.ToolTip.visible: hovered
                            Controls.ToolTip.text: text
                            onClicked: wingmate.deletePronunciation(modelData.word)
                        }
                    }
                }
            }
        }

        FormCard.FormTextDelegate {
            visible: wingmate.pronunciations.length === 0
            text: i18n("No pronunciation rules yet")
            description: i18n("Add a word above to override how Wingmate pronounces it.")
        }
    }

    Item { Layout.preferredHeight: Kirigami.Units.largeSpacing }
}
