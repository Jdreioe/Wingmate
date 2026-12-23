package io.github.jdreioe.wingmate.application

import io.github.jdreioe.wingmate.domain.ConfigRepository
import io.github.jdreioe.wingmate.domain.ElevenLabsSpeechConfig
import io.github.jdreioe.wingmate.domain.ElevenLabsSpeechConfigStatus
import io.github.jdreioe.wingmate.domain.ElevenLabsSubscriptionUsage
import io.github.jdreioe.wingmate.domain.ElevenLabsCloneResult
import io.github.jdreioe.wingmate.domain.ElevenLabsVoiceCreationLimits
import io.github.jdreioe.wingmate.domain.ElevenLabsVoicePreview
import io.github.jdreioe.wingmate.infrastructure.ElevenLabsRequestException
import io.github.jdreioe.wingmate.domain.GoogleSpeechConfig
import io.github.jdreioe.wingmate.domain.GoogleSpeechConfigStatus
import io.github.jdreioe.wingmate.domain.SpeechServiceConfig
import io.github.jdreioe.wingmate.domain.SpeechServiceConfigStatus
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.withPreferredSupportedLanguage
import io.github.jdreioe.wingmate.infrastructure.AzureSpeechEndpoint
import io.github.jdreioe.wingmate.infrastructure.AzureSpeechEndpointResult
import io.github.jdreioe.wingmate.infrastructure.AzureVoiceRequestException
import io.github.jdreioe.wingmate.infrastructure.GoogleCloudRequestException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * A feature-scoped native boundary around voice selection and cloud speech
 * configuration. Playback goes through [CommunicationSessionFacade].
 *
 * Keep Koin out of this file: the constructor receives exactly the use cases
 * and services this feature needs. Suspend members throw only [NativeFailure]
 * or coroutine cancellation.
 */
class SpeechFacade(
    private val voiceUseCase: VoiceUseCase,
    private val settingsUseCase: SettingsUseCase,
    private val configRepository: ConfigRepository,
) {
    /** Select a voice and align the app's primary language with its language when it changes. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun selectVoiceAndMaybeUpdatePrimary(voice: Voice) = nativeCall {
        val current = settingsUseCase.get()
        val selectedVoice = voice.withPreferredSupportedLanguage(current.primaryLanguage)
        voiceUseCase.select(selectedVoice)
        val candidate = selectedVoice.selectedLanguage
            .takeIf { it.isNotEmpty() }
            ?: selectedVoice.primaryLanguage?.takeIf { it.isNotEmpty() }
            ?: current.primaryLanguage
        if (candidate != current.primaryLanguage) {
            settingsUseCase.update(current.copy(primaryLanguage = candidate))
        }
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun selectedVoice(): Voice? = nativeCall { voiceUseCase.selected() }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun listVoices(): List<Voice> = nativeCall { voiceUseCase.listForEngine(settingsUseCase.get().ttsEngine) }

    /** A failed download keeps and returns the cached catalog, so failures here are storage failures. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun refreshVoicesFromAzure(): List<Voice> = nativeCall { voiceUseCase.refreshFromAzure() }

    /** A failed download keeps and returns the cached catalog, so failures here are storage failures. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun refreshVoicesFromGoogle(): List<Voice> = nativeCall { voiceUseCase.refreshFromGoogle() }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun refreshVoicesFromElevenLabs(): List<Voice> = nativeCall { voiceUseCase.refreshFromElevenLabs() }

    /** Update the selected voice's language and align the app's primary language. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun updateSelectedVoiceLanguage(lang: String) = nativeCall {
        val selected = voiceUseCase.selected()
        if (selected != null && selected.selectedLanguage != lang) {
            voiceUseCase.select(selected.copy(selectedLanguage = lang))
        }
        val current = settingsUseCase.get()
        if (lang != current.primaryLanguage) {
            settingsUseCase.update(current.copy(primaryLanguage = lang))
        }
    }

    /**
     * Select the speech engine by [TtsEngine] name. Fails with
     * [NativeFailureKind.Validation] for an unknown name and keeps the current engine.
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun updateTtsEngineNamed(engine: String) = nativeCall {
        val parsed = TtsEngine.entries.firstOrNull { it.name == engine }
            ?: throw NativeFailure(NativeFailureKind.Validation)
        settingsUseCase.update(settingsUseCase.get().copy(ttsEngine = parsed))
        Unit
    }

    /** Safe for native UI: deliberately never returns the saved subscription key. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun getSpeechConfig(): SpeechServiceConfigStatus = nativeCall { configRepository.getSpeechConfigStatus() }

    /**
     * Stores an Azure resource and switches to it. Fails with
     * [NativeFailureKind.Validation] when the endpoint is not an Azure Speech
     * endpoint or the key is blank.
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun saveAzureSpeechConfig(endpoint: String, subscriptionKey: String) = nativeCall {
        if (!isValidAzureSpeechEndpoint(endpoint) || subscriptionKey.isBlank()) {
            throw NativeFailure(NativeFailureKind.Validation)
        }
        configRepository.saveSpeechConfig(SpeechServiceConfig(endpoint.trim(), subscriptionKey.trim()))
        settingsUseCase.update(settingsUseCase.get().copy(ttsEngine = TtsEngine.AZURE_USER_RESOURCE))
        Unit
    }

    /**
     * Stores an Azure resource and switches to it only if Azure accepts the key for voice
     * discovery. A failed replacement restores the previous resource and engine selection.
     *
     * Fails with [NativeFailureKind.Validation] for an endpoint that is not an Azure Speech
     * endpoint, a blank key, or a key the resource refuses; [NativeFailureKind.Network] when
     * the endpoint cannot be reached or asks to retry; [NativeFailureKind.Persistence] when
     * the key or engine cannot be stored.
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun saveValidatedAzureSpeechConfig(endpoint: String, subscriptionKey: String): List<Voice> =
        saveValidatedAzureSpeechConfig(endpoint, subscriptionKey) { voiceUseCase.loadAzureCatalog() }

    /** [downloadVoices] only asks Azure; saving the catalog is a separate, local step. */
    internal suspend fun saveValidatedAzureSpeechConfig(
        endpoint: String,
        subscriptionKey: String,
        downloadVoices: suspend () -> List<Voice>,
    ): List<Voice> = nativeCall {
        if (!isValidAzureSpeechEndpoint(endpoint) || subscriptionKey.isBlank()) {
            throw NativeFailure(NativeFailureKind.Validation)
        }
        saveOnlyIfVerified(
            engine = TtsEngine.AZURE_USER_RESOURCE,
            candidate = SpeechServiceConfig(endpoint.trim(), subscriptionKey.trim()),
            previous = configRepository.getSpeechConfig(),
            save = configRepository::saveSpeechConfig,
            clear = configRepository::clearSpeechConfig,
            isRefusal = { (it as? AzureVoiceRequestException)?.rejectedCredential == true },
            saveCatalog = voiceUseCase::saveAzureCatalog,
            downloadVoices = downloadVoices,
        )
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun clearAzureSpeechConfig() = nativeCall { configRepository.clearSpeechConfig() }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun getGoogleSpeechConfig(): GoogleSpeechConfigStatus =
        nativeCall { configRepository.getGoogleSpeechConfigStatus() }

    /**
     * Securely stores a candidate key only if Google accepts it for voice discovery.
     * A failed replacement restores the previous credential and engine selection.
     *
     * Fails with [NativeFailureKind.Validation] for a blank key, a key Google
     * refuses, or a project without voices; [NativeFailureKind.Network] when
     * Google cannot be reached or asks to retry; [NativeFailureKind.Persistence]
     * when the key or engine cannot be stored.
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun saveValidatedGoogleSpeechConfig(apiKey: String): List<Voice> =
        saveValidatedGoogleSpeechConfig(apiKey) { voiceUseCase.loadGoogleCatalog() }

    /**
     * Like [saveValidatedGoogleSpeechConfig] but leaves the engine selection alone, for
     * callers that switch engine together with a voice (Android setup and Settings).
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun saveValidatedGoogleCredential(apiKey: String): List<Voice> =
        saveValidatedGoogleSpeechConfig(apiKey, selectEngine = false) { voiceUseCase.loadGoogleCatalog() }

    /** [downloadVoices] only asks Google; saving the catalog is a separate, local step. */
    internal suspend fun saveValidatedGoogleSpeechConfig(
        apiKey: String,
        selectEngine: Boolean = true,
        downloadVoices: suspend () -> List<Voice>,
    ): List<Voice> = nativeCall {
        val normalizedKey = apiKey.trim()
        if (normalizedKey.isEmpty()) throw NativeFailure(NativeFailureKind.Validation)
        saveOnlyIfVerified(
            engine = TtsEngine.GOOGLE_CLOUD.takeIf { selectEngine },
            candidate = GoogleSpeechConfig(normalizedKey),
            previous = configRepository.getGoogleSpeechConfig(),
            save = configRepository::saveGoogleSpeechConfig,
            clear = configRepository::clearGoogleSpeechConfig,
            isRefusal = { (it as? GoogleCloudRequestException)?.rejectedCredential == true },
            saveCatalog = voiceUseCase::saveGoogleCatalog,
            downloadVoices = downloadVoices,
        )
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun clearGoogleSpeechConfig() = nativeCall { configRepository.clearGoogleSpeechConfig() }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun getElevenLabsSpeechConfig(): ElevenLabsSpeechConfigStatus =
        nativeCall { configRepository.getElevenLabsSpeechConfigStatus() }

    /** Reads subscription usage independently of speech credential verification. */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun loadElevenLabsSubscriptionUsage(): ElevenLabsSubscriptionUsage? =
        nativeCall(NativeFailureKind.Network) { voiceUseCase.loadElevenLabsSubscriptionUsage() }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun designElevenLabsVoice(description: String): List<ElevenLabsVoicePreview> = elevenLabsCreationCall {
        voiceUseCase.designElevenLabsVoice(validatedVoiceDescription(description))
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun saveDesignedElevenLabsVoice(name: String, description: String, previewId: String) = elevenLabsCreationCall {
        if (name.isBlank() || previewId.isBlank()) throw NativeFailure(NativeFailureKind.Validation)
        voiceUseCase.saveDesignedElevenLabsVoice(name.trim(), validatedVoiceDescription(description), previewId)
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun cloneElevenLabsVoice(
        name: String,
        recordingBase64: String,
        fileExtension: String,
    ): ElevenLabsCloneResult = elevenLabsCreationCall {
        if (name.isBlank()) throw NativeFailure(NativeFailureKind.Validation)
        voiceUseCase.cloneElevenLabsVoice(name.trim(), recordingBase64, fileExtension)
    }

    private fun validatedVoiceDescription(description: String): String = description.trim().also {
        val limits = ElevenLabsVoiceCreationLimits
        if (it.length !in limits.minDescriptionLength..limits.maxDescriptionLength) {
            throw NativeFailure(NativeFailureKind.Validation)
        }
    }

    private suspend inline fun <T> elevenLabsCreationCall(block: () -> T): T = nativeCall(NativeFailureKind.Network) {
        try {
            block()
        } catch (error: ElevenLabsRequestException) {
            if (error.rejectedCredential || error.statusCode == 422) throw NativeFailure(NativeFailureKind.Validation)
            throw NativeFailure(NativeFailureKind.Network)
        }
    }

    /**
     * Securely stores a candidate key only if ElevenLabs accepts it for voice discovery.
     * A failed replacement restores the previous credential and engine selection.
     *
     * Fails with [NativeFailureKind.Validation] for a blank key, a key ElevenLabs
     * refuses, or a project without voices; [NativeFailureKind.Network] when
     * ElevenLabs cannot be reached or asks to retry; [NativeFailureKind.Persistence]
     * when the key or engine cannot be stored.
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun saveValidatedElevenLabsSpeechConfig(apiKey: String): List<Voice> =
        saveValidatedElevenLabsSpeechConfig(apiKey) { voiceUseCase.loadElevenLabsCatalog() }

    /**
     * Like [saveValidatedElevenLabsSpeechConfig] but leaves the engine selection alone, for
     * callers that switch engine together with a voice (Android setup and Settings).
     */
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun saveValidatedElevenLabsCredential(apiKey: String): List<Voice> =
        saveValidatedElevenLabsSpeechConfig(apiKey, selectEngine = false) { voiceUseCase.loadElevenLabsCatalog() }

    /** [downloadVoices] only asks ElevenLabs; saving the catalog is a separate, local step. */
    internal suspend fun saveValidatedElevenLabsSpeechConfig(
        apiKey: String,
        selectEngine: Boolean = true,
        downloadVoices: suspend () -> List<Voice>,
    ): List<Voice> = nativeCall {
        val normalizedKey = apiKey.trim()
        if (normalizedKey.isEmpty()) throw NativeFailure(NativeFailureKind.Validation)
        saveOnlyIfVerified(
            engine = TtsEngine.ELEVENLABS.takeIf { selectEngine },
            candidate = ElevenLabsSpeechConfig(normalizedKey),
            previous = configRepository.getElevenLabsSpeechConfig(),
            save = configRepository::saveElevenLabsSpeechConfig,
            clear = configRepository::clearElevenLabsSpeechConfig,
            isRefusal = { (it as? ElevenLabsRequestException)?.rejectedCredential == true },
            saveCatalog = voiceUseCase::saveElevenLabsCatalog,
            downloadVoices = downloadVoices,
        )
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun clearElevenLabsSpeechConfig() = nativeCall { configRepository.clearElevenLabsSpeechConfig() }

    /**
     * Stores [candidate], asks the provider for its voices with it, and keeps it only if that
     * works. Otherwise puts [previous] back. Selects [engine] unless it is null.
     */
    private suspend fun <Config : Any> saveOnlyIfVerified(
        engine: TtsEngine?,
        candidate: Config,
        previous: Config?,
        save: suspend (Config) -> Unit,
        clear: suspend () -> Unit,
        isRefusal: (Exception) -> Boolean,
        saveCatalog: suspend (List<Voice>) -> List<Voice>,
        downloadVoices: suspend () -> List<Voice>,
    ): List<Voice> {
        val previousSettings = settingsUseCase.get()
        try {
            save(candidate)
            val voices = verifiedVoices(isRefusal, downloadVoices)
            saveCatalog(voices)
            if (engine != null) settingsUseCase.update(previousSettings.copy(ttsEngine = engine))
            return voices
        } catch (failure: Exception) {
            try {
                withContext(NonCancellable) {
                    if (previous == null) clear() else save(previous)
                    if (engine != null) settingsUseCase.update(previousSettings)
                }
            } catch (_: Exception) {
                // Cancellation wins; otherwise the previous key may not be back, which is a storage failure.
                if (failure !is CancellationException) throw NativeFailure(NativeFailureKind.Persistence)
            }
            throw failure
        }
    }

    /** Only the provider's answer decides validity: a refused key or an empty catalog is not a usable key. */
    private suspend fun verifiedVoices(
        isRefusal: (Exception) -> Boolean,
        downloadVoices: suspend () -> List<Voice>,
    ): List<Voice> {
        val voices = try {
            downloadVoices()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            throw NativeFailure(if (isRefusal(failure)) NativeFailureKind.Validation else NativeFailureKind.Network)
        }
        if (voices.isEmpty()) throw NativeFailure(NativeFailureKind.Validation)
        return voices
    }

    fun isValidAzureSpeechEndpoint(endpoint: String): Boolean =
        AzureSpeechEndpoint.parse(endpoint) is AzureSpeechEndpointResult.Valid
}
