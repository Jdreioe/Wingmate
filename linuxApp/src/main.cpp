#include "DesktopStartup.h"
#ifndef WINGMATE_LINUX_INTEGRATIONS
#include "DesktopAppearance.h"
#endif
#include "WingmateController.h"
#ifdef WINGMATE_LINUX_INTEGRATIONS
#include "GazeControl.h"
#include "GazeSettings.h"
#endif

#include <KLocalizedQmlContext>
#include <KLocalizedString>

#include <QApplication>
#include <QCommandLineParser>
#include <QDir>
#include <QIcon>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickStyle>
#include <QQuickWindow>
#include <QStandardPaths>
#include <QTimer>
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
        {QStringLiteral("shortDescription"), i18n("Local-first Augmentative and Alternative Communication app")},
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
#ifdef WINGMATE_LINUX_INTEGRATIONS
    QGuiApplication::setDesktopFileName(QStringLiteral("io.github.jdreioe.wingmate"));
#endif
    QApplication::setWindowIcon(QIcon::fromTheme(
        QStringLiteral("io.github.jdreioe.wingmate"),
        QIcon(QStringLiteral(":/icons/io.github.jdreioe.wingmate.svg"))
    ));

#ifdef WINGMATE_LINUX_INTEGRATIONS
    if (qEnvironmentVariableIsEmpty("QT_QUICK_CONTROLS_STYLE")) {
        QQuickStyle::setStyle(QStringLiteral("org.kde.desktop"));
    }
    if (QIcon::themeName().isEmpty()) {
        QIcon::setThemeName(QStringLiteral("breeze"));
    }
#else
    DesktopAppearance::apply(app);
#endif

    QCommandLineParser parser;
    parser.setApplicationDescription(i18n("Local-first AAC communication app"));
    parser.addHelpOption();
    parser.addVersionOption();
#ifdef WINGMATE_LINUX_INTEGRATIONS
    QCommandLineOption bgOption(QStringLiteral("background"), i18n("Start hidden in background for KRunner / D-Bus activation."));
    parser.addOption(bgOption);
#endif
    QCommandLineOption dataDirOption(QStringLiteral("data-dir"), i18n("Override local data directory."), QStringLiteral("path"));
    parser.addOption(dataDirOption);
#ifndef WINGMATE_LINUX_INTEGRATIONS
    QCommandLineOption selfCheckOption(QStringLiteral("self-check"),
        i18n("Open the window and the profile, then quit with status 0 if both loaded."));
    parser.addOption(selfCheckOption);
#endif
    parser.process(app);

    const bool customDataDir = parser.isSet(dataDirOption);
    const QString dataDir = customDataDir
        ? parser.value(dataDirOption)
        : QStandardPaths::writableLocation(QStandardPaths::GenericDataLocation) + QStringLiteral("/wingmate");
    QDir().mkpath(dataDir);

#ifdef WINGMATE_LINUX_INTEGRATIONS
    return runPlasmaSession(app, dataDir, customDataDir, parser.isSet(bgOption));
#else
    WingmateController controller(dataDir);
    if (parser.isSet(selfCheckOption)) {
        // Installer verification. Reports only an exit code: 1 when the QML window fails to load,
        // 2 when the core or profile fails to open, 3 when startup does not finish in time.
        QObject::connect(&controller, &WingmateController::bootstrappedChanged, &app, [&controller] {
            QCoreApplication::exit(controller.coreAvailable() && !controller.statusIsError() ? 0 : 2);
        }, Qt::QueuedConnection);
        QTimer::singleShot(std::chrono::minutes(2), &app, [] { QCoreApplication::exit(3); });
    }
    return runUi(app, controller, false, false);
#endif
}

int runUi(QApplication& app, WingmateController& controller, bool startHidden, bool hasSystemTray) {
#ifdef WINGMATE_LINUX_INTEGRATIONS
    // Settings for the wingmate-gaze service; declared before the engine so it outlives QML.
    GazeControl gaze(gazeConfigPath(), QDBusConnection::sessionBus());
#endif
    QQmlApplicationEngine engine;
    KLocalization::setupLocalizedContext(&engine);
    engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
    engine.rootContext()->setContextProperty(QStringLiteral("wingmateAboutData"), buildAboutData());
    engine.rootContext()->setContextProperty(QStringLiteral("startHidden"), startHidden);
    engine.rootContext()->setContextProperty(QStringLiteral("hasSystemTray"), hasSystemTray);
    // null where the gaze service isn't built.
#ifdef WINGMATE_LINUX_INTEGRATIONS
    engine.rootContext()->setContextProperty(QStringLiteral("gaze"), &gaze);
#else
    engine.rootContext()->setContextProperty(QStringLiteral("gaze"), QVariant::fromValue<QObject*>(nullptr));
#endif

    const QUrl url(QStringLiteral("qrc:/qt/qml/Wingmate/qml/Main.qml"));
    QObject::connect(&engine, &QQmlApplicationEngine::objectCreationFailed, &app, []() {
        QCoreApplication::exit(1);
    }, Qt::QueuedConnection);
    engine.load(url);

    QObject::connect(&controller, &WingmateController::windowActivationRequested, &engine, [&engine](const QString& activationToken) {
        if (engine.rootObjects().isEmpty()) return;
        if (auto* win = qobject_cast<QQuickWindow*>(engine.rootObjects().first())) {
#ifdef WINGMATE_LINUX_INTEGRATIONS
            if (!activationToken.isEmpty()) {
                qputenv("XDG_ACTIVATION_TOKEN", activationToken.toUtf8());
            }
#endif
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
