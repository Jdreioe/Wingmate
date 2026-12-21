#include "EiPointer.h"

#include <QSocketNotifier>

#include <libei.h>
#include <linux/input-event-codes.h>

#include <algorithm>

EiPointer::EiPointer(QObject* parent) : QObject(parent) {}

EiPointer::~EiPointer() { disconnect(); }

bool EiPointer::connectTo(int fd) {
    disconnect();
    m_ei = ei_new_sender(this);
    ei_configure_name(m_ei, "Wingmate Gaze");
    // libei owns the fd from here and closes it in ei_unref().
    if (ei_setup_backend_fd(m_ei, fd) != 0) {
        ei_unref(m_ei);
        m_ei = nullptr;
        return false;
    }
    m_notifier = new QSocketNotifier(ei_get_fd(m_ei), QSocketNotifier::Read, this);
    connect(m_notifier, &QSocketNotifier::activated, this, &EiPointer::dispatch);
    dispatch();
    return true;
}

void EiPointer::disconnect() {
    delete m_notifier;
    m_notifier = nullptr;
    release(m_absolute);
    release(m_buttons);
    if (m_ei) ei_unref(m_ei);
    m_ei = nullptr;
    emitReadyIfChanged();
}

bool EiPointer::ready() const { return m_absolute.emulating && m_buttons.emulating; }

void EiPointer::moveTo(QPointF normalized) {
    if (!ready()) return;
    const QRectF display = displayRect();
    // Regions end before their right and bottom edges, and libei drops motion outside every
    // region, so the far edge maps to the last pixel instead.
    const qreal x = std::clamp(normalized.x() * display.width(), 0.0, display.width() - 1);
    const qreal y = std::clamp(normalized.y() * display.height(), 0.0, display.height() - 1);
    ei_device_pointer_motion_absolute(m_absolute.device, display.x() + x, display.y() + y);
    ei_device_frame(m_absolute.device, ei_now(m_ei));
}

void EiPointer::click(QPointF normalized) {
    if (!ready()) return;
    moveTo(normalized);
    for (bool press : {true, false}) {
        ei_device_button_button(m_buttons.device, BTN_LEFT, press);
        ei_device_frame(m_buttons.device, ei_now(m_ei));
    }
}

void EiPointer::dispatch() {
    if (!m_ei) return;
    ei_dispatch(m_ei);
    bool lost = false;
    while (ei_event* event = ei_get_event(m_ei)) {
        ei_device* device = ei_event_get_device(event);
        switch (ei_event_get_type(event)) {
        case EI_EVENT_SEAT_ADDED:
            ei_seat_bind_capabilities(ei_event_get_seat(event), EI_DEVICE_CAP_POINTER_ABSOLUTE, EI_DEVICE_CAP_BUTTON,
                                      nullptr);
            break;
        case EI_EVENT_DEVICE_ADDED: {
            const bool absolute = ei_device_has_capability(device, EI_DEVICE_CAP_POINTER_ABSOLUTE);
            const bool buttons = ei_device_has_capability(device, EI_DEVICE_CAP_BUTTON);
            // Prefer one device with both, so a click lands exactly where the pointer moved.
            if (absolute && (!m_absolute.device || buttons)) {
                release(m_absolute);
                m_absolute.device = ei_device_ref(device);
            }
            if (buttons && (!m_buttons.device || absolute)) {
                release(m_buttons);
                m_buttons.device = ei_device_ref(device);
            }
            break;
        }
        case EI_EVENT_DEVICE_RESUMED:
            setEmulating(device, true);
            break;
        case EI_EVENT_DEVICE_PAUSED:
            setEmulating(device, false);
            break;
        case EI_EVENT_DEVICE_REMOVED:
            if (m_absolute.device == device) release(m_absolute);
            if (m_buttons.device == device) release(m_buttons);
            break;
        case EI_EVENT_DISCONNECT:
            lost = true;
            break;
        default:
            break;
        }
        ei_event_unref(event);
    }
    emitReadyIfChanged();
    if (lost) {
        disconnect();
        emit disconnected();
    }
}

void EiPointer::release(Device& d) {
    if (d.device) ei_device_unref(d.device);
    d = {};
}

void EiPointer::setEmulating(ei_device* device, bool emulating) {
    for (Device* d : {&m_absolute, &m_buttons}) {
        if (d->device != device || d->emulating == emulating) continue;
        if (emulating && !(d == &m_buttons && m_absolute.device == device && m_absolute.emulating)) {
            ei_device_start_emulating(device, ++m_sequence);
        }
        d->emulating = emulating;
    }
}

QRectF EiPointer::displayRect() const {
    if (!m_display.isEmpty()) return m_display;
    if (ei_region* region = ei_device_get_region(m_absolute.device, 0)) {
        return QRectF(ei_region_get_x(region), ei_region_get_y(region), ei_region_get_width(region),
                      ei_region_get_height(region));
    }
    return {};
}

void EiPointer::emitReadyIfChanged() {
    if (ready() == m_ready) return;
    m_ready = ready();
    emit readyChanged(m_ready);
}
