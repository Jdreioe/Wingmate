package io.github.jdreioe.wingmate.domain.obf

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpeechDocumentImportTest {
    @Test
    fun findsTheDocumentIdInGoogleDocsShareLinks() {
        val id = "1AbCdEfGhIjKlMnOp_q-RS"
        listOf(
            "https://docs.google.com/document/d/$id/edit?usp=sharing",
            "  https://docs.google.com/document/u/0/d/$id/edit#heading=h.abc  ",
            "https://docs.google.com/document/d/$id",
            "docs.google.com/document/d/$id/view",
        ).forEach { assertEquals(id, SpeechDocumentImport.googleDocsId(it), it) }
    }

    @Test
    fun rejectsLinksThatAreNotGoogleDocsDocuments() {
        listOf(
            "https://docs.google.com/spreadsheets/d/1AbCdEfGhIjKlMnOp/edit",
            "https://docs.google.com/document/d/e/2PACX-1vQ/pub",
            "https://docs.google.com.evil.example/document/d/1AbCdEfGhIjKlMnOp/edit",
            "https://drive.google.com/file/d/1AbCdEfGhIjKlMnOp/view",
            "Min tale",
        ).forEach { assertNull(SpeechDocumentImport.googleDocsId(it), it) }
    }

    @Test
    fun suggestsTheFileNameWithoutItsExtension() {
        assertEquals("Min tale", SpeechDocumentImport.titleFromFileName("Min tale.DOCX"))
        assertEquals("Min tale", SpeechDocumentImport.titleFromFileName("Min tale"))
        assertNull(SpeechDocumentImport.titleFromFileName(".docx"))
    }
}
