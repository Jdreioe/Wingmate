import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../components"

// Edits one inheritance level: a Screen's defaults or a single Page's overrides, plus the Page's own
// background. Choices stay in a local draft until Save succeeds, so Cancel and failed saves never lose or apply them.
FormDialog {
    id: dlg
    objectName: "boardSettingsDialog"
    title: forPage ? i18n("Page Settings") : i18n("Screen Settings")
    standardButtons: Controls.Dialog.NoButton
    closePolicy: saving ? Controls.Popup.NoAutoClose : (Controls.Popup.CloseOnEscape | Controls.Popup.CloseOnPressOutside)
    // A running close transition leaves the modal dim on top of the Screen and the next
    // press never reaches a Button. Close as soon as Save finishes.
    exit: Transition {}

    property var editingAccessDialog: null

    property string screenId: ""
    property string boardId: ""
    property bool forPage: true
    // "loading" until the saved level arrives, "loadFailed" offers Retry, "ready" shows the form.
    property string phase: "loading"
    property bool saving: false
    property string errorText: ""
    property var editor: ({})
    property var pendingEditor: null
    property var draft: ({})
    // The Page's background, not inherited: { color, imageUrl, fit } plus `image`, which is
    // "keep", "remove" or a prepared photo's data URL. imageUrl is what the preview shows.
    property var backgroundDraft: ({})
    // Shape of the Page on screen, so the preview crops and fits like the real Page.
    property real pageAspect: 4 / 3
    property int pageRows: 4
    property int pageColumns: 4

    readonly property var inherited: editor.inherited || {}
    readonly property bool screenLocked: !!editor.isLocked
    readonly property bool editingLocked: !!(wingmate.editingAccess && wingmate.editingAccess.enabled && !wingmate.editingAccess.unlocked)
    readonly property bool hasOverrides: {
        for (let i = 0; i < rows.length; i++) {
            if ((draft[rows[i].key] || "inherit") !== "inherit") return true
        }
        for (let j = 0; j < spacingRows.length; j++) {
            if (isSpacingSet(spacingRows[j].key)) return true
        }
        return false
    }
    readonly property bool hasCommunicationCue: effectiveToggle("showLabels") || effectiveToggle("showSymbols")
    readonly property bool canSave: phase === "ready" && !saving && !screenLocked && hasCommunicationCue
    readonly property var savedBackground: editor.background || {}
    readonly property bool backgroundColorEdited: (backgroundDraft.color || "") !== (savedBackground.color || "")
    readonly property bool canEditBackground: forPage && phase === "ready" && !saving && !screenLocked

    readonly property var rows: [
        { key: "showLabels", title: i18n("Button labels"),
          options: [{ value: "on", text: i18n("Show") }, { value: "off", text: i18n("Hide") }] },
        { key: "showSymbols", title: i18n("Button symbols"),
          options: [{ value: "on", text: i18n("Show") }, { value: "off", text: i18n("Hide") }] },
        { key: "labelAtTop", title: i18n("Label position"),
          options: [{ value: "on", text: i18n("Above the symbol") }, { value: "off", text: i18n("Below the symbol") }] },
        { key: "showMessageBar", title: i18n("Message bar"),
          options: [{ value: "on", text: i18n("Show") }, { value: "off", text: i18n("Hide") }] },
        { key: "messageBarEditable", title: i18n("Typing in the Message bar"),
          options: [{ value: "on", text: i18n("Allowed") }, { value: "off", text: i18n("Not allowed") }] },
        { key: "cacheSpeech", title: i18n("Preload cloud speech"),
          options: [{ value: "on", text: i18n("On") }, { value: "off", text: i18n("Off") }] },
        { key: "activationBehavior", title: i18n("When a Button is selected"),
          options: [{ value: "SpeakAndAdd", text: i18n("Speak and add to the message") },
                    { value: "AddOnly", text: i18n("Add to the message only") },
                    { value: "SpeakOnly", text: i18n("Speak only") }] },
        { key: "returnBehavior", title: i18n("After a selection"),
          options: [{ value: "Stay", text: i18n("Stay on this Page") },
                    { value: "Previous", text: i18n("Go back to the previous Page") },
                    { value: "StartPage", text: i18n("Go to the Starting Page") }] }
    ]

    // Sizes for a physical keyguard, in logical pixels. A missing or null draft value inherits; 0 is a real choice.
    readonly property var spacingRows: [
        { key: "cellGapDp", maxKey: "maxCellGapDp", title: i18n("Cell gap (px)"),
          hint: i18n("Space between neighbouring Buttons") },
        { key: "outerMarginDp", maxKey: "maxOuterMarginDp", title: i18n("Outer margin (px)"),
          hint: i18n("Space between the Buttons and the edge of the Page") }
    ]

    function openFor(targetScreenId, targetBoardId, targetForPage) {
        screenId = targetScreenId
        boardId = targetBoardId
        forPage = targetForPage
        editor = ({})
        draft = ({})
        backgroundDraft = ({})
        errorText = ""
        saving = false
        open()
        reload()
    }

    function reload() {
        phase = "loading"
        pendingEditor = null
        errorText = ""
        wingmate.loadBoardSettings(screenId, boardId, forPage)
    }

    function applyEditor(loaded) {
        editor = loaded
        draft = Object.assign({}, loaded.choices || {})
        const bg = loaded.background || {}
        backgroundDraft = { color: bg.color || "", imageUrl: bg.imageUrl || "", image: "keep", fit: bg.fit || "Fill" }
        phase = "ready"
    }

    onOpenedChanged: {
        if (opened && pendingEditor && phase === "loading") {
            const loaded = pendingEditor
            pendingEditor = null
            applyEditor(loaded)
        }
    }

    // What `inherit` means here, as one of the row's option values.
    function inheritedValue(key) {
        const v = key === "cacheSpeech" ? editor.inheritedCacheSpeech : inherited[key]
        if (v === true) return "on"
        if (v === false) return "off"
        return v === undefined ? "" : String(v)
    }

    function effectiveToggle(key) {
        const chosen = draft[key] || "inherit"
        return (chosen === "inherit" ? inheritedValue(key) : chosen) === "on"
    }

    function optionText(row, value) {
        for (let i = 0; i < row.options.length; i++) {
            if (row.options[i].value === value) return row.options[i].text
        }
        return value
    }

    function comboModel(row) {
        const current = optionText(row, inheritedValue(row.key))
        const inheritText = forPage ? i18n("Same as Screen (%1)", current) : i18n("Same as app settings (%1)", current)
        const defaultOff = row.key === "cacheSpeech" && !forPage
        return [{ value: "inherit", text: defaultOff ? i18n("Default (Off)") : inheritText }].concat(row.options)
    }

    // The closed combo shows this. indexOfValue() does not re-run when the model arrives,
    // so a currentIndex bound to it stays -1 and the box looks empty.
    function choiceLabel(row, chosen) {
        const items = comboModel(row)
        for (let i = 0; i < items.length; i++) {
            if (items[i].value === chosen) return items[i].text
        }
        return items.length ? items[0].text : ""
    }

    function isSpacingSet(key) {
        const v = draft[key]
        return v !== undefined && v !== null
    }

    // The size shown for a spacing row: this level's choice, or what it inherits.
    function spacingValue(key) {
        return isSpacingSet(key) ? draft[key] : (inherited[key] || 0)
    }

    function setChoice(key, value) {
        const next = Object.assign({}, draft)
        next[key] = value
        draft = next
        errorText = ""
    }

    function setBackground(changes) {
        backgroundDraft = Object.assign({}, backgroundDraft, changes)
        errorText = ""
    }

    function setBackgroundColor(hex) { setBackground({ color: hex }) }
    function chooseBackgroundPhoto(dataUrl) { setBackground({ image: dataUrl, imageUrl: dataUrl }) }
    function removeBackgroundPhoto() { setBackground({ image: "remove", imageUrl: "" }) }
    function setBackgroundFit(fit) { setBackground({ fit: fit }) }

    // Sends the color only when it changed, so a color this editor cannot show is never cleared by accident.
    function backgroundPayload() {
        const out = { image: backgroundDraft.image || "keep", fit: backgroundDraft.fit || "Fill" }
        if (backgroundColorEdited) out.color = backgroundDraft.color || ""
        return out
    }

    function resetLevel() {
        const next = {}
        for (let i = 0; i < rows.length; i++) next[rows[i].key] = "inherit"
        for (let j = 0; j < spacingRows.length; j++) next[spacingRows[j].key] = null
        draft = next
        errorText = ""
    }

    function save() {
        if (!canSave) return
        if (editingLocked && editingAccessDialog) {
            editingAccessDialog.openWithCallback(function() { dlg.save() })
            return
        }
        saving = true
        errorText = ""
        const payload = Object.assign({}, draft)
        if (forPage) payload.background = backgroundPayload()
        wingmate.saveBoardSettings(screenId, boardId, forPage, payload)
    }

    Connections {
        target: wingmate
        function onBoardSettingsLoaded(loaded) {
            // open() is asynchronous. Keep a result that arrives first and apply it
            // once the dialog is actually open, instead of dropping it.
            if (dlg.phase !== "loading") return
            if (loaded.boardId !== dlg.boardId || loaded.forPage !== dlg.forPage) return
            if (!dlg.opened) {
                dlg.pendingEditor = loaded
                return
            }
            dlg.applyEditor(loaded)
        }
        function onBoardSettingsSaved(saved) {
            if (!dlg.saving) return
            dlg.saving = false
            dlg.close()
        }
        function onBoardSettingsFailed(message) {
            if (dlg.phase === "loading") {
                dlg.phase = "loadFailed"
                dlg.errorText = message
            } else if (dlg.saving) {
                dlg.saving = false
                dlg.errorText = message
            }
        }
    }

    FormCard.FormTextDelegate {
        objectName: "boardSettingsLevel"
        visible: dlg.phase === "ready"
        text: dlg.forPage
              ? i18n("Editing Page “%1” in Screen “%2”", dlg.editor.pageName || "", dlg.editor.screenName || "")
              : i18n("Editing Screen “%1”", dlg.editor.screenName || "")
        description: dlg.forPage
                     ? i18n("Changes apply to this Page only. Inherited choices follow the Screen.")
                     : i18n("Changes apply to every Page without its own choice. Pages keep the choices set on them. Inherited choices follow the app's Display settings.")
        textItem.wrapMode: Text.WordWrap
        descriptionItem.wrapMode: Text.WordWrap
    }

    FormCard.FormTextDelegate {
        visible: dlg.phase === "loading"
        text: i18n("Loading settings…")
        leading: Controls.BusyIndicator { running: dlg.phase === "loading" }
    }

    Kirigami.InlineMessage {
        objectName: "boardSettingsError"
        Layout.fillWidth: true
        Layout.margins: Kirigami.Units.smallSpacing
        visible: dlg.errorText.length > 0
        type: Kirigami.MessageType.Error
        text: dlg.errorText
        actions: [
            Kirigami.Action {
                text: i18n("Retry")
                icon.name: "view-refresh-symbolic"
                visible: dlg.phase === "loadFailed"
                onTriggered: dlg.reload()
            }
        ]
    }

    Kirigami.InlineMessage {
        Layout.fillWidth: true
        Layout.margins: Kirigami.Units.smallSpacing
        visible: dlg.phase === "ready" && dlg.screenLocked
        type: Kirigami.MessageType.Information
        text: i18n("This Screen is locked. Unlock it from the Screens library to change its settings.")
    }

    Kirigami.InlineMessage {
        objectName: "boardSettingsCueWarning"
        Layout.fillWidth: true
        Layout.margins: Kirigami.Units.smallSpacing
        visible: dlg.phase === "ready" && !dlg.hasCommunicationCue
        type: Kirigami.MessageType.Warning
        text: i18n("Buttons need labels or symbols. Show at least one of them.")
    }

    Repeater {
        model: dlg.phase === "ready" ? dlg.rows : []
        delegate: ColumnLayout {
            id: rowItem
            required property var modelData
            required property int index
            readonly property string chosen: dlg.draft[modelData.key] || "inherit"
            Layout.fillWidth: true
            spacing: 0

            FormCard.FormDelegateSeparator { visible: rowItem.index > 0 }
            FormCard.FormComboBoxDelegate {
                id: combo
                objectName: "boardSetting_" + rowItem.modelData.key
                Layout.fillWidth: true
                enabled: !dlg.saving && !dlg.screenLocked
                text: rowItem.modelData.title
                description: rowItem.modelData.key === "cacheSpeech"
                             ? i18n("When online, Wingmate sends Button text over the network to your cloud voice provider before you speak. Your provider may charge you. Audio is stored on this device and stays here if you turn preloading off. Nothing is preloaded while the speech cache is off.")
                             : rowItem.chosen === "inherit"
                             ? i18n("Inherited")
                             : (dlg.forPage ? i18n("Set on this Page") : i18n("Set on this Screen"))
                model: dlg.comboModel(rowItem.modelData)
                textRole: "text"
                valueRole: "value"
                displayText: dlg.choiceLabel(rowItem.modelData, rowItem.chosen)
                // indexOfValue() does not subscribe to the model, so it stays -1
                // and the closed combo draws no choice.
                currentIndex: {
                    const wanted = rowItem.chosen
                    for (let i = 0; i < count; i++) {
                        if (valueAt(i) === wanted) return i
                    }
                    return 0
                }
                onActivated: index => {
                    dlg.setChoice(rowItem.modelData.key, model[index].value)
                    currentIndex = Qt.binding(() => {
                        const wanted = rowItem.chosen
                        for (let i = 0; i < count; i++) {
                            if (valueAt(i) === wanted) return i
                        }
                        return 0
                    })
                }
            }
        }
    }

    ColumnLayout {
        id: backgroundSection
        objectName: "pageBackgroundSection"
        Layout.fillWidth: true
        visible: dlg.forPage && dlg.phase === "ready"
        spacing: 0

        FormCard.FormDelegateSeparator {}
        FormCard.FormHeader {
            Layout.fillWidth: true
            title: i18n("Page background")
        }
        FormCard.FormTextDelegate {
            Layout.fillWidth: true
            text: i18n("Shown behind the Buttons on this Page only. Buttons keep their own colors.")
            textItem.wrapMode: Text.WordWrap
        }

        // Follows the Page's current shape and grid so Fill and Fit crop as they will on screen.
        Item {
            Layout.fillWidth: true
            Layout.preferredHeight: previewFrame.height + Kirigami.Units.largeSpacing * 2
            Rectangle {
                id: previewFrame
                anchors.centerIn: parent
                readonly property real maxW: Math.min(parent.width - Kirigami.Units.largeSpacing * 2, Kirigami.Units.gridUnit * 18)
                readonly property real maxH: Kirigami.Units.gridUnit * 11
                readonly property real aspect: Math.max(0.2, Math.min(5, dlg.pageAspect))
                width: Math.min(maxW, maxH * aspect)
                height: width / aspect
                color: "transparent"
                border.color: Kirigami.ColorUtils.linearInterpolation(Kirigami.Theme.backgroundColor, Kirigami.Theme.textColor, Kirigami.Theme.frameContrast)
                border.width: 1

                PageBackgroundView {
                    id: backgroundPreview
                    objectName: "pageBackgroundPreview"
                    anchors.fill: parent
                    anchors.margins: 1
                    background: dlg.backgroundDraft
                }
                Grid {
                    anchors.fill: backgroundPreview
                    anchors.margins: Kirigami.Units.smallSpacing
                    rows: Math.max(1, dlg.pageRows)
                    columns: Math.max(1, dlg.pageColumns)
                    spacing: 2
                    Repeater {
                        model: Math.max(1, dlg.pageRows) * Math.max(1, dlg.pageColumns)
                        Rectangle {
                            width: (backgroundPreview.width - Kirigami.Units.smallSpacing * 2 - 2 * (dlg.pageColumns - 1)) / Math.max(1, dlg.pageColumns)
                            height: (backgroundPreview.height - Kirigami.Units.smallSpacing * 2 - 2 * (dlg.pageRows - 1)) / Math.max(1, dlg.pageRows)
                            radius: 2
                            color: Kirigami.Theme.backgroundColor
                            opacity: 0.55
                        }
                    }
                }
            }
        }

        Kirigami.InlineMessage {
            objectName: "pageBackgroundMissing"
            Layout.fillWidth: true
            Layout.margins: Kirigami.Units.smallSpacing
            visible: backgroundPreview.imageMissing
            type: Kirigami.MessageType.Warning
            text: i18n("The photo for this Page can't be loaded, so the Page shows only its color. Choose another photo or remove it.")
        }

        FormCard.FormColorDelegate {
            id: backgroundColorPicker
            objectName: "pageBackgroundColor"
            Layout.fillWidth: true
            enabled: dlg.canEditBackground
            text: dlg.backgroundDraft.color ? i18n("Background color") : i18n("Background color: none")
            color: dlg.backgroundDraft.color ? dlg.backgroundDraft.color : "transparent"
            onColorChanged: {
                const hex = color.a > 0 ? color.toString() : ""
                if (hex.toLowerCase() !== (dlg.backgroundDraft.color || "").toLowerCase()) dlg.setBackgroundColor(hex)
                // The picker assigns `color` directly; bind it back to the draft.
                color = Qt.binding(() => dlg.backgroundDraft.color ? dlg.backgroundDraft.color : "transparent")
            }
        }
        FormCard.FormButtonDelegate {
            id: removeColorBtn
            objectName: "pageBackgroundRemoveColor"
            Layout.fillWidth: true
            visible: !!dlg.backgroundDraft.color
            enabled: dlg.canEditBackground
            text: i18n("Remove Background Color")
            icon.name: "edit-clear-symbolic"
            onClicked: dlg.setBackgroundColor("")
            DwellArea { target: removeColorBtn }
        }
        FormCard.FormDelegateSeparator {}
        PhotoPicker {
            id: backgroundPhotoPicker
            objectName: "pageBackgroundPhotoPicker"
            Layout.fillWidth: true
            maxEdge: 1280
            enabled: dlg.canEditBackground && !busy
            text: busy ? i18n("Preparing photo…") : (dlg.backgroundDraft.imageUrl ? i18n("Replace Photo…") : i18n("Choose Photo…"))
            onPicked: dataUrl => dlg.chooseBackgroundPhoto(dataUrl)
        }
        FormCard.FormButtonDelegate {
            id: removePhotoBtn
            objectName: "pageBackgroundRemovePhoto"
            Layout.fillWidth: true
            visible: !!dlg.backgroundDraft.imageUrl
            enabled: dlg.canEditBackground
            text: i18n("Remove Photo")
            icon.name: "edit-delete-symbolic"
            onClicked: dlg.removeBackgroundPhoto()
            DwellArea { target: removePhotoBtn }
        }
        FormCard.FormComboBoxDelegate {
            id: fitCombo
            objectName: "pageBackgroundFit"
            Layout.fillWidth: true
            visible: !!dlg.backgroundDraft.imageUrl
            enabled: dlg.canEditBackground
            text: i18n("Photo size")
            description: currentValue === "Fit"
                         ? i18n("Fit: the whole photo shows, with the background color around it.")
                         : i18n("Fill: the photo covers the whole Page and may be cropped.")
            model: [{ value: "Fill", text: i18n("Fill the Page") }, { value: "Fit", text: i18n("Fit the whole photo") }]
            textRole: "text"
            valueRole: "value"
            displayText: (dlg.backgroundDraft.fit || "Fill") === "Fit" ? i18n("Fit the whole photo") : i18n("Fill the Page")
            currentIndex: {
                const wanted = dlg.backgroundDraft.fit || "Fill"
                for (let i = 0; i < count; i++) {
                    if (valueAt(i) === wanted) return i
                }
                return 0
            }
            onActivated: index => {
                dlg.setBackgroundFit(model[index].value)
                currentIndex = Qt.binding(() => {
                    const wanted = dlg.backgroundDraft.fit || "Fill"
                    for (let i = 0; i < count; i++) {
                        if (valueAt(i) === wanted) return i
                    }
                    return 0
                })
            }
        }
    }

    FormCard.FormTextDelegate {
        visible: dlg.phase === "ready"
        text: i18n("Keyguard spacing")
        description: i18n("Match the openings of a physical keyguard. Small windows shrink the spacing while they are small, and the saved sizes return when the window grows.")
        textItem.font.bold: true
        descriptionItem.wrapMode: Text.WordWrap
    }

    Repeater {
        model: dlg.phase === "ready" ? dlg.spacingRows : []
        delegate: ColumnLayout {
            id: spacingItem
            required property var modelData
            readonly property bool isSet: dlg.isSpacingSet(modelData.key)
            readonly property int shownValue: dlg.spacingValue(modelData.key)
            Layout.fillWidth: true
            spacing: 0

            FormCard.FormDelegateSeparator {}
            FormCard.FormComboBoxDelegate {
                objectName: "boardSettingSource_" + spacingItem.modelData.key
                Layout.fillWidth: true
                enabled: !dlg.saving && !dlg.screenLocked
                text: spacingItem.modelData.title
                description: spacingItem.modelData.hint
                model: [
                    { value: "inherit", text: dlg.forPage
                                              ? i18n("Same as Screen (%1 px)", dlg.inherited[spacingItem.modelData.key] || 0)
                                              : i18n("Wingmate default (%1 px)", dlg.inherited[spacingItem.modelData.key] || 0) },
                    { value: "set", text: dlg.forPage ? i18n("Set on this Page") : i18n("Set on this Screen") }
                ]
                textRole: "text"
                valueRole: "value"
                currentIndex: spacingItem.isSet ? 1 : 0
                onActivated: index => {
                    // Start a new choice from the inherited size so the grid does not jump.
                    dlg.setChoice(spacingItem.modelData.key, index === 1 ? spacingItem.shownValue : null)
                    currentIndex = Qt.binding(() => spacingItem.isSet ? 1 : 0)
                }
            }
            FormCard.FormSpinBoxDelegate {
                id: spin
                objectName: "boardSettingSize_" + spacingItem.modelData.key
                Layout.fillWidth: true
                visible: spacingItem.isSet
                enabled: !dlg.saving && !dlg.screenLocked
                label: spacingItem.modelData.title
                from: 0
                to: dlg.editor[spacingItem.modelData.maxKey] || 0
                value: spacingItem.shownValue
                onValueModified: {
                    dlg.setChoice(spacingItem.modelData.key, spin.value)
                    spin.value = Qt.binding(() => spacingItem.shownValue)
                }
            }
        }
    }
    RowLayout {
        Layout.fillWidth: true
        Layout.margins: Kirigami.Units.smallSpacing
        spacing: Kirigami.Units.smallSpacing

        Controls.Button {
            id: resetBtn
            objectName: "boardSettingsReset"
            text: dlg.forPage ? i18n("Reset Page to Screen") : i18n("Reset Screen to App Settings")
            icon.name: "edit-undo-symbolic"
            visible: dlg.phase === "ready"
            enabled: dlg.hasOverrides && !dlg.saving && !dlg.screenLocked
            Controls.ToolTip.visible: hovered
            Controls.ToolTip.text: i18n("Set every choice here back to inherited. Nothing changes until you save.")
            onClicked: dlg.resetLevel()
            DwellArea { target: resetBtn }
        }
        Item { Layout.fillWidth: true }
        Controls.Button {
            id: cancelBtn
            text: i18n("Cancel")
            icon.name: "dialog-cancel"
            enabled: !dlg.saving
            onClicked: dlg.close()
            DwellArea { target: cancelBtn }
        }
        Controls.Button {
            id: saveBtn
            objectName: "boardSettingsSave"
            text: dlg.saving ? i18n("Saving…") : i18n("Save")
            icon.name: "document-save-symbolic"
            visible: dlg.phase === "ready"
            enabled: dlg.canSave
            onClicked: dlg.save()
            DwellArea { target: saveBtn }
        }
    }
}
