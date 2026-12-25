package io.github.jdreioe.wingmate.infrastructure

import android.content.Context
import android.media.MediaPlayer
import android.os.Build
import io.github.jdreioe.wingmate.domain.SettingsRepository
import io.github.jdreioe.wingmate.domain.SoundPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class AndroidSoundPlayer(
    private val context: Context,
    private val audioRouter: AndroidAudioPreviewRouter,
    private val settingsRepository: SettingsRepository,
) : SoundPlayer {
    private var mediaPlayer: MediaPlayer? = null

    override suspend fun playBytes(bytes: ByteArray, contentType: String?): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                stopInternal()
                val extension = when (contentType?.lowercase()) {
                    "audio/wav", "audio/x-wav" -> "wav"
                    "audio/ogg" -> "ogg"
                    "audio/mpeg", "audio/mp3" -> "mp3"
                    "audio/mp4", "audio/m4a", "audio/aac" -> "m4a"
                    else -> "bin"
                }
                val file = File(context.cacheDir, "obf-sound-${System.currentTimeMillis()}.$extension")
                file.writeBytes(bytes)
                val output = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    audioRouter.deviceForSelection(settingsRepository.get().speechOutput)
                } else {
                    null
                }
                val player = MediaPlayer().apply {
                    if (output != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) preferredDevice = output
                    setDataSource(file.absolutePath)
                    setOnCompletionListener {
                        it.release()
                        runCatching { file.delete() }
                        if (mediaPlayer === it) mediaPlayer = null
                    }
                    prepare()
                    start()
                }
                mediaPlayer = player
                true
            }.getOrDefault(false)
        }

    override suspend fun stop() = withContext(Dispatchers.IO) {
        stopInternal()
    }

    private fun stopInternal() {
        mediaPlayer?.runCatching {
            stop()
            release()
        }
        mediaPlayer = null
    }
}
