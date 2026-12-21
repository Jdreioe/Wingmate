#include "TobiifreeClient.h"

#include <QStandardPaths>

#include <algorithm>

TobiifreeClient::TobiifreeClient(QString socketPath, QObject* parent)
    : QObject(parent), m_socketPath(std::move(socketPath)) {
    m_clock.start();
    m_retry.setSingleShot(true);
    m_gazeLost.setSingleShot(true);
    m_gazeLost.setInterval(GazeLostAfterMillis);
    connect(&m_retry, &QTimer::timeout, this, &TobiifreeClient::connectNow);
    connect(&m_gazeLost, &QTimer::timeout, this, [this] {
        if (m_state == State::Connected) setState(State::GazeLost);
    });
    connect(&m_socket, &QLocalSocket::connected, this, [this] {
        m_retryMillis = FirstRetryMillis;
        m_decoder.reset();
        m_socket.write(GazeFrameDecoder::subscribeCommand());
        // Stay Incompatible until a frame proves the upgraded daemon is compatible.
        if (m_state != State::Incompatible) setState(State::GazeLost);
        m_gazeLost.stop();
    });
    connect(&m_socket, &QLocalSocket::readyRead, this, &TobiifreeClient::readFrames);
    // Covers a refused connection, a daemon that exits and an abort.
    connect(&m_socket, &QLocalSocket::stateChanged, this, [this](QLocalSocket::LocalSocketState state) {
        if (state == QLocalSocket::UnconnectedState) handleDisconnected();
    });
}

TobiifreeClient::~TobiifreeClient() {
    // The socket outlives the timers during member destruction; keep it from calling back.
    m_socket.disconnect(this);
    m_socket.abort();
}

QString TobiifreeClient::defaultSocketPath() {
    return QStandardPaths::writableLocation(QStandardPaths::RuntimeLocation) + QStringLiteral("/tobiifreed/gaze.sock");
}

void TobiifreeClient::setEnabled(bool enabled) {
    if (m_enabled == enabled) return;
    m_enabled = enabled;
    m_retry.stop();
    m_gazeLost.stop();
    m_retryMillis = FirstRetryMillis;
    if (!enabled) {
        m_socket.abort();
        setState(State::Disabled);
        return;
    }
    setState(State::Connecting);
    connectNow();
}

void TobiifreeClient::connectNow() {
    if (!m_enabled || m_socket.state() != QLocalSocket::UnconnectedState) return;
    m_socket.connectToServer(m_socketPath, QIODevice::ReadWrite);
}

void TobiifreeClient::scheduleRetry() {
    if (!m_enabled || m_retry.isActive()) return;
    m_retry.start(m_retryMillis);
    m_retryMillis = std::min(m_retryMillis * 2, MaxRetryMillis);
}

void TobiifreeClient::readFrames() {
    QList<GazeSample> samples;
    if (m_decoder.feed(m_socket.readAll(), samples) == GazeFrameDecoder::Status::Incompatible) {
        setState(State::Incompatible);
        // Retrying quickly cannot help until the daemon changes.
        m_retryMillis = MaxRetryMillis;
        m_socket.abort();
        return;
    }
    const qint64 now = m_clock.elapsed();
    for (const GazeSample& sample : samples) {
        if (sample.valid) {
            setState(State::Connected);
            m_gazeLost.start();
        } else if (m_state == State::Incompatible) {
            // A well-formed frame proves the daemon is compatible again.
            setState(State::GazeLost);
        }
        emit sampleReceived(sample, now);
    }
}

void TobiifreeClient::handleDisconnected() {
    m_gazeLost.stop();
    if (!m_enabled) return;
    if (m_state != State::Incompatible) setState(State::Unavailable);
    scheduleRetry();
}

void TobiifreeClient::setState(State state) {
    if (m_state == state) return;
    m_state = state;
    emit stateChanged(state);
}
