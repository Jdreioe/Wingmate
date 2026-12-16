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
    readonly property var usage: wingmate.usageLog || {}
    readonly property bool usageEnabled: usage.enabled === true
    // null when the record exists but cannot be read; undefined until the first status arrives.
    readonly property var usageCount: usage.eventCount

    Component.onCompleted: wingmate.refreshUsageLog()

    Kirigami.PromptDialog {
        id: usageConsentDialog
        parent: privacyTab.Controls.Overlay.overlay
        title: i18n("Keep a Local Usage Record?")
        subtitle: i18n("Wingmate will save the time and exact words of each Phrase and Screen Button you select and each Message you speak. Hover and touch previews, voice tests, passwords and diagnostic logs are not recorded.\n\nThe record stays in a file on this computer:\n%1\n\nIt is separate from Spoken History, is never sent anywhere and is left out of backups, Screen exports and synced folders. Turn it off at any time. Delete it here with Delete Usage Record.", privacyTab.usage.folder || "")
        standardButtons: Kirigami.Dialog.NoButton
        RowLayout {
            Layout.fillWidth: true
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: usageConsentCancelBtn
                text: i18n("Keep Off")
                icon.name: "dialog-cancel"
                onClicked: usageConsentDialog.close()
                DwellArea { target: usageConsentCancelBtn }
            }
            Controls.Button {
                id: usageConsentConfirmBtn
                text: i18n("Turn On")
                icon.name: "dialog-ok-apply"
                onClicked: {
                    wingmate.setUsageLoggingEnabled(true)
                    usageConsentDialog.close()
                }
                DwellArea { target: usageConsentConfirmBtn }
            }
        }
    }

    Kirigami.PromptDialog {
        id: clearUsageConfirm
        parent: privacyTab.Controls.Overlay.overlay
        title: i18n("Delete Usage Record?")
        subtitle: typeof privacyTab.usageCount === "number"
                  ? i18np("This permanently removes 1 recorded event from this computer.", "This permanently removes all %1 recorded events from this computer.", privacyTab.usageCount)
                  : i18n("This permanently removes the usage record from this computer.")
        standardButtons: Kirigami.Dialog.NoButton
        RowLayout {
            Layout.fillWidth: true
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: usageClearCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                onClicked: clearUsageConfirm.close()
                DwellArea { target: usageClearCancelBtn }
            }
            Controls.Button {
                id: usageClearConfirmBtn
                text: i18n("Delete Record")
                icon.name: "edit-delete"
                onClicked: {
                    wingmate.clearUsageLog()
                    clearUsageConfirm.close()
                }
                DwellArea { target: usageClearConfirmBtn }
            }
        }
    }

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

    FormCard.FormHeader { title: i18n("Usage Record") }
    FormCard.FormCard {
        FormCard.FormSwitchDelegate {
            id: usageSwitch
            text: i18n("Keep a Local Usage Record")
            description: i18n("Off by default. Saves the words you select and speak on this computer for review with a Supporter. Independent of Spoken History and anonymous reporting.")
            checked: privacyTab.usageEnabled
            onToggled: {
                const wanted = checked
                // The saved choice drives the switch; turning on first explains what is stored.
                checked = Qt.binding(() => privacyTab.usageEnabled)
                if (wanted) usageConsentDialog.open()
                else wingmate.setUsageLoggingEnabled(false)
            }
        }
        FormCard.AbstractFormDelegate {
            visible: privacyTab.usage.writeFailed === true
            background: null
            contentItem: Kirigami.InlineMessage {
                visible: true
                type: Kirigami.MessageType.Error
                text: i18n("The last event could not be saved. Communication is not affected. Check that the usage record folder exists and is writable.")
            }
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormTextDelegate {
            text: i18n("Stored events")
            description: privacyTab.usageCount === null
                         ? i18n("The usage record could not be read.")
                         : typeof privacyTab.usageCount === "number"
                           ? i18np("1 event stored on this computer", "%1 events stored on this computer", privacyTab.usageCount)
                           : i18n("Checking…")
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormButtonDelegate {
            text: i18n("Show Usage Record Folder")
            description: privacyTab.usage.folder || ""
            icon.name: "folder-open"
            enabled: privacyTab.usageCount !== 0 && privacyTab.usageCount !== undefined
            onClicked: wingmate.openUsageLogFolder()
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormButtonDelegate {
            text: i18n("Delete Usage Record…")
            icon.name: "edit-delete"
            enabled: privacyTab.usageCount !== 0 && privacyTab.usageCount !== undefined
            onClicked: clearUsageConfirm.open()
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
