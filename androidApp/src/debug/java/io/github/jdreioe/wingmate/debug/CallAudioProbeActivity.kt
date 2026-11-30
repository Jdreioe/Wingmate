package io.github.jdreioe.wingmate.debug

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import android.os.Parcel
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import io.github.jdreioe.wingmate.domain.SpeechService
import io.github.jdreioe.wingmate.domain.VoiceRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import org.koin.core.context.GlobalContext
import rikka.shizuku.Shizuku

/**
 * Debug-only probe for #436: which way of playing speech is audible during a phone call, and
 * which one the far end hears.
 *
 * Before the call, "Prepare clips" speaks one short clip per variant through Wingmate's own
 * speech service and selected voice (e.g. ElevenLabs), and keeps a copy of each rendered file.
 * During a speakerphone call, each variant button replays its clip with different audio
 * attributes. Each clip says its own number, so the far end can report which ones they heard.
 * Variant 1 mirrors how Wingmate plays cloud audio today.
 *
 * The Shizuku section sends the same clips to [CallInjectionService], which runs as the shell
 * user and plays them straight into the call uplink instead of out of the speaker.
 *
 * Needs Android 12+ (communication-device API); older devices just close it.
 */
@RequiresApi(Build.VERSION_CODES.S)
class CallAudioProbeActivity : ComponentActivity() {

    private enum class Variant(val label: String, val usage: Int, val requestFocus: Boolean) {
        MediaWithFocus("Media + focus (Wingmate today)", AudioAttributes.USAGE_MEDIA, true),
        MediaNoFocus("Media, no focus", AudioAttributes.USAGE_MEDIA, false),
        VoiceCommunication("Voice communication", AudioAttributes.USAGE_VOICE_COMMUNICATION, true),
        Accessibility("Accessibility", AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY, true),
        Assistant("Assistant", AudioAttributes.USAGE_ASSISTANT, true),
    }

    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var player: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null
    private var log by mutableStateOf("")
    private var clipsReady by mutableStateOf(false)
    private var preparing by mutableStateOf(false)
    private var helper by mutableStateOf<IBinder?>(null)
    private var injecting by mutableStateOf(false)

    private val helperArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, CallInjectionService::class.java.name))
            .daemon(false)
            .processNameSuffix("call_probe")
            .debuggable(true)
            .version(1)
    }
    private val helperConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            helper = service
            lifecycleScope.launch { log = "Shizuku helper connected.\n${helperCall(CallInjectionProtocol.CODE_STATUS)}" }
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            helper = null
        }
    }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        if (result == PackageManager.PERMISSION_GRANTED) bindHelper() else log = "Shizuku permission denied."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            finish()
            return
        }
        Shizuku.addRequestPermissionResultListener(permissionListener)
        clipsReady = Variant.entries.indices.all { clipFile(it + 1).length() > 0 }
        log = if (clipsReady) "Clips ready.\n${audioState()}" else "Tap \"Prepare clips\" before the call."
        setContent {
            MaterialTheme {
                Surface {
                    Column(
                        modifier = Modifier
                            .padding(16.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "1. Prepare clips (before the call, plays them aloud).\n" +
                                "2. Start a speakerphone call.\n3. Tap each variant.",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Button(
                            onClick = ::prepareClips,
                            enabled = !preparing,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        ) { Text(if (preparing) "Preparing…" else "Prepare clips with Wingmate's voice") }
                        Variant.entries.forEachIndexed { index, variant ->
                            Button(
                                onClick = { play(index + 1, variant) },
                                enabled = clipsReady && !preparing,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                            ) { Text("${index + 1}. ${variant.label}") }
                        }
                        Text("Shizuku: straight into the call", style = MaterialTheme.typography.titleMedium)
                        Button(
                            onClick = ::connectShizuku,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        ) { Text(if (helper == null) "Connect Shizuku" else "Shizuku connected (refresh status)") }
                        Button(
                            onClick = { inject(6, CallInjectionProtocol.METHOD_TELEPHONY_OUTPUT) },
                            enabled = clipsReady && helper != null && !injecting,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                        ) { Text("6. Shizuku: telephony output (clip 1)") }
                        Button(
                            onClick = { inject(7, CallInjectionProtocol.METHOD_PSTN_REDIRECT) },
                            enabled = clipsReady && helper != null && !injecting,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                        ) { Text("7. Shizuku: call redirection (clip 2)") }
                        Button(
                            onClick = { log = audioState() },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        ) { Text("Refresh audio state") }
                        Text(log, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        stopPlayback()
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        if (helper != null) runCatching { Shizuku.unbindUserService(helperArgs, helperConnection, true) }
        super.onDestroy()
    }

    private fun clipFile(number: Int) = File(cacheDir, "call-probe-$number.mp3")

    /** Wingmate's persistent cloud-audio cache (see AndroidSpeechCloudPlayback). */
    private fun wingmateAudioDir(): File =
        File(getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: filesDir, "wingmate/audio")

    /**
     * Speaks each clip through Wingmate's [SpeechService], then moves the newly rendered file out
     * of Wingmate's cache so the next prepare renders fresh audio instead of hitting the cache.
     */
    private fun prepareClips() {
        lifecycleScope.launch {
            preparing = true
            stopPlayback()
            try {
                val koin = GlobalContext.get()
                val speech = koin.get<SpeechService>()
                val voice = koin.get<VoiceRepository>().getSelected()
                for ((index, variant) in Variant.entries.withIndex()) {
                    val number = index + 1
                    log = "Rendering clip $number with ${voice?.displayName ?: voice?.name ?: "default voice"}…"
                    val before = audioFiles()
                    speech.speakWithCachePolicy("Test $number. ${variant.label}.", voice, cacheAudio = true)
                    // speak() may return before the file is fully written; give it a moment.
                    var rendered: File? = null
                    for (attempt in 0 until 20) {
                        rendered = (audioFiles() - before).maxByOrNull { it.lastModified() }
                        if (rendered != null) break
                        delay(500)
                    }
                    if (rendered == null) {
                        clipsReady = false
                        log = "Clip $number produced no audio file. Select a cloud voice " +
                            "(ElevenLabs) in Wingmate (dev) and check its API key, then try again."
                        return@launch
                    }
                    delay(1_000) // let playback of this clip finish before the next request replaces it
                    withContext(Dispatchers.IO) {
                        rendered.copyTo(clipFile(number), overwrite = true)
                        rendered.delete()
                    }
                }
                clipsReady = true
                log = "Clips ready.\n${audioState()}"
            } catch (e: Exception) {
                clipsReady = false
                log = "Preparing failed: ${e::class.simpleName}"
            } finally {
                preparing = false
            }
        }
    }

    private suspend fun audioFiles(): Set<File> = withContext(Dispatchers.IO) {
        wingmateAudioDir().listFiles { f -> f.name.endsWith(".mp3") }?.toSet().orEmpty()
    }

    private fun play(number: Int, variant: Variant) {
        stopPlayback()
        val attributes = AudioAttributes.Builder()
            .setUsage(variant.usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val focus = if (variant.requestFocus) requestFocus(attributes) else "not requested"
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(attributes)
            mp.setDataSource(clipFile(number).absolutePath)
            mp.setOnCompletionListener { log = "$number ${variant.label}: completed. Focus: $focus\n${audioState()}" }
            mp.setOnErrorListener { _, what, extra ->
                log = "$number ${variant.label}: player error $what/$extra"
                true
            }
            mp.prepare()
            mp.start()
            log = "$number ${variant.label}: playing. Focus: $focus\n${audioState()}"
        } catch (e: Exception) {
            log = "$number ${variant.label}: ${e::class.simpleName}"
        }
    }

    private fun connectShizuku() {
        when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> log = "Shizuku mode needs Android 14+."
            !Shizuku.pingBinder() -> log = "Shizuku isn't running. Open the Shizuku app and start it."
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Shizuku.requestPermission(SHIZUKU_REQUEST)
            helper != null -> lifecycleScope.launch { log = helperCall(CallInjectionProtocol.CODE_STATUS) }
            else -> bindHelper()
        }
    }

    private fun bindHelper() {
        log = "Starting Shizuku helper…"
        runCatching { Shizuku.bindUserService(helperArgs, helperConnection) }
            .onFailure { log = "Shizuku bind failed: ${it::class.simpleName}: ${it.message}" }
    }

    /**
     * Sends clip `number - 5` to the helper. Clips 1 and 2 say "Test 1" / "Test 2", so the far
     * end reports which one arrived: "Test 1" = button 6, "Test 2" = button 7.
     */
    private fun inject(number: Int, method: Int) {
        lifecycleScope.launch {
            injecting = true
            stopPlayback()
            log = "$number: sending clip ${number - 5} into the call…"
            try {
                val (pcm, rate) = withContext(Dispatchers.IO) { decodeToPcm16Mono(clipFile(number - 5)) }
                val result = helperCall(CallInjectionProtocol.CODE_INJECT) {
                    writeInt(method)
                    writeInt(rate)
                    writeByteArray(pcm)
                }
                log = "$number: $result\n${audioState()}"
            } catch (e: Exception) {
                log = "$number: ${e::class.simpleName}: ${e.message}"
            } finally {
                injecting = false
            }
        }
    }

    private suspend fun helperCall(code: Int, write: Parcel.() -> Unit = {}): String = withContext(Dispatchers.IO) {
        val binder = helper ?: return@withContext "Shizuku helper not connected."
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(CallInjectionProtocol.DESCRIPTOR)
            data.write()
            binder.transact(code, data, reply, 0)
            reply.readException()
            reply.readString().orEmpty()
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** Decodes [file] to 16-bit mono PCM at its own sample rate. */
    private fun decodeToPcm16Mono(file: File): Pair<ByteArray, Int> {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.absolutePath)
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
        }
        extractor.selectTrack(track)
        val inputFormat = extractor.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(inputFormat.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(inputFormat, null, null, 0)
        codec.start()
        val out = java.io.ByteArrayOutputStream()
        var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        try {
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
                    sampleRate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (outIndex >= 0) {
                    val buffer = codec.getOutputBuffer(outIndex)!!.order(ByteOrder.LITTLE_ENDIAN)
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val samples = buffer.asShortBuffer()
                    // Downmix interleaved frames to mono.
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
        } finally {
            codec.stop()
            codec.release()
            extractor.release()
        }
        return out.toByteArray() to sampleRate
    }

    private fun requestFocus(attributes: AudioAttributes): String {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .build()
        focusRequest = request
        return when (audioManager.requestAudioFocus(request)) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> "granted"
            AudioManager.AUDIOFOCUS_REQUEST_FAILED -> "FAILED"
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> "delayed"
            else -> "unknown"
        }
    }

    private fun stopPlayback() {
        player?.runCatching { stop(); release() }
        player = null
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    private companion object {
        const val SHIZUKU_REQUEST = 436
    }

    private fun audioState(): String {
        val mode = when (audioManager.mode) {
            AudioManager.MODE_NORMAL -> "NORMAL"
            AudioManager.MODE_IN_CALL -> "IN_CALL"
            AudioManager.MODE_IN_COMMUNICATION -> "IN_COMMUNICATION"
            AudioManager.MODE_RINGTONE -> "RINGTONE"
            AudioManager.MODE_CALL_SCREENING -> "CALL_SCREENING"
            else -> audioManager.mode.toString()
        }
        fun volume(stream: Int) = "${audioManager.getStreamVolume(stream)}/${audioManager.getStreamMaxVolume(stream)}"
        return buildString {
            append("Audio mode: $mode\n")
            append("Communication device: ${audioManager.communicationDevice?.type ?: "none"}\n")
            append("Volumes: music ${volume(AudioManager.STREAM_MUSIC)}, ")
            append("call ${volume(AudioManager.STREAM_VOICE_CALL)}, ")
            append("accessibility ${volume(AudioManager.STREAM_ACCESSIBILITY)}")
        }
    }
}
