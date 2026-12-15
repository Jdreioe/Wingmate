#pragma once

#include <QString>

class QApplication;
class WingmateController;

int runUi(QApplication& app, WingmateController& controller, bool startHidden, bool hasSystemTray);
#ifdef WINGMATE_LINUX_INTEGRATIONS
int runPlasmaSession(QApplication& app, const QString& dataDir, bool customDataDir, bool background);
#endif
