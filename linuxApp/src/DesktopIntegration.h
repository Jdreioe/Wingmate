#pragma once

#include <QString>

class DesktopIntegration {
public:
    static QString applicationDesktopPath();
    static QString krunnerPluginPath();
    static QString dbusServicePath();

    static bool isKRunnerInstalled();
    static bool installAll(const QString& executablePath, QString* errorOut = nullptr);
    static bool uninstallAll();
};
