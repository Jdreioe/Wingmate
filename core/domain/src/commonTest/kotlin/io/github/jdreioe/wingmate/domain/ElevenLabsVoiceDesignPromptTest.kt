package io.github.jdreioe.wingmate.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ElevenLabsVoiceDesignPromptTest {
    @Test
    fun addsTraitsWithoutReplacingTheDescription() {
        val added = ElevenLabsVoiceDesignPrompt.addTrait(
            "Soft spoken", "A warm and approachable tone.", prepend = false,
        )
        assertEquals("Soft spoken. A warm and approachable tone.", added)
        assertEquals(
            "Native Danish. Soft spoken. A warm and approachable tone.",
            ElevenLabsVoiceDesignPrompt.addTrait(checkNotNull(added), "Native Danish.", prepend = true),
        )
    }

    @Test
    fun skipsDuplicatesAndKeepsThePromptWithinTheProviderLimit() {
        assertNull(ElevenLabsVoiceDesignPrompt.addTrait("A WARM TONE.", "A warm tone.", prepend = false))
        val full = "x".repeat(ElevenLabsVoiceCreationLimits.maxDescriptionLength)
        assertNull(ElevenLabsVoiceDesignPrompt.addTrait(full, "A warm tone.", prepend = false))
    }
}
