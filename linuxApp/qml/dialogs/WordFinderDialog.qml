import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.delegates as Delegates

import "../components"

Kirigami.Dialog {
    id: wfDlg
    title: i18n("Word Finder")
    preferredWidth: Kirigami.Units.gridUnit * 30
    padding: 0
    standardButtons: Kirigami.Dialog.NoButton

    property string screenId: ""
    property int scanSlot: 0
    // Rest mode stops scanning here too.
    readonly property bool scanningEnabled: !!(wingmate.settings && wingmate.settings.scanningEnabled) && !wingmate.accessPaused
    readonly property string scanSelectKey: wingmate.normalizedScanSelectKey
    readonly property int scanIntervalMs: Math.max(400, Math.round(((wingmate.settings && wingmate.settings.scanAutoAdvanceSeconds) ? wingmate.settings.scanAutoAdvanceSeconds : 1.2) * 1000))
    readonly property int totalScanSlots: 1 + wingmate.wordFinderResults.length
    signal matchSelected(string targetBoardId, string buttonId)

    function openForScreen(id) {
        screenId = id
        scanSlot = 0
        searchField.text = ""
        open()
    }

    onOpened: {
        scanSlot = 0
        if (!scanningEnabled) searchField.forceActiveFocus()
    }

    Timer {
        id: wfScanTimer
        interval: wfDlg.scanIntervalMs
        repeat: true
        running: wfDlg.opened && wfDlg.scanningEnabled && wfDlg.totalScanSlots > 0
        onTriggered: {
            wfDlg.scanSlot = (wfDlg.scanSlot + 1) % wfDlg.totalScanSlots
            const lbl = wfDlg.scanSlot === 0 ? i18n("Close") : (wingmate.wordFinderResults[wfDlg.scanSlot - 1] ? wingmate.wordFinderResults[wfDlg.scanSlot - 1].label : "")
            if (lbl) {
                wfDlg.Accessible.announce(lbl, Accessible.Polite)
                wingmate.announceScanCue(lbl)
            }
        }
    }

    Shortcut {
        sequence: wfDlg.scanSelectKey
        enabled: wfDlg.opened && wfDlg.scanningEnabled && !searchField.activeFocus
        onActivated: {
            if (wfDlg.scanSlot === 0) {
                wfDlg.close()
            } else {
                const hit = wingmate.wordFinderResults[wfDlg.scanSlot - 1]
                if (hit) {
                    wfDlg.matchSelected(hit.targetBoardId, hit.buttonId)
                    wfDlg.close()
                }
            }
        }
    }

    Shortcut {
        sequence: "F9"
        enabled: wfDlg.opened && wfDlg.scanningEnabled
        onActivated: {
            wfScanTimer.restart()
            wfDlg.scanSlot = (wfDlg.scanSlot + 1) % wfDlg.totalScanSlots
        }
    }

    ColumnLayout {
        implicitWidth: Kirigami.Units.gridUnit * 28
        spacing: 0

        Controls.ToolBar {
            Layout.fillWidth: true
            Kirigami.SearchField {
                id: searchField
                anchors {
                    verticalCenter: parent.verticalCenter
                    left: parent.left
                    right: parent.right
                    leftMargin: Kirigami.Units.smallSpacing
                    rightMargin: Kirigami.Units.smallSpacing
                }
                placeholderText: i18n("Find any word or button in this Screen…")
                onTextChanged: wingmate.runWordFinder(wfDlg.screenId, text, false)
                Keys.onDownPressed: {
                    if (resultsList.count > 0) {
                        resultsList.currentIndex = 0
                        resultsList.forceActiveFocus()
                    }
                }
                Keys.onReturnPressed: {
                    if (resultsList.count > 0) {
                        const first = wingmate.wordFinderResults[0]
                        if (first) {
                            wfDlg.matchSelected(first.targetBoardId, first.buttonId)
                            wfDlg.close()
                        }
                    }
                }
            }
        }

        Rectangle {
            Layout.fillWidth: true
            Layout.preferredHeight: Kirigami.Units.gridUnit * 18
            Kirigami.Theme.colorSet: Kirigami.Theme.View
            Kirigami.Theme.inherit: false
            color: Kirigami.Theme.backgroundColor

            Controls.ScrollView {
                anchors.fill: parent
                ListView {
                    id: resultsList
                    clip: true
                    keyNavigationEnabled: true
                    topMargin: Kirigami.Units.smallSpacing
                    bottomMargin: Kirigami.Units.smallSpacing
                    model: wingmate.wordFinderResults

                    delegate: Delegates.RoundedItemDelegate {
                        id: resultItem
                        required property int index
                        required property var modelData
                        text: modelData.label || ""
                        icon.name: "view-grid-symbolic"
                        contentItem: Delegates.SubtitleContentItem {
                            itemDelegate: resultItem
                            subtitle: i18n("Path: %1", modelData.formattedPath || modelData.targetBoardName || "")
                        }
                        Keys.onReturnPressed: clicked()
                        Keys.onEnterPressed: clicked()
                        onClicked: {
                            wfDlg.matchSelected(modelData.targetBoardId, modelData.buttonId)
                            wfDlg.close()
                        }
                        Rectangle {
                            anchors.fill: parent
                            radius: Kirigami.Units.cornerRadius
                            color: "transparent"
                            border.color: Kirigami.Theme.highlightColor
                            border.width: 4
                            visible: wfDlg.opened && wfDlg.scanningEnabled && wfDlg.scanSlot === (resultItem.index + 1)
                        }
                        DwellArea { target: resultItem }
                    }
                }
            }

            Kirigami.PlaceholderMessage {
                anchors.centerIn: parent
                width: parent.width - Kirigami.Units.gridUnit * 3
                visible: wingmate.wordFinderResults.length === 0
                icon.name: "edit-find-symbolic"
                text: searchField.text.length > 0 ? i18n("No matching buttons") : i18n("Search this Screen")
                explanation: searchField.text.length === 0 ? i18n("Type a word to see its page path and jump straight to it.") : ""
            }
        }

        Kirigami.Separator { Layout.fillWidth: true }

        RowLayout {
            Layout.fillWidth: true
            Layout.margins: Kirigami.Units.smallSpacing
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: wfCloseBtn
                text: i18n("Close")
                icon.name: "dialog-close"
                Layout.preferredHeight: Math.round(Kirigami.Units.gridUnit * 2.4)
                onClicked: wfDlg.close()
                Rectangle {
                    anchors.fill: parent; anchors.margins: -3; radius: Kirigami.Units.cornerRadius + 2
                    color: "transparent"; border.color: Kirigami.Theme.highlightColor; border.width: 4
                    visible: wfDlg.opened && wfDlg.scanningEnabled && wfDlg.scanSlot === 0
                }
                DwellArea { target: wfCloseBtn }
            }
        }
    }
}
