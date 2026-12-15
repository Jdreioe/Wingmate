import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami

Controls.AbstractButton {
    id: tile

    property string labelText: ""
    property string spokenText: ""
    property string imageSource: ""
    property string customBackgroundColor: ""
    property string customBorderColor: ""
    property bool showLabel: true
    property bool showSymbol: true
    property bool labelAtTop: false
    property string buttonShape: "rounded"
    readonly property bool bubble: buttonShape === "speech" || buttonShape === "thought"
    readonly property real tailHeight: bubble ? Math.min(height * 0.18, width * 0.18, 18) : 0
    readonly property int outlineWidth: isScanned ? 4 : (isSelected || isHighlightedMatch || visualFocus || selectionFlashing)
                                        ? 3 : (highContrast ? 2 : 1)
    property bool isEmptyCell: false
    property bool isDimmed: false
    property bool isSelected: false
    property bool isHighlightedMatch: false
    property bool isScanned: false
    property bool showFolderBadge: false
    property bool allowDwell: true
    property bool highContrast: !!(wingmate.settings && wingmate.settings.highContrastMode)
    property real fontScale: (wingmate.settings && wingmate.settings.fontSizeScale) ? wingmate.settings.fontSizeScale : 1.0

    readonly property bool hasVisualSymbol: showSymbol && imageSource.length > 0 && symImg.status !== Image.Error
    // Never let a tile render completely blank: show label when no symbol is displayed
    readonly property bool effectiveShowLabel: showLabel || !hasVisualSymbol

    readonly property int highlightMillis: (wingmate.settings && wingmate.settings.selectionHighlightMillis) ? wingmate.settings.selectionHighlightMillis : 0
    readonly property bool soundEnabled: !!(wingmate.settings && wingmate.settings.selectionSoundEnabled)

    property bool selectionFlashing: false

    readonly property bool hasCustomBg: customBackgroundColor.length > 0 && customBackgroundColor !== "#00000000"
    readonly property color baseBg: {
        if (isEmptyCell) return "transparent"
        if (hasCustomBg) return Qt.color(customBackgroundColor)
        return tilePalette.Kirigami.Theme.backgroundColor
    }
    readonly property color fgColor: {
        if (isEmptyCell) return Kirigami.Theme.disabledTextColor
        if (!hasCustomBg) return tilePalette.Kirigami.Theme.textColor
        return Kirigami.ColorUtils.brightnessForColor(baseBg) === Kirigami.ColorUtils.Light
               ? "#1b1e20"
               : "#eff0f1"
    }
    readonly property color effectiveBg: {
        if (selectionFlashing) {
            return Kirigami.ColorUtils.tintWithAlpha(baseBg, Kirigami.Theme.highlightColor, 0.36)
        }
        if (isEmptyCell) {
            if (tile.down) return Kirigami.ColorUtils.tintWithAlpha(Kirigami.Theme.backgroundColor, Kirigami.Theme.hoverColor, 0.22)
            if (tile.hovered) return Kirigami.ColorUtils.tintWithAlpha(Kirigami.Theme.backgroundColor, Kirigami.Theme.textColor, 0.06)
            return Kirigami.ColorUtils.tintWithAlpha(Kirigami.Theme.backgroundColor, Kirigami.Theme.textColor, 0.03)
        }
        if (tile.down) {
            return Kirigami.ColorUtils.tintWithAlpha(baseBg, Kirigami.Theme.hoverColor, 0.25)
        }
        if (tile.hovered) {
            return Kirigami.ColorUtils.tintWithAlpha(baseBg, Kirigami.Theme.hoverColor, 0.12)
        }
        return baseBg
    }
    readonly property color effectiveBorder: {
        if (selectionFlashing) return Kirigami.Theme.highlightColor
        if (isScanned) return Kirigami.Theme.highlightColor
        if (isHighlightedMatch) return Kirigami.Theme.neutralTextColor
        if (customBorderColor.length > 0) return Qt.color(customBorderColor)
        if (isSelected || tile.visualFocus) return Kirigami.Theme.focusColor
        if (tile.down) return Kirigami.Theme.focusColor
        if (tile.hovered) return Kirigami.ColorUtils.tintWithAlpha(Kirigami.Theme.hoverColor, baseBg, 0.35)
        return Kirigami.ColorUtils.linearInterpolation(
            baseBg,
            fgColor,
            highContrast ? 0.55 : Kirigami.Theme.frameContrast
        )
    }

    function triggerFeedback() {
        if (soundEnabled) {
            wingmate.playSelectionSound()
        }
        if (highlightMillis > 0) {
            selectionFlashing = true
            flashTimer.interval = highlightMillis
            flashTimer.restart()
        }
    }

    Item {
        id: tilePalette
        Kirigami.Theme.colorSet: Kirigami.Theme.Button
        Kirigami.Theme.inherit: false
    }

    Timer {
        id: flashTimer
        repeat: false
        onTriggered: tile.selectionFlashing = false
    }

    DwellArea {
        target: tile
        active: tile.allowDwell && !tile.isEmptyCell
    }

    hoverEnabled: true
    activeFocusOnTab: true
    focusPolicy: Qt.StrongFocus
    padding: Kirigami.Units.smallSpacing

    onClicked: triggerFeedback()
    Keys.onReturnPressed: clicked()
    Keys.onEnterPressed: clicked()

    Accessible.role: Accessible.Button
    Accessible.name: labelText.length > 0 ? labelText : (spokenText.length > 0 ? spokenText : (isEmptyCell ? i18n("Empty cell") : i18n("Button")))
    Accessible.description: showFolderBadge ? i18n("Opens Page") : ""

    // Keep an edited border visible while showing focus around the full target.
    Rectangle {
        anchors.fill: parent
        anchors.margins: -2
        visible: tile.customBorderColor.length > 0 && (tile.isSelected || tile.visualFocus)
        color: "transparent"
        border.width: 2
        border.color: Kirigami.Theme.focusColor
    }

    // Only the background changes shape. The AbstractButton keeps the full span as its hit target.
    bottomPadding: padding + tailHeight
    background: Kirigami.ShadowedRectangle {
        radius: tile.buttonShape === "square" ? 0 : tile.buttonShape === "pill"
                ? Math.min(width, height) / 2 : Kirigami.Units.cornerRadius
        color: tile.bubble ? "transparent" : tile.effectiveBg
        border.color: tile.effectiveBorder
        border.width: tile.bubble ? 0 : tile.outlineWidth

        Loader {
            anchors.fill: parent
            active: tile.bubble
            sourceComponent: Canvas {
                readonly property color fill: tile.effectiveBg
                readonly property color stroke: tile.effectiveBorder
                readonly property int line: tile.outlineWidth
                readonly property bool thought: tile.buttonShape === "thought"
                onFillChanged: requestPaint()
                onStrokeChanged: requestPaint()
                onLineChanged: requestPaint()
                onThoughtChanged: requestPaint()
                onPaint: {
                    const ctx = getContext("2d")
                    ctx.reset()
                    if (width <= line || height <= line + tile.tailHeight) return
                    ctx.fillStyle = fill
                    ctx.strokeStyle = stroke
                    ctx.lineWidth = line
                    ctx.lineJoin = "round"
                    const inset = line / 2
                    const right = width - inset
                    const bottom = height - tile.tailHeight - inset
                    const r = Math.min(width * 0.2, bottom * 0.4, thought ? 32 : 12)
                    ctx.beginPath()
                    ctx.moveTo(inset + r, inset)
                    ctx.arcTo(right, inset, right, bottom, r)
                    ctx.arcTo(right, bottom, inset, bottom, r)
                    if (!thought) {
                        ctx.lineTo(width * 0.44, bottom)
                        ctx.lineTo(width * 0.24, height - inset)
                        ctx.lineTo(width * 0.29, bottom)
                    }
                    ctx.arcTo(inset, bottom, inset, inset, r)
                    ctx.arcTo(inset, inset, right, inset, r)
                    ctx.closePath()
                    ctx.fill()
                    ctx.stroke()
                    if (thought) {
                        const h = tile.tailHeight
                        ctx.beginPath()
                        ctx.arc(width * 0.35, bottom + h * 0.35, h * 0.25, 0, Math.PI * 2)
                        ctx.moveTo(width * 0.35 - h * 0.55, bottom + h * 0.82)
                        ctx.arc(width * 0.35 - h * 0.7, bottom + h * 0.82, h * 0.15, 0, Math.PI * 2)
                        ctx.fill()
                        ctx.stroke()
                    }
                }
            }
        }

        shadow.size: tile.isEmptyCell || tile.bubble ? 0 : (tile.down ? 1 : 4)
        shadow.yOffset: tile.isEmptyCell ? 0 : (tile.down ? 0 : 1)
        shadow.color: tile.isEmptyCell ? "transparent" : Qt.rgba(0, 0, 0, 0.14)

        Behavior on color {
            ColorAnimation { duration: Kirigami.Units.veryShortDuration }
        }
        Behavior on border.color {
            ColorAnimation { duration: Kirigami.Units.veryShortDuration }
        }
    }

    contentItem: Item {
        opacity: tile.isDimmed ? 0.45 : 1.0

        ColumnLayout {
            anchors.fill: parent
            spacing: Math.round(Kirigami.Units.smallSpacing / 2)

            Controls.Label {
                visible: !tile.isEmptyCell && tile.effectiveShowLabel && tile.labelAtTop
                Layout.fillWidth: true
                text: tile.labelText
                color: tile.fgColor
                horizontalAlignment: Text.AlignHCenter
                font.bold: true
                font.pointSize: Kirigami.Theme.defaultFont.pointSize * tile.fontScale
                elide: Text.ElideRight
                maximumLineCount: 2
                wrapMode: Text.WordWrap
                Accessible.ignored: true
            }

            Item {
                visible: !tile.isEmptyCell && tile.showSymbol && tile.imageSource.length > 0
                Layout.fillWidth: true
                Layout.fillHeight: true

                Image {
                    id: symImg
                    anchors.fill: parent
                    source: tile.imageSource
                    sourceSize.width: 192
                    sourceSize.height: 192
                    fillMode: Image.PreserveAspectFit
                    asynchronous: true
                }

                Kirigami.Icon {
                    anchors.centerIn: parent
                    visible: symImg.status === Image.Error
                    source: "image-missing"
                    width: Kirigami.Units.iconSizes.medium
                    height: Kirigami.Units.iconSizes.medium
                    opacity: 0.6
                }
            }

            Controls.Label {
                visible: !tile.isEmptyCell && tile.effectiveShowLabel && !tile.labelAtTop
                Layout.fillWidth: true
                Layout.fillHeight: !tile.hasVisualSymbol
                text: tile.labelText
                color: tile.fgColor
                wrapMode: Text.WordWrap
                horizontalAlignment: Text.AlignHCenter
                verticalAlignment: Text.AlignVCenter
                font.bold: true
                font.pointSize: Kirigami.Theme.defaultFont.pointSize * 1.05 * tile.fontScale
                elide: Text.ElideRight
                maximumLineCount: tile.hasVisualSymbol ? 2 : 3
                Accessible.ignored: true
            }

            Controls.Label {
                visible: tile.isEmptyCell
                Layout.fillWidth: true
                Layout.fillHeight: true
                text: i18n("+ Button")
                color: Kirigami.Theme.disabledTextColor
                horizontalAlignment: Text.AlignHCenter
                verticalAlignment: Text.AlignVCenter
                Accessible.ignored: true
            }
        }

        Kirigami.Icon {
            visible: !tile.isEmptyCell && tile.showFolderBadge
            source: "folder-symbolic"
            color: tile.fgColor
            isMask: true
            anchors.top: parent.top
            anchors.right: parent.right
            width: Kirigami.Units.iconSizes.small
            height: Kirigami.Units.iconSizes.small
        }
    }
}
