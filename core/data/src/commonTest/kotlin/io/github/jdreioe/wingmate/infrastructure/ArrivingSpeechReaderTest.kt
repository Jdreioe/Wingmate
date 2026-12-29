package io.github.jdreioe.wingmate.infrastructure

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArrivingSpeechReaderTest {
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
            val reader = ArrivingSpeechReader()
            val frames = clip.toList().chunked(pieceSize).flatMap { reader.read(it.toByteArray()) }
            assertEquals(expected.map { it.toList() }, frames.map { (it as Mp3Frame).bytes.toList() }, "pieces of $pieceSize")
            assertTrue(frames.all { it.sampleRate == 44_100 && it.channels == 1 })
        }
    }

    @Test
    fun anUnfinishedFrameWaitsForTheRest() {
        val reader = ArrivingSpeechReader()
        val whole = frame(1, false)
        assertEquals(0, reader.read(whole.copyOf(300)).size)
        assertEquals(1, reader.read(whole.copyOfRange(300, whole.size)).size)
    }

    @Test
    fun otherAudioYieldsNoFrames() {
        assertEquals(0, ArrivingSpeechReader().read("OggS".encodeToByteArray() + ByteArray(2000)).size)
    }

    @Test
    fun mpeg2FramesAreHalfAsLong() {
        // 160 kbit/s, 24 kHz, mono, as Azure sends it.
        val frame = byteArrayOf(-1, 0xF3.toByte(), 0xE4.toByte(), 0xC4.toByte()) + ByteArray(476)
        val frames = ArrivingSpeechReader().read(frame + frame).map { it as Mp3Frame }
        assertEquals(listOf(480, 480), frames.map { it.bytes.size })
        assertTrue(frames.all { it.sampleRate == 24_000 && it.channels == 1 && it.samples == 576 })
    }

    @Test
    fun wavYieldsWholeSamplesHoweverItWasSplit() {
        val samples = ByteArray(300) { it.toByte() }
        val clip = WavHeader.of(sampleRate = 24_000, channels = 1) + samples
        for (pieceSize in listOf(1, 7, 45, clip.size)) {
            val reader = ArrivingSpeechReader()
            val sounds = clip.toList().chunked(pieceSize).flatMap { reader.read(it.toByteArray()) }.map { it as PcmSound }
            assertEquals(samples.toList(), sounds.flatMap { it.bytes.toList() }, "pieces of $pieceSize")
            assertTrue(sounds.all { it.sampleRate == 24_000 && it.channels == 1 && it.bytes.size % 2 == 0 })
        }
    }
}
