package io.github.jdreioe.wingmate.domain.obf

/**
 * Alternatives for one localized Button word, in selection order. Pass the original
 * word even if agreement changed its spelling. Phrases and other languages stay literal.
 */
fun inflectedForms(word: String, type: WordType?, locale: String?): List<String> {
    if (!word.isSingleWord()) return emptyList()
    val base = word.lowercase()
    val forms = when (locale.languageCode()) {
        "en" -> when (type) {
            WordType.Verb -> verbForms(base, "en")?.choices
            WordType.Noun -> nounForms(base, englishNounBucket(base.take(2)))
            WordType.Descriptor -> lookup(base, englishAdjectiveBucket(base.take(2)), '|')
            else -> null
        }
        "da" -> when (type) {
            WordType.Verb -> verbForms(base, "da")?.choices
            WordType.Noun -> danishNounForms(base)
            WordType.Descriptor -> lookup(base, danishAdjectiveBucket(base.take(2)), '|')
            else -> null
        }
        else -> null
    }
    return forms.orEmpty().filterNot { it == base }.distinct().map { it.matchCase(word) }
}

/**
 * Present tense for a Verb Button directly after a subject pronoun. Looking only at
 * the adjacent token leaves infinitives after modals (e.g. "jeg vil gå") untouched.
 */
fun agreeVerb(word: String, previousWord: String?, locale: String?): String {
    if (previousWord == null || !word.isSingleWord()) return word
    val subject = previousWord.trim().lowercase()
    val base = word.lowercase()
    val present = when (locale.languageCode()) {
        "en" -> when (subject) {
            "he", "she", "it" -> verbForms(base, "en")?.present
            "i" -> if (base in presentBe) "am" else null
            "you", "we", "they" -> if (base in presentBe) "are" else null
            else -> null
        }
        "da" -> when (subject) {
            "jeg", "du", "han", "hun", "den", "det", "vi", "i", "de", "man" -> verbForms(base, "da")?.present
            else -> null
        }
        else -> null
    }
    return present?.matchCase(word) ?: word
}

private fun String?.languageCode() = this?.substringBefore('-')?.substringBefore('_')?.lowercase()

private fun String.isSingleWord(): Boolean =
    length > 1 && all(Char::isLetter) && (all(Char::isUpperCase) || drop(1).all(Char::isLowerCase))

private fun String.matchCase(original: String): String = when {
    original.all(Char::isUpperCase) -> uppercase()
    original.first().isUpperCase() -> replaceFirstChar { it.uppercase() }
    else -> this
}

private val presentBe = setOf("be", "am", "is", "are")

private class VerbForms(val present: String, val choices: List<String>)

private val englishBe = VerbForms("is", listOf("is", "am", "are", "was", "were", "being", "been"))
private val danishEr = VerbForms("er", listOf("er", "var", "været", "være"))

/** Search only the matching prefix. Each row has a lemma, present and remaining choices. */
private fun verbForms(base: String, language: String): VerbForms? {
    val bucket = when (language) {
        "en" -> if (base in presentBe) return englishBe else englishVerbBucket(base.take(2))
        "da" -> if (base == "er") return danishEr else danishVerbBucket(base.take(2))
        else -> null
    } ?: return null
    val choices = lookup(base, bucket) ?: return null
    return VerbForms(choices.first(), choices)
}

/** Adjective choices can contain spaces, so their two forms use a pipe separator. */
private fun lookup(base: String, bucket: String?, separator: Char = ' '): List<String>? {
    if (bucket == null) return null
    val key = "\n$base "
    val row = bucket.indexOf(key)
    if (row < 0) return null
    val start = row + key.length
    return bucket.substring(start, bucket.indexOf('\n', start)).split(separator)
}

/** Regular endings are stored as +suffix. A stem change has its full spelling. */
private fun nounForms(base: String, bucket: String?): List<String>? {
    return lookup(base, bucket)?.map { expandNoun(base, it.removePrefix("=")) }
}

private fun danishNounForms(base: String): List<String>? {
    val forms = nounForms(base, danishNounBucket(base.take(2))) ?: return null
    val possessive = if (base.last() in "sxz") "$base'" else base + "s"
    return forms + possessive
}

private fun expandNoun(base: String, form: String) =
    if (form.startsWith('+')) base + form.drop(1) else form

/** Counting takes an indefinite plural. Never substitute a possessive or e.g. skoene. */
internal fun countingPlural(word: String, language: String): String? {
    val base = word.lowercase()
    val prefix = base.take(2)
    val form = when (language) {
        "en" -> lookup(base, englishNounBucket(prefix))?.firstOrNull()?.takeUnless { '\'' in it }
        "da" -> lookup(base, danishNounBucket(prefix))?.getOrNull(1)?.takeUnless { it.startsWith('=') }
        else -> null
    } ?: return null
    return expandNoun(base, form).matchCase(word)
}

/** A missing past (e.g. lie) shifts the -ing form forward in the compact table. */
internal fun englishPast(word: String, subject: String): String? {
    val base = word.lowercase()
    val past = if (base in presentBe) {
        if (subject in listOf("we", "you", "they")) "were" else "was"
    } else {
        val choices = verbForms(base, "en")?.choices ?: return null
        if (choices.getOrNull(2)?.endsWith("ing") != true) return null
        choices[1]
    }
    return past.matchCase(word)
}

/** Each Danish row lists present, past and past participle. */
internal fun danishPast(lemma: String): String? =
    verbForms(lemma, "da")?.choices?.takeIf { it.size == 3 }?.get(1)
