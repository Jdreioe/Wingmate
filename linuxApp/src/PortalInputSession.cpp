#include "PortalInputSession.h"

#include <QDBusMessage>
#include <QDBusObjectPath>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QDBusUnixFileDescriptor>

#include <unistd.h>

namespace {

const QString PortalService = QStringLiteral("org.freedesktop.portal.Desktop");
const QString PortalPath = QStringLiteral("/org/freedesktop/portal/desktop");
const QString RemoteDesktop = QStringLiteral("org.freedesktop.portal.RemoteDesktop");
const QString RequestInterface = QStringLiteral("org.freedesktop.portal.Request");
const QString SessionInterface = QStringLiteral("org.freedesktop.portal.Session");

constexpr uint PointerDevice = 2;
// Keep the grant until the person revokes it.
constexpr uint PersistUntilRevoked = 2;
constexpr uint ResponseCancelled = 1;

} // namespace

PortalInputSession::PortalInputSession(QDBusConnection bus, QObject* parent)
    : QObject(parent), m_bus(std::move(bus)) {}

PortalInputSession::~PortalInputSession() { close(); }

void PortalInputSession::start(const QString& restoreToken) {
    close();
    m_restoreToken = restoreToken;
    request(Step::CreateSession, QStringLiteral("CreateSession"), {},
            {{QStringLiteral("session_handle_token"), nextToken()}});
}

void PortalInputSession::close() {
    if (!m_requestPath.isEmpty()) {
        m_bus.disconnect(PortalService, m_requestPath, RequestInterface, QStringLiteral("Response"), this,
                         SLOT(onResponse(uint, QVariantMap)));
    }
    if (!m_session.isEmpty()) {
        m_bus.disconnect(PortalService, m_session, SessionInterface, QStringLiteral("Closed"), this,
                         SLOT(onSessionClosed()));
        m_bus.call(QDBusMessage::createMethodCall(PortalService, m_session, SessionInterface, QStringLiteral("Close")),
                   QDBus::NoBlock);
    }
    m_requestPath.clear();
    m_session.clear();
    m_step = Step::Idle;
}

void PortalInputSession::request(Step step, const QString& method, QVariantList args, QVariantMap options) {
    // Subscribe before calling, at the path the portal derives from our name and token, so a
    // fast response cannot be missed.
    const QString token = nextToken();
    QString sender = m_bus.baseService().mid(1);
    sender.replace(QLatin1Char('.'), QLatin1Char('_'));
    if (!m_requestPath.isEmpty()) {
        m_bus.disconnect(PortalService, m_requestPath, RequestInterface, QStringLiteral("Response"), this,
                         SLOT(onResponse(uint, QVariantMap)));
    }
    m_requestPath = QStringLiteral("/org/freedesktop/portal/desktop/request/%1/%2").arg(sender, token);
    m_bus.connect(PortalService, m_requestPath, RequestInterface, QStringLiteral("Response"), this,
                  SLOT(onResponse(uint, QVariantMap)));
    m_step = step;

    options.insert(QStringLiteral("handle_token"), token);
    QDBusMessage call = QDBusMessage::createMethodCall(PortalService, PortalPath, RemoteDesktop, method);
    args.append(options);
    call.setArguments(args);
    auto* watcher = new QDBusPendingCallWatcher(m_bus.asyncCall(call), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this, step](QDBusPendingCallWatcher* w) {
        w->deleteLater();
        if (w->isError() && m_step == step) fail(Failure::Unavailable);
    });
}

void PortalInputSession::onResponse(uint response, const QVariantMap& results) {
    const Step step = m_step;
    if (step == Step::Idle) return;
    if (response != 0) {
        fail(response == ResponseCancelled ? Failure::Refused : Failure::Unavailable);
        return;
    }
    switch (step) {
    case Step::CreateSession:
        m_session = results.value(QStringLiteral("session_handle")).toString();
        if (m_session.isEmpty()) return fail(Failure::Unavailable);
        m_bus.connect(PortalService, m_session, SessionInterface, QStringLiteral("Closed"), this,
                      SLOT(onSessionClosed()));
        {
            QVariantMap options{{QStringLiteral("types"), PointerDevice},
                                {QStringLiteral("persist_mode"), PersistUntilRevoked}};
            if (!m_restoreToken.isEmpty()) options.insert(QStringLiteral("restore_token"), m_restoreToken);
            request(Step::SelectDevices, QStringLiteral("SelectDevices"), {QVariant::fromValue(QDBusObjectPath(m_session))},
                    options);
        }
        break;
    case Step::SelectDevices:
        request(Step::Start, QStringLiteral("Start"),
                {QVariant::fromValue(QDBusObjectPath(m_session)), QString()}, {});
        break;
    case Step::Start: {
        const QString token = results.value(QStringLiteral("restore_token")).toString();
        if (!token.isEmpty() && token != m_restoreToken) {
            m_restoreToken = token;
            emit restoreTokenChanged(token);
        }
        m_step = Step::Idle;
        connectToEis();
        break;
    }
    case Step::Idle:
        break;
    }
}

void PortalInputSession::connectToEis() {
    QDBusMessage call = QDBusMessage::createMethodCall(PortalService, PortalPath, RemoteDesktop,
                                                      QStringLiteral("ConnectToEIS"));
    call.setArguments({QVariant::fromValue(QDBusObjectPath(m_session)), QVariantMap()});
    auto* watcher = new QDBusPendingCallWatcher(m_bus.asyncCall(call), this);
    connect(watcher, &QDBusPendingCallWatcher::finished, this, [this](QDBusPendingCallWatcher* w) {
        w->deleteLater();
        const QDBusPendingReply<QDBusUnixFileDescriptor> reply = *w;
        if (reply.isError() || !reply.value().isValid()) return fail(Failure::Unavailable);
        // QDBusUnixFileDescriptor closes its own copy.
        const int fd = ::dup(reply.value().fileDescriptor());
        if (fd < 0) return fail(Failure::Unavailable);
        emit eisReady(fd);
    });
}

void PortalInputSession::onSessionClosed() {
    m_session.clear();
    close();
    emit closed();
}

void PortalInputSession::fail(Failure failure) {
    close();
    emit failed(failure);
}

QString PortalInputSession::nextToken() { return QStringLiteral("wingmate_gaze_%1").arg(++m_tokenCounter); }
