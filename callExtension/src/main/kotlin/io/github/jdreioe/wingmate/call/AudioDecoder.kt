package io.github.jdreioe.wingmate.call

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.nio.ByteOrder

/** 16-bit little-endian mono PCM. */
internal class Pcm(val bytes: ByteArray, val sampleRate: Int)

internal object AudioDecoder {
    /** Decodes an encoded audio file (seekable fd, not a pipe) to [Pcm], downmixing to mono. */
    fun decode(fd: FileDescriptor): Pcm {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(fd)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            } ?: error("no audio track")
            extractor.selectTrack(track)
            val inputFormat = extractor.getTrackFormat(track).apply {
                setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            }
            val codec = MediaCodec.createDecoderByType(inputFormat.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(inputFormat, null, null, 0)
                codec.start()
                return drain(extractor, codec, inputFormat)
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun drain(extractor: MediaExtractor, codec: MediaCodec, inputFormat: MediaFormat): Pcm {
        val out = ByteArrayOutputStream()
        var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        while (true) {
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(10_000)
                if (inIndex >= 0) {
                    val size = extractor.readSampleData(codec.getInputBuffer(inIndex)!!, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = codec.dequeueOutputBuffer(info, 10_000)
            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val format = codec.outputFormat
                sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    check(format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT) {
                        "decoder output isn't 16-bit PCM"
                    }
                }
            } else if (outIndex >= 0) {
                val samples = codec.getOutputBuffer(outIndex)!!.order(ByteOrder.LITTLE_ENDIAN).apply {
                    position(info.offset)
                    limit(info.offset + info.size)
                }.asShortBuffer()
                while (samples.remaining() >= channels) {
                    var sum = 0
                    repeat(channels) { sum += samples.get() }
                    val mono = sum / channels
                    out.write(mono and 0xFF)
                    out.write((mono shr 8) and 0xFF)
                }
                codec.releaseOutputBuffer(outIndex, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        check(out.size() > 0) { "no audio decoded" }
        return Pcm(out.toByteArray(), sampleRate)
    }
}
