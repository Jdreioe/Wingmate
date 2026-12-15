import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../../dialogs"

FormCard.FormCardPage {
    id: generalTab
    title: i18n("Desktop Integration")
    objectName: "generalSettingsPage"

    readonly property var s: wingmate.settings || {}

    readonly property var startupModeChoices: [
        { mode: "Keyboard", label: i18n("Typing") },
        { mode: "Screens", label: i18n("Screens") }
    ]

    readonly property var startupScreenChoices: {
        const choices = [{ id: "", label: i18n("Screen library") }]
        const screens = wingmate.screens || []
        for (let i = 0; i < screens.length; i++) {
            const set = screens[i] && screens[i].boardSet
            if (!set || !set.id) continue
            if (String(set.kind || "user").toLowerCase() === "typing") continue
            choices.push({ id: set.id, label: set.name || i18n("Screen") })
        }
        return choices
    }

    readonly property bool savedStartupScreenMissing: {
        const id = s.startupBoardSetId || ""
        if (!id) return false
        for (let i = 0; i < startupScreenChoices.length; i++) {
            if (startupScreenChoices[i].id === id) return false
        }
        return true
    }

    readonly property string eligibleStartupScreensText: {
        const lines = []
        for (let i = 0; i < startupScreenChoices.length; i++) {
            lines.push(startupScreenChoices[i].id + "\t" + startupScreenChoices[i].label)
        }
        return lines.join("\n")
    }

    function startupModeIndex(mode) {
        return String(mode || "Keyboard").toLowerCase() === "screens" ? 1 : 0
    }

    function startupScreenIndex(savedId, choices) {
        const id = savedId || ""
        const list = choices || []
        for (let i = 0; i < list.length; i++) {
            if (list[i].id === id) return i
        }
        return 0
    }

    FormCard.FormHeader { title: i18n("Open at startup") }
    FormCard.FormCard {
        FormCard.FormComboBoxDelegate {
            objectName: "startupModeCombo"
            text: i18n("Open at startup")
            description: i18n("Typing, the Screens library, or a Screen you choose.")
            model: generalTab.startupModeChoices
            textRole: "label"
            currentIndex: generalTab.startupModeIndex(s.startupMode)
            onActivated: function(idx) {
                wingmate.updateSettings({ startupMode: generalTab.startupModeChoices[idx].mode })
            }
        }

        FormCard.FormDelegateSeparator { visible: generalTab.startupModeIndex(s.startupMode) === 1 }

        FormCard.FormComboBoxDelegate {
            objectName: "startupScreenCombo"
            visible: generalTab.startupModeIndex(s.startupMode) === 1
            text: i18n("Screen to open")
            description: generalTab.savedStartupScreenMissing
                         ? i18n("The saved Screen is no longer available. Choose the library or another Screen.")
                         : i18n("Opens this Screen after startup. The library opens when no Screen is chosen.")
            model: generalTab.startupScreenChoices
            textRole: "label"
            currentIndex: generalTab.startupScreenIndex(s.startupBoardSetId, generalTab.startupScreenChoices)
            onActivated: function(idx) {
                const choice = generalTab.startupScreenChoices[idx]
                wingmate.updateSettings({
                    startupMode: "Screens",
                    startupBoardSetId: choice ? choice.id : ""
                })
            }
        }
    }

    WelcomeDialog {
        id: localWelcomeDialog
        parent: generalTab.Controls.Overlay.overlay
    }

    FormCard.FormHeader { visible: wingmate.plasmaAvailable; title: i18n("KDE Plasma Integration") }
    FormCard.FormCard {
        visible: wingmate.plasmaAvailable
        FormCard.FormTextDelegate {
            text: i18n("KRunner Plugin & Desktop Launcher")
            description: wingmate.krunnerInstalled
                         ? i18n("Installed — press Alt+Space anywhere and type 'say <text>' or 'wm <phrase>'.")
                         : i18n("Not yet installed into ~/.local/share/krunner/dbusplugins/.")
        }

        FormCard.FormDelegateSeparator {}

        FormCard.FormButtonDelegate {
            text: wingmate.krunnerInstalled ? i18n("Reinstall KRunner & Launcher") : i18n("Install KRunner & Launcher")
            description: i18n("Writes the KDE launcher, KRunner D-Bus plugin, and session D-Bus service")
            icon.name: "system-search-symbolic"
            onClicked: wingmate.installDesktopIntegration()
        }

        FormCard.FormDelegateSeparator { visible: wingmate.krunnerInstalled }

        FormCard.FormButtonDelegate {
            visible: wingmate.krunnerInstalled
            text: i18n("Uninstall KDE Integration")
            description: i18n("Remove the local KRunner plugin and D-Bus auto-start service")
            icon.name: "edit-delete-symbolic"
            onClicked: wingmate.uninstallDesktopIntegration()
        }

        FormCard.FormDelegateSeparator { visible: hasSystemTray }

        FormCard.FormSwitchDelegate {
            visible: hasSystemTray
            text: i18n("Keep running in system tray when closed")
            description: i18n("Closing the window minimizes Wingmate to the Plasma tray so KRunner and shortcuts stay instant")
            checked: wingmate.hideToTrayOnClose
            onToggled: wingmate.setHideToTrayOnClose(checked)
        }

        FormCard.FormDelegateSeparator {}

        FormCard.FormSwitchDelegate {
            text: i18n("Allow KRunner & D-Bus external speech")
            description: i18n("Allow KDE KRunner and local session D-Bus clients to trigger speech and Call Mic controls (shows a visible notice)")
            checked: wingmate.dbusExternalControlEnabled
            onToggled: wingmate.setDbusExternalControlEnabled(checked)
        }

        FormCard.FormDelegateSeparator {
            below: dbusCollapsible.itemBelowPrev
        }

        FormCard.FormDelegateCollapsible {
            id: dbusCollapsible
            text: i18n("D-Bus Service & Technical Endpoints")
            description: "io.github.jdreioe.wingmate (/Wingmate & /KRunner)"

            FormCard.FormTextDelegate {
                text: i18n("App Interface")
                description: "io.github.jdreioe.wingmate.App at /Wingmate — Speak, ShowWindow, ToggleCallAudio, SwapHeldMessage, OpenPartnerDisplay"
            }
            FormCard.FormDelegateSeparator {}
            FormCard.FormTextDelegate {
                text: i18n("KRunner Interface")
                description: "org.kde.krunner1 at /KRunner — Match, Actions, Run, Teardown"
            }
        }
    }

    FormCard.FormHeader { title: i18n("Shortcuts & Setup") }
    FormCard.FormCard {
        FormCard.FormDelegateCollapsible {
            id: shortcutsCollapsible
            text: i18n("Keyboard Shortcuts")
            description: i18n("Reference for global Wingmate keyboard shortcuts")

            FormCard.FormTextDelegate { visible: wingmate.speechAvailable; text: i18n("Speak message"); description: "Ctrl + Enter" }
            FormCard.FormDelegateSeparator { visible: wingmate.speechAvailable }
            FormCard.FormTextDelegate { text: i18n("Hold or swap message"); description: "Ctrl + H" }
            FormCard.FormDelegateSeparator {}
            FormCard.FormTextDelegate { text: i18n("Clear message"); description: "Ctrl + L" }
            FormCard.FormDelegateSeparator {}
            FormCard.FormTextDelegate { text: i18n("Switch views and settings"); description: i18n("Ctrl + 1 (Typing) · Ctrl + 2 (Screens) · Ctrl + , (Configure Wingmate)") }
            FormCard.FormDelegateSeparator {}
            FormCard.FormTextDelegate { text: i18n("Focus Mode, Partner Display & Find"); description: i18n("F11 or Ctrl + Shift + F (Esc to exit) · Ctrl + Shift + D · Ctrl + F") }
        }

        FormCard.FormDelegateSeparator {
            above: shortcutsCollapsible.itemAboveNext
        }

        FormCard.FormButtonDelegate {
            text: i18n("Re-open Welcome Guide")
            description: wingmate.plasmaAvailable ? i18n("Walk through voice test and KDE KRunner setup again") : ""
            icon.name: "help-about-symbolic"
            onClicked: localWelcomeDialog.open()
        }
    }

    Item { Layout.preferredHeight: Kirigami.Units.largeSpacing }
}
