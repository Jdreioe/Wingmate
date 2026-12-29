package io.github.jdreioe.wingmate.infrastructure

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Mp3FrameReaderTest {
    // 128 kbit/s, 44.1 kHz, mono, as ElevenLabs sends it. Padding adds one byte to the frame.
    private fun frame(fill: Int, padded: Boolean) =
        byteArrayOf(-1, 0xFB.toByte(), if (padded) 0x92.toByte() else 0x90.toByte(), 0xC4.toByte()) +
            ByteArray((if (padded) 418 else 417) - 4) { fill.toByte() }

    private val tag = "ID3".encodeToByteArray() + byteArrayOf(4, 0, 0, 0, 0, 1, 2) + ByteArray(130) { -1 }

    @Test
    fun framesAreTheSameHoweverTheAudioWasSplit() {
        val expected = listOf(frame(1, false), frame(2, true), frame(3, true))
        val clip = tag + expected[0] + expected[1] + expected[2]
        for (pieceSize in listOf(1, 7, 44, 500, clip.size)) {
            val reader = Mp3FrameReader()
            val frames = clip.toList().chunked(pieceSize).flatMap { reader.read(it.toByteArray()) }
            assertEquals(expected.map { it.toList() }, frames.map { it.bytes.toList() }, "pieces of $pieceSize")
            assertTrue(frames.all { it.sampleRate == 44_100 && it.channels == 1 })
        }
    }

    @Test
    fun anUnfinishedFrameWaitsForTheRest() {
        val reader = Mp3FrameReader()
        val whole = frame(1, false)
        assertEquals(0, reader.read(whole.copyOf(300)).size)
        assertEquals(1, reader.read(whole.copyOfRange(300, whole.size)).size)
    }

    @Test
    fun otherAudioYieldsNoFrames() {
        assertEquals(0, Mp3FrameReader().read("RIFF".encodeToByteArray() + ByteArray(2000)).size)
    }
}
