#pragma once

#include <QFont>

class QGuiApplication;

// Appearance of the desktop build without Plasma (Windows). Plasma keeps org.kde.desktop and Breeze.
namespace DesktopAppearance {

// Qt's Fluent WinUI 3 controls draw 14 px text. Scaling by the system font keeps the user's
// Windows text size: the default 9 pt UI font becomes 10.5 pt (14 px at 100% scaling).
QFont fluentFont(const QFont& systemFont, bool segoeUiVariableInstalled);

// Call before creating the QML engine. Selects Fluent WinUI 3 unless QT_QUICK_CONTROLS_STYLE is set,
// gives Kirigami the Fluent-sized font, and uses the deployed Breeze icons, dark when Windows is dark.
void apply(QGuiApplication& app);

}
