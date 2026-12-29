package io.github.jdreioe.wingmate.infrastructure

import android.content.Context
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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Android implementation of system TTS voice provider.
 *
 * Persists discovered voices on disk for 48 hours so cold launches open System voices immediately
 * without waiting on TTS service bindings, and queries engines in parallel with bounded timeouts
 * whenever the cache is missing or expired.
 */
class AndroidSystemVoiceProvider : SystemVoiceProvider {

    private val cacheLock = Any()
    private val json = Json { ignoreUnknownKeys = true }
    private var cachedVoices: List<Voice>? = null
    private var cachedAtEpochMillis: Long = 0L
    private var inFlight: CompletableDeferred<List<Voice>>? = null
    private val warmUpScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun getContext(): Context {
        val koin = org.koin.core.context.GlobalContext.getOrNull()
        return koin?.get<Context>() ?: throw IllegalStateException("Context not available")
    }

    override fun warmUp() {
        val needsWarmUp = synchronized(cacheLock) {
            val cached = cachedVoices
            val isFresh = cached != null && isCacheFresh(cachedAtEpochMillis)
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
            cachedAtEpochMillis = 0L
        }
        runCatching {
            getContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_VOICES_JSON)
                .remove(KEY_CACHED_AT_EPOCH_MS)
                .apply()
        }
    }

    /**
     * Get available system TTS voices, serving a fresh in-memory or disk-cached catalog immediately
     * (48-hour TTL) unless [forceRefresh] is set, and coalescing concurrent discovery calls.
     */
    override suspend fun getSystemVoices(forceRefresh: Boolean): List<Voice> {
        val existing: Pair<List<Voice>?, CompletableDeferred<List<Voice>>?> = synchronized(cacheLock) {
            val cached = cachedVoices
            if (!forceRefresh && cached != null && isCacheFresh(cachedAtEpochMillis)) {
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
            val fromDisk = if (forceRefresh) null else readFreshDiskCache()
            val resolved = if (fromDisk != null) {
                synchronized(cacheLock) {
                    cachedVoices = fromDisk.first
                    cachedAtEpochMillis = fromDisk.second
                    if (inFlight === deferred) inFlight = null
                }
                fromDisk.first
            } else {
                val discovered = discoverSystemVoices()
                val now = System.currentTimeMillis()
                val shouldCache = discovered.isNotEmpty() &&
                    !(discovered.size == 1 && discovered.first().name == "system-default")
                if (shouldCache) {
                    writeDiskCache(discovered, now)
                }
                synchronized(cacheLock) {
                    if (shouldCache) {
                        cachedVoices = discovered
                        cachedAtEpochMillis = now
                    }
                    if (inFlight === deferred) inFlight = null
                }
                discovered
            }
            deferred?.complete(resolved)
            resolved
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
            gender = inferGender(name, features),
            availableOffline = !isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features.orEmpty(),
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

    private fun isCacheFresh(cachedAtEpochMs: Long): Boolean {
        if (cachedAtEpochMs <= 0L) return false
        val age = System.currentTimeMillis() - cachedAtEpochMs
        return age in 0 until DEFAULT_CACHE_TTL_MS
    }

    private suspend fun readFreshDiskCache(): Pair<List<Voice>, Long>? = withContext(Dispatchers.IO) {
        runCatching {
            val prefs = getContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val cachedAt = prefs.getLong(KEY_CACHED_AT_EPOCH_MS, 0L)
            if (!isCacheFresh(cachedAt)) return@runCatching null
            val encoded = prefs.getString(KEY_VOICES_JSON, null) ?: return@runCatching null
            val voices = json.decodeFromString(ListSerializer(Voice.serializer()), encoded)
            if (voices.isEmpty()) null else voices to cachedAt
        }.getOrNull()
    }

    private suspend fun writeDiskCache(voices: List<Voice>, cachedAtEpochMs: Long) = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = json.encodeToString(ListSerializer(Voice.serializer()), voices)
            getContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_VOICES_JSON, encoded)
                .putLong(KEY_CACHED_AT_EPOCH_MS, cachedAtEpochMs)
                .apply()
        }
    }

    private companion object {
        // v2 records which voices work offline.
        const val PREFS_NAME = "wingmate_system_voices_v2"
        const val KEY_VOICES_JSON = "voices_json"
        const val KEY_CACHED_AT_EPOCH_MS = "cached_at_epoch_ms"
        const val DEFAULT_CACHE_TTL_MS = 48L * 60L * 60L * 1000L
        const val DEFAULT_ENGINE_TIMEOUT_MS = 4_000L
        const val SECONDARY_ENGINE_TIMEOUT_MS = 3_000L
    }
}
