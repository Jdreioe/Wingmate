package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentFailure
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentImport
import io.github.jdreioe.wingmate.domain.obf.SpeechDocumentResult
import io.github.jdreioe.wingmate.domain.obf.SpeechScreenImport
import io.github.jdreioe.wingmate.platform.ArchiveEntry
import io.github.jdreioe.wingmate.platform.ArchiveReadError
import io.github.jdreioe.wingmate.platform.ArchiveReadException
import io.github.jdreioe.wingmate.platform.ArchiveReader
import io.github.jdreioe.wingmate.platform.FilePicker
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class SpeechDocumentImporterTest {
    @Test
    fun danishHeadingStylesStartSectionsAndEveryParagraphBecomesOneButton() = runBlocking {
        val styles = styles(
            """<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>""",
            """<w:style w:type="paragraph" w:styleId="Titel"><w:name w:val="Title"/></w:style>""",
            """<w:style w:type="paragraph" w:styleId="Overskrift1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/></w:style>""",
            """<w:style w:type="paragraph" w:styleId="Afsnit"><w:name w:val="Afsnit"/><w:pPr><w:outlineLvl w:val="1"/></w:pPr></w:style>""",
            """<w:style w:type="paragraph" w:styleId="Bodytekst"><w:name w:val="Body"/><w:pPr><w:outlineLvl w:val="9"/></w:pPr></w:style>""",
        )
        val document = document(
            paragraph("Min tale", style = "Titel"),
            paragraph("Hej. Jeg hedder Jonas."),
            paragraph("Det her er ikke min rigtige stemme.", style = "Bodytekst"),
            paragraph("Mine ord", style = "Overskrift1"),
            paragraph("Vores stemmer er vores egne ord."),
            paragraph("Afslutning", style = "Afsnit"),
            paragraph("Direkte niveau", properties = """<w:outlineLvl w:val="0"/>"""),
            paragraph("Tak fordi I lyttede."),
        )

        val result = importer().fromDocx(docx(document, styles), "Min tale.docx")

        assertEquals(
            SpeechDocumentResult.Imported(
                "Min tale",
                "# Min tale\n\nHej. Jeg hedder Jonas.\n\nDet her er ikke min rigtige stemme.\n\n# Mine ord\n\n" +
                    "Vores stemmer er vores egne ord.\n\n# Afslutning\n\n# Direkte niveau\n\nTak fordi I lyttede.",
            ),
            result,
        )
        val pages = SpeechScreenImport.preview("Min tale", (result as SpeechDocumentResult.Imported).text, 4)
        assertEquals(listOf("Min tale", "Mine ord", "Direkte niveau"), pages.map { it.name })
        assertEquals(4, pages.sumOf { it.paragraphs.size })
    }

    @Test
    fun keepsTabsAndLineBreaksInsideAParagraphAndDropsDeletedTextAndEmptyParagraphs() = runBlocking {
        val document = document(
            """<w:p><w:pPr><w:tabs><w:tab w:val="left" w:pos="720"/></w:tabs></w:pPr>""" +
                """<w:r><w:t>Navn:</w:t><w:tab/><w:t xml:space="preserve">Jonas </w:t></w:r>""" +
                """<w:del w:id="1"><w:r><w:delText>slettet </w:delText></w:r></w:del>""" +
                """<w:r><w:t>&amp; venner</w:t><w:br/><w:br/><w:t>Anden linje</w:t></w:r></w:p>""",
            "<w:p/>",
            """<w:p><w:r><w:t xml:space="preserve">   </w:t></w:r></w:p>""",
            paragraph("Sidste afsnit"),
        )

        assertEquals(
            SpeechDocumentResult.Imported(null, "Navn: Jonas & venner\nAnden linje\n\nSidste afsnit"),
            importer().fromDocx(docx(document), fileName = null),
        )
    }

    @Test
    fun refusesFilesThatAreNotWordDocuments() = runBlocking {
        val importer = importer()
        assertEquals(failed(SpeechDocumentFailure.NotDocx), importer.fromDocx("%PDF-1.7".toByteArray(), "speech.pdf"))
        assertEquals(
            failed(SpeechDocumentFailure.NotDocx),
            importer.fromDocx(zip("content.xml" to "<office/>"), "speech.odt"),
        )
        assertEquals(
            failed(SpeechDocumentFailure.Unreadable),
            importer.fromDocx(zip("word/document.xml" to "<w:document><w:body>"), "broken.docx"),
        )
        assertEquals(failed(SpeechDocumentFailure.NoText), importer.fromDocx(docx(document("<w:p/>")), "empty.docx"))
    }

    @Test
    fun refusesOversizedDocumentsBeforeReadingThem() = runBlocking {
        val importer = importer()
        val oversizedFile = ByteArray((SpeechDocumentImport.MAX_DOCX_BYTES + 1).toInt()).also {
            docx(document(paragraph("Hej"))).copyInto(it)
        }
        assertEquals(failed(SpeechDocumentFailure.TooLarge), importer.fromDocx(oversizedFile, "big.docx"))

        val hugeText = document(paragraph("a".repeat(6 * 1024 * 1024)))
        assertEquals(failed(SpeechDocumentFailure.TooLarge), importer.fromDocx(docx(hugeText), "long.docx"))
    }

    @Test
    fun downloadsAPublicGoogleDocAsDocxAndNamesItAfterTheDocument() = runBlocking {
        val docx = docx(document(paragraph("Hej alle sammen.")))
        val requested = mutableListOf<String>()
        val importer = importer { request ->
            requested += request.url.toString()
            respond(
                docx,
                headers = headersOf(
                    HttpHeaders.ContentDisposition,
                    "attachment; filename=\"Mintale.docx\"; filename*=UTF-8''Min%20tale%20%C3%A6%C3%B8.docx",
                ),
            )
        }

        val result = importer.fromLink("https://docs.google.com/document/u/0/d/1AbCdEfGhIjKlMnOp_q-RS/edit?usp=sharing#heading=h.1")

        assertEquals(SpeechDocumentResult.Imported("Min tale æø", "Hej alle sammen."), result)
        assertEquals(listOf("https://docs.google.com/document/d/1AbCdEfGhIjKlMnOp_q-RS/export?format=docx"), requested)
    }

    @Test
    fun aSignInPageMeansTheDocIsNotSharedPublicly() = runBlocking {
        val signIn = importer {
            respond(
                "<!DOCTYPE html><html><body>Sign in</body></html>",
                headers = headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"),
            )
        }
        assertEquals(failed(SpeechDocumentFailure.NotSharedPublicly), signIn.fromLink(LINK))
        val missing = importer { respond("<html></html>", HttpStatusCode.NotFound) }
        assertEquals(failed(SpeechDocumentFailure.NotSharedPublicly), missing.fromLink(LINK))
    }

    @Test
    fun otherLinksAndNetworkFailuresAreTyped() = runBlocking {
        var calls = 0
        val offline = importer {
            calls++
            throw IOException("offline")
        }
        assertEquals(failed(SpeechDocumentFailure.NotGoogleDocsLink), offline.fromLink("https://example.com/document/d/1AbCdEfGhIjKlMnOp"))
        assertEquals(failed(SpeechDocumentFailure.NotGoogleDocsLink), offline.fromLink("https://docs.google.com/spreadsheets/d/1AbCdEfGhIjKlMnOp/edit"))
        assertEquals(0, calls)

        val result = offline.fromLink(LINK)
        assertEquals(failed(SpeechDocumentFailure.Network), result)
        assertEquals(true, (result as SpeechDocumentResult.Failed).failure.isRetryable)
        val unavailable = importer { respond("", HttpStatusCode.ServiceUnavailable) }
        assertEquals(failed(SpeechDocumentFailure.Network), unavailable.fromLink(LINK))
    }

    private fun importer(handler: MockRequestHandler = { error("No network expected") }) =
        SpeechDocumentImporter(JavaZipFilePicker(), HttpClient(MockEngine(handler)))

    private fun failed(failure: SpeechDocumentFailure) = SpeechDocumentResult.Failed(failure)

    private fun paragraph(text: String, style: String? = null, properties: String = ""): String {
        val styleElement = style?.let { """<w:pStyle w:val="$it"/>""" }.orEmpty()
        return """<w:p><w:pPr>$styleElement$properties</w:pPr><w:r><w:t>$text</w:t></w:r></w:p>"""
    }

    private fun document(vararg paragraphs: String) =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="$W"><w:body>${paragraphs.joinToString("")}</w:body></w:document>"""

    private fun styles(vararg styles: String) = """<w:styles xmlns:w="$W">${styles.joinToString("")}</w:styles>"""

    private fun docx(document: String, styles: String? = null): ByteArray =
        zip(*listOfNotNull("word/document.xml" to document, styles?.let { "word/styles.xml" to it }).toTypedArray())

    /** Deflated entries written by `ZipOutputStream` use data descriptors, as Google's export does. */
    private fun zip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { output ->
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray()

    /** Reads archives with `java.util.zip`, enforcing entry limits like the platform readers. */
    private class JavaZipFilePicker : FilePicker {
        override suspend fun pickFile(title: String, extensions: List<String>): String? = null
        override suspend fun readFileAsText(path: String): String? = null
        override suspend fun openArchive(path: String): ArchiveReader? = null

        override suspend fun openArchiveBytes(content: ByteArray): ArchiveReader {
            val files = mutableMapOf<String, ByteArray>()
            ZipInputStream(content.inputStream()).use { zip ->
                generateSequence { zip.nextEntry }.forEach { files[it.name] = zip.readBytes() }
            }
            if (files.isEmpty()) throw ArchiveReadException(ArchiveReadError.MALFORMED_ARCHIVE, "Not a ZIP")
            return object : ArchiveReader {
                override suspend fun entries() = files.map { (name, bytes) ->
                    ArchiveEntry(name, bytes.size.toLong(), bytes.size.toLong())
                }

                override suspend fun readEntry(name: String, maxBytes: Long, onChunk: suspend (ByteArray) -> Unit) {
                    val bytes = files[name] ?: throw ArchiveReadException(ArchiveReadError.ENTRY_NOT_FOUND, name)
                    if (bytes.size > maxBytes) throw ArchiveReadException(ArchiveReadError.ENTRY_TOO_LARGE, name)
                    onChunk(bytes)
                }

                override suspend fun close() = Unit
            }
        }
    }

    private companion object {
        const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        const val LINK = "https://docs.google.com/document/d/1AbCdEfGhIjKlMnOp_q-RS/edit?usp=sharing"
    }
}
