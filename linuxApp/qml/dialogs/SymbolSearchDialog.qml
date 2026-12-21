import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami

import "../components"

Kirigami.Dialog {
    id: symDlg
    title: i18n("Symbol Search")
    preferredWidth: Kirigami.Units.gridUnit * 34
    padding: Kirigami.Units.largeSpacing
    standardButtons: Kirigami.Dialog.NoButton

    property var onPicked: null
    property bool hasSearched: false
    property string pendingCacheUrl: ""

    Connections {
        target: wingmate
        function onSymbolImageCached(originalUrl, localUrl) {
            if (symDlg.pendingCacheUrl.length > 0 && originalUrl === symDlg.pendingCacheUrl) {
                symDlg.pendingCacheUrl = ""
                if (symDlg.onPicked) {
                    symDlg.onPicked(localUrl)
                }
                symDlg.close()
            }
        }
    }

    readonly property var packageEntries: [
        { value: "all", label: i18n("All libraries") },
        { value: "arasaac", label: i18n("ARASAAC") },
        { value: "opensymbols", label: i18n("OpenSymbols") },
        { value: "mulberry", label: i18n("Mulberry") }
    ]

    function openWithCallback(initialQuery, callback) {
        onPicked = callback
        hasSearched = false
        wingmate.clearSymbolResults()
        queryField.text = initialQuery || ""
        open()
    }

    onOpened: {
        if (queryField.text.trim().length > 0) {
            hasSearched = true
            wingmate.searchSymbols(queryField.text.trim(), packageEntries[pkgCombo.currentIndex].value)
        }
        queryField.forceActiveFocus()
    }

    ColumnLayout {
        implicitWidth: Kirigami.Units.gridUnit * 31
        spacing: Kirigami.Units.smallSpacing

        RowLayout {
            Layout.fillWidth: true
            spacing: Kirigami.Units.smallSpacing

            Kirigami.SearchField {
                id: queryField
                Layout.fillWidth: true
                placeholderText: i18n("Search symbols (e.g. coffee, happy, help)…")
                onAccepted: {
                    symDlg.hasSearched = true
                    wingmate.searchSymbols(text.trim(), symDlg.packageEntries[pkgCombo.currentIndex].value)
                }
            }
            Controls.ComboBox {
                id: pkgCombo
                model: symDlg.packageEntries
                textRole: "label"
            }
            Controls.Button {
                id: symSearchBtn
                text: i18n("Search")
                icon.name: "edit-find-symbolic"
                highlighted: true
                enabled: !wingmate.symbolSearchBusy && queryField.text.trim().length > 0
                onClicked: {
                    symDlg.hasSearched = true
                    wingmate.searchSymbols(queryField.text.trim(), symDlg.packageEntries[pkgCombo.currentIndex].value)
                }
                DwellArea { target: symSearchBtn }
            }
        }

        Kirigami.InlineMessage {
            Layout.fillWidth: true
            visible: wingmate.symbolSearchStatus.length > 0 && wingmate.symbolSearchStatus !== "Success"
            type: Kirigami.MessageType.Error
            text: wingmate.symbolSearchStatus === "Offline"
                  ? i18n("Symbol search requires an internet connection.")
                  : wingmate.symbolSearchStatus === "RateLimited"
                    ? i18n("Too many symbol searches — please wait a moment and try again.")
                    : i18n("Could not load symbol search results. Please try again.")
        }

        Rectangle {
            Layout.fillWidth: true
            Layout.preferredHeight: Kirigami.Units.gridUnit * 19
            radius: Kirigami.Units.cornerRadius
            Kirigami.Theme.colorSet: Kirigami.Theme.View
            Kirigami.Theme.inherit: false
            color: Kirigami.Theme.backgroundColor
            border.color: Kirigami.ColorUtils.linearInterpolation(Kirigami.Theme.backgroundColor, Kirigami.Theme.textColor, Kirigami.Theme.frameContrast)
            border.width: 1

            Controls.ScrollView {
                anchors.fill: parent
                anchors.margins: Kirigami.Units.smallSpacing
                visible: !wingmate.symbolSearchBusy && wingmate.symbolResults.length > 0

                GridView {
                    clip: true
                    readonly property real tileSize: Math.round(Kirigami.Units.gridUnit * 6)
                    cellWidth: tileSize
                    cellHeight: tileSize
                    model: wingmate.symbolResults

                    delegate: Item {
                        width: GridView.view.cellWidth
                        height: GridView.view.cellHeight

                        Kirigami.AbstractCard {
                            id: symCard
                            anchors.fill: parent
                            anchors.margins: Math.round(Kirigami.Units.smallSpacing / 2)
                            showClickFeedback: true
                            activeFocusOnTab: true
                            Accessible.name: modelData.name || i18n("Symbol")
                            onClicked: {
                                if (symDlg.onPicked && modelData.imageUrl) {
                                    // Download picked symbol into local media/ so it renders offline and in PDF exports
                                    symDlg.pendingCacheUrl = modelData.imageUrl
                                    wingmate.cacheSymbolImage(modelData.imageUrl)
                                } else {
                                    symDlg.close()
                                }
                            }
                            DwellArea { target: symCard }

                            contentItem: ColumnLayout {
                                spacing: Kirigami.Units.smallSpacing / 2
                                Image {
                                    source: modelData.imageUrl || ""
                                    sourceSize.width: 128
                                    sourceSize.height: 128
                                    fillMode: Image.PreserveAspectFit
                                    Layout.fillWidth: true
                                    Layout.fillHeight: true
                                    asynchronous: true
                                }
                                Controls.Label {
                                    text: modelData.name || ""
                                    font: Kirigami.Theme.smallFont
                                    elide: Text.ElideRight
                                    horizontalAlignment: Text.AlignHCenter
                                    Layout.fillWidth: true
                                }
                            }
                        }
                    }
                }
            }

            Controls.BusyIndicator {
                anchors.centerIn: parent
                running: wingmate.symbolSearchBusy
                visible: wingmate.symbolSearchBusy
            }

            Kirigami.PlaceholderMessage {
                anchors.centerIn: parent
                width: parent.width - Kirigami.Units.gridUnit * 3
                visible: !wingmate.symbolSearchBusy && wingmate.symbolResults.length === 0
                icon.name: "edit-find-symbolic"
                text: symDlg.hasSearched ? i18n("No matching symbols found") : i18n("Search OpenSymbols & ARASAAC")
                explanation: symDlg.hasSearched
                             ? i18n("Try a simpler word or switch to All libraries.")
                             : i18n("Type a word above and press Enter.")
            }
        }

        RowLayout {
            Layout.fillWidth: true
            spacing: Kirigami.Units.smallSpacing
            Controls.Label {
                Layout.fillWidth: true
                font: Kirigami.Theme.smallFont
                opacity: 0.7
                wrapMode: Text.WordWrap
                text: i18n("Pictographic symbols by ARASAAC (https://arasaac.org) are licensed under CC BY-NC-SA 3.0.")
            }
            Controls.Button {
                id: symCloseBtn
                text: i18n("Close")
                icon.name: "dialog-close"
                onClicked: symDlg.close()
                DwellArea { target: symCloseBtn }
            }
        }
    }
}
