import QtQuick
import QtQuick.Controls as Controls
import org.kde.kirigami as Kirigami

// The Typing Screen's Action strip: pauses, expression and pronunciation Buttons for the
// current voice. Buttons wrap instead of scrolling so every one stays a reachable dwell target,
// and never take focus, so the composer keeps its selection.
Controls.Pane {
    id: stripRoot

    required property var messageBar
    property string scannedActionId: ""
    property bool groupScanned: false
    readonly property var actions: {
        const _t = wingmate.typing
        const _s = wingmate.settings
        const _m = wingmate.session
        return wingmate.typingStripActions()
    }
    readonly property real btnScale: (wingmate.settings && wingmate.settings.buttonScale) ? wingmate.settings.buttonScale : 1.0
    readonly property real fontScale: (wingmate.settings && wingmate.settings.fontSizeScale) ? wingmate.settings.fontSizeScale : 1.0

    function run(action) {
        wingmate.runTypingAction(action, messageBar.selectionStart, messageBar.selectionEnd)
    }

    visible: actions.length > 0
    padding: Kirigami.Units.smallSpacing
    Kirigami.Theme.colorSet: Kirigami.Theme.Window
    Kirigami.Theme.inherit: false
    Accessible.role: Accessible.ToolBar
    Accessible.name: i18n("Speech controls")

    background: Rectangle {
        color: Kirigami.Theme.backgroundColor
        border.color: stripRoot.groupScanned ? Kirigami.Theme.highlightColor : "transparent"
        border.width: stripRoot.groupScanned ? 4 : 0
    }

    contentItem: Flow {
        spacing: Kirigami.Units.smallSpacing

        Repeater {
            model: stripRoot.actions

            delegate: Controls.Button {
                id: actionButton
                required property var modelData
                objectName: "typingAction:" + modelData.id
                focusPolicy: Qt.TabFocus
                enabled: modelData.enabled
                text: modelData.label
                font.family: modelData.markup ? "monospace" : Kirigami.Theme.defaultFont.family
                font.pointSize: Kirigami.Theme.defaultFont.pointSize * stripRoot.fontScale
                height: Math.round(Kirigami.Units.gridUnit * 2.4 * stripRoot.btnScale)
                width: Math.max(height * 1.6, implicitWidth)
                Accessible.name: text
                Accessible.description: modelData.description || ""
                onClicked: stripRoot.run(modelData)
                Controls.ToolTip.visible: hovered && !dwell.dwellMillis && !!modelData.description
                Controls.ToolTip.text: modelData.description || ""
                Rectangle {
                    anchors.fill: parent
                    anchors.margins: -3
                    radius: Kirigami.Units.cornerRadius + 2
                    color: "transparent"
                    border.color: Kirigami.Theme.highlightColor
                    border.width: 4
                    visible: stripRoot.scannedActionId === actionButton.modelData.id
                }
                DwellArea {
                    id: dwell
                    target: actionButton
                    targetKey: "typingAction." + actionButton.modelData.id
                }
            }
        }
    }
}
