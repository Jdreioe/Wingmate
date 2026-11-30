package io.github.jdreioe.wingmate.domain

/**
 * Domain port for loading voices from a cloud TTS provider catalog.
 *
 * - [list] returns an empty list when unconfigured or on transient failures so pickers can keep cached voices.
 * - [load] propagates provider and transport errors so credential-verification flows can report them.
 */
interface CloudVoiceCatalog {
    suspend fun list(): List<Voice>
    suspend fun load(): List<Voice> = list()
}

/** Domain port for Azure Speech voice catalog loading. */
interface AzureVoiceCatalogPort : CloudVoiceCatalog

/** Domain port for Google Cloud TTS voice catalog loading. */
interface GoogleVoiceCatalogPort : CloudVoiceCatalog

/** Domain port for reading the saved ElevenLabs account's voices and subscription usage. */
interface ElevenLabsVoiceCatalogPort : CloudVoiceCatalog {
    suspend fun loadSubscriptionUsage(): ElevenLabsSubscriptionUsage?
    suspend fun designVoice(description: String): List<ElevenLabsVoicePreview>
    suspend fun saveDesignedVoice(name: String, description: String, previewId: String)
    suspend fun cloneVoice(name: String, recordingBase64: String, extension: String): ElevenLabsCloneResult
}
