import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../../components"
import "../../dialogs"

FormCard.FormCardPage {
    id: speechTab
    title: i18n("Speech")

    property var openModuleCallback: null

    readonly property var s: wingmate.settings || {}
    readonly property var cfg: wingmate.speechConfigs || {}
    readonly property var engineIds: ["SYSTEM", "ELEVENLABS", "AZURE_USER_RESOURCE", "GOOGLE_CLOUD"]
    readonly property var engineLabels: [
        Qt.platform.os === "windows" ? i18n("Windows (offline)") : i18n("System (espeak-ng)"),
        i18n("ElevenLabs"),
        i18n("Azure Speech"),
        i18n("Google Cloud TTS")
    ]

    actions: [
        Kirigami.Action {
            text: i18n("Test Voice")
            icon.name: "audio-speakers-symbolic"
            onTriggered: wingmate.testVoice(i18n("Hello, this is my Wingmate voice."))
        },
        Kirigami.Action {
            text: i18n("Refresh Voices")
            icon.name: "view-refresh-symbolic"
            onTriggered: wingmate.refreshVoices()
        }
    ]

    Timer {
        id: rateSaveTimer
        interval: 220
        repeat: false
        property real pendingRate: 1.0
        onTriggered: wingmate.updateSettings({ speechRate: pendingRate })
    }

    readonly property var cache: wingmate.speechCache || {}
    readonly property var cacheLimitIds: ["off", "100mb", "500mb", "1gb"]
    readonly property var cacheLimitLabels: [
        i18n("Off"),
        i18n("Up to 100 MB"),
        i18n("Up to 500 MB"),
        i18n("Up to 1 GB")
    ]

    // The languages, and the voices installed for them, can change while this page is open.
    Connections {
        target: wingmate
        function onSettingsChanged() { wingmate.refreshBackupVoices() }
        function onVoicesChanged() { wingmate.refreshBackupVoices() }
    }

    Component.onCompleted: {
        wingmate.refreshSpeechCache()
        wingmate.refreshBackupVoices()
        if (wingmate.callAudioAvailable) wingmate.refreshMicrophones()
    }

    Component.onDestruction: {
        if (rateSaveTimer.running) {
            rateSaveTimer.stop()
            wingmate.updateSettings({ speechRate: rateSaveTimer.pendingRate })
        }
    }

    CloudTtsSetupDialog {
        id: localCloudTtsDialog
        parent: speechTab.Controls.Overlay.overlay
        onClosed: {
            engineCombo.currentIndex = Math.max(0, speechTab.engineIds.indexOf((wingmate.settings && wingmate.settings.ttsEngine) || "SYSTEM"))
        }
    }

    FormCard.FormHeader { title: i18n("Voice & Engine") }
    FormCard.FormCard {
        FormCard.FormComboBoxDelegate {
            id: engineCombo
            text: i18n("Speech Engine")
            description: Qt.platform.os === "windows" ? i18n("Installed Windows voices or cloud speech") : i18n("Local offline espeak-ng synthesis (Orca-safe) or cloud neural voices")
            model: speechTab.engineLabels
            currentIndex: Math.max(0, speechTab.engineIds.indexOf(s.ttsEngine || "SYSTEM"))
            onActivated: function(idx) {
                const eng = speechTab.engineIds[idx]
                if (eng === "ELEVENLABS" && !cfg.elevenLabsConfigured) {
                    currentIndex = Math.max(0, speechTab.engineIds.indexOf(s.ttsEngine || "SYSTEM"))
                    localCloudTtsDialog.openForProvider(0)
                    return
                }
                if (eng === "AZURE_USER_RESOURCE" && !cfg.azureConfigured) {
                    currentIndex = Math.max(0, speechTab.engineIds.indexOf(s.ttsEngine || "SYSTEM"))
                    localCloudTtsDialog.openForProvider(1)
                    return
                }
                if (eng === "GOOGLE_CLOUD" && !cfg.googleConfigured) {
                    currentIndex = Math.max(0, speechTab.engineIds.indexOf(s.ttsEngine || "SYSTEM"))
                    localCloudTtsDialog.openForProvider(2)
                    return
                }
                wingmate.setTtsEngine(eng)
            }
            Connections {
                target: wingmate
                function onSettingsChanged() {
                    engineCombo.currentIndex = Math.max(0, speechTab.engineIds.indexOf((wingmate.settings && wingmate.settings.ttsEngine) || "SYSTEM"))
                }
            }
        }

        FormCard.FormDelegateSeparator {}

        FormCard.FormComboBoxDelegate {
            text: i18n("Voice")
            description: {
                if (Qt.platform.os === "windows" && s.ttsEngine === "SYSTEM") {
                    if (!wingmate.voices.length)
                        return i18n("Install a voice in Windows Speech settings, then choose Refresh Voices.")
                    if ((s.voice || "").startsWith("windows:") && !wingmate.voices.some(v => v.name === s.voice))
                        return i18n("Your saved voice is unavailable. Choose a replacement or reinstall it and refresh voices.")
                }
                return i18np("1 voice available for active engine", "%1 voices available for active engine", wingmate.voices.length)
            }
            model: wingmate.voices
            textRole: "displayName"
            currentIndex: {
                const selName = (wingmate.selectedVoice && wingmate.selectedVoice.name) ? wingmate.selectedVoice.name : ""
                for (let i = 0; i < wingmate.voices.length; i++) {
                    if (wingmate.voices[i].name === selName) return i
                }
                return 0
            }
            onActivated: function(idx) {
                if (wingmate.voices[idx]) wingmate.selectVoice(wingmate.voices[idx])
            }
        }

        FormCard.FormDelegateSeparator {}

        FormCard.FormButtonDelegate {
            text: i18n("Cloud Speech Providers")
            description: {
                let configured = []
                if (cfg.elevenLabsConfigured) configured.push(i18n("ElevenLabs"))
                if (cfg.azureConfigured) configured.push(i18n("Azure"))
                if (cfg.googleConfigured) configured.push(i18n("Google Cloud"))
                return configured.length > 0
                       ? i18n("Configured: %1", configured.join(", "))
                       : i18n("Set up ElevenLabs, Azure Speech, or Google Cloud TTS")
            }
            icon.name: "network-server-symbolic"
            onClicked: localCloudTtsDialog.open()
        }

        FormCard.FormDelegateSeparator {}

        FormCard.FormButtonDelegate {
            text: i18n("Pronunciation Dictionary")
            description: wingmate.pronunciations.length === 0
                         ? i18n("Customize how names, acronyms, or words are pronounced")
                         : i18np("1 custom pronunciation rule", "%1 custom pronunciation rules", wingmate.pronunciations.length)
            icon.name: "accessories-dictionary-symbolic"
            onClicked: if (speechTab.openModuleCallback) speechTab.openModuleCallback("pronunciation")
        }
    }

    readonly property bool usesCloudVoice: !!s.ttsEngine && s.ttsEngine !== "SYSTEM"

    FormCard.FormHeader {
        visible: speechTab.usesCloudVoice
        title: i18n("Backup Voice")
    }
    FormCard.FormCard {
        visible: speechTab.usesCloudVoice

        FormCard.FormTextDelegate {
            text: i18n("Speaks when the cloud voice cannot")
            description: i18n("A system voice takes over when you are offline or the provider fails. Choose one for each language you use.")
        }

        Repeater {
            model: wingmate.backupVoices
            delegate: ColumnLayout {
                id: backupVoiceRow
                required property var modelData
                readonly property string languageName: Qt.locale(modelData.language).nativeLanguageName || modelData.language
                spacing: 0
                Layout.fillWidth: true

                FormCard.FormDelegateSeparator {}
                FormCard.FormComboBoxDelegate {
                    objectName: "backupVoice-" + backupVoiceRow.modelData.language
                    text: i18n("Backup voice for %1", backupVoiceRow.languageName)
                    description: backupVoiceRow.modelData.voices.length > 0
                                 ? "" : i18n("No system voice is installed for this language.")
                    model: [i18n("System default")].concat(backupVoiceRow.modelData.voices.map(v => v.displayName || v.name))
                    currentIndex: backupVoiceRow.modelData.voices.findIndex(v => v.name === backupVoiceRow.modelData.selected) + 1
                    onActivated: function(idx) {
                        wingmate.setBackupVoice(backupVoiceRow.modelData.language,
                                                idx === 0 ? "" : backupVoiceRow.modelData.voices[idx - 1].name)
                    }
                }
                FormCard.FormButtonDelegate {
                    text: i18n("Test backup voice for %1", backupVoiceRow.languageName)
                    icon.name: "audio-speakers-symbolic"
                    onClicked: wingmate.testBackupVoice(backupVoiceRow.modelData.language, i18n("Hello, this is my Wingmate voice."))
                }
            }
        }
    }

    FormCard.FormHeader { title: i18n("Playback & Behavior") }
    FormCard.FormCard {
        FormCard.FormSliderDelegate {
            label: i18n("Speech Rate")
            valueText: Math.round(value * 100) + "%"
            from: 0.5
            to: 2.0
            stepSize: 0.05
            value: s.speechRate || 1.0
            onMoved: {
                rateSaveTimer.pendingRate = value
                rateSaveTimer.restart()
            }
        }

        FormCard.FormDelegateSeparator {}

        FormCard.FormTextDelegate {
            text: i18n("Speech Policy")
            description: i18n("Choose whether selections speak immediately or wait until Speak is pressed")
        }

        FormCard.FormRadioSelectorDelegate {
            consistentWidth: true
            selectedIndex: s.speechPolicy === "SentenceOnly" ? 1 : 0
            actions: [
                Kirigami.Action {
                    text: i18n("Speak Immediately")
                    icon.name: "media-playback-start-symbolic"
                    onTriggered: wingmate.updateSettings({ speechPolicy: "Immediate" })
                },
                Kirigami.Action {
                    text: i18n("Compose Until Speak")
                    icon.name: "document-edit-symbolic"
                    onTriggered: wingmate.updateSettings({ speechPolicy: "SentenceOnly" })
                }
            ]
        }
    }

    Kirigami.PromptDialog {
        id: clearSpeechCacheConfirm
        parent: speechTab.Controls.Overlay.overlay
        title: i18n("Clear Speech Cache?")
        subtitle: i18n("This removes %1 of generated speech. Spoken History, personal recordings, symbols, cloud credentials, the Message and the Held message are kept. Clearing cannot be undone.\n\nAfterwards, cloud voices generate speech again when online. Offline, Wingmate uses the system voice and tells you.", speechTab.cache.usedText || "")
        standardButtons: Kirigami.Dialog.NoButton
        RowLayout {
            Layout.fillWidth: true
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: speechCacheCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                onClicked: clearSpeechCacheConfirm.close()
                DwellArea { target: speechCacheCancelBtn }
            }
            Controls.Button {
                id: speechCacheConfirmBtn
                text: i18n("Clear Speech Cache")
                icon.name: "edit-clear-symbolic"
                onClicked: {
                    wingmate.clearSpeechCache()
                    clearSpeechCacheConfirm.close()
                }
                DwellArea { target: speechCacheConfirmBtn }
            }
        }
    }

    FormCard.FormHeader { title: i18n("Generated Speech Storage") }
    FormCard.FormCard {
        FormCard.FormComboBoxDelegate {
            id: cacheLimitCombo
            text: i18n("Keep generated speech")
            description: speechTab.cache.limit === "off"
                         ? i18n("Cloud voices create new audio for every message, which needs a connection and counts toward provider usage each time. History spoken from now on cannot replay that voice offline.")
                         : i18n("Kept cloud speech replays offline from History and is not requested from the provider again. The oldest audio is removed when the limit is reached.")
            model: speechTab.cacheLimitLabels
            enabled: speechTab.cache.limit !== undefined
            currentIndex: Math.max(0, speechTab.cacheLimitIds.indexOf(speechTab.cache.limit || "100mb"))
            onActivated: function(idx) { wingmate.setSpeechCacheLimit(speechTab.cacheLimitIds[idx]) }
        }

        FormCard.FormDelegateSeparator {}

        FormCard.FormButtonDelegate {
            text: i18n("Clear Speech Cache…")
            description: speechTab.cache.usedText === undefined
                         ? i18n("Measuring storage…")
                         : (speechTab.cache.fileCount > 0
                            ? i18np("1 file, %2 of generated speech", "%1 files, %2 of generated speech", speechTab.cache.fileCount, speechTab.cache.usedText)
                            : i18n("No generated speech is stored"))
            icon.name: "edit-clear-symbolic"
            enabled: speechTab.cache.fileCount > 0
            onClicked: {
                wingmate.refreshSpeechCache()
                clearSpeechCacheConfirm.open()
            }
        }
    }

    FormCard.FormHeader { visible: wingmate.callAudioAvailable; title: i18n("Speak into Calls & Apps (PipeWire)") }
    FormCard.FormCard {
        visible: wingmate.callAudioAvailable
        FormCard.FormSwitchDelegate {
            text: i18n("Enable Wingmate Virtual Microphone")
            description: wingmate.callAudioStatus
            icon.name: "audio-input-microphone-symbolic"
            enabled: !wingmate.callAudioBusy
            checked: wingmate.callAudioEnabled
            onToggled: wingmate.setCallAudioEnabled(checked)
        }

        FormCard.FormDelegateSeparator {}

        FormCard.FormSwitchDelegate {
            text: i18n("Include my real microphone")
            description: i18n("Mix your physical microphone with Wingmate speech so others hear both on Wingmate Virtual Mic without echo")
            enabled: !wingmate.callAudioBusy
            checked: wingmate.callMixRealMic
            onToggled: wingmate.setCallMixRealMic(checked)
        }

        FormCard.FormDelegateSeparator { visible: wingmate.callMixRealMic }

        FormCard.FormComboBoxDelegate {
            id: realMicCombo
            visible: wingmate.callMixRealMic
            text: i18n("Physical Microphone")
            description: i18n("Microphone mixed alongside Wingmate speech into Wingmate Virtual Mic")
            enabled: !wingmate.callAudioBusy
            model: wingmate.availableMicrophones
            textRole: "description"
            currentIndex: {
                const target = wingmate.callRealMicSource || ""
                for (let i = 0; i < wingmate.availableMicrophones.length; i++) {
                    if (wingmate.availableMicrophones[i].name === target) return i
                }
                return 0
            }
            onActivated: function(idx) {
                if (wingmate.availableMicrophones[idx]) {
                    wingmate.setCallRealMicSource(wingmate.availableMicrophones[idx].name)
                }
            }
        }

        FormCard.FormDelegateSeparator {
            below: callDetailsCollapsible.itemBelowPrev
        }

        FormCard.FormDelegateCollapsible {
            id: callDetailsCollapsible
            text: i18n("Call Introduction Details")
            description: (s.userName && s.userName.length > 0)
                         ? i18n("Your name: %1", s.userName)
                         : i18n("Optional name used for call introductions")

            FormCard.FormTextFieldDelegate {
                label: i18n("Your name")
                text: s.userName || ""
                placeholderText: i18n("Optional name used for call introductions")
                onEditingFinished: wingmate.updateSettings({ userName: text })
            }
        }
    }

    Item { Layout.preferredHeight: Kirigami.Units.largeSpacing }
}
