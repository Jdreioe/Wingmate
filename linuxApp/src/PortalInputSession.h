#pragma once

#include <QDBusConnection>
#include <QObject>
#include <QVariantMap>

// Asks the desktop portal for permission to move the pointer and click, then hands over an
// EIS socket for libei. The consent is persisted with a restore token, so the person grants
// it once rather than on every start.
class PortalInputSession : public QObject {
    Q_OBJECT
public:
    enum class Failure {
        // The person declined the permission dialog.
        Refused,
        // No portal, an old portal without ConnectToEIS, or another portal error.
        Unavailable,
    };
    Q_ENUM(Failure)

    explicit PortalInputSession(QDBusConnection bus, QObject* parent = nullptr);
    ~PortalInputSession() override;

    // Starts a session, reusing `restoreToken` from an earlier grant when there is one.
    void start(const QString& restoreToken);
    void close();

signals:
    // The caller owns `fd`.
    void eisReady(int fd);
    void failed(PortalInputSession::Failure failure);
    // Save this and pass it to the next start() to skip the dialog.
    void restoreTokenChanged(const QString& token);
    // The compositor or the person ended the session.
    void closed();

private slots:
    void onResponse(uint response, const QVariantMap& results);
    void onSessionClosed();

private:
    enum class Step { Idle, CreateSession, SelectDevices, Start };
    void request(Step step, const QString& method, QVariantList args, QVariantMap options);
    void connectToEis();
    void fail(Failure failure);
    QString nextToken();

    QDBusConnection m_bus;
    Step m_step = Step::Idle;
    QString m_requestPath;
    QString m_session;
    QString m_restoreToken;
    int m_tokenCounter = 0;
};
