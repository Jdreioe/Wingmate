package io.github.jdreioe.wingmate.infrastructure

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.SystemClock
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/**
 * Plays MP3 or WAV while it is still being received. MediaPlayer can do that too, but it reads tens of kilobytes
 * ahead before the first sound, which took about 0.4 seconds longer on an emulator.
 *
 * [onStarted] runs when the first sound is on its way, and [onEnded] once with whether everything
 * was played. Neither runs after [stop].
 */
internal class ArrivingSpeechPlayer(
    private val attributes: AudioAttributes,
    private val output: AudioDeviceInfo?,
    private val volume: Float?,
    private val onStarted: () -> Unit,
    private val onEnded: (played: Boolean) -> Unit,
) {
    private enum class Arrival { Ongoing, Complete }

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    // Guarded by lock.
    private val pieces = ArrayDeque<SpeechPiece>()
    private var arrival = Arrival.Ongoing
    private var paused = false
    private var stopped = false
    private var track: AudioTrack? = null

    private val reader = ArrivingSpeechReader() // Only used by append.

    init {
        thread(name = "arriving-speech") { run() }
    }

    fun append(audio: ByteArray) {
        val arrived = reader.read(audio)
        lock.withLock {
            pieces += arrived
            changed.signalAll()
        }
    }

    /** No more audio will come. */
    fun complete() = lock.withLock {
        arrival = Arrival.Complete
        changed.signalAll()
    }

    fun pause() = lock.withLock {
        paused = true
        track?.pause()
    }

    fun resume() = lock.withLock {
        paused = false
        if (!stopped) track?.play()
        changed.signalAll()
    }

    fun stop() = lock.withLock {
        stopped = true
        // Also releases a write that waits for room.
        runCatching {
            track?.pause()
            track?.flush()
        }
        changed.signalAll()
    }

    /** How much was played, in milliseconds. */
    fun positionMs(): Long = lock.withLock {
        track?.let { it.playbackHeadPosition.toLong() * 1000 / it.sampleRate } ?: 0
    }

    private fun run() {
        var decoder: MediaCodec? = null
        val played = runCatching {
            when (val first = awaitPiece()) {
                null -> false
                is PcmSound -> playPcm()
                is Mp3Frame -> createDecoder(first).also { decoder = it }.let(::playMp3)
            }
        }.getOrDefault(false)
        val wasStopped = lock.withLock {
            track?.let { runCatching { it.release() } }
            track = null
            stopped
        }
        decoder?.let { runCatching { it.release() } }
        if (!wasStopped) onEnded(played)
    }

    /** The next piece, left in the queue. Null when there are no more, or playback stopped. */
    private fun awaitPiece(): SpeechPiece? = lock.withLock {
        while (pieces.isEmpty() && arrival == Arrival.Ongoing && !stopped) changed.await()
        pieces.firstOrNull().takeUnless { stopped }
    }

    private fun createDecoder(frame: Mp3Frame): MediaCodec {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_MPEG, frame.sampleRate, frame.channels)
        return MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_MPEG).apply {
            configure(format, null, null, 0)
            start()
        }
    }

    private fun playPcm(): Boolean {
        var samplesWritten = 0L
        while (true) {
            val sound = awaitPiece() as? PcmSound ?: break
            lock.withLock { pieces.removeFirst() }
            if (!write(currentTrack() ?: openTrack(sound.sampleRate, sound.channels), sound.bytes)) return false
            samplesWritten += sound.bytes.size / (2 * sound.channels)
        }
        return playOut(samplesWritten)
    }

    private fun playMp3(decoder: MediaCodec): Boolean {
        val info = MediaCodec.BufferInfo()
        var timeUs = 0L
        var allDecoderInputSent = false
        var decoding = 0 // Frames sent to the decoder that have not come back as sound.
        var samplesWritten = 0L
        while (true) {
            // Only wait for the network when the decoder has nothing left to do.
            if (!allDecoderInputSent && decoding == 0) awaitPiece()
            if (lock.withLock { stopped }) return false

            if (!allDecoderInputSent) {
                val (frame, isLast) = lock.withLock {
                    pieces.firstOrNull() as? Mp3Frame to (pieces.isEmpty() && arrival == Arrival.Complete)
                }
                val input = if (frame != null || isLast) decoder.dequeueInputBuffer(0) else -1
                if (input >= 0) {
                    if (frame != null) {
                        decoder.getInputBuffer(input)!!.put(frame.bytes)
                        decoder.queueInputBuffer(input, 0, frame.bytes.size, timeUs, 0)
                        timeUs += frame.samples * 1_000_000L / frame.sampleRate
                        lock.withLock { pieces.removeFirst() }
                        decoding += 1
                    } else {
                        decoder.queueInputBuffer(input, 0, 0, timeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        allDecoderInputSent = true
                    }
                }
            }

            val index = decoder.dequeueOutputBuffer(info, DECODER_WAIT_US)
            if (index < 0) {
                // Decoders may hold a frame back until the next one comes.
                if (index == MediaCodec.INFO_TRY_AGAIN_LATER) decoding = 0
                continue
            }
            decoding = (decoding - 1).coerceAtLeast(0)
            if (info.size > 0) {
                val format = decoder.outputFormat
                val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val speaker = currentTrack() ?: openTrack(sampleRate, channels)
                val sound = ByteArray(info.size)
                decoder.getOutputBuffer(index)!!.apply { position(info.offset) }.get(sound)
                if (!write(speaker, sound)) return false
                samplesWritten += info.size / (2 * channels)
            }
            decoder.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return playOut(samplesWritten)
        }
    }

    private fun currentTrack(): AudioTrack? = lock.withLock { track }

    /** Waits until all [samples] were heard. */
    private fun playOut(samples: Long): Boolean {
        val speaker = currentTrack() ?: return false
        // Silence pushes out what is still buffered. AudioTrack.stop() would too, but it resets the position.
        val silence = ByteArray(speaker.bufferSizeInFrames * 2 * speaker.channelCount)
        return write(speaker, silence) && awaitPlayedOut(samples)
    }

    private fun openTrack(sampleRate: Int, channels: Int): AudioTrack {
        val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val smallest = AudioTrack.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        val opened = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(sampleRate).setChannelMask(mask)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(smallest, sampleRate * channels * 2 * BUFFER_MS / 1000))
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) output?.let { opened.preferredDevice = it }
        volume?.let(opened::setVolume)
        val started = lock.withLock {
            track = opened
            if (!paused && !stopped) opened.play()
            !stopped
        }
        if (started) onStarted()
        return opened
    }

    private fun write(speaker: AudioTrack, sound: ByteArray): Boolean {
        var written = 0
        while (written < sound.size) {
            lock.withLock {
                while (paused && !stopped) changed.await()
                if (stopped) return false
            }
            // Pausing cuts a waiting write short, and the rest follows after resuming.
            val count = speaker.write(sound, written, sound.size - written)
            if (count < 0) return false
            written += count
        }
        return true
    }

    private fun awaitPlayedOut(samples: Long): Boolean = lock.withLock {
        val speaker = track ?: return false
        var position = -1
        var movedAt = SystemClock.elapsedRealtime()
        while (!stopped) {
            val now = speaker.playbackHeadPosition
            if (now >= samples) return true
            if (now != position || paused) {
                position = now
                movedAt = SystemClock.elapsedRealtime()
            }
            if (SystemClock.elapsedRealtime() - movedAt > STUCK_MS) return false
            changed.awaitNanos(POLL_NANOS)
        }
        false
    }

    private companion object {
        const val BUFFER_MS = 100
        const val DECODER_WAIT_US = 10_000L
        const val POLL_NANOS = 20_000_000L
        const val STUCK_MS = 500L
    }
}
