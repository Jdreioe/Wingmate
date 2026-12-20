#include "GazeOverlay.h"

#include "GazeEngine.h"

#include <KLocalizedString>
#include <LayerShellQt/Window>
#include <QGuiApplication>
#include <QPainter>
#include <QPalette>

namespace {

// Fixations shorter than this still show the indicator, so it hides only while gaze rests.
constexpr int RestingSamples = 6;
constexpr qreal RingRadiusMm = 5;

} // namespace

GazeOverlay::GazeOverlay(GazeEngine& engine, QScreen* screen) : m_engine(engine) {
    setScreen(screen);
    setFlag(Qt::WindowTransparentForInput);
    setFlag(Qt::WindowDoesNotAcceptFocus);
    setFlag(Qt::FramelessWindowHint);
    QSurfaceFormat format;
    format.setAlphaBufferSize(8);
    setFormat(format);

    auto* layer = LayerShellQt::Window::get(this);
    layer->setLayer(LayerShellQt::Window::LayerOverlay);
    layer->setAnchors(LayerShellQt::Window::Anchors(LayerShellQt::Window::AnchorTop | LayerShellQt::Window::AnchorBottom
                                                    | LayerShellQt::Window::AnchorLeft | LayerShellQt::Window::AnchorRight));
    layer->setExclusiveZone(-1);
    layer->setKeyboardInteractivity(LayerShellQt::Window::KeyboardInteractivityNone);
    layer->setScope(QStringLiteral("wingmate-gaze"));
    layer->setScreen(screen);

    connect(&engine, &GazeEngine::dwellChanged, this, [this] { requestUpdate(); });
    connect(&engine, &GazeEngine::gazeMoved, this, [this](QPointF p) {
        m_gaze = p;
        if (m_indicator) requestUpdate();
    });
}

void GazeOverlay::setIndicatorEnabled(bool enabled) {
    m_indicator = enabled;
    requestUpdate();
}

void GazeOverlay::paintEvent(QPaintEvent*) {
    QPainter p(this);
    p.setCompositionMode(QPainter::CompositionMode_Source);
    p.fillRect(QRect(QPoint(), size()), Qt::transparent);
    p.setCompositionMode(QPainter::CompositionMode_SourceOver);
    p.setRenderHint(QPainter::Antialiasing);

    const QPalette palette = QGuiApplication::palette();
    const QColor accent = palette.color(QPalette::Highlight);
    const GazeConfig& config = m_engine.config();
    const GazeDwell& dwell = m_engine.dwell();
    const qreal radius = RingRadiusMm * config.pixelsPerMm;
    const qreal progress = dwell.progress();

    // Progress is drawn as a growing arc with a contrasting outline, so it reads without color.
    const auto drawProgress = [&](QPointF center) {
        p.setPen(QPen(palette.color(QPalette::Base), radius * 0.45));
        p.drawEllipse(center, radius, radius);
        p.setPen(QPen(accent, radius * 0.3, Qt::SolidLine, Qt::FlatCap));
        p.drawArc(QRectF(center - QPointF(radius, radius), QSizeF(2 * radius, 2 * radius)), 90 * 16,
                  -int(360 * 16 * progress));
    };

    const GazeDwell::Target& target = dwell.target();
    if (const auto* fixation = std::get_if<GazeDwell::PointTarget>(&target)) {
        if (progress > 0) drawProgress(fixation->anchor);
        if (m_indicator && fixation->samples < RestingSamples) {
            p.setPen(Qt::NoPen);
            p.setBrush(accent);
            p.drawEllipse(m_gaze, radius * 0.3, radius * 0.3);
        }
    } else if (const auto* corner = std::get_if<GazeDwell::CornerTarget>(&target)) {
        const qreal size = config.cornerSizeMm * config.pixelsPerMm;
        const QPointF center((corner->id % 2 ? width() - size / 2 : size / 2), (corner->id / 2 ? height() - size / 2 : size / 2));
        if (progress > 0) drawProgress(center);
    }

    if (m_engine.resting()) {
        const QString text = i18nc("@info:status shown on screen while gaze clicks are paused", "Gaze clicks paused");
        QFont font = p.font();
        font.setPointSizeF(font.pointSizeF() * 1.4);
        p.setFont(font);
        const QRectF box = p.fontMetrics().boundingRect(text).adjusted(-16, -10, 16, 10);
        const QRectF placed(QPointF((width() - box.width()) / 2, 12), box.size());
        p.setPen(QPen(palette.color(QPalette::WindowText), 2));
        p.setBrush(palette.color(QPalette::Window));
        p.drawRoundedRect(placed, 8, 8);
        p.drawText(placed, Qt::AlignCenter, text);
    }
}
