package io.github.jdreioe.wingmate.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AbbreviationExpansionTest {
    private val entries = listOf(
        AbbreviationEntry(shortcut = "ty", expansion = "Thank you"),
        AbbreviationEntry(shortcut = "omw", expansion = "On my way"),
    )

    @Test
    fun expandsMatchingShortcutOnSpaceAndPreservesUndoState() {
        val result = TextEditingPolicy.expandAbbreviationOnBoundary("ty ", 3, entries)
        assertNotNull(result)
        assertEquals("Thank you ", result.text)
        assertEquals(10, result.cursor)
        assertEquals("ty ", result.originalText)
        assertEquals(3, result.originalCursor)
    }

    @Test
    fun expandsCaseInsensitivelyAfterPrecedingWordsAndPunctuation() {
        val result = TextEditingPolicy.expandAbbreviationOnBoundary("Hello, OMW!", 11, entries)
        assertNotNull(result)
        assertEquals("Hello, On my way!", result.text)
        assertEquals(17, result.cursor)
    }

    @Test
    fun doesNotExpandWithoutBoundaryOrPartialWord() {
        assertNull(TextEditingPolicy.expandAbbreviationOnBoundary("ty", 2, entries))
        assertNull(TextEditingPolicy.expandAbbreviationOnBoundary("party ", 6, entries))
        assertNull(TextEditingPolicy.expandAbbreviationOnBoundary("hello ", 6, entries))
    }
}
