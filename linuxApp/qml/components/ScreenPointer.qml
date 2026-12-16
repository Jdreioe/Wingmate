import QtQuick

// Own only direct presses in the two optional modes. All coordinates stay in
// grid-local logical pixels, including the pointer centre on fractional-scale screens.
Item {
    id: root
    required property Repeater tiles
    required property bool editing
    readonly property var settings: wingmate.settings || {}
    readonly property bool downMode: !!settings.selectOnTouchDown
    readonly property bool pressed: input.pressed
    property bool tracking: false
    property Item currentTile: null

    function tileAt(x, y) {
        if (!contains(Qt.point(x, y))) return null
        for (let i = 0; i < tiles.count; ++i) {
            const tile = tiles.itemAt(i) as AacTileButton
            if (tile && tile.visible && tile.enabled && !tile.isEmptyCell && !tile.isDimmed
                    && tile.contains(tile.mapFromItem(root, x, y))) return tile
        }
        return null
    }

    function updateTarget(phase, tile) {
        const key = tile ? tile.selectionKey : ""
        const result = wingmate.touchExit(phase, key)
        return tile && key && result === key ? tile : null
    }

    function cancelGesture() {
        if (!tracking) return
        wingmate.touchExit("cancel", "")
        currentTile = null
        tracking = false
        wingmate.previews.cancel()
    }

    function activate(tile) {
        if (!tile) {
            wingmate.previews.cancel()
            return
        }
        tile.forceActiveFocus(Qt.MouseFocusReason)
        tile.clicked()
    }

    onVisibleChanged: if (!visible) cancelGesture()
    onDownModeChanged: cancelGesture()
    Window.onActiveChanged: if (!Window.active) cancelGesture()
    Component.onDestruction: cancelGesture()

    MouseArea {
        id: input
        anchors.fill: parent
        enabled: !root.editing && !(root.settings.holdToSelectMillis > 0)
                 && (root.downMode || !!root.settings.selectOnTouchExit)
        acceptedButtons: Qt.LeftButton
        preventStealing: true
        onEnabledChanged: if (!enabled) root.cancelGesture()
        onPressed: mouse => {
            const tile = root.tileAt(mouse.x, mouse.y)
            if (root.downMode) {
                root.activate(tile)
            } else {
                root.tracking = true
                root.currentTile = root.updateTarget("begin", tile)
            }
        }
        onPositionChanged: mouse => {
            if (!root.tracking) return
            const tile = root.tileAt(mouse.x, mouse.y)
            if (tile !== root.currentTile) root.currentTile = root.updateTarget("move", tile)
        }
        onReleased: mouse => {
            if (!root.tracking) return
            const tile = root.updateTarget("release", root.tileAt(mouse.x, mouse.y))
            root.currentTile = null
            root.tracking = false
            root.activate(tile)
        }
        onCanceled: root.cancelGesture()
    }

    HoverHandler {
        id: hover
        // Observe the grid itself so the overlay never masks tile hover or dwell.
        parent: root.parent
        blocking: false
        enabled: marker.style !== "System"
    }
    Rectangle {
        id: marker
        objectName: "pointerEmphasis"
        readonly property string style: root.settings.pointerEmphasisStyle || "System"
        readonly property real scaleFactor: root.settings.pointerEmphasisScale || 1.5
        readonly property point hit: input.pressed ? Qt.point(input.mouseX, input.mouseY) : hover.point.position
        visible: style !== "System" && (input.pressed || hover.hovered) && root.contains(hit)
        x: hit.x - width / 2
        y: hit.y - height / 2
        width: 24 * scaleFactor
        height: width
        radius: style === "Ring" ? width / 2 : 2
        color: "transparent"
        border.color: "black"
        border.width: Math.ceil(3 * scaleFactor)
        Accessible.ignored: true
        Rectangle {
            anchors.fill: parent
            anchors.margins: Math.ceil(marker.scaleFactor)
            radius: marker.radius
            color: "transparent"
            border.color: "white"
            border.width: Math.ceil(marker.scaleFactor)
        }
    }
}
