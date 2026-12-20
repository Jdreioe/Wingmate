#include "GazeControl.h"

#include <QDBusConnectionInterface>
#include <QDBusMessage>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QDBusVariant>
#include <QSettings>

namespace {

const QString Service = QStringLiteral("io.github.jdreioe.wingmate.Gaze");
const QString Path = QStringLiteral("/Gaze");
const QString Interface = QStringLiteral("io.github.jdreioe.wingmate.Gaze");
const QStringList CornerKeys{QStringLiteral("corners/topLeft"), QStringLiteral("corners/topRight"),
                             QStringLiteral("corners/bottomLeft"), QStringLiteral("corners/bottomRight")};

} // namespace

const QString GazeControl::UnitName = QStringLiteral("app-io.github.jdreioe.wingmate.gaze.service");

GazeControl::GazeControl(QString configPath, QDBusConnection bus, QObject* parent)
    : QObject(parent), m_configPath(std::move(configPath)), m_bus(bus),
      m_watcher(Service, bus, QDBusServiceWatcher::WatchForOwnerChange) {
    connect(&m_watcher, &QDBusServiceWatcher::serviceOwnerChanged, this, &GazeControl::refreshState);
    m_bus.connect(Service, Path, Interface, QStringLiteral("Changed"), this, SLOT(refreshState()));
    refreshState();
}

bool GazeControl::enabled() const { return read(QStringLiteral("enabled"), false).toBool(); }
int GazeControl::dwellMillis() const { return read(QStringLiteral("dwellMillis"), 1000).toInt(); }
QString GazeControl::tolerance() const { return read(QStringLiteral("tolerance"), QStringLiteral("medium")).toString(); }
int GazeControl::blinkToleranceMillis() const { return read(QStringLiteral("blinkToleranceMillis"), 300).toInt(); }
bool GazeControl::indicator() const { return read(QStringLiteral("indicator"), false).toBool(); }

QStringList GazeControl::corners() const {
    QStringList out;
    for (const QString& key : CornerKeys) out << read(key, QStringLiteral("none")).toString();
    return out;
}

void GazeControl::setEnabled(bool enabled) {
    write(QStringLiteral("enabled"), enabled);
    // The service reads the file itself; the unit only decides whether it runs at all.
    if (enabled) {
        callSystemd(QStringLiteral("EnableUnitFiles"), {QStringList{UnitName}, false, true});
        callSystemd(QStringLiteral("StartUnit"), {UnitName, QStringLiteral("replace")});
    } else {
        callSystemd(QStringLiteral("StopUnit"), {UnitName, QStringLiteral("replace")});
        callSystemd(QStringLiteral("DisableUnitFiles"), {QStringList{UnitName}, false});
    }
}

void GazeControl::setDwellMillis(int millis) { write(QStringLiteral("dwellMillis"), millis); }
void GazeControl::setTolerance(const QString& step) { write(QStringLiteral("tolerance"), step); }
void GazeControl::setBlinkToleranceMillis(int millis) { write(QStringLiteral("blinkToleranceMillis"), millis); }
void GazeControl::setIndicator(bool on) { write(QStringLiteral("indicator"), on); }

void GazeControl::setCorner(int index, const QString& action) {
    if (index < 0 || index >= CornerKeys.size()) return;
    write(CornerKeys[index], action);
}

void GazeControl::setResting(bool resting) { callService(QStringLiteral("SetResting"), {resting}); }
void GazeControl::requestInput() { callService(QStringLiteral("RequestInput")); }

void GazeControl::refreshState() {
    const bool running = m_bus.interface() && m_bus.interface()->isServiceRegistered(Service);
    if (!running) {
        m_running = false;
        m_tracker.clear();
        m_input.clear();
        m_resting = false;
        emit stateChanged();
        return;
    }
    QDBusMessage call = QDBusMessage::createMethodCall(Service, Path, QStringLiteral("org.freedesktop.DBus.Properties"),
                                                      QStringLiteral("GetAll"));
    call << Interface;
    auto* watcher = new QDBusPendingCallWatcher(m_bus.asyncCall(call), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this](QDBusPendingCallWatcher* w) {
        w->deleteLater();
        const QDBusPendingReply<QVariantMap> reply = *w;
        if (reply.isError()) return;
        const QVariantMap props = reply.value();
        m_running = true;
        m_tracker = props.value(QStringLiteral("Tracker")).toString();
        m_input = props.value(QStringLiteral("Input")).toString();
        m_resting = props.value(QStringLiteral("Resting")).toBool();
        emit stateChanged();
    });
}

void GazeControl::write(const QString& key, const QVariant& value) {
    {
        QSettings settings(m_configPath, QSettings::IniFormat);
        settings.setValue(key, value);
    }
    emit settingsChanged();
}

QVariant GazeControl::read(const QString& key, const QVariant& fallback) const {
    return QSettings(m_configPath, QSettings::IniFormat).value(key, fallback);
}

void GazeControl::callService(const QString& method, const QVariantList& args) {
    QDBusMessage call = QDBusMessage::createMethodCall(Service, Path, Interface, method);
    call.setArguments(args);
    m_bus.call(call, QDBus::NoBlock);
}

void GazeControl::callSystemd(const QString& method, const QVariantList& args) {
    QDBusMessage call = QDBusMessage::createMethodCall(QStringLiteral("org.freedesktop.systemd1"),
                                                      QStringLiteral("/org/freedesktop/systemd1"),
                                                      QStringLiteral("org.freedesktop.systemd1.Manager"), method);
    call.setArguments(args);
    m_bus.call(call, QDBus::NoBlock);
}
