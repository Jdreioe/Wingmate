import QtQuick
import org.kde.kirigami as Kirigami

// Reusable non-interfering Dwell-to-Select helper for any clickable AAC control.
// Uses a shared app-wide spatial latch on WingmateController so recreated delegates
// (predictions, folder navigation, refreshed phrase tiles) NEVER auto-fire under a still pointer!
// It also reports hover and keyboard focus to the shared access controller, so the Select key
// activates this target, and it stops dwelling while Rest mode is on.
Item {
    id: dwellRoot
    anchors.fill: parent
    z: 99

    property var target: parent
    property bool active: true
    property string targetKey: ""
    // Only the Resume control keeps dwelling during Rest, so a dwell-only Communicator can return.
    property bool worksWhileResting: false

    property string _autoKey: ""
    readonly property string resolvedTargetKey: targetKey.length > 0 ? targetKey : _autoKey
    Component.onCompleted: _autoKey = "dwell-" + Math.random().toString(36).slice(2) + "-" + Date.now()
    Component.onDestruction: forgetTarget()

    readonly property int dwellMillis: (wingmate.settings && wingmate.settings.dwellToSelectMillis !== undefined) ? wingmate.settings.dwellToSelectMillis : 0
    readonly property int graceMillis: (wingmate.settings && wingmate.settings.dwellRearmDelayMillis !== undefined) ? wingmate.settings.dwellRearmDelayMillis : 120
    readonly property bool targetEnabled: target ? (target.enabled !== false) : false
    readonly property bool tracking: active && targetEnabled
    readonly property bool resting: wingmate.accessPaused && !worksWhileResting
    readonly property bool targetFocused: tracking && !!(target && target.activeFocus)

    property real progress: 0.0
    property double hoverStartMs: 0
    property bool armedForCurrentHover: false

    function currentScenePos() {
        return hoverHandler.point.scenePosition
    }

    // Starts a fresh dwell for the current hover unless resting or still latched from the last activation.
    function armIfAllowed() {
        progress = 0.0
        armedForCurrentHover = false
        if (!hoverHandler.hovered || resting || resolvedTargetKey.length === 0) return
        const pt = currentScenePos()
        if (wingmate.isDwellAllowed(pt.x, pt.y, Kirigami.Units.gridUnit, resolvedTargetKey)) {
            armedForCurrentHover = true
            hoverStartMs = Date.now()
        }
    }

    function reportTarget() {
        if (resolvedTargetKey.length === 0) return
        if (hoverHandler.hovered) wingmate.accessTargetEntered(resolvedTargetKey)
        if (targetFocused) wingmate.accessTargetFocused(resolvedTargetKey)
    }

    function forgetTarget() {
        if (resolvedTargetKey.length === 0) return
        wingmate.accessTargetExited(resolvedTargetKey)
        wingmate.accessTargetBlurred(resolvedTargetKey)
    }

    function activate() {
        if (hoverHandler.hovered) {
            const pt = currentScenePos()
            wingmate.latchDwell(pt.x, pt.y, resolvedTargetKey)
        }
        armedForCurrentHover = false
        progress = 0.0
        if (target && typeof target.clicked === "function") {
            target.clicked()
        }
    }

    onTrackingChanged: if (!tracking) forgetTarget()
    onTargetFocusedChanged: {
        if (resolvedTargetKey.length === 0) return
        if (targetFocused) wingmate.accessTargetFocused(resolvedTargetKey)
        else wingmate.accessTargetBlurred(resolvedTargetKey)
    }
    onRestingChanged: armIfAllowed()

    Connections {
        target: wingmate
        function onAccessActivated(targetId) {
            if (targetId === dwellRoot.resolvedTargetKey && dwellRoot.tracking) dwellRoot.activate()
        }
        function onAccessInputReset() {
            dwellRoot.reportTarget()
            dwellRoot.armIfAllowed()
        }
    }

    HoverHandler {
        id: hoverHandler
        enabled: dwellRoot.tracking
        onHoveredChanged: {
            if (!hovered) {
                wingmate.releaseDwellTarget(dwellRoot.resolvedTargetKey)
                wingmate.accessTargetExited(dwellRoot.resolvedTargetKey)
                dwellRoot.armedForCurrentHover = false
                dwellRoot.progress = 0.0
            } else {
                wingmate.accessTargetEntered(dwellRoot.resolvedTargetKey)
                dwellRoot.armIfAllowed()
            }
        }
        onPointChanged: {
            if (hovered && !dwellRoot.armedForCurrentHover) dwellRoot.armIfAllowed()
        }
    }

    Timer {
        interval: 30
        repeat: true
        running: dwellRoot.tracking
                 && !dwellRoot.resting
                 && dwellRoot.dwellMillis > 0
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
            if (effective >= dwellRoot.dwellMillis) dwellRoot.activate()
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
