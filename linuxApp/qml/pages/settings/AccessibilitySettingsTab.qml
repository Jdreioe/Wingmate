import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../../dialogs"

FormCard.FormCardPage {
    id: accessTab
    title: i18n("Accessibility")

    readonly property var s: wingmate.settings || {}

    EditingAccessDialog {
        id: localEditingDialog
        parent: accessTab.Controls.Overlay.overlay
    }

    Timer {
        id: dwellTimer
        interval: 220
        repeat: false
        property int pendingMs: 0
        onTriggered: wingmate.updateSettings({ dwellToSelectMillis: pendingMs })
    }

    Timer {
        id: rearmTimer
        interval: 220
        repeat: false
        property int pendingMs: 120
        onTriggered: wingmate.updateSettings({ dwellRearmDelayMillis: pendingMs })
    }

    Timer {
        id: holdTimer
        interval: 220
        repeat: false
        property int pendingMs: 0
        onTriggered: wingmate.updateSettings({ holdToSelectMillis: pendingMs })
    }

    Timer {
        id: debounceTimer
        interval: 220
        repeat: false
        property int pendingMs: 0
        onTriggered: wingmate.updateSettings({ selectionDebounceMillis: pendingMs })
    }

    Timer {
        id: highlightTimer
        interval: 220
        repeat: false
        property int pendingMs: 0
        onTriggered: wingmate.updateSettings({ selectionHighlightMillis: pendingMs })
    }

    Timer {
        id: scanIntervalTimer
        interval: 220
        repeat: false
        property real pendingSec: 1.2
        onTriggered: wingmate.updateSettings({ scanAutoAdvanceSeconds: pendingSec })
    }

    Component.onDestruction: {
        let pending = {}
        let hasPending = false
        if (dwellTimer.running) { dwellTimer.stop(); pending.dwellToSelectMillis = dwellTimer.pendingMs; hasPending = true }
        if (rearmTimer.running) { rearmTimer.stop(); pending.dwellRearmDelayMillis = rearmTimer.pendingMs; hasPending = true }
        if (holdTimer.running) { holdTimer.stop(); pending.holdToSelectMillis = holdTimer.pendingMs; hasPending = true }
        if (debounceTimer.running) { debounceTimer.stop(); pending.selectionDebounceMillis = debounceTimer.pendingMs; hasPending = true }
        if (highlightTimer.running) { highlightTimer.stop(); pending.selectionHighlightMillis = highlightTimer.pendingMs; hasPending = true }
        if (scanIntervalTimer.running) { scanIntervalTimer.stop(); pending.scanAutoAdvanceSeconds = scanIntervalTimer.pendingSec; hasPending = true }
        if (hasPending) wingmate.updateSettings(pending)
    }

    FormCard.FormHeader { title: i18n("Selection Timing & Feedback") }
    FormCard.FormCard {
        FormCard.FormSliderDelegate {
            label: i18n("Dwell-to-Select")
            description: i18n("Activate phrases and buttons automatically after hovering steadily")
            valueText: Math.round(value) === 0 ? i18n("Off") : i18n("%1 ms", Math.round(value))
            from: 0
            to: 5000
            stepSize: 100
            value: s.dwellToSelectMillis !== undefined ? s.dwellToSelectMillis : 0
            onMoved: {
                dwellTimer.pendingMs = Math.round(value)
                dwellTimer.restart()
            }
        }

        FormCard.FormDelegateSeparator {}

        FormCard.FormSliderDelegate {
            label: i18n("Hold to Select")
            description: i18n("Keep pressing a phrase or button this long before it activates. Releasing early or sliding off cancels")
            valueText: Math.round(value) === 0 ? i18n("Off") : i18n("%1 ms", Math.round(value))
            from: 0
            to: 2000
            stepSize: 100
            value: s.holdToSelectMillis !== undefined ? s.holdToSelectMillis : 0
            onMoved: {
                holdTimer.pendingMs = Math.round(value)
                holdTimer.restart()
            }
        }

        FormCard.FormDelegateSeparator {}

        FormCard.FormSliderDelegate {
            label: i18n("Ignore Repeated Selections")
            description: i18n("Ignore the same phrase or button if it is selected again within this time. Other targets stay immediate")
            valueText: Math.round(value) === 0 ? i18n("Off") : i18n("%1 ms", Math.round(value))
            from: 0
            to: 1000
            stepSize: 50
            value: s.selectionDebounceMillis !== undefined ? s.selectionDebounceMillis : 0
            onMoved: {
                debounceTimer.pendingMs = Math.round(value)
                debounceTimer.restart()
            }
        }

        FormCard.FormDelegateSeparator {
            below: timingCollapsible.itemBelowPrev
        }

        FormCard.FormDelegateCollapsible {
            id: timingCollapsible
            text: i18n("Advanced Timing & Feedback")
            description: i18n("Tremor rearm delay, selection highlight flash, and sound feedback")

            FormCard.FormSliderDelegate {
                label: i18n("Dwell Tremor Filter / Rearm Delay")
                valueText: i18n("%1 ms", Math.round(value))
                from: 0
                to: 500
                stepSize: 20
                value: s.dwellRearmDelayMillis !== undefined ? s.dwellRearmDelayMillis : 120
                onMoved: {
                    rearmTimer.pendingMs = Math.round(value)
                    rearmTimer.restart()
                }
            }
            FormCard.FormDelegateSeparator {}
            FormCard.FormSliderDelegate {
                label: i18n("Selection Highlight Duration")
                valueText: Math.round(value) === 0 ? i18n("Off") : i18n("%1 ms", Math.round(value))
                from: 0
                to: 2000
                stepSize: 100
                value: s.selectionHighlightMillis !== undefined ? s.selectionHighlightMillis : 0
                onMoved: {
                    highlightTimer.pendingMs = Math.round(value)
                    highlightTimer.restart()
                }
            }
            FormCard.FormDelegateSeparator {}
            FormCard.FormSwitchDelegate {
                text: i18n("Selection Sound Feedback")
                description: i18n("Play a subtle audio click when activating a phrase or button")
                checked: !!s.selectionSoundEnabled
                onToggled: wingmate.updateSettings({ selectionSoundEnabled: checked })
            }
        }
    }

    FormCard.FormHeader { title: i18n("Switch Scanning") }
    FormCard.FormCard {
        id: switchScanCard
        readonly property var switchKeys: ["Space", "Return", "F8"]
        readonly property var switchKeyLabels: [i18n("Space"), i18n("Enter / Return"), i18n("F8")]

        FormCard.FormSwitchDelegate {
            text: i18n("Enable Switch Scanning")
            description: i18n("Automatically step through message bar actions, predictions, navigation, phrases, and Screen buttons (press F9 to step manually)")
            checked: !!s.scanningEnabled
            onToggled: wingmate.updateSettings({ scanningEnabled: checked })
        }
        FormCard.FormDelegateSeparator { visible: !!s.scanningEnabled }
        FormCard.FormComboBoxDelegate {
            visible: !!s.scanningEnabled
            text: i18n("Switch Select Key")
            description: i18n("Key or switch input used to activate the highlighted item")
            model: switchScanCard.switchKeyLabels
            currentIndex: Math.max(0, switchScanCard.switchKeys.indexOf(wingmate.normalizedScanSelectKey))
            onActivated: function(idx) {
                wingmate.updateSettings({ selectKeyBinding: switchScanCard.switchKeys[idx] })
            }
        }
        FormCard.FormDelegateSeparator { visible: !!s.scanningEnabled }
        FormCard.FormSliderDelegate {
            visible: !!s.scanningEnabled
            label: i18n("Scan Auto-Advance Interval")
            valueText: i18n("%1 s", value.toFixed(1))
            from: 0.4
            to: 5.0
            stepSize: 0.1
            value: s.scanAutoAdvanceSeconds !== undefined ? s.scanAutoAdvanceSeconds : 1.2
            onMoved: {
                scanIntervalTimer.pendingSec = Math.round(value * 10) / 10
                scanIntervalTimer.restart()
            }
        }
        FormCard.FormDelegateSeparator { visible: !!s.scanningEnabled }
        FormCard.FormSwitchDelegate {
            visible: !!s.scanningEnabled
            text: i18n("Auditory Scanning (Local Speaker Only)")
            description: i18n("Speak each highlighted row or button name privately through your local speakers (never routed to Call Virtual Mic)")
            checked: wingmate.auditoryScanningEnabled
            onToggled: wingmate.setAuditoryScanningEnabled(checked)
        }
    }

    FormCard.FormHeader { title: i18n("Editing Access Protection") }
    FormCard.FormCard {
        FormCard.FormButtonDelegate {
            text: i18n("Editing Access PIN")
            description: (wingmate.editingAccess && wingmate.editingAccess.enabled)
                         ? (wingmate.editingAccess.unlocked ? i18n("PIN enabled — currently unlocked") : i18n("PIN enabled — editing locked"))
                         : i18n("Optional 4–8 digit device PIN to prevent accidental vocabulary changes")
            icon.name: (wingmate.editingAccess && wingmate.editingAccess.enabled && !wingmate.editingAccess.unlocked)
                       ? "object-locked-symbolic"
                       : "object-unlocked-symbolic"
            onClicked: localEditingDialog.open()
        }
    }

    Item { Layout.preferredHeight: Kirigami.Units.largeSpacing }
}
