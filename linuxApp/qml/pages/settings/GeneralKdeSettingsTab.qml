import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../../dialogs"

FormCard.FormCardPage {
    id: generalTab
    title: i18n("Desktop Integration")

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
