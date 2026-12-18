#include "GazeDwell.h"

#include <QLineF>

#include <algorithm>

void GazeDwell::setResting(bool resting) {
    if (m_resting == resting) return;
    m_resting = resting;
    m_elapsedMillis = 0;
}

GazeDwell::Event GazeDwell::update(std::optional<QPointF> point, qint64 nowMillis) {
    if (!point) {
        m_previousValid = false;
        const bool withinBlink = m_lastValidMillis && nowMillis - *m_lastValidMillis <= m_options.blinkToleranceMillis;
        if (!std::holds_alternative<NoTarget>(m_target) && withinBlink) {
            m_held = true;
            return {};
        }
        // Longer loss cancels the dwell; reacquiring gaze starts fresh.
        m_target = NoTarget{};
        m_elapsedMillis = 0;
        m_held = false;
        return {};
    }

    const QPointF p = *point;
    const Target next = targetAt(p);
    if (!sameTarget(next, p)) {
        m_target = next;
        m_elapsedMillis = 0;
        m_armed = true;
    } else {
        if (auto* fixation = std::get_if<PointTarget>(&m_target)) {
            ++fixation->samples;
            fixation->anchor += (p - fixation->anchor) / fixation->samples;
        }
        // Only time between consecutive valid samples counts, so a blink never advances dwell.
        if (m_previousValid) m_elapsedMillis += nowMillis - *m_lastValidMillis;
    }
    m_previousValid = true;
    m_lastValidMillis = nowMillis;
    m_held = false;

    if (!m_armed || !canFire() || m_options.dwellMillis <= 0 || m_elapsedMillis < m_options.dwellMillis) return {};
    m_armed = false;
    m_elapsedMillis = 0;
    if (const auto* c = std::get_if<CornerTarget>(&m_target)) return CornerFired{c->id};
    return Click{std::get<PointTarget>(m_target).anchor};
}

qreal GazeDwell::progress() const {
    if (!m_armed || !canFire() || m_options.dwellMillis <= 0) return 0;
    return std::min<qreal>(1.0, qreal(m_elapsedMillis) / m_options.dwellMillis);
}

GazeDwell::Target GazeDwell::targetAt(const QPointF& p) const {
    for (const GazeCorner& c : m_corners)
        if (c.zone.contains(p)) return CornerTarget{c.id};
    return PointTarget{p};
}

bool GazeDwell::sameTarget(const Target& next, const QPointF& p) const {
    if (const auto* c = std::get_if<CornerTarget>(&m_target)) {
        const auto* n = std::get_if<CornerTarget>(&next);
        return n && n->id == c->id;
    }
    if (const auto* current = std::get_if<PointTarget>(&m_target)) {
        return std::holds_alternative<PointTarget>(next)
            && QLineF(current->anchor, p).length() <= m_options.toleranceRadius;
    }
    return false;
}

bool GazeDwell::canFire() const {
    if (!m_resting) return !std::holds_alternative<NoTarget>(m_target);
    const auto* c = std::get_if<CornerTarget>(&m_target);
    const GazeCorner* zone = c ? corner(c->id) : nullptr;
    return zone && zone->worksWhileResting;
}

const GazeCorner* GazeDwell::corner(int id) const {
    for (const GazeCorner& c : m_corners)
        if (c.id == id) return &c;
    return nullptr;
}
