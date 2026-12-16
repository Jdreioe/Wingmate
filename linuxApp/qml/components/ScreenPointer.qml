import QtQuick

// Own only direct presses in the two optional modes. All coordinates stay in
// grid-local logical pixels, including the pointer centre on fractional-scale screens.
Item {
    id: root
    required property Repeater tiles
    required property bool editing
    readonly property var settings: wingmate.settings || {}
    readonly property bool downMode: !!settings.selectOnTouchDown
    readonly property bool pressed: input.pressed || finger.pressed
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
        // Same path as onClicked: stop the preview, then accept the selection.
        // A touch lift has no button press to turn into clicked() on its own.
        wingmate.previews.cancel()
        tile.activateSelection()
        tile.forceActiveFocus(Qt.MouseFocusReason)
    }

    function beginAt(x, y) {
        const tile = tileAt(x, y)
        if (downMode) {
            activate(tile)
        } else {
            tracking = true
            currentTile = updateTarget("begin", tile)
        }
    }

    function moveAt(x, y) {
        if (!tracking) return
        const tile = tileAt(x, y)
        if (tile !== currentTile) currentTile = updateTarget("move", tile)
    }

    // HandlerPoint.position is occasionally not in this item's coordinates.
    // scenePosition stays on the Button the finger is actually over.
    function localFromScene(scenePoint) {
        return mapFromItem(null, scenePoint.x, scenePoint.y)
    }

    function releaseAt(x, y) {
        if (!tracking) return
        let tile = tileAt(x, y)
        // Touch release is sometimes reported outside the grid after the finger
        // has already settled on a Button. A move onto a gap clears currentTile,
        // so this still selects nothing for a real gap, hidden cell, or empty cell.
        if (!tile && currentTile && !contains(Qt.point(x, y)))
            tile = currentTile
        tile = updateTarget("release", tile)
        currentTile = null
        tracking = false
        activate(tile)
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
        // Touch is handled by the area below. A synthesized mouse event from the
        // same finger has the wrong position and, if accepted, steals the gesture.
        onPressed: mouse => {
            if (mouse.source !== Qt.MouseEventNotSynthesized) {
                mouse.accepted = false
                return
            }
            root.beginAt(mouse.x, mouse.y)
        }
        onPositionChanged: mouse => {
            if (mouse.source !== Qt.MouseEventNotSynthesized) return
            root.moveAt(mouse.x, mouse.y)
        }
        onReleased: mouse => {
            if (mouse.source !== Qt.MouseEventNotSynthesized) {
                mouse.accepted = false
                return
            }
            root.releaseAt(mouse.x, mouse.y)
        }
        // A synthesized mouse event from a finger has the wrong position. Reject
        // it so this area does not grab the gesture away from the touch handler.
        onCanceled: if (!finger.pressed) root.cancelGesture()

        // Exclusive grab on press. A touch area that waits for the drag threshold
        // loses the finger to a parent Flickable first, so the Button under the
        // pointer never highlights and the lift selects nothing.
        TapHandler {
            id: finger
            acceptedDevices: PointerDevice.TouchScreen
            gesturePolicy: TapHandler.ReleaseWithinBounds
            longPressThreshold: 0
            grabPermissions: PointerHandler.CanTakeOverFromItems
                             | PointerHandler.CanTakeOverFromHandlersOfSameType
                             | PointerHandler.CanTakeOverFromHandlersOfDifferentType
            property bool trackingTouch: false
            onPressedChanged: {
                const local = root.localFromScene(point.scenePosition)
                if (pressed) {
                    trackingTouch = true
                    root.beginAt(local.x, local.y)
                } else if (trackingTouch) {
                    const x = local.x
                    const y = local.y
                    // canceled() is emitted after pressed becomes false. Defer the
                    // commit so a stolen gesture selects nothing.
                    Qt.callLater(() => {
                        if (!trackingTouch) return
                        trackingTouch = false
                        root.releaseAt(x, y)
                    })
                }
            }
            onPointChanged: if (pressed) {
                const local = root.localFromScene(point.scenePosition)
                root.moveAt(local.x, local.y)
            }
            onCanceled: eventPoint => {
                trackingTouch = false
                const local = root.localFromScene(eventPoint.scenePosition)
                // Release outside this item is reported as a cancel. The finger
                // was still on currentTile; commit that Button.
                if (!root.contains(local) && root.tracking && root.currentTile)
                    root.releaseAt(local.x, local.y)
                else
                    root.cancelGesture()
            }
        }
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
        readonly property point hit: input.pressed ? Qt.point(input.mouseX, input.mouseY)
                : finger.pressed ? finger.point.position : hover.point.position
        visible: style !== "System" && (root.pressed || hover.hovered) && root.contains(hit)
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
