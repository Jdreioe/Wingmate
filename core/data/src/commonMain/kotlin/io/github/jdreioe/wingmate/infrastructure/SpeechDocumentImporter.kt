package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.loggingClassName
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentFailure
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentImport
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentResult
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentSource
import io.github.jdreioe.wingmate.platform.ArchiveReadError
import io.github.jdreioe.wingmate.platform.ArchiveReadException
import io.github.jdreioe.wingmate.platform.ArchiveReader
import io.github.jdreioe.wingmate.platform.FilePicker
import io.github.jdreioe.wingmate.platform.readEntryBytes
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.http.ContentDisposition
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.decodeURLPart
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import okio.FileSystem
import okio.Path.Companion.toPath

/**
 * Reads speech text from a .docx through the platform archive reader, and downloads public
 * Google Docs as .docx. Logs record outcomes and exception classes only, never text or links.
 */
class SpeechDocumentImporter(
    private val filePicker: FilePicker,
    private val httpClient: HttpClient,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) : SpeechDocumentSource {
    override suspend fun fromDocx(content: ByteArray, fileName: String?): SpeechDocumentResult {
        if (content.size > SpeechDocumentImport.MAX_DOCX_BYTES) return failed(SpeechDocumentFailure.TooLarge)
        if (!content.isZip()) return failed(SpeechDocumentFailure.NotDocx)
        return convert(SpeechDocumentImport.titleFromFileName(fileName)) { filePicker.openArchiveBytes(content) }
    }

    override suspend fun fromDocxFile(path: String, fileName: String?): SpeechDocumentResult {
        // Checked before the platform reader loads the whole file into memory.
        val size = runCatching { fileSystem.metadataOrNull(path.removePrefix("file://").toPath())?.size }.getOrNull()
        if (size != null && size > SpeechDocumentImport.MAX_DOCX_BYTES) return failed(SpeechDocumentFailure.TooLarge)
        return convert(SpeechDocumentImport.titleFromFileName(fileName)) { filePicker.openArchive(path) }
    }

    override suspend fun fromLink(link: String): SpeechDocumentResult {
        val id = SpeechDocumentImport.googleDocsId(link) ?: return failed(SpeechDocumentFailure.NotGoogleDocsLink)
        val download = try {
            httpClient.prepareGet("https://docs.google.com/document/d/$id/export?format=docx").execute { response ->
                when {
                    response.status.isSuccess() -> {
                        val bytes = readBytesWithin(response, SpeechDocumentImport.MAX_DOCX_BYTES)
                        when {
                            bytes == null -> Download.Failed(SpeechDocumentFailure.TooLarge)
                            // Without "Anyone with the link" sharing, Google answers with a sign-in page.
                            !bytes.isZip() -> Download.Failed(SpeechDocumentFailure.NotSharedPublicly)
                            else -> Download.Docx(bytes, titleFromDisposition(response.headers[HttpHeaders.ContentDisposition]))
                        }
                    }
                    response.status in notSharedStatuses -> Download.Failed(SpeechDocumentFailure.NotSharedPublicly)
                    else -> {
                        OperationalLogger.warn("speech_document.download", "http_error", statusCode = response.status.value)
                        Download.Failed(SpeechDocumentFailure.Network)
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            OperationalLogger.warn("speech_document.download", "failed", exceptionClass = error.loggingClassName())
            Download.Failed(SpeechDocumentFailure.Network)
        }
        return when (download) {
            is Download.Failed -> failed(download.failure)
            is Download.Docx -> convert(download.title) { filePicker.openArchiveBytes(download.bytes) }
        }
    }

    private sealed interface Download {
        class Docx(val bytes: ByteArray, val title: String?) : Download
        class Failed(val failure: SpeechDocumentFailure) : Download
    }

    private suspend fun convert(title: String?, open: suspend () -> ArchiveReader?): SpeechDocumentResult {
        val archive = try {
            open()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return failed(SpeechDocumentFailure.NotDocx)
        return try {
            val entries = archive.entries()
            val document = entries.firstOrNull { it.name == DOCUMENT_PART }
            when {
                entries.sumOf { it.compressedSize } > SpeechDocumentImport.MAX_DOCX_BYTES ->
                    failed(SpeechDocumentFailure.TooLarge)
                document == null -> failed(SpeechDocumentFailure.NotDocx)
                document.isEncrypted -> failed(SpeechDocumentFailure.Unreadable)
                else -> {
                    val documentXml = archive.readEntryBytes(DOCUMENT_PART, MAX_DOCUMENT_XML_BYTES).decodeToString()
                    val stylesXml = if (entries.any { it.name == STYLES_PART }) {
                        archive.readEntryBytes(STYLES_PART, MAX_STYLES_XML_BYTES).decodeToString()
                    } else {
                        null
                    }
                    val text = DocxSpeechText.convert(documentXml, stylesXml)
                    if (text.isBlank()) failed(SpeechDocumentFailure.NoText) else SpeechDocumentResult.Imported(title, text)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ArchiveReadException) {
            failed(
                if (error.error == ArchiveReadError.ENTRY_TOO_LARGE) SpeechDocumentFailure.TooLarge
                else SpeechDocumentFailure.Unreadable,
            )
        } catch (error: Exception) {
            OperationalLogger.warn("speech_document.convert", "failed", exceptionClass = error.loggingClassName())
            failed(SpeechDocumentFailure.Unreadable)
        } finally {
            runCatching { archive.close() }
        }
    }

    private fun failed(failure: SpeechDocumentFailure) = SpeechDocumentResult.Failed(failure)

    private fun ByteArray.isZip(): Boolean =
        size >= 4 && this[0] == 0x50.toByte() && this[1] == 0x4b.toByte() && this[2] == 3.toByte() && this[3] == 4.toByte()

    /** Google names the export after the document: `filename*=UTF-8''My%20speech.docx`. */
    private fun titleFromDisposition(header: String?): String? {
        val disposition = header?.let { runCatching { ContentDisposition.parse(it) }.getOrNull() } ?: return null
        val encoded = disposition.parameter("${ContentDisposition.Parameters.FileName}*")
            ?.substringAfter("''", "")
            ?.let { runCatching { it.decodeURLPart() }.getOrNull() }
        return SpeechDocumentImport.titleFromFileName(encoded ?: disposition.parameter(ContentDisposition.Parameters.FileName))
    }

    private companion object {
        const val DOCUMENT_PART = "word/document.xml"
        const val STYLES_PART = "word/styles.xml"
        const val MAX_DOCUMENT_XML_BYTES = 5L * 1024 * 1024
        const val MAX_STYLES_XML_BYTES = 2L * 1024 * 1024
        val notSharedStatuses = setOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden, HttpStatusCode.NotFound)
    }
}
