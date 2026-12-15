#pragma once

#include <QDBusAbstractAdaptor>
#include <QString>

class WingmateController;

class AppDBusAdaptor : public QDBusAbstractAdaptor {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface", "io.github.jdreioe.wingmate.App")
public:
    explicit AppDBusAdaptor(WingmateController* controller, QObject* dbusParent = nullptr);

public slots:
    void Speak(const QString& text);
    void ShowWindow();
    void ShowWindowWithToken(const QString& activationToken);
    void ToggleCallAudio();
    void SwapHeldMessage();
    void OpenPartnerDisplay();

private:
    WingmateController* m_controller = nullptr;
};
