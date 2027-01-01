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
        assertEquals("She is busy", suggest("She busy"))
        assertEquals("Jeg er træt", suggest("Jeg træt", "da"))
        assertEquals("I want to go home", suggest("I want go home"))
        assertNull(suggest("I want home"))
        assertNull(suggest("I want water"))
    }

    @Test
    fun repairsCompressedTypingAndKeepsPunctuation() {
        assertEquals("Can you help me please?", suggest("cn u hlp me pls?"))
        assertEquals("I want to go home", suggest("iwnttogohme"))
        assertEquals("Can I have some water please?", suggest("cn i hv sm wtr pls?"))
        assertEquals("I need help please!", suggest("ineed hlep plz!"))
        assertEquals("Thank you so much", suggest("tysm"))
        assertEquals("Jeg vil gerne hjem", suggest("jg vl grn hjm", "da"))
        assertEquals("Kan du hjælpe mig?", suggest("kanduhjælpemig?", "da"))
        assertEquals("Jeg har brug for hjælp", suggest("jeg har brg for hjlp", "da"))
    }

    @Test
    fun repairsSeveralGapsAndCoordinatedClausesTogether() {
        assertEquals("I need to go to the bathroom", suggest("I need go bathroom"))
        assertEquals("I need to go to the bathroom", suggest("I need to go bathroom"))
        assertEquals("I need to go to the bathroom", suggest("I need go to bathroom"))
        assertEquals("I want to go to school", suggest("i wnt go school"))
        assertEquals("She wants to go home", suggest("She wants go home"))
        assertEquals("Yesterday I went to school", suggest("Yesterday I went school"))
        assertEquals("I want to play outside", suggest("i want play outside"))
        assertEquals("I want two red apples", suggest("I want two red apple"))
        assertEquals("Jeg skal på toilettet", suggest("Jeg skal toilet", "da"))
        assertEquals("Kan du hjælpe mig?", suggest("Kan du hjlp mig?", "da"))
        assertEquals("She is very tired and she needs a break", suggest("She very tired and she need break"))
        assertEquals("Jeg er meget træt og jeg har brug for hjælp", suggest("Jeg meget træt og jeg brug hjælp", "da"))
        assertEquals("Han har brug for en pause", suggest("Han brug pause", "da"))
        assertEquals("He wants two apples and I want to go home", suggest("He want two apple and I want go home"))
    }

    @Test
    fun protectsNamesNumbersNegativesAndWordsOutsideTheSeedCorpus() {
        for (text in listOf("I need Hope", "I want Walter", "I want later", "I need 2", "I cant go",
            "I do not wnt water", "no thx", "I want to go home", "I want home", "thx@example.com",
            "I need to go to the bathroom", "Yesterday I went to school", "I need a break",
            "I need too", "I go the other way", "I need Watr", "hmpf")) {
            assertNull(suggest(text), text)
        }
        assertNull(suggest("Jeg vil ikke hjm", "da"))
        assertNull(suggest("tysm", "de"))
        val custom = MessagePart("tysm", source = MessagePartSource.ScreenButton("s", "p", "private"))
        assertNull(OfflineSentenceGrammar.suggest(Message(listOf(custom)), "en"))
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

        val buttons = listOf(button("need", WordType.Verb), button("go", WordType.Verb), button("bathroom", WordType.Noun))
        val request = Message(listOf(MessagePart("I")) + buttons)
        val fixed = requireNotNull(OfflineSentenceGrammar.suggest(request, "en"))
        assertEquals("I need to go to the bathroom", fixed.spokenText)
        assertEquals(buttons, fixed.parts.filter { it.source is MessagePartSource.ScreenButton })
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
