package io.github.jdreioe.wingmate.ui

import io.github.jdreioe.wingmate.domain.Voice

// Search and filter helpers for the voice picker in Settings.

internal fun matchesVoiceFilters(
    voice: Voice,
    queryTerms: List<String>,
    genderFilter: String?
): Boolean {
    if (genderFilter != null && !voice.gender.equals(genderFilter, ignoreCase = true)) {
        return false
    }

    if (queryTerms.isEmpty()) {
        return true
    }

    val searchable = buildVoiceSearchText(voice)
    return queryTerms.all { term -> searchable.contains(term) }
}

internal fun buildVoiceSearchText(voice: Voice): String {
    val supported = voice.supportedLanguages ?: emptyList()
    return buildString {
        append(voice.displayName.orEmpty())
        append(' ')
        append(voice.name.orEmpty())
        append(' ')
        append(voice.primaryLanguage.orEmpty())
        voice.primaryLanguage?.let { append(' '); append(localizedLocaleDisplayName(it)) }
        append(' ')
        append(voice.gender.orEmpty())
        if (supported.isNotEmpty()) {
            append(' ')
            append(supported.joinToString(" "))
            append(' ')
            append(supported.joinToString(" ") { localizedLocaleDisplayName(it) })
        }
    }.lowercase()
}
