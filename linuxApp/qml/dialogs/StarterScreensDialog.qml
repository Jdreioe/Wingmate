import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.components as Components

import "../components"

Kirigami.Dialog {
    id: starterDlg
    title: i18n("Starter Vocabularies")
    preferredWidth: Kirigami.Units.gridUnit * 38
    padding: Kirigami.Units.largeSpacing
    standardButtons: Kirigami.Dialog.NoButton

    property int selectedCells: 6
    property string selectedLang: "en"
    property bool loadingPreview: false
    property bool installing: false
    property string installError: ""

    readonly property var langCodes: ["en", "da", "de"]
    readonly property var gridSizes: [4, 6, 8]

    function contrastTextFor(bgColor) {
        return Kirigami.ColorUtils.brightnessForColor(Qt.color(bgColor)) === Kirigami.ColorUtils.Light
               ? "#1b1e20"
               : "#eff0f1"
    }

    function fetchPreview() {
        loadingPreview = true
        installError = ""
        wingmate.previewStarterScreen(selectedCells, selectedLang)
    }

    onOpened: {
        installing = false
        installError = ""
        const pl = ((wingmate.settings && wingmate.settings.primaryLanguage) ? wingmate.settings.primaryLanguage : "en").toLowerCase()
        if (pl.startsWith("da")) selectedLang = "da"
        else if (pl.startsWith("de")) selectedLang = "de"
        else selectedLang = "en"
        langSelector.selectedIndex = Math.max(0, langCodes.indexOf(selectedLang))
        gridSelector.selectedIndex = Math.max(0, gridSizes.indexOf(selectedCells))
        fetchPreview()
    }

    Connections {
        target: wingmate
        function onStarterPreviewChanged() {
            starterDlg.loadingPreview = false
        }
        function onBusyChanged() {
            if (!wingmate.busy) starterDlg.loadingPreview = false
        }
        function onStarterInstallFinished(ok, errorMessage) {
            starterDlg.installing = false
            if (ok) {
                starterDlg.close()
            } else {
                starterDlg.installError = errorMessage || i18n("Could not install starter vocabulary.")
            }
        }
    }

    ColumnLayout {
        implicitWidth: Kirigami.Units.gridUnit * 35
        spacing: Kirigami.Units.largeSpacing

        Controls.Label {
            text: i18n("Preview a ready-made core vocabulary Screen with ARASAAC symbols before downloading. Installed Screens work offline and stay fully editable.")
            wrapMode: Text.WordWrap
            opacity: 0.78
            Layout.fillWidth: true
        }

        Kirigami.InlineMessage {
            Layout.fillWidth: true
            visible: starterDlg.installError.length > 0
            type: Kirigami.MessageType.Error
            text: starterDlg.installError
        }

        // Native KDE RadioSelectors (never uncheckable on repeated click!)
        RowLayout {
            Layout.fillWidth: true
            spacing: Kirigami.Units.largeSpacing

            RowLayout {
                spacing: Kirigami.Units.smallSpacing
                Controls.Label { text: i18n("Language:"); font.bold: true }
                Components.RadioSelector {
                    id: langSelector
                    consistentWidth: true
                    selectedIndex: 0
                    actions: [
                        Kirigami.Action { text: i18n("English"); onTriggered: { starterDlg.selectedLang = "en"; starterDlg.fetchPreview() } },
                        Kirigami.Action { text: i18n("Dansk"); onTriggered: { starterDlg.selectedLang = "da"; starterDlg.fetchPreview() } },
                        Kirigami.Action { text: i18n("Deutsch"); onTriggered: { starterDlg.selectedLang = "de"; starterDlg.fetchPreview() } }
                    ]
                }
            }

            Item { Layout.fillWidth: true }

            RowLayout {
                spacing: Kirigami.Units.smallSpacing
                Controls.Label { text: i18n("Grid:"); font.bold: true }
                Components.RadioSelector {
                    id: gridSelector
                    consistentWidth: true
                    selectedIndex: 1
                    actions: [
                        Kirigami.Action { text: "4×4"; onTriggered: { starterDlg.selectedCells = 4; starterDlg.fetchPreview() } },
                        Kirigami.Action { text: "6×6"; onTriggered: { starterDlg.selectedCells = 6; starterDlg.fetchPreview() } },
                        Kirigami.Action { text: "8×8"; onTriggered: { starterDlg.selectedCells = 8; starterDlg.fetchPreview() } }
                    ]
                }
            }
        }

        // Metadata summary line
        RowLayout {
            Layout.fillWidth: true
            Controls.Label {
                font.bold: true
                text: (wingmate.starterPreview && wingmate.starterPreview.boardName)
                      ? i18n("%1 — %2 pages · %3 core words",
                             wingmate.starterPreview.boardName,
                             wingmate.starterPreview.pageCount,
                             wingmate.starterPreview.wordCount)
                      : i18n("Home Page Preview")
            }
            Item { Layout.fillWidth: true }
            Controls.BusyIndicator {
                running: starterDlg.loadingPreview || starterDlg.installing
                visible: running
                implicitWidth: Kirigami.Units.iconSizes.smallMedium
                implicitHeight: Kirigami.Units.iconSizes.smallMedium
            }
        }

        // Preview canvas honoring actual cell row/col coordinates
        Rectangle {
            id: previewFrame
            Layout.fillWidth: true
            Layout.preferredHeight: Kirigami.Units.gridUnit * 19
            radius: Kirigami.Units.cornerRadius
            Kirigami.Theme.colorSet: Kirigami.Theme.View
            Kirigami.Theme.inherit: false
            color: Kirigami.Theme.backgroundColor
            border.color: Kirigami.ColorUtils.linearInterpolation(Kirigami.Theme.backgroundColor, Kirigami.Theme.textColor, Kirigami.Theme.frameContrast)
            border.width: 1
            clip: true

            readonly property int cols: Math.max(1, wingmate.starterPreview.columns || starterDlg.selectedCells)
            readonly property int rows: Math.max(1, wingmate.starterPreview.rows || starterDlg.selectedCells)
            readonly property var previewCells: (wingmate.starterPreview && wingmate.starterPreview.cells) ? wingmate.starterPreview.cells : []
            readonly property real gap: 4
            readonly property real innerW: Math.max(1, width - Kirigami.Units.largeSpacing * 2)
            readonly property real innerH: Math.max(1, height - Kirigami.Units.largeSpacing * 2)
            readonly property real cellW: (innerW - gap * (cols - 1)) / cols
            readonly property real cellH: (innerH - gap * (rows - 1)) / rows

            Item {
                anchors.fill: parent
                anchors.margins: Kirigami.Units.largeSpacing
                visible: !starterDlg.loadingPreview && previewFrame.previewCells.length > 0

                Repeater {
                    model: previewFrame.previewCells
                    delegate: Rectangle {
                        readonly property int r: modelData.row !== undefined ? modelData.row : Math.floor(index / previewFrame.cols)
                        readonly property int c: modelData.col !== undefined ? modelData.col : (index % previewFrame.cols)
                        x: c * (previewFrame.cellW + previewFrame.gap)
                        y: r * (previewFrame.cellH + previewFrame.gap)
                        width: previewFrame.cellW
                        height: previewFrame.cellH
                        radius: Kirigami.Units.cornerRadius
                        readonly property color tileBg: (modelData.resolvedBackgroundColor && modelData.resolvedBackgroundColor.length > 0)
                                                        ? modelData.resolvedBackgroundColor
                                                        : (modelData.backgroundColor && modelData.backgroundColor.length > 0)
                                                          ? modelData.backgroundColor
                                                          : Kirigami.Theme.alternateBackgroundColor
                        color: tileBg
                        border.color: Kirigami.ColorUtils.linearInterpolation(tileBg, starterDlg.contrastTextFor(tileBg), Kirigami.Theme.frameContrast)
                        border.width: 1

                        ColumnLayout {
                            anchors.fill: parent
                            anchors.margins: 3
                            spacing: 1
                            Image {
                                visible: !!(modelData.imageUrl && modelData.imageUrl.length > 0)
                                source: modelData.imageUrl || ""
                                sourceSize.width: 96
                                sourceSize.height: 96
                                fillMode: Image.PreserveAspectFit
                                Layout.fillWidth: true
                                Layout.fillHeight: true
                                asynchronous: true
                            }
                            Controls.Label {
                                Layout.fillWidth: true
                                text: modelData.label || ""
                                color: starterDlg.contrastTextFor(tileBg)
                                font.pointSize: Kirigami.Theme.smallFont.pointSize
                                font.bold: true
                                horizontalAlignment: Text.AlignHCenter
                                elide: Text.ElideRight
                            }
                        }
                    }
                }
            }

            Kirigami.PlaceholderMessage {
                anchors.centerIn: parent
                width: parent.width - Kirigami.Units.gridUnit * 3
                visible: !starterDlg.loadingPreview && previewFrame.previewCells.length === 0
                icon.name: "network-disconnect"
                text: i18n("Preview could not be loaded")
                explanation: i18n("Check your connection or try reloading the starter preview.")
                helpfulAction: Kirigami.Action {
                    text: i18n("Retry Preview")
                    icon.name: "view-refresh-symbolic"
                    onTriggered: starterDlg.fetchPreview()
                }
            }
        }

        RowLayout {
            Layout.fillWidth: true
            spacing: Kirigami.Units.smallSpacing
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: starterCloseBtn
                text: i18n("Close")
                icon.name: "dialog-close"
                onClicked: starterDlg.close()
                DwellArea { target: starterCloseBtn }
            }
            Controls.Button {
                id: starterInstallBtn
                text: starterDlg.installing ? i18n("Installing…") : i18n("Download & Install")
                icon.name: "download-symbolic"
                highlighted: true
                enabled: !starterDlg.installing && !starterDlg.loadingPreview
                onClicked: {
                    starterDlg.installing = true
                    starterDlg.installError = ""
                    wingmate.installStarterScreen(starterDlg.selectedCells, starterDlg.selectedLang)
                }
                DwellArea { target: starterInstallBtn }
            }
        }
    }
}
