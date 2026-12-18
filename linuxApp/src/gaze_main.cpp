#include "GazeService.h"

#include <KLocalizedString>
#include <QDBusConnection>
#include <QGuiApplication>
#include <QStandardPaths>

// wingmate-gaze: OS-level gaze control for Plasma (#129). Runs as a user service, reads
// ~/.config/wingmate/gaze.conf and stays idle until gaze is enabled there.
int main(int argc, char* argv[]) {
    QGuiApplication app(argc, argv);
    QGuiApplication::setApplicationName(QStringLiteral("wingmate-gaze"));
    QGuiApplication::setDesktopFileName(QStringLiteral("io.github.jdreioe.wingmate.gaze"));
    // The service must keep running with no windows, for example while gaze is disabled.
    QGuiApplication::setQuitOnLastWindowClosed(false);
    KLocalizedString::setApplicationDomain("wingmate-kde");

    QDBusConnection bus = QDBusConnection::sessionBus();
    if (!bus.registerService(QStringLiteral("io.github.jdreioe.wingmate.Gaze"))) {
        qWarning("wingmate-gaze is already running");
        return 1;
    }

    const QString config = QStandardPaths::writableLocation(QStandardPaths::GenericConfigLocation)
        + QStringLiteral("/wingmate/gaze.conf");
    const QString state = QStandardPaths::writableLocation(QStandardPaths::GenericStateLocation)
        + QStringLiteral("/wingmate/gaze-portal.state");
    // Developers can point the service at a simulated daemon.
    const QString socket = qEnvironmentVariableIsSet("WINGMATE_GAZE_SOCKET")
        ? qEnvironmentVariable("WINGMATE_GAZE_SOCKET")
        : TobiifreeClient::defaultSocketPath();

    GazeService service(config, state, socket, bus);
    bus.registerObject(QStringLiteral("/Gaze"), &service,
                       QDBusConnection::ExportAllProperties | QDBusConnection::ExportAllSlots
                           | QDBusConnection::ExportAllSignals);
    return app.exec();
}
