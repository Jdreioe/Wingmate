package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.Message
import io.github.jdreioe.wingmate.domain.MessagePart
import io.github.jdreioe.wingmate.domain.MessagePartSource
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.domain.obf.withWordType
import io.github.jdreioe.wingmate.domain.withSmartGrammar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TelegraphicSentenceTest {
    private val types = mapOf(
        "n" to WordType.Noun, "v" to WordType.Verb, "d" to WordType.Descriptor, "p" to WordType.Pronoun,
        "q" to WordType.Question, "o" to WordType.Other, "s" to WordType.Social,
    )

    /** Select each Button the way a Screen does, including automatic verb agreement. */
    private fun select(selection: String, language: String): Message {
        if ('/' !in selection) return Message(listOf(MessagePart(selection)))
        val settings = Settings(smartGrammarEnabled = true, primaryLanguage = language)
        return selection.split('|').map(String::trim).fold(Message()) { message, entry ->
            val (label, type) = entry.split('/')
            val button = ObfButton(id = label, label = label).withWordType(types.getValue(type))
            val board = ObfBoard(format = "open-board-0.1", id = "page", locale = language, buttons = listOf(button))
            val part = MessagePart(label, source = MessagePartSource.ScreenButton("screen", "page", label))
            message.appendPart(part.withSmartGrammar(message, board, button, settings), spellingMode = false)
        }
    }

    private fun suggest(message: Message, language: String) = OfflineSentenceGrammar.suggest(message, language)

    @Test
    fun englishCorpus() = check(TelegraphicCorpus.english, "en")

    @Test
    fun danishCorpus() = check(TelegraphicCorpus.danish, "da")

    private fun check(cases: List<TelegraphicCorpus.Case>, language: String) {
        val wrong = cases.mapNotNull { case ->
            val actual = suggest(select(case.selection, language), language)
            val text = actual?.displayText
            when {
                text != case.expected -> "${case.selection}: expected ${case.expected}, was $text"
                actual != null && actual.spokenText != text -> "${case.selection}: speaks ${actual.spokenText}"
                else -> null
            }
        }
        assertTrue(wrong.isEmpty(), "${wrong.size} of ${cases.size} wrong\n" + wrong.joinToString("\n"))
    }

    /** Every combination must keep all selections and settle after one suggestion. */
    @Test
    fun suggestionsKeepEverySelectionAndAreStable() {
        val english = combinations(
            listOf("", "yesterday/d", "tomorrow/d", "where/q", "when/q", "what/q", "why/q"),
            listOf("I/p", "me/p", "she/p", "they/p", "mom/n", "friend/n", "it/p"),
            listOf("", "not/o"),
            listOf("tired/d", "park/n", "go/v", "go/v | school/n", "go/v | park/n | dad/n", "want/v | eat/v", "want/v | go/v | home/n",
                "eat/v | two/d | apple/n", "play/v | friend/n", "like/v | music/n", "need/v | help/v", "listen/v | mom/n"),
        )
        val danish = combinations(
            listOf("", "i går/d", "i morgen/d", "hvor/q", "hvornår/q", "hvad/q", "hvorfor/q"),
            listOf("jeg/p", "mig/p", "hun/p", "vi/p", "mor/n", "ven/n", "det/p"),
            listOf("", "ikke/o"),
            listOf("træt/d", "park/n", "gå/v", "gå/v | skole/n", "skal/v | park/n | far/n", "vil/v | spise/v", "vil/v | hjem/n",
                "spise/v | to/d | æble/n", "lege/v | ven/n", "kan lide/v | musik/n", "vil/v | vand/n", "lytte/v | mor/n"),
        )
        for ((language, selections) in listOf("en" to english, "da" to danish)) {
            var suggested = 0
            for (selection in selections) {
                val message = select(selection, language)
                val result = suggest(message, language) ?: continue
                suggested++
                fun buttons(value: Message) = value.parts.mapNotNull { it.source as? MessagePartSource.ScreenButton }
                assertEquals(buttons(message).toSet(), buttons(result).toSet(), "$selection -> ${result.displayText}")
                assertEquals(buttons(message).size, buttons(result).size, "$selection -> ${result.displayText}")
                assertEquals("not/o" in selection || "ikke/o" in selection,
                    Regex("\\b(not|ikke)\\b").containsMatchIn(result.displayText), result.displayText)
                assertNull(suggest(Message(listOf(MessagePart(result.displayText))), language)?.displayText, result.displayText)
                assertNull(suggest(result, language)?.displayText, result.displayText)
            }
            assertTrue(suggested > selections.size / 4, "$language: only $suggested of ${selections.size}")
        }
    }

    private fun combinations(vararg slots: List<String>): List<String> =
        slots.fold(listOf("")) { all, slot ->
            all.flatMap { start -> slot.map { listOf(start, it).filter(String::isNotEmpty).joinToString(" | ") } }
        }

    @Test
    fun ordinarySentencesStayAsWritten() {
        for (language in listOf("en", "da")) {
            for (sentence in OfflineLanguageSeedCorpus.sentencesFor(language)) {
                assertNull(suggest(Message(listOf(MessagePart(sentence))), language)?.displayText, sentence)
            }
        }
    }
}
