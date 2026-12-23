package io.github.jdreioe.wingmate.infrastructure

/**
 * Drawings of nudity, genitals, and sexual acts. Symbol search hides them unless someone
 * turns them on in Parental controls. Drawings about abuse stay visible, so a person can
 * always tell what happened to them.
 */
internal object SensitiveSymbols {
    /** ARASAAC pictograms of this kind that its own `sex` mark misses. */
    private val unmarkedArasaacIds = setOf<Long>(3410, 11234, 22192, 28873, 38935, 38943, 39684, 39699, 39776)

    /** Marked as sexual, but show clothed people and stand for sexual abuse and rape. */
    private val abuseArasaacIds = setOf<Long>(30999, 34262, 34605)

    /** OpenSymbols has no such mark, and its safe search lets these through. */
    private val terms = Regex(
        listOf(
            "penis(es)?", "vaginas?", "vulvas?", "clitoris", "testicles?", "scrotum", "genitals?", "genitalia",
            "anus", "private parts", "naked", "nude", "nudity", "breasts", "boobs",
            "erections?", "ejaculat\\w*", "masturbat\\w*", "orgasms?", "semen", "sperm",
            "coitus", "intercourse", "fuck\\w*", "mak(e|ing) love", "sexual relations?", "sexuality",
            "(have|having|oral|anal) sex", "sex (education|toys?|shops?|work|workers?|acts?|dolls?)",
            "erotic\\w*", "porn\\w*", "prostitut\\w*", "strip club", "condoms?", "(anti )?contracepti\\w*",
        ).joinToString("|", prefix = "\\b(", postfix = ")\\b"),
    )
    private val separators = Regex("[^a-z]+")

    fun isSensitiveArasaac(id: Long, markedSexual: Boolean): Boolean =
        (markedSexual && id !in abuseArasaacIds) || id in unmarkedArasaacIds

    /** Uses the key and file name, which stay English whatever language was searched in. */
    fun isSensitiveOpenSymbol(symbol: OpenSymbolsClient.SymbolResult): Boolean =
        listOfNotNull(symbol.symbol_key, symbol.image_url?.substringAfterLast('/'), symbol.name)
            .any { terms.containsMatchIn(it.lowercase().replace("%20", " ").replace(separators, " ")) }
}
