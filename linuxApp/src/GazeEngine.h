#pragma once

#include "GazeDwell.h"
#include "GazeProtocol.h"

#include <QObject>
#include <QSizeF>

#include <array>

class EiPointer;

// What a hot corner does when dwelled on.
enum class GazeCornerAction { None, ToggleRest, ShowWingmate };

// Settings the engine applies; the service loads them from its config file.
struct GazeConfig {
    int dwellMillis = 1000;
    qreal toleranceMm = 7;
    int blinkToleranceMillis = 300;
    // Top left, top right, bottom left, bottom right.
    std::array<GazeCornerAction, 4> corners{};
    qreal cornerSizeMm = 15;
    // The tracker's display in logical pixels, and its density.
    QSizeF displaySize{1920, 1080};
    qreal pixelsPerMm = 6;
};

// Turns gaze samples into pointer motion, dwell clicks and hot-corner actions.
// Raw gaze stays in memory here; only clicks and corner actions leave it.
class GazeEngine : public QObject {
    Q_OBJECT
public:
    explicit GazeEngine(EiPointer& pointer, QObject* parent = nullptr);

    void setConfig(const GazeConfig& config);
    const GazeConfig& config() const { return m_config; }

    void setResting(bool resting);
    bool resting() const { return m_dwell.resting(); }

    // Feed every sample from TobiifreeClient::sampleReceived.
    void handleSample(const GazeSample& sample, qint64 receivedMillis);

    const GazeDwell& dwell() const { return m_dwell; }

signals:
    void restingChanged(bool resting);
    void cornerTriggered(GazeCornerAction action);
    // Dwell target, progress or hold changed; the overlay redraws from dwell().
    void dwellChanged();
    // Latest valid gaze point in display pixels, for the optional indicator. Never stored.
    void gazeMoved(QPointF displayPoint);

private:
    EiPointer& m_pointer;
    GazeConfig m_config;
    GazeDwell m_dwell;
};
