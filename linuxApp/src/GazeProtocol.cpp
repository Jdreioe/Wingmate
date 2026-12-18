#include "GazeProtocol.h"

#include <QtEndian>

#include <bit>
#include <cmath>
#include <cstring>

namespace {

constexpr int HeaderSize = 5;
constexpr quint8 GazeMessage = 0x01;
constexpr quint8 SubscribeCommand = 0x01;
constexpr quint32 SubscribeMask = 0x500;
// Larger than any daemon reply; a bigger length means a corrupt or foreign stream.
constexpr quint32 MaxPayload = 64 * 1024;

// Pinned GazeSample offsets (tobiifree driver/src/tobiifree_core.zig).
constexpr int PresentMaskOffset = 0;
constexpr int ValidityLeftOffset = 8;
constexpr int ValidityRightOffset = 12;
constexpr int GazePointOffset = 40;

// GAZE_BIT_TIMESTAMP | FRAME_COUNTER | VALIDITY_L | VALIDITY_R | GAZE_2D
constexpr quint32 RequiredBits = 0x4F;
constexpr quint32 EyeValid = 0;

quint32 readU32(const char* p) { return qFromLittleEndian<quint32>(p); }

double readF64(const char* p) { return std::bit_cast<double>(qFromLittleEndian<quint64>(p)); }

bool onDisplay(double v) { return std::isfinite(v) && v >= 0.0 && v <= 1.0; }

GazeSample decodeGaze(const char* p) {
    const bool fieldsPresent = (readU32(p + PresentMaskOffset) & RequiredBits) == RequiredBits;
    const bool eyeValid = readU32(p + ValidityLeftOffset) == EyeValid || readU32(p + ValidityRightOffset) == EyeValid;
    const double x = readF64(p + GazePointOffset);
    const double y = readF64(p + GazePointOffset + 8);
    // A single-eye "valid" frame can still carry an off-screen point, so both must hold.
    if (!fieldsPresent || !eyeValid || !onDisplay(x) || !onDisplay(y)) return {};
    return {true, x, y};
}

} // namespace

GazeFrameDecoder::Status GazeFrameDecoder::feed(const QByteArray& bytes, QList<GazeSample>& out) {
    if (m_failed) return Status::Incompatible;
    m_buffer.append(bytes);
    qsizetype pos = 0;
    while (m_buffer.size() - pos >= HeaderSize) {
        const char* header = m_buffer.constData() + pos;
        const quint8 type = static_cast<quint8>(header[0]);
        const quint32 length = readU32(header + 1);
        if (length > MaxPayload || (type == GazeMessage && length != GazeFrameSize)) {
            m_failed = true;
            m_buffer.clear();
            return Status::Incompatible;
        }
        if (m_buffer.size() - pos - HeaderSize < static_cast<qsizetype>(length)) break;
        if (type == GazeMessage) out.append(decodeGaze(header + HeaderSize));
        // Responses, display-area replies and errors are not used by Wingmate.
        pos += HeaderSize + length;
    }
    m_buffer.remove(0, pos);
    return Status::Ok;
}

void GazeFrameDecoder::reset() {
    m_buffer.clear();
    m_failed = false;
}

QByteArray GazeFrameDecoder::subscribeCommand() {
    QByteArray command(HeaderSize + 4, Qt::Uninitialized);
    command[0] = static_cast<char>(SubscribeCommand);
    qToLittleEndian<quint32>(4, command.data() + 1);
    qToLittleEndian<quint32>(SubscribeMask, command.data() + HeaderSize);
    return command;
}
