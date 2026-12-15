import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami

import "../components"

Window {
    id: partnerWin
    title: i18n("Partner Display — Wingmate")
    width: 960
    height: 540
    transientParent: null

    property bool flipped: false
    property bool highContrastDark: true
    property bool controlsAwake: false
    readonly property bool isFullscreen: visibility === Window.FullScreen
    readonly property bool usingOverride: !!(wingmate.partnerOverrideText && wingmate.partnerOverrideText.length > 0)
    readonly property string messageText: usingOverride
                                          ? wingmate.partnerOverrideText
                                          : ((wingmate.session && wingmate.session.activeText) ? wingmate.session.activeText : "")

    onClosing: wingmate.clearPartnerOverrideText()

    function wakeControls() {
        controlsAwake = true
        hideToolbarTimer.restart()
    }

    Timer {
        id: hideToolbarTimer
        interval: 2500
        repeat: false
        onTriggered: {
            if (!toolbarHover.hovered) {
                partnerWin.controlsAwake = false
            }
        }
    }

    color: highContrastDark ? "#111417" : Kirigami.Theme.backgroundColor

    Shortcut {
        sequence: "Escape"
        onActivated: {
            if (partnerWin.isFullscreen) {
                partnerWin.showNormal()
            } else {
                partnerWin.close()
            }
        }
    }

    Shortcut {
        sequence: "F11"
        onActivated: partnerWin.isFullscreen ? partnerWin.showNormal() : partnerWin.showFullScreen()
    }

    Item {
        anchors.fill: parent

        HoverHandler {
            id: windowHover
            onPointChanged: if (partnerWin.isFullscreen) partnerWin.wakeControls()
        }
        TapHandler {
            onTapped: {
                if (partnerWin.isFullscreen) {
                    if (partnerWin.controlsAwake) {
                        partnerWin.controlsAwake = false
                        hideToolbarTimer.stop()
                    } else {
                        partnerWin.wakeControls()
                    }
                }
            }
        }

        // Main large auto-fitting partner text (never reflows when overlay controls show/hide!)
        Item {
            anchors.fill: parent
            anchors.margins: Kirigami.Units.gridUnit * 3
            rotation: partnerWin.flipped ? 180 : 0

            Controls.Label {
                anchors.fill: parent
                text: partnerWin.messageText.length > 0 ? partnerWin.messageText : i18n("Waiting for message…")
                color: {
                    if (partnerWin.messageText.length === 0) {
                        return partnerWin.highContrastDark ? "#9aa5b1" : Kirigami.Theme.disabledTextColor
                    }
                    return partnerWin.highContrastDark ? "#ffffff" : Kirigami.Theme.textColor
                }
                font.pixelSize: Math.round(96 * ((wingmate.settings && wingmate.settings.fontSizeScale) ? wingmate.settings.fontSizeScale : 1.0))
                minimumPixelSize: 22
                fontSizeMode: Text.Fit
                font.bold: true
                wrapMode: Text.WordWrap
                horizontalAlignment: Text.AlignHCenter
                verticalAlignment: Text.AlignVCenter
            }
        }

        // Overlay Breeze toolbar revealed on hover or tap (touch-friendly, never reflows partner text)
        Controls.ToolBar {
            anchors.left: parent.left
            anchors.right: parent.right
            anchors.top: parent.top
            z: 10
            opacity: (!partnerWin.isFullscreen || partnerWin.controlsAwake || toolbarHover.hovered) ? 1.0 : 0.0
            visible: opacity > 0.01

            Behavior on opacity {
                NumberAnimation { duration: Kirigami.Units.shortDuration }
            }

            HoverHandler {
                id: toolbarHover
                onHoveredChanged: if (!hovered && partnerWin.isFullscreen) hideToolbarTimer.restart()
            }

            RowLayout {
                anchors.fill: parent
                anchors.leftMargin: Kirigami.Units.largeSpacing
                anchors.rightMargin: Kirigami.Units.largeSpacing
                spacing: Kirigami.Units.smallSpacing

                Kirigami.Heading {
                    text: i18n("Partner Display")
                    level: 3
                    Layout.fillWidth: true
                }

                Controls.ToolButton {
                    id: partnerDisplaySelectBtn
                    visible: wingmate.availableScreens.length > 1
                    text: i18n("Display")
                    icon.name: "view-presentation-symbolic"
                    onClicked: screenMenu.popup(0, height)
                    DwellArea { target: partnerDisplaySelectBtn }
                    Controls.Menu {
                        id: screenMenu
                        Repeater {
                            model: wingmate.availableScreens
                            delegate: Controls.MenuItem {
                                required property var modelData
                                text: modelData.name || i18n("Display %1", modelData.index + 1)
                                onTriggered: wingmate.moveWindowToScreen(partnerWin, modelData.index)
                            }
                        }
                    }
                }

                Controls.ToolButton {
                    id: partnerContrastBtn
                    text: partnerWin.highContrastDark ? i18n("System Theme") : i18n("High-Contrast Dark")
                    icon.name: "contrast"
                    onClicked: partnerWin.highContrastDark = !partnerWin.highContrastDark
                    DwellArea { target: partnerContrastBtn }
                }

                Controls.ToolButton {
                    id: partnerFlipBtn
                    text: partnerWin.flipped ? i18n("Unflip 180°") : i18n("Flip 180°")
                    icon.name: "object-rotate-right"
                    onClicked: partnerWin.flipped = !partnerWin.flipped
                    DwellArea { target: partnerFlipBtn }
                }

                Controls.ToolButton {
                    id: partnerFullscreenBtn
                    text: partnerWin.isFullscreen ? i18n("Windowed") : i18n("Full Screen")
                    icon.name: partnerWin.isFullscreen ? "view-restore-symbolic" : "view-fullscreen-symbolic"
                    onClicked: partnerWin.isFullscreen ? partnerWin.showNormal() : partnerWin.showFullScreen()
                    DwellArea { target: partnerFullscreenBtn }
                }

                Controls.Button {
                    id: partnerSpeakBtn
                    visible: wingmate.speechAvailable
                    text: i18n("Speak")
                    icon.name: "audio-speakers-symbolic"
                    highlighted: true
                    enabled: partnerWin.messageText.length > 0
                    onClicked: {
                        if (partnerWin.usingOverride) {
                            wingmate.speakDirectText(partnerWin.messageText, false)
                        } else {
                            wingmate.speakActiveMessage()
                        }
                    }
                    DwellArea { target: partnerSpeakBtn }
                }

                Controls.ToolButton {
                    id: partnerCloseBtn
                    text: i18n("Close")
                    icon.name: "dialog-close"
                    onClicked: partnerWin.close()
                    DwellArea { target: partnerCloseBtn }
                }
            }
        }
    }
}
