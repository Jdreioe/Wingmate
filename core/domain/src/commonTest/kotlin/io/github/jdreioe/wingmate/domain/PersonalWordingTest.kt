package io.github.jdreioe.wingmate.domain

import io.github.jdreioe.wingmate.domain.obf.WordType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PersonalWordingTest {
    private fun button(label: String, type: WordType? = null) = MessagePart(
        label,
        source = MessagePartSource.ScreenButton("core", "home", label, type?.let { ScreenWord(label, it, "en") }),
    )

    private fun select(vararg parts: MessagePart) =
        parts.fold(Message()) { message, part -> message.appendPart(part, spellingMode = false) }

    @Test
    fun aWordingMatchesOnlyTheWholeSelection() {
        val saved = Settings().withWording("Mom  hospital ", "I want mom to come to the hospital").personalWordings

        assertEquals("I want mom to come to the hospital", saved.wordingFor(select(button("mom"), button("hospital"))))
        assertNull(saved.wordingFor(select(button("mom"), button("hospital"), button("now"))))
        assertNull(saved.wordingFor(select(button("hospital"), button("mom"))))
        assertNull(saved.wordingFor(Message(listOf(MessagePart("mom hospital?")))))
    }

    @Test
    fun savingAgainReplacesTheWordingAndForgettingRemovesIt() {
        val settings = Settings().withWording("me tea", "Tea, please").withWording("me rest", "I need a break")
            .withWording("Me tea", "I would love some tea")

        assertEquals(
            listOf(PersonalWording("Me tea", "I would love some tea"), PersonalWording("me rest", "I need a break")),
            settings.personalWordings,
        )
        assertEquals(listOf("me rest"), settings.withoutWording("ME TEA").personalWordings.map { it.selection })
        assertEquals(settings, settings.withWording("me tea", "  "))
    }

    @Test
    fun buttonsKeepTheirSymbolWhereTheirWordIsUsed() {
        val mom = button("mom")
        val want = button("want", WordType.Verb)
        val at = button("at")
        val message = select(want, mom, at, button("hospital")).withWording("Mom wants that, at the hospital!")

        assertEquals("Mom wants that, at the hospital!", message.displayText)
        assertEquals(message.displayText, message.spokenText)
        assertEquals(
            listOf("Mom" to mom.source, " wants" to want.source, " at" to at.source, " hospital" to button("hospital").source),
            message.parts.filter { it.source != MessagePartSource.Typed }.map { it.displayText to it.source },
        )
    }

    @Test
    fun aRepeatedButtonIsPlacedOnceForEachTap() {
        val more = button("more")
        val message = select(more, more).withWording("More and more and more")

        assertEquals(listOf("More", " and", " more", " and more"), message.parts.map { it.displayText })
    }
}
