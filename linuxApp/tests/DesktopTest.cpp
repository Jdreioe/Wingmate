#include "WingmateController.h"

#include <KLocalizedQmlContext>
#include <KLocalizedString>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickWindow>
#include <QtTest/QtTest>

class DesktopTest : public QObject {
    Q_OBJECT

    // Loads the shared UI on a fresh profile after onboarding; returns the window or nullptr.
    static QObject* loadMain(QQmlApplicationEngine& engine, WingmateController& controller) {
        controller.bootstrap();
        if (!QTest::qWaitFor([&] { return controller.bootstrapped(); })) return nullptr;
        controller.updateSettings({{"welcomeFlowCompleted", true}});
        if (!QTest::qWaitFor([&] { return controller.settings().value("welcomeFlowCompleted").toBool(); })) return nullptr;
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty("wingmate", &controller);
        engine.rootContext()->setContextProperty("wingmateAboutData", QVariantMap{});
        engine.rootContext()->setContextProperty("startHidden", false);
        engine.rootContext()->setContextProperty("hasSystemTray", false);
        engine.load(QUrl::fromLocalFile(QFINDTESTDATA("../qml/Main.qml")));
        return engine.rootObjects().isEmpty() ? nullptr : engine.rootObjects().first();
    }

private slots:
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
    void messageBarOffersNoSpeechWithoutAudio() {
        QTemporaryDir profile;
        WingmateController controller(profile.path());
        QQmlApplicationEngine engine;
        QObject* window = loadMain(engine, controller);
        QVERIFY(window);
        QTRY_VERIFY(window->property("activeMessageBarActions").toStringList().contains("hold"));
        const QStringList actions = window->property("activeMessageBarActions").toStringList();
        QVERIFY(!actions.contains("speak"));
        QVERIFY(!actions.contains("pause"));
    }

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
