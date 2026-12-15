import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../components"

// In-page trailing Inspector panel (selection owned by ActiveScreenPage; never overlaps toolbar!)
Rectangle {
    id: inspector

    property var recordingCell
    property var activeScreenSummary
    property var symbolSearchDialog
    property int gridRows: 4
    property int gridCols: 4
    property int selectedRow: -1
    property int selectedCol: -1
    property string selectionBoardId: ""
    property bool loadingCell: false
    property bool textDirty: false
    property int pendingShrinkRows: 0
    property int pendingShrinkCols: 0
    property string currentImageUrl: ""
    property string preservedBorderColor: ""
    property string preservedShape: ""
    property string preservedLanguage: ""
    property bool preservedMathMode: false
    property var preservedExtraActions: []

    onSelectedRowChanged: photoPicker.reset()
    onSelectedColChanged: photoPicker.reset()

    signal cellMoveRequested(int newRow, int newCol)
    signal selectionCleared()
    signal closeRequested()

    Kirigami.Theme.colorSet: Kirigami.Theme.Window
    Kirigami.Theme.inherit: false
    color: Kirigami.Theme.backgroundColor

    readonly property var wordTypeEntries: [
        { value: "", text: i18n("(None)") },
        { value: "noun", text: i18n("Noun") },
        { value: "verb", text: i18n("Verb") },
        { value: "adjective", text: i18n("Adjective") },
        { value: "pronoun", text: i18n("Pronoun") },
        { value: "social", text: i18n("Social") },
        { value: "question", text: i18n("Question") },
        { value: "preposition", text: i18n("Preposition") },
        { value: "important", text: i18n("Important") }
    ]

    readonly property var actionEntries: [
        { value: "", text: i18n("(None)") },
        { value: ":speak", text: i18n("Speak message") },
        { value: ":clear", text: i18n("Clear message") },
        { value: ":backspace", text: i18n("Remove last part") },
        { value: ":space", text: i18n("Insert space") },
        { value: ":home", text: i18n("Go to starting page") }
    ]

    function loadCell(boardId, r, c, cell, field) {
        recording.reset()
        if (selectionBoardId !== boardId) photoPicker.reset()
        loadingCell = true
        selectionBoardId = boardId || ""
        btnLabelField.text = cell && cell.label ? cell.label : ""
        btnVocField.text = cell && cell.vocalization ? cell.vocalization : ""
        btnColorDelegate.color = (cell && cell.backgroundColor && cell.backgroundColor.length > 0)
                                 ? Qt.color(cell.backgroundColor) : "transparent"
        currentImageUrl = cell && cell.imageUrl ? cell.imageUrl : ""
        preservedBorderColor = cell && cell.borderColor ? cell.borderColor : ""
        preservedShape = cell && cell.shape ? cell.shape : ""
        preservedLanguage = cell && cell.language ? cell.language : ""
        preservedMathMode = !!(cell && cell.mathMode)
        preservedExtraActions = (cell && cell.actions && cell.actions.length > 1) ? cell.actions.slice(1) : []
        btnHiddenSwitch.checked = !!(cell && cell.hidden)
        btnRowSpanSpin.value = field ? Math.max(1, field.rowSpan || 1) : 1
        btnColSpanSpin.value = field ? Math.max(1, field.columnSpan || 1) : 1

        const wt = (cell && cell.wordType) ? cell.wordType : ""
        let wtIdx = 0
        for (let i = 0; i < wordTypeEntries.length; i++) {
            if (wordTypeEntries[i].value === wt) { wtIdx = i; break }
        }
        btnWordTypeCombo.currentIndex = wtIdx

        const act = (cell && cell.actions && cell.actions.length > 0) ? cell.actions[0] : ""
        let actIdx = 0
        for (let i = 0; i < actionEntries.length; i++) {
            if (actionEntries[i].value === act) { actIdx = i; break }
        }
        btnActionCombo.currentIndex = actIdx

        const linked = (cell && cell.linkedBoardId) ? cell.linkedBoardId : ""
        let lIdx = 0
        if (activeScreenSummary && activeScreenSummary.pages) {
            for (let i = 0; i < activeScreenSummary.pages.length; i++) {
                if (activeScreenSummary.pages[i].id === linked) { lIdx = i + 1; break }
            }
        }
        btnLinkCombo.currentIndex = lIdx
        loadingCell = false
        textDirty = false
    }

    function flushPendingEdits() {
        if (textDirty) applyCurrentButton()
    }

    function applyCurrentButton() {
        // Guard: NEVER write into a different Page if activeBoardId changed!
        if (loadingCell || selectedRow < 0 || selectedCol < 0) return
        if (selectionBoardId.length === 0 || selectionBoardId !== wingmate.activeBoardId) return
        textDirty = false

        const pages = (activeScreenSummary && activeScreenSummary.pages) ? activeScreenSummary.pages : []
        const linkedId = (btnLinkCombo.currentIndex > 0 && pages[btnLinkCombo.currentIndex - 1])
                         ? pages[btnLinkCombo.currentIndex - 1].id : ""
        const wt = wordTypeEntries[btnWordTypeCombo.currentIndex] ? wordTypeEntries[btnWordTypeCombo.currentIndex].value : ""
        const act = actionEntries[btnActionCombo.currentIndex] ? actionEntries[btnActionCombo.currentIndex].value : ""
        const bgHex = btnColorDelegate.color.a > 0 ? btnColorDelegate.color.toString() : ""
        let mergedActions = []
        if (act.length > 0) mergedActions.push(act)
        for (let i = 0; i < preservedExtraActions.length; i++) {
            if (preservedExtraActions[i] && preservedExtraActions[i] !== act) {
                mergedActions.push(preservedExtraActions[i])
            }
        }
        wingmate.upsertButtonMap({
            boardId: selectionBoardId,
            row: selectedRow,
            col: selectedCol,
            label: btnLabelField.text.trim(),
            vocalization: btnVocField.text.trim(),
            backgroundColor: bgHex,
            borderColor: preservedBorderColor,
            imageUrl: currentImageUrl.trim(),
            clearImage: currentImageUrl.trim().length === 0,
            wordType: wt,
            linkedBoardId: linkedId,
            actions: mergedActions,
            hidden: btnHiddenSwitch.checked,
            shape: preservedShape,
            language: preservedLanguage,
            mathMode: preservedMathMode,
            rowSpan: btnRowSpanSpin.value,
            columnSpan: btnColSpanSpin.value
        })
    }

    function requestGridResize(newRows, newCols) {
        if (wingmate.activeBoardId.length === 0) return
        if (newRows === gridRows && newCols === gridCols) return
        if ((newRows < gridRows || newCols < gridCols) && !wingmate.canShrinkPageWithoutDataLoss(newRows, newCols)) {
            pendingShrinkRows = newRows
            pendingShrinkCols = newCols
            shrinkGridConfirm.open()
            return
        }
        wingmate.resizePage(wingmate.activeScreenId, wingmate.activeBoardId, newRows, newCols)
    }

    Kirigami.PromptDialog {
        id: shrinkGridConfirm
        title: i18n("Shrink Grid?")
        subtitle: i18n("Resizing to %1 × %2 will hide buttons placed outside the smaller grid.", inspector.pendingShrinkRows, inspector.pendingShrinkCols)
        standardButtons: Kirigami.Dialog.Cancel
        onRejected: {
            rowsSpin.value = Qt.binding(() => inspector.gridRows)
            colsSpin.value = Qt.binding(() => inspector.gridCols)
        }
        customFooterActions: [
            Kirigami.Action {
                text: i18n("Resize Grid")
                icon.name: "transform-scale"
                onTriggered: {
                    wingmate.resizePage(wingmate.activeScreenId, wingmate.activeBoardId, inspector.pendingShrinkRows, inspector.pendingShrinkCols)
                    shrinkGridConfirm.close()
                }
            }
        ]
    }

    Kirigami.PromptDialog {
        id: removeButtonConfirm
        title: i18n("Remove Button?")
        subtitle: i18n("Remove the button at position (%1, %2)?", inspector.selectedRow + 1, inspector.selectedCol + 1)
        standardButtons: Kirigami.Dialog.Cancel
        customFooterActions: [
            Kirigami.Action {
                text: i18n("Remove Button")
                icon.name: "edit-delete-symbolic"
                onTriggered: {
                    if (inspector.selectionBoardId === wingmate.activeBoardId) {
                        wingmate.clearButton(inspector.selectionBoardId, inspector.selectedRow, inspector.selectedCol)
                    }
                    inspector.selectionCleared()
                    removeButtonConfirm.close()
                }
            }
        ]
    }

    ColumnLayout {
        anchors.fill: parent
        spacing: 0

        Controls.ToolBar {
            Layout.fillWidth: true
            RowLayout {
                anchors.fill: parent
                anchors.leftMargin: Kirigami.Units.largeSpacing
                anchors.rightMargin: Kirigami.Units.smallSpacing
                Kirigami.Heading {
                    text: inspector.selectedRow >= 0
                          ? i18n("Button (%1, %2)", inspector.selectedRow + 1, inspector.selectedCol + 1)
                          : i18n("Page & Button Inspector")
                    level: 3
                    Layout.fillWidth: true
                    elide: Text.ElideRight
                }
                Controls.ToolButton {
                    icon.name: "dialog-close"
                    text: i18n("Hide Inspector")
                    display: Controls.AbstractButton.IconOnly
                    onClicked: inspector.closeRequested()
                    Controls.ToolTip.visible: hovered
                    Controls.ToolTip.text: text
                }
            }
        }

        FormCard.FormCardPage {
            Layout.fillWidth: true
            Layout.fillHeight: true

            FormCard.FormHeader { title: i18n("Page Grid") }
            FormCard.FormCard {
                FormCard.FormSpinBoxDelegate {
                    id: rowsSpin
                    label: i18n("Rows")
                    from: 1; to: 10
                    value: inspector.gridRows
                    onValueModified: {
                        if (value !== inspector.gridRows) {
                            inspector.requestGridResize(value, inspector.gridCols)
                        }
                    }
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormSpinBoxDelegate {
                    id: colsSpin
                    label: i18n("Columns")
                    from: 1; to: 10
                    value: inspector.gridCols
                    onValueModified: {
                        if (value !== inspector.gridCols) {
                            inspector.requestGridResize(inspector.gridRows, value)
                        }
                    }
                }
            }

            FormCard.FormHeader {
                title: inspector.selectedRow >= 0 ? i18n("Selected Button (auto-saves)") : i18n("Button Properties")
            }

            FormCard.FormCard {
                visible: inspector.selectedRow < 0
                FormCard.FormTextDelegate {
                    text: i18n("No button selected")
                    description: i18n("Select any position in the grid to create, move, span, link, or style a button.")
                }
            }

            FormCard.FormCard {
                visible: inspector.selectedRow >= 0

                FormCard.FormTextFieldDelegate {
                    id: btnLabelField
                    label: i18n("Label")
                    placeholderText: i18n("Text shown on the button")
                    onTextEdited: if (!inspector.loadingCell) inspector.textDirty = true
                    onEditingFinished: inspector.applyCurrentButton()
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormTextFieldDelegate {
                    id: btnVocField
                    label: i18n("Spoken text (optional)")
                    placeholderText: i18n("Override spoken pronunciation")
                    onTextEdited: if (!inspector.loadingCell) inspector.textDirty = true
                    onEditingFinished: inspector.applyCurrentButton()
                }
                FormCard.FormDelegateSeparator {}

                RecordingEditor {
                    id: recording
                    separateSave: true
                    readonly property string buttonId: inspector.recordingCell?.buttonId || ""
                    visible: buttonId.length > 0 && inspector.selectionBoardId === wingmate.activeBoardId
                             && !!inspector.activeScreenSummary && !inspector.activeScreenSummary.boardSet.isLocked
                    onButtonIdChanged: reset()
                    savedPath: inspector.recordingCell?.soundPath || ""
                    onSaveRequested: data => wingmate.saveButtonRecording(inspector.selectionBoardId, buttonId, data)
                    Connections {
                        target: wingmate
                        function onButtonRecordingSaved(board, button, success) {
                            if (board !== inspector.selectionBoardId || button !== recording.buttonId || !recording.saving) return
                            recording.saving = false
                            if (success) recording.reset()
                            else recording.errorMessage = i18n("Could not save this recording. Try again.")
                        }
                    }
                }
                FormCard.FormDelegateSeparator { visible: recording.visible }

                // Clean Symbol thumbnail + Choose / Remove controls (no raw URL field!)
                FormCard.AbstractFormDelegate {
                    background: null
                    contentItem: RowLayout {
                        spacing: Kirigami.Units.smallSpacing
                        Rectangle {
                            Layout.preferredWidth: Kirigami.Units.iconSizes.large
                            Layout.preferredHeight: Kirigami.Units.iconSizes.large
                            radius: Kirigami.Units.cornerRadius
                            color: Kirigami.Theme.backgroundColor
                            border.width: 1
                            border.color: Kirigami.ColorUtils.linearInterpolation(Kirigami.Theme.backgroundColor, Kirigami.Theme.textColor, Kirigami.Theme.frameContrast)

                            Image {
                                anchors.fill: parent
                                anchors.margins: 3
                                visible: inspector.currentImageUrl.length > 0
                                source: inspector.currentImageUrl
                                sourceSize.width: 64
                                sourceSize.height: 64
                                fillMode: Image.PreserveAspectFit
                                asynchronous: true
                            }
                            Kirigami.Icon {
                                anchors.centerIn: parent
                                visible: inspector.currentImageUrl.length === 0
                                source: "insert-image-symbolic"
                                width: Kirigami.Units.iconSizes.smallMedium
                                height: Kirigami.Units.iconSizes.smallMedium
                                opacity: 0.5
                            }
                        }
                        Controls.Button {
                            enabled: !photoPicker.busy
                            text: inspector.currentImageUrl.length > 0 ? i18n("Change Symbol…") : i18n("Choose Symbol…")
                            icon.name: "edit-find-symbolic"
                            Layout.fillWidth: true
                            onClicked: {
                                if (inspector.symbolSearchDialog) {
                                    inspector.symbolSearchDialog.openWithCallback(btnLabelField.text, function(url) {
                                        inspector.currentImageUrl = url
                                        inspector.applyCurrentButton()
                                    })
                                }
                            }
                        }
                        Controls.ToolButton {
                            visible: inspector.currentImageUrl.length > 0
                            enabled: !photoPicker.busy
                            icon.name: "edit-clear-symbolic"
                            text: i18n("Remove symbol")
                            display: Controls.AbstractButton.IconOnly
                            Controls.ToolTip.visible: hovered
                            Controls.ToolTip.text: text
                            onClicked: {
                                inspector.currentImageUrl = ""
                                inspector.applyCurrentButton()
                            }
                        }
                    }
                }
                FormCard.FormDelegateSeparator {}
                PhotoPicker {
                    id: photoPicker
                    onPicked: dataUrl => {
                        inspector.currentImageUrl = dataUrl
                        inspector.applyCurrentButton()
                    }
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormColorDelegate {
                    id: btnColorDelegate
                    text: i18n("Background Color")
                    color: "transparent"
                    onColorChanged: if (!inspector.loadingCell) inspector.applyCurrentButton()
                }
                FormCard.FormDelegateSeparator { visible: btnColorDelegate.color.a > 0 }
                FormCard.FormButtonDelegate {
                    visible: btnColorDelegate.color.a > 0
                    text: i18n("Reset Background Color")
                    icon.name: "edit-clear-symbolic"
                    onClicked: {
                        btnColorDelegate.color = "transparent"
                        inspector.applyCurrentButton()
                    }
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormComboBoxDelegate {
                    id: btnWordTypeCombo
                    text: i18n("Word Type")
                    model: inspector.wordTypeEntries
                    textRole: "text"
                    onActivated: inspector.applyCurrentButton()
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormComboBoxDelegate {
                    id: btnActionCombo
                    text: i18n("Special Action")
                    model: inspector.actionEntries
                    textRole: "text"
                    onActivated: inspector.applyCurrentButton()
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormComboBoxDelegate {
                    id: btnLinkCombo
                    text: i18n("Link to Page")
                    model: {
                        let list = [i18n("(None)")]
                        if (inspector.activeScreenSummary && inspector.activeScreenSummary.pages) {
                            for (let i = 0; i < inspector.activeScreenSummary.pages.length; i++) {
                                list.push(inspector.activeScreenSummary.pages[i].name)
                            }
                        }
                        return list
                    }
                    onActivated: inspector.applyCurrentButton()
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormSpinBoxDelegate {
                    id: btnRowSpanSpin
                    label: i18n("Row Span")
                    from: 1
                    to: Math.max(1, inspector.gridRows - Math.max(0, inspector.selectedRow))
                    onValueModified: if (!inspector.loadingCell) inspector.applyCurrentButton()
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormSpinBoxDelegate {
                    id: btnColSpanSpin
                    label: i18n("Column Span")
                    from: 1
                    to: Math.max(1, inspector.gridCols - Math.max(0, inspector.selectedCol))
                    onValueModified: if (!inspector.loadingCell) inspector.applyCurrentButton()
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormSwitchDelegate {
                    id: btnHiddenSwitch
                    text: i18n("Hide button in use mode")
                    onToggled: inspector.applyCurrentButton()
                }
                FormCard.FormDelegateSeparator {}
                FormCard.AbstractFormDelegate {
                    background: null
                    contentItem: RowLayout {
                        spacing: Kirigami.Units.smallSpacing
                        Controls.Label {
                            text: i18n("Move Button")
                            Layout.fillWidth: true
                        }
                        Controls.ToolButton {
                            icon.name: "arrow-left"
                            text: i18n("Move button left")
                            display: Controls.AbstractButton.IconOnly
                            enabled: inspector.selectedCol > 0
                            Controls.ToolTip.visible: hovered
                            Controls.ToolTip.text: text
                            onClicked: {
                                wingmate.moveCell(inspector.selectionBoardId, inspector.selectedRow, inspector.selectedCol, inspector.selectedRow, inspector.selectedCol - 1)
                                inspector.cellMoveRequested(inspector.selectedRow, inspector.selectedCol - 1)
                            }
                        }
                        Controls.ToolButton {
                            icon.name: "arrow-up"
                            text: i18n("Move button up")
                            display: Controls.AbstractButton.IconOnly
                            enabled: inspector.selectedRow > 0
                            Controls.ToolTip.visible: hovered
                            Controls.ToolTip.text: text
                            onClicked: {
                                wingmate.moveCell(inspector.selectionBoardId, inspector.selectedRow, inspector.selectedCol, inspector.selectedRow - 1, inspector.selectedCol)
                                inspector.cellMoveRequested(inspector.selectedRow - 1, inspector.selectedCol)
                            }
                        }
                        Controls.ToolButton {
                            icon.name: "arrow-down"
                            text: i18n("Move button down")
                            display: Controls.AbstractButton.IconOnly
                            enabled: inspector.selectedRow + 1 < inspector.gridRows
                            Controls.ToolTip.visible: hovered
                            Controls.ToolTip.text: text
                            onClicked: {
                                wingmate.moveCell(inspector.selectionBoardId, inspector.selectedRow, inspector.selectedCol, inspector.selectedRow + 1, inspector.selectedCol)
                                inspector.cellMoveRequested(inspector.selectedRow + 1, inspector.selectedCol)
                            }
                        }
                        Controls.ToolButton {
                            icon.name: "arrow-right"
                            text: i18n("Move button right")
                            display: Controls.AbstractButton.IconOnly
                            enabled: inspector.selectedCol + 1 < inspector.gridCols
                            Controls.ToolTip.visible: hovered
                            Controls.ToolTip.text: text
                            onClicked: {
                                wingmate.moveCell(inspector.selectionBoardId, inspector.selectedRow, inspector.selectedCol, inspector.selectedRow, inspector.selectedCol + 1)
                                inspector.cellMoveRequested(inspector.selectedRow, inspector.selectedCol + 1)
                            }
                        }
                    }
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormButtonDelegate {
                    text: i18n("Remove Button…")
                    icon.name: "edit-delete-symbolic"
                    onClicked: removeButtonConfirm.open()
                }
            }

            Item { Layout.preferredHeight: Kirigami.Units.largeSpacing }
        }
    }
}
