package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.Message
import io.github.jdreioe.wingmate.domain.suggestSentence

/** Separate seed-only evidence keeps sentence editing independent of learning and downloads. */
object OfflineSentenceGrammar {
    private class Model(language: String, examples: List<String>) {
        private val sentences = OfflineLanguageSeedCorpus.sentencesFor(language) + examples
        val trigrams = SimpleNGramPredictionService.seedTrigrams(sentences)
        val typing = TypingRepair(language, sentences)
    }

    private val english by lazy {
        Model("en", listOf(
            "I go to school", "I want to eat", "I need to rest", "I am hungry", "I am happy",
            "I am ready", "I am sick", "I am thirsty", "I am sad", "I am scared",
            "I want to go to the park", "I want to go to the toilet", "I want to go to bed",
            "I want to play outside", "I want to play with you", "I need to use the bathroom",
            "I need a drink", "I need a moment", "I need a minute", "I want a break",
            "I need water", "I want water", "I need the toilet", "I need some water", "Please help me", "Can you help me",
        ))
    }
    private val danish by lazy {
        Model("da", listOf(
            "Jeg er glad", "Jeg er sulten", "Jeg er tørstig", "Jeg er klar", "Jeg er bange",
            "Jeg har brug for vand", "Jeg har brug for mere tid", "Jeg har brug for et øjeblik",
            "Jeg skal i skole", "Jeg skal på hospitalet", "Kan du hjælpe mig med det", "Jeg vil gerne hjem nu",
        ))
    }

    fun suggest(message: Message, primaryLanguage: String): Message? =
        message.suggestSentence(primaryLanguage, repairTyping = { text, language ->
            (if (language == "da") danish else english).typing.repair(text)
        }) { left, link, right ->
            // Agreement is supplied by the grammar rules. Reuse adjective evidence across subjects.
            val transitions = when (link) {
                "er" -> danish.trigrams["jeg er"]
                "am", "is", "are" -> english.trigrams["i am"]
                "for", "en", "et", "på", "i" -> danish.trigrams["$left $link"]
                "to", "a", "the" -> english.trigrams["$left $link"]
                else -> null
            }
            transitions?.containsKey(right) == true
        }
}
