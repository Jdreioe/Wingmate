#pragma once

#include "EiPointer.h"
#include "GazeEngine.h"
#include "GazeSettings.h"
#include "PortalInputSession.h"
#include "TobiifreeClient.h"

#include <QFileSystemWatcher>
#include <QObject>
#include <QTimer>

class GazeOverlay;
class QScreen;

// The wingmate-gaze service: tobiifreed in, portal pointer and overlay out. Publishes its
// state on D-Bus (io.github.jdreioe.wingmate.Gaze at /Gaze) for Wingmate's Access settings.
class GazeService : public QObject {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface", "io.github.jdreioe.wingmate.Gaze")
    // disabled, connecting, connected, gazeLost, incompatible or unavailable
    Q_PROPERTY(QString Tracker READ tracker NOTIFY Changed)
    // disabled, requesting, ready, refused or unavailable
    Q_PROPERTY(QString Input READ input NOTIFY Changed)
    Q_PROPERTY(bool Resting READ resting NOTIFY Changed)
public:
    GazeService(QString configPath, QString statePath, QString socketPath, QDBusConnection bus,
                QObject* parent = nullptr);
    ~GazeService() override;

    QString tracker() const;
    QString input() const;
    bool resting() const { return m_engine.resting(); }

public slots:
    void SetResting(bool resting);
    // Asks for pointer permission again after a refusal.
    void RequestInput();

signals:
    void Changed();

private:
    enum class Input { Disabled, Requesting, Ready, Refused, Unavailable };
    void reload();
    void startInput();
    void setInput(Input input);
    void cornerTriggered(GazeCornerAction action);

    QString m_configPath;
    QString m_statePath;
    QDBusConnection m_bus;
    EiPointer m_pointer;
    GazeEngine m_engine;
    TobiifreeClient m_client;
    PortalInputSession m_portal;
    GazeOverlay* m_overlay = nullptr;
    QFileSystemWatcher m_watcher;
    QTimer m_inputRetry;
    GazeSettings m_settings;
    Input m_input = Input::Disabled;
};
