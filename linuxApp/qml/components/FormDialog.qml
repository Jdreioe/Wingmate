import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

// A FormCardDialog kept inside the window, so long forms scroll instead of running off it.
// Breeze sets these margins on every dialog; Fluent WinUI 3 does not.
FormCard.FormCardDialog {
    margins: Kirigami.Units.gridUnit
}
