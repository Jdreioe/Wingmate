package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.domain.obf.inferWordType
import io.github.jdreioe.wingmate.domain.obf.inflectedForms

/**
 * Index short runs from the bundled examples by their consonants. This lets one
 * token omit both spaces and vowels without searching the app's entire dictionary.
 */
internal class TypingRepair(private val language: String, examples: List<String>) {
    private val vowels = if (language == "da") "aeiouyæøå" else "aeiou"
    private val vocabulary = mutableSetOf<String>()
    private val runs = mutableMapOf<String, MutableSet<String>>()
    private val shortcuts = if (language == "en") mapOf(
        "pls" to "please", "plz" to "please", "thx" to "thank you", "tysm" to "thank you so much",
        "brb" to "be right back", "asap" to "as soon as possible",
    ) else mapOf(
        "mvh" to "med venlig hilsen", "vh" to "venlig hilsen", "fx" to "for eksempel",
        "osv" to "og så videre",
    )

    init {
        for (sentence in examples) {
            val words = sentence.lowercase().split(' ')
            vocabulary.addAll(words)
            for (start in words.indices) {
                for (end in start + 1..minOf(words.size, start + 8)) {
                    val phrase = words.subList(start, end).joinToString(" ")
                    runs.getOrPut(signature(phrase)) { mutableSetOf() }.add(phrase)
                }
            }
        }
    }

    private fun signature(text: String) = text.filterNot { it == ' ' || it in vowels }

    fun repair(text: String): String {
        val tokens = word.findAll(text).toList()
        if (tokens.size !in 1..20) return text
        val options = tokens.mapIndexed { index, match -> candidates(match.value, index == 0) }
        var result = text
        for (i in tokens.indices.reversed()) {
            val original = tokens[i].value
            // Context distinguishes e.g. Danish "for hjlp" (hjælp) and "du hjlp" (hjælpe).
            val left = options.getOrNull(i - 1)?.singleOrNull()?.substringAfterLast(' ')
            val right = options.getOrNull(i + 1)?.singleOrNull()?.substringBefore(' ')
            val choice = options[i].singleOrNull { candidate ->
                original.lowercase() in shortcuts || ' ' in candidate ||
                    adjacent(left, candidate) || adjacent(candidate, right)
            } ?: continue
            if (choice == original.lowercase()) continue
            result = result.replaceRange(tokens[i].range, choice)
        }
        if (result == text) return text
        val first = tokens.first().range.first
        return result.replaceRange(first, first + 1, result[first].uppercase())
    }

    private fun adjacent(left: String?, right: String?): Boolean {
        if (left == null || right == null) return false
        val pair = "$left $right"
        return runs[signature(pair)]?.contains(pair) == true
    }

    private fun candidates(surface: String, first: Boolean): Set<String> {
        val input = surface.lowercase()
        if (input in vocabulary || input.any(Char::isDigit)) return setOf(input)
        if (surface != input && (!first || surface.drop(1) != input.drop(1))) return setOf(input)
        shortcuts[input]?.let { return setOf(it) }
        if (language == "en" && input == "u") return setOf("you")
        if (input.length < 2) return setOf(input)
        val matches = runs[signature(input)].orEmpty().filterTo(mutableSetOf()) { phrase ->
            // Very short strings need an exact match before we split them into words.
            if (input.length < 5 && ' ' in phrase) input == phrase.replace(" ", "")
            else input.first() == phrase.first() && isContraction(input, phrase)
        }
        if (matches.isEmpty() && input.length >= 3) {
            vocabulary.filterTo(matches) { it.length >= 4 && it.first() == input.first() && oneTypo(input, it) }
        }
        if (surface != input || inferWordType(input, language) != null) matches.removeAll { ' ' !in it }
        if (matches.isEmpty() || wordTypes.any { inflectedForms(input, it, language).isNotEmpty() }) return setOf(input)
        return matches
    }

    /** Only vowels may be missing, and every word must still have a letter in the input. */
    private fun isContraction(input: String, phrase: String): Boolean {
        var index = 0
        for (part in phrase.split(' ')) {
            val start = index
            for (letter in part) {
                if (input.getOrNull(index) == letter) index++
                else if (letter !in vowels) return false
            }
            if (index == start) return false
        }
        return index == input.length
    }

    private fun oneTypo(input: String, target: String): Boolean {
        val i = input.commonPrefixWith(target).length
        return when (input.length - target.length) {
            -1 -> input.drop(i) == target.drop(i + 1)
            1 -> i > 0 && input[i] == input[i - 1] && input.drop(i + 1) == target.drop(i)
            0 -> i + 1 < input.length && input[i] == target[i + 1] && input[i + 1] == target[i] &&
                input.drop(i + 2) == target.drop(i + 2)
            else -> false
        }
    }

    private companion object {
        val word = Regex("[\\p{L}0-9]+")
        val wordTypes = listOf(WordType.Noun, WordType.Verb, WordType.Descriptor)
    }
}
