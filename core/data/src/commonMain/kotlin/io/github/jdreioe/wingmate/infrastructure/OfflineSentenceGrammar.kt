package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.Message
import io.github.jdreioe.wingmate.domain.suggestSentence

/** Separate seed-only evidence keeps sentence editing independent of learning and downloads. */
object OfflineSentenceGrammar {
    private val english by lazy {
        SimpleNGramPredictionService.seedTrigrams(
            OfflineLanguageSeedCorpus.sentencesFor("en") + listOf(
                "I go to school", "I want to eat", "I need to rest", "I am hungry", "I am happy",
                "I am ready", "I am sick", "I am thirsty", "I am sad", "I am scared",
            )
        )
    }
    private val danish by lazy {
        SimpleNGramPredictionService.seedTrigrams(
            OfflineLanguageSeedCorpus.sentencesFor("da") + listOf(
                "Jeg er glad", "Jeg er sulten", "Jeg er tørstig", "Jeg er klar", "Jeg er bange",
            )
        )
    }

    fun suggest(message: Message, primaryLanguage: String): Message? =
        message.suggestSentence(primaryLanguage) { left, link, right ->
            // Agreement is supplied by the grammar rules. Reuse adjective evidence across subjects.
            val transitions = when (link) {
                "er" -> danish["jeg er"]
                "am", "is", "are" -> english["i am"]
                "to" -> english["$left to"]
                else -> null
            }
            transitions?.containsKey(right) == true
        }
}
