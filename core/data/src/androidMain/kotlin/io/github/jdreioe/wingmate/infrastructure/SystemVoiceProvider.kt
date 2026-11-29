package io.github.jdreioe.wingmate.infrastructure

import android.content.Context
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice as AndroidVoice
import io.github.jdreioe.wingmate.domain.Voice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Android implementation of system TTS voice provider.
 *
 * Reuses the bootstrap engine for the default TTS provider, queries secondary engines in parallel
 * with bounded timeouts off the main thread, and caches discovered voices with in-flight request
 * coalescing so opening Voice settings or Welcome does not re-bind every TTS service.
 */
class AndroidSystemVoiceProvider(
    private val nowMillis: () -> Long = { SystemClock.elapsedRealtime() },
    private val cacheTtlMillis: Long = DEFAULT_CACHE_TTL_MS,
) : SystemVoiceProvider {

    private val cacheLock = Any()
    private var cachedVoices: List<Voice>? = null
    private var cachedAtMillis: Long = 0L
    private var inFlight: CompletableDeferred<List<Voice>>? = null
    private val warmUpScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun getContext(): Context {
        val koin = org.koin.core.context.GlobalContext.getOrNull()
        return koin?.get<Context>() ?: throw IllegalStateException("Context not available")
    }

    override fun warmUp() {
        val needsWarmUp = synchronized(cacheLock) {
            val cached = cachedVoices
            val isFresh = cached != null && (nowMillis() - cachedAtMillis) < cacheTtlMillis
            !isFresh && inFlight == null
        }
        if (!needsWarmUp) return
        warmUpScope.launch {
            runCatching { getSystemVoices() }
        }
    }

    override fun invalidateCache() {
        synchronized(cacheLock) {
            cachedVoices = null
            cachedAtMillis = 0L
        }
    }

    /**
     * Get available system TTS voices, serving a fresh cached catalog immediately when available
     * and coalescing concurrent discovery calls.
     */
    override suspend fun getSystemVoices(): List<Voice> {
        val existing: Pair<List<Voice>?, CompletableDeferred<List<Voice>>?> = synchronized(cacheLock) {
            val cached = cachedVoices
            if (cached != null && (nowMillis() - cachedAtMillis) < cacheTtlMillis) {
                cached to null
            } else {
                val running = inFlight
                if (running != null) {
                    null to running
                } else {
                    val created = CompletableDeferred<List<Voice>>()
                    inFlight = created
                    null to null
                }
            }
        }
        existing.first?.let { return it }
        existing.second?.let { return it.await() }

        val deferred = synchronized(cacheLock) { inFlight }
        return try {
            val discovered = discoverSystemVoices()
            synchronized(cacheLock) {
                if (discovered.isNotEmpty() && !(discovered.size == 1 && discovered.first().name == "system-default")) {
                    cachedVoices = discovered
                    cachedAtMillis = nowMillis()
                }
                if (inFlight === deferred) inFlight = null
            }
            deferred?.complete(discovered)
            discovered
        } catch (cancelled: CancellationException) {
            synchronized(cacheLock) {
                if (inFlight === deferred) inFlight = null
            }
            deferred?.cancel(cancelled)
            throw cancelled
        } catch (error: Throwable) {
            synchronized(cacheLock) {
                if (inFlight === deferred) inFlight = null
            }
            deferred?.completeExceptionally(error)
            throw error
        }
    }

    private suspend fun discoverSystemVoices(): List<Voice> = withContext(Dispatchers.IO) {
        val context = getContext()
        val bootstrapTts = createInitializedTts(context, timeoutMillis = DEFAULT_ENGINE_TIMEOUT_MS)
            ?: return@withContext listOf(getDefaultSystemVoice())

        try {
            val engineInfos = runCatching { bootstrapTts.engines }.getOrDefault(emptyList())
            val defaultEnginePackage = runCatching { bootstrapTts.defaultEngine }.getOrNull()
            val orderedEngineInfos = engineInfos.sortedWith(
                compareByDescending<TextToSpeech.EngineInfo> { it.name == defaultEnginePackage }
                    .thenBy { it.label.orEmpty() }
            )

            val defaultEngineInfo = orderedEngineInfos.firstOrNull { it.name == defaultEnginePackage }
            val secondaryEngines = orderedEngineInfos.filterNot { it.name == defaultEnginePackage }

            val discoveredVoices = coroutineScope {
                val defaultVoicesDeferred = async(Dispatchers.IO) {
                    if (defaultEngineInfo != null) {
                        extractVoices(bootstrapTts, defaultEngineInfo)
                    } else {
                        emptyList()
                    }
                }
                val secondaryDeferreds = secondaryEngines.map { engineInfo ->
                    async(Dispatchers.IO) {
                        val engineTts = createInitializedTts(
                            context = context,
                            enginePackage = engineInfo.name,
                            timeoutMillis = SECONDARY_ENGINE_TIMEOUT_MS,
                        ) ?: return@async emptyList()
                        try {
                            extractVoices(engineTts, engineInfo)
                        } finally {
                            runCatching { engineTts.shutdown() }
                        }
                    }
                }
                buildList {
                    addAll(defaultVoicesDeferred.await())
                    secondaryDeferreds.awaitAll().forEach { addAll(it) }
                }
            }

            discoveredVoices
                .distinctBy { it.name }
                .ifEmpty { listOf(getDefaultSystemVoice()) }
        } finally {
            runCatching { bootstrapTts.shutdown() }
        }
    }

    private fun extractVoices(
        engineTts: TextToSpeech,
        engineInfo: TextToSpeech.EngineInfo,
    ): List<Voice> {
        val engineVoices = runCatching { engineTts.voices }.getOrDefault(emptySet())
        if (engineVoices.isNotEmpty()) {
            return engineVoices
                .sortedBy { it.name.lowercase(Locale.US) }
                .map { androidVoice -> androidVoice.toWingmateVoice(engineInfo) }
        }
        // Some engines expose only a default voice; include it so the engine remains selectable.
        val defaultVoice = runCatching { engineTts.defaultVoice }.getOrNull()
        return if (defaultVoice != null) listOf(defaultVoice.toWingmateVoice(engineInfo)) else emptyList()
    }

    private suspend fun createInitializedTts(
        context: Context,
        enginePackage: String? = null,
        timeoutMillis: Long = DEFAULT_ENGINE_TIMEOUT_MS,
    ): TextToSpeech? = withTimeoutOrNull(timeoutMillis) {
        suspendCancellableCoroutine { continuation ->
            var tempTts: TextToSpeech? = null

            val listener = TextToSpeech.OnInitListener { status ->
                if (!continuation.isActive) {
                    runCatching { tempTts?.shutdown() }
                    return@OnInitListener
                }

                if (status == TextToSpeech.SUCCESS) {
                    continuation.resume(tempTts)
                } else {
                    runCatching { tempTts?.shutdown() }
                    continuation.resume(null)
                }
            }

            tempTts = try {
                if (enginePackage.isNullOrBlank()) {
                    TextToSpeech(context, listener)
                } else {
                    TextToSpeech(context, listener, enginePackage)
                }
            } catch (_: Throwable) {
                if (continuation.isActive) continuation.resume(null)
                return@suspendCancellableCoroutine
            }

            continuation.invokeOnCancellation {
                runCatching { tempTts.shutdown() }
            }
        }
    }

    private fun AndroidVoice.toWingmateVoice(engineInfo: TextToSpeech.EngineInfo): Voice {
        val languageTag = locale?.toLanguageTag().orEmpty()
        val engineLabel = engineInfo.label?.takeIf { it.isNotBlank() } ?: engineInfo.name
        return Voice(
            name = AndroidTtsVoiceId.encode(engineInfo.name, name),
            displayName = "$engineLabel - $name",
            primaryLanguage = languageTag.ifBlank { Locale.getDefault().toLanguageTag() },
            supportedLanguages = listOf(languageTag.ifBlank { Locale.getDefault().toLanguageTag() }),
            gender = inferGender(name, features)
        )
    }

    private fun inferGender(voiceName: String, featureSet: Set<String>?): String {
        val lowerName = voiceName.lowercase(Locale.US)
        val lowerFeatures = featureSet.orEmpty().joinToString(" ").lowercase(Locale.US)
        return when {
            "female" in lowerName || "female" in lowerFeatures -> "Female"
            "male" in lowerName || "male" in lowerFeatures -> "Male"
            else -> "Unknown"
        }
    }

    /**
     * Get default system voice based on current locale
     */
    override fun getDefaultSystemVoice(): Voice {
        val locale = Locale.getDefault()
        return Voice(
            name = "system-default",
            displayName = "System Default (${locale.displayLanguage})",
            primaryLanguage = locale.toLanguageTag(),
            supportedLanguages = listOf(locale.toLanguageTag()),
            gender = "Unknown"
        )
    }

    private companion object {
        const val DEFAULT_CACHE_TTL_MS = 5L * 60L * 1000L
        const val DEFAULT_ENGINE_TIMEOUT_MS = 4_000L
        const val SECONDARY_ENGINE_TIMEOUT_MS = 3_000L
    }
}
