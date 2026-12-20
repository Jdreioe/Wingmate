package io.github.jdreioe.wingmate.domain.obf

/** Why a Word document or Google Docs link could not become speech text. */
enum class SpeechDocumentFailure {
    /** The file is not a Word document (.docx). */
    NotDocx,

    /** The document is over [SpeechDocumentImport.MAX_DOCX_BYTES], or its text part is too large to read. */
    TooLarge,

    /** The document is a .docx but damaged or in a form Wingmate cannot read. */
    Unreadable,

    /** The document opened but holds no text to speak. */
    NoText,

    /** The link is not a Google Docs document link. */
    NotGoogleDocsLink,

    /** Google asked for sign-in, so the document is not shared as "Anyone with the link". */
    NotSharedPublicly,

    /** Google Docs could not be reached or failed; retrying may help. */
    Network;

    val isRetryable: Boolean get() = this == Network
}

sealed interface SpeechDocumentResult {
    /**
     * [text] is in the format [SpeechScreenImport.preview] reads: paragraphs separated by blank
     * lines and `# ` headings. [title] suggests a speech name when the source has one.
     */
    data class Imported(val title: String?, val text: String) : SpeechDocumentResult

    data class Failed(val failure: SpeechDocumentFailure) : SpeechDocumentResult
}

/**
 * Turns a Word document or a public Google Doc into speech text. Implementations never log
 * document text or links.
 */
interface SpeechDocumentSource {
    /** Converts a .docx already read into memory, such as one picked on Android. */
    suspend fun fromDocx(content: ByteArray, fileName: String?): SpeechDocumentResult

    /** Converts the .docx at a local [path], such as one picked on iOS. */
    suspend fun fromDocxFile(path: String, fileName: String?): SpeechDocumentResult

    /** Downloads a Google Doc shared as "Anyone with the link" and converts it. */
    suspend fun fromLink(link: String): SpeechDocumentResult
}

object SpeechDocumentImport {
    const val DOCX_MIME_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    /** Larger files are refused before any of their content is read. */
    const val MAX_DOCX_BYTES = 20L * 1024 * 1024

    // Google Docs IDs are long; the minimum length rules out published `/d/e/…/pub` links.
    private val googleDocsLink = Regex(
        "^(?:https?://)?docs\\.google\\.com/document/(?:u/\\d+/)?d/([A-Za-z0-9_-]{10,})(?:[/?#].*)?$",
        RegexOption.IGNORE_CASE,
    )

    /** The document ID in a Google Docs share link, or null for any other link. */
    fun googleDocsId(link: String): String? = googleDocsLink.matchEntire(link.trim())?.groupValues?.get(1)

    /** The suggested speech name for a picked file: its name without the `.docx` extension. */
    fun titleFromFileName(fileName: String?): String? =
        fileName?.replace(docxExtension, "")?.trim()?.takeIf { it.isNotEmpty() }

    private val docxExtension = Regex("\\.docx\\s*$", RegexOption.IGNORE_CASE)
}
