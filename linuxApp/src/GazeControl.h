#pragma once

#include <QDBusConnection>
#include <QDBusServiceWatcher>
#include <QObject>
#include <QStringList>

// Wingmate's side of the wingmate-gaze service: edits ~/.config/wingmate/gaze.conf, starts or
// stops the user unit, and mirrors the service's state for Access settings.
class GazeControl : public QObject {
    Q_OBJECT
    Q_PROPERTY(bool enabled READ enabled NOTIFY settingsChanged)
    Q_PROPERTY(int dwellMillis READ dwellMillis NOTIFY settingsChanged)
    // small, medium or large
    Q_PROPERTY(QString tolerance READ tolerance NOTIFY settingsChanged)
    Q_PROPERTY(int blinkToleranceMillis READ blinkToleranceMillis NOTIFY settingsChanged)
    Q_PROPERTY(bool indicator READ indicator NOTIFY settingsChanged)
    // Top left, top right, bottom left, bottom right: none, rest or showWingmate.
    Q_PROPERTY(QStringList corners READ corners NOTIFY settingsChanged)
    Q_PROPERTY(bool running READ running NOTIFY stateChanged)
    // The service's own state names; empty while it isn't running.
    Q_PROPERTY(QString tracker READ tracker NOTIFY stateChanged)
    Q_PROPERTY(QString input READ input NOTIFY stateChanged)
    Q_PROPERTY(bool resting READ resting NOTIFY stateChanged)
public:
    static const QString UnitName;

    GazeControl(QString configPath, QDBusConnection bus, QObject* parent = nullptr);

    bool enabled() const;
    int dwellMillis() const;
    QString tolerance() const;
    int blinkToleranceMillis() const;
    bool indicator() const;
    QStringList corners() const;
    bool running() const { return m_running; }
    QString tracker() const { return m_tracker; }
    QString input() const { return m_input; }
    bool resting() const { return m_resting; }

    // Saves the choice and starts (and enables at login) or stops the service.
    Q_INVOKABLE void setEnabled(bool enabled);
    Q_INVOKABLE void setDwellMillis(int millis);
    Q_INVOKABLE void setTolerance(const QString& step);
    Q_INVOKABLE void setBlinkToleranceMillis(int millis);
    Q_INVOKABLE void setIndicator(bool on);
    Q_INVOKABLE void setCorner(int index, const QString& action);
    Q_INVOKABLE void setResting(bool resting);
    Q_INVOKABLE void requestInput();

signals:
    void settingsChanged();
    void stateChanged();

private slots:
    void refreshState();

private:
    void write(const QString& key, const QVariant& value);
    QVariant read(const QString& key, const QVariant& fallback) const;
    void callService(const QString& method, const QVariantList& args = {});
    void callSystemd(const QString& method, const QVariantList& args);

    QString m_configPath;
    QDBusConnection m_bus;
    QDBusServiceWatcher m_watcher;
    bool m_running = false;
    QString m_tracker;
    QString m_input;
    bool m_resting = false;
};
