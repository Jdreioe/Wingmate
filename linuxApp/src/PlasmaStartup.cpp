#include "DesktopStartup.h"
#include "WingmateController.h"
#include "AppDBusAdaptor.h"
#include "KRunnerAdaptor.h"
#include "TrayManager.h"
#include <QDBusConnection>
#include <QDBusConnectionInterface>
#include <QDBusInterface>
#include <QSystemTrayIcon>

int runPlasmaSession(QApplication& app, const QString& dataDir, bool customDataDir, bool background) {
    QDBusConnection bus = QDBusConnection::sessionBus();
    const QString serviceName = QStringLiteral("io.github.jdreioe.wingmate");

    // Check if an instance is already registered BEFORE constructing the controller, and forward
    // XDG_ACTIVATION_TOKEN so Wayland raises the existing window without focus-stealing blocks.
    if (!customDataDir && bus.isConnected() && bus.interface() && bus.interface()->isServiceRegistered(serviceName)) {
        if (!background) {
            QDBusInterface remote(serviceName, QStringLiteral("/Wingmate"), QStringLiteral("io.github.jdreioe.wingmate.App"), bus);
            if (remote.isValid()) {
                const QString token = qEnvironmentVariable("XDG_ACTIVATION_TOKEN");
                const QDBusMessage reply = !token.isEmpty()
                    ? remote.call(QStringLiteral("ShowWindowWithToken"), token)
                    : remote.call(QStringLiteral("ShowWindow"));
                if (reply.type() != QDBusMessage::ErrorMessage) {
                    return 0;
                }
            }
        } else {
            return 0;
        }
    }

    KRunnerAdaptor::registerDBusMetaTypes();

    WingmateController controller(dataDir, nullptr, !customDataDir);
    QObject krunnerBusObj(&controller);
    QObject appBusObj(&controller);
    new KRunnerAdaptor(&controller, &krunnerBusObj);
    new AppDBusAdaptor(&controller, &appBusObj);

    // Register /KRunner and /Wingmate objects BEFORE claiming the service name so cold-start
    // KRunner Match calls never race with object registration. Never claim the shared service name
    // when running an isolated --data-dir instance.
    if (!customDataDir && bus.isConnected()) {
        bus.registerObject(QStringLiteral("/KRunner"), &krunnerBusObj);
        bus.registerObject(QStringLiteral("/Wingmate"), &appBusObj);
        if (!bus.registerService(serviceName)) {
            if (!background) {
                QDBusInterface remote(serviceName, QStringLiteral("/Wingmate"), QStringLiteral("io.github.jdreioe.wingmate.App"), bus);
                if (remote.isValid()) {
                    const QString token = qEnvironmentVariable("XDG_ACTIVATION_TOKEN");
                    if (!token.isEmpty()) remote.call(QStringLiteral("ShowWindowWithToken"), token);
                    else remote.call(QStringLiteral("ShowWindow"));
                }
            }
            return 0;
        }
    }

    TrayManager tray(&controller);

    return runUi(app, controller, background, QSystemTrayIcon::isSystemTrayAvailable());
}
