package io.github.jdreioe.wingmate.ui

import android.Manifest
import android.content.ContentResolver
import android.content.pm.PackageManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.application.NativeFailure
import io.github.jdreioe.wingmate.application.NativeFailureKind
import io.github.jdreioe.wingmate.application.SpeechFacade
import io.github.jdreioe.wingmate.domain.ElevenLabsVoiceCreationLimits
import io.github.jdreioe.wingmate.domain.ElevenLabsVoiceDesignPrompt
import io.github.jdreioe.wingmate.domain.ElevenLabsVoicePreview
import io.github.jdreioe.wingmate.infrastructure.AndroidPhraseRecordingService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlin.io.encoding.Base64

internal enum class ElevenLabsVoiceCreation { Design, Clone }

@Composable
internal fun ElevenLabsVoiceCreationDialog(
    mode: ElevenLabsVoiceCreation,
    facade: SpeechFacade,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val resolver = context.contentResolver
    val microphone = remember(context) {
        AndroidPhraseRecordingService(context.applicationContext, File(context.cacheDir, "elevenlabs-recordings"))
    }
    val microphoneLock = remember { Mutex() }
    val recordingName = stringResource(R.string.phrase_recording_label)
    val uriHandler = LocalUriHandler.current
    val design = mode == ElevenLabsVoiceCreation.Design
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var previews by remember { mutableStateOf(emptyList<ElevenLabsVoicePreview>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var recording by remember { mutableStateOf<VoiceRecording?>(null) }
    var consent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var completion by remember { mutableStateOf<VoiceCreationCompletion?>(null) }
    var playing by remember { mutableStateOf<String?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var capturing by remember { mutableStateOf(false) }
    var captureJob by remember { mutableStateOf<Job?>(null) }

    fun stopPreview() {
        player?.release()
        player = null
        playing = null
    }

    fun updateDescription(value: String) {
        if (value.length > ElevenLabsVoiceCreationLimits.maxDescriptionLength) return
        description = value
        previews = emptyList()
        selected = null
        stopPreview()
    }

    fun togglePreview(id: String, base64: String, failureMessage: Int) {
        val wasPlaying = playing == id
        stopPreview()
        if (wasPlaying) return
        val next = MediaPlayer()
        try {
            next.setDataSource(PreviewAudioSource(Base64.decode(base64)))
            next.setOnPreparedListener { it.start() }
            next.setOnCompletionListener { stopPreview() }
            next.setOnErrorListener { _, _, _ ->
                stopPreview()
                error = failureMessage
                true
            }
            player = next
            playing = id
            next.prepareAsync()
        } catch (_: Exception) {
            next.release()
            player = null
            playing = null
            error = failureMessage
        }
    }

    fun discardCapture() {
        captureJob?.cancel()
        capturing = false
        CoroutineScope(NonCancellable + Dispatchers.IO).launch {
            microphoneLock.withLock {
                if (microphone.isRecording()) {
                    microphone.stopRecording().getOrNull()?.let { File(it).delete() }
                }
            }
        }
    }

    DisposableEffect(lifecycle, microphone) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                stopPreview()
                discardCapture()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            stopPreview()
            discardCapture()
        }
    }

    fun capture(failureMessage: Int, operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        captureJob = scope.launch {
            try {
                microphoneLock.withLock { operation() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = failureMessage
            } finally {
                busy = false
            }
        }
    }

    fun startCapture() {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        stopPreview()
        capture(R.string.phrase_recording_start_failed) {
            microphone.startRecording("voice-sample").getOrThrow()
            capturing = true
        }
    }

    val requestMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCapture() else error = R.string.elevenlabs_microphone_denied
    }

    fun stopCapture() {
        capture(R.string.phrase_recording_finalize_failed) {
            capturing = false
            val sample = withContext(NonCancellable + Dispatchers.IO) {
                val file = File(microphone.stopRecording().getOrThrow())
                try {
                    file.inputStream().use { it.readRecordingBase64() }
                } finally {
                    file.delete()
                }
            }
            if (sample == null) {
                error = R.string.elevenlabs_recording_invalid
            } else {
                recording = VoiceRecording(recordingName, "m4a", sample)
                consent = false
            }
        }
    }

    fun request(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                block()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: NativeFailure) {
                error = if (failure.kind == NativeFailureKind.Validation) {
                    R.string.elevenlabs_creation_refused
                } else {
                    R.string.elevenlabs_creation_failed
                }
            } finally {
                busy = false
            }
        }
    }

    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            request {
                recording = withContext(Dispatchers.IO) { readVoiceRecording(resolver, uri) }
                consent = false
                if (recording == null) error = R.string.elevenlabs_recording_invalid
            }
        }
    }
    val canGenerate = description.trim().length in ElevenLabsVoiceCreationLimits.minDescriptionLength..
        ElevenLabsVoiceCreationLimits.maxDescriptionLength

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(stringResource(if (design) R.string.elevenlabs_design else R.string.elevenlabs_clone)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (completion) {
                    VoiceCreationCompletion.Created -> Text(stringResource(R.string.elevenlabs_voice_created))
                    VoiceCreationCompletion.Verification -> {
                        Text(stringResource(R.string.elevenlabs_verification_needed))
                        TextButton(onClick = { uriHandler.openUri("https://elevenlabs.io/app/voice-lab") }) {
                            Text(stringResource(R.string.elevenlabs_open))
                        }
                    }
                    null -> {
                        if (design) {
                            OutlinedTextField(
                                value = description,
                                onValueChange = ::updateDescription,
                                visualTransformation = voiceDesignTraitHighlight(),
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.elevenlabs_voice_description)) },
                                placeholder = { Text(stringResource(R.string.elevenlabs_description_example)) },
                                minLines = 2,
                                enabled = !busy,
                            )
                            VoiceDesignTraitChips(description, enabled = !busy, onSelect = ::updateDescription)
                            if (description.isNotBlank() && !canGenerate) {
                                Text(
                                    stringResource(R.string.elevenlabs_description_length),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            OutlinedButton(
                                enabled = canGenerate && !busy,
                                onClick = {
                                    stopPreview()
                                    request {
                                        previews = facade.designElevenLabsVoice(description)
                                        selected = previews.first().id
                                    }
                                },
                            ) { Text(stringResource(R.string.elevenlabs_generate)) }

                            previews.forEachIndexed { index, preview ->
                                val chosen = selected == preview.id
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Row(
                                        Modifier.weight(1f).selectable(
                                            selected = chosen,
                                            enabled = !busy,
                                            role = Role.RadioButton,
                                            onClick = { selected = preview.id },
                                        ).padding(vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(selected = chosen, onClick = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.elevenlabs_preview, index + 1))
                                    }
                                    val isPlaying = playing == preview.id
                                    IconButton(
                                        enabled = !busy,
                                        onClick = {
                                            togglePreview(preview.id, preview.audioBase64, R.string.voice_preview_failed)
                                        },
                                    ) {
                                        Icon(
                                            if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                            stringResource(
                                                if (isPlaying) R.string.elevenlabs_stop_preview else R.string.elevenlabs_play_preview,
                                                index + 1,
                                            ),
                                        )
                                    }
                                }
                            }
                        } else {
                            OutlinedButton(enabled = !busy, onClick = {
                                when {
                                    capturing -> stopCapture()
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                        PackageManager.PERMISSION_GRANTED -> startCapture()
                                    else -> requestMicrophone.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }) {
                                Text(stringResource(if (capturing) R.string.phrase_stop_button else R.string.phrase_record_button))
                            }
                            if (capturing) Text(stringResource(R.string.phrase_recording_in_progress))
                            OutlinedButton(
                                enabled = !busy && !capturing,
                                onClick = { stopPreview(); pickAudio.launch(arrayOf("audio/*")) },
                            ) { Text(recording?.name ?: stringResource(R.string.elevenlabs_choose_recording)) }
                            val sample = recording
                            if (sample != null && !capturing) {
                                TextButton(
                                    enabled = !busy,
                                    onClick = { togglePreview("recording", sample.base64, R.string.phrase_recording_play_failed) },
                                ) {
                                    Text(stringResource(if (playing == "recording") R.string.phrase_stop_button else R.string.phrase_play_button))
                                }
                                Row(
                                    Modifier.fillMaxWidth().toggleable(
                                        value = consent,
                                        enabled = !busy,
                                        role = Role.Checkbox,
                                        onValueChange = { consent = it },
                                    ).padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = consent, onCheckedChange = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.elevenlabs_recording_consent))
                                }
                            }
                        }
                        if (!design || selected != null) {
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.elevenlabs_voice_name)) },
                                enabled = !busy,
                                singleLine = true,
                            )
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        },
        confirmButton = {
            if (completion != null) {
                TextButton(onClick = onClose) { Text(stringResource(R.string.common_done)) }
            } else {
                TextButton(
                    enabled = !busy && !capturing && name.isNotBlank() &&
                        (if (design) selected != null else consent && recording != null),
                    onClick = {
                        stopPreview()
                        request {
                            completion = if (design) {
                                facade.saveDesignedElevenLabsVoice(name, description, checkNotNull(selected))
                                VoiceCreationCompletion.Created
                            } else {
                                val sample = checkNotNull(recording)
                                val result = facade.cloneElevenLabsVoice(name, sample.base64, sample.extension)
                                recording = null
                                if (result.requiresVerification) VoiceCreationCompletion.Verification
                                else VoiceCreationCompletion.Created
                            }
                        }
                    },
                ) { Text(stringResource(if (design) R.string.common_save else R.string.elevenlabs_clone)) }
            }
        },
        dismissButton = {
            if (completion == null) {
                TextButton(enabled = !busy, onClick = onClose) { Text(stringResource(R.string.common_cancel)) }
            }
        },
    )
}

private data class VoiceDesignTrait(val label: Int, val prompt: Int, val prepend: Boolean = false)

private val voiceDesignTraits = listOf(
    VoiceDesignTrait(R.string.elevenlabs_trait_warm, R.string.elevenlabs_prompt_warm),
    VoiceDesignTrait(R.string.elevenlabs_trait_clear, R.string.elevenlabs_prompt_clear),
    VoiceDesignTrait(R.string.elevenlabs_trait_calm, R.string.elevenlabs_prompt_calm),
    VoiceDesignTrait(R.string.elevenlabs_trait_bright, R.string.elevenlabs_prompt_bright),
    VoiceDesignTrait(R.string.elevenlabs_trait_deep, R.string.elevenlabs_prompt_deep),
    VoiceDesignTrait(R.string.elevenlabs_trait_steady, R.string.elevenlabs_prompt_steady),
    VoiceDesignTrait(R.string.elevenlabs_trait_conversational, R.string.elevenlabs_prompt_conversational),
    VoiceDesignTrait(R.string.elevenlabs_trait_danish, R.string.elevenlabs_prompt_danish, prepend = true),
    VoiceDesignTrait(R.string.elevenlabs_trait_english, R.string.elevenlabs_prompt_english, prepend = true),
    VoiceDesignTrait(R.string.elevenlabs_trait_german, R.string.elevenlabs_prompt_german, prepend = true),
)

@Composable
private fun voiceDesignTraitHighlight(): VisualTransformation {
    val labels = voiceDesignTraits.map { stringResource(it.label) }
    val phrases = voiceDesignTraits.map { stringResource(it.prompt) }
    val style = SpanStyle(
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        background = MaterialTheme.colorScheme.secondaryContainer,
    )
    return remember(labels, phrases, style) {
        VisualTransformation { text ->
            val highlighted = buildAnnotatedString {
                append(text)
                ElevenLabsVoiceDesignPrompt.highlightTraits(text.text, labels, phrases).forEach {
                    addStyle(style, it.start, it.endExclusive)
                }
            }
            TransformedText(highlighted, OffsetMapping.Identity)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceDesignTraitChips(description: String, enabled: Boolean, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        voiceDesignTraits.forEach { trait ->
            val updated = ElevenLabsVoiceDesignPrompt.addTrait(
                description, stringResource(trait.prompt), trait.prepend,
            )
            AssistChip(
                enabled = enabled && updated != null,
                onClick = { updated?.let(onSelect) },
                label = { Text(stringResource(trait.label)) },
            )
        }
    }
}

private enum class VoiceCreationCompletion { Created, Verification }

private class PreviewAudioSource(private val audio: ByteArray) : MediaDataSource() {
    override fun getSize(): Long = audio.size.toLong()
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= audio.size) return -1
        val start = position.toInt()
        val count = minOf(size, audio.size - start)
        audio.copyInto(buffer, offset, start, start + count)
        return count
    }
    override fun close() = Unit
}

private data class VoiceRecording(val name: String, val extension: String, val base64: String)

private fun readVoiceRecording(resolver: ContentResolver, uri: Uri): VoiceRecording? {
    return try {
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: return null
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension !in setOf("mp3", "wav", "m4a")) return null
        val base64 = resolver.openInputStream(uri)?.use { it.readRecordingBase64() } ?: return null
        VoiceRecording(name, extension, base64)
    } catch (_: Exception) {
        null
    }
}

private fun InputStream.readRecordingBase64(): String? {
    val limit = ElevenLabsVoiceCreationLimits.maxRecordingBytes
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        if (count > limit - output.size()) return null
        output.write(buffer, 0, count)
    }
    return if (output.size() > 0) Base64.encode(output.toByteArray()) else null
}
