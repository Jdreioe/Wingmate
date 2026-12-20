#include "DesktopAppearance.h"

#include <QCoreApplication>
#include <QFontDatabase>
#include <QGuiApplication>
#include <QIcon>
#include <QQuickStyle>
#include <QStyleHints>

namespace DesktopAppearance {

QFont fluentFont(const QFont& systemFont, bool segoeUiVariableInstalled) {
    constexpr qreal fluentToSystem = 14.0 / 12.0;
    QFont font = systemFont;
    if (segoeUiVariableInstalled) font.setFamilies({QStringLiteral("Segoe UI Variable")});
    if (systemFont.pointSizeF() > 0) {
        font.setPointSizeF(systemFont.pointSizeF() * fluentToSystem);
    } else {
        font.setPixelSize(qRound(systemFont.pixelSize() * fluentToSystem));
    }
    return font;
}

void apply(QGuiApplication& app) {
    if (qEnvironmentVariableIsEmpty("QT_QUICK_CONTROLS_STYLE")) {
        QQuickStyle::setStyle(QStringLiteral("FluentWinUI3"));
    }
    const bool segoeUiVariable = QFontDatabase::families().contains(QStringLiteral("Segoe UI Variable"));
    QGuiApplication::setFont(fluentFont(QGuiApplication::font(), segoeUiVariable));

    // Windows has no icon theme. The package installs Breeze beside the executable or under ../share/icons.
    const QString appDir = QCoreApplication::applicationDirPath();
    QIcon::setThemeSearchPaths(QIcon::themeSearchPaths()
                               << appDir + QStringLiteral("/icons")
                               << appDir + QStringLiteral("/../share/icons"));
    QIcon::setFallbackThemeName(QStringLiteral("breeze"));
    const auto followColorScheme = [] {
        const bool dark = QGuiApplication::styleHints()->colorScheme() == Qt::ColorScheme::Dark;
        QIcon::setThemeName(dark ? QStringLiteral("breeze-dark") : QStringLiteral("breeze"));
    };
    followColorScheme();
    QObject::connect(QGuiApplication::styleHints(), &QStyleHints::colorSchemeChanged, &app, followColorScheme);
}

}
