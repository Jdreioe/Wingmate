package io.github.jdreioe.wingmate.debug

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import android.os.ParcelFileDescriptor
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
import io.github.jdreioe.wingmate.call.protocol.CallExtensionProtocol
import io.github.jdreioe.wingmate.call.protocol.CallExtensionSpeakResult
import io.github.jdreioe.wingmate.call.protocol.CallExtensionStatus
import io.github.jdreioe.wingmate.call.protocol.ICallExtension
import io.github.jdreioe.wingmate.domain.SpeechService
import io.github.jdreioe.wingmate.domain.VoiceRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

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
 * The extension section binds the Wingmate Call extension (`:callExtension`, debug build) through
 * its real [ICallExtension] interface and sends clip 1 into the call, as #438 will.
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
    private var extension by mutableStateOf<ICallExtension?>(null)
    private var speakingViaExtension by mutableStateOf(false)

    private val extensionConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            extension = ICallExtension.Stub.asInterface(service)
            refreshExtensionStatus()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            extension = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            finish()
            return
        }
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
                        Text("Wingmate Call extension", style = MaterialTheme.typography.titleMedium)
                        Button(
                            onClick = ::connectExtension,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        ) { Text(if (extension == null) "Connect extension" else "Refresh extension status") }
                        Button(
                            onClick = ::requestShizukuPermission,
                            enabled = extension != null,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        ) { Text("Ask for Shizuku permission") }
                        Button(
                            onClick = ::speakViaExtension,
                            enabled = clipsReady && extension != null && !speakingViaExtension,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                        ) { Text("6. Speak clip 1 into active call or app") }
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
        if (extension != null) unbindService(extensionConnection)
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

    private fun connectExtension() {
        if (extension != null) return refreshExtensionStatus()
        val bound = runCatching {
            bindService(
                CallExtensionProtocol.bindIntent(CallExtensionProtocol.EXTENSION_DEBUG_PACKAGE),
                extensionConnection,
                BIND_AUTO_CREATE,
            )
        }.getOrElse { false }
        if (!bound) log = "Couldn't bind the extension. Is the Wingmate Call (dev) app installed?"
    }

    private fun refreshExtensionStatus() {
        val ext = extension ?: return
        lifecycleScope.launch {
            log = withContext(Dispatchers.IO) {
                runCatching {
                    "Extension v${ext.protocolVersion}: ${CallExtensionStatus.fromCode(ext.status)}"
                }.getOrElse { "Extension call failed: ${it::class.simpleName}: ${it.message}" }
            }
        }
    }

    private fun requestShizukuPermission() {
        val ext = extension ?: return
        lifecycleScope.launch(Dispatchers.IO) { runCatching { ext.requestShizukuPermission() } }
    }

    /** Sends clip 1 ("Test 1…") through the extension, as Wingmate will during a call. */
    private fun speakViaExtension() {
        val ext = extension ?: return
        lifecycleScope.launch {
            speakingViaExtension = true
            stopPlayback()
            log = "6: speaking clip 1 via the extension…"
            log = withContext(Dispatchers.IO) {
                runCatching {
                    ParcelFileDescriptor.open(clipFile(1), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                        val result = CallExtensionSpeakResult.fromCode(ext.speak(fd))
                        if (result == CallExtensionSpeakResult.NOT_READY) {
                            "6: NOT_READY (${CallExtensionStatus.fromCode(ext.status)})"
                        } else {
                            "6: $result"
                        }
                    }
                }.getOrElse { "6: ${it::class.simpleName}: ${it.message}" }
            } + "\n" + audioState()
            speakingViaExtension = false
        }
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

    private fun audioState(): String {
        val mode = when (audioManager.mode) {
            AudioManager.MODE_NORMAL -> "NORMAL"
            AudioManager.MODE_IN_CALL -> "IN_CALL"
            AudioManager.MODE_IN_COMMUNICATION -> "IN_COMMUNICATION"
            AudioManager.MODE_RINGTONE -> "RINGTONE"
            AudioManager.MODE_CALL_SCREENING -> "CALL_SCREENING"
            5 -> "CALL_REDIRECT"
            6 -> "COMMUNICATION_REDIRECT"
            else -> audioManager.mode.toString()
        }
        val recordings = runCatching { audioManager.activeRecordingConfigurations }.getOrDefault(emptyList())
        val recSummary = if (recordings.isEmpty()) {
            "none"
        } else {
            recordings.joinToString { cfg ->
                val silenced = if (cfg.isClientSilenced) " (silenced)" else ""
                "src=${cfg.clientAudioSource}$silenced"
            }
        }
        fun volume(stream: Int) = "${audioManager.getStreamVolume(stream)}/${audioManager.getStreamMaxVolume(stream)}"
        return buildString {
            append("Audio mode: $mode\n")
            append("Active recordings: $recSummary\n")
            append("Communication device: ${audioManager.communicationDevice?.type ?: "none"}\n")
            append("Volumes: music ${volume(AudioManager.STREAM_MUSIC)}, ")
            append("call ${volume(AudioManager.STREAM_VOICE_CALL)}, ")
            append("accessibility ${volume(AudioManager.STREAM_ACCESSIBILITY)}")
        }
    }
}
