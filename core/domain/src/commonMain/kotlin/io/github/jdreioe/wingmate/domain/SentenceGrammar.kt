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
    repairTyping: (text: String, language: String) -> String,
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

    // Spelling repairs are for plain typing only. Button labels and custom vocabulary are deliberate.
    val typed = parts.singleOrNull()?.takeIf { it.source == MessagePartSource.Typed }
    val input = if (typed != null) {
        val content = typed.displayText.withoutTerminalPunctuation()
        if (!content.all { it.isLetter() || it == ' ' || it.isDigit() } ||
            token.findAll(content).any { it.value.lowercase() in negatives }
        ) return null
        val repaired = repairTyping(typed.displayText, language)
        if (repaired == typed.displayText) this
        else copy(parts = listOf(typed.copy(displayText = repaired, spokenText = repaired)))
    } else this

    val words = mutableListOf<SentenceWord>()
    for ((index, part) in input.parts.withIndex()) {
        val text = part.displayText
        if (index > 0 && !text.startsWith(' ') && !parts[index - 1].displayText.endsWith(' ')) return null
        val content = if (index == parts.lastIndex) text.withoutTerminalPunctuation() else text
        for (match in token.findAll(content)) {
            val value = match.value
            if (!value.all(Char::isLetter) && !value.all(Char::isDigit)) return null
            if (part.source != MessagePartSource.Typed && value != content.trim()) return null
            words += SentenceWord(index, match.range, value, part)
        }
    }
    if (words.size !in 1..20 || words.any { it.key in negatives }) return null
    val subjects = if (language == "en") englishSubjects else danishSubjects
    val conjunction = if (language == "en") "and" else "og"
    var start = 0
    // "I need help and she tired" has two clauses. "You and I" has a compound subject.
    for (i in words.indices) {
        if (i - start >= 2 && words[i].key == conjunction && words.getOrNull(i + 1)?.key in subjects) {
            suggestClause(words.subList(start, i), language, supports)
            start = i + 1
        }
    }
    suggestClause(words.subList(start, words.size), language, supports)
    if (input === this && words.none { it.changed }) return null
    for ((i, word) in words.withIndex()) {
        if (word.part.source == MessagePartSource.Typed &&
            ((i == 0 && word.key in subjects) || (language == "en" && word.key == "i"))
        ) word.replacement = word.text.replaceFirstChar { it.uppercase() }
    }
    val changes = words.filter { it.changed }
    if (changes.isEmpty()) return input
    return input.copy(parts = buildList {
        for ((index, part) in input.parts.withIndex()) {
            var text = part.displayText
            for (edit in changes.asReversed()) {
                if (edit.index != index) continue
                var replacement = edit.replacement
                edit.before?.let { link ->
                    if (part.source == MessagePartSource.Typed) replacement = "$link $replacement"
                    else {
                        val insertion = if (text.startsWith(' ')) " $link" else "$link "
                        add(MessagePart(insertion, languageTag = part.languageTag))
                    }
                }
                text = text.replaceRange(edit.range, replacement)
            }
            add(if (text == part.displayText) part else part.copy(displayText = text, spokenText = text))
        }
    })
}

private fun String.withoutTerminalPunctuation(): String {
    val text = trimEnd()
    return when (text.lastOrNull()) {
        '.', '!', '?' -> text.dropLast(1)
        else -> text
    }
}

private fun suggestClause(
    words: List<SentenceWord>,
    language: String,
    supports: (String, String, String) -> Boolean,
) {
    if (words.size < 2) return
    val english = language == "en"
    // Only the final noun, so "two apple pies" never becomes "two apples pies".
    val noun = words.last()
    val previous = words[words.lastIndex - 1]
    val count = if (words.size >= 3 && previous.canChange(WordType.Descriptor) &&
        inflectedForms(previous.text, WordType.Descriptor, language).isNotEmpty()
    ) words[words.lastIndex - 2].key else previous.key
    val numbers = if (english) englishCounts else danishCounts
    if ((count in numbers || (count.toIntOrNull() ?: 0) > 1) &&
        noun.canChange(WordType.Noun) && noun.base == noun.text
    ) noun.replacement = countingPlural(noun.text, language) ?: noun.text

    val yesterday = english && words.first().key == "yesterday"
    val start = if (yesterday) 1 else 0
    val subject = words[start].key
    if (subject !in (if (english) englishSubjects else danishSubjects)) return
    val verb = words.getOrNull(start + 1) ?: return

    val modifier = if (english) "very" else "meget"
    val adjectiveIndex = if (verb.key == modifier) start + 2 else start + 1
    val adjective = words.getOrNull(adjectiveIndex) ?: return
    if (adjectiveIndex == words.lastIndex && adjective.canChange(WordType.Descriptor) &&
        inflectedForms(adjective.text, WordType.Descriptor, language).isNotEmpty()
    ) {
        val copula = agreeVerb(if (english) "be" else "være", subject, language)
        if (supports(subject, copula, adjective.key)) {
            verb.before = if (yesterday) englishPast("be", subject) else copula
        }
        return
    }

    if (!english) suggestDanishLinks(words, supports)
    if (!verb.canChange(WordType.Verb)) return
    val present = agreeVerb(verb.base, subject, language)
    // Respect a different tense already selected on the grammar strip.
    if (verb.text == verb.base || verb.text == present) {
        verb.replacement = if (yesterday) englishPast(verb.base, subject) ?: verb.text else present
    }
    if (english) suggestEnglishLinks(words, start + 1, supports)
}

/** Follow infinitives and already supplied links, e.g. "need to go bathroom". */
private fun suggestEnglishLinks(
    words: List<SentenceWord>,
    start: Int,
    supports: (String, String, String) -> Boolean,
) {
    var i = start
    while (i < words.lastIndex) {
        val head = words[i]
        val lemma = linkVerbs[head.base.lowercase()] ?: break
        if (!head.canChange(WordType.Verb)) break
        val hasTo = words[i + 1].key == "to"
        i += if (hasTo) 2 else 1
        val target = words.getOrNull(i) ?: break
        if (!target.canChange(WordType.Verb, WordType.Noun)) break
        target.before = when {
            target.key == "the" -> {
                val noun = words.getOrNull(i + 1) ?: break
                if (!hasTo && supports(lemma, "to", "the") && supports("to", "the", noun.key)) "to" else break
            }
            supports(lemma, "to", target.key) -> if (hasTo) null else "to"
            supports(lemma, "to", "the") && supports("to", "the", target.key) ->
                if (hasTo) "the" else "to the"
            !hasTo && supports(lemma, "a", target.key) -> "a"
            !hasTo && supports(lemma, "the", target.key) -> "the"
            else -> break
        }
    }
}

private fun suggestDanishLinks(words: List<SentenceWord>, supports: (String, String, String) -> Boolean) {
    if (words[1].key == "skal" && words.size == 3) {
        val place = words.last()
        if (!place.canChange(WordType.Noun)) return
        if (supports("skal", "i", place.key)) place.before = "i"
        else {
            // Only choose a definite form explicitly attested in the destination phrase.
            val form = (listOf(place.key) + inflectedForms(place.key, WordType.Noun, "da"))
                .firstOrNull { supports("skal", "på", it) } ?: return
            place.before = "på"
            place.replacement = form
        }
        return
    }
    val hasHar = words[1].key == "har"
    val i = if (hasHar) 2 else 1
    val brug = words.getOrNull(i)?.takeIf { it.key == "brug" } ?: return
    val hasFor = words.getOrNull(i + 1)?.key == "for"
    val item = words.getOrNull(if (hasFor) i + 2 else i + 1) ?: return
    val article = when {
        supports("brug", "for", item.key) -> null
        supports("brug", "for", "en") && supports("for", "en", item.key) -> "en"
        supports("brug", "for", "et") && supports("for", "et", item.key) -> "et"
        else -> return
    }
    if (!hasHar) brug.before = "har"
    item.before = if (hasFor) article else if (article == null) "for" else "for $article"
}

private class SentenceWord(val index: Int, val range: IntRange, val text: String, val part: MessagePart) {
    val key = text.lowercase()
    val base = part.screenWord?.base ?: text
    var replacement = text
    var before: String? = null
    val changed: Boolean get() = before != null || replacement != text

    fun canChange(vararg types: WordType): Boolean =
        if (part.source == MessagePartSource.Typed) text == key
        else part.screenWord?.type in types && text == part.displayText.trim()
}

private fun String.language() = substringBefore('-').substringBefore('_').lowercase()
private val token = Regex("\\S+")
private val negatives = setOf(
    "no", "not", "cant", "cannot", "dont", "dnt", "wont", "never", "neither", "nor", "nobody", "nothing", "nowhere",
    "ikke", "aldrig", "ingen", "intet", "ingenting", "nej",
)
private val englishSubjects = setOf("i", "you", "he", "she", "it", "we", "they")
private val danishSubjects = setOf("jeg", "du", "han", "hun", "den", "det", "vi", "i", "de", "man")
private val linkVerbs by lazy {
    buildMap {
        for (verb in listOf("go", "want", "need", "like")) {
            put(verb, verb)
            for (form in inflectedForms(verb, WordType.Verb, "en")) put(form, verb)
        }
    }
}
private val englishCounts = setOf("two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
private val danishCounts = setOf("to", "tre", "fire", "fem", "seks", "syv", "otte", "ni", "ti")
