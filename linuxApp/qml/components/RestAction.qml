import QtQuick
import org.kde.kirigami as Kirigami

// Toolbar toggle for Rest mode: pauses dwell and Select key input, or resumes it.
Kirigami.Action {
    text: wingmate.accessPaused ? i18n("Resume") : i18n("Rest")
    icon.name: wingmate.accessPaused ? "media-playback-start-symbolic" : "media-playback-pause-symbolic"
    tooltip: wingmate.accessRestKey.length > 0
             ? i18n("Pause or resume dwell and Select key input (%1)", wingmate.accessRestKey)
             : i18n("Pause or resume dwell and Select key input")
    displayHint: Kirigami.DisplayHint.KeepVisible
    onTriggered: wingmate.setAccessPaused(!wingmate.accessPaused)
}
