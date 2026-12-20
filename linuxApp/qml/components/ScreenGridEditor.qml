import QtQuick
import QtQuick.Controls as Controls
import org.kde.kirigami as Kirigami

// Direct-manipulation drag-to-move and drag-to-resize overlay for Edit mode.
// Uses the shared ObfGrid move and resize rules via wingmate.previewButtonMove/Resize
// while leaving keyboard, inspector and non-drag editing controls intact.
Item {
    id: root
    objectName: "screenGridEditor"

    required property bool canDirectEdit
    required property int gridRows
    required property int gridCols
    required property real outerMargin
    required property real columnGap
    required property real rowGap
    required property real cellW
    required property real cellH
    required property var snapFields
    required property var snapCells
    required property int selectedRow
    required property int selectedCol
    required property string selectedButtonId

    readonly property bool dragActive: dragMode.length > 0
    property string dragMode: "" // "" | "move" | "resize"
    property string resizeEdge: "" // "" | "right" | "bottom" | "corner"
    property bool dragCancelled: false

    property var pressField: null
    property var pressCell: null
    property real pressX: 0
    property real pressY: 0
    property int dragFromRow: -1
    property int dragFromCol: -1
    property int dragRowSpan: 1
    property int dragColSpan: 1
    property int grabRowOffset: 0
    property int grabColOffset: 0

    property bool previewValid: true
    property bool previewChanged: false
    property bool previewSwapped: false
    property int previewRow: 0
    property int previewCol: 0
    property int previewRowSpan: 1
    property int previewColSpan: 1
    property string previewReason: ""

    readonly property real dragThreshold: Math.max(8, Application.styleHints ? Application.styleHints.startDragDistance : 8)

    signal cellClicked(int row, int col)
    signal dragStarted(int row, int col)
    signal moveCommitted(int fromRow, int fromCol, int toRow, int toCol)
    signal resizeCommitted(int row, int col, int rowSpan, int columnSpan)
    signal placementRejected(string reason)

    readonly property var selectedField: {
        if (!canDirectEdit) return null
        if (selectedButtonId.length > 0) {
            for (let i = 0; i < snapFields.length; i++) {
                if (snapFields[i].buttonId === selectedButtonId) return snapFields[i]
            }
        }
        if (selectedRow >= 0 && selectedCol >= 0) {
            for (let i = 0; i < snapFields.length; i++) {
                const f = snapFields[i]
                if (f.row === selectedRow && f.column === selectedCol && f.buttonId) return f
            }
        }
        return null
    }

    readonly property var selectedCell: {
        if (!selectedField) return null
        return cellAt(selectedField.row, selectedField.column)
    }

    function cellAt(r, c) {
        for (let i = 0; i < snapCells.length; i++) {
            if (snapCells[i].row === r && snapCells[i].col === c) return snapCells[i]
        }
        return null
    }

    function rectFor(r, c, rSpan, cSpan) {
        const rs = Math.max(1, rSpan || 1)
        const cs = Math.max(1, cSpan || 1)
        return {
            x: outerMargin + c * (cellW + columnGap),
            y: outerMargin + r * (cellH + rowGap),
            width: cs * cellW + (cs - 1) * columnGap,
            height: rs * cellH + (rs - 1) * rowGap
        }
    }

    function cellCoordsAt(px, py) {
        const stepX = Math.max(1, cellW + columnGap)
        const stepY = Math.max(1, cellH + rowGap)
        return {
            row: Math.floor((py - outerMargin) / stepY),
            col: Math.floor((px - outerMargin) / stepX)
        }
    }

    function fieldHitAt(px, py) {
        for (let i = 0; i < snapFields.length; i++) {
            const f = snapFields[i]
            const rect = rectFor(f.row, f.column, f.rowSpan, f.columnSpan)
            if (px >= rect.x && px <= rect.x + rect.width && py >= rect.y && py <= rect.y + rect.height) {
                return f
            }
        }
        return null
    }

    function resetDrag() {
        dragMode = ""
        resizeEdge = ""
        pressField = null
        pressCell = null
        dragFromRow = -1
        dragFromCol = -1
        dragRowSpan = 1
        dragColSpan = 1
        grabRowOffset = 0
        grabColOffset = 0
        previewValid = true
        previewChanged = false
        previewSwapped = false
        previewReason = ""
    }

    function cancelDrag() {
        if (dragActive || pressField) {
            dragCancelled = true
            resetDrag()
        }
    }

    function updateMovePreview(px, py) {
        const raw = cellCoordsAt(px, py)
        const targetRow = raw.row - grabRowOffset
        const targetCol = raw.col - grabColOffset
        const p = wingmate.previewButtonMove(dragFromRow, dragFromCol, targetRow, targetCol)
        previewValid = !!p.valid
        previewChanged = !!p.moved
        previewSwapped = !!p.swapped
        previewRow = p.row !== undefined ? p.row : targetRow
        previewCol = p.column !== undefined ? p.column : targetCol
        previewRowSpan = p.rowSpan !== undefined ? p.rowSpan : dragRowSpan
        previewColSpan = p.columnSpan !== undefined ? p.columnSpan : dragColSpan
        previewReason = p.reason || ""
    }

    function updateResizePreview(px, py) {
        if (dragFromRow < 0 || dragFromCol < 0) return
        const raw = cellCoordsAt(px, py)
        const maxColSpan = Math.max(1, gridCols - dragFromCol)
        const maxRowSpan = Math.max(1, gridRows - dragFromRow)
        let nextRowSpan = dragRowSpan
        let nextColSpan = dragColSpan
        if (resizeEdge === "right" || resizeEdge === "corner") {
            const desiredCol = Math.max(1, raw.col - dragFromCol + 1)
            nextColSpan = Math.min(desiredCol, maxColSpan + 1)
        }
        if (resizeEdge === "bottom" || resizeEdge === "corner") {
            const desiredRow = Math.max(1, raw.row - dragFromRow + 1)
            nextRowSpan = Math.min(desiredRow, maxRowSpan + 1)
        }
        const p = wingmate.previewButtonResize(dragFromRow, dragFromCol, nextRowSpan, nextColSpan)
        previewValid = !!p.valid
        previewChanged = !!p.changed
        previewSwapped = false
        previewRow = dragFromRow
        previewCol = dragFromCol
        previewRowSpan = p.rowSpan !== undefined ? p.rowSpan : nextRowSpan
        previewColSpan = p.columnSpan !== undefined ? p.columnSpan : nextColSpan
        previewReason = p.reason || ""
    }

    visible: canDirectEdit
    enabled: canDirectEdit

    onCanDirectEditChanged: if (!canDirectEdit) cancelDrag()
    Window.onActiveChanged: if (!Window.active) cancelDrag()
    Component.onDestruction: cancelDrag()

    Shortcut {
        sequence: "Escape"
        enabled: root.dragActive
        onActivated: root.cancelDrag()
    }

    // Move & click MouseArea covering the grid while Edit mode is active and unlocked.
    MouseArea {
        id: moveArea
        objectName: "screenGridMoveArea"
        anchors.fill: parent
        enabled: root.canDirectEdit
        acceptedButtons: Qt.LeftButton
        hoverEnabled: false
        preventStealing: root.dragActive

        onPressed: function(mouse) {
            root.dragCancelled = false
            root.resetDrag()
            const field = root.fieldHitAt(mouse.x, mouse.y)
            if (!field) {
                mouse.accepted = false
                return
            }
            root.pressField = field
            root.pressCell = root.cellAt(field.row, field.column)
            root.pressX = mouse.x
            root.pressY = mouse.y
            if (root.pressCell) {
                const raw = root.cellCoordsAt(mouse.x, mouse.y)
                const rSpan = Math.max(1, field.rowSpan || 1)
                const cSpan = Math.max(1, field.columnSpan || 1)
                root.grabRowOffset = Math.max(0, Math.min(rSpan - 1, raw.row - field.row))
                root.grabColOffset = Math.max(0, Math.min(cSpan - 1, raw.col - field.column))
            }
        }

        onPositionChanged: function(mouse) {
            if (root.dragCancelled || !root.pressField || !root.pressCell) return
            if (root.dragMode.length === 0) {
                const dist = Math.hypot(mouse.x - root.pressX, mouse.y - root.pressY)
                if (dist < root.dragThreshold) return
                root.dragMode = "move"
                root.dragFromRow = root.pressField.row
                root.dragFromCol = root.pressField.column
                root.dragRowSpan = Math.max(1, root.pressField.rowSpan || 1)
                root.dragColSpan = Math.max(1, root.pressField.columnSpan || 1)
                root.dragStarted(root.dragFromRow, root.dragFromCol)
            }
            if (root.dragMode === "move") {
                root.updateMovePreview(mouse.x, mouse.y)
            }
        }

        onReleased: function(mouse) {
            if (root.dragCancelled) {
                root.dragCancelled = false
                root.resetDrag()
                return
            }
            if (root.dragMode === "move") {
                root.updateMovePreview(mouse.x, mouse.y)
                const fromR = root.dragFromRow
                const fromC = root.dragFromCol
                const toR = root.previewRow
                const toC = root.previewCol
                const valid = root.previewValid
                const changed = root.previewChanged
                const reason = root.previewReason
                root.resetDrag()
                if (valid && changed) {
                    root.moveCommitted(fromR, fromC, toR, toC)
                } else if (!valid) {
                    root.placementRejected(reason)
                }
            } else if (root.pressField) {
                const r = root.pressField.row
                const c = root.pressField.column
                root.resetDrag()
                root.cellClicked(r, c)
            } else {
                root.resetDrag()
            }
        }

        onCanceled: root.cancelDrag()
    }

    // Destination / span preview overlay. Invalid placements use distinct error color + badge.
    Rectangle {
        id: previewOverlay
        objectName: "gridDragPreview"
        visible: root.dragActive
        z: 25
        readonly property var clampedRect: {
            const r = Math.max(0, Math.min(root.gridRows - 1, root.previewRow))
            const c = Math.max(0, Math.min(root.gridCols - 1, root.previewCol))
            const rs = Math.max(1, Math.min(root.gridRows - r, root.previewRowSpan))
            const cs = Math.max(1, Math.min(root.gridCols - c, root.previewColSpan))
            return root.rectFor(r, c, rs, cs)
        }
        x: clampedRect.x
        y: clampedRect.y
        width: clampedRect.width
        height: clampedRect.height
        radius: Kirigami.Units.cornerRadius
        color: root.previewValid
               ? Kirigami.ColorUtils.tintWithAlpha("transparent", Kirigami.Theme.highlightColor, 0.22)
               : Kirigami.ColorUtils.tintWithAlpha("transparent", Kirigami.Theme.negativeTextColor, 0.24)
        border.color: root.previewValid ? Kirigami.Theme.highlightColor : Kirigami.Theme.negativeTextColor
        border.width: 3

        Rectangle {
            visible: !root.previewValid
            anchors.centerIn: parent
            width: Math.min(parent.width - 8, blockedRow.implicitWidth + 16)
            height: blockedRow.implicitHeight + 8
            radius: height / 2
            color: Kirigami.Theme.negativeTextColor

            Row {
                id: blockedRow
                anchors.centerIn: parent
                spacing: 4
                Kirigami.Icon {
                    source: "dialog-cancel"
                    width: Kirigami.Units.iconSizes.small
                    height: Kirigami.Units.iconSizes.small
                    color: "white"
                    isMask: true
                }
                Controls.Label {
                    text: root.previewReason === "bounds" ? i18n("Out of bounds") : i18n("Occupied")
                    color: "white"
                    font.bold: true
                    font.pointSize: Kirigami.Theme.smallFont.pointSize
                }
            }
        }
    }

    // Current rectangle of the selected Button (follows preview while resizing).
    readonly property var handleRect: {
        if (!selectedField) return { x: 0, y: 0, width: 0, height: 0 }
        if (dragMode === "resize") {
            return previewOverlay.clampedRect
        }
        return rectFor(selectedField.row, selectedField.column, selectedField.rowSpan, selectedField.columnSpan)
    }

    component ResizeHandle: Item {
        id: handle
        required property string edge
        required property int cursor
        required property string accessibleTitle

        readonly property bool shown: root.canDirectEdit && !!root.selectedField && !!root.selectedCell && root.dragMode !== "move"
        visible: shown
        width: 28
        height: 28
        z: 30

        Accessible.role: Accessible.Button
        Accessible.name: accessibleTitle

        Rectangle {
            anchors.centerIn: parent
            width: handle.edge === "right" ? 10 : (handle.edge === "bottom" ? 24 : 18)
            height: handle.edge === "bottom" ? 10 : (handle.edge === "right" ? 24 : 18)
            radius: handle.edge === "corner" ? 9 : 5
            color: handleArea.pressed || handleArea.containsMouse ? Kirigami.Theme.focusColor : Kirigami.Theme.highlightColor
            border.color: Kirigami.Theme.backgroundColor
            border.width: 2
        }

        MouseArea {
            id: handleArea
            anchors.fill: parent
            enabled: handle.shown
            hoverEnabled: true
            acceptedButtons: Qt.LeftButton
            cursorShape: handle.cursor
            preventStealing: true

            onPressed: function(mouse) {
                if (!root.selectedField) return
                root.dragCancelled = false
                root.dragMode = "resize"
                root.resizeEdge = handle.edge
                root.dragFromRow = root.selectedField.row
                root.dragFromCol = root.selectedField.column
                root.dragRowSpan = Math.max(1, root.selectedField.rowSpan || 1)
                root.dragColSpan = Math.max(1, root.selectedField.columnSpan || 1)
                root.previewValid = true
                root.previewChanged = false
                root.previewRow = root.dragFromRow
                root.previewCol = root.dragFromCol
                root.previewRowSpan = root.dragRowSpan
                root.previewColSpan = root.dragColSpan
                root.previewReason = ""
                root.dragStarted(root.dragFromRow, root.dragFromCol)
            }

            onPositionChanged: function(mouse) {
                if (root.dragCancelled || root.dragMode !== "resize") return
                const pt = handle.mapToItem(root, mouse.x, mouse.y)
                root.updateResizePreview(pt.x, pt.y)
            }

            onReleased: function(mouse) {
                if (root.dragCancelled) {
                    root.dragCancelled = false
                    root.resetDrag()
                    return
                }
                if (root.dragMode !== "resize") return
                const pt = handle.mapToItem(root, mouse.x, mouse.y)
                root.updateResizePreview(pt.x, pt.y)
                const r = root.dragFromRow
                const c = root.dragFromCol
                const rs = root.previewRowSpan
                const cs = root.previewColSpan
                const valid = root.previewValid
                const changed = root.previewChanged
                const reason = root.previewReason
                root.resetDrag()
                if (valid && changed) {
                    root.resizeCommitted(r, c, rs, cs)
                } else if (!valid) {
                    root.placementRejected(reason)
                }
            }

            onCanceled: root.cancelDrag()
        }
    }

    ResizeHandle {
        objectName: "resizeHandleRight"
        edge: "right"
        cursor: Qt.SizeHorCursor
        accessibleTitle: i18n("Resize button width")
        x: root.handleRect.x + root.handleRect.width - width / 2
        y: root.handleRect.y + root.handleRect.height / 2 - height / 2
    }

    ResizeHandle {
        objectName: "resizeHandleBottom"
        edge: "bottom"
        cursor: Qt.SizeVerCursor
        accessibleTitle: i18n("Resize button height")
        x: root.handleRect.x + root.handleRect.width / 2 - width / 2
        y: root.handleRect.y + root.handleRect.height - height / 2
    }

    ResizeHandle {
        objectName: "resizeHandleCorner"
        edge: "corner"
        cursor: Qt.SizeFDiagCursor
        accessibleTitle: i18n("Resize button width and height")
        x: root.handleRect.x + root.handleRect.width - width / 2
        y: root.handleRect.y + root.handleRect.height - height / 2
    }
}
