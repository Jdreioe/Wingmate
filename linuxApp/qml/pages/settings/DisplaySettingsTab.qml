import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

FormCard.FormCardPage {
    id: displayTab
    title: i18n("Display")

    readonly property var s: wingmate.settings || {}

    readonly property var primaryLanguageChoices: [
        { code: "en-US", label: i18n("English (US)") },
        { code: "en-GB", label: i18n("English (UK)") },
        { code: "da-DK", label: i18n("Danish (da-DK)") },
        { code: "de-DE", label: i18n("German (de-DE)") },
        { code: "sv-SE", label: i18n("Swedish (sv-SE)") },
        { code: "nb-NO", label: i18n("Norwegian (nb-NO)") },
        { code: "nl-NL", label: i18n("Dutch (nl-NL)") },
        { code: "fr-FR", label: i18n("French (fr-FR)") },
        { code: "es-ES", label: i18n("Spanish (es-ES)") }
    ]

    readonly property var secondaryLanguageChoices: [
        { code: "", label: i18n("None (disabled)") },
        { code: "en-US", label: i18n("English (US)") },
        { code: "en-GB", label: i18n("English (UK)") },
        { code: "da-DK", label: i18n("Danish (da-DK)") },
        { code: "de-DE", label: i18n("German (de-DE)") },
        { code: "sv-SE", label: i18n("Swedish (sv-SE)") },
        { code: "nb-NO", label: i18n("Norwegian (nb-NO)") },
        { code: "nl-NL", label: i18n("Dutch (nl-NL)") },
        { code: "fr-FR", label: i18n("French (fr-FR)") },
        { code: "es-ES", label: i18n("Spanish (es-ES)") }
    ]

    function findLangIndex(list, code) {
        for (let i = 0; i < list.length; i++) {
            if (list[i].code.toLowerCase() === (code || "").toLowerCase()) return i
        }
        return 0
    }

    Timer {
        id: fontScaleTimer
        interval: 200
        repeat: false
        property real pendingVal: 1.0
        onTriggered: wingmate.updateSettings({ fontSizeScale: pendingVal })
    }

    Timer {
        id: buttonScaleTimer
        interval: 200
        repeat: false
        property real pendingVal: 1.0
        onTriggered: wingmate.updateSettings({ buttonScale: pendingVal })
    }

    Component.onDestruction: {
        let pending = {}
        let hasPending = false
        if (fontScaleTimer.running) { fontScaleTimer.stop(); pending.fontSizeScale = fontScaleTimer.pendingVal; hasPending = true }
        if (buttonScaleTimer.running) { buttonScaleTimer.stop(); pending.buttonScale = buttonScaleTimer.pendingVal; hasPending = true }
        if (hasPending) wingmate.updateSettings(pending)
    }

    FormCard.FormHeader { title: i18n("Languages") }
    FormCard.FormCard {
        FormCard.FormComboBoxDelegate {
            text: i18n("Primary Language")
            model: displayTab.primaryLanguageChoices
            textRole: "label"
            currentIndex: displayTab.findLangIndex(displayTab.primaryLanguageChoices, s.primaryLanguage || "en-US")
            onActivated: function(idx) {
                wingmate.updateSettings({ primaryLanguage: displayTab.primaryLanguageChoices[idx].code })
            }
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormComboBoxDelegate {
            text: i18n("Secondary Language")
            description: i18n("Optional second language for tagging multilingual words in the message bar")
            model: displayTab.secondaryLanguageChoices
            textRole: "label"
            currentIndex: displayTab.findLangIndex(displayTab.secondaryLanguageChoices, s.secondaryLanguage || "")
            onActivated: function(idx) {
                wingmate.updateSettings({ secondaryLanguage: displayTab.secondaryLanguageChoices[idx].code })
            }
        }
    }

    readonly property var download: wingmate.pictogramDownload || {}
    readonly property string downloadLanguage: s.primaryLanguage || "en-US"

    FormCard.FormHeader { title: i18n("Offline Pictograms") }
    FormCard.FormCard {
        FormCard.FormTextDelegate {
            text: i18n("ARASAAC · Sergio Palao · Government of Aragón · CC BY-NC-SA")
            description: i18n("Downloading the full catalog can use considerable data and disk space. Wi-Fi is recommended. Only images used in your vocabulary go into Backups.")
        }
        FormCard.FormTextDelegate {
            visible: !!displayTab.download.locale || !!displayTab.download.error
            text: {
                const d = displayTab.download
                if (d.error) return i18n("Could not load the catalog. Check your connection and retry.")
                if (d.cancelled) return d.running ? i18n("Cancelling…") : i18n("Cancelled. Saved pictograms are still available.")
                if (d.running) return d.total ? i18n("Downloading pictograms…") : i18n("Loading catalog…")
                return d.failed ? i18n("Some pictograms are missing. Check your connection and free space.") : i18n("Download complete")
            }
            description: i18n("%1 · %2 of %3 completed · %4 failed", displayTab.download.locale || "",
                              displayTab.download.completed || 0, displayTab.download.total || 0, displayTab.download.failed || 0)
        }
        FormCard.FormButtonDelegate {
            visible: !displayTab.download.running
            icon.name: "download"
            text: displayTab.download.locale === displayTab.downloadLanguage &&
                  (displayTab.download.failed || displayTab.download.cancelled || displayTab.download.error)
                  ? i18n("Retry Missing Pictograms (%1)", displayTab.downloadLanguage)
                  : i18n("Download Pictograms (%1)", displayTab.downloadLanguage)
            onClicked: wingmate.downloadPictograms(displayTab.downloadLanguage)
        }
        FormCard.FormButtonDelegate {
            visible: !!displayTab.download.running
            enabled: !displayTab.download.cancelled
            icon.name: "dialog-cancel"
            text: i18n("Cancel Download")
            onClicked: wingmate.cancelPictograms()
        }
    }

    FormCard.FormHeader { title: i18n("Size & Readability") }
    FormCard.FormCard {
        FormCard.FormSliderDelegate {
            label: i18n("Text Size")
            valueText: Math.round(value * 100) + "%"
            from: 0.75
            to: 2.0
            stepSize: 0.05
            value: s.fontSizeScale || 1.0
            onMoved: {
                fontScaleTimer.pendingVal = value
                fontScaleTimer.restart()
            }
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormSliderDelegate {
            label: i18n("Button Size")
            valueText: Math.round(value * 100) + "%"
            from: 0.75
            to: 1.5
            stepSize: 0.05
            value: s.buttonScale || 1.0
            onMoved: {
                buttonScaleTimer.pendingVal = value
                buttonScaleTimer.restart()
            }
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormSwitchDelegate {
            text: i18n("High Contrast Mode")
            description: i18n("Stronger tile borders and contrast across Typing and Screens")
            checked: !!s.highContrastMode
            onToggled: wingmate.updateSettings({ highContrastMode: checked })
        }
    }

    FormCard.FormHeader { title: i18n("Tiles & Layout") }
    FormCard.FormCard {
        FormCard.FormSpinBoxDelegate {
            label: i18n("Typing Grid Columns")
            from: 2; to: 6
            value: s.gridColumns || 4
            onValueChanged: if (value !== (s.gridColumns || 4)) wingmate.updateSettings({ gridColumns: value })
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormSwitchDelegate {
            text: i18n("Show Labels")
            checked: s.showLabels !== false
            onToggled: wingmate.updateSettings({ showLabels: checked })
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormSwitchDelegate {
            text: i18n("Show Symbols")
            checked: s.showSymbols !== false
            onToggled: wingmate.updateSettings({ showSymbols: checked })
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormSwitchDelegate {
            text: i18n("Place Labels Above Symbols")
            checked: !!s.labelAtTop
            onToggled: wingmate.updateSettings({ labelAtTop: checked })
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormTextDelegate {
            text: i18n("Word-Type Color Scheme")
            description: i18n("Automatically tint buttons by grammatical word type when no custom color is set")
        }
        FormCard.FormRadioSelectorDelegate {
            consistentWidth: true
            selectedIndex: s.wordTypeColorScheme === "Fitzgerald" ? 1 : 0
            actions: [
                Kirigami.Action {
                    text: i18n("None")
                    onTriggered: wingmate.updateSettings({ wordTypeColorScheme: "None" })
                },
                Kirigami.Action {
                    text: i18n("Fitzgerald Key")
                    icon.name: "color-management-symbolic"
                    onTriggered: wingmate.updateSettings({ wordTypeColorScheme: "Fitzgerald" })
                }
            ]
        }
        FormCard.FormDelegateSeparator {
            below: screensDefaultsCollapsible.itemBelowPrev
        }
        FormCard.FormDelegateCollapsible {
            id: screensDefaultsCollapsible
            text: i18n("Screens Defaults")
            description: i18n("Configure default message bar and Speak button visibility on Screens")

            FormCard.FormSwitchDelegate {
                text: i18n("Show Message Bar on Screens")
                checked: s.boardShowMessageBar !== false
                onToggled: wingmate.updateSettings({ boardShowMessageBar: checked })
            }
            FormCard.FormDelegateSeparator {}
            FormCard.FormSwitchDelegate {
                text: i18n("Show Speak Button in Screen Message Bar")
                checked: s.boardShowSpeakButton !== false
                onToggled: wingmate.updateSettings({ boardShowSpeakButton: checked })
            }
        }
    }

    Item { Layout.preferredHeight: Kirigami.Units.largeSpacing }
}
