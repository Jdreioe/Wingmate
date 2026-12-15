#include <KLocalizedQmlContext>
#include <KLocalizedString>
#include <QtTest/QtTest>
#include <QFileInfo>
#include <QGuiApplication>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickItem>
#include <QQuickWindow>
#include <QTemporaryDir>
#include <QWindow>

#include "AudioSpeechEngine.h"
#include "CoreBridge.h"
#include "KRunnerAdaptor.h"
#include "PdfExporter.h"
#include "WingmateController.h"

class WingmateKdeTest : public QObject {
    Q_OBJECT

    static void loadMainWindow(QQmlApplicationEngine& engine, WingmateController& controller, bool startHidden = false) {
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmateAboutData"), QVariantMap{});
        engine.rootContext()->setContextProperty(QStringLiteral("startHidden"), startHidden);
        engine.rootContext()->setContextProperty(QStringLiteral("hasSystemTray"), false);
        engine.load(QUrl::fromLocalFile(QFileInfo(QString::fromUtf8(__FILE__)).absolutePath() + QStringLiteral("/../qml/Main.qml")));
    }

    static QObject* findNamed(QObject* root, const QString& name) {
        if (!root) return nullptr;
        if (root->objectName() == name) return root;
        return root->findChild<QObject*>(name, Qt::FindChildrenRecursively);
    }

    static QObject* findNamedAnywhere(const QString& name) {
        const QList<QWindow*> windows = QGuiApplication::topLevelWindows();
        for (QWindow* window : windows) {
            if (QObject* found = findNamed(window, name)) return found;
        }
        return nullptr;
    }

    static QString screenName(const WingmateController& controller, const QString& screenId) {
        for (const QVariant& screen : controller.screens()) {
            const QVariantMap boardSet = screen.toMap().value(QStringLiteral("boardSet")).toMap();
            if (boardSet.value(QStringLiteral("id")).toString() == screenId) {
                return boardSet.value(QStringLiteral("name")).toString();
            }
        }
        return {};
    }

    static bool listsScreen(const WingmateController& controller, const QString& screenId) {
        for (const QVariant& screen : controller.screens()) {
            const QVariantMap boardSet = screen.toMap().value(QStringLiteral("boardSet")).toMap();
            if (boardSet.value(QStringLiteral("id")).toString() == screenId) return true;
        }
        return false;
    }

private slots:
    void initTestCase() {
        KLocalizedString::setApplicationDomain("wingmate-kde");
    }

    void coreBridgeRoundTripAndKRunnerMatches() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        AudioSpeechEngine audio;
        CoreBridge core(tmp.path(), &audio);
        QVERIFY(core.isValid());

        // Add phrase & verify KRunner finds it alongside direct `say`
        const auto addRes = core.call(QStringLiteral("phrases.add"), {
            {QStringLiteral("text"), QStringLiteral("Can I have a coffee please?")}
        });
        QVERIFY2(addRes.ok, qPrintable(addRes.errorMessage));

        const auto sayMatches = core.call(QStringLiteral("krunner.query"), {
            {QStringLiteral("query"), QStringLiteral("say good morning")}
        });
        QVERIFY(sayMatches.ok);
        QVERIFY(!sayMatches.data.toArray().isEmpty());
        QCOMPARE(sayMatches.data.toArray().first().toObject().value(QStringLiteral("actionKind")).toString(), QStringLiteral("speak"));

        // Bare query must NOT leak Phrases/History in KRunner
        const auto bareMatches = core.call(QStringLiteral("krunner.query"), {
            {QStringLiteral("query"), QStringLiteral("coffee")}
        });
        QVERIFY(bareMatches.ok);
        QVERIFY(bareMatches.data.toArray().isEmpty());

        // Explicit `wm ` prefix finds Phrases directly (first match is the phrase, not a synthetic `speak` entry)
        const auto phraseMatches = core.call(QStringLiteral("krunner.query"), {
            {QStringLiteral("query"), QStringLiteral("wm coffee")}
        });
        QVERIFY(phraseMatches.ok);
        const QJsonArray arr = phraseMatches.data.toArray();
        QVERIFY(!arr.isEmpty());
        QCOMPARE(arr.first().toObject().value(QStringLiteral("actionKind")).toString(), QStringLiteral("phrase"));
    }

    void audioSpeechEngineOrdersRequestsAndRejectsMissingFiles() {
        AudioSpeechEngine audio;
        QVERIFY(!audio.playAudioFile(QStringLiteral("/nonexistent/wingmate_missing_audio.wav")));

        // After cancelling up to r2, stale requestId r1 must be ignored
        const quint64 r1 = audio.nextSpeechRequestId();
        const quint64 r2 = audio.nextSpeechRequestId();
        QVERIFY(r2 > r1);
        audio.cancelSpeechUpTo(r2);
        audio.setThreadSpeechRequestId(r1);
        audio.speakSystem(QStringLiteral("ignored stale"), QString(), QStringLiteral("en"), 1.0, 1.0);
        audio.setThreadSpeechRequestId(0);
        QVERIFY(!audio.isPlaying());
    }

    void shrinkGridCheckHonorsSpannedCells() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());

        QString createdSetId;
        QString createdBoardId;
        QObject::connect(&controller, &WingmateController::screenCreated,
                         &controller, [&](const QString& sid, const QString& bid) {
            createdSetId = sid;
            createdBoardId = bid;
            controller.openScreen(sid, bid);
        });
        controller.createScreen(QStringLiteral("Span Test"), 4, 4, QStringLiteral("Home"));
        QTRY_VERIFY(!createdBoardId.isEmpty() && controller.activeBoardId() == createdBoardId);

        QVariantMap btn;
        btn[QStringLiteral("boardId")] = controller.activeBoardId();
        btn[QStringLiteral("row")] = 1;
        btn[QStringLiteral("col")] = 1;
        btn[QStringLiteral("label")] = QStringLiteral("Wide");
        btn[QStringLiteral("rowSpan")] = 2;
        btn[QStringLiteral("columnSpan")] = 2;
        controller.upsertButtonMap(btn);
        QTRY_VERIFY(!controller.activeBoardSnapshot().value(QStringLiteral("cells")).toList().isEmpty());

        // Cell occupies rows [1..2] and cols [1..2]; shrinking to 2x4 or 4x2 must report data loss!
        QVERIFY(!controller.canShrinkPageWithoutDataLoss(2, 4));
        QVERIFY(!controller.canShrinkPageWithoutDataLoss(4, 2));
        QVERIFY(controller.canShrinkPageWithoutDataLoss(3, 3));
    }

    void krunnerAdaptorExposesActionsAndMatches() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        KRunnerAdaptor adaptor(&controller);

        const auto actions = adaptor.Actions();
        QVERIFY(actions.size() >= 2);

        bool completed = false;
        KRunnerRemoteMatches matches;
        adaptor.matchAsync(QStringLiteral("say hello plasma"), [&](const KRunnerRemoteMatches& out) {
            matches = out;
            completed = true;
        });
        QTRY_VERIFY(completed);
        QVERIFY(!matches.isEmpty());
        QVERIFY(matches.first().text.contains(QStringLiteral("hello plasma")));
    }

    void photoIsPrivateAndUsableAfterTheOriginalIsGone() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());

        const QString path = tmp.filePath(QStringLiteral("source photo.png"));
        QImage photo(1024, 640, QImage::Format_RGB32);
        photo.fill(Qt::green);
        photo.setText(QStringLiteral("Description"), QStringLiteral("unrelated metadata"));
        QVERIFY(photo.save(path));

        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        controller.addPhrase(QStringLiteral("Photo"), {}, {}, {}, {});
        const auto firstPhrase = [&] { return controller.typing().value(QStringLiteral("phrases")).toList().value(0).toMap(); };
        QTRY_VERIFY(!firstPhrase().isEmpty());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* page = engine.rootObjects().first()->property("activePage").value<QObject*>();
        QVERIFY(page);
        auto* editor = page->findChild<QObject*>(QStringLiteral("phraseEditor"));
        QVERIFY(editor);
        auto* picker = editor->findChild<QObject*>(QStringLiteral("phrasePhotoPicker"));
        QVERIFY(picker);
        QVERIFY(QMetaObject::invokeMethod(editor, "openForEdit", Q_ARG(QVariant, firstPhrase())));
        QTRY_VERIFY(editor->property("opened").toBool());
        QVERIFY(QMetaObject::invokeMethod(picker, "prepare", Q_ARG(QVariant, QUrl::fromLocalFile(path))));
        QTRY_VERIFY(editor->property("currentImageUrl").toString().startsWith(QStringLiteral("data:image/png;base64,")));
        QVERIFY(QFile::remove(path));
        QVERIFY(QMetaObject::invokeMethod(editor, "accept"));
        QTRY_VERIFY(firstPhrase().value(QStringLiteral("imageUrl")).toUrl().isLocalFile());
        const auto phrase = firstPhrase();
        const auto saved = phrase.value(QStringLiteral("imageUrl")).toUrl().toLocalFile();
        QVERIFY(saved.startsWith(tmp.filePath(QStringLiteral("media/"))));
        QVERIFY(!(QFileInfo(saved).permissions() & (QFile::ReadGroup | QFile::ReadOther)));
        const QImage copy(saved);
        QCOMPARE(copy.size(), QSize(512, 320));
        QCOMPARE(copy.pixelColor(0, 0), QColor(Qt::green));
        QVERIFY(copy.textKeys().isEmpty());

        QSignalSpy ready(&controller, &WingmateController::photoPrepared);
        controller.preparePhoto(QUrl::fromLocalFile(path));
        QTRY_COMPARE(ready.size(), 1);
        QVERIFY(ready.first().at(1).toString().isEmpty());
    }

    void hiddenPhraseIsOnlyInEditModeAndCannotRunFromStaleKRunnerMatch() {
        QTemporaryDir tmp;
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        controller.addPhrase(QStringLiteral("Example"), {}, {}, {}, {});
        QTRY_COMPARE(controller.typing().value(QStringLiteral("phrases")).toList().size(), 1);
        const auto id = controller.typing().value(QStringLiteral("phrases")).toList().first().toMap().value(QStringLiteral("id")).toString();

        KRunnerAdaptor adaptor(&controller);
        KRunnerRemoteMatches matches;
        adaptor.matchAsync(QStringLiteral("wm example"), [&](const auto& result) { matches = result; });
        QTRY_COMPARE(matches.size(), 1);

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        QVERIFY(!engine.rootObjects().isEmpty());
        auto* page = engine.rootObjects().first()->property("activePage").value<QObject*>();
        QVERIFY(page);
        const auto count = [page] { return page->property("displayedPhrases").value<QJSValue>().property("length").toInt(); };
        QTRY_COMPARE(count(), 1);
        controller.updatePhrase(id, QStringLiteral("Example"), {}, {}, {}, {}, true);
        QTRY_COMPARE(count(), 0);
        page->setProperty("searchQuery", QStringLiteral("example"));
        QCOMPARE(count(), 0);
        adaptor.Run(matches.first().id, QStringLiteral("partner"));
        QVERIFY(controller.partnerOverrideText().isEmpty());
        page->setProperty("editPhrasesMode", true);
        QCOMPARE(count(), 1);
        page->setProperty("editPhrasesMode", false);
        QCOMPARE(count(), 0);
        controller.updatePhrase(id, QStringLiteral("Example"), {}, {}, {}, {}, false);
        QTRY_COMPARE(count(), 1);
    }

    void dwellLatchPreventsRunawayRepeatUntilPointerMoves() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        QVERIFY(controller.isDwellAllowed(100.0, 100.0, 12.0, QStringLiteral("btnA")));
        controller.latchDwell(100.0, 100.0, QStringLiteral("btnA"));
        // Same target stays latched even if pointer drifts past threshold (prevents Speak->Stop tremor trigger)
        QVERIFY(!controller.isDwellAllowed(100.0, 100.0, 12.0, QStringLiteral("btnA")));
        QVERIFY(!controller.isDwellAllowed(130.0, 100.0, 12.0, QStringLiteral("btnA")));
        // Leaving target releases latch
        controller.releaseDwellTarget(QStringLiteral("btnA"));
        QVERIFY(controller.isDwellAllowed(130.0, 100.0, 12.0, QStringLiteral("btnA")));
        // Different target with minor jitter stays latched until pointer moves past threshold
        controller.latchDwell(100.0, 100.0, QStringLiteral("btnA"));
        QVERIFY(!controller.isDwellAllowed(105.0, 105.0, 12.0, QStringLiteral("btnB")));
        QVERIFY(controller.isDwellAllowed(120.0, 100.0, 12.0, QStringLiteral("btnB")));
        // Explicit clear also resets latch
        controller.latchDwell(200.0, 200.0, QStringLiteral("btnC"));
        QVERIFY(!controller.isDwellAllowed(200.0, 200.0, 12.0, QStringLiteral("btnC")));
        controller.clearDwellLatch();
        QVERIFY(controller.isDwellAllowed(200.0, 200.0, 12.0, QStringLiteral("btnC")));
    }

    void pdfExporterWritesValidPdf() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        AudioSpeechEngine audio;
        CoreBridge core(tmp.path(), &audio);
        QVERIFY(core.isValid());

        const auto created = core.call(QStringLiteral("screens.create"), {
            {QStringLiteral("name"), QStringLiteral("Print Test")},
            {QStringLiteral("rows"), 2},
            {QStringLiteral("columns"), 2},
            {QStringLiteral("rootBoardName"), QStringLiteral("Home")}
        });
        QVERIFY(created.ok);
        const QJsonObject bs = created.data.toObject().value(QStringLiteral("boardSet")).toObject();
        const QString setId = bs.value(QStringLiteral("id")).toString();
        const QString boardId = bs.value(QStringLiteral("rootBoardId")).toString();

        QVERIFY(core.call(QStringLiteral("screens.upsertButton"), {
            {QStringLiteral("boardId"), boardId},
            {QStringLiteral("row"), 0},
            {QStringLiteral("col"), 0},
            {QStringLiteral("label"), QStringLiteral("Hello")}
        }).ok);

        const auto pages = core.call(QStringLiteral("screens.printPages"), {{QStringLiteral("boardSetId"), setId}});
        QVERIFY(pages.ok);

        const QString pdfPath = tmp.path() + QStringLiteral("/screen.pdf");
        QVERIFY(PdfExporter::exportScreenToPdf(QStringLiteral("Print Test"), pages.data.toArray(), pdfPath));
        QFileInfo fi(pdfPath);
        QVERIFY(fi.exists());
        QVERIFY(fi.size() > 500);
    }

    void scanGroupBuildersIncludePredictionsAndRowColumnHierarchy() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());

        // Add phrases and edit message so predictions are populated
        controller.addPhrase(QStringLiteral("Hello there"), {}, {}, {}, {});
        controller.addPhrase(QStringLiteral("Need water"), {}, {}, {}, {});
        controller.addPhrase(QStringLiteral("Thank you"), {}, {}, {}, {});
        controller.editMessageText(QStringLiteral("Hel"));
        QTRY_VERIFY(!controller.typing().value(QStringLiteral("phrases")).toList().isEmpty());

        const QVariantList navItems = {
            QVariantMap{{QStringLiteral("id"), QStringLiteral("all")}, {QStringLiteral("label"), QStringLiteral("All Phrases")}}
        };
        const QVariantList phrases = controller.typing().value(QStringLiteral("phrases")).toList();
        const QVariantList groups = controller.buildTypingScanGroups(navItems, phrases, 2);

        // Must have bar group, nav group, and 2 phrase row groups (3 phrases in 2 columns -> row:0 with 2, row:1 with 1)
        QVERIFY(groups.size() >= 4);
        QCOMPARE(groups.at(0).toMap().value(QStringLiteral("key")).toString(), QStringLiteral("bar"));
        QCOMPARE(groups.at(1).toMap().value(QStringLiteral("key")).toString(), QStringLiteral("nav"));
        QCOMPARE(groups.at(2).toMap().value(QStringLiteral("key")).toString(), QStringLiteral("row:0"));
        QCOMPARE(groups.at(3).toMap().value(QStringLiteral("key")).toString(), QStringLiteral("row:1"));
        QCOMPARE(groups.at(2).toMap().value(QStringLiteral("items")).toList().size(), 2);
        QCOMPARE(groups.at(3).toMap().value(QStringLiteral("items")).toList().size(), 1);

        // Screen scan groups organize visible cells row-by-row with stable keys
        const QVariantList fields = {
            QVariantMap{{QStringLiteral("row"), 0}, {QStringLiteral("column"), 0}},
            QVariantMap{{QStringLiteral("row"), 0}, {QStringLiteral("column"), 1}},
            QVariantMap{{QStringLiteral("row"), 1}, {QStringLiteral("column"), 0}}
        };
        const QVariantList cells = {
            QVariantMap{{QStringLiteral("row"), 0}, {QStringLiteral("col"), 0}, {QStringLiteral("label"), QStringLiteral("Yes")}, {QStringLiteral("hidden"), false}},
            QVariantMap{{QStringLiteral("row"), 0}, {QStringLiteral("col"), 1}, {QStringLiteral("label"), QStringLiteral("Hidden")}, {QStringLiteral("hidden"), true}},
            QVariantMap{{QStringLiteral("row"), 1}, {QStringLiteral("col"), 0}, {QStringLiteral("label"), QStringLiteral("No")}, {QStringLiteral("hidden"), false}}
        };
        const QVariantList screenGroups = controller.buildScreenScanGroups(fields, cells, QVariantMap{{QStringLiteral("showMessageBar"), true}}, 2);
        bool foundRow0 = false, foundRow1 = false;
        for (const auto& gv : screenGroups) {
            const QVariantMap gm = gv.toMap();
            if (gm.value(QStringLiteral("key")).toString() == QLatin1String("row:0")) {
                foundRow0 = true;
                // Hidden cell at (0,1) must be excluded
                QCOMPARE(gm.value(QStringLiteral("items")).toList().size(), 1);
                QCOMPARE(gm.value(QStringLiteral("items")).toList().first().toMap().value(QStringLiteral("key")).toString(), QStringLiteral("cell:0:0"));
            }
            if (gm.value(QStringLiteral("key")).toString() == QLatin1String("row:1")) {
                foundRow1 = true;
                QCOMPARE(gm.value(QStringLiteral("items")).toList().first().toMap().value(QStringLiteral("key")).toString(), QStringLiteral("cell:1:0"));
            }
        }
        QVERIFY(foundRow0 && foundRow1);
    }

    void normalizedScanSelectKeyFallsBackCleanly() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());

        QCOMPARE(controller.normalizedScanSelectKey(), QStringLiteral("Space"));
        controller.updateSettings({{QStringLiteral("selectKeyBinding"), QStringLiteral("F8")}});
        QTRY_COMPARE(controller.normalizedScanSelectKey(), QStringLiteral("F8"));
        controller.updateSettings({{QStringLiteral("selectKeyBinding"), QStringLiteral("Return")}});
        QTRY_COMPARE(controller.normalizedScanSelectKey(), QStringLiteral("Return"));
        controller.updateSettings({{QStringLiteral("selectKeyBinding"), QStringLiteral("UnsupportedCrossPlatformKey")}});
        QTRY_COMPARE(controller.normalizedScanSelectKey(), QStringLiteral("Space"));
    }

    void pdfExporterClampsOutOfRangeCells() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        QJsonArray cells;
        cells.append(QJsonObject{
            {QStringLiteral("row"), -1}, {QStringLiteral("column"), 0},
            {QStringLiteral("rowSpan"), 1}, {QStringLiteral("columnSpan"), 1},
            {QStringLiteral("label"), QStringLiteral("Negative")}
        });
        cells.append(QJsonObject{
            {QStringLiteral("row"), 1}, {QStringLiteral("column"), 1},
            {QStringLiteral("rowSpan"), 10}, {QStringLiteral("columnSpan"), 10},
            {QStringLiteral("label"), QStringLiteral("Overspan")}
        });
        QJsonArray pages;
        pages.append(QJsonObject{
            {QStringLiteral("boardId"), QStringLiteral("b1")},
            {QStringLiteral("title"), QStringLiteral("Home")},
            {QStringLiteral("rows"), 2},
            {QStringLiteral("columns"), 2},
            {QStringLiteral("cells"), cells}
        });
        const QString pdfPath = tmp.path() + QStringLiteral("/clamped.pdf");
        QVERIFY(PdfExporter::exportScreenToPdf(QStringLiteral("Clamp Test"), pages, pdfPath));
        QVERIFY(QFileInfo(pdfPath).size() > 400);
    }

    void switchScanningIsUnambiguousWhenActiveScreenIsPushedOverLibrary() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({
            {QStringLiteral("welcomeFlowCompleted"), true},
            {QStringLiteral("scanningEnabled"), true}
        });
        QTRY_VERIFY(controller.settings().value(QStringLiteral("scanningEnabled")).toBool());

        QString screenId;
        QString boardId;
        QObject::connect(&controller, &WingmateController::screenCreated, &controller, [&](const QString& sid, const QString& bid) {
            screenId = sid;
            boardId = bid;
        });
        controller.createScreen(QStringLiteral("Scan Screen"), 2, 2, QStringLiteral("Home"));
        QTRY_VERIFY(!screenId.isEmpty());

        QVariantMap btn;
        btn[QStringLiteral("boardId")] = boardId;
        btn[QStringLiteral("row")] = 0;
        btn[QStringLiteral("col")] = 0;
        btn[QStringLiteral("label")] = QStringLiteral("Hello");
        controller.upsertButtonMap(btn);

        QQmlApplicationEngine engine;
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmateAboutData"), QVariantMap{});
        engine.rootContext()->setContextProperty(QStringLiteral("startHidden"), false);
        engine.rootContext()->setContextProperty(QStringLiteral("hasSystemTray"), false);

        const QString mainQml = QFileInfo(QString::fromUtf8(__FILE__)).absolutePath() + QStringLiteral("/../qml/Main.qml");
        engine.load(QUrl::fromLocalFile(mainQml));
        QTRY_VERIFY(!engine.rootObjects().isEmpty());

        QObject* rootObj = engine.rootObjects().first();
        QVERIFY(QMetaObject::invokeMethod(rootObj, "openScreenPage", Q_ARG(QVariant, screenId), Q_ARG(QVariant, boardId)));
        QTRY_VERIFY(controller.activeBoardId() == boardId);

        // Inspect the entire live QML object tree: depth must be 2 (ScreensLibraryPage beneath ActiveScreenPage),
        // ONLY ActiveScreenPage may have scanningActive == true, and ONLY ONE Shortcut on "Space" may be enabled!
        QObject* pageStack = rootObj->property("pageStack").value<QObject*>();
        QVERIFY(pageStack != nullptr);
        QTRY_COMPARE(pageStack->property("depth").toInt(), 2);

        QObject* topPage = pageStack->property("currentItem").value<QObject*>();
        QVERIFY(topPage != nullptr);
        QVERIFY(topPage->property("isCurrentPage").toBool());
        QTRY_VERIFY(topPage->property("scanningActive").toBool());

        int activeScanPages = 0;
        int inactiveScanPages = 0;
        int enabledSpaceShortcuts = 0;
        QList<QObject*> queue{rootObj};
        if (auto* win = qobject_cast<QQuickWindow*>(rootObj)) {
            if (win->contentItem()) queue.append(win->contentItem());
        }
        QSet<QObject*> visited;
        while (!queue.isEmpty()) {
            QObject* obj = queue.takeFirst();
            if (!obj || visited.contains(obj)) continue;
            visited.insert(obj);
            for (QObject* c : obj->children()) queue.append(c);
            if (auto* item = qobject_cast<QQuickItem*>(obj)) {
                for (QQuickItem* ci : item->childItems()) queue.append(ci);
            }
            if (obj->property("scanningActive").isValid() && obj->property("isCurrentPage").isValid()) {
                if (obj->property("scanningActive").toBool()) ++activeScanPages;
                else ++inactiveScanPages;
            }
            const QString cls = QString::fromLatin1(obj->metaObject()->className());
            if (cls.contains(QLatin1String("QuickShortcut"))
                && obj->property("enabled").toBool()
                && obj->property("sequence").toString() == QLatin1String("Space")) {
                ++enabledSpaceShortcuts;
            }
        }
        QCOMPARE(activeScanPages, 1);
        QVERIFY(inactiveScanPages >= 1);
        QCOMPARE(enabledSpaceShortcuts, 1);
    }

    void cloudTtsDialogOpensInsideSettingsWindowAndLocalizesErrors() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QTRY_VERIFY(controller.settings().value(QStringLiteral("welcomeFlowCompleted")).toBool());

        // Validation error for invalid Azure endpoint must emit a specific user-facing message
        bool receivedError = false;
        QString errorText;
        QObject::connect(&controller, &WingmateController::cloudConfigSaved, &controller,
                         [&](const QString& provider, bool ok, const QString& err) {
            if (provider == QLatin1String("azure") && !ok) {
                receivedError = true;
                errorText = err;
            }
        });
        controller.saveAzureConfig(QStringLiteral("https://example.com"), QStringLiteral("dummy-key"));
        QTRY_VERIFY(receivedError);
        QVERIFY2(errorText.contains(QStringLiteral("Azure Speech endpoint")), qPrintable(errorText));

        QQmlApplicationEngine engine;
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmateAboutData"), QVariantMap{});
        engine.rootContext()->setContextProperty(QStringLiteral("startHidden"), false);
        engine.rootContext()->setContextProperty(QStringLiteral("hasSystemTray"), false);

        const QString mainQml = QFileInfo(QString::fromUtf8(__FILE__)).absolutePath() + QStringLiteral("/../qml/Main.qml");
        engine.load(QUrl::fromLocalFile(mainQml));
        QTRY_VERIFY(!engine.rootObjects().isEmpty());

        QObject* rootObj = engine.rootObjects().first();
        auto* mainWin = qobject_cast<QQuickWindow*>(rootObj);
        QVERIFY(mainWin != nullptr);

        // Open Configure Wingmate -> Speech
        QVERIFY(QMetaObject::invokeMethod(rootObj, "openSettingsModule", Q_ARG(QVariant, QStringLiteral("speech"))));

        // Find the ConfigurationView's ConfigWindow and the CloudTtsSetupDialog inside SpeechSettingsTab
        QQuickWindow* settingsWin = nullptr;
        QObject* cloudDialog = nullptr;
        QTRY_VERIFY([&]() {
            for (QWindow* w : QGuiApplication::topLevelWindows()) {
                auto* qw = qobject_cast<QQuickWindow*>(w);
                if (qw && qw != mainWin && qw->title().contains(QStringLiteral("Configure Wingmate"))) {
                    settingsWin = qw;
                    break;
                }
            }
            if (!settingsWin) return false;
            QList<QObject*> queue{settingsWin};
            if (settingsWin->contentItem()) queue.append(settingsWin->contentItem());
            QSet<QObject*> visited;
            while (!queue.isEmpty()) {
                QObject* obj = queue.takeFirst();
                if (!obj || visited.contains(obj)) continue;
                visited.insert(obj);
                for (QObject* c : obj->children()) queue.append(c);
                if (auto* item = qobject_cast<QQuickItem*>(obj)) {
                    for (QQuickItem* ci : item->childItems()) queue.append(ci);
                }
                if (obj->property("selectedProvider").isValid() && obj->property("providerError").isValid()) {
                    cloudDialog = obj;
                    return true;
                }
            }
            return false;
        }());

        QVERIFY(settingsWin != nullptr);
        QVERIFY(cloudDialog != nullptr);

        // Open CloudTtsSetupDialog and assert its parent overlay belongs to settingsWin, NOT mainWin!
        QVERIFY(QMetaObject::invokeMethod(cloudDialog, "openForProvider", Q_ARG(QVariant, 0)));
        QTRY_VERIFY(cloudDialog->property("opened").toBool());
        auto* parentItem = cloudDialog->property("parent").value<QQuickItem*>();
        QVERIFY(parentItem != nullptr);
        QCOMPARE(parentItem->window(), settingsWin);
        QVERIFY(parentItem->window() != mainWin);
    }

    void startupPreferenceRestartsWithDraftsAndSkipsAMissingScreen() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        QString screenId;
        QString rootId;
        {
            WingmateController controller(tmp.path());
            controller.bootstrap();
            QTRY_VERIFY(controller.bootstrapped());
            QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("typing"));
            QVERIFY(!listsScreen(controller, QStringLiteral("wingmate:typing")));

            QObject::connect(&controller, &WingmateController::screenCreated, &controller,
                             [&](const QString& id, const QString& boardId) {
                screenId = id;
                rootId = boardId;
            });
            controller.createScreen(QStringLiteral("Garden"), 2, 2, QStringLiteral("Home"));
            QTRY_VERIFY(!screenId.isEmpty());

            controller.updateSettings({
                {QStringLiteral("welcomeFlowCompleted"), true},
                {QStringLiteral("startupMode"), QStringLiteral("Screens")},
                {QStringLiteral("startupBoardSetId"), screenId},
            });
            QTRY_COMPARE(controller.settings().value(QStringLiteral("startupBoardSetId")).toString(), screenId);
            QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("screen"));
            QCOMPARE(controller.startupDestination().value(QStringLiteral("rootBoardId")).toString(), rootId);
            QCOMPARE(controller.startupDestination().value(QStringLiteral("missing")).toBool(), false);

            controller.editMessageText(QStringLiteral("alpha-draft"));
            QTRY_COMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("alpha-draft"));
            controller.holdOrSwapMessage();
            QTRY_COMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("alpha-draft"));
            controller.editMessageText(QStringLiteral("beta-draft"));
            QTRY_COMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("beta-draft"));
        }

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        QCOMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("beta-draft"));
        QCOMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("alpha-draft"));
        QCOMPARE(controller.startupDestination().value(QStringLiteral("screenId")).toString(), screenId);

        QSignalSpy renamed(&controller, &WingmateController::screensChanged);
        controller.renameScreen(screenId, QStringLiteral("Garden west"));
        QTRY_VERIFY(renamed.size() >= 1);
        QCOMPARE(screenName(controller, screenId), QStringLiteral("Garden west"));
        QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("screen"));

        QSignalSpy modeChanged(&controller, &WingmateController::settingsChanged);
        controller.updateSettings({{QStringLiteral("startupMode"), QStringLiteral("Keyboard")}});
        QTRY_VERIFY(modeChanged.size() >= 1);
        QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("typing"));
        QCOMPARE(controller.settings().value(QStringLiteral("startupBoardSetId")).toString(), screenId);

        modeChanged.clear();
        controller.updateSettings({{QStringLiteral("startupMode"), QStringLiteral("Screens")}});
        QTRY_VERIFY(modeChanged.size() >= 1);
        QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("screen"));

        modeChanged.clear();
        controller.updateSettings({{QStringLiteral("startupBoardSetId"), QString{}}});
        QTRY_VERIFY(modeChanged.size() >= 1);
        QCOMPARE(controller.settings().value(QStringLiteral("startupBoardSetId")).toString(), QString());
        QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("library"));
        QCOMPARE(controller.startupDestination().value(QStringLiteral("missing")).toBool(), false);

        modeChanged.clear();
        controller.updateSettings({{QStringLiteral("startupBoardSetId"), screenId}});
        QTRY_VERIFY(modeChanged.size() >= 1);

        modeChanged.clear();
        controller.updateSettings({{QStringLiteral("startupBoardSetId"), QStringLiteral("wingmate:typing")}});
        QTRY_VERIFY(modeChanged.size() >= 1);
        QCOMPARE(controller.settings().value(QStringLiteral("startupBoardSetId")).toString(), screenId);

        QSignalSpy removed(&controller, &WingmateController::screensChanged);
        controller.deleteScreen(screenId);
        QTRY_VERIFY(removed.size() >= 1);
        QVERIFY(!listsScreen(controller, screenId));
        QCOMPARE(controller.startupDestination().value(QStringLiteral("workspace")).toString(), QStringLiteral("library"));
        QCOMPARE(controller.startupDestination().value(QStringLiteral("missing")).toBool(), true);
        QCOMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("beta-draft"));
        QCOMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("alpha-draft"));
    }

    void hiddenStartupOpensTheScreenOnceAndKeepsTheCurrentPage() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        QString screenId;
        QString rootId;
        {
            WingmateController controller(tmp.path());
            controller.bootstrap();
            QTRY_VERIFY(controller.bootstrapped());
            QObject::connect(&controller, &WingmateController::screenCreated, &controller,
                             [&](const QString& id, const QString& boardId) {
                screenId = id;
                rootId = boardId;
            });
            controller.createScreen(QStringLiteral("Garden"), 2, 2, QStringLiteral("Home"));
            QTRY_VERIFY(!screenId.isEmpty());
            controller.updateSettings({
                {QStringLiteral("welcomeFlowCompleted"), true},
                {QStringLiteral("startupMode"), QStringLiteral("Screens")},
                {QStringLiteral("startupBoardSetId"), screenId},
            });
            QTRY_COMPARE(controller.settings().value(QStringLiteral("startupBoardSetId")).toString(), screenId);
            controller.editMessageText(QStringLiteral("alpha-draft"));
            QTRY_COMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("alpha-draft"));
            controller.holdOrSwapMessage();
            QTRY_COMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("alpha-draft"));
            controller.editMessageText(QStringLiteral("beta-draft"));
            QTRY_COMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("beta-draft"));
        }

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller, true);
        QVERIFY(!engine.rootObjects().isEmpty());
        QObject* root = engine.rootObjects().first();
        auto* window = qobject_cast<QQuickWindow*>(root);
        QVERIFY(window);
        QVERIFY(!window->isVisible());

        QTRY_VERIFY(root->property("startupDestinationApplied").toBool());
        QTRY_COMPARE(controller.activeBoardId(), rootId);
        auto* page = root->property("activePage").value<QObject*>();
        QVERIFY(page);
        QCOMPARE(page->property("ownedScreenId").toString(), screenId);
        QCOMPARE(controller.session().value(QStringLiteral("activeText")).toString(), QStringLiteral("beta-draft"));
        QCOMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("alpha-draft"));

        controller.addPage(screenId, QStringLiteral("Next"), 2, 2);
        QTRY_VERIFY(!controller.activeBoardId().isEmpty() && controller.activeBoardId() != rootId);
        const QString currentPageId = controller.activeBoardId();
        QVERIFY(controller.boardStack().contains(rootId));

        QVERIFY(QMetaObject::invokeMethod(root, "applyStartupDestination"));
        QCOMPARE(controller.activeBoardId(), currentPageId);
        QVERIFY(!window->isVisible());

        window->show();
        window->raise();
        window->requestActivate();
        page = root->property("activePage").value<QObject*>();
        QVERIFY(page);
        QCOMPARE(controller.activeBoardId(), currentPageId);
        QCOMPARE(page->property("ownedScreenId").toString(), screenId);
        QCOMPARE(controller.session().value(QStringLiteral("heldText")).toString(), QStringLiteral("alpha-draft"));
        QVERIFY(window->isVisible());
    }

    void welcomeBlocksStartupUntilTheMissingScreenOpensTheLibrary() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());

        QString gardenId;
        QObject::connect(&controller, &WingmateController::screenCreated, &controller,
                         [&](const QString& id, const QString&) { gardenId = id; });
        controller.createScreen(QStringLiteral("Garden"), 2, 2, QStringLiteral("Home"));
        QTRY_VERIFY(!gardenId.isEmpty());
        QVERIFY(!listsScreen(controller, QStringLiteral("wingmate:typing")));

        controller.updateSettings({
            {QStringLiteral("startupMode"), QStringLiteral("Screens")},
            {QStringLiteral("startupBoardSetId"), QStringLiteral("missing-screen")},
        });
        QTRY_COMPARE(controller.settings().value(QStringLiteral("startupBoardSetId")).toString(), QStringLiteral("missing-screen"));
        QVERIFY(!controller.settings().value(QStringLiteral("welcomeFlowCompleted")).toBool());

        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller, false);
        QVERIFY(!engine.rootObjects().isEmpty());
        QObject* root = engine.rootObjects().first();
        QObject* welcome = nullptr;
        QTRY_VERIFY((welcome = findNamed(root, QStringLiteral("welcomeDialog"))) && welcome->property("opened").toBool());
        QCOMPARE(root->property("currentWorkspace").toString(), QStringLiteral("typing"));
        QVERIFY(!root->property("startupDestinationApplied").toBool());
        QVERIFY(QMetaObject::invokeMethod(welcome, "close"));

        QSignalSpy settingsSpy(&controller, &WingmateController::settingsChanged);
        controller.updateSettings({{QStringLiteral("welcomeFlowCompleted"), true}});
        QTRY_VERIFY(settingsSpy.size() >= 1);
        QTRY_VERIFY(root->property("startupDestinationApplied").toBool());
        QTRY_COMPARE(root->property("currentWorkspace").toString(), QStringLiteral("screens"));
        QVERIFY(root->property("startupScreenMissing").toBool());
        auto* page = root->property("activePage").value<QObject*>();
        QVERIFY(page);
        QCOMPARE(page->property("ownedScreenId").toString(), QString());

        QVERIFY(QMetaObject::invokeMethod(root, "openSettingsModule", Q_ARG(QVariant, QStringLiteral("general"))));
        QObject* settingsPage = nullptr;
        QTRY_VERIFY((settingsPage = findNamedAnywhere(QStringLiteral("generalSettingsPage"))));
        QVERIFY(settingsPage->property("savedStartupScreenMissing").toBool());
        const QString choices = settingsPage->property("eligibleStartupScreensText").toString();
        QVERIFY(choices.contains(QStringLiteral("\tGarden")));
        QVERIFY(choices.contains(QStringLiteral("Screen library")));
        QVERIFY(!choices.contains(QStringLiteral("wingmate:typing")));
        QVERIFY(!choices.contains(QStringLiteral("\tTyping")));
    }

    void realPhysicalMicFilterPreventsFeedbackLoops() {
        // Real hardware/USB/Bluetooth microphones are accepted
        QVERIFY(AudioSpeechEngine::isRealPhysicalMicSource(
            QStringLiteral("alsa_input.usb-Webcam-02.analog-stereo"), QStringLiteral("n/a")));
        QVERIFY(AudioSpeechEngine::isRealPhysicalMicSource(
            QStringLiteral("bluez_input.C0:86:B3:B4:42:D3"), QStringLiteral("n/a")));

        // Wingmate virtual mic, call sink monitor, and any sink monitor MUST be rejected
        QVERIFY(!AudioSpeechEngine::isRealPhysicalMicSource(
            QStringLiteral("wingmate_virtual_mic"), QStringLiteral("n/a")));
        QVERIFY(!AudioSpeechEngine::isRealPhysicalMicSource(
            QStringLiteral("wingmate_call_sink.monitor"), QStringLiteral("wingmate_call_sink")));
        QVERIFY(!AudioSpeechEngine::isRealPhysicalMicSource(
            QStringLiteral("bluez_output.C0_86_B3_B4_42_D3.1.monitor"), QStringLiteral("bluez_output.C0_86_B3_B4_42_D3.1")));
        QVERIFY(!AudioSpeechEngine::isRealPhysicalMicSource(
            QStringLiteral("some_monitor_source"), QStringLiteral("alsa_output.hdmi")));
        QVERIFY(!AudioSpeechEngine::isRealPhysicalMicSource(QString{}, QStringLiteral("n/a")));

        // Real-mic mixing defaults to enabled so Wingmate Virtual Mic carries both real voice and TTS
        AudioSpeechEngine audio;
        QVERIFY(audio.callMixRealMic());
    }
};

QTEST_MAIN(WingmateKdeTest)
#include "WingmateKdeTest.moc"
