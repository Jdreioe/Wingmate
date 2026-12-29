package io.github.jdreioe.wingmate.infrastructure

/** One MPEG-1 Layer III frame: a header and the audio data for [SAMPLES] samples per channel. */
class Mp3Frame(val bytes: ByteArray, val sampleRate: Int, val channels: Int) {
    companion object {
        const val SAMPLES = 1152
    }
}

/**
 * Cuts MP3 that arrives in arbitrary pieces into whole frames, for decoders that only accept whole ones.
 * Skips a leading ID3 tag. Other MPEG versions and layers yield no frames.
 */
class Mp3FrameReader {
    private var pending = ByteArray(0)
    private var tagBytesLeft = -1L // -1 until enough arrived to see whether there is a tag

    fun read(audio: ByteArray): List<Mp3Frame> {
        pending += audio
        var at = 0
        if (tagBytesLeft < 0) {
            if (pending.size < ID3_HEADER_BYTES) return emptyList()
            tagBytesLeft = id3TagSize()
        }
        val skipped = minOf(tagBytesLeft, pending.size.toLong()).toInt()
        tagBytesLeft -= skipped
        at += skipped

        val frames = mutableListOf<Mp3Frame>()
        while (pending.size - at >= FRAME_HEADER_BYTES) {
            val header = frameHeader(at)
            if (header == null) {
                at += 1 // Look for the next frame.
                continue
            }
            if (pending.size - at < header.size) break
            frames += Mp3Frame(pending.copyOfRange(at, at + header.size), header.sampleRate, header.channels)
            at += header.size
        }
        pending = pending.copyOfRange(at, pending.size)
        return frames
    }

    private fun byte(at: Int): Int = pending[at].toInt() and 0xFF

    private fun id3TagSize(): Long {
        if (byte(0) != 'I'.code || byte(1) != 'D'.code || byte(2) != '3'.code) return 0
        // The size is stored in four bytes of seven bits each.
        return ID3_HEADER_BYTES + (6..9).fold(0L) { size, at -> (size shl 7) or (byte(at) and 0x7F).toLong() }
    }

    private class Header(val size: Int, val sampleRate: Int, val channels: Int)

    private fun frameHeader(at: Int): Header? {
        val isMpeg1Layer3 = byte(at) == 0xFF && (byte(at + 1) and 0xFE) == 0xFA
        val bitrate = BITRATES.getOrNull(byte(at + 2) shr 4) ?: return null
        val sampleRate = SAMPLE_RATES.getOrNull((byte(at + 2) shr 2) and 3) ?: return null
        if (!isMpeg1Layer3 || bitrate == 0) return null
        val padding = (byte(at + 2) shr 1) and 1
        val channels = if (byte(at + 3) shr 6 == 3) 1 else 2
        return Header(144 * bitrate * 1000 / sampleRate + padding, sampleRate, channels)
    }

    private companion object {
        const val ID3_HEADER_BYTES = 10
        const val FRAME_HEADER_BYTES = 4
        val BITRATES = listOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        val SAMPLE_RATES = listOf(44_100, 48_000, 32_000)
    }
}
