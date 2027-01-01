package io.github.jdreioe.wingmate.domain

import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.domain.obf.countingPlural
import io.github.jdreioe.wingmate.domain.obf.inflectedForms

/** One selected Button, or one typed word or fixed phrase such as "last week". */
internal class SentenceUnit(val text: String, val part: MessagePart, val language: String, isFirst: Boolean) {
    val key = text.lowercase()
    val isButton = part.source is MessagePartSource.ScreenButton
    val lemma = (part.screenWord?.base ?: text).lowercase()

    /** A capital inside typed text usually marks a name. Leave it alone. */
    private val isName = !isButton && !isFirst && text != key

    /** Trust the Button's word type. Typed words must be in the dictionary for [type]. */
    fun isA(type: WordType): Boolean = when {
        isButton -> part.screenWord?.type == type
        isName -> false
        else -> inflectedForms(key, type, language).isNotEmpty()
    }
}

/** Output text. [unit] keeps the original Button; null is a word Wingmate added. */
internal class Piece(val text: String, val unit: SentenceUnit? = null)

internal fun SentenceUnit.keep() = Piece(text, this)
internal fun SentenceUnit.write(text: String) = Piece(text, this)
internal fun added(text: String) = listOf(Piece(text))

internal class Clause(val pieces: List<Piece>, val isQuestion: Boolean)

/** [person] is the pronoun that decides agreement, e.g. "he" for "my friend". */
internal class Subject(val pieces: List<Piece>, val person: String)

/** When the clause happens, as stated by a time word. */
internal enum class Tense { Past, Present, Future }

/** The frame around a clause. Time and question words can be selected first or last. */
internal class ClauseFrame(units: List<SentenceUnit>, times: Map<String, Tense>, questions: Set<String>, polite: Set<String>) {
    val time: SentenceUnit?
    val timeFirst: Boolean
    val question: SentenceUnit?
    val politeness: SentenceUnit?
    val body: UnitReader
    val tense: Tense

    init {
        val rest = ArrayDeque(units)
        politeness = if (rest.size > 1 && rest.last().key in polite) rest.removeLast() else null
        val first = rest.firstOrNull()?.takeIf { it.key in times }?.also { rest.removeFirst() }
        question = when {
            rest.firstOrNull()?.key in questions -> rest.removeFirst()
            rest.size > 1 && rest.last().key in questions -> rest.removeLast()
            else -> null
        }
        time = first ?: rest.lastOrNull()?.takeIf { it.key in times }?.also { rest.removeLast() }
        timeFirst = first != null
        tense = times[time?.key] ?: Tense.Present
        body = UnitReader(rest.toList())
    }
}

/** A cursor over a clause. Grammar functions either consume a construction or return null. */
internal class UnitReader(private val units: List<SentenceUnit>) {
    @PublishedApi internal var position = 0
    val isEmpty: Boolean get() = position == units.size
    val remaining: Int get() = units.size - position
    /** Run [read], returning to the current unit if the construction does not match. */
    inline fun <T : Any> attempt(read: () -> T?): T? {
        val start = position
        return read() ?: null.also { position = start }
    }
    fun peek(offset: Int = 0): SentenceUnit? = units.getOrNull(position + offset)
    fun next(): SentenceUnit = units[position++]
    fun take(vararg keys: String): SentenceUnit? = if (peek()?.key in keys) next() else null
    fun takeIn(keys: Set<String>): SentenceUnit? = if (peek()?.key in keys) next() else null
}

/** Two or more, as a word or digits. */
internal fun SentenceUnit.isPluralCount(words: Set<String>) = key in words || (key.toIntOrNull() ?: 0) > 1

internal fun SentenceUnit.isSingularNoun() = isA(WordType.Noun) && key == lemma && countingPlural(key, language) != null

/**
 * Rebuild a clause only if every unit has a known place in it. Clauses are joined by a
 * selected connector. A clause that cannot be read makes the whole result null.
 */
internal fun reconstruct(
    units: List<SentenceUnit>,
    connectors: Set<String>,
    clause: (List<SentenceUnit>) -> Clause?,
): Clause? {
    clause(units)?.let { return it }
    for (i in 2..units.size - 3) {
        if (units[i].key !in connectors) continue
        val left = clause(units.subList(0, i))?.takeUnless { it.isQuestion } ?: continue
        val right = reconstruct(units.subList(i + 1, units.size), connectors, clause)
            ?.takeUnless { it.isQuestion } ?: continue
        return Clause(left.pieces + units[i].keep() + right.pieces, isQuestion = false)
    }
    return null
}
