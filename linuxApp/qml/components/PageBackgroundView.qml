import QtQuick
import org.kde.kirigami as Kirigami

// Draws a Page background: its color, then its photo with Fill (cover, may crop) or Fit (whole photo).
// A photo that fails to load leaves only the color, so the Page stays usable.
Rectangle {
    id: view

    // { color, imageUrl, fit } as sent by the core.
    property var background: ({})

    readonly property bool hasColor: !!background.color
    readonly property bool hasImage: !!background.imageUrl
    readonly property bool imageMissing: hasImage && photo.status === Image.Error
    readonly property bool isEmpty: !hasColor && !hasImage

    color: hasColor ? background.color : Kirigami.Theme.backgroundColor
    clip: true
    Accessible.ignored: true

    Image {
        id: photo
        objectName: "pageBackgroundPhoto"
        anchors.fill: parent
        source: view.background.imageUrl || ""
        fillMode: view.background.fit === "Fit" ? Image.PreserveAspectFit : Image.PreserveAspectCrop
        asynchronous: true
        // Read the stored file each time so the editor reports a photo that has gone missing.
        cache: false
        visible: status === Image.Ready
    }
}
