#include "PdfExporter.h"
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

#ifdef WINGMATE_LINUX_INTEGRATIONS
    void offlinePictogramsRenderAndPrint() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        AudioSpeechEngine audio;
        QJsonObject screen;
        {
            CoreBridge core(tmp.path(), &audio);
            screen = core.call("screens.create", {{"name", "Sample"}, {"rows", 1}, {"columns", 1}})
                         .data.toObject().value("boardSet").toObject();
            QVERIFY(core.call("screens.upsertButton", {
                {"boardId", screen.value("rootBoardId")}, {"label", "Tile"},
                {"imageUrl", "https://static.arasaac.org/pictograms/42/42_300.png"}
            }).ok);
            QVERIFY(core.call("phrases.add", {{"text", "Sample"}, {"imageUrl", "https://api.arasaac.org/api/pictograms/42?download=false&resolution=500"}}).ok);
        }
        // Seed the existing single-symbol cache for ID 42 without contacting ARASAAC.
        QImage sample(32, 32, QImage::Format_RGB32);
        sample.fill(Qt::green);
        QVERIFY(sample.save(tmp.filePath("media/sym-a6cb5bd4f19405df74367fd0f2fdb4bc.png")));
        CoreBridge restarted(tmp.path(), &audio);
        const auto snapshot = restarted.call("screens.snapshot", {{"boardId", screen.value("rootBoardId")}});
        const auto typing = restarted.call("typing.state");
        for (const auto& items : {snapshot.data.toObject().value("cells"), typing.data.toObject().value("phrases")}) {
            const auto url = items.toArray().first().toObject().value("imageUrl").toString();
            const QImage rendered(QUrl(url).toLocalFile());
            QVERIFY(!rendered.isNull());
            QCOMPARE(rendered.pixelColor(0, 0), QColor(Qt::green));
        }
        const auto pages = restarted.call("screens.printPages", {{"boardSetId", screen.value("id")}});
        QFile pdf(tmp.filePath("offline.pdf"));
        QVERIFY(PdfExporter::exportScreenToPdf("Sample", pages.data.toArray(), pdf.fileName()));
        QVERIFY(pdf.open(QIODevice::ReadOnly));
        QVERIFY(pdf.readAll().contains("/Subtype /Image"));
    }
#else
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
