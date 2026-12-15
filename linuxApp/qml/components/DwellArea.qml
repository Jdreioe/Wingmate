import QtQuick
import org.kde.kirigami as Kirigami

// Reusable non-interfering Dwell-to-Select helper for any clickable AAC control.
// Uses a shared app-wide spatial latch on WingmateController so recreated delegates
// (predictions, folder navigation, refreshed phrase tiles) NEVER auto-fire under a still pointer!
Item {
    id: dwellRoot
    anchors.fill: parent
    z: 99

    property var target: parent
    property bool active: true
    property string targetKey: ""

    property string _autoKey: ""
    readonly property string resolvedTargetKey: targetKey.length > 0 ? targetKey : _autoKey
    Component.onCompleted: _autoKey = "dwell-" + Math.random().toString(36).slice(2) + "-" + Date.now()

    readonly property int dwellMillis: (wingmate.settings && wingmate.settings.dwellToSelectMillis !== undefined) ? wingmate.settings.dwellToSelectMillis : 0
    readonly property int graceMillis: (wingmate.settings && wingmate.settings.dwellRearmDelayMillis !== undefined) ? wingmate.settings.dwellRearmDelayMillis : 120
    readonly property bool targetEnabled: target ? (target.enabled !== false) : false

    property real progress: 0.0
    property double hoverStartMs: 0
    property bool armedForCurrentHover: false

    function currentScenePos() {
        return hoverHandler.point.scenePosition
    }

    HoverHandler {
        id: hoverHandler
        enabled: dwellRoot.active && dwellRoot.dwellMillis > 0 && dwellRoot.targetEnabled
        onHoveredChanged: {
            if (!hovered) {
                wingmate.releaseDwellTarget(dwellRoot.resolvedTargetKey)
                dwellRoot.armedForCurrentHover = false
                dwellRoot.progress = 0.0
            } else {
                const pt = dwellRoot.currentScenePos()
                if (wingmate.isDwellAllowed(pt.x, pt.y, Kirigami.Units.gridUnit, dwellRoot.resolvedTargetKey)) {
                    dwellRoot.armedForCurrentHover = true
                    dwellRoot.hoverStartMs = Date.now()
                    dwellRoot.progress = 0.0
                } else {
                    dwellRoot.armedForCurrentHover = false
                    dwellRoot.progress = 0.0
                }
            }
        }
        onPointChanged: {
            if (hovered && !dwellRoot.armedForCurrentHover) {
                const pt = dwellRoot.currentScenePos()
                if (wingmate.isDwellAllowed(pt.x, pt.y, Kirigami.Units.gridUnit, dwellRoot.resolvedTargetKey)) {
                    dwellRoot.armedForCurrentHover = true
                    dwellRoot.hoverStartMs = Date.now()
                    dwellRoot.progress = 0.0
                }
            }
        }
    }

    Timer {
        interval: 30
        repeat: true
        running: dwellRoot.active
                 && dwellRoot.dwellMillis > 0
                 && dwellRoot.targetEnabled
                 && hoverHandler.hovered
                 && dwellRoot.armedForCurrentHover
        onTriggered: {
            const elapsed = Date.now() - dwellRoot.hoverStartMs
            const effective = elapsed - dwellRoot.graceMillis
            if (effective <= 0) {
                dwellRoot.progress = 0.0
                return
            }
            dwellRoot.progress = Math.min(1.0, effective / Math.max(100, dwellRoot.dwellMillis))
            if (effective >= dwellRoot.dwellMillis) {
                const pt = dwellRoot.currentScenePos()
                wingmate.latchDwell(pt.x, pt.y, dwellRoot.resolvedTargetKey)
                dwellRoot.armedForCurrentHover = false
                dwellRoot.progress = 0.0
                if (dwellRoot.target && typeof dwellRoot.target.clicked === "function") {
                    dwellRoot.target.clicked()
                }
            }
        }
    }

    // High-visibility translucent fill sweep + crisp highlight bar for dwell feedback
    Rectangle {
        visible: dwellRoot.progress > 0.01
        anchors.left: parent.left
        anchors.top: parent.top
        anchors.bottom: parent.bottom
        width: Math.max(0, parent.width * dwellRoot.progress)
        radius: Kirigami.Units.cornerRadius
        color: Kirigami.ColorUtils.tintWithAlpha("transparent", Kirigami.Theme.highlightColor, 0.22)
    }

    Rectangle {
        visible: dwellRoot.progress > 0.01
        anchors.left: parent.left
        anchors.bottom: parent.bottom
        anchors.margins: 2
        height: 6
        radius: 3
        width: Math.max(0, (parent.width - 4) * dwellRoot.progress)
        color: Kirigami.Theme.highlightColor
    }
}
