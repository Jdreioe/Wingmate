package io.github.jdreioe.wingmate.domain

import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.domain.obf.agreeVerb
import io.github.jdreioe.wingmate.domain.obf.countingPlural
import io.github.jdreioe.wingmate.domain.obf.englishPast
import io.github.jdreioe.wingmate.domain.obf.inflectedForms

/** A transient preview. Identity distinguishes taps from previous revisions, even for identical text. */
class SentenceEdit(val replacement: Message, val isUndo: Boolean)

/** A short, single sentence only. The caller supplies evidence from the offline trigram model. */
fun Message.suggestSentence(
    primaryLanguage: String,
    supports: (String, String, String) -> Boolean,
): Message? {
    if (parts.size !in 1..24 || languageSpans.isNotEmpty() || editProvenance.isNotEmpty()) return null
    if (parts.any { it.recordingPath != null || it.mathMode || it.source is MessagePartSource.Phrase ||
            it.displayText != it.spokenText || it.displayText.length > 120
        }) return null
    if (parts.sumOf { it.displayText.length } > 120) return null
    val languages = parts.flatMap { listOfNotNull(it.languageTag, it.screenWord?.locale) }
        .map { it.language() }.distinct()
    if (languages.size > 1) return null
    val language = languages.singleOrNull() ?: primaryLanguage.language()
    if (language != "en" && language != "da") return null

    val words = mutableListOf<SentenceWord>()
    for ((index, part) in parts.withIndex()) {
        val text = part.displayText
        if (index > 0 && !text.startsWith(' ') && !parts[index - 1].displayText.endsWith(' ')) return null
        val content = if (index == parts.lastIndex) text.trimEnd().removeSuffix(".") else text
        for (match in token.findAll(content)) {
            val value = match.value
            if (!value.all(Char::isLetter) && !value.all(Char::isDigit)) return null
            if (part.source != MessagePartSource.Typed && value != content.trim()) return null
            words += SentenceWord(index, match.range, value, part)
        }
    }
    if (words.size !in 2..20 || words.any { it.key in negatives }) return null

    suggestPredicate(words, language, supports)
    // Only the final noun, so "two apple pies" never becomes "two apples pies".
    val noun = words.last()
    val count = words[words.lastIndex - 1].key
    val numbers = if (language == "en") englishCounts else danishCounts
    val plural = count in numbers || (count.toIntOrNull() ?: 0) > 1
    if (plural && noun.canChange(WordType.Noun) && noun.base == noun.text) {
        noun.replacement = countingPlural(noun.text, language) ?: noun.text
    }
    val changes = words.filter { it.before != null || it.replacement != it.text }
    if (changes.isEmpty()) return null
    return copy(parts = buildList {
        for ((index, part) in this@suggestSentence.parts.withIndex()) {
            var text = part.displayText
            for (edit in changes.asReversed()) {
                if (edit.index != index) continue
                var replacement = edit.replacement
                edit.before?.let { link ->
                    if (part.source == MessagePartSource.Typed) replacement = "$link $replacement"
                    else add(MessagePart(" $link", languageTag = part.languageTag))
                }
                text = text.replaceRange(edit.range, replacement)
            }
            add(if (text == part.displayText) part else part.copy(displayText = text, spokenText = text))
        }
    })
}

private fun suggestPredicate(
    words: List<SentenceWord>,
    language: String,
    supports: (String, String, String) -> Boolean,
) {
    val english = language == "en"
    val yesterday = english && words.first().key == "yesterday"
    val start = if (yesterday) 1 else 0
    val subject = words[start].key
    if (subject !in (if (english) englishSubjects else danishSubjects)) return
    val verb = words.getOrNull(start + 1) ?: return

    // In a two-word message "ready" is more likely a state than the verb "to ready".
    if (words.size == 2 && verb.canChange(WordType.Descriptor) &&
        inflectedForms(verb.text, WordType.Descriptor, language).isNotEmpty()
    ) {
        val copula = agreeVerb(if (english) "be" else "være", subject, language)
        if (supports(subject, copula, verb.key)) verb.before = copula
        return
    }
    if (!verb.canChange(WordType.Verb)) return
    val present = agreeVerb(verb.base, subject, language)
    // Respect a different tense already selected on the grammar strip.
    if (verb.text == verb.base || verb.text == present) {
        verb.replacement = if (yesterday) englishPast(verb.base, subject) ?: verb.text else present
    }
    val next = words.getOrNull(start + 2) ?: return
    val lemma = verb.base.lowercase()
    if (english && lemma in infinitiveHeads && next.canChange(WordType.Verb, WordType.Noun) &&
        supports(lemma, "to", next.key)
    ) next.before = "to"
}

private class SentenceWord(val index: Int, val range: IntRange, val text: String, val part: MessagePart) {
    val key = text.lowercase()
    val base = part.screenWord?.base ?: text
    var replacement = text
    var before: String? = null

    fun canChange(vararg types: WordType): Boolean =
        if (part.source == MessagePartSource.Typed) text == key
        else part.screenWord?.type in types && text == part.displayText.trim()
}

private fun String.language() = substringBefore('-').substringBefore('_').lowercase()
private val token = Regex("\\S+")
private val negatives = setOf(
    "no", "not", "never", "neither", "nor", "nobody", "nothing", "nowhere",
    "ikke", "aldrig", "ingen", "intet", "ingenting", "nej",
)
private val englishSubjects = setOf("i", "you", "he", "she", "it", "we", "they")
private val danishSubjects = setOf("jeg", "du", "han", "hun", "den", "det", "vi", "i", "de", "man")
private val infinitiveHeads = setOf("go", "want", "need", "like")
private val englishCounts = setOf("two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
private val danishCounts = setOf("to", "tre", "fire", "fem", "seks", "syv", "otte", "ni", "ti")
