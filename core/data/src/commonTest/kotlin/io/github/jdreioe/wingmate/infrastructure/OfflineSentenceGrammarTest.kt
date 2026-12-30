package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.Message
import io.github.jdreioe.wingmate.domain.MessageLanguageSpan
import io.github.jdreioe.wingmate.domain.MessagePart
import io.github.jdreioe.wingmate.domain.MessagePartSource
import io.github.jdreioe.wingmate.domain.ScreenWord
import io.github.jdreioe.wingmate.domain.TextSpan
import io.github.jdreioe.wingmate.domain.obf.WordType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OfflineSentenceGrammarTest {
    private fun suggest(text: String, language: String = "en") =
        OfflineSentenceGrammar.suggest(Message(listOf(MessagePart(text))), language)?.displayText

    @Test
    fun combinesAgreementTenseAndNumberWithoutChangingSpacing() {
        assertEquals("He wants two apples", suggest("He want two apple"))
        assertEquals("Yesterday I went to school.", suggest("Yesterday I go school."))
        assertEquals("Jeg spiser to æbler", suggest("Jeg spise to æble", "da-DK"))
        assertEquals("Jeg er meget glad", suggest("Jeg være meget glad", "da"))
        assertEquals("We have  3 children. ", suggest("We have  3 child. "))
        assertEquals("to børn", suggest("to barn", "da"))
    }

    @Test
    fun onlyBridgesGapsSupportedByTheLocalModel() {
        assertEquals("I am tired", suggest("I tired"))
        assertEquals("She is ready", suggest("She ready"))
        assertEquals("We are happy", suggest("We happy"))
        assertEquals("Hun er glad", suggest("Hun glad", "da"))
        assertNull(suggest("I in"))
        assertNull(suggest("She busy"))
        assertEquals("Jeg er træt", suggest("Jeg træt", "da"))
        assertEquals("I want to go home", suggest("I want go home"))
        assertNull(suggest("I want home"))
        assertNull(suggest("I want water"))
    }

    @Test
    fun leavesAmbiguityAndDeliberateChoicesAlone() {
        for (text in listOf("two sheep", "two water", "two children", "two apple pies", "She can eat",
            "Yesterday I lie", "He never want", "He want no help", "She May", "He want. I go.", "I want?")) {
            assertNull(suggest(text), text)
        }
        for (text in listOf("to sko", "to børn", "to glas", "to æg", "to jordbær", "Jeg vil spise")) {
            assertNull(suggest(text, "da"), text)
        }
        assertNull(suggest("He want two apple", "de"))
    }

    @Test
    fun insertedLinkDoesNotReplaceOrRelabelTheDestinationButton() {
        fun button(label: String, type: WordType) = MessagePart(
            " $label", source = MessagePartSource.ScreenButton("s", "p", label, ScreenWord(label, type, "en"))
        )
        val trip = Message(listOf(MessagePart("Yesterday I"), button("go", WordType.Verb), button("school", WordType.Noun)))
        val suggestion = requireNotNull(OfflineSentenceGrammar.suggest(trip, "en"))
        assertEquals("Yesterday I went to school", suggestion.spokenText)
        assertEquals(suggestion.spokenText, suggestion.displayText)
        assertEquals(trip.parts[1].source, suggestion.parts[1].source)
        assertEquals(trip.parts.last(), suggestion.parts.last())
        assertEquals("Yesterday I go school", trip.displayText)
    }

    @Test
    fun skipsProtectedContentAndMixedLanguages() {
        val text = MessagePart("He want two apple")
        for (part in listOf(text.copy(mathMode = true), text.copy(recordingPath = "recording"),
            text.copy(spokenText = "alternate"), text.copy(source = MessagePartSource.Phrase("p")))) {
            assertNull(OfflineSentenceGrammar.suggest(Message(listOf(part)), "en"))
        }
        val tagged = Message(listOf(text), listOf(MessageLanguageSpan(TextSpan(1, 3), "da")))
        assertNull(OfflineSentenceGrammar.suggest(tagged, "en"))
    }
}
