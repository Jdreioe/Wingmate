package io.github.jdreioe.wingmate.infrastructure

import okio.Buffer

/** The 44-byte header in front of 16-bit PCM audio. */
internal object WavHeader {
    const val BYTES = 44
    private const val BYTES_PER_SAMPLE = 2

    /** Without [pcmBytes] the length is not known yet, which players read as "until the audio ends". */
    fun of(sampleRate: Int, channels: Int, pcmBytes: Int? = null): ByteArray = Buffer()
        .writeUtf8("RIFF")
        .writeIntLe(pcmBytes?.let { it + BYTES - 8 } ?: -1)
        .writeUtf8("WAVEfmt ")
        .writeIntLe(16)
        .writeShortLe(1) // PCM
        .writeShortLe(channels)
        .writeIntLe(sampleRate)
        .writeIntLe(sampleRate * channels * BYTES_PER_SAMPLE)
        .writeShortLe(channels * BYTES_PER_SAMPLE)
        .writeShortLe(BYTES_PER_SAMPLE * 8)
        .writeUtf8("data")
        .writeIntLe(pcmBytes ?: -1)
        .readByteArray()

    fun startsWith(audio: ByteArray): Boolean =
        audio.size >= 4 && audio.copyOf(4).contentEquals("RIFF".encodeToByteArray())
}

/** The file ending for a finished clip: WAV or MP3. */
fun speechFileExtension(clip: ByteArray): String = if (WavHeader.startsWith(clip)) "wav" else "mp3"
