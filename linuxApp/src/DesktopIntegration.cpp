#include "DesktopIntegration.h"

#include <KLocalizedString>

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QProcess>
#include <QRegularExpression>
#include <QStandardPaths>
#include <QTextStream>

namespace {
QString xdgDataHome() {
    const QString env = qEnvironmentVariable("XDG_DATA_HOME");
    if (!env.isEmpty()) return env;
    return QDir::homePath() + QStringLiteral("/.local/share");
}

QString quoteDesktopExec(const QString& path) {
    QString escaped = path;
    escaped.replace(QLatin1Char('\\'), QStringLiteral("\\\\"));
    escaped.replace(QLatin1Char('"'), QStringLiteral("\\\""));
    return QLatin1Char('"') + escaped + QLatin1Char('"');
}

QString userIconPath() {
    return xdgDataHome() + QStringLiteral("/icons/hicolor/scalable/apps/io.github.jdreioe.wingmate.svg");
}

bool writeTextFile(const QString& path, const QString& content, QString* errorOut) {
    QFileInfo info(path);
    if (!QDir().mkpath(info.absolutePath())) {
        if (errorOut) *errorOut = i18n("Could not create directory: %1", info.absolutePath());
        return false;
    }
    QFile f(path);
    if (!f.open(QIODevice::WriteOnly | QIODevice::Truncate | QIODevice::Text)) {
        if (errorOut) *errorOut = i18n("Could not write file: %1", path);
        return false;
    }
    QTextStream out(&f);
    out << content;
    f.close();
    return true;
}

QString readEmbeddedTemplate(const QString& resourcePath) {
    QFile f(resourcePath);
    if (!f.open(QIODevice::ReadOnly | QIODevice::Text)) return {};
    return QString::fromUtf8(f.readAll());
}

bool fileExistsInAnyDataDir(const QString& relativePath) {
    const QStringList dirs = QStandardPaths::standardLocations(QStandardPaths::GenericDataLocation);
    for (const QString& dir : dirs) {
        if (QFile::exists(dir + QLatin1Char('/') + relativePath)) return true;
    }
    return false;
}
}

QString DesktopIntegration::applicationDesktopPath() {
    return xdgDataHome() + QStringLiteral("/applications/io.github.jdreioe.wingmate.desktop");
}

QString DesktopIntegration::krunnerPluginPath() {
    return xdgDataHome() + QStringLiteral("/krunner/dbusplugins/wingmate-krunner.desktop");
}

QString DesktopIntegration::dbusServicePath() {
    return xdgDataHome() + QStringLiteral("/dbus-1/services/io.github.jdreioe.wingmate.service");
}

bool DesktopIntegration::isKRunnerInstalled() {
    const bool hasRunner = QFile::exists(krunnerPluginPath())
        || fileExistsInAnyDataDir(QStringLiteral("krunner/dbusplugins/wingmate-krunner.desktop"));
    const bool hasDbus = QFile::exists(dbusServicePath())
        || fileExistsInAnyDataDir(QStringLiteral("dbus-1/services/io.github.jdreioe.wingmate.service"));
    return hasRunner && hasDbus;
}

bool DesktopIntegration::installAll(const QString& executablePath, QString* errorOut) {
    // Load the canonical KRunner metadata bundled from data/wingmate-krunner.desktop (single source of truth)
    const QString krunnerDesktop = readEmbeddedTemplate(QStringLiteral(":/desktop/wingmate-krunner.desktop"));
    if (krunnerDesktop.isEmpty()) {
        if (errorOut) *errorOut = i18n("Bundled KRunner metadata resource could not be read.");
        return false;
    }

    const QString quotedExe = quoteDesktopExec(executablePath);
    const QString dbusService = QStringLiteral(
        "[D-BUS Service]\n"
        "Name=io.github.jdreioe.wingmate\n"
        "Exec=%1 --background\n"
    ).arg(quotedExe);

    // Update user icon + desktop file unless a system-wide package already provides one outside xdgDataHome().
    const QString existingDesktop = QStandardPaths::locate(
        QStandardPaths::ApplicationsLocation,
        QStringLiteral("io.github.jdreioe.wingmate.desktop")
    );
    const bool isSystemPackage = !existingDesktop.isEmpty() && !existingDesktop.startsWith(xdgDataHome() + QLatin1Char('/'));
    if (!isSystemPackage) {
        QFile iconRes(QStringLiteral(":/icons/io.github.jdreioe.wingmate.svg"));
        if (iconRes.open(QIODevice::ReadOnly)) {
            writeTextFile(userIconPath(), QString::fromUtf8(iconRes.readAll()), nullptr);
        }
        QString appDesktop = readEmbeddedTemplate(QStringLiteral(":/desktop/io.github.jdreioe.wingmate.desktop"));
        if (!appDesktop.isEmpty()) {
            appDesktop.replace(QRegularExpression(QStringLiteral("^Exec=.*$"), QRegularExpression::MultilineOption),
                               QStringLiteral("Exec=") + quotedExe);
            appDesktop.replace(QStringLiteral("[Desktop Entry]\n"),
                               QStringLiteral("[Desktop Entry]\n# Managed-By: wingmate-kde-app\n"));
            writeTextFile(applicationDesktopPath(), appDesktop, nullptr);
        }
    }

    // Clean up any stale legacy Wingmate .desktop entry pointing to a removed binary
    const QString legacyDesktopPath = xdgDataHome() + QStringLiteral("/applications/com.hojmoseit.wingmate.desktop");
    if (QFile::exists(legacyDesktopPath)) {
        QFile legacyFile(legacyDesktopPath);
        if (legacyFile.open(QIODevice::ReadOnly | QIODevice::Text)) {
            const QString legacyText = QString::fromUtf8(legacyFile.readAll());
            legacyFile.close();
            static const QRegularExpression execRe(QStringLiteral("^Exec=\"?([^\"\\n\\r]+)"), QRegularExpression::MultilineOption);
            const QRegularExpressionMatch m = execRe.match(legacyText);
            if (m.hasMatch()) {
                const QString targetExe = m.captured(1).trimmed().section(QLatin1Char(' '), 0, 0);
                if (!targetExe.isEmpty() && !QFile::exists(targetExe) && QStandardPaths::findExecutable(targetExe).isEmpty()) {
                    QFile::remove(legacyDesktopPath);
                }
            }
        }
    }

    if (!writeTextFile(krunnerPluginPath(), krunnerDesktop, errorOut)) return false;
    if (!writeTextFile(dbusServicePath(), dbusService, errorOut)) return false;

    const QString kbuild = QStandardPaths::findExecutable(QStringLiteral("kbuildsycoca6"));
    if (!kbuild.isEmpty()) {
        QProcess::startDetached(kbuild, {QStringLiteral("--noincremental")});
    }
    const QString kquit = QStandardPaths::findExecutable(QStringLiteral("kquitapp6"));
    if (!kquit.isEmpty()) {
        QProcess::startDetached(kquit, {QStringLiteral("krunner")});
    }
    return true;
}

bool DesktopIntegration::uninstallAll() {
    QFile::remove(krunnerPluginPath());
    QFile::remove(dbusServicePath());
    // Only remove the user desktop file & icon if created by this app (never delete script-installed launchers)
    QFile f(applicationDesktopPath());
    if (f.open(QIODevice::ReadOnly | QIODevice::Text)) {
        const QString content = QString::fromUtf8(f.readAll());
        f.close();
        if (content.contains(QStringLiteral("# Managed-By: wingmate-kde-app"))) {
            QFile::remove(applicationDesktopPath());
            QFile::remove(userIconPath());
        }
    }
    const QString kbuild = QStandardPaths::findExecutable(QStringLiteral("kbuildsycoca6"));
    if (!kbuild.isEmpty()) {
        QProcess::startDetached(kbuild, {QStringLiteral("--noincremental")});
    }
    return true;
}
