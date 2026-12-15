#pragma once

#include <QAction>
#include <QMenu>
#include <QObject>
#include <QSystemTrayIcon>
#include <memory>

class WingmateController;

class TrayManager : public QObject {
    Q_OBJECT
public:
    explicit TrayManager(WingmateController* controller, QObject* parent = nullptr);
    ~TrayManager() override = default;

    void showHiddenNoticeOnce();

private slots:
    void updateCallAudioAction();

private:
    WingmateController* m_controller;
    QSystemTrayIcon* m_tray = nullptr;
    std::unique_ptr<QMenu> m_menu;
    QAction* m_callAct = nullptr;
    bool m_hiddenNoticeShown = false;
};
