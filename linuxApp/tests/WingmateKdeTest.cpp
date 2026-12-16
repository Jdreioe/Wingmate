#include <KLocalizedQmlContext>
#include <KLocalizedString>
#include <QtTest/QtTest>
#include <QFileInfo>
#include <QProcess>
#include <QStandardPaths>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickItem>
#include <QQuickWindow>
#include <QTemporaryDir>

#include "AudioSpeechEngine.h"
#include "AudioExport.h"
#include "CoreBridge.h"
#include "KRunnerAdaptor.h"
#include "PdfExporter.h"
#include "WingmateController.h"

class WingmateKdeTest : public QObject {
    Q_OBJECT

    static void loadMainWindow(QQmlApplicationEngine& engine, WingmateController& controller) {
        KLocalization::setupLocalizedContext(&engine);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmate"), &controller);
        engine.rootContext()->setContextProperty(QStringLiteral("wingmateAboutData"), QVariantMap{});
        engine.rootContext()->setContextProperty(QStringLiteral("startHidden"), false);
        engine.rootContext()->setContextProperty(QStringLiteral("hasSystemTray"), false);
        engine.load(QUrl::fromLocalFile(QFileInfo(QString::fromUtf8(__FILE__)).absolutePath() + QStringLiteral("/../qml/Main.qml")));
    }

    static QVariantMap cellData(QQuickItem* tile) {
        const auto value = tile->property("cellData");
        return value.metaType() == QMetaType::fromType<QJSValue>() ? value.value<QJSValue>().toVariant().toMap() : value.toMap();
    }

    static QQuickItem* screenTile(QQuickItem* parent, int row, int col) {
        for (auto* child : parent->childItems()) {
            const auto cell = cellData(child);
            if (!cell.isEmpty() && cell.value("row").toInt() == row && cell.value("col").toInt() == col) return child;
            if (auto* tile = screenTile(child, row, col)) return tile;
        }
        return nullptr;
    }

    // Searches the visual tree, which also holds Repeater delegates.
    static QQuickItem* namedItem(QQuickItem* parent, const QString& name) {
        for (auto* child : parent->childItems()) {
            if (child->objectName() == name) return child;
            if (auto* item = namedItem(child, name)) return item;
        }
        return nullptr;
    }

    static void clickTile(QQuickItem* tile) {
        QVERIFY(tile && tile->isVisible());
        // Kirigami exposes the next Page while its columns are still sliding.
        auto* stack = tile->window()->property("pageStack").value<QObject*>();
        QVERIFY(stack);
        auto* columns = stack->property("columnView").value<QObject*>();
        QVERIFY(columns);
        QTRY_VERIFY(!columns->property("moving").toBool());
        QTest::mouseClick(tile->window(), Qt::LeftButton, Qt::NoModifier,
                          tile->mapToScene(tile->boundingRect().center()).toPoint());
    }

    /** Maps each Screen ID to its Page IDs. */
    static QMap<QString, QStringList> screenPages(const WingmateController& controller) {
        QMap<QString, QStringList> pages;
        for (const auto& screen : controller.screens()) {
            const auto set = screen.toMap().value("boardSet").toMap();
            pages.insert(set.value("id").toString(), set.value("boardIds").toStringList());
        }
        return pages;
    }

private slots:
    void audioExportAllowsEditingWhileFakeSynthesisIsInFlight() {
        if (QStandardPaths::findExecutable("ffmpeg").isEmpty()) QSKIP("Requires FFmpeg");
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        const auto path = qgetenv("PATH");
        const auto restorePath = qScopeGuard([path] { qputenv("PATH", path); });
        QFile clip(tmp.filePath("fixture.wav"));
        QVERIFY(clip.open(QIODevice::WriteOnly));
        clip.write(QByteArray::fromHex("524946462401000057415645666d74201000000001000100c05d000080bb0000020010006461746100010000"));
        clip.write(QByteArray(256, 1));
        clip.close();
        QFile stub(tmp.filePath("espeak-ng"));
        QVERIFY(stub.open(QIODevice::WriteOnly));
        stub.write(
            "#!/bin/sh\n"
            "dir=$(dirname \"$0\")\n"
            "while [ \"$#\" -gt 0 ]; do\n"
            "    if [ \"$1\" = \"-w\" ]; then\n"
            "        [ \"$(cat)\" = \"Snapshot\" ] || exit 1\n"
            "        touch \"$dir/started\"\n"
            "        for i in $(seq 1 200); do\n"
            "            if [ -f \"$dir/finish\" ]; then exec cat \"$dir/fixture.wav\" > \"$2\"; fi\n"
            "            sleep 0.05\n"
            "        done\n"
            "        exit 1\n"
            "    fi\n"
            "    shift\n"
            "done\n");
        QVERIFY(stub.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        stub.close();
        qputenv("PATH", tmp.path().toUtf8() + ":" + path);
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        QSignalSpy ready(&controller, &WingmateController::audioExportReady);
        QSignalSpy saved(&controller, &WingmateController::audioSaved);
        controller.editMessageText("Snapshot");
        controller.prepareAudioExport();
        QTRY_COMPARE(ready.size(), 1);
        QVERIFY(ready.first().first().toString().isEmpty());
        controller.saveAudio(QUrl::fromLocalFile(tmp.filePath("output.wav")));
        QTRY_VERIFY(QFile::exists(tmp.filePath("started")));
        controller.editMessageText("Next");
        controller.holdOrSwapMessage();
        QTRY_COMPARE(controller.session().value("heldText").toString(), QString("Next"));
        QVERIFY(controller.exportingAudio());
        QFile finish(tmp.filePath("finish"));
        QVERIFY(finish.open(QIODevice::WriteOnly));
        QTRY_COMPARE(saved.size(), 1);
        QCOMPARE(controller.session().value("heldText").toString(), QString("Next"));
        QVERIFY(controller.typing().value("history").toList().isEmpty());
    }

    void audioExportOrdersSpeechSilenceAndRecordingAndCommitsOnlyOnSuccess() {
        if (QStandardPaths::findExecutable("ffmpeg").isEmpty()) QSKIP("Requires FFmpeg");
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        const auto output = tmp.filePath("output.wav");
        const auto recording = tmp.filePath("clip.wav");
        auto wave = [](char sample) {
            return QByteArray::fromHex("524946462401000057415645666d74201000000001000100c05d000080bb0000020010006461746100010000")
                + QByteArray(256, sample);
        };
        QFile clip(recording);
        QVERIFY(clip.open(QIODevice::WriteOnly));
        QCOMPARE(clip.write(wave(2)), 300);
        clip.close();
        const QJsonArray parts{
            QJsonObject{{"type", "speech"}, {"text", "first"}},
            QJsonObject{{"type", "pause"}, {"millis", 100}},
            QJsonObject{{"type", "recording"}, {"path", recording}},
            QJsonObject{{"type", "speech"}, {"text", "last"}}
        };
        std::atomic_bool cancelled{false};
        auto synth = [&](const QJsonObject& part) { return wave(part.value("text") == "first" ? 1 : 3); };
        using namespace AudioExport;
        QCOMPARE(save(output, parts, synth, cancelled), Result::Saved);
        QProcess decoder;
        decoder.start("ffmpeg", {"-v", "error", "-i", output, "-f", "s16le", "pipe:1"});
        QVERIFY(decoder.waitForFinished());
        QCOMPARE(decoder.exitCode(), 0);
        QCOMPARE(decoder.readAllStandardOutput(), QByteArray(256, 1) + QByteArray(4800, 0)
                 + QByteArray(256, 2) + QByteArray(256, 3));

        QFile saved(output);
        QVERIFY(saved.open(QIODevice::ReadOnly));
        const auto original = saved.readAll();
        saved.close();
        QCOMPARE(save(output, parts, [&](const QJsonObject& part) {
            if (part.value("text") == "last") cancelled = true;
            return synth(part);
        }, cancelled), Result::Cancelled);
        cancelled = false;
        QCOMPARE(save(output, parts, [](const auto&) { return QByteArray{}; }, cancelled), Result::SynthesisFailed);
        QCOMPARE(save(tmp.filePath("missing/file.wav"), parts, synth, cancelled), Result::WriteFailed);
        QVERIFY(saved.open(QIODevice::ReadOnly));
        QCOMPARE(saved.readAll(), original);
        QCOMPARE(QDir(tmp.path()).entryList(QDir::Files | QDir::Hidden).size(), 2);
    }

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

    void inspectorStylesFullSpanAndSpeaksWithItsLanguage() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        const auto path = qgetenv("PATH");
        const auto restorePath = qScopeGuard([path] { qputenv("PATH", path); });
        QFile synth(tmp.filePath("espeak-ng"));
        QVERIFY(synth.open(QIODevice::WriteOnly));
        synth.write(R"(#!/bin/sh
if [ "$1" = "--voices" ]; then
    printf 'Pty Language Age/Gender VoiceName\n5 en-US M Default\n5 da-DK F Danish\n'
else
    echo "$2" >> "$(dirname "$0")/voices"
fi
)");
        QVERIFY(synth.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        synth.close();
        QFile player(tmp.filePath("pw-play"));
        QVERIFY(player.open(QIODevice::WriteOnly));
        player.write("#!/bin/sh\nexit 0\n");
        QVERIFY(player.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        player.close();
        qputenv("PATH", tmp.path().toUtf8() + ":" + path);
        QFile fixture(tmp.filePath("span.obf"));
        QVERIFY(fixture.open(QIODevice::WriteOnly));
        fixture.write(R"({"format":"open-board-0.1","id":"span","name":"Span",
            "buttons":[{"id":"a","label":"A","vocalization":"Alpha"},{"id":"b","label":"B","actions":[":speak",":clear"]}],
            "grid":{"rows":1,"columns":3,"order":[["a","a","b"]]}})");
        fixture.close();
        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{"welcomeFlowCompleted", true}});
        QTRY_VERIFY(controller.settings().value("welcomeFlowCompleted").toBool());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().value(0));
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowExposed(window));
        controller.importScreenFile(fixture.fileName());
        QTRY_VERIFY(!controller.activeBoardId().isEmpty());
        auto* page = window->property("activePage").value<QQuickItem*>();
        QVERIFY(page);
        page->setProperty("editMode", true);
        auto tile = [&] { return screenTile(page, 0, 0); };
        QTRY_VERIFY(tile() && tile()->isVisible());
        clickTile(tile());
        QTRY_COMPARE(page->property("selectedRow").toInt(), 0);
        auto* shape = page->findChild<QObject*>("buttonShape");
        auto* language = page->findChild<QObject*>("buttonLanguage");
        auto* border = page->findChild<QObject*>("buttonBorder");
        QVERIFY(shape && language && border);
        const QStringList shapes{"rounded", "square", "pill", "speech", "thought"};
        for (int i = 1; i < shapes.size(); ++i) {
            shape->setProperty("currentIndex", i);
            QVERIFY(QMetaObject::invokeMethod(shape, "activated", Q_ARG(int, i)));
            QTRY_VERIFY(tile() && tile()->property("buttonShape").toString() == shapes[i]);
            QVERIFY(tile()->width() >= 2 * screenTile(page, 0, 2)->width());
            QVERIFY(tile()->contains(QPointF(tile()->width() - 1, tile()->height() - 1)));
        }
        border->setProperty("color", QColor("#123456"));
        QTRY_VERIFY(tile() && tile()->property("customBorderColor").toString() == "#123456");
        language->setProperty("text", "da-DK");
        QVERIFY(QMetaObject::invokeMethod(language, "textEdited"));
        QVERIFY(QMetaObject::invokeMethod(language, "editingFinished"));
        QTRY_VERIFY(tile() && cellData(tile()).value("language").toString() == "da-DK");
        page->setProperty("editMode", false);
        QTRY_VERIFY(tile() && tile()->width() > 0);
        QTest::mouseClick(window, Qt::LeftButton, Qt::NoModifier,
                          tile()->mapToScene(QPointF(tile()->width() - 3, tile()->height() - 3)).toPoint());
        QTRY_COMPARE(controller.session().value("activeText").toString(), "A");
        auto voices = [&] {
            QFile log(tmp.filePath("voices"));
            return log.open(QIODevice::ReadOnly) ? log.readAll() : QByteArray();
        };
        QTRY_COMPARE(voices(), "Danish\n");
        clickTile(screenTile(page, 0, 2));
        QTRY_VERIFY(controller.session().value("activeText").toString().isEmpty());
        QTRY_COMPARE(voices(), "Danish\nDanish\n");
    }

    void keyboardUsesLivePredictionsForPointerAndSwitch() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        WingmateController controller(tmp.path());
        QFile dictionary(tmp.filePath("files/main_en_US.combined"));
        QVERIFY(dictionary.open(QIODevice::WriteOnly));
        dictionary.write("word=quick,f=200\n");
        dictionary.close();
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{"welcomeFlowCompleted", true}, {"scanningEnabled", true}, {"scanAutoAdvanceSeconds", 5}});
        QTRY_VERIFY(controller.settings().value("scanningEnabled").toBool());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().value(0));
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowExposed(window));
        controller.createKeyboardScreen("Keys", "qwerty");
        QTRY_VERIFY(!controller.activeBoardId().isEmpty());
        const auto rootId = controller.activeBoardId();
        auto* page = window->property("activePage").value<QQuickItem*>();
        QVERIFY(page);
        QTRY_VERIFY(page->property("scanningActive").toBool());
        auto tile = [&](int row, int col) { return screenTile(page, row, col); };
        auto text = [&] { return controller.session().value("activeText").toString(); };
        QTRY_VERIFY(tile(0, 0) && tile(0, 0)->isVisible());
        QVERIFY(tile(0, 2) && !tile(0, 2)->isVisible());
        controller.activateScreenButton(cellData(tile(0, 2)));
        QVERIFY(text().isEmpty());
        QTRY_VERIFY(tile(1, 0)->width() > 0);
        clickTile(tile(1, 0));
        QTRY_VERIFY(text() == "q");
        QTRY_VERIFY(tile(0, 0)->property("labelText").toString() == "quick");
        page->setProperty("scanGroupKey", "row:0");
        QTest::keyClick(window, Qt::Key_Space);
        QTRY_VERIFY(page->property("scanInGroup").toBool());
        QCOMPARE(page->property("scanItemKey").toString(), "cell:0:0");
        QTest::keyClick(window, Qt::Key_F9);
        QCOMPARE(page->property("scanItemKey").toString(), "cell:0:8"); // Skip the other three empty predictions.
        QTest::keyClick(window, Qt::Key_F9);
        QTest::keyClick(window, Qt::Key_F9);
        QCOMPARE(page->property("scanItemKey").toString(), "cell:0:0");
        QTest::keyClick(window, Qt::Key_Space);
        QTRY_VERIFY(text() == "quick");
        clickTile(tile(4, 1));
        clickTile(tile(1, 0));
        clickTile(tile(1, 10));
        QTRY_VERIFY(text() == "quick ");
        clickTile(tile(4, 0));
        QTRY_VERIFY(controller.activeBoardId() != rootId);
        controller.upsertButtonMap({{"row", 1}, {"col", 0}, {"label", "Root"}, {"actions", QStringList{":home"}}});
        QTRY_VERIFY(tile(1, 0) && tile(1, 0)->property("labelText").toString() == "Root");
        clickTile(tile(1, 0));
        QTRY_COMPARE(controller.activeBoardId(), rootId);
        QVERIFY(controller.boardStack().isEmpty());
        QVERIFY(controller.typing().value("history").toList().isEmpty());
    }

    void templateScreensAreIndependentWorkingCopies() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        // Stub synthesis and playback so Say never reaches a desktop audio sink.
        const QByteArray path = qgetenv("PATH");
        const auto restorePath = qScopeGuard([path] { qputenv("PATH", path); });
        for (const auto* name : {"espeak-ng", "pw-play"}) {
            QFile stub(tmp.filePath(name));
            QVERIFY(stub.open(QIODevice::WriteOnly));
            stub.write("#!/bin/sh\nexit 0\n");
            QVERIFY(stub.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        }
        qputenv("PATH", tmp.path().toUtf8() + ":" + path);
        const QString profile = tmp.filePath("profile");
        QMap<QString, QStringList> created;
        {
            WingmateController controller(profile);
            controller.bootstrap();
            QTRY_VERIFY(controller.bootstrapped());
            controller.updateSettings({{"welcomeFlowCompleted", true}});
            QTRY_VERIFY(controller.settings().value("welcomeFlowCompleted").toBool());
            QQmlApplicationEngine engine;
            loadMainWindow(engine, controller);
            auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().value(0));
            QVERIFY(window);
            QVERIFY(QTest::qWaitForWindowExposed(window));
            auto text = [&] { return controller.session().value("activeText").toString(); };
            auto page = [&] { return window->property("activePage").value<QQuickItem*>(); };
            auto tile = [&](int row, int col) { return screenTile(page(), row, col); };
            auto pageOf = [&](const QString& screenId) { return screenPages(controller).value(screenId); };
            QString screenId;
            QObject::connect(&controller, &WingmateController::screenCreated, &controller,
                             [&](const QString& id, const QString&) { screenId = id; });
            controller.editMessageText("Draft stays");
            QTRY_COMPARE(text(), QStringLiteral("Draft stays"));

            // Cancelling the dialog creates nothing; accepting creates the chosen template.
            QVERIFY(QMetaObject::invokeMethod(window, "openScreensWorkspace"));
            QTRY_VERIFY(page() && page()->findChild<QObject*>("newScreenDialog"));
            auto* dialog = page()->findChild<QObject*>("newScreenDialog");
            auto chooseCalculator = [&] {
                QVERIFY(QMetaObject::invokeMethod(dialog, "open"));
                QTRY_VERIFY(dialog->property("opened").toBool());
                auto* option = namedItem(dialog->property("contentItem").value<QQuickItem*>(), "newScreenTemplate-calculator");
                QVERIFY(option);
                QVERIFY(!option->property("description").toString().isEmpty());
                QTest::mouseClick(window, Qt::LeftButton, Qt::NoModifier, option->mapToScene(option->boundingRect().center()).toPoint());
                QTRY_COMPARE(page()->property("newScreenTemplate").toString(), QStringLiteral("calculator"));
            };
            chooseCalculator();
            QVERIFY(QMetaObject::invokeMethod(dialog, "reject"));
            QTRY_VERIFY(!dialog->property("opened").toBool());
            QTest::qWait(200);
            QVERIFY(controller.screens().isEmpty());
            chooseCalculator();
            QVERIFY(QMetaObject::invokeMethod(dialog, "accept"));
            QTRY_VERIFY(!screenId.isEmpty());
            const QString calcA = screenId;
            QTRY_COMPARE(controller.activeBoardId(), pageOf(calcA).value(0));
            QCOMPARE(text(), QStringLiteral("Draft stays"));

            // Calculator: clear, enter a calculation in math mode and follow its mode links.
            QTRY_VERIFY(tile(1, 0) && tile(1, 0)->isVisible());
            clickTile(tile(1, 0)); // C
            QTRY_VERIFY(text().isEmpty());
            for (const auto& [row, col] : {std::pair{2, 0}, {4, 4}, {4, 1}, {1, 5}}) clickTile(tile(row, col)); // 7 + 2 =
            QTRY_COMPARE(text(), QStringLiteral("7+2="));
            for (const auto& part : controller.session().value("activeMessage").toMap().value("parts").toList()) {
                QVERIFY(part.toMap().value("mathMode").toBool());
            }
            clickTile(tile(0, 2)); // Scientific
            QTRY_COMPARE(controller.activeBoardId(), pageOf(calcA).value(1));
            clickTile(tile(0, 4)); // Engineering
            QTRY_COMPARE(controller.activeBoardId(), pageOf(calcA).value(2));

            screenId.clear();
            controller.createCalculatorScreen("Calculator 2");
            QTRY_VERIFY(!screenId.isEmpty());
            const QString calcB = screenId;
            QTRY_COMPARE(controller.activeBoardId(), pageOf(calcB).value(0));
            QTRY_VERIFY(tile(0, 4) && tile(0, 4)->isVisible());
            clickTile(tile(0, 4));
            QTRY_COMPARE(controller.activeBoardId(), pageOf(calcB).value(2));
            clickTile(tile(0, 0));
            QTRY_COMPARE(controller.activeBoardId(), pageOf(calcB).value(0));
            QCOMPARE(text(), QStringLiteral("7+2="));

            // Alphabetical keyboard: spell, shift, switch to symbols and Say.
            QStringList keyboards;
            for (const auto* name : {"ABC 1", "ABC 2"}) {
                screenId.clear();
                controller.createKeyboardScreen(name, "alphabetical");
                QTRY_VERIFY(!screenId.isEmpty());
                keyboards << screenId;
            }
            const QString abcA = keyboards.first();
            controller.openScreen(abcA);
            QTRY_COMPARE(controller.activeBoardId(), pageOf(abcA).value(0));
            QTRY_VERIFY(tile(0, 8) && tile(0, 8)->isVisible());
            clickTile(tile(0, 8)); // Delete
            QTRY_VERIFY(text().isEmpty());
            clickTile(tile(1, 0)); // a
            clickTile(tile(4, 0)); // Shift
            QTRY_COMPARE(controller.activeBoardId(), pageOf(abcA).value(1));
            clickTile(tile(1, 1)); // B
            clickTile(tile(4, 10)); // 123
            QTRY_COMPARE(controller.activeBoardId(), pageOf(abcA).value(2));
            clickTile(tile(1, 0)); // 1
            QTRY_COMPARE(text(), QStringLiteral("aB1"));
            clickTile(tile(0, 9)); // Say
            QTRY_VERIFY(!controller.typing().value("history").toList().isEmpty());
            QCOMPARE(controller.typing().value("history").toList().first().toMap().value("text").toString(), QStringLiteral("aB1"));
            clickTile(tile(4, 0)); // ABC
            QTRY_COMPARE(controller.activeBoardId(), pageOf(abcA).value(0));

            created = screenPages(controller);
            QCOMPARE(created.size(), 4);
            QSet<QString> allPages;
            for (const auto& pages : created) {
                QCOMPARE(pages.size(), 3);
                for (const auto& id : pages) allPages.insert(id);
            }
            QCOMPARE(allPages.size(), 12);
        }

        WingmateController reopened(profile);
        reopened.bootstrap();
        QTRY_VERIFY(reopened.bootstrapped());
        QCOMPARE(screenPages(reopened), created);
    }

    void importedActionsSpeakEachIntermediateMessageOnce() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        // Stub synthesis and playback so this test never reaches a desktop audio sink.
        const QByteArray path = qgetenv("PATH");
        const auto restorePath = qScopeGuard([path] { qputenv("PATH", path); });
        for (const auto* name : {"espeak-ng", "pw-play"}) {
            QFile stub(tmp.filePath(name));
            QVERIFY(stub.open(QIODevice::WriteOnly));
            stub.write("#!/bin/sh\nexit 0\n");
            QVERIFY(stub.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        }
        qputenv("PATH", tmp.path().toUtf8() + ":" + path);
        QFile fixture(tmp.filePath("actions.obf"));
        QVERIFY(fixture.open(QIODevice::WriteOnly));
        fixture.write(R"({"format":"open-board-0.1","id":"fixture","name":"Actions",
            "buttons":[{"id":"run","label":"Wrong","action":":stop",
                        "actions":["+ab",":future",":backspace","+c",":speak","+d",":speak","+!"]},
                       {"id":"swap","label":"Swap","actions":[":hold-message",":wrap=[|] "]},
                       {"id":"exit","label":"Exit","actions":[":pause",":resume",":stop",":clear",":native-keyboard"]},
                       {"id":"unknown","label":"Wrong","action":":future"}],
            "grid":{"rows":4,"columns":1,"order":[["run"],["swap"],["exit"],["unknown"]]}})");
        fixture.close();
        WingmateController controller(tmp.path());
        QFile dictionary(tmp.filePath("files/main_en_US.combined"));
        QVERIFY(dictionary.open(QIODevice::WriteOnly));
        dictionary.write("word=quick,f=200\n");
        dictionary.close();
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{"welcomeFlowCompleted", true}, {"scanningEnabled", true}, {"scanAutoAdvanceSeconds", 5}});
        QTRY_VERIFY(controller.settings().value("scanningEnabled").toBool());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().value(0));
        QVERIFY(window);
        controller.importScreenFile(fixture.fileName());
        QTRY_VERIFY(!controller.activeBoardId().isEmpty());
        auto* page = window->property("activePage").value<QQuickItem*>();
        QVERIFY(page);
        QTRY_VERIFY(page->property("scanningActive").toBool());
        auto text = [&] { return controller.session().value("activeText").toString(); };
        auto history = [&] { return controller.typing().value("history").toList(); };
        page->setProperty("scanGroupKey", "row:0");
        QTest::keyClick(window, Qt::Key_Space);
        QTRY_VERIFY(text() == "acd!");
        QTRY_COMPARE(history().size(), 2);
        QVERIFY(history().first().toMap().value("text").toString() == "acd");
        QVERIFY(history().last().toMap().value("text").toString() == "ac");
        clickTile(screenTile(page, 3, 0)); // An unsupported action must never insert the label.
        clickTile(screenTile(page, 1, 0));
        QTRY_VERIFY(text() == "[text] ");
        QVERIFY(controller.session().value("heldText").toString() == "acd!");
        clickTile(screenTile(page, 2, 0));
        QTRY_COMPARE(window->property("currentWorkspace").toString(), "typing");
        QTRY_VERIFY(text().isEmpty());
        QCOMPARE(history().size(), 2);
    }

    void typingActionStripEditsTheSelectionAndFollowsTheVoice() {
        QTemporaryDir tmp;
        QVERIFY(tmp.isValid());
        // Stub synthesis and playback; the speech stub records what the offline voice receives.
        const QByteArray path = qgetenv("PATH");
        const auto restorePath = qScopeGuard([path] { qputenv("PATH", path); });
        const QString spokenPath = tmp.filePath("spoken.txt");
        const QMap<QString, QByteArray> stubs{
            {"espeak-ng", "#!/bin/sh\ncase \"$*\" in *--stdin*) cat >> '" + spokenPath.toUtf8() + "'; echo >> '" + spokenPath.toUtf8() + "';; esac\nexit 0\n"},
            {"pw-play", "#!/bin/sh\nexit 0\n"},
        };
        for (auto it = stubs.cbegin(); it != stubs.cend(); ++it) {
            QFile stub(tmp.filePath(it.key()));
            QVERIFY(stub.open(QIODevice::WriteOnly));
            stub.write(it.value());
            QVERIFY(stub.setPermissions(QFile::ReadOwner | QFile::ExeOwner));
        }
        qputenv("PATH", tmp.path().toUtf8() + ":" + path);

        WingmateController controller(tmp.path());
        controller.bootstrap();
        QTRY_VERIFY(controller.bootstrapped());
        controller.updateSettings({{"welcomeFlowCompleted", true}});
        QTRY_VERIFY(controller.settings().value("welcomeFlowCompleted").toBool());
        QQmlApplicationEngine engine;
        loadMainWindow(engine, controller);
        auto* window = qobject_cast<QQuickWindow*>(engine.rootObjects().value(0));
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowExposed(window));
        auto* page = window->property("activePage").value<QQuickItem*>();
        QVERIFY(page);
        QTRY_VERIFY(!controller.typingStripActions().isEmpty());
        auto* composer = namedItem(page, "messageComposer");
        QVERIFY(composer);
        auto button = [&](const QString& id) { return namedItem(page, "typingAction:" + id); };
        auto text = [&] { return controller.session().value("activeText").toString(); };
        auto click = [&](const QString& id) {
            auto* target = button(id);
            QVERIFY(target && target->isVisible() && target->isEnabled());
            QTest::mouseClick(window, Qt::LeftButton, Qt::NoModifier, target->mapToScene(target->boundingRect().center()).toPoint());
        };

        controller.editMessageText("Say hej now");
        QTRY_COMPARE(composer->property("text").toString(), "Say hej now");
        QTRY_VERIFY(button("typing:ssml:pause-05"));
        QVERIFY(!button("typing:ssml:emphasis-strong"));
        QVERIFY(!button("typing:tag:whispers"));
        QVERIFY(!button("typing:playback:hold")); // The Message bar already offers Hold.

        QMetaObject::invokeMethod(composer, "select", 4, 7);
        click("typing:ssml:pause-05");
        QTRY_COMPARE(text(), "Say [0.5s] hej now");
        QTRY_COMPARE(composer->property("cursorPosition").toInt(), 11);

        controller.setTtsEngine("AZURE_USER_RESOURCE");
        QTRY_VERIFY(button("typing:ssml:emphasis-strong"));
        QCOMPARE(button("typing:ssml:emphasis-strong")->property("text").toString(), "Strong");
        QMetaObject::invokeMethod(composer, "select", 15, 18);
        click("typing:ssml:emphasis-strong");
        QTRY_COMPARE(text(), R"(Say [0.5s] hej <emphasis level="strong">now</emphasis>)");

        const QString spell = R"(<say-as interpret-as="spell-out">)";
        QMetaObject::invokeMethod(composer, "select", 0, 0);
        click("typing:ssml:spell");
        QTRY_VERIFY(text().startsWith(spell + "</say-as>Say"));
        QTRY_COMPARE(composer->property("cursorPosition").toInt(), spell.size());

        // Switching to the offline voice mid-draft hides Azure markup and never speaks it.
        controller.setTtsEngine("SYSTEM");
        QTRY_VERIFY(!button("typing:ssml:emphasis-strong"));
        controller.speakActiveMessage();
        QTRY_COMPARE(controller.typing().value("history").toList().size(), 1);
        auto spoken = [&] {
            QFile file(spokenPath);
            return file.open(QIODevice::ReadOnly) ? QString::fromUtf8(file.readAll()).split('\n', Qt::SkipEmptyParts) : QStringList();
        };
        QTRY_COMPARE(spoken(), QStringList({"Say", "hej now"}));
        QVERIFY(text().startsWith(spell)); // Speaking keeps the editable draft.

        // Switch access reaches the strip as its own group.
        controller.updateSettings({{"scanningEnabled", true}, {"scanAutoAdvanceSeconds", 5}});
        QTRY_VERIFY(page->property("scanningActive").toBool());
        page->setProperty("scanGroupKey", "actions");
        QTest::keyClick(window, Qt::Key_Space);
        QTRY_VERIFY(page->property("scanInGroup").toBool());
        QCOMPARE(page->property("scanItemKey").toString(), "action:typing:ssml:pause-05");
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
