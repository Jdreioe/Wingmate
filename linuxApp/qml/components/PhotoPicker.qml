import QtQuick
import QtQuick.Dialogs
import org.kde.kirigamiaddons.formcard as FormCard

FormCard.FormButtonDelegate {
    id: picker

    signal picked(string dataUrl)
    property double requestId: 0
    readonly property bool busy: requestId !== 0
    property bool failed: false
    // Longest side of the prepared copy. Button and Phrase symbols stay small; Page backgrounds ask for more.
    property int maxEdge: 512

    text: busy ? i18n("Preparing photo…") : i18n("Choose Photo…")
    description: failed ? i18n("Could not open this photo. Try a PNG, JPEG or WebP under 32 MB and 64 megapixels.") : ""
    icon.name: "insert-image-symbolic"
    enabled: !busy
    onClicked: dialog.open()
    onVisibleChanged: if (!visible) reset()

    function prepare(file) {
        failed = false
        requestId = wingmate.preparePhoto(file, maxEdge)
    }

    function reset() {
        requestId = 0
        failed = false
    }

    DwellArea { target: picker }
    FileDialog {
        id: dialog
        title: i18n("Choose Photo")
        nameFilters: [i18n("Images (*.png *.jpg *.jpeg *.webp *.PNG *.JPG *.JPEG *.WEBP)")]
        onAccepted: picker.prepare(selectedFile)
    }

    Connections {
        target: wingmate
        function onPhotoPrepared(id, dataUrl) {
            if (picker.requestId !== id) return
            picker.requestId = 0
            picker.failed = !dataUrl
            if (dataUrl) picker.picked(dataUrl)
        }
    }
}
