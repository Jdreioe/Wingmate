import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../components"

// In-page trailing Inspector panel (selection owned by ActiveScreenPage; never overlaps toolbar!)
Rectangle {
    id: inspector
    objectName: "screenInspector"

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
    property string selectedButtonId: ""
    property bool languageDirty: false
    readonly property var shapeEntries: [
        { value: "rounded", text: i18n("Rounded (default)") },
        { value: "square", text: i18n("Square") },
        { value: "pill", text: i18n("Pill") },
        { value: "speech", text: i18n("Speech bubble") },
        { value: "thought", text: i18n("Thought bubble") }
    ]
    property bool preservedMathMode: false
    // Background colour string as loaded; re-sent verbatim until the Supporter picks a new colour.
    property string loadedBackgroundColor: ""
    property bool backgroundColorTouched: false
    property string loadedBorderColor: ""
    property bool borderColorTouched: false
    // A link the Page picker cannot show (e.g. to a Page outside this Screen) is kept until replaced.
    property string unresolvedLinkedBoardId: ""
    // Ordered Button actions as { raw, kind }. `raw` is saved verbatim (whitespace intact); `kind` comes from
    // the shared OBF action parser via the snapshot, or from the add menu for new actions.
    property var actionItems: []
    readonly property bool editingAllowed: {
        const set = activeScreenSummary ? activeScreenSummary.boardSet : null
        const access = wingmate.editingAccess
        return !(set && set.isLocked) && !(access && access.enabled && !access.unlocked)
    }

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

    // Actions the mobile editor offers; insertion text is entered in insertTextDialog.
    readonly property var addableActions: [
        { raw: ":space", kind: "Space" },
        { raw: ":backspace", kind: "Backspace" },
        { raw: ":clear", kind: "Clear" },
        { raw: ":speak", kind: "Speak" },
        { raw: ":home", kind: "Home" },
        { raw: ":prediction", kind: "Prediction" }
    ]

    function actionTitle(item) {
        switch (item.kind) {
        case "Insert": return i18n("Insert “%1”", item.raw.substring(1))
        case "Space": return i18n("Insert space")
        case "Backspace": return i18n("Backspace")
        case "Clear": return i18n("Clear message")
        case "Speak": return i18n("Speak message")
        case "Home": return i18n("Go to starting page")
        case "Prediction": return i18n("Insert prediction")
        case "Wrap": return i18n("Wrap selection")
        case "NativeKeyboard": return i18n("Open keyboard")
        case "Pause": return i18n("Pause speech")
        case "Resume": return i18n("Resume speech")
        case "Stop": return i18n("Stop speech")
        case "SecondaryLanguage": return i18n("Switch language")
        case "HoldMessage": return i18n("Swap held message")
        default: return i18n("Unrecognized action")
        }
    }

    function actionDescription(item) {
        if (item.kind === "Unsupported") return i18n("Kept unchanged and not run: %1", item.raw)
        if (item.kind === "Insert") {
            const text = item.raw.substring(1)
            return text.trim() !== text ? i18n("Includes leading or trailing spaces") : ""
        }
        if (addableActions.some(a => a.kind === item.kind)) return ""
        return i18n("Imported action, kept unchanged")
    }

    // Every action-list edit replaces the array (so bindings update) and saves immediately.
    function setActions(items) {
        actionItems = items
        applyCurrentButton()
    }
    function addAction(raw, kind) {
        setActions(actionItems.concat([{ raw: raw, kind: kind }]))
    }
    function replaceAction(index, raw, kind) {
        const next = actionItems.slice()
        next[index] = { raw: raw, kind: kind }
        setActions(next)
    }
    function removeAction(index) {
        const next = actionItems.slice()
        next.splice(index, 1)
        setActions(next)
    }
    function moveAction(index, delta) {
        const target = index + delta
        if (target < 0 || target >= actionItems.length) return
        const next = actionItems.slice()
        const moved = next[index]
        next[index] = next[target]
        next[target] = moved
        setActions(next)
    }

    // Qt.color() throws on CSS rgb()/rgba() strings common in imported OBF files; never let that abort loadCell.
    function swatchColor(value) {
        if (value.length === 0) return "transparent"
        const m = /^rgba?\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*(?:,\s*([\d.]+)\s*)?\)$/i.exec(value)
        if (m) return Qt.rgba(m[1] / 255, m[2] / 255, m[3] / 255, m[4] === undefined ? 1 : Number(m[4]))
        try {
            return Qt.color(value)
        } catch (e) {
            return "transparent"
        }
    }

    function loadCell(boardId, r, c, cell, field) {
        recording.reset()
        if (selectionBoardId !== boardId) photoPicker.reset()
        loadingCell = true
        selectionBoardId = boardId || ""
        btnLabelField.text = cell && cell.label ? cell.label : ""
        btnVocField.text = cell && cell.vocalization ? cell.vocalization : ""
        loadedBackgroundColor = cell && cell.backgroundColor ? cell.backgroundColor : ""
        btnColorDelegate.color = swatchColor(loadedBackgroundColor)
        backgroundColorTouched = false
        currentImageUrl = cell && cell.imageUrl ? cell.imageUrl : ""
        selectedButtonId = cell ? cell.buttonId : ""
        loadedBorderColor = cell && cell.borderColor ? cell.borderColor : ""
        btnBorder.color = swatchColor(loadedBorderColor)
        borderColorTouched = false
        btnShape.currentIndex = Math.max(0, shapeEntries.findIndex(entry => cell && entry.value === cell.shape))
        btnLanguage.text = cell && cell.language ? cell.language : ""
        languageDirty = false
        preservedMathMode = !!(cell && cell.mathMode)
        if (cell && cell.actionDetails) {
            actionItems = cell.actionDetails.map(a => ({ raw: a.raw, kind: a.kind }))
        } else {
            // Unclassified actions stay read-only and verbatim.
            actionItems = (cell && cell.actions ? cell.actions : []).map(raw => ({ raw: raw, kind: "Unsupported" }))
        }
        btnHiddenSwitch.checked = !!(cell && cell.hidden)
        btnRowSpanSpin.value = field ? Math.max(1, field.rowSpan || 1) : 1
        btnColSpanSpin.value = field ? Math.max(1, field.columnSpan || 1) : 1

        const wt = (cell && cell.wordType) ? cell.wordType : ""
        let wtIdx = 0
        for (let i = 0; i < wordTypeEntries.length; i++) {
            if (wordTypeEntries[i].value === wt) { wtIdx = i; break }
        }
        btnWordTypeCombo.currentIndex = wtIdx

        const linked = (cell && cell.linkedBoardId) ? cell.linkedBoardId : ""
        let lIdx = 0
        if (activeScreenSummary && activeScreenSummary.pages) {
            for (let i = 0; i < activeScreenSummary.pages.length; i++) {
                if (activeScreenSummary.pages[i].id === linked) { lIdx = i + 1; break }
            }
        }
        btnLinkCombo.currentIndex = lIdx
        unresolvedLinkedBoardId = (lIdx === 0) ? linked : ""
        loadingCell = false
        textDirty = false
    }

    function flushPendingEdits() {
        if (textDirty) applyCurrentButton()
        else if (languageDirty) saveProperty("language", btnLanguage.text.trim())
    }

    function saveProperty(field, value) {
        if (loadingCell || selectedRow < 0 || !selectionBoardId || selectionBoardId !== wingmate.activeBoardId) return
        if (field === "language") languageDirty = false
        if (selectedButtonId) wingmate.setButtonProperty(selectionBoardId, selectedButtonId, field, value)
        else applyCurrentButton()
    }

    function applyCurrentButton() {
        // Guard: NEVER write into a different Page if activeBoardId changed!
        if (loadingCell || selectedRow < 0 || selectedCol < 0) return
        if (selectionBoardId.length === 0 || selectionBoardId !== wingmate.activeBoardId) return
        textDirty = false

        const pages = (activeScreenSummary && activeScreenSummary.pages) ? activeScreenSummary.pages : []
        const linkedId = (btnLinkCombo.currentIndex > 0 && pages[btnLinkCombo.currentIndex - 1])
                         ? pages[btnLinkCombo.currentIndex - 1].id : unresolvedLinkedBoardId
        const wt = wordTypeEntries[btnWordTypeCombo.currentIndex] ? wordTypeEntries[btnWordTypeCombo.currentIndex].value : ""
        const bgColor = !backgroundColorTouched ? loadedBackgroundColor
                      : (btnColorDelegate.color.a > 0 ? btnColorDelegate.color.toString() : "")
        wingmate.upsertButtonMap({
            boardId: selectionBoardId,
            row: selectedRow,
            col: selectedCol,
            label: btnLabelField.text.trim(),
            vocalization: btnVocField.text.trim(),
            backgroundColor: bgColor,
            borderColor: borderColorTouched ? btnBorder.borderHex : loadedBorderColor,
            imageUrl: currentImageUrl.trim(),
            clearImage: currentImageUrl.trim().length === 0,
            wordType: wt,
            linkedBoardId: linkedId,
            actions: actionItems.map(a => a.raw),
            hidden: btnHiddenSwitch.checked,
            shape: shapeEntries[btnShape.currentIndex].value,
            language: btnLanguage.text.trim(),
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
                title: inspector.selectedRow >= 0 ? i18n("Selected Button") : i18n("Button Properties")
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
                    objectName: "buttonLabelField"
                    label: i18n("Label")
                    placeholderText: i18n("Text shown on the button")
                    onTextEdited: if (!inspector.loadingCell) inspector.textDirty = true
                    onEditingFinished: inspector.flushPendingEdits()
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormTextFieldDelegate {
                    id: btnVocField
                    label: i18n("Spoken text (optional)")
                    placeholderText: i18n("Override spoken pronunciation")
                    onTextEdited: if (!inspector.loadingCell) inspector.textDirty = true
                    onEditingFinished: inspector.flushPendingEdits()
                }
                FormCard.FormDelegateSeparator {}

                FormCard.FormTextFieldDelegate {
                    id: btnLanguage
                    objectName: "buttonLanguage"
                    label: i18n("Speech language (optional)")
                    placeholderText: i18n("Default voice, or enter e.g. da-DK")
                    onTextEdited: if (!inspector.loadingCell) inspector.languageDirty = true
                    onEditingFinished: inspector.flushPendingEdits()
                }
                FormCard.FormButtonDelegate {
                    visible: btnLanguage.text.length > 0
                    text: i18n("Reset Speech Language")
                    icon.name: "edit-clear-symbolic"
                    onClicked: {
                        btnLanguage.text = ""
                        inspector.saveProperty("language", "")
                    }
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormComboBoxDelegate {
                    id: btnShape
                    objectName: "buttonShape"
                    text: i18n("Shape")
                    model: inspector.shapeEntries
                    textRole: "text"
                    onActivated: inspector.saveProperty("shape", inspector.shapeEntries[currentIndex].value)
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormColorDelegate {
                    id: btnBorder
                    objectName: "buttonBorder"
                    text: i18n("Border Color")
                    readonly property string borderHex: color.a > 0 ? color.toString() : ""
                    onBorderHexChanged: {
                        if (inspector.loadingCell) return
                        inspector.borderColorTouched = true
                        inspector.saveProperty("borderColor", borderHex)
                    }
                }
                FormCard.FormButtonDelegate {
                    visible: btnBorder.color.a > 0
                    text: i18n("Reset Border Color")
                    icon.name: "edit-clear-symbolic"
                    onClicked: btnBorder.color = "transparent"
                }
                FormCard.FormDelegateSeparator {}

                RecordingEditor {
                    id: recording
                    separateSave: true
                    readonly property string buttonId: inspector.recordingCell?.buttonId || ""
                    visible: wingmate.speechAvailable && buttonId.length > 0 && inspector.selectionBoardId === wingmate.activeBoardId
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
                    onColorChanged: {
                        if (inspector.loadingCell) return
                        inspector.backgroundColorTouched = true
                        inspector.applyCurrentButton()
                    }
                }
                FormCard.FormDelegateSeparator { visible: btnColorDelegate.color.a > 0 }
                FormCard.FormButtonDelegate {
                    visible: btnColorDelegate.color.a > 0
                    text: i18n("Reset Background Color")
                    icon.name: "edit-clear-symbolic"
                    onClicked: {
                        btnColorDelegate.color = "transparent"
                        inspector.backgroundColorTouched = true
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
                    onActivated: {
                        inspector.unresolvedLinkedBoardId = ""
                        inspector.applyCurrentButton()
                    }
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

            FormCard.FormHeader {
                visible: inspector.selectedRow >= 0
                title: i18n("Actions (run in order)")
            }
            FormCard.FormCard {
                visible: inspector.selectedRow >= 0
                enabled: inspector.editingAllowed

                FormCard.FormTextDelegate {
                    visible: !inspector.editingAllowed
                    icon.name: "object-locked-symbolic"
                    text: i18n("Actions are locked")
                    description: i18n("Unlock Editing Access and the Screen to change actions.")
                }
                FormCard.FormTextDelegate {
                    visible: inspector.actionItems.length === 0
                    text: i18n("No actions")
                    description: i18n("The button uses its label and page link.")
                }
                Repeater {
                    model: inspector.actionItems
                    delegate: FormCard.AbstractFormDelegate {
                        id: actionRow
                        required property var modelData
                        required property int index
                        readonly property bool unrecognized: modelData.kind === "Unsupported"
                        Layout.fillWidth: true
                        background: null
                        Accessible.name: i18n("Action %1: %2", index + 1, inspector.actionTitle(modelData))
                        contentItem: RowLayout {
                            spacing: Kirigami.Units.smallSpacing
                            Kirigami.Icon {
                                visible: actionRow.unrecognized
                                source: "data-warning-symbolic"
                                Layout.preferredWidth: Kirigami.Units.iconSizes.smallMedium
                                Layout.preferredHeight: Kirigami.Units.iconSizes.smallMedium
                            }
                            ColumnLayout {
                                Layout.fillWidth: true
                                spacing: 0
                                Controls.Label {
                                    Layout.fillWidth: true
                                    text: i18n("%1. %2", actionRow.index + 1, inspector.actionTitle(actionRow.modelData))
                                    font.weight: actionRow.unrecognized ? Font.DemiBold : Font.Normal
                                    wrapMode: Text.Wrap
                                }
                                Controls.Label {
                                    readonly property string details: inspector.actionDescription(actionRow.modelData)
                                    visible: details.length > 0
                                    Layout.fillWidth: true
                                    text: details
                                    font: Kirigami.Theme.smallFont
                                    color: Kirigami.Theme.disabledTextColor
                                    wrapMode: Text.Wrap
                                }
                            }
                            Controls.ToolButton {
                                visible: actionRow.modelData.kind === "Insert"
                                icon.name: "document-edit-symbolic"
                                text: i18n("Edit inserted text")
                                display: Controls.AbstractButton.IconOnly
                                Controls.ToolTip.visible: hovered
                                Controls.ToolTip.text: text
                                onClicked: insertTextDialog.openFor(actionRow.index, actionRow.modelData.raw.substring(1))
                            }
                            Controls.ToolButton {
                                icon.name: "arrow-up"
                                text: i18n("Move action earlier")
                                display: Controls.AbstractButton.IconOnly
                                enabled: actionRow.index > 0
                                Controls.ToolTip.visible: hovered
                                Controls.ToolTip.text: text
                                onClicked: inspector.moveAction(actionRow.index, -1)
                            }
                            Controls.ToolButton {
                                icon.name: "arrow-down"
                                text: i18n("Move action later")
                                display: Controls.AbstractButton.IconOnly
                                enabled: actionRow.index + 1 < inspector.actionItems.length
                                Controls.ToolTip.visible: hovered
                                Controls.ToolTip.text: text
                                onClicked: inspector.moveAction(actionRow.index, 1)
                            }
                            Controls.ToolButton {
                                icon.name: "list-remove-symbolic"
                                text: i18n("Remove action")
                                display: Controls.AbstractButton.IconOnly
                                Controls.ToolTip.visible: hovered
                                Controls.ToolTip.text: text
                                onClicked: inspector.removeAction(actionRow.index)
                            }
                        }
                    }
                }
                FormCard.FormDelegateSeparator {}
                FormCard.FormButtonDelegate {
                    id: addActionButton
                    text: i18n("Add Action…")
                    icon.name: "list-add-symbolic"
                    onClicked: addActionMenu.popup(addActionButton)

                    FittedMenu {
                        id: addActionMenu
                        Controls.MenuItem {
                            text: i18n("Insert text…")
                            onTriggered: insertTextDialog.openFor(-1, "")
                        }
                        Controls.MenuItem {
                            readonly property var entry: inspector.addableActions[0]
                            text: inspector.actionTitle(entry)
                            onTriggered: inspector.addAction(entry.raw, entry.kind)
                        }
                        Controls.MenuItem {
                            readonly property var entry: inspector.addableActions[1]
                            text: inspector.actionTitle(entry)
                            onTriggered: inspector.addAction(entry.raw, entry.kind)
                        }
                        Controls.MenuItem {
                            readonly property var entry: inspector.addableActions[2]
                            text: inspector.actionTitle(entry)
                            onTriggered: inspector.addAction(entry.raw, entry.kind)
                        }
                        Controls.MenuItem {
                            readonly property var entry: inspector.addableActions[3]
                            text: inspector.actionTitle(entry)
                            onTriggered: inspector.addAction(entry.raw, entry.kind)
                        }
                        Controls.MenuItem {
                            readonly property var entry: inspector.addableActions[4]
                            text: inspector.actionTitle(entry)
                            onTriggered: inspector.addAction(entry.raw, entry.kind)
                        }
                        Controls.MenuItem {
                            readonly property var entry: inspector.addableActions[5]
                            text: inspector.actionTitle(entry)
                            onTriggered: inspector.addAction(entry.raw, entry.kind)
                        }
                    }
                }
            }

            Item { Layout.preferredHeight: Kirigami.Units.largeSpacing }
        }
    }

    // Adds (editIndex < 0) or edits an insertion action. The text is saved exactly as typed, spaces included.
    Kirigami.Dialog {
        id: insertTextDialog
        property int editIndex: -1
        title: editIndex < 0 ? i18n("Insert Text") : i18n("Edit Inserted Text")
        standardButtons: Kirigami.Dialog.Cancel
        padding: Kirigami.Units.largeSpacing
        preferredWidth: Kirigami.Units.gridUnit * 20

        function openFor(index, text) {
            editIndex = index
            insertTextField.text = text
            open()
            insertTextField.forceActiveFocus()
        }
        function accept() {
            if (insertTextField.text.length === 0) return
            const raw = "+" + insertTextField.text
            if (editIndex < 0) inspector.addAction(raw, "Insert")
            else inspector.replaceAction(editIndex, raw, "Insert")
            close()
        }

        customFooterActions: [
            Kirigami.Action {
                text: insertTextDialog.editIndex < 0 ? i18n("Add Action") : i18n("Save")
                icon.name: "dialog-ok-apply"
                enabled: insertTextField.text.length > 0
                onTriggered: insertTextDialog.accept()
            }
        ]

        ColumnLayout {
            spacing: Kirigami.Units.smallSpacing
            Controls.Label {
                Layout.fillWidth: true
                text: i18n("Text to add to the message. Leading and trailing spaces are kept.")
                wrapMode: Text.Wrap
            }
            Controls.TextField {
                id: insertTextField
                Layout.fillWidth: true
                Accessible.name: i18n("Text to insert")
                onAccepted: insertTextDialog.accept()
            }
        }
    }
}
