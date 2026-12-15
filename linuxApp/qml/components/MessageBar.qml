import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami

Controls.Pane {
    id: msgBarRoot
    readonly property int selectionStart: visible ? messageInput.selectionStart : 0
    readonly property int selectionEnd: visible ? messageInput.selectionEnd : 0
    property bool editable: true
    property bool showSpeakButton: true
    property bool showPredictions: true
    property string scannedAction: ""
    property bool groupScanned: false
    // Optional per-Screen message bar action list (empty = default full set)
    property var screenActions: []

    function allowsAction(name) {
        if (!screenActions || screenActions.length === 0) return true
        for (let i = 0; i < screenActions.length; ++i) {
            if (String(screenActions[i]).toLowerCase() === name.toLowerCase()) return true
        }
        return false
    }

    function focusComposer() {
        if (editable && !(wingmate.settings && wingmate.settings.scanningEnabled)) {
            messageInput.forceActiveFocus()
        }
    }

    // Focuses the composer; a cursor >= 0 also moves the caret there.
    function focusComposerAt(cursor) {
        if (cursor >= 0) messageInput.cursorPosition = Math.min(cursor, messageInput.length)
        focusComposer()
    }

    function blurComposer() {
        if (messageInput.activeFocus) {
            messageInput.focus = false
        }
    }

    function triggerScannedAction(act) {
        if (act === "speak") {
            if (isBusySpeaking) wingmate.stopSpeech()
            else wingmate.speakActiveMessage()
        } else if (act === "back") {
            if (activeText.length > 0) wingmate.removeLastPart(false)
        } else if (act === "clear") {
            if (activeText.length === 0 && wingmate.canUndoClear) wingmate.undoClearMessage()
            else if (activeText.length > 0) wingmate.clearMessage()
        } else if (act === "hold") {
            if (activeText.length > 0 || heldText.length > 0) wingmate.holdOrSwapMessage()
        } else if (act === "pause") {
            if (isPlayingOrPaused) {
                if (playbackState === "Paused") wingmate.resumeSpeech()
                else wingmate.pauseSpeech()
            }
        } else if (act.indexOf("pred:") === 0) {
            const idx = parseInt(act.slice(5), 10)
            if (wordPredictions && wordPredictions[idx]) {
                wingmate.applyPrediction(wordPredictions[idx])
            }
        }
    }

    function focusAndAppend(ch) {
        if (!editable) return
        messageInput.forceActiveFocus()
        const pos = messageInput.text.length
        messageInput.insert(pos, ch)
    }

    Kirigami.Theme.colorSet: Kirigami.Theme.View
    Kirigami.Theme.inherit: false
    padding: 0

    readonly property string activeText: wingmate.session.activeText || ""
    readonly property string heldText: wingmate.session.heldText || ""
    readonly property string playbackState: wingmate.session.playback || "Idle"
    readonly property bool isBusySpeaking: playbackState !== "Idle"
    readonly property bool isPlayingOrPaused: playbackState === "Playing" || playbackState === "Paused"
    readonly property string noticeType: (wingmate.session && wingmate.session.notice) ? wingmate.session.notice : ""
    readonly property var messageParts: (wingmate.session.activeMessage && wingmate.session.activeMessage.parts) ? wingmate.session.activeMessage.parts : []
    readonly property var wordPredictions: (wingmate.predictions && wingmate.predictions.words) ? wingmate.predictions.words : []
    readonly property real fontScale: (wingmate.settings && wingmate.settings.fontSizeScale) ? wingmate.settings.fontSizeScale : 1.0
    readonly property real btnScale: (wingmate.settings && wingmate.settings.buttonScale) ? wingmate.settings.buttonScale : 1.0
    readonly property bool dwellActive: !!(wingmate.settings && wingmate.settings.dwellToSelectMillis > 0)
    readonly property int actionHeight: Math.round(Kirigami.Units.gridUnit * 2.8 * btnScale)
    readonly property int maxComposerHeight: Math.round(Kirigami.Units.gridUnit * 6.5 * Math.min(1.5, fontScale))

    onNoticeTypeChanged: {
        if (noticeType.length > 0 && noticeLabel.text.length > 0) {
            msgBarRoot.Accessible.announce(noticeLabel.text, Accessible.Assertive)
        }
    }

    onHeldTextChanged: {
        if (heldText.length > 0) {
            msgBarRoot.Accessible.announce(i18n("Held message: \"%1\"", heldText), Accessible.Polite)
        }
    }

    background: Rectangle {
        color: Kirigami.Theme.backgroundColor
        border.color: msgBarRoot.groupScanned ? Kirigami.Theme.highlightColor : "transparent"
        border.width: msgBarRoot.groupScanned ? 4 : 0
    }

    contentItem: ColumnLayout {
        spacing: 0

        // Dwell-accessible & Orca-announced Session notice banner
        Rectangle {
            Layout.fillWidth: true
            visible: msgBarRoot.noticeType.length > 0
            implicitHeight: noticeRow.implicitHeight + Kirigami.Units.smallSpacing * 2
            Accessible.role: Accessible.AlertMessage
            Accessible.name: noticeLabel.text
            color: Kirigami.ColorUtils.tintWithAlpha(
                       Kirigami.Theme.backgroundColor,
                       msgBarRoot.noticeType === "SpeechFallback" ? Kirigami.Theme.neutralTextColor : Kirigami.Theme.negativeTextColor,
                       0.16
                   )

            RowLayout {
                id: noticeRow
                anchors.fill: parent
                anchors.margins: Kirigami.Units.smallSpacing
                anchors.leftMargin: Kirigami.Units.largeSpacing
                anchors.rightMargin: Kirigami.Units.largeSpacing
                spacing: Kirigami.Units.smallSpacing

                Kirigami.Icon {
                    source: msgBarRoot.noticeType === "SpeechFallback" ? "dialog-warning" : "dialog-error"
                    Layout.preferredWidth: Kirigami.Units.iconSizes.smallMedium
                    Layout.preferredHeight: Kirigami.Units.iconSizes.smallMedium
                }

                Controls.Label {
                    id: noticeLabel
                    Layout.fillWidth: true
                    wrapMode: Text.WordWrap
                    text: {
                        if (msgBarRoot.noticeType === "SpeechFallback") {
                            return i18n("Cloud voice unavailable — spoke using the Linux system voice instead.")
                        }
                        if (msgBarRoot.noticeType === "PlaybackFailed") {
                            return i18n("Speech playback failed. Your message was kept.")
                        }
                        if (msgBarRoot.noticeType === "StorageFailed") {
                            return i18n("Your message could not be saved locally.")
                        }
                        return i18n("A communication error occurred.")
                    }
                }

                Controls.Button {
                    id: retryNoticeBtn
                    visible: msgBarRoot.noticeType === "StorageFailed"
                    text: i18n("Retry")
                    icon.name: "view-refresh-symbolic"
                    onClicked: wingmate.retryStorage()
                    DwellArea { target: retryNoticeBtn }
                }

                Controls.Button {
                    id: dismissNoticeBtn
                    text: i18n("Dismiss")
                    icon.name: "dialog-close"
                    onClicked: wingmate.dismissNotice()
                    DwellArea { target: dismissNoticeBtn }
                }
            }
        }

        // Dwell-accessible & Orca-announced Held message banner
        Rectangle {
            Layout.fillWidth: true
            visible: msgBarRoot.heldText.length > 0
            implicitHeight: heldRow.implicitHeight + Kirigami.Units.smallSpacing * 2
            Accessible.role: Accessible.AlertMessage
            Accessible.name: heldBannerLabel.text
            color: Kirigami.ColorUtils.tintWithAlpha(Kirigami.Theme.backgroundColor, Kirigami.Theme.highlightColor, 0.14)

            RowLayout {
                id: heldRow
                anchors.fill: parent
                anchors.margins: Kirigami.Units.smallSpacing
                anchors.leftMargin: Kirigami.Units.largeSpacing
                anchors.rightMargin: Kirigami.Units.largeSpacing
                spacing: Kirigami.Units.smallSpacing

                Kirigami.Icon {
                    source: "pin-symbolic"
                    Layout.preferredWidth: Kirigami.Units.iconSizes.smallMedium
                    Layout.preferredHeight: Kirigami.Units.iconSizes.smallMedium
                }

                Controls.Label {
                    id: heldBannerLabel
                    Layout.fillWidth: true
                    wrapMode: Text.WordWrap
                    text: i18n("Held message: \"%1\"", msgBarRoot.heldText)
                }

                Controls.Button {
                    id: heldSwapBannerBtn
                    text: i18n("Swap")
                    icon.name: "exchange-positions"
                    onClicked: wingmate.holdOrSwapMessage()
                    DwellArea { target: heldSwapBannerBtn }
                }
            }
        }

        // Primary Composer + Parts + Predictions
        ColumnLayout {
            Layout.fillWidth: true
            Layout.margins: Kirigami.Units.largeSpacing
            spacing: Kirigami.Units.smallSpacing

            RowLayout {
                Layout.fillWidth: true
                spacing: Kirigami.Units.smallSpacing

                // Wrapping multi-line composer (scales with fontSizeScale, Enter speaks, Shift+Enter newline)
                Controls.ScrollView {
                    Layout.fillWidth: true
                    Layout.minimumHeight: msgBarRoot.actionHeight
                    Layout.preferredHeight: Math.min(msgBarRoot.maxComposerHeight, Math.max(msgBarRoot.actionHeight, messageInput.implicitHeight + 4))
                    clip: true

                    Controls.TextArea {
                        id: messageInput
                        objectName: "messageComposer"
                        property string lastSentText: ""
                        placeholderText: i18n("Type a message, or select phrases and buttons…")
                        wrapMode: TextEdit.Wrap
                        persistentSelection: true
                        font.pointSize: Kirigami.Theme.defaultFont.pointSize * 1.25 * msgBarRoot.fontScale
                        readOnly: !msgBarRoot.editable
                        Accessible.name: i18n("Message composer")

                        onTextChanged: {
                            if (activeFocus && text !== lastSentText) {
                                lastSentText = text
                                wingmate.editMessageText(text)
                            }
                        }

                        Keys.onPressed: function(event) {
                            if ((event.key === Qt.Key_Return || event.key === Qt.Key_Enter) && !(event.modifiers & Qt.ShiftModifier)) {
                                event.accepted = true
                                wingmate.speakActiveMessage()
                            }
                        }

                        // onSessionChanged owns the text; a binding would echo it back while focused.
                        Component.onCompleted: {
                            lastSentText = msgBarRoot.activeText
                            text = lastSentText
                            cursorPosition = length
                        }

                        Connections {
                            target: wingmate
                            function onSessionChanged() {
                                const latest = wingmate.session.activeText || ""
                                // Avoid clobbering active typing / IME composition when echo matches lastSentText
                                if (messageInput.activeFocus && latest === messageInput.lastSentText) {
                                    return
                                }
                                if (messageInput.text !== latest) {
                                    messageInput.lastSentText = latest
                                    messageInput.text = latest
                                    messageInput.cursorPosition = latest.length
                                }
                            }
                        }
                    }
                }

                // Secondary language tagger (TabFocus so clicking preserves TextArea selection!)
                Controls.ToolButton {
                    id: secLangBtn
                    focusPolicy: Qt.TabFocus
                    visible: !!(wingmate.settings && wingmate.settings.secondaryLanguage && wingmate.settings.secondaryLanguage.length > 0)
                    Layout.preferredHeight: msgBarRoot.actionHeight
                    Layout.alignment: Qt.AlignTop
                    text: (wingmate.settings && wingmate.settings.secondaryLanguage) ? wingmate.settings.secondaryLanguage : ""
                    icon.name: "languages-symbolic"
                    enabled: msgBarRoot.activeText.length > 0
                    onClicked: {
                        const s = messageInput.selectionStart
                        const e = messageInput.selectionEnd
                        if (e > s) wingmate.toggleSecondaryLanguage(s, e)
                        else if (messageInput.text.length > 0) wingmate.toggleSecondaryLanguage(0, messageInput.text.length)
                    }
                    Controls.ToolTip.visible: hovered && !msgBarRoot.dwellActive
                    Controls.ToolTip.text: i18n("Mark selected text in secondary language")
                    DwellArea { target: secLangBtn }
                }

                // Accessible full-size Backspace-part button with Dwell
                Controls.Button {
                    id: backPartBtn
                    focusPolicy: Qt.TabFocus
                    visible: msgBarRoot.allowsAction("backspace")
                    Layout.preferredHeight: msgBarRoot.actionHeight
                    Layout.alignment: Qt.AlignTop
                    icon.name: "edit-clear-locationbar-rtl"
                    text: i18n("Back")
                    display: Controls.AbstractButton.IconOnly
                    enabled: msgBarRoot.activeText.length > 0
                    onClicked: wingmate.removeLastPart(false)
                    Accessible.name: i18n("Remove last part")
                    Controls.ToolTip.visible: hovered && !msgBarRoot.dwellActive
                    Controls.ToolTip.text: i18n("Remove last part")
                    Rectangle {
                        anchors.fill: parent; anchors.margins: -3; radius: Kirigami.Units.cornerRadius + 2
                        color: "transparent"; border.color: Kirigami.Theme.highlightColor; border.width: 4
                        visible: msgBarRoot.scannedAction === "back"
                    }
                    DwellArea { target: backPartBtn }
                }

                // Accessible full-size Clear / Undo Clear button with Dwell (turns into Undo for 12s after clearing!)
                Controls.Button {
                    id: clearBtn
                    readonly property bool showingUndo: msgBarRoot.activeText.length === 0 && wingmate.canUndoClear
                    focusPolicy: Qt.TabFocus
                    visible: msgBarRoot.allowsAction("clear")
                    Layout.preferredHeight: msgBarRoot.actionHeight
                    Layout.alignment: Qt.AlignTop
                    text: showingUndo ? i18n("Undo") : i18n("Clear")
                    icon.name: showingUndo ? "edit-undo-symbolic" : "edit-clear-symbolic"
                    highlighted: showingUndo
                    enabled: showingUndo || msgBarRoot.activeText.length > 0
                    onClicked: showingUndo ? wingmate.undoClearMessage() : wingmate.clearMessage()
                    Controls.ToolTip.visible: hovered && !msgBarRoot.dwellActive
                    Controls.ToolTip.text: showingUndo ? i18n("Restore cleared message") : i18n("Clear message (Ctrl+L)")
                    Rectangle {
                        anchors.fill: parent; anchors.margins: -3; radius: Kirigami.Units.cornerRadius + 2
                        color: "transparent"; border.color: Kirigami.Theme.highlightColor; border.width: 4
                        visible: msgBarRoot.scannedAction === "clear"
                    }
                    DwellArea { target: clearBtn; targetKey: "messageBar.clearUndo" }
                }

                // Hold / Swap button with Dwell (always reachable by dwell & switch scanning)
                Controls.Button {
                    id: holdBtn
                    readonly property bool hasHeld: msgBarRoot.heldText.length > 0
                    focusPolicy: Qt.TabFocus
                    visible: msgBarRoot.allowsAction("hold")
                    Layout.preferredHeight: msgBarRoot.actionHeight
                    Layout.alignment: Qt.AlignTop
                    text: hasHeld ? i18n("Swap") : i18n("Hold")
                    icon.name: hasHeld ? "exchange-positions" : "pin-symbolic"
                    enabled: hasHeld || msgBarRoot.activeText.length > 0
                    onClicked: wingmate.holdOrSwapMessage()
                    Controls.ToolTip.visible: hovered && !msgBarRoot.dwellActive
                    Controls.ToolTip.text: hasHeld ? i18n("Swap with held message (Ctrl+H)") : i18n("Set aside message for later (Ctrl+H)")
                    Rectangle {
                        anchors.fill: parent; anchors.margins: -3; radius: Kirigami.Units.cornerRadius + 2
                        color: "transparent"; border.color: Kirigami.Theme.highlightColor; border.width: 4
                        visible: msgBarRoot.scannedAction === "hold"
                    }
                    DwellArea { target: holdBtn; targetKey: "messageBar.holdSwap" }
                }

                // Reserved Pause/Resume slot (TabFocus; uses native disabled style without double-dimming)
                Controls.ToolButton {
                    id: pauseBtn
                    focusPolicy: Qt.TabFocus
                    Layout.preferredHeight: msgBarRoot.actionHeight
                    Layout.preferredWidth: msgBarRoot.actionHeight
                    Layout.alignment: Qt.AlignTop
                    enabled: msgBarRoot.isPlayingOrPaused
                    icon.name: msgBarRoot.playbackState === "Paused" ? "media-playback-start-symbolic" : "media-playback-pause-symbolic"
                    text: msgBarRoot.playbackState === "Paused" ? i18n("Resume") : i18n("Pause")
                    display: Controls.AbstractButton.IconOnly
                    onClicked: msgBarRoot.playbackState === "Paused" ? wingmate.resumeSpeech() : wingmate.pauseSpeech()
                    Controls.ToolTip.visible: hovered && !msgBarRoot.dwellActive
                    Controls.ToolTip.text: text
                    Rectangle {
                        anchors.fill: parent; anchors.margins: -3; radius: Kirigami.Units.cornerRadius + 2
                        color: "transparent"; border.color: Kirigami.Theme.highlightColor; border.width: 4
                        visible: msgBarRoot.scannedAction === "pause"
                    }
                    DwellArea { target: pauseBtn }
                }

                // Fixed-slot primary CTA with Dwell: Speak / Preparing / Stop
                Controls.Button {
                    id: speakBtn
                    focusPolicy: Qt.TabFocus
                    visible: msgBarRoot.showSpeakButton
                    Layout.preferredHeight: msgBarRoot.actionHeight
                    Layout.minimumWidth: Kirigami.Units.gridUnit * 7.2
                    Layout.alignment: Qt.AlignTop
                    text: msgBarRoot.playbackState === "Preparing"
                          ? i18n("Cancel…")
                          : msgBarRoot.isBusySpeaking ? i18n("Stop") : i18n("Speak")
                    icon.name: msgBarRoot.isBusySpeaking ? "media-playback-stop-symbolic" : "audio-speakers-symbolic"
                    highlighted: true
                    enabled: msgBarRoot.isBusySpeaking || msgBarRoot.activeText.length > 0
                    onClicked: msgBarRoot.isBusySpeaking ? wingmate.stopSpeech() : wingmate.speakActiveMessage()
                    Controls.ToolTip.visible: hovered && !msgBarRoot.dwellActive
                    Controls.ToolTip.text: {
                        if (msgBarRoot.playbackState === "Preparing") return i18n("Cancel speech preparation")
                        if (msgBarRoot.isBusySpeaking) return i18n("Stop speech")
                        const vName = (wingmate.selectedVoice && (wingmate.selectedVoice.displayName || wingmate.selectedVoice.name))
                                      ? (wingmate.selectedVoice.displayName || wingmate.selectedVoice.name)
                                      : i18n("System voice")
                        return i18n("Speak aloud using %1 (Ctrl+Enter)", vName)
                    }
                    Rectangle {
                        anchors.fill: parent
                        anchors.margins: -3
                        radius: Kirigami.Units.cornerRadius + 2
                        color: "transparent"
                        border.color: Kirigami.Theme.highlightColor
                        border.width: 4
                        visible: msgBarRoot.scannedAction === "speak"
                    }
                    DwellArea { target: speakBtn; targetKey: "messageBar.speakStop" }
                }
            }

            // Structured message parts (honors fontSizeScale + Dwell)
            Flow {
                Layout.fillWidth: true
                visible: msgBarRoot.messageParts.length > 1
                spacing: Kirigami.Units.smallSpacing
                Repeater {
                    model: msgBarRoot.messageParts
                    delegate: Kirigami.Chip {
                        id: partChip
                        text: modelData.displayText || ""
                        font.pointSize: Kirigami.Theme.defaultFont.pointSize * msgBarRoot.fontScale
                        closable: false
                        checkable: false
                        interactive: true
                        implicitHeight: Math.round(Kirigami.Units.gridUnit * 2.0 * Math.max(1.0, msgBarRoot.fontScale * 0.85))
                        onClicked: wingmate.speakMessagePart(index)
                        Controls.ToolTip.visible: hovered && !msgBarRoot.dwellActive
                        Controls.ToolTip.text: i18n("Replay this part")
                        DwellArea { target: partChip }
                    }
                }
            }

            // Word predictions (honors fontSizeScale + full actionHeight + Dwell)
            Flow {
                Layout.fillWidth: true
                visible: msgBarRoot.showPredictions && msgBarRoot.wordPredictions.length > 0
                spacing: Kirigami.Units.smallSpacing
                Repeater {
                    model: msgBarRoot.wordPredictions
                    delegate: Controls.Button {
                        id: predBtn
                        required property int index
                        required property string modelData
                        focusPolicy: Qt.TabFocus
                        text: modelData
                        font.pointSize: Kirigami.Theme.defaultFont.pointSize * msgBarRoot.fontScale
                        implicitHeight: Math.max(msgBarRoot.actionHeight, Math.round(Kirigami.Units.gridUnit * 2.4 * msgBarRoot.fontScale))
                        onClicked: wingmate.applyPrediction(modelData)
                        Rectangle {
                            anchors.fill: parent; anchors.margins: -3; radius: Kirigami.Units.cornerRadius + 2
                            color: "transparent"; border.color: Kirigami.Theme.highlightColor; border.width: 4
                            visible: msgBarRoot.scannedAction === ("pred:" + predBtn.index)
                        }
                        DwellArea { target: predBtn }
                    }
                }
            }
        }

        Kirigami.Separator {
            Layout.fillWidth: true
        }
    }
}
