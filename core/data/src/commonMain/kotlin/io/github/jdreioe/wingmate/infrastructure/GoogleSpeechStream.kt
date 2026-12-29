package io.github.jdreioe.wingmate.infrastructure

import okio.Buffer

/**
 * The protobuf messages of Google's `StreamingSynthesize`, sent over plain HTTPS.
 * Both directions are a list of messages, each stored as field 1 of the body.
 */
internal object GoogleSpeechStream {
    const val SAMPLE_RATE = 24_000
    private const val PCM_ENCODING = 7L

    fun request(languageCode: String, voiceName: String, speakingRate: Double, text: String): ByteArray {
        val voice = Buffer().message(1, languageCode.encodeToByteArray()).message(2, voiceName.encodeToByteArray())
        val audio = Buffer().number(1, PCM_ENCODING).number(2, SAMPLE_RATE.toLong()).double(3, speakingRate)
        val config = Buffer().message(1, voice.readByteArray()).message(4, audio.readByteArray())
        val input = Buffer().message(1, text.encodeToByteArray())
        return Buffer()
            .message(1, Buffer().message(1, config.readByteArray()).readByteArray())
            .message(1, Buffer().message(2, input.readByteArray()).readByteArray())
            .readByteArray()
    }

    /** Google ended the stream with an error. [code] is a `google.rpc.Code`. */
    class Failure(val code: Long) : IllegalStateException("Google Cloud ended the speech stream (code $code)")

    /** Takes the PCM out of a response that arrives in arbitrary pieces. */
    class Reader {
        private var pending = ByteArray(0)

        fun read(received: ByteArray): ByteArray {
            pending += received
            val pcm = Buffer()
            val body = Fields(pending)
            while (true) {
                val field = body.next() ?: break
                when (field.number) {
                    1L -> pcm.write(audioIn(field.content))
                    2L -> throw Failure(errorCodeIn(field.content))
                    // Anything else is padding.
                }
            }
            pending = pending.copyOfRange(body.at, pending.size)
            return pcm.readByteArray()
        }

        private fun audioIn(message: ByteArray): ByteArray =
            generateSequence(Fields(message)::next).firstOrNull { it.number == 1L }?.content ?: ByteArray(0)

        private fun errorCodeIn(status: ByteArray): Long =
            generateSequence(Fields(status)::next).firstOrNull { it.number == 1L }?.value ?: 0
    }

    private class Field(val number: Long, val value: Long, val content: ByteArray)

    /** Reads the fields of a message one by one. [next] is null when the rest has not arrived. */
    private class Fields(private val bytes: ByteArray) {
        /** Where the next field starts. */
        var at = 0
            private set

        fun next(): Field? {
            val (key, afterKey) = number(at) ?: return null
            val number = key ushr 3
            return when (val type = (key and 7).toInt()) {
                0 -> number(afterKey)?.let { (value, end) -> field(number, value, end, end) }
                1 -> field(number, 0, afterKey, afterKey + 8)
                2 -> number(afterKey)?.let { (size, start) ->
                    check(size in 0..MAX_FIELD_BYTES) { "Unreadable speech stream" }
                    field(number, size, start, start + size.toInt())
                }
                5 -> field(number, 0, afterKey, afterKey + 4)
                else -> error("Unreadable speech stream (type $type)")
            }
        }

        private fun field(number: Long, value: Long, start: Int, end: Int): Field? {
            if (end > bytes.size) return null
            at = end
            return Field(number, value, bytes.copyOfRange(start, end))
        }

        /** The number stored at [start] in groups of seven bits, and where it ends. */
        private fun number(start: Int): Pair<Long, Int>? {
            var value = 0L
            for (index in 0 until 10) {
                val byte = bytes.getOrNull(start + index)?.toLong() ?: return null
                value = value or ((byte and 0x7F) shl (7 * index))
                if (byte and 0x80 == 0L) return value to start + index + 1
            }
            error("Unreadable speech stream")
        }
    }

    private const val MAX_FIELD_BYTES = 16L * 1024 * 1024

    private fun Buffer.varint(value: Long): Buffer {
        var rest = value
        while (rest > 0x7F) {
            writeByte(((rest and 0x7F) or 0x80).toInt())
            rest = rest ushr 7
        }
        return writeByte(rest.toInt())
    }

    private fun Buffer.number(field: Int, value: Long) = varint(field * 8L).varint(value)
    private fun Buffer.double(field: Int, value: Double) = varint(field * 8L + 1).writeLongLe(value.toRawBits())
    private fun Buffer.message(field: Int, content: ByteArray) = varint(field * 8L + 2).varint(content.size.toLong()).write(content)
}
