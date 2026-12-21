#include "AppDBusAdaptor.h"
#include "WingmateController.h"

AppDBusAdaptor::AppDBusAdaptor(WingmateController* controller, QObject* dbusParent)
    : QDBusAbstractAdaptor(dbusParent ? dbusParent : controller), m_controller(controller) {}

void AppDBusAdaptor::Speak(const QString& text) {
    // External D-Bus callers honor dbusExternalControlEnabled and never write to private history.
    if (m_controller && m_controller->dbusExternalControlEnabled() && !text.trimmed().isEmpty()) {
        m_controller->speakExternalText(text);
    }
}

void AppDBusAdaptor::ShowWindow() {
    if (m_controller) emit m_controller->windowActivationRequested({});
}

void AppDBusAdaptor::ShowWindowWithToken(const QString& activationToken) {
    if (m_controller) emit m_controller->windowActivationRequested(activationToken);
}

void AppDBusAdaptor::ToggleCallAudio() {
    if (m_controller && m_controller->dbusExternalControlEnabled()) {
        m_controller->setCallAudioEnabled(!m_controller->callAudioEnabled());
    }
}

void AppDBusAdaptor::SwapHeldMessage() {
    if (m_controller) m_controller->holdOrSwapMessage();
}

void AppDBusAdaptor::OpenPartnerDisplay() {
    if (m_controller) emit m_controller->partnerDisplayRequested();
}
