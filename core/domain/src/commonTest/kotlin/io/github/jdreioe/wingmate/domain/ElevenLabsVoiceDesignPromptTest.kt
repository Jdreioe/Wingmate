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
    fun highlightsWholeTraitsAcrossCaseAndPreservesUtf16Offsets() {
        val text = "🎙️ WARM and steady pace, with a calm delivery. Warmhearted."
        val matches = ElevenLabsVoiceDesignPrompt.highlightTraits(
            text, labels = listOf("warm", "steady pace", "calm"), chipPhrases = emptyList(),
        )
        assertEquals(listOf("WARM", "steady pace", "calm"), matches.map {
            text.substring(it.start, it.endExclusive)
        })
    }

    @Test
    fun highlightsInsertedPhraseOnlyWhenItHasNoRecognizedLabel() {
        val deep = "A lower-pitched voice with a full, resonant sound."
        val warm = "A warm and approachable tone."
        val text = "$deep $warm"
        val matches = ElevenLabsVoiceDesignPrompt.highlightTraits(
            text, labels = listOf("deep", "warm"), chipPhrases = listOf(deep, warm),
        )
        assertEquals(listOf(deep, "warm"), matches.map { text.substring(it.start, it.endExclusive) })
    }

    @Test
    fun skipsDuplicatesAndKeepsThePromptWithinTheProviderLimit() {
        assertNull(ElevenLabsVoiceDesignPrompt.addTrait("A WARM TONE.", "A warm tone.", prepend = false))
        val full = "x".repeat(ElevenLabsVoiceCreationLimits.maxDescriptionLength)
        assertNull(ElevenLabsVoiceDesignPrompt.addTrait(full, "A warm tone.", prepend = false))
    }
}
