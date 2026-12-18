#pragma once

#include <QPointF>
#include <QRasterWindow>

class GazeEngine;

// Click-through feedback on the tracker's display: a dwell ring at the fixation, hot-corner
// progress, an optional gaze indicator and a visible Rest notice. It never takes input or
// keyboard focus, so whatever is underneath stays usable.
class GazeOverlay : public QRasterWindow {
    Q_OBJECT
public:
    GazeOverlay(GazeEngine& engine, QScreen* screen);

    void setIndicatorEnabled(bool enabled);

protected:
    void paintEvent(QPaintEvent*) override;

private:
    GazeEngine& m_engine;
    QPointF m_gaze;
    bool m_indicator = false;
};
