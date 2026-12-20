#include "CoreBridge.h"
#include "wingmate_core_capi.h"

#include <QtTest>
#include <future>

class CoreBridgeTest : public QObject {
    Q_OBJECT
private slots:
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
        return wm_create(path.toUtf8().constData(), nullptr, nullptr, nullptr, nullptr, nullptr,
                         nullptr, nullptr, nullptr, nullptr, nullptr, nullptr);
    }
};

QTEST_GUILESS_MAIN(CoreBridgeTest)
#include "CoreBridgeTest.moc"
