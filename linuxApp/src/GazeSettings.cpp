#include "GazeSettings.h"

#include <QSettings>
#include <QStandardPaths>

#include <algorithm>

namespace {

qreal toleranceMm(const QString& step) {
    if (step == QLatin1String("small")) return 4;
    if (step == QLatin1String("large")) return 12;
    return 7;
}

GazeCornerAction cornerAction(const QString& name) {
    if (name == QLatin1String("rest")) return GazeCornerAction::ToggleRest;
    if (name == QLatin1String("showWingmate")) return GazeCornerAction::ShowWingmate;
    return GazeCornerAction::None;
}

} // namespace

GazeSettings readGazeSettings(const QString& path, QSizeF displaySize, qreal displayWidthMm) {
    QSettings s(path, QSettings::IniFormat);
    GazeSettings out;
    out.enabled = s.value(QStringLiteral("enabled"), false).toBool();
    out.indicator = s.value(QStringLiteral("indicator"), false).toBool();
    out.display = s.value(QStringLiteral("display")).toString();
    GazeConfig& c = out.config;
    c.dwellMillis = std::clamp(s.value(QStringLiteral("dwellMillis"), 1000).toInt(), 300, 5000);
    c.toleranceMm = toleranceMm(s.value(QStringLiteral("tolerance")).toString());
    c.blinkToleranceMillis = std::clamp(s.value(QStringLiteral("blinkToleranceMillis"), 300).toInt(), 0, 1000);
    const QStringList corners{QStringLiteral("topLeft"), QStringLiteral("topRight"), QStringLiteral("bottomLeft"),
                              QStringLiteral("bottomRight")};
    for (int i = 0; i < 4; ++i)
        c.corners[i] = cornerAction(s.value(QStringLiteral("corners/") + corners[i]).toString());
    if (!displaySize.isEmpty()) c.displaySize = displaySize;
    if (displayWidthMm > 0) c.pixelsPerMm = c.displaySize.width() / displayWidthMm;
    return out;
}

QString gazeConfigPath() {
    return QStandardPaths::writableLocation(QStandardPaths::GenericConfigLocation)
        + QStringLiteral("/wingmate/gaze.conf");
}
