package io.github.jdreioe.wingmate.domain

import kotlinx.serialization.Serializable

/** How the Communicator wants one exact selection said. Private: never log either text. */
@Serializable
data class PersonalWording(val selection: String, val wording: String)

/** The selection a wording would be remembered for, and the text to start editing from. */
data class WordingDraft(val selection: Message, val wording: String)

/** Remembers [wording] for [selection], replacing what was saved for it. The newest comes first. */
fun Settings.withWording(selection: String, wording: String): Settings {
    val saved = PersonalWording(selection.trim(), wording.trim())
    if (saved.selection.isEmpty() || saved.wording.isEmpty()) return this
    return copy(personalWordings = listOf(saved) + withoutWording(selection).personalWordings)
}

fun Settings.withoutWording(selection: String): Settings =
    copy(personalWordings = personalWordings.filterNot { it.selection.wordingKey() == selection.wordingKey() })

/** Matches a whole Message in any language. Null means Wingmate has nothing saved for it. */
fun List<PersonalWording>.wordingFor(message: Message): String? {
    if (isEmpty() || !message.canBeReworded()) return null
    val key = message.displayText.wordingKey()
    return firstOrNull { it.selection.wordingKey() == key }?.wording
}

/** Punctuation stays in the key, since "you ok?" and "you ok" can need different wordings. */
private fun String.wordingKey() = lowercase().split(' ', '\n', '\t').filter(String::isNotEmpty).joinToString(" ")

/** Leaves out Messages whose recordings, pronunciation or marked languages plain text would lose. */
fun Message.canBeReworded(): Boolean =
    parts.size in 1..24 && languageSpans.isEmpty() && editProvenance.isEmpty() &&
        parts.none {
            it.recordingPath != null || it.mathMode || it.source is MessagePartSource.Phrase ||
                it.displayText != it.spokenText
        } && parts.sumOf { it.displayText.length } <= 120

/** Buttons whose word, or another form of it, is in [wording] keep their symbol there. */
fun Message.withWording(wording: String): Message {
    val text = wording.trim()
    if (text == displayText.trim()) return this
    val placed = mutableListOf<Pair<IntRange, MessagePart>>()
    for (part in parts) {
        if (part.source !is MessagePartSource.ScreenButton) continue
        val words = listOf(part.displayText.trim()) + part.screenWord?.forms.orEmpty()
        val range = words.firstNotNullOfOrNull { word ->
            text.wholeWordRanges(word).firstOrNull { found -> placed.none { (taken, _) -> found.overlaps(taken) } }
        } ?: continue
        placed += range to part
    }
    val typed = MessagePart("", languageTag = parts.firstNotNullOfOrNull { it.languageTag })
    var position = 0
    return Message(buildList {
        fun add(end: Int, origin: MessagePart) {
            if (end > position) text.substring(position, end).let { add(origin.copy(displayText = it, spokenText = it)) }
            position = end
        }
        for ((range, part) in placed.sortedBy { it.first.first }) {
            // The space belongs to the Button after it, as when it was tapped.
            val start = if (range.first - 1 >= position && text[range.first - 1] == ' ') range.first - 1 else range.first
            add(start, typed)
            add(range.last + 1, part)
        }
        add(text.length, typed)
    })
}

private fun String.wholeWordRanges(word: String): Sequence<IntRange> {
    if (word.isEmpty()) return emptySequence()
    return generateSequence(indexOf(word, ignoreCase = true)) { indexOf(word, it + 1, ignoreCase = true) }
        .takeWhile { it >= 0 }
        .map { it until it + word.length }
        .filter { getOrNull(it.first - 1)?.isLetterOrDigit() != true && getOrNull(it.last + 1)?.isLetterOrDigit() != true }
}

private fun IntRange.overlaps(other: IntRange) = first <= other.last && other.first <= last
