package io.github.jdreioe.wingmate.ui

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private val localeDisplayNameCache = ConcurrentHashMap<String, String>()

/** A user-facing, localized name for a BCP-47 language tag while preserving the tag for storage. */
fun localizedLocaleDisplayName(languageTag: String): String {
    val displayLocale = Locale.getDefault()
    val cacheKey = "${displayLocale.toLanguageTag()}|$languageTag"
    return localeDisplayNameCache.getOrPut(cacheKey) {
        val locale = Locale.forLanguageTag(languageTag.replace('_', '-'))
        locale.getDisplayName(displayLocale).ifBlank { languageTag }
    }
}
