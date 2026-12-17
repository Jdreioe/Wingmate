#pragma once

#include "GazeProtocol.h"

#include <QElapsedTimer>
#include <QLocalSocket>
#include <QObject>
#include <QTimer>

// Connects to a running tobiifreed daemon over its Unix socket and streams gaze samples.
// The daemon owns the USB tracker and serves several clients, so Wingmate never takes
// exclusive device access. Reconnects with bounded backoff when the daemon goes away.
class TobiifreeClient : public QObject {
    Q_OBJECT
public:
    enum class State {
        Disabled,
        Connecting,
        // Receiving valid gaze.
        Connected,
        // Connected, but no valid gaze for a while (eyes not detected or looking away).
        GazeLost,
        // The daemon speaks a protocol Wingmate cannot trust; retried slowly in case it is upgraded.
        Incompatible,
        // No daemon at the socket; retried with backoff.
        Unavailable,
    };
    Q_ENUM(State)

    // How long without a valid sample before a connected stream reports GazeLost.
    static constexpr int GazeLostAfterMillis = 1000;
    static constexpr int FirstRetryMillis = 250;
    static constexpr int MaxRetryMillis = 5000;

    explicit TobiifreeClient(QString socketPath, QObject* parent = nullptr);
    ~TobiifreeClient() override;

    // $XDG_RUNTIME_DIR/tobiifreed/gaze.sock
    static QString defaultSocketPath();

    State state() const { return m_state; }
    void setEnabled(bool enabled);

signals:
    void stateChanged(TobiifreeClient::State state);
    // `receivedMillis` is a monotonic local clock shared by all samples from this client.
    void sampleReceived(const GazeSample& sample, qint64 receivedMillis);

private:
    void connectNow();
    void scheduleRetry();
    void readFrames();
    void handleDisconnected();
    void setState(State state);

    QString m_socketPath;
    QLocalSocket m_socket;
    GazeFrameDecoder m_decoder;
    QTimer m_retry;
    QTimer m_gazeLost;
    QElapsedTimer m_clock;
    int m_retryMillis = FirstRetryMillis;
    bool m_enabled = false;
    State m_state = State::Disabled;
};
