#pragma once

#include <QByteArray>
#include <QList>

// One gaze sample from tobiifreed, normalized to the daemon's display area.
// Samples stay in memory only: never log, persist or send coordinates.
struct GazeSample {
    // At least one eye is valid and the combined point lies on the display.
    bool valid = false;
    // Meaningful only when valid; both lie in [0, 1].
    double x = 0;
    double y = 0;
};

// Incremental decoder for tobiifreed's socket stream: [u8 type][u32 LE length][payload].
// It reads only the pinned GazeSample fields and fails closed on any frame it cannot trust,
// because the daemon copies a native struct whose layout has already changed upstream.
class GazeFrameDecoder {
public:
    enum class Status { Ok, Incompatible };

    // Gaze payload size of the supported tobiifreed protocol.
    static constexpr int GazeFrameSize = 392;

    // Appends bytes and decodes every complete message into `out`. After Incompatible,
    // further input is ignored until reset().
    Status feed(const QByteArray& bytes, QList<GazeSample>& out);
    void reset();

    // The subscribe command Wingmate sends right after connecting.
    static QByteArray subscribeCommand();

private:
    QByteArray m_buffer;
    bool m_failed = false;
};
