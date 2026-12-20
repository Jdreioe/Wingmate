import QtQuick
import QtQuick.Controls as Controls

// A Menu at least as wide as its widest visible item. Fluent WinUI 3 menus have a fixed
// width and would elide longer labels; Breeze already sizes menus to their content.
Controls.Menu {
    id: menu
    width: {
        let widest = implicitWidth
        for (let i = 0; i < count; ++i) {
            const item = itemAt(i)
            if (item && item.visible) widest = Math.max(widest, item.implicitWidth + leftPadding + rightPadding)
        }
        return widest
    }
}
