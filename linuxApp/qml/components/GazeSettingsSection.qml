import QtQuick
import QtQuick.Layouts
import org.kde.kirigamiaddons.formcard as FormCard

// Gaze Control (#129): settings for the separate wingmate-gaze service, which moves the
// pointer with the eyes across the whole desktop and clicks by dwell. Shown only in builds
// that include the service.
ColumnLayout {
    id: section
    objectName: "gaze.section"
    spacing: 0
    Layout.fillWidth: true

    // wingmate.settings, for the double-activation warning.
    property var s: ({})
    readonly property bool wingmateDwellOn: (s.dwellToSelectMillis || 0) > 0
    readonly property var toleranceSteps: ["small", "medium", "large"]
    readonly property var cornerActions: ["none", "rest", "showWingmate"]

    function trackerText() {
        if (!gaze.running) return i18n("Wingmate Gaze is not running. Turn gaze control off and on again to start it.")
        switch (gaze.tracker) {
        case "connecting": return i18n("Connecting to the eye tracker…")
        case "connected": return i18n("Tracking your eyes")
        case "gazeLost": return i18n("Connected, but no eyes detected")
        case "incompatible": return i18n("This tobiifreed version is not supported. Update tobiifreed.")
        case "unavailable": return i18n("tobiifreed is not running. Start it and Wingmate Gaze connects automatically.")
        default: return i18n("Off")
        }
    }

    function inputText() {
        if (!gaze.running) return ""
        switch (gaze.input) {
        case "requesting": return i18n("Waiting for permission to control the pointer. Allow it in the dialog.")
        case "ready": return i18n("Allowed")
        case "refused": return i18n("Declined. Gaze cannot move the pointer or click.")
        case "unavailable": return i18n("Not available on this desktop. Retrying…")
        default: return i18n("Off")
        }
    }

    Timer {
        id: dwellSave
        property int pending: 0
        interval: 300
        onTriggered: gaze.setDwellMillis(pending)
    }
    Timer {
        id: blinkSave
        property int pending: 0
        interval: 300
        onTriggered: gaze.setBlinkToleranceMillis(pending)
    }

    FormCard.FormHeader { title: i18n("Gaze Control") }
    FormCard.FormCard {
        FormCard.FormSwitchDelegate {
            text: i18n("Control the pointer with your eyes")
            description: i18n("Uses a running tobiifreed eye tracker. Gaze moves the pointer across the whole desktop, and looking steadily clicks.")
            checked: gaze.enabled
            onToggled: gaze.setEnabled(checked)
        }

        FormCard.FormTextDelegate {
            visible: gaze.enabled
            text: i18n("Eye tracker")
            description: section.trackerText()
        }
        FormCard.FormTextDelegate {
            visible: gaze.enabled && gaze.running
            text: i18n("Pointer control")
            description: section.inputText()
        }
        FormCard.FormButtonDelegate {
            visible: gaze.enabled && gaze.input === "refused"
            text: i18n("Ask for pointer permission again")
            icon.name: "view-refresh"
            onClicked: gaze.requestInput()
        }
        FormCard.FormButtonDelegate {
            objectName: "gaze.turnOffWingmateDwell"
            visible: gaze.enabled && section.wingmateDwellOn
            text: i18n("Turn off Wingmate's Dwell-to-Select")
            description: i18n("Wingmate's own dwell would select a second time after each gaze click.")
            icon.name: "dialog-warning"
            onClicked: wingmate.updateSettings({ dwellToSelectMillis: 0 })
        }
        FormCard.FormSwitchDelegate {
            visible: gaze.enabled && gaze.running
            text: i18n("Pause gaze clicks")
            description: i18n("The pointer keeps following your eyes, but nothing is clicked. Look at the Rest corner to resume.")
            checked: gaze.resting
            onToggled: gaze.setResting(checked)
        }

        FormCard.FormDelegateSeparator {}

        FormCard.FormSliderDelegate {
            label: i18n("Gaze dwell time")
            description: i18n("Look steadily this long to click")
            valueText: i18n("%1 ms", Math.round(value))
            from: 300
            to: 5000
            stepSize: 100
            value: gaze.dwellMillis
            onMoved: {
                dwellSave.pending = Math.round(value)
                dwellSave.restart()
            }
        }
        FormCard.FormComboBoxDelegate {
            text: i18n("Movement tolerance")
            description: i18n("How far your gaze may wander while dwelling")
            model: [i18nc("@item:inlistbox movement tolerance", "Small"), i18nc("@item:inlistbox movement tolerance", "Medium"),
                    i18nc("@item:inlistbox movement tolerance", "Large")]
            currentIndex: Math.max(0, section.toleranceSteps.indexOf(gaze.tolerance))
            onActivated: function(index) { gaze.setTolerance(section.toleranceSteps[index]) }
        }
        FormCard.FormSliderDelegate {
            label: i18n("Blink tolerance")
            description: i18n("A blink shorter than this keeps your dwell")
            valueText: Math.round(value) === 0 ? i18n("Off") : i18n("%1 ms", Math.round(value))
            from: 0
            to: 1000
            stepSize: 50
            value: gaze.blinkToleranceMillis
            onMoved: {
                blinkSave.pending = Math.round(value)
                blinkSave.restart()
            }
        }
        FormCard.FormSwitchDelegate {
            text: i18n("Show where you are looking")
            description: i18n("A small dot follows your gaze and hides while you look steadily")
            checked: gaze.indicator
            onToggled: gaze.setIndicator(checked)
        }

        FormCard.FormDelegateSeparator {}

        Repeater {
            model: [i18n("Top-left corner"), i18n("Top-right corner"), i18n("Bottom-left corner"), i18n("Bottom-right corner")]
            delegate: FormCard.FormComboBoxDelegate {
                required property int index
                required property string modelData
                text: modelData
                description: index === 0 ? i18n("Look into a screen corner to run its action. Only Rest works while gaze clicks are paused.") : ""
                model: [i18nc("@item:inlistbox hot corner action", "Nothing"), i18nc("@item:inlistbox hot corner action", "Pause or resume gaze clicks"),
                        i18nc("@item:inlistbox hot corner action", "Show Wingmate")]
                currentIndex: Math.max(0, section.cornerActions.indexOf(gaze.corners[index]))
                onActivated: function(choice) { gaze.setCorner(index, section.cornerActions[choice]) }
            }
        }
    }
}
