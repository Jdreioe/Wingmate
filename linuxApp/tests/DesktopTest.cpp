#include "CoreBridge.h"
#include "PdfExporter.h"
#include "WingmateController.h"
#ifndef WINGMATE_LINUX_INTEGRATIONS
#include "DesktopAppearance.h"
#endif

#include <KLocalizedQmlContext>
#include <KLocalizedString>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickStyle>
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
#ifndef WINGMATE_LINUX_INTEGRATIONS
    // Run the shared UI as the Windows build does. 13.5 pt stands in for Windows text size at 150%.
    void initTestCase() {
        KLocalizedString::setApplicationDomain("wingmate-kde");
        QFont large = QGuiApplication::font();
        large.setPointSizeF(13.5);
        QGuiApplication::setFont(large);
        DesktopAppearance::apply(*qApp);
    }
#endif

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
    void fluentFontKeepsWindowsTextSize() {
        QFont system(QStringLiteral("Segoe UI"));
        system.setPointSizeF(9);
        const QFont regular = DesktopAppearance::fluentFont(system, true);
        QCOMPARE(regular.pointSizeF(), 10.5);
        QCOMPARE(regular.families(), QStringList{QStringLiteral("Segoe UI Variable")});

        system.setPointSizeF(13.5);
        QCOMPARE(DesktopAppearance::fluentFont(system, false).pointSizeF(), 15.75);
        QCOMPARE(DesktopAppearance::fluentFont(system, false).family(), QStringLiteral("Segoe UI"));

        QFont pixels(QStringLiteral("Segoe UI"));
        pixels.setPixelSize(12);
        QCOMPARE(DesktopAppearance::fluentFont(pixels, false).pixelSize(), 14);
    }

    void fluentWindowsUseTheSystemTextSize() {
        QCOMPARE(QQuickStyle::name(), QStringLiteral("FluentWinUI3"));
        QCOMPARE(QGuiApplication::font().pointSizeF(), 15.75);
        QTemporaryDir profile;
        WingmateController controller(profile.path());
        QQmlApplicationEngine engine;
        QObject* window = loadMain(engine, controller);
        QVERIFY(window);

        auto* button = window->findChild<QObject*>("focusRestButton");
        QVERIFY(button);
        QCOMPARE(button->property("font").value<QFont>().pointSizeF(), 15.75);

        QMetaObject::invokeMethod(window, "openSettingsModule", Q_ARG(QVariant, QStringLiteral("display")));
        QObject* settings = nullptr;
        QTRY_VERIFY((settings = window->findChild<QObject*>("settingsView")->property("configViewItem").value<QObject*>()));
        QCOMPARE(settings->property("font").value<QFont>().pointSizeF(), 15.75);
        QMetaObject::invokeMethod(settings, "close");
    }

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
        // Speech-shaping strip Buttons and Save Audio need a voice to play.
        QVERIFY(controller.typingStripActions().isEmpty());
        auto* menu = window->findChild<QObject*>("appMenu");
        auto* saveAudio = window->findChild<QObject*>("saveAudioMenuItem");
        QVERIFY(menu && saveAudio);
        QMetaObject::invokeMethod(menu, "popup");
        QTRY_VERIFY(menu->property("opened").toBool());
        QVERIFY(!saveAudio->property("visible").toBool());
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
