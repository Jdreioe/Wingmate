package io.github.jdreioe.wingmate.infrastructure

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.AVFAudio.AVAudioCompressedBuffer
import platform.AVFAudio.AVAudioConverter
import platform.AVFAudio.AVAudioConverterInputStatus_HaveData
import platform.AVFAudio.AVAudioConverterInputStatus_NoDataNow
import platform.AVFAudio.AVAudioConverterOutputStatus_Error
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioEngineConfigurationChangeNotification
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPlayerNode
import platform.AVFAudio.AVAudioPlayerNodeCompletionDataPlayedBack
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.CoreAudioTypes.AudioStreamBasicDescription
import platform.CoreAudioTypes.kAudioFormatMPEGLayer3
import platform.Foundation.NSNotificationCenter
import platform.darwin.NSObjectProtocol
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.posix.memcpy

/**
 * Plays MP3 or WAV while it is still being received, which AVAudioPlayer cannot do. Use it on the main thread only.
 *
 * It gives up when the audio cannot be decoded or the output changes, for example when headphones are
 * plugged in. [onBroken] then receives how many seconds were heard, so the caller can continue the
 * finished clip there. [onEnded] runs once everything was heard. Neither runs after [stop].
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosArrivingSpeechPlayer(
    private val volume: Float,
    private val onStarted: () -> Unit,
    private val onEnded: () -> Unit,
    private val onInterrupted: () -> Unit,
    private val onBroken: (heardSeconds: Double) -> Unit,
) {
    private enum class State { Waiting, Playing, Done }

    private class Decoder(val input: AVAudioFormat, val converter: AVAudioConverter)

    private val engine = AVAudioEngine()
    private val node = AVAudioPlayerNode()
    private val reader = ArrivingSpeechReader()
    private val observers = mutableListOf<NSObjectProtocol>()

    private var state = State.Waiting
    private var output: AVAudioFormat? = null
    private var decoder: Decoder? = null // Only for MP3.
    private var paused = false
    private var complete = false
    private var waitingBuffers = 0
    private var heardSeconds = 0.0

    fun append(audio: ByteArray) {
        if (state == State.Done) return
        val pieces = reader.read(audio)
        if (pieces.isEmpty()) return
        if (!play(pieces)) breakOff()
    }

    /** No more audio will come. */
    fun complete() {
        complete = true
        // Nothing could be decoded: leave the clip to the caller.
        if (state == State.Waiting) breakOff() else endWhenHeard()
    }

    fun pause() {
        paused = true
        node.pause()
    }

    fun resume() {
        paused = false
        // Playing on an engine that just stopped would crash; breakOff follows then.
        if (state == State.Playing && engine.running) node.play()
    }

    fun stop() {
        if (state == State.Done) return
        state = State.Done
        observers.forEach(NSNotificationCenter.defaultCenter::removeObserver)
        observers.clear()
        node.stop()
        engine.stop()
    }

    private fun breakOff() {
        stop()
        onBroken(heardSeconds)
    }

    private fun endWhenHeard() {
        if (state != State.Playing || !complete || waitingBuffers > 0) return
        stop()
        onEnded()
    }

    private fun play(pieces: List<SpeechPiece>): Boolean {
        val output = output ?: start(pieces.first())?.also { output = it } ?: return false
        val frames = pieces.filterIsInstance<Mp3Frame>()
        val sounds = if (frames.isEmpty()) {
            pieces.filterIsInstance<PcmSound>().map { samples(it, output) }
        } else {
            listOf(decode(frames, output) ?: return false)
        }
        // The decoder needs a few frames before the first sound.
        sounds.filter { it.frameLength > 0u }.forEach { schedule(it, output) }
        return true
    }

    private fun schedule(sound: AVAudioPCMBuffer, output: AVAudioFormat) {
        val seconds = sound.frameLength.toDouble() / output.sampleRate
        waitingBuffers += 1
        node.scheduleBuffer(sound, completionCallbackType = AVAudioPlayerNodeCompletionDataPlayedBack) { _ ->
            dispatch_async(dispatch_get_main_queue()) {
                // A stopping engine also returns the buffers it never played.
                if (state == State.Playing && engine.running) {
                    waitingBuffers -= 1
                    heardSeconds += seconds
                    endWhenHeard()
                }
            }
        }
    }

    /** Starts the output for sound like [first], and returns its format. */
    private fun start(first: SpeechPiece): AVAudioFormat? {
        val output = AVAudioFormat(standardFormatWithSampleRate = first.sampleRate.toDouble(), channels = first.channels.toUInt())
        engine.attachNode(node)
        engine.connect(node, engine.mainMixerNode, output)
        node.volume = volume
        observe(AVAudioEngineConfigurationChangeNotification, engine, ::breakOff)
        observe(AVAudioSessionInterruptionNotification, null) {
            // A phone call or Siri took the output, as it also ends speech played by AVAudioPlayer.
            if (!engine.running) {
                stop()
                onInterrupted()
            }
        }
        if (!engine.startAndReturnError(null)) return null
        state = State.Playing
        if (!paused) node.play()
        onStarted()
        return output
    }

    private fun createDecoder(first: Mp3Frame, output: AVAudioFormat): Decoder {
        val input = memScoped {
            val description = alloc<AudioStreamBasicDescription> {
                mSampleRate = first.sampleRate.toDouble()
                mFormatID = kAudioFormatMPEGLayer3
                mFormatFlags = 0u
                mBytesPerPacket = 0u // Frames differ in size.
                mFramesPerPacket = first.samples.toUInt()
                mBytesPerFrame = 0u
                mChannelsPerFrame = first.channels.toUInt()
                mBitsPerChannel = 0u
                mReserved = 0u
            }
            AVAudioFormat(streamDescription = description.ptr)
        }
        return Decoder(input, AVAudioConverter(fromFormat = input, toFormat = output))
    }

    private fun observe(name: String?, source: Any?, action: () -> Unit) {
        observers += NSNotificationCenter.defaultCenter.addObserverForName(name, source, queue = null) { _ ->
            dispatch_async(dispatch_get_main_queue()) { if (state != State.Done) action() }
        }
    }

    private fun samples(sound: PcmSound, output: AVAudioFormat): AVAudioPCMBuffer {
        val count = sound.bytes.size / (2 * sound.channels)
        val buffer = AVAudioPCMBuffer(output, frameCapacity = count.toUInt())
        for (channel in 0 until sound.channels) {
            val target = buffer.floatChannelData!![channel]!!
            for (index in 0 until count) {
                val at = 2 * (index * sound.channels + channel)
                val sample = (sound.bytes[at].toInt() and 0xFF) or (sound.bytes[at + 1].toInt() shl 8)
                target[index] = sample / 32_768f
            }
        }
        buffer.frameLength = count.toUInt()
        return buffer
    }

    private fun decode(frames: List<Mp3Frame>, output: AVAudioFormat): AVAudioPCMBuffer? {
        val decoder = decoder ?: createDecoder(frames.first(), output).also { decoder = it }
        val compressed = AVAudioCompressedBuffer(
            format = decoder.input,
            packetCapacity = frames.size.toUInt(),
            maximumPacketSize = frames.maxOf { it.bytes.size }.toLong(),
        )
        val packets = compressed.packetDescriptions ?: return null
        var offset = 0
        frames.forEachIndexed { index, frame ->
            frame.bytes.usePinned { bytes ->
                memcpy(interpretCPointer<ByteVar>(compressed.data!!.rawValue + offset.toLong()), bytes.addressOf(0), frame.bytes.size.toULong())
            }
            packets[index].apply {
                mStartOffset = offset.toLong()
                mVariableFramesInPacket = 0u
                mDataByteSize = frame.bytes.size.toUInt()
            }
            offset += frame.bytes.size
        }
        compressed.byteLength = offset.toUInt()
        compressed.packetCount = frames.size.toUInt()

        // Room for a frame the decoder held back earlier.
        val sound = AVAudioPCMBuffer(output, frameCapacity = ((frames.size + 2) * frames.first().samples).toUInt())
        var given = false
        val status = decoder.converter.convertToBuffer(sound, error = null) { _, inputStatus ->
            if (given) {
                inputStatus!!.pointed.value = AVAudioConverterInputStatus_NoDataNow
                null
            } else {
                given = true
                inputStatus!!.pointed.value = AVAudioConverterInputStatus_HaveData
                compressed
            }
        }
        return sound.takeIf { status != AVAudioConverterOutputStatus_Error }
    }
}
