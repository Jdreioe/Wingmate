package io.github.jdreioe.wingmate.domain

/** The part of a Message that one device voice speaks after a cloud voice has failed. */
data class BackupSpeech(val segments: List<SpeechSegment>, val voice: Voice?)

/** The device voice chosen to stand in for cloud voices in [languageTag], or null for the device's own default. */
fun Settings.backupVoiceFor(languageTag: String): String? = backupVoices[languageTag.languageCode()]

/** Chooses the backup voice for [languageTag]. A null [voiceName] goes back to the device's default. */
fun Settings.withBackupVoice(languageTag: String, voiceName: String?): Settings {
    val code = languageTag.languageCode()
    return copy(backupVoices = if (voiceName == null) backupVoices - code else backupVoices + (code to voiceName))
}

/** The languages the Communicator uses, each needing at most one backup voice. */
fun Settings.backupVoiceLanguages(): List<String> =
    listOf(primaryLanguage, secondaryLanguage).filter(String::isNotBlank).distinctBy { it.languageCode() }

/**
 * The voices that can be the backup voice for [languageTag]: same language, the exact region first.
 * Voices that need the internet are left out, since being offline is a main reason for a backup.
 */
fun List<Voice>.backupVoicesFor(languageTag: String): List<Voice> =
    filter { it.availableOffline && it.primaryLanguage?.languageCode() == languageTag.languageCode() }
        .sortedByDescending { it.primaryLanguage?.replace('_', '-').equals(languageTag.replace('_', '-'), ignoreCase = true) }

/**
 * Splits [segments] wherever the backup voice changes, since a device voice speaks one language.
 * Text in a language with a chosen voice is spoken by it, at the speed and pitch of [voice]. Other
 * text keeps [voice] and its language tags, so the device picks its default for each language.
 */
fun Settings.backupSpeech(
    segments: List<SpeechSegment>,
    voice: Voice?,
    defaultLanguage: String = primaryLanguage,
): List<BackupSpeech> {
    fun SpeechSegment.language() = languageTag?.takeIf(String::isNotBlank) ?: defaultLanguage

    val parts = mutableListOf<BackupSpeech>()
    var language = segments.firstOrNull { it.text.isNotBlank() }?.language() ?: defaultLanguage
    for (segment in segments) {
        // Spaces and pauses belong to the text around them, never to a voice of their own.
        if (segment.text.isNotBlank()) language = segment.language()
        val chosen = backupVoiceFor(language)
        val part = if (chosen == null) {
            BackupSpeech(listOf(segment), voice)
        } else {
            BackupSpeech(
                listOf(segment.copy(languageTag = null)),
                Voice(
                    name = chosen,
                    primaryLanguage = language,
                    selectedLanguage = language,
                    pitch = voice?.pitch,
                    rate = voice?.rate,
                ),
            )
        }
        val previous = parts.lastOrNull()
        if (previous != null && previous.voice?.name == part.voice?.name) {
            parts[parts.lastIndex] = previous.copy(segments = previous.segments + part.segments)
        } else {
            parts += part
        }
    }
    return parts
}

private fun String.languageCode() = replace('_', '-').substringBefore('-').lowercase()
