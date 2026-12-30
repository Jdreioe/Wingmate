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
    val negative = token.findAll(displayText.withoutTerminalPunctuation()).any { it.value.lowercase() in negatives }

    // Spelling repairs are for plain typing only. Button labels and custom vocabulary are deliberate.
    val typed = parts.singleOrNull()?.takeIf { it.source == MessagePartSource.Typed }
    val input = if (typed != null && !negative) {
        if (!typed.displayText.withoutTerminalPunctuation().all { it.isLetter() || it == ' ' || it.isDigit() }) return null
        val repaired = repairTyping(typed.displayText, language)
        if (repaired == typed.displayText) this
        else copy(parts = listOf(typed.copy(displayText = repaired, spokenText = repaired)))
    } else this

    input.reconstructSentence(language, supports)?.let { return it }
    // The complete sentence rules place "not" and "ikke". The local repairs below never do.
    return if (negative) null else input.repairLocally(language, wasRepaired = input !== this)
}

/** Agreement, tense and counted nouns in a sentence with parts Wingmate does not recognize. */
private fun Message.repairLocally(language: String, wasRepaired: Boolean): Message? {
    val input = this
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
    if (words.size !in 1..20) return null
    val subjects = if (language == "en") englishSubjects else danishSubjects
    val conjunction = if (language == "en") "and" else "og"
    var start = 0
    // "I need help and she tired" has two clauses. "You and I" has a compound subject.
    for (i in words.indices) {
        if (i - start >= 2 && words[i].key == conjunction && words.getOrNull(i + 1)?.key in subjects) {
            suggestClause(words.subList(start, i), language)
            start = i + 1
        }
    }
    suggestClause(words.subList(start, words.size), language)
    if (!wasRepaired && words.none { it.changed }) return null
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
                text = text.replaceRange(edit.range, edit.replacement)
            }
            add(if (text == part.displayText) part else part.copy(displayText = text, spokenText = text))
        }
    })
}

/** Reads the whole Message as subject, action, object, place, time and question, then writes it out. */
private fun Message.reconstructSentence(
    language: String,
    supports: (String, String, String) -> Boolean,
): Message? {
    val original = displayText
    val sentence = original.withoutTerminalPunctuation()
    val end = original.drop(sentence.length).trim()
    if (sentence != sentence.trim() || "  " in sentence || '\n' in sentence) return null
    val units = mutableListOf<SentenceUnit>()
    for ((index, part) in parts.withIndex()) {
        val text = part.displayText
        if (index > 0 && !text.startsWith(' ') && !parts[index - 1].displayText.endsWith(' ')) return null
        val content = (if (index == parts.lastIndex) text.withoutTerminalPunctuation() else text).trim()
        if (content.isEmpty() || !content.all { it.isLetterOrDigit() || it == ' ' }) return null
        val texts = if (part.source == MessagePartSource.Typed) content.joinFixedPhrases(language) else listOf(content)
        for (unit in texts) units += SentenceUnit(unit, part, language, isFirst = units.isEmpty())
    }
    if (units.size !in 2..20) return null
    val connectors = if (language == "en") setOf("and", "but", "because") else setOf("og", "men", "fordi")
    val clause = reconstruct(
        units, connectors,
        if (language == "en") EnglishSentence(supports)::clause else DanishSentence(supports)::clause,
    ) ?: return null
    // Never offer a sentence that loses or repeats something the Communicator selected.
    if (clause.pieces.mapNotNull { it.unit }.let { it.size != units.size || it.toSet().size != units.size }) return null
    // Danish moves "ikke" after "fordi". Leave that order to the Communicator.
    if (language == "da" && units.any { it.key == "fordi" } && units.any { it.key == "ikke" }) return null
    if (clause.pieces.joinToString(" ") { it.text }.equals(sentence, ignoreCase = true)) return null
    return copy(parts = clause.pieces.toParts(end.ifEmpty { if (clause.isQuestion) "?" else "" }, original.takeLastWhile { it == ' ' }))
}

/** Buttons keep their identity. Neighboring typed and added words become one part. */
private fun List<Piece>.toParts(end: String, trailing: String): List<MessagePart> {
    val language = firstNotNullOfOrNull { it.unit?.part?.languageTag }
    val parts = mutableListOf<MessagePart>()
    fun append(text: String, origin: MessagePart) {
        val last = parts.lastOrNull()
        if (last != null && last.source == MessagePartSource.Typed && origin.source == MessagePartSource.Typed &&
            last.languageTag == origin.languageTag
        ) parts[parts.lastIndex] = last.copy(displayText = last.displayText + text, spokenText = last.spokenText + text)
        else parts += origin.copy(displayText = text, spokenText = text)
    }
    for ((index, piece) in withIndex()) {
        val text = if (index == 0) piece.text.replaceFirstChar { it.uppercase() } else " ${piece.text}"
        append(text, piece.unit?.part ?: MessagePart(text, languageTag = language))
    }
    if (end.isNotEmpty() || trailing.isNotEmpty()) append(end + trailing, MessagePart(end, languageTag = language))
    return parts
}

private fun String.joinFixedPhrases(language: String): List<String> {
    val words = split(' ')
    val phrases = if (language == "en") englishPhrases else danishPhrases
    return buildList {
        var i = 0
        while (i < words.size) {
            val size = (3 downTo 2).firstOrNull { size ->
                i + size <= words.size && words.subList(i, i + size).joinToString(" ").lowercase() in phrases
            } ?: 1
            add(words.subList(i, i + size).joinToString(" "))
            i += size
        }
    }
}

private val englishPhrases = setOf("last week", "last night", "next week", "right now", "in pain")
private val danishPhrases = setOf("i går", "sidste uge", "i morgen", "næste uge", "i dag", "lige nu", "ked af det", "har brug for")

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
) {
    if (words.size < 2) return
    val english = language == "en"
    // Only the final noun, so "two apple pies" never becomes "two apples pies".
    val noun = words.last()
    val previous = words[words.lastIndex - 1]
    val count = if (english && words.size >= 3 && previous.canChange(WordType.Descriptor) &&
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

    if (!verb.canChange(WordType.Verb)) return
    val present = agreeVerb(verb.base, subject, language)
    // Respect a different tense already selected on the grammar strip.
    if (verb.text == verb.base || verb.text == present) {
        verb.replacement = if (yesterday) englishPast(verb.base, subject) ?: verb.text else present
    }
}

private class SentenceWord(val index: Int, val range: IntRange, val text: String, val part: MessagePart) {
    val key = text.lowercase()
    val base = part.screenWord?.base ?: text
    var replacement = text
    val changed: Boolean get() = replacement != text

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
private val englishCounts = setOf("two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
private val danishCounts = setOf("to", "tre", "fire", "fem", "seks", "syv", "otte", "ni", "ti")
