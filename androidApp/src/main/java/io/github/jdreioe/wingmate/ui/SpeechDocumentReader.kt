package io.github.jdreioe.wingmate.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentFailure
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentImport
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentResult
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** MIME types the speech import's document picker offers: Word files and Google Docs. */
internal val SPEECH_DOCUMENT_MIME_TYPES = arrayOf(SpeechDocumentImport.DOCX_MIME_TYPE, "application/vnd.google-apps.document")

/**
 * Reads a document picked with the Storage Access Framework and converts it with [source].
 * Google Docs picked through the Drive provider are virtual files without a byte stream of their
 * own, so they are opened as a .docx conversion instead.
 */
internal class SpeechDocumentReader(
    private val contentResolver: ContentResolver,
    private val source: SpeechDocumentSource,
) {
    suspend fun read(uri: Uri): SpeechDocumentResult {
        val bytes = withContext(Dispatchers.IO) {
            val info = runCatching { query(uri) }.getOrDefault(Info(null, null, isVirtual = false))
            if (info.size != null && info.size > SpeechDocumentImport.MAX_DOCX_BYTES) {
                return@withContext Read.Failed(SpeechDocumentFailure.TooLarge)
            }
            try {
                val stream = open(uri, info.isVirtual) ?: return@withContext Read.Failed(SpeechDocumentFailure.Unreadable)
                stream.use { it.readWithin(SpeechDocumentImport.MAX_DOCX_BYTES) }
                    ?.let { Read.Bytes(it, info.displayName) }
                    ?: Read.Failed(SpeechDocumentFailure.TooLarge)
            } catch (_: Exception) {
                Read.Failed(SpeechDocumentFailure.Unreadable)
            }
        }
        return when (bytes) {
            is Read.Failed -> SpeechDocumentResult.Failed(bytes.failure)
            is Read.Bytes -> source.fromDocx(bytes.content, bytes.displayName)
        }
    }

    private sealed interface Read {
        class Bytes(val content: ByteArray, val displayName: String?) : Read
        class Failed(val failure: SpeechDocumentFailure) : Read
    }

    private class Info(val displayName: String?, val size: Long?, val isVirtual: Boolean)

    private fun query(uri: Uri): Info = contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        fun column(name: String) = cursor.getColumnIndex(name).takeIf { it >= 0 && !cursor.isNull(it) }
        val flags = column(DocumentsContract.Document.COLUMN_FLAGS)?.let(cursor::getInt) ?: 0
        val isVirtual = flags and DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT != 0
        Info(
            displayName = column(OpenableColumns.DISPLAY_NAME)?.let(cursor::getString),
            // A virtual document's size is that of its native form, not of the .docx.
            size = column(OpenableColumns.SIZE)?.let(cursor::getLong)?.takeUnless { isVirtual },
            isVirtual = isVirtual,
        )
    } ?: Info(null, null, isVirtual = false)

    private fun open(uri: Uri, isVirtual: Boolean): InputStream? {
        if (!isVirtual) {
            val stream = try {
                contentResolver.openInputStream(uri)
            } catch (_: Exception) {
                null
            }
            if (stream != null) return stream
        }
        return contentResolver
            .openTypedAssetFileDescriptor(uri, SpeechDocumentImport.DOCX_MIME_TYPE, null)
            ?.createInputStream()
    }

    /** The whole stream, or null as soon as it is larger than [maxBytes]. */
    private fun InputStream.readWithin(maxBytes: Long): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = read(buffer)
            if (count == -1) return output.toByteArray()
            if (output.size() + count > maxBytes) return null
            output.write(buffer, 0, count)
        }
    }
}
