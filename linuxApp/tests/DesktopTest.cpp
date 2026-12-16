#include "CoreBridge.h"
#include "WingmateController.h"

#include <KLocalizedQmlContext>
#include <KLocalizedString>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickWindow>
#include <QtTest/QtTest>

class DesktopTest : public QObject {
    Q_OBJECT

private slots:
    void restartedFolderConflictKeepsBothScreensAfterCopy() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        const auto shared = tmp.filePath(QStringLiteral("shared"));
        QVERIFY(QDir().mkpath(shared));
        const auto local = tmp.filePath(QStringLiteral("local"));
        // Open one profile at a time, just as on separate computers.
        for (bool first : {true, false}) {
            CoreBridge core(first ? local : tmp.filePath(QStringLiteral("peer")), nullptr);
            if (first) {
                QVERIFY(core.call(QStringLiteral("screens.create"), {
                    {QStringLiteral("name"), QStringLiteral("Shapes")}
                }).ok);
            }
            QVERIFY(core.call(QStringLiteral("sync.connect"), {{QStringLiteral("path"), shared}}).ok);
            const auto screens = core.call(QStringLiteral("screens.list"), {}).data.toArray();
            QCOMPARE(screens.size(), 1);
            const auto id = screens.first().toObject().value(QStringLiteral("boardSet")).toObject().value(QStringLiteral("id"));
            QVERIFY(core.call(QStringLiteral("screens.rename"), {
                {QStringLiteral("boardSetId"), id},
                {QStringLiteral("name"), first ? QStringLiteral("Local") : QStringLiteral("Shared")}
            }).ok);
            if (!first) QVERIFY(core.call(QStringLiteral("sync.refresh"), {}).ok);
        }

        WingmateController controller(local);
        controller.bootstrap();
        const auto conflicts = [&] { return controller.property("syncConflicts").toList(); };
        QTRY_COMPARE(conflicts().size(), 1);
        const auto review = conflicts().first().toMap();
        QCOMPARE(review.value(QStringLiteral("name")).toString(), QStringLiteral("Local"));
        controller.resolveConflict(review, QStringLiteral("save_remote_as_copy"));
        QTRY_COMPARE(controller.folderStatus(), QStringLiteral("Resolved"));
        QVERIFY(conflicts().isEmpty());
        QStringList names;
        for (const auto& screen : controller.screens())
            names << screen.toMap().value(QStringLiteral("boardSet")).toMap().value(QStringLiteral("name")).toString();
        names.sort();
        QCOMPARE(names, QStringList({QStringLiteral("Local"), QStringLiteral("Shared (remote copy)")}));
    }

    void workspaceShortcutsKeepTheMessage() {
        KLocalizedString::setApplicationDomain("wingmate-kde");
        QTemporaryDir profile;
        QVERIFY(profile.isValid());
        WingmateController controller(profile.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{"welcomeFlowCompleted", true}});
        QTRY_VERIFY(controller.settings().value("welcomeFlowCompleted").toBool());
        controller.editMessageText("draft");
        QTRY_VERIFY(!controller.session().value("activeText").toString().isEmpty());

        QQmlApplicationEngine engine;
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty("wingmate", &controller);
        engine.rootContext()->setContextProperty("wingmateAboutData", QVariantMap{});
        engine.rootContext()->setContextProperty("startHidden", false);
        engine.rootContext()->setContextProperty("hasSystemTray", false);
        engine.load(QUrl::fromLocalFile(QFINDTESTDATA("../qml/Main.qml")));
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().first());
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowActive(window));
        QTest::keyClick(window, Qt::Key_2, Qt::ControlModifier);
        QTRY_COMPARE(window->property("currentWorkspace").toString(), "screens");
        QTest::keyClick(window, Qt::Key_1, Qt::ControlModifier);
        QTRY_COMPARE(window->property("currentWorkspace").toString(), "typing");
        QVERIFY(controller.session().value("activeText").toString() == "draft");
    }

#ifndef WINGMATE_LINUX_INTEGRATIONS
    void compositionWithoutAudioSkipsSpeechInSwitchScanning() {
        QTemporaryDir profile;
        QVERIFY(profile.isValid());
        WingmateController controller(profile.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.addPhrase("draft", {}, {}, {}, {});
        QTRY_VERIFY(!controller.typing().value("phrases").toList().isEmpty());
        const auto phrase = controller.typing().value("phrases").toList().first().toMap();
        controller.activatePhrase(phrase.value("id").toString(), "SpeakOnly");
        QTRY_VERIFY(controller.session().value("activeText").toString().trimmed() == "draft");
        controller.speakActiveMessage();
        controller.setCallAudioEnabled(true);
        QVERIFY(!controller.callAudioBusy());
        QVERIFY(!controller.callAudioEnabled());
        QVERIFY(controller.session().value("playback").toString() != "Preparing");
        const auto groups = controller.buildTypingScanGroups({}, {}, 2);
        QVERIFY(!groups.isEmpty());
        QStringList actions;
        for (const auto& item : groups.first().toMap().value("items").toList())
            actions << item.toMap().value("action").toString();
        QVERIFY(actions.contains("hold"));
        QVERIFY(!actions.contains("speak"));
        QVERIFY(!actions.contains("pause"));
    }
#endif
};

QTEST_MAIN(DesktopTest)
#include "DesktopTest.moc"
