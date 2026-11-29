package io.github.jdreioe.wingmate.ui

import android.content.ContentResolver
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
import androidx.compose.ui.unit.dp
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.application.NativeFailure
import io.github.jdreioe.wingmate.application.NativeFailureKind
import io.github.jdreioe.wingmate.application.SpeechFacade
import io.github.jdreioe.wingmate.domain.ElevenLabsVoiceCreationLimits
import io.github.jdreioe.wingmate.domain.ElevenLabsVoicePreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.io.encoding.Base64

internal enum class ElevenLabsVoiceCreation { Design, Clone }

@Composable
internal fun ElevenLabsVoiceCreationDialog(
    mode: ElevenLabsVoiceCreation,
    facade: SpeechFacade,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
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

    fun stopPreview() {
        player?.release()
        player = null
        playing = null
    }

    DisposableEffect(Unit) { onDispose { stopPreview() } }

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
                                onValueChange = {
                                    if (it.length <= ElevenLabsVoiceCreationLimits.maxDescriptionLength) {
                                        description = it
                                        previews = emptyList()
                                        selected = null
                                        stopPreview()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.elevenlabs_voice_description)) },
                                placeholder = { Text(stringResource(R.string.elevenlabs_description_example)) },
                                minLines = 2,
                                enabled = !busy,
                            )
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
                                            stopPreview()
                                            if (!isPlaying) {
                                                val next = MediaPlayer()
                                                try {
                                                    val audio = Base64.decode(preview.audioBase64)
                                                    next.setDataSource(PreviewAudioSource(audio))
                                                    next.setOnPreparedListener { it.start() }
                                                    next.setOnCompletionListener { stopPreview() }
                                                    next.setOnErrorListener { _, _, _ ->
                                                        stopPreview()
                                                        error = R.string.voice_preview_failed
                                                        true
                                                    }
                                                    player = next
                                                    playing = preview.id
                                                    next.prepareAsync()
                                                } catch (_: Exception) {
                                                    next.release()
                                                    player = null
                                                    playing = null
                                                    error = R.string.voice_preview_failed
                                                }
                                            }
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
                            OutlinedButton(
                                enabled = !busy,
                                onClick = { pickAudio.launch(arrayOf("audio/*")) },
                            ) { Text(recording?.name ?: stringResource(R.string.elevenlabs_choose_recording)) }
                            if (recording != null) {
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
                    enabled = !busy && name.isNotBlank() &&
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
        val limit = ElevenLabsVoiceCreationLimits.maxRecordingBytes
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > limit) return null
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: return null
        if (bytes.isEmpty()) return null
        VoiceRecording(name, extension, Base64.encode(bytes))
    } catch (_: Exception) {
        null
    }
}
