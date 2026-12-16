import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../../components"

FormCard.FormCardPage {
    id: privacyTab
    title: i18n("Privacy")

    readonly property var s: wingmate.settings || {}
    readonly property int historyCount: (wingmate.typing && wingmate.typing.history) ? wingmate.typing.history.length : 0
    readonly property bool usingCloudVoice: !!(s.ttsEngine && s.ttsEngine !== "SYSTEM")

    Kirigami.PromptDialog {
        id: clearHistoryConfirm
        parent: privacyTab.Controls.Overlay.overlay
        title: i18n("Clear Spoken History?")
        subtitle: i18np("This permanently removes 1 locally stored spoken history entry.", "This permanently removes all %1 locally stored spoken history entries.", privacyTab.historyCount)
        standardButtons: Kirigami.Dialog.NoButton
        RowLayout {
            Layout.fillWidth: true
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: privClearCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                onClicked: clearHistoryConfirm.close()
                DwellArea { target: privClearCancelBtn }
            }
            Controls.Button {
                id: privClearConfirmBtn
                text: i18n("Clear History")
                icon.name: "edit-clear-history-symbolic"
                onClicked: {
                    wingmate.clearHistory()
                    clearHistoryConfirm.close()
                }
                DwellArea { target: privClearConfirmBtn }
            }
        }
    }

    FormCard.FormHeader { title: i18n("Spoken History") }
    FormCard.FormCard {
        FormCard.FormSwitchDelegate {
            text: i18n("Show Spoken History Page")
            description: i18n("Display the read-only History page inside Typing")
            checked: s.historyVisible !== false
            onToggled: wingmate.updateSettings({ historyVisible: checked })
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormSwitchDelegate {
            text: i18n("Experimental Likely Next Page")
            description: i18n("Ranks messages often spoken after your last spoken message, computed locally in memory from visible history")
            enabled: s.historyVisible !== false
            checked: !!s.likelyNextPageEnabled
            onToggled: wingmate.updateSettings({ likelyNextPageEnabled: checked })
        }
        FormCard.FormDelegateSeparator { visible: wingmate.plasmaAvailable }
        FormCard.FormSwitchDelegate {
            visible: wingmate.plasmaAvailable
            text: i18n("Include Spoken History in KRunner")
            description: i18n("Off by default for privacy. When enabled, 'wm <query>' searches in KRunner may also include spoken history. Note: Plasma KRunner may remember typed 'say …' queries if KRunner history is enabled in System Settings.")
            enabled: s.historyVisible !== false
            checked: wingmate.krunnerIncludeHistory
            onToggled: wingmate.setKRunnerIncludeHistory(checked)
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormButtonDelegate {
            text: i18n("Clear Spoken History…")
            description: historyCount === 0
                         ? i18n("History is currently empty")
                         : i18np("1 spoken message stored locally", "%1 spoken messages stored locally", historyCount)
            icon.name: "edit-clear-history-symbolic"
            enabled: historyCount > 0
            onClicked: clearHistoryConfirm.open()
        }
    }

    FormCard.FormHeader { title: i18n("Local-First Ownership & Network Use") }
    FormCard.FormCard {
        FormCard.AbstractFormDelegate {
            visible: privacyTab.usingCloudVoice
            background: null
            contentItem: Kirigami.InlineMessage {
                visible: true
                type: Kirigami.MessageType.Information
                text: i18n("A cloud speech engine is currently active. Spoken text is sent to your configured speech provider for audio synthesis.")
            }
        }
        FormCard.FormDelegateSeparator { visible: privacyTab.usingCloudVoice }
        FormCard.FormTextDelegate {
            text: i18n("Stored privately on this computer")
            description: i18n("Phrases, Screens, history, and settings stay on this computer and are never synced to a Wingmate server. Optional features — cloud voices, symbol search, and starter downloads — contact their respective services only when you use them.")
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormTextDelegate {
            text: i18n("Local Credential Storage")
            description: Qt.platform.os === "windows"
                         ? i18n("Cloud speech API keys and the PBKDF2 editing PIN hash are stored in a secrets.json file in your Windows user profile and excluded from backups. Windows Credential Manager integration is planned for a future release.")
                         : i18n("Cloud speech API keys and the PBKDF2 editing PIN hash are stored locally in an owner-only (0600) secrets.json file and excluded from backups. System keyring (KWallet / Secret Service) integration is planned for a future release.")
        }
    }

    Item { Layout.preferredHeight: Kirigami.Units.largeSpacing }
}
