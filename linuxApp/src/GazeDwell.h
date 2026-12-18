#pragma once

#include <QList>
#include <QPointF>
#include <QRectF>

#include <optional>
#include <variant>

// A hot-corner zone on the tracker's display, in display coordinates.
struct GazeCorner {
    int id = 0;
    QRectF zone;
    // Only the Rest corner keeps working during Rest, so a gaze-only user can always resume.
    bool worksWhileResting = false;
};

// Point-based dwell for OS-level gaze clicks: a fixation held within the movement tolerance
// of its center for the dwell time clicks once at that center. Hot corners take priority over clicks.
// Pure and clock-free: callers pass monotonic timestamps.
class GazeDwell {
public:
    struct Options {
        int dwellMillis = 1000;
        // Wobble within this radius keeps the current fixation.
        qreal toleranceRadius = 0;
        // Gaze loss up to this long keeps the fixation without advancing it; 0 turns it off.
        int blinkToleranceMillis = 300;
    };

    struct Click { QPointF at; };
    struct CornerFired { int id; };
    using Event = std::variant<std::monostate, Click, CornerFired>;

    struct NoTarget {};
    // `anchor` is the running center of the fixation, so the click lands where gaze settled
    // rather than where the eye first landed.
    struct PointTarget { QPointF anchor; int samples = 1; };
    struct CornerTarget { int id; };
    using Target = std::variant<NoTarget, PointTarget, CornerTarget>;

    void setOptions(const Options& options) { m_options = options; }
    const Options& options() const { return m_options; }
    void setCorners(const QList<GazeCorner>& corners) { m_corners = corners; }
    // Rest stops clicks and other corners at once. Entering or leaving it restarts dwell.
    void setResting(bool resting);
    bool resting() const { return m_resting; }

    // `point` is empty for an invalid sample. Returns what fired, if anything.
    Event update(std::optional<QPointF> point, qint64 nowMillis);

    const Target& target() const { return m_target; }
    // 0..1 toward the next activation; 0 while it cannot fire.
    qreal progress() const;
    // Gaze is briefly lost: the target is kept but dwell does not advance.
    bool held() const { return m_held; }

private:
    Target targetAt(const QPointF& p) const;
    bool sameTarget(const Target& next, const QPointF& p) const;
    bool canFire() const;
    const GazeCorner* corner(int id) const;

    Options m_options;
    QList<GazeCorner> m_corners;
    Target m_target = NoTarget{};
    qint64 m_elapsedMillis = 0;
    std::optional<qint64> m_lastValidMillis;
    bool m_previousValid = false;
    // False after an activation until gaze leaves the target, so staring never repeats it.
    bool m_armed = false;
    bool m_held = false;
    bool m_resting = false;
};
