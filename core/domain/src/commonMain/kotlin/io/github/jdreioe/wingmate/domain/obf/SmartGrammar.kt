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
            WordType.Noun -> englishNounForms(base)
            WordType.Descriptor -> englishAdjectives[base]
            else -> null
        }
        "da" -> when (type) {
            WordType.Verb -> verbForms(base, "da")?.choices
            WordType.Noun -> danishNouns[base]
            WordType.Descriptor -> danishAdjectives[base]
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

private fun String.consonantY() = endsWith('y') && this[lastIndex - 1] !in "aeiou"

private fun String.withEnglishS() = when {
    consonantY() -> dropLast(1) + "ies"
    endsWith('s') || endsWith('x') || endsWith('z') || endsWith("sh") || endsWith("ch") -> this + "es"
    else -> this + "s"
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
    val key = "\n$base "
    val row = bucket.indexOf(key)
    if (row < 0) return null
    val start = row + key.length
    val choices = bucket.substring(start, bucket.indexOf('\n', start)).split(' ')
    return VerbForms(choices.first(), choices)
}

private val englishPlurals = mapOf(
    "person" to "people", "child" to "children", "man" to "men", "woman" to "women",
    "tooth" to "teeth", "foot" to "feet", "mouse" to "mice", "goose" to "geese",
    "knife" to "knives", "leaf" to "leaves", "life" to "lives", "wolf" to "wolves",
    "tomato" to "tomatoes", "potato" to "potatoes"
)

private val noEnglishPlural = setOf(
    "sheep", "fish", "deer", "food", "milk", "bread", "water", "music", "rice", "money",
    "homework", "furniture", "police", "clothing", "weather", "snow", "rain", "hair"
)

private fun englishNounForms(base: String): List<String> {
    if (base in englishPlurals.values || base in noEnglishPlural) return listOf("$base's")
    // Many starter Buttons already name plurals, e.g. shoes, toys and glasses.
    if (base.endsWith('s') && !base.endsWith("ss") && !base.endsWith("us")) return listOf("$base'")
    return listOf(englishPlurals[base] ?: base.withEnglishS(), "$base's")
}

// Descriptor also covers adverbs like "again" and "nu" in the starter vocabulary.
private val englishAdjectives = buildMap {
    put("good", listOf("better", "best"))
    put("bad", listOf("worse", "worst"))
    put("little", listOf("less", "least"))
    put("many", listOf("more", "most"))
    put("far", listOf("farther", "farthest"))
    val regular = "big small hot cold happy sad angry sick fast slow loud quiet old new easy hard " +
        "long short warm wet dry clean dirty soft nice silly tasty scary funny heavy tall light thin " +
        "fat high low wide deep strong weak large dark bright hungry thirsty early late pretty young"
    for (base in regular.split(' ')) {
        val stem = when (base) {
            "big", "hot", "sad", "wet", "thin", "fat" -> base + base.last()
            else -> if (base.consonantY()) base.dropLast(1) + "i" else base.removeSuffix("e")
        }
        put(base, listOf(stem + "er", stem + "est"))
    }
    for (base in "tired difficult beautiful important excited worried nervous interesting scared".split(' ')) {
        put(base, listOf("more $base", "most $base"))
    }
}

// Danish gender and plural class cannot in general be inferred from spelling.
// Group known nouns by gender, with an explicit stem for e.g. kat → katten.
private val danishNouns = buildMap {
    fun noun(base: String, genderEnding: String, plural: String?, stem: String) {
        val definite = stem.removeSuffix("e") + genderEnding
        val possessive = if (base.last() in "sxz") "$base'" else base + "s"
        put(base, listOfNotNull(definite, plural, possessive))
    }
    fun common(base: String, plural: String? = null, stem: String = base) = noun(base, "en", plural, stem)
    fun neuter(base: String, plural: String? = null, stem: String = base) = noun(base, "et", plural, stem)

    for (base in "pige skole kvinde familie læge sygeplejerske tante flaske kage jakke trøje uge".split(' ')) {
        common(base, base + "r")
    }
    for (base in "bil telefon person banan appelsin".split(' ')) {
        common(base, base + "er")
    }
    for (base in "hund dreng hest gris stol computer bold dag seng arm".split(' ')) common(base, base + "e")
    for (base in "mad mælk musik medicin kaffe is fisk".split(' ')) common(base)
    common("bog", "bøger")
    common("mor", "mødre")
    common("far", "fædre")
    common("søster", "søstre")
    common("bror", "brødre")
    common("ven", "venner", "venn")
    common("mand", "mænd")
    common("kat", "katte", "katt")
    common("bus", "busser", "buss")
    common("kop", "kopper", "kopp")
    common("hånd", "hænder")
    common("fod", "fødder")
    common("tand", "tænder")
    common("lærer", "lærere")
    common("smerte", "smerter")
    for (base in "æble badeværelse værelse vindue tæppe".split(' ')) neuter(base, base + "r")
    for (base in "hus bord".split(' ')) neuter(base, base + "e")
    for (base in "vand brød spil puslespil kort ben hår svar lys tog".split(' ')) neuter(base)
    neuter("barn", "børn")
    neuter("glas", stem = "glass")
    neuter("hjem", stem = "hjemm")
    neuter("arbejde", "arbejder")
    neuter("toilet", "toiletter", "toilett")
    neuter("æg", stem = "ægg")
    neuter("menneske", "mennesker")
}

private val danishAdjectives = buildMap {
    put("god", listOf("bedre", "bedst"))
    put("godt", listOf("bedre", "bedst"))
    put("dårlig", listOf("værre", "værst"))
    put("dårligt", listOf("værre", "værst"))
    put("stor", listOf("større", "størst"))
    put("lille", listOf("mindre", "mindst"))
    put("gammel", listOf("ældre", "ældst"))
    put("ung", listOf("yngre", "yngst"))
    put("lang", listOf("længere", "længst"))
    put("mange", listOf("flere", "flest"))
    put("få", listOf("færre", "færrest"))
    val regular = "hurtig varm kold glad træt syg klar høj svær kort hård blød ren sjov " +
        "sød stærk svag rolig ny fin klog tung let tyk nem langsom tom smuk"
    for (base in regular.split(' ')) {
        val stem = when (base) {
            "let", "tyk", "nem", "langsom", "tom", "smuk", "træt" -> base + base.last()
            else -> base
        }
        val superlative = if (stem.endsWith("ig")) stem + "st" else stem + "est"
        put(base, listOf(stem + "ere", superlative))
    }
}
