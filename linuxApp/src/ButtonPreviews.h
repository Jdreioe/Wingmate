#pragma once

#include <QProcess>
#include <QSettings>
#include <QTimer>
#include <QStringList>

class AudioSpeechEngine;

// Exploration owns only its own processes. It never submits a speech request to the core.
class ButtonPreviews : public QObject {
    Q_OBJECT
    Q_PROPERTY(QStringList outputs READ outputs NOTIFY changed)
    Q_PROPERTY(int selected READ selected NOTIFY changed)
    Q_PROPERTY(QString warning READ warning NOTIFY warningChanged)
public:
    ButtonPreviews(const QString& dataDir, AudioSpeechEngine& speech);
    ~ButtonPreviews() override;
    QStringList outputs() const;
    int selected() const;
    QString warning() const { return m_warning; }
    Q_INVOKABLE void refresh();
    Q_INVOKABLE void selectOutput(int index);
    Q_INVOKABLE void explore(QObject* tile, const QString& text, const QString& language);
    Q_INVOKABLE void leave(QObject* tile);
    Q_INVOKABLE void cancel();

signals:
    void changed();
    void warningChanged();

private:
    struct Output {
        QString key;
        QString label;
        QString serial;
        bool operator==(const Output&) const = default;
    };
    void updateOutputs(const QByteArray& json);
    void setWarning(const QString& message);
    void play();
    AudioSpeechEngine& m_speech;
    QSettings m_settings;
    QString m_key;
    QList<Output> m_outputs;
    QString m_warning;
    QProcess m_list;
    QProcess m_events;
    bool m_refreshPending = false;
    QTimer m_delay;
    QTimer m_timeout;
    QObject* m_tile = nullptr;
    QString m_text;
    QString m_language;
    QProcess* m_process = nullptr;
};
