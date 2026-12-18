#include "GazeEngine.h"

#include "EiPointer.h"

GazeEngine::GazeEngine(EiPointer& pointer, QObject* parent) : QObject(parent), m_pointer(pointer) {
    setConfig(m_config);
}

void GazeEngine::setConfig(const GazeConfig& config) {
    m_config = config;
    m_dwell.setOptions({config.dwellMillis, config.toleranceMm * config.pixelsPerMm, config.blinkToleranceMillis});
    const qreal size = config.cornerSizeMm * config.pixelsPerMm;
    const QSizeF display = config.displaySize;
    const std::array<QRectF, 4> zones{
        QRectF(0, 0, size, size),
        QRectF(display.width() - size, 0, size, size),
        QRectF(0, display.height() - size, size, size),
        QRectF(display.width() - size, display.height() - size, size, size),
    };
    QList<GazeCorner> corners;
    for (int i = 0; i < 4; ++i) {
        const GazeCornerAction action = config.corners[i];
        if (action == GazeCornerAction::None) continue;
        corners.append({i, zones[i], action == GazeCornerAction::ToggleRest});
    }
    m_dwell.setCorners(corners);
}

void GazeEngine::setResting(bool resting) {
    if (m_dwell.resting() == resting) return;
    m_dwell.setResting(resting);
    emit restingChanged(resting);
    emit dwellChanged();
}

void GazeEngine::handleSample(const GazeSample& sample, qint64 receivedMillis) {
    std::optional<QPointF> point;
    if (sample.valid) {
        const QPointF normalized(sample.x, sample.y);
        point = QPointF(sample.x * m_config.displaySize.width(), sample.y * m_config.displaySize.height());
        // The pointer follows gaze even during Rest; only clicks stop.
        m_pointer.moveTo(normalized);
        emit gazeMoved(*point);
    }

    const GazeDwell::Event event = m_dwell.update(point, receivedMillis);
    if (const auto* click = std::get_if<GazeDwell::Click>(&event)) {
        m_pointer.click({click->at.x() / m_config.displaySize.width(), click->at.y() / m_config.displaySize.height()});
    } else if (const auto* corner = std::get_if<GazeDwell::CornerFired>(&event)) {
        const GazeCornerAction action = m_config.corners[corner->id];
        if (action == GazeCornerAction::ToggleRest) setResting(!resting());
        emit cornerTriggered(action);
    }
    emit dwellChanged();
}
