#include "AppDBusAdaptor.h"
#include "KRunnerAdaptor.h"
#include "TrayManager.h"
#include "WingmateController.h"

#include <KLocalizedQmlContext>
#include <KLocalizedString>

#include <QApplication>
#include <QCommandLineParser>
#include <QDBusConnection>
#include <QDBusConnectionInterface>
#include <QDBusInterface>
#include <QDir>
#include <QIcon>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickStyle>
#include <QQuickWindow>
#include <QStandardPaths>
#include <QSystemTrayIcon>
#include <QVariantList>
#include <QVariantMap>

namespace {
QVariantMap buildAboutData() {
    const QString mitLicense = QStringLiteral(
        "MIT License\n\n"
        "Copyright (c) Wingmate Contributors\n\n"
        "Permission is hereby granted, free of charge, to any person obtaining a copy "
        "of this software and associated documentation files (the \"Software\"), to deal "
        "in the Software without restriction, including without limitation the rights "
        "to use, copy, modify, merge, publish, distribute, sublicense, and/or sell "
        "copies of the Software, and to permit persons to whom the Software is "
        "furnished to do so, subject to the following conditions:\n\n"
        "The above copyright notice and this permission notice shall be included in all "
        "copies or substantial portions of the Software.\n\n"
        "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR "
        "IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, "
        "FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE "
        "AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER "
        "LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, "
        "OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE "
        "SOFTWARE."
    );

    QVariantMap author{
        {QStringLiteral("name"), QStringLiteral("Wingmate Contributors")},
        {QStringLiteral("task"), i18n("Development and AAC Design")},
        {QStringLiteral("emailAddress"), QString{}},
        {QStringLiteral("webAddress"), QStringLiteral("https://github.com/jdreioe/Wingmate")},
        {QStringLiteral("ocsUsername"), QString{}}
    };
    QVariantMap arasaac{
        {QStringLiteral("name"), QStringLiteral("ARASAAC")},
        {QStringLiteral("task"), i18n("Open-source AAC pictographic symbols (CC BY-NC-SA 3.0)")},
        {QStringLiteral("emailAddress"), QString{}},
        {QStringLiteral("webAddress"), QStringLiteral("https://arasaac.org")},
        {QStringLiteral("ocsUsername"), QString{}}
    };
    QVariantMap openSymbols{
        {QStringLiteral("name"), QStringLiteral("OpenSymbols")},
        {QStringLiteral("task"), i18n("Open AAC symbol search index")},
        {QStringLiteral("emailAddress"), QString{}},
        {QStringLiteral("webAddress"), QStringLiteral("https://www.opensymbols.org")},
        {QStringLiteral("ocsUsername"), QString{}}
    };
    QVariantMap license{
        {QStringLiteral("name"), QStringLiteral("MIT License")},
        {QStringLiteral("text"), mitLicense},
        {QStringLiteral("spdx"), QStringLiteral("MIT")}
    };

    return QVariantMap{
        {QStringLiteral("displayName"), i18n("Wingmate")},
        {QStringLiteral("productName"), QStringLiteral("wingmate-kde")},
        {QStringLiteral("componentName"), QStringLiteral("wingmate-kde")},
        {QStringLiteral("shortDescription"), i18n("Local-first Augmentative and Alternative Communication app for KDE Plasma")},
        {QStringLiteral("homepage"), QStringLiteral("https://github.com/jdreioe/Wingmate")},
        {QStringLiteral("bugAddress"), QStringLiteral("https://github.com/jdreioe/Wingmate/issues")},
        {QStringLiteral("version"), QStringLiteral(WINGMATE_VERSION)},
        {QStringLiteral("copyrightStatement"), i18n("© Wingmate Contributors")},
        {QStringLiteral("desktopFileName"), QStringLiteral("io.github.jdreioe.wingmate")},
        {QStringLiteral("otherText"), i18n("Pictographic symbols by ARASAAC (https://arasaac.org), licensed under CC BY-NC-SA 3.0.")},
        {QStringLiteral("licenses"), QVariantList{license}},
        {QStringLiteral("authors"), QVariantList{author}},
        {QStringLiteral("credits"), QVariantList{arasaac, openSymbols}},
        {QStringLiteral("translators"), QVariantList{}}
    };
}
}

int main(int argc, char* argv[]) {
    QApplication app(argc, argv);
    KLocalizedString::setApplicationDomain("wingmate-kde");

    QCoreApplication::setOrganizationName(QStringLiteral("Wingmate"));
    QCoreApplication::setOrganizationDomain(QStringLiteral("jdreioe.github.io"));
    QCoreApplication::setApplicationName(QStringLiteral("wingmate-kde"));
    QCoreApplication::setApplicationVersion(QStringLiteral(WINGMATE_VERSION));
    QGuiApplication::setApplicationDisplayName(i18n("Wingmate"));
    QGuiApplication::setDesktopFileName(QStringLiteral("io.github.jdreioe.wingmate"));
    QApplication::setWindowIcon(QIcon::fromTheme(
        QStringLiteral("io.github.jdreioe.wingmate"),
        QIcon(QStringLiteral(":/icons/io.github.jdreioe.wingmate.svg"))
    ));

    if (qEnvironmentVariableIsEmpty("QT_QUICK_CONTROLS_STYLE")) {
        QQuickStyle::setStyle(QStringLiteral("org.kde.desktop"));
    }
    if (QIcon::themeName().isEmpty()) {
        QIcon::setThemeName(QStringLiteral("breeze"));
    }

    QCommandLineParser parser;
    parser.setApplicationDescription(i18n("Local-first AAC communication app for KDE Plasma"));
    parser.addHelpOption();
    parser.addVersionOption();
    QCommandLineOption bgOption(QStringLiteral("background"), i18n("Start hidden in background for KRunner / D-Bus activation."));
    QCommandLineOption dataDirOption(QStringLiteral("data-dir"), i18n("Override local data directory."), QStringLiteral("path"));
    parser.addOption(bgOption);
    parser.addOption(dataDirOption);
    parser.process(app);

    const bool customDataDir = parser.isSet(dataDirOption);
    const QString dataDir = customDataDir
        ? parser.value(dataDirOption)
        : QStandardPaths::writableLocation(QStandardPaths::GenericDataLocation) + QStringLiteral("/wingmate");
    QDir().mkpath(dataDir);

    QDBusConnection bus = QDBusConnection::sessionBus();
    const QString serviceName = QStringLiteral("io.github.jdreioe.wingmate");

    // Check if an instance is already registered BEFORE constructing the controller, and forward
    // XDG_ACTIVATION_TOKEN so Wayland raises the existing window without focus-stealing blocks.
    if (!customDataDir && bus.isConnected() && bus.interface() && bus.interface()->isServiceRegistered(serviceName)) {
        if (!parser.isSet(bgOption)) {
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
            if (!parser.isSet(bgOption)) {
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

    QQmlApplicationEngine engine;
    KLocalization::setupLocalizedContext(&engine);
    engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
    engine.rootContext()->setContextProperty(QStringLiteral("wingmateAboutData"), buildAboutData());
    engine.rootContext()->setContextProperty(QStringLiteral("startHidden"), parser.isSet(bgOption));
    engine.rootContext()->setContextProperty(QStringLiteral("hasSystemTray"), QSystemTrayIcon::isSystemTrayAvailable());

    const QUrl url(QStringLiteral("qrc:/qt/qml/Wingmate/qml/Main.qml"));
    QObject::connect(&engine, &QQmlApplicationEngine::objectCreationFailed, &app, []() {
        QCoreApplication::exit(1);
    }, Qt::QueuedConnection);
    engine.load(url);

    QObject::connect(&controller, &WingmateController::windowActivationRequested, &engine, [&engine](const QString& activationToken) {
        if (engine.rootObjects().isEmpty()) return;
        if (auto* win = qobject_cast<QQuickWindow*>(engine.rootObjects().first())) {
            if (!activationToken.isEmpty()) {
                qputenv("XDG_ACTIVATION_TOKEN", activationToken.toUtf8());
            }
            if (win->visibility() == QWindow::Minimized) {
                win->showNormal();
            } else {
                win->show();
            }
            win->raise();
            win->requestActivate();
        }
    });

    controller.bootstrap();

    return app.exec();
}
