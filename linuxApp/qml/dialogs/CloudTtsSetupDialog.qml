import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.components as Components

import "../components"

Kirigami.Dialog {
    id: cloudDlg
    title: i18n("Cloud Speech Providers")
    preferredWidth: Kirigami.Units.gridUnit * 34
    padding: Kirigami.Units.largeSpacing
    standardButtons: Kirigami.Dialog.NoButton

    property int selectedProvider: 0
    property string providerError: ""

    function openForProvider(index) {
        selectedProvider = index
        providerSelector.selectedIndex = index
        open()
    }

    onOpened: {
        providerError = ""
        if (wingmate.speechConfigs && wingmate.speechConfigs.azureEndpoint) {
            azEndpoint.text = wingmate.speechConfigs.azureEndpoint
        }
        if (wingmate.speechConfigs && wingmate.speechConfigs.elevenLabsConfigured) {
            wingmate.loadElevenLabsUsage()
        }
    }

    Connections {
        target: wingmate
        function onCloudConfigSaved(provider, ok, errorMessage) {
            if (ok) {
                cloudDlg.providerError = ""
                if (provider === "elevenlabs") elKey.text = ""
                if (provider === "azure") azKey.text = ""
                if (provider === "google") gKey.text = ""
            } else {
                cloudDlg.providerError = errorMessage || i18n("Could not verify credentials.")
            }
        }
    }

    readonly property var speechCfg: wingmate.speechConfigs || {}

    ColumnLayout {
        implicitWidth: Kirigami.Units.gridUnit * 31
        spacing: Kirigami.Units.largeSpacing

        Components.RadioSelector {
            id: providerSelector
            Layout.fillWidth: true
            consistentWidth: true
            selectedIndex: 0
            actions: [
                Kirigami.Action { text: i18n("ElevenLabs"); onTriggered: { cloudDlg.selectedProvider = 0; cloudDlg.providerError = "" } },
                Kirigami.Action { text: i18n("Azure Speech"); onTriggered: { cloudDlg.selectedProvider = 1; cloudDlg.providerError = "" } },
                Kirigami.Action { text: i18n("Google Cloud"); onTriggered: { cloudDlg.selectedProvider = 2; cloudDlg.providerError = "" } }
            ]
        }

        Kirigami.InlineMessage {
            Layout.fillWidth: true
            visible: cloudDlg.providerError.length > 0
            type: Kirigami.MessageType.Error
            text: cloudDlg.providerError
        }

        // ElevenLabs
        ColumnLayout {
            Layout.fillWidth: true
            visible: cloudDlg.selectedProvider === 0
            spacing: Kirigami.Units.smallSpacing

            Kirigami.InlineMessage {
                Layout.fillWidth: true
                visible: true
                type: cloudDlg.speechCfg.elevenLabsConfigured ? Kirigami.MessageType.Positive : Kirigami.MessageType.Information
                text: cloudDlg.speechCfg.elevenLabsConfigured
                      ? i18n("Connected — credentials stay private on this device and are excluded from backups.")
                      : i18n("Not configured. Enter your ElevenLabs API key below.")
            }

            RowLayout {
                Layout.fillWidth: true
                Kirigami.PasswordField {
                    id: elKey
                    Layout.fillWidth: true
                    placeholderText: i18n("ElevenLabs API key")
                    onAccepted: {
                        if (!wingmate.busy && text.trim().length > 0) {
                            cloudDlg.providerError = ""
                            wingmate.saveElevenLabsConfig(text.trim())
                        }
                    }
                }
                Controls.Button {
                    id: elSaveBtn
                    text: wingmate.busy ? i18n("Verifying…") : i18n("Verify & Save")
                    highlighted: true
                    enabled: !wingmate.busy && elKey.text.trim().length > 0
                    onClicked: {
                        cloudDlg.providerError = ""
                        wingmate.saveElevenLabsConfig(elKey.text.trim())
                    }
                    DwellArea { target: elSaveBtn }
                }
                Controls.Button {
                    id: elClearBtn
                    text: i18n("Clear")
                    visible: !!cloudDlg.speechCfg.elevenLabsConfigured
                    onClicked: wingmate.clearElevenLabsConfig()
                    DwellArea { target: elClearBtn }
                }
            }

            ColumnLayout {
                Layout.fillWidth: true
                visible: !!(wingmate.elevenLabsUsage && wingmate.elevenLabsUsage.includedCredits > 0)
                spacing: 4
                Controls.Label {
                    text: i18n("Usage: %1 / %2 credits (~%3 min left)",
                               wingmate.elevenLabsUsage.creditsUsed || 0,
                               wingmate.elevenLabsUsage.includedCredits || 0,
                               Math.round(wingmate.elevenLabsUsage.estimatedSpeechMinutesRemaining || 0))
                    font.bold: true
                }
                Controls.ProgressBar {
                    Layout.fillWidth: true
                    from: 0
                    to: Math.max(1, wingmate.elevenLabsUsage.includedCredits || 1)
                    value: wingmate.elevenLabsUsage.creditsUsed || 0
                }
            }

            Kirigami.Separator { Layout.fillWidth: true }
            Controls.Label { text: i18n("Design a Custom Voice"); font.bold: true }
            RowLayout {
                Layout.fillWidth: true
                Controls.TextField {
                    id: elDesc
                    Layout.fillWidth: true
                    placeholderText: i18n("Describe voice (e.g. warm calm conversational pace)")
                }
                Controls.Button {
                    text: i18n("Generate Previews")
                    enabled: !wingmate.busy && !!cloudDlg.speechCfg.elevenLabsConfigured && elDesc.text.trim().length > 0
                    onClicked: wingmate.designElevenLabsVoice(elDesc.text.trim())
                }
            }
            Repeater {
                model: wingmate.elevenLabsPreviews
                delegate: RowLayout {
                    Layout.fillWidth: true
                    Controls.Button {
                        text: i18n("Play #%1", index + 1)
                        icon.name: "media-playback-start-symbolic"
                        onClicked: wingmate.playLocalAudioFile(modelData.audioPath)
                    }
                    Controls.TextField {
                        id: saveName
                        Layout.fillWidth: true
                        placeholderText: i18n("Voice name")
                    }
                    Controls.Button {
                        text: i18n("Save")
                        onClicked: wingmate.saveDesignedElevenLabsVoice(saveName.text.trim() || i18n("Custom Voice"), elDesc.text, modelData.previewId)
                    }
                }
            }
        }

        // Azure Speech
        ColumnLayout {
            Layout.fillWidth: true
            visible: cloudDlg.selectedProvider === 1
            spacing: Kirigami.Units.smallSpacing

            Kirigami.InlineMessage {
                Layout.fillWidth: true
                visible: true
                type: cloudDlg.speechCfg.azureConfigured ? Kirigami.MessageType.Positive : Kirigami.MessageType.Information
                text: cloudDlg.speechCfg.azureConfigured
                      ? i18n("Connected: %1", cloudDlg.speechCfg.azureEndpoint)
                      : i18n("Not configured. Enter your Azure Speech endpoint and subscription key.")
            }
            Controls.TextField {
                id: azEndpoint
                Layout.fillWidth: true
                placeholderText: i18n("Endpoint (e.g. https://westeurope.api.cognitive.microsoft.com/)")
                onAccepted: azKey.forceActiveFocus()
            }
            Kirigami.PasswordField {
                id: azKey
                Layout.fillWidth: true
                placeholderText: i18n("Azure Speech subscription key")
                onAccepted: {
                    if (!wingmate.busy && azEndpoint.text.trim().length > 0 && text.trim().length > 0) {
                        cloudDlg.providerError = ""
                        wingmate.saveAzureConfig(azEndpoint.text.trim(), text.trim())
                    }
                }
            }
            RowLayout {
                Controls.Button {
                    id: azSaveBtn
                    text: wingmate.busy ? i18n("Verifying…") : i18n("Save & Load Voices")
                    highlighted: true
                    enabled: !wingmate.busy && azEndpoint.text.trim().length > 0 && azKey.text.trim().length > 0
                    onClicked: {
                        cloudDlg.providerError = ""
                        wingmate.saveAzureConfig(azEndpoint.text.trim(), azKey.text.trim())
                    }
                    DwellArea { target: azSaveBtn }
                }
                Controls.Button {
                    id: azClearBtn
                    text: i18n("Clear")
                    visible: !!cloudDlg.speechCfg.azureConfigured
                    onClicked: wingmate.clearAzureConfig()
                    DwellArea { target: azClearBtn }
                }
            }
        }

        // Google Cloud TTS
        ColumnLayout {
            Layout.fillWidth: true
            visible: cloudDlg.selectedProvider === 2
            spacing: Kirigami.Units.smallSpacing

            Kirigami.InlineMessage {
                Layout.fillWidth: true
                visible: true
                type: cloudDlg.speechCfg.googleConfigured ? Kirigami.MessageType.Positive : Kirigami.MessageType.Information
                text: cloudDlg.speechCfg.googleConfigured
                      ? i18n("Connected — credentials stay private on this device and are excluded from backups.")
                      : i18n("Not configured. Enter your Google Cloud Text-to-Speech API key.")
            }
            Kirigami.PasswordField {
                id: gKey
                Layout.fillWidth: true
                placeholderText: i18n("Google Cloud Text-to-Speech API key")
                onAccepted: {
                    if (!wingmate.busy && text.trim().length > 0) {
                        cloudDlg.providerError = ""
                        wingmate.saveGoogleConfig(text.trim())
                    }
                }
            }
            RowLayout {
                Controls.Button {
                    id: gSaveBtn
                    text: wingmate.busy ? i18n("Verifying…") : i18n("Verify & Save")
                    highlighted: true
                    enabled: !wingmate.busy && gKey.text.trim().length > 0
                    onClicked: {
                        cloudDlg.providerError = ""
                        wingmate.saveGoogleConfig(gKey.text.trim())
                    }
                    DwellArea { target: gSaveBtn }
                }
                Controls.Button {
                    id: gClearBtn
                    text: i18n("Clear")
                    visible: !!cloudDlg.speechCfg.googleConfigured
                    onClicked: wingmate.clearGoogleConfig()
                    DwellArea { target: gClearBtn }
                }
            }
        }

        RowLayout {
            Layout.fillWidth: true
            Controls.BusyIndicator {
                running: wingmate.busy
                visible: wingmate.busy
                implicitWidth: Kirigami.Units.iconSizes.smallMedium
                implicitHeight: Kirigami.Units.iconSizes.smallMedium
            }
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: cloudCloseBtn
                text: i18n("Close")
                icon.name: "dialog-close"
                onClicked: cloudDlg.close()
                DwellArea { target: cloudCloseBtn }
            }
        }
    }
}
