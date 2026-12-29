package io.github.jdreioe.wingmate.infrastructure

/** A piece of speech a player can use on its own. */
sealed interface SpeechPiece {
    val sampleRate: Int
    val channels: Int
}

/** One MPEG Layer III frame: a header and the audio data for [samples] samples per channel. */
class Mp3Frame(
    val bytes: ByteArray,
    override val sampleRate: Int,
    override val channels: Int,
    val samples: Int,
) : SpeechPiece

/** Whole 16-bit little-endian samples. */
class PcmSound(val bytes: ByteArray, override val sampleRate: Int, override val channels: Int) : SpeechPiece

/** Cuts MP3 or WAV that arrives in arbitrary pieces into usable ones. The first bytes tell which of the two it is. */
class ArrivingSpeechReader {
    private var start: ByteArray? = ByteArray(0)
    private var wav: WavReader? = null
    private val mp3 = Mp3FrameReader()

    fun read(audio: ByteArray): List<SpeechPiece> {
        var next = audio
        start?.let {
            next = it + audio
            if (next.size < 4) {
                start = next
                return emptyList()
            }
            start = null
            if (WavHeader.startsWith(next)) wav = WavReader()
        }
        return wav?.read(next) ?: mp3.read(next)
    }
}

/** Reads WAV with the header [WavHeader] writes. */
private class WavReader {
    private var pending = ByteArray(0)
    private var sampleRate = 0
    private var channels = 0

    fun read(audio: ByteArray): List<PcmSound> {
        pending += audio
        if (sampleRate == 0) {
            if (pending.size < WavHeader.BYTES) return emptyList()
            channels = number(at = 22, bytes = 2)
            sampleRate = number(at = 24, bytes = 4)
            pending = pending.copyOfRange(WavHeader.BYTES, pending.size)
        }
        val whole = pending.size - pending.size % (2 * channels)
        if (whole == 0) return emptyList()
        val sound = PcmSound(pending.copyOf(whole), sampleRate, channels)
        pending = pending.copyOfRange(whole, pending.size)
        return listOf(sound)
    }

    private fun number(at: Int, bytes: Int): Int =
        (0 until bytes).sumOf { (pending[at + it].toInt() and 0xFF) shl (8 * it) }
}

/**
 * Cuts MP3 into whole frames, for decoders that only accept whole ones.
 * Skips a leading ID3 tag. MPEG 2.5 and other layers yield no frames.
 */
private class Mp3FrameReader {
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
            frames += Mp3Frame(pending.copyOfRange(at, at + header.size), header.sampleRate, header.channels, header.samples)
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

    private class Header(val size: Int, val sampleRate: Int, val channels: Int, val samples: Int)

    /** What differs between the MPEG versions. MPEG-2 has the lower sample rates and half as many samples per frame. */
    private enum class Version(val samples: Int, val bitrates: List<Int>, val sampleRates: List<Int>) {
        Mpeg1(
            samples = 1152,
            bitrates = listOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320),
            sampleRates = listOf(44_100, 48_000, 32_000),
        ),
        Mpeg2(
            samples = 576,
            bitrates = listOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160),
            sampleRates = listOf(22_050, 24_000, 16_000),
        ),
    }

    private fun frameHeader(at: Int): Header? {
        if (byte(at) != 0xFF) return null
        val version = when (byte(at + 1) and 0xFE) {
            0xFA -> Version.Mpeg1
            0xF2 -> Version.Mpeg2
            else -> return null
        }
        val bitrate = version.bitrates.getOrNull(byte(at + 2) shr 4) ?: return null
        val sampleRate = version.sampleRates.getOrNull((byte(at + 2) shr 2) and 3) ?: return null
        if (bitrate == 0) return null
        val padding = (byte(at + 2) shr 1) and 1
        val channels = if (byte(at + 3) shr 6 == 3) 1 else 2
        return Header(version.samples / 8 * bitrate * 1000 / sampleRate + padding, sampleRate, channels, version.samples)
    }

    private companion object {
        const val ID3_HEADER_BYTES = 10
        const val FRAME_HEADER_BYTES = 4
    }
}
