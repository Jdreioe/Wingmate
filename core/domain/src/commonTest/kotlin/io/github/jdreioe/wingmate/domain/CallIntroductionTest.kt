package io.github.jdreioe.wingmate.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class CallIntroductionTest {
    @Test
    fun followsThePrimaryLanguageWithTheUsersName() {
        assertEquals(
            "Du taler med Jonas igennem en talemaskine. Det tager lige lidt ekstra tid.",
            CallIntroduction.text("da-DK", " Jonas "),
        )
        assertEquals(
            "You're talking to Jonas through a speech device. It takes a little extra time.",
            CallIntroduction.text("en-US", "Jonas"),
        )
    }

    @Test
    fun withoutANameTheUserIsMe() {
        assertEquals(
            "Du taler med mig igennem en talemaskine. Det tager lige lidt ekstra tid.",
            CallIntroduction.text("da", ""),
        )
    }

    @Test
    fun unsupportedLanguagesFallBackToEnglish() {
        assertEquals(
            "You're talking to Ana through a speech device. It takes a little extra time.",
            CallIntroduction.text("pt-BR", "Ana"),
        )
    }
}
