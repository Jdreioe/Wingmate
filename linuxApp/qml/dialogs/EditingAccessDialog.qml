import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../components"

FormCard.FormCardDialog {
    id: eaDlg
    title: i18n("Editing Access Protection")
    standardButtons: Controls.Dialog.NoButton

    property var pendingUnlockCallback: null
    property string errorText: ""
    property double nowMs: Date.now()
    property string keypadTarget: "pin" // "pin" | "confirm" | "remove"
    property bool keypadVisible: !!(wingmate.settings && wingmate.settings.dwellToSelectMillis > 0)

    function appendKeypadDigit(d) {
        const target = keypadTarget === "confirm" ? confirmPinField
                     : keypadTarget === "remove" ? removePinField
                     : pinField
        if (target.text.length < 8) target.text += d
    }

    function backspaceKeypadDigit() {
        const target = keypadTarget === "confirm" ? confirmPinField
                     : keypadTarget === "remove" ? removePinField
                     : pinField
        if (target.text.length > 0) target.text = target.text.slice(0, -1)
    }

    function clearKeypadDigits() {
        const target = keypadTarget === "confirm" ? confirmPinField
                     : keypadTarget === "remove" ? removePinField
                     : pinField
        target.text = ""
    }

    readonly property bool isEnabled: !!(wingmate.editingAccess && wingmate.editingAccess.enabled)
    readonly property bool isUnlocked: !!(wingmate.editingAccess && wingmate.editingAccess.unlocked)
    readonly property bool settingNewPin: !isEnabled || isUnlocked
    readonly property int retrySecondsRemaining: {
        const until = (wingmate.editingAccess && wingmate.editingAccess.retryNotBeforeMillis) ? wingmate.editingAccess.retryNotBeforeMillis : 0
        const diff = until - nowMs
        return diff > 0 ? Math.ceil(diff / 1000) : 0
    }

    function openWithCallback(cb) {
        pendingUnlockCallback = cb || null
        open()
    }

    Timer {
        interval: 1000
        repeat: true
        running: eaDlg.opened && eaDlg.retrySecondsRemaining > 0
        onTriggered: eaDlg.nowMs = Date.now()
    }

    onOpened: {
        nowMs = Date.now()
        errorText = ""
        keypadTarget = "pin"
        keypadVisible = !!(wingmate.settings && wingmate.settings.dwellToSelectMillis > 0)
        pinField.text = ""
        confirmPinField.text = ""
        removePinField.text = ""
        pinField.forceActiveFocus()
    }

    onClosed: {
        pendingUnlockCallback = null
    }

    Connections {
        target: wingmate
        function onEditingUnlockResult(ok, message) {
            if (!eaDlg.opened) return
            eaDlg.nowMs = Date.now()
            if (ok) {
                eaDlg.errorText = ""
                const cb = eaDlg.pendingUnlockCallback
                eaDlg.pendingUnlockCallback = null
                eaDlg.close()
                if (cb) Qt.callLater(cb)
            } else {
                eaDlg.errorText = message || i18n("Incorrect PIN. Please try again.")
                pinField.text = ""
                pinField.forceActiveFocus()
            }
        }
    }

    FormCard.FormTextDelegate {
        text: eaDlg.isEnabled
              ? (eaDlg.isUnlocked ? i18n("PIN enabled — editing unlocked") : i18n("PIN enabled — editing locked"))
              : i18n("Editing PIN not set")
        description: i18n("Optional 4–8 digit device PIN to protect phrases and Screens against accidental edits. Communication is never blocked.")
    }

    FormCard.FormDelegateSeparator { visible: eaDlg.errorText.length > 0 || eaDlg.retrySecondsRemaining > 0 }

    FormCard.AbstractFormDelegate {
        visible: eaDlg.errorText.length > 0 || eaDlg.retrySecondsRemaining > 0
        background: null
        contentItem: Kirigami.InlineMessage {
            visible: true
            type: Kirigami.MessageType.Error
            text: eaDlg.retrySecondsRemaining > 0
                  ? i18np("Too many incorrect attempts. Try again in 1 second.", "Too many incorrect attempts. Try again in %1 seconds.", eaDlg.retrySecondsRemaining)
                  : eaDlg.errorText
        }
    }

    FormCard.FormDelegateSeparator {}

    FormCard.AbstractFormDelegate {
        background: null
        contentItem: ColumnLayout {
            spacing: Kirigami.Units.smallSpacing
            Controls.Label {
                id: pinFieldLabel
                text: eaDlg.settingNewPin
                      ? (eaDlg.isEnabled ? i18n("New PIN (4–8 digits)") : i18n("Enter 4–8 digit PIN"))
                      : i18n("Enter PIN to unlock editing")
            }
            Kirigami.PasswordField {
                id: pinField
                Layout.fillWidth: true
                placeholderText: i18n("4–8 digits")
                inputMethodHints: Qt.ImhDigitsOnly
                validator: RegularExpressionValidator { regularExpression: /\d{0,8}/ }
                Accessible.name: pinFieldLabel.text
                onActiveFocusChanged: if (activeFocus) eaDlg.keypadTarget = "pin"
                onAccepted: {
                    if (!eaDlg.settingNewPin) {
                        if (text.length >= 4 && eaDlg.retrySecondsRemaining === 0) {
                            wingmate.unlockEditing(text)
                        }
                    } else if (text.length >= 4) {
                        confirmPinField.forceActiveFocus()
                    }
                }
            }
        }
    }

    FormCard.FormDelegateSeparator { visible: eaDlg.settingNewPin }

    FormCard.AbstractFormDelegate {
        visible: eaDlg.settingNewPin
        background: null
        contentItem: ColumnLayout {
            spacing: Kirigami.Units.smallSpacing
            Controls.Label {
                id: confirmPinLabel
                text: i18n("Confirm PIN")
            }
            Kirigami.PasswordField {
                id: confirmPinField
                Layout.fillWidth: true
                placeholderText: i18n("Re-enter PIN to confirm")
                inputMethodHints: Qt.ImhDigitsOnly
                validator: RegularExpressionValidator { regularExpression: /\d{0,8}/ }
                Accessible.name: confirmPinLabel.text
                onActiveFocusChanged: if (activeFocus) eaDlg.keypadTarget = "confirm"
                onAccepted: {
                    if (pinField.text.length >= 4 && pinField.text === confirmPinField.text) {
                        wingmate.setEditingPin(pinField.text)
                        pinField.text = ""
                        confirmPinField.text = ""
                    } else if (confirmPinField.text.length > 0) {
                        eaDlg.errorText = i18n("PIN entries do not match.")
                    }
                }
            }
        }
    }

    FormCard.FormDelegateSeparator {}

    // Dwell-accessible on-screen digit keypad so dwell-only Communicators can unlock/manage PIN hands-free
    FormCard.AbstractFormDelegate {
        background: null
        contentItem: ColumnLayout {
            spacing: Kirigami.Units.smallSpacing
            RowLayout {
                Layout.fillWidth: true
                Controls.Button {
                    id: toggleKeypadBtn
                    text: eaDlg.keypadVisible ? i18n("Hide On-Screen Keypad") : i18n("Show On-Screen Keypad")
                    icon.name: "input-keyboard-symbolic"
                    flat: true
                    onClicked: eaDlg.keypadVisible = !eaDlg.keypadVisible
                    DwellArea { target: toggleKeypadBtn }
                }
                Item { Layout.fillWidth: true }
                Controls.Button {
                    id: nextFieldBtn
                    visible: eaDlg.keypadVisible && eaDlg.settingNewPin
                    text: eaDlg.keypadTarget === "confirm" ? i18n("Editing: Confirm PIN") : i18n("Switch to Confirm PIN")
                    flat: true
                    onClicked: eaDlg.keypadTarget = (eaDlg.keypadTarget === "confirm" ? "pin" : "confirm")
                    DwellArea { target: nextFieldBtn }
                }
            }
            GridLayout {
                visible: eaDlg.keypadVisible
                Layout.fillWidth: true
                columns: 3
                columnSpacing: Kirigami.Units.smallSpacing
                rowSpacing: Kirigami.Units.smallSpacing
                Repeater {
                    model: ["1", "2", "3", "4", "5", "6", "7", "8", "9", "C", "0", "⌫"]
                    delegate: Controls.Button {
                        id: kpBtn
                        required property string modelData
                        Layout.fillWidth: true
                        Layout.preferredHeight: Math.round(Kirigami.Units.gridUnit * 2.4)
                        text: modelData
                        Accessible.name: modelData === "C" ? i18n("Clear PIN")
                                       : modelData === "⌫" ? i18n("Backspace")
                                       : modelData
                        onClicked: {
                            if (modelData === "C") eaDlg.clearKeypadDigits()
                            else if (modelData === "⌫") eaDlg.backspaceKeypadDigit()
                            else eaDlg.appendKeypadDigit(modelData)
                        }
                        DwellArea { target: kpBtn }
                    }
                }
            }
        }
    }

    FormCard.FormDelegateSeparator {}

    FormCard.FormButtonDelegate {
        id: savePinDelegate
        visible: eaDlg.settingNewPin
        text: eaDlg.isEnabled ? i18n("Save New PIN") : i18n("Enable PIN")
        icon.name: "object-locked-symbolic"
        enabled: pinField.text.length >= 4 && confirmPinField.text.length >= 4
        onClicked: {
            if (pinField.text !== confirmPinField.text) {
                eaDlg.errorText = i18n("PIN entries do not match.")
                return
            }
            eaDlg.errorText = ""
            wingmate.setEditingPin(pinField.text)
            pinField.text = ""
            confirmPinField.text = ""
        }
        DwellArea { target: savePinDelegate }
    }

    FormCard.FormButtonDelegate {
        id: unlockDelegate
        visible: eaDlg.isEnabled && !eaDlg.isUnlocked
        text: i18n("Unlock Editing")
        icon.name: "object-unlocked-symbolic"
        enabled: pinField.text.length >= 4 && eaDlg.retrySecondsRemaining === 0
        onClicked: wingmate.unlockEditing(pinField.text)
        DwellArea { target: unlockDelegate }
    }

    FormCard.FormDelegateSeparator { visible: eaDlg.isEnabled && eaDlg.isUnlocked }

    FormCard.FormButtonDelegate {
        id: lockNowDelegate
        visible: eaDlg.isEnabled && eaDlg.isUnlocked
        text: i18n("Lock Editing Now")
        icon.name: "object-locked-symbolic"
        onClicked: {
            wingmate.lockEditing()
            eaDlg.close()
        }
        DwellArea { target: lockNowDelegate }
    }

    FormCard.FormDelegateSeparator { visible: eaDlg.isEnabled && eaDlg.isUnlocked }

    FormCard.AbstractFormDelegate {
        visible: eaDlg.isEnabled && eaDlg.isUnlocked
        background: null
        contentItem: ColumnLayout {
            spacing: Kirigami.Units.smallSpacing
            Controls.Label {
                id: removePinLabel
                text: i18n("Current PIN to remove protection")
            }
            Kirigami.PasswordField {
                id: removePinField
                Layout.fillWidth: true
                placeholderText: i18n("Enter current 4–8 digit PIN")
                inputMethodHints: Qt.ImhDigitsOnly
                validator: RegularExpressionValidator { regularExpression: /\d{0,8}/ }
                Accessible.name: removePinLabel.text
                onActiveFocusChanged: if (activeFocus) eaDlg.keypadTarget = "remove"
                onAccepted: {
                    if (text.length >= 4) {
                        wingmate.clearEditingPin(text)
                        text = ""
                    }
                }
            }
        }
    }

    FormCard.FormButtonDelegate {
        id: removePinDelegate
        visible: eaDlg.isEnabled && eaDlg.isUnlocked
        text: i18n("Remove PIN")
        icon.name: "edit-delete-symbolic"
        enabled: removePinField.text.length >= 4
        onClicked: {
            wingmate.clearEditingPin(removePinField.text)
            removePinField.text = ""
            pinField.text = ""
            confirmPinField.text = ""
        }
        DwellArea { target: removePinDelegate }
    }

    FormCard.FormDelegateSeparator {}

    FormCard.AbstractFormDelegate {
        background: null
        contentItem: RowLayout {
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: eaCloseBtn
                text: i18n("Close")
                icon.name: "dialog-close"
                onClicked: eaDlg.close()
                DwellArea { target: eaCloseBtn }
            }
        }
    }
}
