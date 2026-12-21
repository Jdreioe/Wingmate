#pragma once

#include <QDBusAbstractAdaptor>
#include <QDBusArgument>
#include <QDBusMessage>
#include <QDBusMetaType>
#include <QHash>
#include <QList>
#include <QMetaType>
#include <QPair>
#include <QString>
#include <QVariantMap>
#include <functional>

class WingmateController;

struct KRunnerRemoteAction {
    QString id;
    QString text;
    QString iconName;
};
using KRunnerRemoteActions = QList<KRunnerRemoteAction>;

struct KRunnerRemoteMatch {
    QString id;
    QString text;
    QString iconName;
    int type = 100;
    double relevance = 0.8;
    QVariantMap properties;
};
using KRunnerRemoteMatches = QList<KRunnerRemoteMatch>;

Q_DECLARE_METATYPE(KRunnerRemoteAction)
Q_DECLARE_METATYPE(KRunnerRemoteActions)
Q_DECLARE_METATYPE(KRunnerRemoteMatch)
Q_DECLARE_METATYPE(KRunnerRemoteMatches)

QDBusArgument& operator<<(QDBusArgument& arg, const KRunnerRemoteAction& action);
const QDBusArgument& operator>>(const QDBusArgument& arg, KRunnerRemoteAction& action);
QDBusArgument& operator<<(QDBusArgument& arg, const KRunnerRemoteMatch& match);
const QDBusArgument& operator>>(const QDBusArgument& arg, KRunnerRemoteMatch& match);

class KRunnerAdaptor : public QDBusAbstractAdaptor {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface", "org.kde.krunner1")
public:
    explicit KRunnerAdaptor(WingmateController* controller, QObject* dbusParent = nullptr);
    static void registerDBusMetaTypes();
    void matchAsync(const QString& query, std::function<void(const KRunnerRemoteMatches&)> onDone);

public slots:
    KRunnerRemoteActions Actions();
    KRunnerRemoteMatches Match(const QString& query, const QDBusMessage& message);
    void SetActivationToken(const QString& token);
    void Run(const QString& matchId, const QString& actionId);
    void Teardown() {}

private:
    WingmateController* m_controller;
    QHash<QString, QPair<QString, QString>> m_lastMatches;
    QStringList m_matchInsertOrder;
    QString m_activationToken;
    quint64 m_queryGen = 0;
};
