package io.github.jdreioe.wingmate.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VoiceCatalogTest {
    @Test
    fun catalogsAreFilteredToTheSelectedCloudProvider() {
        val azure = Voice(name = "en-US-AvaMultilingualNeural", provider = VoiceProvider.AZURE)
        val chirp = Voice(name = "google|CHIRP_3_HD|Kore", provider = VoiceProvider.GOOGLE, googleModel = GoogleVoiceModel.CHIRP_3_HD)
        val savedByAnOlderVersion = Voice(name = "da-DK-Wavenet-A", provider = VoiceProvider.GOOGLE)
        val voices = listOf(azure, chirp, savedByAnOlderVersion)

        assertEquals(listOf(azure), voices.forTtsEngine(TtsEngine.AZURE_USER_RESOURCE))
        assertEquals(listOf(chirp), voices.forTtsEngine(TtsEngine.GOOGLE_CLOUD))
        assertTrue(voices.forTtsEngine(TtsEngine.SYSTEM).isEmpty())
    }

    @Test
    fun googleCatalogHasOneEntryPerChirpSpeakerAndNoOtherModels() {
        val voices = listOf("en-US-Chirp3-HD-Kore", "da-DK-Chirp3-HD-Kore", "da-DK-Wavenet-F", "en-US-Studio-O", "en-US-Journey-D")
            .map { Voice(name = it, primaryLanguage = it.take(5), provider = VoiceProvider.GOOGLE) }
            .toGoogleVoiceCatalog()

        val kore = voices.single()
        assertEquals("google|CHIRP_3_HD|Kore", kore.name)
        assertEquals("Kore", kore.displayName)
        assertEquals(listOf("da-DK", "en-US"), kore.supportedLanguages)
        assertEquals("", kore.selectedLanguage)
        assertEquals("en-US", kore.withPreferredSupportedLanguage("en-US").selectedLanguage)
    }

    @Test
    fun persistedVoiceIsBackfilledWithCatalogMetadata() {
        val persisted = Voice(name = "en-US-BrianMultilingual", primaryLanguage = "en-US")
        val catalog = listOf(
            Voice(
                name = "en-US-BrianMultilingual",
                primaryLanguage = "en-US",
                supportedLanguages = listOf("en-US", "da-DK", "de-DE"),
                provider = VoiceProvider.AZURE,
            ),
        )

        val enriched = persisted.withCatalogMetadata(catalog)

        assertEquals(listOf("en-US", "da-DK", "de-DE"), enriched.supportedLanguages)
        assertEquals(VoiceProvider.AZURE, enriched.provider)
        assertEquals("en-US", enriched.primaryLanguage)
    }

    @Test
    fun persistedVoiceKeepsOwnMetadataAndIsUntouchedWhenCatalogLacksIt() {
        val persisted = Voice(
            name = "en-US-BrianMultilingual",
            supportedLanguages = listOf("fr-FR"),
            provider = VoiceProvider.GOOGLE,
        )

        assertEquals(persisted, persisted.withCatalogMetadata(emptyList()))
        assertEquals(
            listOf("fr-FR"),
            persisted.withCatalogMetadata(
                listOf(Voice(name = "en-US-BrianMultilingual", supportedLanguages = listOf("da-DK"), provider = VoiceProvider.AZURE)),
            ).supportedLanguages,
        )
        assertEquals(
            VoiceProvider.GOOGLE,
            persisted.withCatalogMetadata(
                listOf(Voice(name = "en-US-BrianMultilingual", supportedLanguages = listOf("da-DK"), provider = VoiceProvider.AZURE)),
            ).provider,
        )
    }
}
