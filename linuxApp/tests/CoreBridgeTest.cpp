#include "CoreBridge.h"
#include "AudioSpeechEngine.h"
#include "wingmate_core_capi.h"

#include <QtTest>
#include <future>

class CoreBridgeTest : public QObject {
    Q_OBJECT
private slots:
    void speechCallbacksAndSelection() {
        QTemporaryDir temp;
        QVERIFY(temp.isValid());
        struct Host {
            QString text, voice, file;
            bool accept = true;
        } host;
        const auto directory = QDir::toNativeSeparators(temp.path()).toUtf8();
        const auto message = QStringLiteral("Prøve 🦋");
        const auto recording = QDir::toNativeSeparators(temp.filePath(QStringLiteral("lyd 東京.wav")));
        for (int pass = 0; pass < 2; ++pass) {
            auto ctx = wm_create(directory,
                [](const char* text, const char* voice, const char*, double, double, void* data) -> int {
                    auto& h = *static_cast<Host*>(data);
                    h.text = QString::fromUtf8(text);
                    h.voice = QString::fromUtf8(voice);
                    return h.accept;
                },
                [](const char* path, void* data) -> int {
                    static_cast<Host*>(data)->file = QString::fromUtf8(path);
                    return 1;
                }, nullptr, nullptr, nullptr, nullptr, nullptr, nullptr, nullptr, nullptr, nullptr, nullptr, &host);
            QVERIFY(ctx);
            const auto call = [ctx](const char* method, QJsonObject params = {}) {
                auto raw = wm_call_json(ctx, method, QJsonDocument(params).toJson());
                auto result = QJsonDocument::fromJson(raw).object();
                wm_string_free(raw);
                return result;
            };
            const QJsonObject first{{"name", "one"}, {"language", "en-US"}};
            const QJsonObject chosen{{"name", "two"}, {"language", "da-DK"}};
            auto voices = call("speech.setSystemVoices", {{"voices", QJsonArray{first, chosen}}})["ok"].toArray();
            QCOMPARE(voices.size(), 2);
            QVERIFY(call("app.bootstrap").contains("ok"));
            if (!pass) {
                QVERIFY(call("speech.selectVoice", {{"voice", voices.at(1)}}).contains("ok"));
                QVERIFY(call("session.editText", {{"text", message}}).contains("ok"));
            }
            QCOMPARE(call("speech.selectedVoice").value("ok").toObject().value("name").toString(), "two");
            QVERIFY(call("session.speak").contains("ok"));
            QCOMPARE(host.text, message);
            QCOMPARE(host.voice, "two");
            QVERIFY(call("session.speakText", {{"text", message}, {"recordingPath", recording}}).contains("ok"));
            QCOMPARE(host.file, recording);
            if (pass) {
                call("speech.setSystemVoices", {{"voices", QJsonArray{first}}});
                host.accept = false;
                const auto failure = call("session.speak");
                QVERIFY(failure.contains("error"));
                QVERIFY(!QJsonDocument(failure).toJson().contains(message.toUtf8()));
                QCOMPARE(host.voice, "one");
                QCOMPARE(call("session.state").value("ok").toObject().value("activeText").toString(), message);
            }
            wm_destroy(ctx);
        }
    }

#ifdef WINGMATE_WINDOWS_AUDIO
    void vanishedRecordingDropsRemainderAndAllowsRetry() {
        QTemporaryDir temp;
        QFile file(temp.filePath("synthetic.mp3"));
        QVERIFY(file.open(QIODevice::WriteOnly));
        file.write("synthetic");
        file.close();
        AudioSpeechEngine engine;
        QSignalSpy failure(&engine, &AudioSpeechEngine::playbackFailed);
        engine.setThreadSpeechRequestId(engine.nextSpeechRequestId());
        engine.enqueuePause(100);
        engine.pause();
        QVERIFY(engine.playAudioFile(file.fileName()));
        engine.enqueuePause(60000);
        QVERIFY(file.remove());
        engine.resume();
        QTRY_COMPARE(failure.size(), 1);
        QVERIFY(!engine.isPlaying());
        engine.setThreadSpeechRequestId(engine.nextSpeechRequestId());
        engine.enqueuePause(100);
        QVERIFY(engine.isPlaying());
        QTRY_VERIFY(!engine.isPlaying());
        engine.setThreadSpeechRequestId(0);
    }

    void stopDiscardsQueuedAndLateSegments() {
        AudioSpeechEngine engine;
        const auto old = engine.nextSpeechRequestId();
        engine.setThreadSpeechRequestId(old);
        engine.enqueuePause(60000);
        engine.pause();
        QVERIFY(engine.isPaused());
        QVERIFY(engine.speakSystem("synthetic", "missing", "en", 1, 1));
        engine.cancelSpeechUpTo(old);
        QVERIFY(!engine.isPlaying());
        QVERIFY(!engine.speakSystem("late", "missing", "en", 1, 1));
        engine.setThreadSpeechRequestId(engine.nextSpeechRequestId());
        engine.enqueuePause(100);
        engine.cancelSpeechUpTo(old);
        QVERIFY(engine.isPlaying());
        QTRY_VERIFY(!engine.isPlaying());
        engine.setThreadSpeechRequestId(0);
    }
#endif

    void reopenProfile() {
        QTemporaryDir temp;
        QVERIFY(temp.isValid());
        const auto profile = temp.filePath(QStringLiteral("Prøve 東京 🦋"));
        const auto text = QStringLiteral("Rødgrød 你好 🧑‍🚀");
        const auto package = temp.filePath(QStringLiteral("Tavler æ.obz"));
        QVERIFY(QFile::copy(QFINDTESTDATA("../../samples/board-set-starter.obz"), package));
        for (int pass = 0; pass < 3; ++pass) {
            CoreBridge core(profile, nullptr);
            QVERIFY(core.isValid());
            const auto boot = core.call("app.bootstrap");
            QVERIFY(boot.ok);
            if (pass == 0) {
                auto edit = std::async(std::launch::async, [&] {
                    return core.call("session.editText", {{"text", text}});
                });
                QVERIFY(edit.get().ok);
                const auto imported = core.call("screens.importFile", {{"path", package}});
                QVERIFY(imported.ok);
                QVERIFY(!imported.data["boardSet"]["id"].toString().isEmpty());
                QVERIFY(core.call("editingAccess.setCode", {{"code", "1234"}}).ok);
            } else {
                QCOMPARE(boot.data["session"]["activeText"].toString(), text);
                QCOMPARE(core.call("screens.list").data.toArray().size(), 1);
                QVERIFY(core.call("editingAccess.unlock", {{"code", "1234"}}).data["unlocked"].toBool());
            }
            QVERIFY(!core.call("unknown").ok);
            core.cancelNetwork();
        }
    }

    void unavailableStorage() {
        QTemporaryDir temp;
        QVERIFY(temp.isValid());
        QFile file(temp.filePath("synthetic-private-marker"));
        QVERIFY(file.open(QIODevice::WriteOnly));
        file.close();
        CoreBridge core(file.fileName(), nullptr);
        QVERIFY(!core.isValid());
        const auto failure = core.call("app.bootstrap");
        QVERIFY(!failure.ok);
        QVERIFY(!failure.errorMessage.contains("synthetic-private-marker"));
        QVERIFY(!create(file.fileName()));
    }

    void repliesOutliveContext() {
        QTemporaryDir temp;
        QVERIFY(temp.isValid());
        auto context = create(temp.path());
        QVERIFY(context);
        auto error = wm_call_json(context, "app.bootstrap", "{");
        auto success = wm_call_json(context, "screens.list", "{}");
        wm_destroy(context);
        QVERIFY(error && success);
        QVERIFY(QJsonDocument::fromJson(error).object().contains("error"));
        QVERIFY(QJsonDocument::fromJson(success).object().contains("ok"));
        wm_string_free(success);
        wm_string_free(error);
        wm_string_free(nullptr);
        wm_destroy(nullptr);
    }

private:
    static void* create(const QString& path) {
        return wm_create(path.toUtf8().constData(), nullptr, nullptr, nullptr, nullptr, nullptr, nullptr, nullptr,
                         nullptr, nullptr, nullptr, nullptr, nullptr, nullptr);
    }
};

QTEST_GUILESS_MAIN(CoreBridgeTest)
#include "CoreBridgeTest.moc"
