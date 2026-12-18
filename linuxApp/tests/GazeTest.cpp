#include "GazeDwell.h"
#include "GazeProtocol.h"
#include "TobiifreeClient.h"

#include <QLocalServer>
#include <QLocalSocket>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QtEndian>
#include <QtTest/QtTest>

#include <bit>
#include <limits>

namespace {

constexpr quint32 AllFields = 0x003fffff;
constexpr quint32 NotDetected = 4;

// A synthetic tobiifreed gaze message laid out like the daemon's 392-byte GazeSample.
QByteArray gazeMessage(double x, double y, quint32 validLeft = 0, quint32 validRight = 0,
                       quint32 mask = AllFields, int payloadSize = GazeFrameDecoder::GazeFrameSize) {
    QByteArray message(5 + payloadSize, '\0');
    message[0] = 0x01;
    qToLittleEndian<quint32>(payloadSize, message.data() + 1);
    char* p = message.data() + 5;
    if (payloadSize >= 56) {
        qToLittleEndian<quint32>(mask, p);
        qToLittleEndian<quint32>(validLeft, p + 8);
        qToLittleEndian<quint32>(validRight, p + 12);
        qToLittleEndian<quint64>(std::bit_cast<quint64>(x), p + 40);
        qToLittleEndian<quint64>(std::bit_cast<quint64>(y), p + 48);
    }
    return message;
}

QByteArray message(quint8 type, const QByteArray& payload) {
    QByteArray m(5, '\0');
    m[0] = static_cast<char>(type);
    qToLittleEndian<quint32>(payload.size(), m.data() + 1);
    return m + payload;
}

// Feeds valid samples at `point` every 30 ms from `from` until `to` and returns what fired.
QList<GazeDwell::Event> stare(GazeDwell& dwell, QPointF point, qint64 from, qint64 to, qreal wobble = 0) {
    QList<GazeDwell::Event> fired;
    int i = 0;
    for (qint64 t = from; t <= to; t += 30, ++i) {
        const qreal dx = (i % 2 ? wobble : -wobble);
        const auto event = dwell.update(point + QPointF(dx, 0), t);
        if (!std::holds_alternative<std::monostate>(event)) fired.append(event);
    }
    return fired;
}

GazeDwell dwellWith(int dwellMillis, qreal tolerance, int blinkMillis = 300) {
    GazeDwell dwell;
    dwell.setOptions({dwellMillis, tolerance, blinkMillis});
    return dwell;
}

bool isClickAt(const GazeDwell::Event& e, QPointF at) {
    const auto* click = std::get_if<GazeDwell::Click>(&e);
    return click && QLineF(click->at, at).length() < 1.0;
}

bool isCorner(const GazeDwell::Event& e, int id) {
    const auto* corner = std::get_if<GazeDwell::CornerFired>(&e);
    return corner && corner->id == id;
}

QList<GazeSample> decodeAll(const QByteArray& bytes, GazeFrameDecoder::Status expected = GazeFrameDecoder::Status::Ok) {
    GazeFrameDecoder decoder;
    QList<GazeSample> out;
    const auto status = decoder.feed(bytes, out);
    if (status != expected) qWarning("unexpected decoder status");
    return out;
}

} // namespace

class GazeTest : public QObject {
    Q_OBJECT

private slots:
    void subscribeCommandMatchesDaemon() {
        QCOMPARE(GazeFrameDecoder::subscribeCommand(), QByteArray::fromHex("010400000000050000"));
    }

    void decodesFramesSplitAcrossReads() {
        GazeFrameDecoder decoder;
        QList<GazeSample> out;
        const QByteArray bytes = gazeMessage(0.25, 0.75) + gazeMessage(0.5, 0.5);
        for (char byte : bytes) QCOMPARE(decoder.feed(QByteArray(1, byte), out), GazeFrameDecoder::Status::Ok);
        QCOMPARE(out.size(), 2);
        QVERIFY(out[0].valid);
        QCOMPARE(out[0].x, 0.25);
        QCOMPARE(out[0].y, 0.75);
        QVERIFY(out[1].valid);
    }

    void skipsMessagesWingmateDoesNotUse() {
        const auto out = decodeAll(message(0x02, "\x02reply") + message(0x03, QByteArray(16, '\0'))
                                   + message(0xFF, QByteArray(4, '\0')) + gazeMessage(0.1, 0.2));
        QCOMPARE(out.size(), 1);
        QVERIFY(out[0].valid);
    }

    void failsClosedOnUnexpectedGazeLength() {
        GazeFrameDecoder decoder;
        QList<GazeSample> out;
        // 232 bytes is the size upstream's ARCHITECTURE.md still documents.
        QCOMPARE(decoder.feed(gazeMessage(0.5, 0.5, 0, 0, AllFields, 232), out), GazeFrameDecoder::Status::Incompatible);
        QCOMPARE(decoder.feed(gazeMessage(0.5, 0.5), out), GazeFrameDecoder::Status::Incompatible);
        QVERIFY(out.isEmpty());
        decoder.reset();
        QCOMPARE(decoder.feed(gazeMessage(0.5, 0.5), out), GazeFrameDecoder::Status::Ok);
        QCOMPARE(out.size(), 1);
    }

    void failsClosedOnOversizedPayload() {
        QByteArray header(5, '\0');
        header[0] = 0x02;
        qToLittleEndian<quint32>(1u << 20, header.data() + 1);
        GazeFrameDecoder decoder;
        QList<GazeSample> out;
        QCOMPARE(decoder.feed(header, out), GazeFrameDecoder::Status::Incompatible);
    }

    void truncatedFrameWaitsForTheRest() {
        GazeFrameDecoder decoder;
        QList<GazeSample> out;
        const QByteArray bytes = gazeMessage(0.5, 0.5);
        QCOMPARE(decoder.feed(bytes.left(100), out), GazeFrameDecoder::Status::Ok);
        QVERIFY(out.isEmpty());
        QCOMPARE(decoder.feed(bytes.mid(100), out), GazeFrameDecoder::Status::Ok);
        QCOMPARE(out.size(), 1);
    }

    void onlyOnScreenGazeWithAValidEyeIsValid_data() {
        QTest::addColumn<QByteArray>("frame");
        QTest::addColumn<bool>("valid");
        QTest::newRow("both eyes") << gazeMessage(0.5, 0.5) << true;
        QTest::newRow("one eye") << gazeMessage(0.5, 0.5, NotDetected, 0) << true;
        QTest::newRow("screen edges") << gazeMessage(0.0, 1.0) << true;
        QTest::newRow("no eyes") << gazeMessage(0.5, 0.5, NotDetected, NotDetected) << false;
        // Seen on a real TD-I13 with nobody present.
        QTest::newRow("one eye, off screen") << gazeMessage(-1.0, -1.0, NotDetected, 0) << false;
        QTest::newRow("just off screen") << gazeMessage(1.0001, 0.5) << false;
        QTest::newRow("not a number") << gazeMessage(std::numeric_limits<double>::quiet_NaN(), 0.5) << false;
        QTest::newRow("gaze field missing") << gazeMessage(0.5, 0.5, 0, 0, AllFields & ~(1u << 6)) << false;
        QTest::newRow("validity field missing") << gazeMessage(0.5, 0.5, 0, 0, AllFields & ~(1u << 2)) << false;
    }

    void onlyOnScreenGazeWithAValidEyeIsValid() {
        QFETCH(QByteArray, frame);
        QFETCH(bool, valid);
        const auto out = decodeAll(frame);
        QCOMPARE(out.size(), 1);
        QCOMPARE(out[0].valid, valid);
    }

    void dwellClicksOnceAtTheFixation() {
        auto dwell = dwellWith(1000, 20);
        const auto fired = stare(dwell, {500, 300}, 0, 3000, 8);
        // Staring on after the click never repeats it.
        QCOMPARE(fired.size(), 1);
        QVERIFY(isClickAt(fired[0], {500, 300}));
    }

    void dwellClicksOnlyAfterTheFullDwell() {
        auto dwell = dwellWith(1000, 20);
        QVERIFY(stare(dwell, {500, 300}, 0, 990).isEmpty());
        QVERIFY(dwell.progress() > 0.9);
        QCOMPARE(stare(dwell, {500, 300}, 1020, 1020).size(), 1);
    }

    void leavingTheToleranceRearmsAndRestarts() {
        auto dwell = dwellWith(1000, 20);
        QCOMPARE(stare(dwell, {500, 300}, 0, 1200).size(), 1);
        // Moving beyond the radius starts a fresh, armed dwell at the new point.
        QVERIFY(stare(dwell, {560, 300}, 1230, 2200).isEmpty());
        const auto fired = stare(dwell, {560, 300}, 2230, 2300);
        QCOMPARE(fired.size(), 1);
        QVERIFY(isClickAt(fired[0], {560, 300}));
    }

    void wanderingNeverClicks() {
        auto dwell = dwellWith(1000, 20);
        int fired = 0;
        for (qint64 t = 0; t < 5000; t += 30) {
            const auto e = dwell.update(QPointF(100 + (t / 30) * 25 % 800, 300), t);
            fired += !std::holds_alternative<std::monostate>(e);
        }
        QCOMPARE(fired, 0);
    }

    void blinkHoldsDwellWithoutAdvancingIt() {
        auto dwell = dwellWith(1000, 20, 300);
        QVERIFY(stare(dwell, {500, 300}, 0, 600).isEmpty());
        QVERIFY(std::holds_alternative<std::monostate>(dwell.update(std::nullopt, 700)));
        QVERIFY(dwell.held());
        QVERIFY(std::holds_alternative<std::monostate>(dwell.update(std::nullopt, 880)));
        // 600 ms counted before the blink; the 300 ms gap does not count.
        QVERIFY(stare(dwell, {500, 300}, 900, 1290).isEmpty());
        QVERIFY(!dwell.held());
        QCOMPARE(stare(dwell, {500, 300}, 1320, 1320).size(), 1);
    }

    void longGazeLossCancelsDwell() {
        auto dwell = dwellWith(1000, 20, 300);
        QVERIFY(stare(dwell, {500, 300}, 0, 900).isEmpty());
        dwell.update(std::nullopt, 950);
        dwell.update(std::nullopt, 1201);
        QVERIFY(std::holds_alternative<GazeDwell::NoTarget>(dwell.target()));
        QVERIFY(stare(dwell, {500, 300}, 1230, 2200).isEmpty());
        QCOMPARE(stare(dwell, {500, 300}, 2230, 2260).size(), 1);
    }

    void invalidGazeNeverClicks() {
        auto dwell = dwellWith(1000, 20);
        for (qint64 t = 0; t < 5000; t += 30) QVERIFY(std::holds_alternative<std::monostate>(dwell.update(std::nullopt, t)));
        QCOMPARE(dwell.progress(), 0.0);
    }

    void hotCornersWinOverClicksAndFireOnce() {
        auto dwell = dwellWith(1000, 20);
        dwell.setCorners({{1, {0, 0, 60, 60}}});
        const auto fired = stare(dwell, {20, 20}, 0, 3000, 5);
        QCOMPARE(fired.size(), 1);
        QVERIFY(isCorner(fired[0], 1));
    }

    void restStopsClicksButNotTheRestCorner() {
        auto dwell = dwellWith(1000, 20);
        dwell.setCorners({{1, {0, 0, 60, 60}, true}, {2, {940, 0, 60, 60}, false}});
        dwell.setResting(true);
        QVERIFY(stare(dwell, {500, 300}, 0, 2000).isEmpty());
        QCOMPARE(dwell.progress(), 0.0);
        QVERIFY(stare(dwell, {970, 20}, 2030, 4000).isEmpty());
        const auto fired = stare(dwell, {20, 20}, 4030, 6000);
        QCOMPARE(fired.size(), 1);
        QVERIFY(isCorner(fired[0], 1));
    }

    void resumingRequiresAFreshDwell() {
        auto dwell = dwellWith(1000, 20);
        QVERIFY(stare(dwell, {500, 300}, 0, 600).isEmpty());
        dwell.setResting(true);
        QVERIFY(stare(dwell, {500, 300}, 630, 900).isEmpty());
        dwell.setResting(false);
        QVERIFY(stare(dwell, {500, 300}, 930, 1900).isEmpty());
        QCOMPARE(stare(dwell, {500, 300}, 1930, 1960).size(), 1);
    }

    void clientStreamsGazeFromDaemon() {
        QTemporaryDir dir;
        QLocalServer daemon;
        QVERIFY(daemon.listen(dir.filePath(QStringLiteral("gaze.sock"))));
        TobiifreeClient client(daemon.fullServerName());
        QSignalSpy samples(&client, &TobiifreeClient::sampleReceived);
        client.setEnabled(true);

        QTRY_VERIFY(daemon.hasPendingConnections());
        QLocalSocket* peer = daemon.nextPendingConnection();
        QByteArray received;
        QTRY_VERIFY((received += peer->readAll()) == GazeFrameDecoder::subscribeCommand());
        QCOMPARE(client.state(), TobiifreeClient::State::GazeLost);

        peer->write(gazeMessage(0.4, 0.6));
        QTRY_COMPARE(samples.size(), 1);
        QCOMPARE(client.state(), TobiifreeClient::State::Connected);
        QVERIFY(samples[0][0].value<GazeSample>().valid);

        peer->write(gazeMessage(0.5, 0.5, NotDetected, NotDetected));
        QTRY_COMPARE(client.state(), TobiifreeClient::State::GazeLost);
    }

    void clientRecoversWhenTheDaemonRestarts() {
        QTemporaryDir dir;
        const QString path = dir.filePath(QStringLiteral("gaze.sock"));
        TobiifreeClient client(path);
        client.setEnabled(true);
        QTRY_COMPARE(client.state(), TobiifreeClient::State::Unavailable);

        QLocalServer daemon;
        QVERIFY(daemon.listen(path));
        QTRY_VERIFY(daemon.hasPendingConnections());
        QLocalSocket* peer = daemon.nextPendingConnection();
        peer->write(gazeMessage(0.5, 0.5));
        QTRY_COMPARE(client.state(), TobiifreeClient::State::Connected);

        delete peer;
        daemon.close();
        QTRY_COMPARE(client.state(), TobiifreeClient::State::Unavailable);
        QVERIFY(daemon.listen(path));
        QTRY_VERIFY(daemon.hasPendingConnections());
        daemon.nextPendingConnection()->write(gazeMessage(0.5, 0.5));
        QTRY_COMPARE(client.state(), TobiifreeClient::State::Connected);
    }

    void clientRejectsAnIncompatibleDaemon() {
        QTemporaryDir dir;
        QLocalServer daemon;
        QVERIFY(daemon.listen(dir.filePath(QStringLiteral("gaze.sock"))));
        TobiifreeClient client(daemon.fullServerName());
        QSignalSpy samples(&client, &TobiifreeClient::sampleReceived);
        client.setEnabled(true);
        QTRY_VERIFY(daemon.hasPendingConnections());
        QLocalSocket* peer = daemon.nextPendingConnection();
        peer->write(gazeMessage(0.5, 0.5, 0, 0, AllFields, 232));
        QTRY_COMPARE(client.state(), TobiifreeClient::State::Incompatible);
        QTRY_COMPARE(peer->state(), QLocalSocket::UnconnectedState);
        QVERIFY(samples.isEmpty());
    }

    void disablingDisconnects() {
        QTemporaryDir dir;
        QLocalServer daemon;
        QVERIFY(daemon.listen(dir.filePath(QStringLiteral("gaze.sock"))));
        TobiifreeClient client(daemon.fullServerName());
        client.setEnabled(true);
        QTRY_VERIFY(daemon.hasPendingConnections());
        QLocalSocket* peer = daemon.nextPendingConnection();
        client.setEnabled(false);
        QCOMPARE(client.state(), TobiifreeClient::State::Disabled);
        QTRY_COMPARE(peer->state(), QLocalSocket::UnconnectedState);
        QTest::qWait(TobiifreeClient::FirstRetryMillis * 2);
        QVERIFY(!daemon.hasPendingConnections());
    }
};

QTEST_GUILESS_MAIN(GazeTest)
#include "GazeTest.moc"
