#include "TrayManager.h"
#include "WingmateController.h"

#include <KLocalizedString>

#include <QApplication>
#include <QIcon>

TrayManager::TrayManager(WingmateController* controller, QObject* parent)
    : QObject(parent), m_controller(controller) {
    if (!QSystemTrayIcon::isSystemTrayAvailable()) return;

    m_tray = new QSystemTrayIcon(QApplication::windowIcon(), this);
    m_tray->setToolTip(i18n("Wingmate — AAC Communication"));
    m_menu = std::make_unique<QMenu>();
    m_tray->setContextMenu(m_menu.get());

    // Build actions once (never clear/delete QActions inside their own triggered handler)
    // and keep the D-Bus-exported tray menu privacy-safe (no personal phrases or history).
    auto* showAct = m_menu->addAction(QIcon::fromTheme(QStringLiteral("window")), i18n("Open Wingmate"));
    connect(showAct, &QAction::triggered, m_controller, [this]() { emit m_controller->windowActivationRequested({}); });

    auto* partnerAct = m_menu->addAction(QIcon::fromTheme(QStringLiteral("view-presentation-symbolic")), i18n("Partner Display"));
    connect(partnerAct, &QAction::triggered, m_controller, &WingmateController::partnerDisplayRequested);

    m_callAct = m_menu->addAction(
        QIcon::fromTheme(QStringLiteral("audio-input-microphone-symbolic")),
        i18n("Call Virtual Microphone")
    );
    m_callAct->setVisible(controller->callAudioAvailable());
    m_callAct->setCheckable(true);
    connect(m_callAct, &QAction::triggered, this, [this](bool checked) {
        m_controller->setCallAudioEnabled(checked);
    });

    m_menu->addSeparator();
    auto* quitAct = m_menu->addAction(QIcon::fromTheme(QStringLiteral("application-exit")), i18n("Quit Wingmate"));
    connect(quitAct, &QAction::triggered, m_controller, &WingmateController::requestQuit);

    connect(m_tray, &QSystemTrayIcon::activated, this, [this](QSystemTrayIcon::ActivationReason reason) {
        if (reason == QSystemTrayIcon::Trigger || reason == QSystemTrayIcon::DoubleClick) {
            emit m_controller->windowActivationRequested({});
        }
    });
    connect(m_controller, &WingmateController::callAudioChanged, this, &TrayManager::updateCallAudioAction);
    connect(m_controller, &WingmateController::windowHiddenToTray, this, &TrayManager::showHiddenNoticeOnce);

    updateCallAudioAction();
    m_tray->show();
}

void TrayManager::updateCallAudioAction() {
    if (!m_callAct || !m_controller) return;
    m_callAct->setChecked(m_controller->callAudioEnabled());
    m_callAct->setEnabled(!m_controller->callAudioBusy());
}

void TrayManager::showHiddenNoticeOnce() {
    if (m_hiddenNoticeShown || !m_tray) return;
    m_hiddenNoticeShown = true;
    m_tray->showMessage(
        i18n("Wingmate is still running"),
        i18n("Wingmate stays available in the system tray for quick access and KRunner. Choose Quit to exit."),
        QSystemTrayIcon::Information,
        4000
    );
}
