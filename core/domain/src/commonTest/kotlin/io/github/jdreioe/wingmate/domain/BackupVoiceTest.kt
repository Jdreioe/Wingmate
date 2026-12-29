package io.github.jdreioe.wingmate.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class BackupVoiceTest {
    private val cloud = Voice(name = "cloud", primaryLanguage = "da-DK", pitch = 1.1, rate = 0.8)
    private val settings = Settings(primaryLanguage = "da-DK")

    @Test
    fun `a chosen voice covers every region of its language until it is cleared`() {
        val chosen = settings.withBackupVoice("en-GB", "alice").withBackupVoice("da-DK", "mette")
        assertEquals("alice", chosen.backupVoiceFor("en_US"))
        assertEquals("mette", chosen.backupVoiceFor("DA"))

        val cleared = chosen.withBackupVoice("en-US", null)
        assertEquals(null, cleared.backupVoiceFor("en-GB"))
        assertEquals("mette", cleared.backupVoiceFor("da-DK"))
    }

    @Test
    fun `only voices that work offline are offered and the exact region comes first`() {
        val voices = listOf(
            Voice(name = "australian", primaryLanguage = "en-AU"),
            Voice(name = "american", primaryLanguage = "en-us"),
            Voice(name = "streamed", primaryLanguage = "en-US", availableOffline = false),
            Voice(name = "danish", primaryLanguage = "da-DK"),
        )
        assertEquals(listOf("american", "australian"), voices.backupVoicesFor("en-US").map { it.name })
    }

    @Test
    fun `the chosen voice speaks its language at the cloud voice's speed and pitch`() {
        val part = settings.withBackupVoice("da", "mette")
            .backupSpeech(listOf(SpeechSegment("Hej")), cloud).single()

        assertEquals(
            Voice(name = "mette", primaryLanguage = "da-DK", selectedLanguage = "da-DK", pitch = 1.1, rate = 0.8),
            part.voice,
        )
    }

    @Test
    fun `text in a language without a choice is left to the device`() {
        val segments = listOf(
            SpeechSegment("Hej "),
            SpeechSegment(" ", pauseDurationMs = 200),
            SpeechSegment("hello", languageTag = "en-US"),
            SpeechSegment(" igen", languageTag = "da-DK"),
        )
        val parts = settings.withBackupVoice("da", "mette").backupSpeech(segments, cloud)

        assertEquals(listOf("mette", "cloud", "mette"), parts.map { it.voice?.name })
        // The pause stays with the Danish text before it, and the English text keeps its language.
        assertEquals(segments.take(2), parts[0].segments)
        assertEquals(listOf(segments[2]), parts[1].segments)
    }

    @Test
    fun `without any choice the text stays in one piece`() {
        val segments = listOf(SpeechSegment("Hej "), SpeechSegment("hello", languageTag = "en-US"))
        assertEquals(listOf(BackupSpeech(segments, cloud)), settings.backupSpeech(segments, cloud))
    }
}
