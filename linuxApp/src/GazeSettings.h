#pragma once

#include "GazeEngine.h"

#include <QSizeF>
#include <QString>

// Settings Wingmate edits in ~/.config/wingmate/gaze.conf; the service only reads them.
struct GazeSettings {
    bool enabled = false;
    bool indicator = false;
    // Screen name of the tracker's display; empty means the primary screen.
    QString display;
    GazeConfig config;
};

// Reads gaze settings, falling back to safe defaults for missing or unknown values and
// clamping timings to usable ranges. The display size is in logical pixels; a width of 0 mm
// keeps the default density.
GazeSettings readGazeSettings(const QString& path, QSizeF displaySize, qreal displayWidthMm);

// ~/.config/wingmate/gaze.conf, shared by Wingmate and the service.
QString gazeConfigPath();
