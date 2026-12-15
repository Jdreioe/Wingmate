import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

FormCard.AbstractFormDelegate {
    id: editor
    background: null
    property string savedPath: ""
    property bool separateSave: false
    property bool saving: false
    property string errorMessage: ""
    // null keeps the saved recording, an empty string explicitly removes it.
    property var take: null
    readonly property var recorder: wingmate.createRecorder(editor)
    readonly property bool capturing: recorder.capturing
    readonly property bool hasRecording: take === null ? savedPath.length > 0 : take.length > 0
    signal saveRequested(string recording)

    enabled: !wingmate.editingAccess.enabled || wingmate.editingAccess.unlocked
    onEnabledChanged: if (!enabled) reset()
    onVisibleChanged: if (!visible && separateSave) reset()
    readonly property bool windowVisible: !!Window.window && Window.window.visible
    onWindowVisibleChanged: if (!windowVisible && recorder) recorder.cancel()

    function reset() {
        if (recorder) recorder.cancel()
        take = null
        saving = false
        errorMessage = ""
    }

    Connections {
        target: editor.recorder
        function onReady(data) { editor.take = data }
        function onFailed(message) { editor.errorMessage = message }
    }

    contentItem: ColumnLayout {
        Controls.Label {
            Layout.fillWidth: true
            wrapMode: Text.Wrap
            text: editor.capturing ? i18n("Microphone on — recording (up to 60 seconds)")
                : editor.errorMessage || (editor.take !== null
                    ? (editor.hasRecording ? i18n("New recording — unsaved") : i18n("Recording will be removed on save"))
                    : (editor.hasRecording ? i18n("Personal recording") : i18n("No recording")))
            font.bold: editor.capturing
        }
        Flow {
            Layout.fillWidth: true
            spacing: Kirigami.Units.smallSpacing
            enabled: !editor.saving
            Controls.Button {
                id: record
                text: editor.capturing ? i18n("Stop") : editor.hasRecording ? i18n("Replace") : i18n("Record")
                icon.name: editor.capturing ? "media-playback-stop" : "media-record"
                onClicked: {
                    editor.errorMessage = ""
                    if (editor.capturing) editor.recorder.stop()
                    else editor.recorder.start()
                }
                DwellArea { target: record }
            }
            Controls.Button {
                id: preview
                visible: editor.hasRecording && !editor.capturing
                text: editor.recorder.previewing ? i18n("Stop preview") : i18n("Preview")
                onClicked: {
                    editor.errorMessage = ""
                    if (editor.recorder.previewing) editor.recorder.cancel()
                    else editor.recorder.preview(editor.take || "", editor.savedPath)
                }
                DwellArea { target: preview }
            }
            Controls.Button {
                id: remove
                visible: editor.hasRecording && !editor.capturing
                text: i18n("Remove")
                Accessible.name: i18n("Remove recording")
                onClicked: {
                    editor.reset()
                    if (editor.savedPath) editor.take = ""
                }
                DwellArea { target: remove }
            }
            Controls.Button {
                id: save
                visible: editor.separateSave && editor.take !== null && !editor.capturing
                text: i18n("Save recording")
                onClicked: {
                    editor.recorder.cancel()
                    editor.saving = true
                    editor.saveRequested(editor.take)
                }
                DwellArea { target: save }
            }
            Controls.Button {
                id: discard
                visible: editor.capturing || editor.take !== null
                text: i18n("Cancel recording")
                onClicked: editor.reset()
                DwellArea { target: discard }
            }
        }
    }
}
