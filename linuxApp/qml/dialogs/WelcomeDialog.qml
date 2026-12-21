import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami

import "../components"

Kirigami.Dialog {
    id: welcomeDlg
    title: i18n("Welcome to Wingmate")
    preferredWidth: Kirigami.Units.gridUnit * 30
    padding: Kirigami.Units.largeSpacing
    standardButtons: Kirigami.Dialog.NoButton
    showCloseButton: false
    closePolicy: Controls.Popup.NoAutoClose

    function finishWelcome(installKRunner) {
        if (installKRunner && !wingmate.krunnerInstalled) {
            wingmate.installDesktopIntegration()
        }
        wingmate.updateSettings({ welcomeFlowStarted: true, welcomeFlowCompleted: true })
        welcomeDlg.close()
    }

    ColumnLayout {
        implicitWidth: Kirigami.Units.gridUnit * 27
        spacing: Kirigami.Units.largeSpacing

        Kirigami.Heading {
            text: i18n("Simple by default, powerful when needed.")
            level: 2
            wrapMode: Text.WordWrap
            Layout.fillWidth: true
        }

        Controls.Label {
            text: i18n("Type messages, save everyday phrases, or open symbol Screens. Your phrases, Screens, and history stay on this computer; optional cloud voices and symbol search only use the network when you choose them.")
            wrapMode: Text.WordWrap
            Layout.fillWidth: true
        }

        Controls.CheckBox {
            id: installKRunnerCheck
            checked: false
            visible: wingmate.plasmaAvailable && !wingmate.krunnerInstalled
            text: i18n("Also install the KDE KRunner plugin (optional — press Alt+Space and type 'say hello')")
        }

        RowLayout {
            Layout.fillWidth: true
            spacing: Kirigami.Units.smallSpacing
            Controls.Button {
                id: welcomeTestBtn
                visible: wingmate.speechAvailable
                text: i18n("Test Voice")
                icon.name: "audio-speakers-symbolic"
                onClicked: wingmate.testVoice(i18n("Welcome to Wingmate."))
                DwellArea { target: welcomeTestBtn }
            }
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: welcomeSkipBtn
                text: i18n("Skip")
                icon.name: "dialog-cancel"
                onClicked: welcomeDlg.finishWelcome(false)
                DwellArea { target: welcomeSkipBtn }
            }
            Controls.Button {
                id: welcomeStartBtn
                text: i18n("Start Communicating")
                icon.name: "dialog-ok-apply"
                highlighted: true
                onClicked: welcomeDlg.finishWelcome(installKRunnerCheck.visible && installKRunnerCheck.checked)
                DwellArea { target: welcomeStartBtn }
            }
        }
    }
}
