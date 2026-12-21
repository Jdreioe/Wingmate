#pragma once

#include <QObject>
#include <QPointF>
#include <QRectF>

class QSocketNotifier;
struct ei;
struct ei_device;

// Moves the system pointer and clicks through libei, over a socket handed out by the desktop
// portal (or a test EIS server). Compositors may split absolute motion and buttons across
// devices, so each is tracked separately.
class EiPointer : public QObject {
    Q_OBJECT
public:
    explicit EiPointer(QObject* parent = nullptr);
    ~EiPointer() override;

    // Takes ownership of `fd`, even on failure. Returns false if libei rejects it.
    bool connectTo(int fd);
    void disconnect();

    // Both an absolute pointer and buttons are resumed and emulating.
    bool ready() const;

    // The tracker's display in the compositor's logical coordinates. When empty, the first
    // region of the absolute pointer is used.
    void setDisplay(const QRectF& display) { m_display = display; }

    // `normalized` lies in [0, 1] on the tracker's display.
    void moveTo(QPointF normalized);
    void click(QPointF normalized);

signals:
    void readyChanged(bool ready);
    void disconnected();

private:
    struct Device {
        ei_device* device = nullptr;
        bool emulating = false;
    };
    void dispatch();
    void release(Device& d);
    void setEmulating(ei_device* device, bool emulating);
    QRectF displayRect() const;
    void emitReadyIfChanged();

    ei* m_ei = nullptr;
    QSocketNotifier* m_notifier = nullptr;
    Device m_absolute;
    Device m_buttons;
    QRectF m_display;
    uint32_t m_sequence = 0;
    bool m_ready = false;
};
