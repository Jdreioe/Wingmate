#include "GazeService.h"

#include "GazeOverlay.h"

#include <QDBusMessage>
#include <QDir>
#include <QFileInfo>
#include <QGuiApplication>
#include <QScreen>
#include <QSettings>

namespace {

constexpr int InputRetryMillis = 10000;
constexpr int SessionRestartMillis = 2000;

QScreen* screenNamed(const QString& name) {
    for (QScreen* s : QGuiApplication::screens())
        if (s->name() == name) return s;
    return QGuiApplication::primaryScreen();
}

} // namespace

GazeService::GazeService(QString configPath, QString statePath, QString socketPath, QDBusConnection bus,
                         QObject* parent)
    : QObject(parent),
      m_configPath(std::move(configPath)),
      m_statePath(std::move(statePath)),
      m_bus(bus),
      m_engine(m_pointer),
      m_client(std::move(socketPath)),
      m_portal(bus) {
    m_inputRetry.setSingleShot(true);
    connect(&m_inputRetry, &QTimer::timeout, this, &GazeService::startInput);
    connect(&m_client, &TobiifreeClient::sampleReceived, &m_engine, &GazeEngine::handleSample);
    connect(&m_client, &TobiifreeClient::stateChanged, this, &GazeService::Changed);
    connect(&m_engine, &GazeEngine::restingChanged, this, &GazeService::Changed);
    connect(&m_engine, &GazeEngine::cornerTriggered, this, &GazeService::cornerTriggered);

    connect(&m_portal, &PortalInputSession::restoreTokenChanged, this, [this](const QString& token) {
        QSettings(m_statePath, QSettings::IniFormat).setValue(QStringLiteral("portal/restoreToken"), token);
    });
    connect(&m_portal, &PortalInputSession::eisReady, this, [this](int fd) {
        if (!m_pointer.connectTo(fd)) setInput(Input::Unavailable);
    });
    connect(&m_portal, &PortalInputSession::failed, this, [this](PortalInputSession::Failure failure) {
        // A refusal is respected until the person asks again; other failures are retried.
        if (failure == PortalInputSession::Failure::Refused) return setInput(Input::Refused);
        setInput(Input::Unavailable);
        m_inputRetry.start(InputRetryMillis);
    });
    const auto restart = [this] {
        if (!m_settings.enabled) return;
        setInput(Input::Requesting);
        m_inputRetry.start(SessionRestartMillis);
    };
    connect(&m_portal, &PortalInputSession::closed, this, restart);
    connect(&m_pointer, &EiPointer::disconnected, this, restart);
    connect(&m_pointer, &EiPointer::readyChanged, this, [this](bool ready) {
        if (ready) setInput(Input::Ready);
    });

    // Wingmate saves settings by replacing the file, so watch the folder.
    QDir().mkpath(QFileInfo(m_configPath).absolutePath());
    m_watcher.addPath(QFileInfo(m_configPath).absolutePath());
    connect(&m_watcher, &QFileSystemWatcher::directoryChanged, this, &GazeService::reload);
    reload();
}

GazeService::~GazeService() { delete m_overlay; }

QString GazeService::tracker() const {
    switch (m_client.state()) {
    case TobiifreeClient::State::Disabled: return QStringLiteral("disabled");
    case TobiifreeClient::State::Connecting: return QStringLiteral("connecting");
    case TobiifreeClient::State::Connected: return QStringLiteral("connected");
    case TobiifreeClient::State::GazeLost: return QStringLiteral("gazeLost");
    case TobiifreeClient::State::Incompatible: return QStringLiteral("incompatible");
    case TobiifreeClient::State::Unavailable: return QStringLiteral("unavailable");
    }
    return {};
}

QString GazeService::input() const {
    switch (m_input) {
    case Input::Disabled: return QStringLiteral("disabled");
    case Input::Requesting: return QStringLiteral("requesting");
    case Input::Ready: return QStringLiteral("ready");
    case Input::Refused: return QStringLiteral("refused");
    case Input::Unavailable: return QStringLiteral("unavailable");
    }
    return {};
}

void GazeService::SetResting(bool resting) { m_engine.setResting(resting); }

void GazeService::RequestInput() {
    if (m_settings.enabled && (m_input == Input::Refused || m_input == Input::Unavailable)) startInput();
}

void GazeService::reload() {
    const GazeSettings previous = m_settings;
    QScreen* screen = screenNamed(QSettings(m_configPath, QSettings::IniFormat).value(QStringLiteral("display")).toString());
    m_settings = screen ? readGazeSettings(m_configPath, screen->geometry().size(), screen->physicalSize().width())
                        : readGazeSettings(m_configPath, {}, 0);
    m_engine.setConfig(m_settings.config);
    m_pointer.setDisplay(screen ? QRectF(screen->geometry()) : QRectF());

    if (m_settings.enabled && (!m_overlay || m_overlay->screen() != screen)) {
        delete m_overlay;
        m_overlay = screen ? new GazeOverlay(m_engine, screen) : nullptr;
        if (m_overlay) m_overlay->show();
    } else if (!m_settings.enabled) {
        delete m_overlay;
        m_overlay = nullptr;
    }
    if (m_overlay) m_overlay->setIndicatorEnabled(m_settings.indicator);

    if (m_settings.enabled == previous.enabled && m_input != Input::Disabled) return;
    m_client.setEnabled(m_settings.enabled);
    if (m_settings.enabled) {
        startInput();
    } else {
        m_inputRetry.stop();
        m_portal.close();
        m_pointer.disconnect();
        m_engine.setResting(false);
        setInput(Input::Disabled);
    }
}

void GazeService::startInput() {
    if (!m_settings.enabled || m_pointer.ready()) return;
    setInput(Input::Requesting);
    m_portal.start(QSettings(m_statePath, QSettings::IniFormat).value(QStringLiteral("portal/restoreToken")).toString());
}

void GazeService::setInput(Input input) {
    if (m_input == input) return;
    m_input = input;
    emit Changed();
}

void GazeService::cornerTriggered(GazeCornerAction action) {
    if (action != GazeCornerAction::ShowWingmate) return;
    m_bus.call(QDBusMessage::createMethodCall(QStringLiteral("io.github.jdreioe.wingmate"), QStringLiteral("/Wingmate"),
                                              QStringLiteral("io.github.jdreioe.wingmate.App"),
                                              QStringLiteral("ShowWindow")),
               QDBus::NoBlock);
}
