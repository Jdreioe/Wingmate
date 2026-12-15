#pragma once

#include <QObject>
#include <QProcess>
#include <QTimer>

// Each editor owns its recorder. A take stays in memory until the editor saves it.
class PersonalRecorder : public QObject {
    Q_OBJECT
    Q_PROPERTY(bool capturing READ capturing NOTIFY changed)
    Q_PROPERTY(bool previewing READ previewing NOTIFY changed)
public:
    explicit PersonalRecorder(QObject* parent);
    ~PersonalRecorder() override;
    bool capturing() const { return m_mode == Resolving || m_mode == Recording; }
    bool previewing() const { return m_mode == Preview; }
    Q_INVOKABLE void start();
    Q_INVOKABLE void stop();
    Q_INVOKABLE void cancel();
    Q_INVOKABLE void preview(const QString& take, const QString& savedPath);

signals:
    void changed();
    void ready(const QString& take);
    void failed(const QString& message);

private:
    enum Mode { Idle, Resolving, Recording, Preview };
    void fail();
    void finished(int code, QProcess::ExitStatus status);
    Mode m_mode = Idle;
    QProcess m_process;
    QTimer m_timeout;
    QByteArray m_samples;
};
