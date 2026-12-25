package io.github.jdreioe.wingmate.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet

interface BoardRepository {
    suspend fun getBoard(id: String): ObfBoard?
    suspend fun saveBoard(board: ObfBoard)

    /**
     * Persists many boards as a single batch. Repositories with bulk write
     * costs (e.g. full-store serialization) should override this to avoid
     * re-writing the whole store once per board on imports.
     */
    suspend fun saveBoards(boards: List<ObfBoard>) {
        boards.forEach { saveBoard(it) }
    }

    suspend fun listBoards(): List<ObfBoard>
    suspend fun deleteBoard(id: String)

    /**
     * Returns the stored boards among [ids], in the order requested. Repositories that store pages
     * individually should override this so opening one Screen never reads every other Screen.
     */
    suspend fun getBoards(ids: Collection<String>): List<ObfBoard> {
        if (ids.isEmpty()) return emptyList()
        val boardsById = listBoards().associateBy { it.id }
        return ids.mapNotNull { boardsById[it] }
    }

    /**
     * Returns trimmed non-empty display names for the requested [ids]. Repositories that store
     * pages individually should override this to read an index instead of deserializing every board.
     */
    suspend fun getBoardNames(ids: Collection<String>): Map<String, String> {
        if (ids.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (id in ids) {
            val name = getBoard(id)?.name?.trim()
            if (!name.isNullOrEmpty()) {
                result[id] = name
            }
        }
        return result
    }
}

interface BoardSetRepository {
    suspend fun getBoardSet(id: String): ObfBoardSet?
    suspend fun saveBoardSet(boardSet: ObfBoardSet)
    suspend fun listBoardSets(): List<ObfBoardSet>
    suspend fun deleteBoardSet(id: String)
}

interface PhraseRepository {
    suspend fun getAll(): List<Phrase>
    suspend fun add(phrase: Phrase): Phrase
    suspend fun update(phrase: Phrase): Phrase
    suspend fun delete(id: String)
    suspend fun move(fromIndex: Int, toIndex: Int)

    /** Deletes all [ids] in one repository mutation where supported. */
    suspend fun deleteAll(ids: List<String>) {
        ids.forEach { delete(it) }
    }

    /** Restores missing [entries] (phrase paired with original repository index) in one mutation where supported. */
    suspend fun restoreAtIndices(entries: List<Pair<Phrase, Int>>) {
        if (entries.isEmpty()) return
        val existingIds = getAll().mapTo(mutableSetOf()) { it.id }
        val inserted = mutableListOf<Pair<String, Int>>()
        entries.forEach { (phrase, targetIndex) ->
            if (phrase.id.isNotBlank() && existingIds.add(phrase.id)) {
                add(phrase)
                inserted += phrase.id to targetIndex
            }
        }
        inserted.sortedBy { it.second }.forEach { (id, targetIndex) ->
            val all = getAll()
            val currentIndex = all.indexOfFirst { it.id == id }
            val clampedTarget = targetIndex.coerceIn(0, all.lastIndex.coerceAtLeast(0))
            if (currentIndex >= 0 && currentIndex != clampedTarget) {
                move(currentIndex, clampedTarget)
            }
        }
    }
}

interface SettingsRepository {
    suspend fun get(): Settings
    suspend fun update(settings: Settings): Settings
}

interface VoiceRepository {
    suspend fun getVoices(): List<Voice>
    suspend fun saveVoices(list: List<Voice>)
    suspend fun saveSelected(voice: Voice)
    suspend fun getSelected(): Voice?
}

interface SaidTextRepository {
    suspend fun add(item: SaidText): SaidText
    suspend fun list(): List<SaidText>
    suspend fun deleteAll()
    suspend fun addAll(items: List<SaidText>)
}

interface ConfigRepository {
    /** Internal credential-bearing API. Never expose its result to a UI or platform API. */
    suspend fun getSpeechConfig(): SpeechServiceConfig?
    suspend fun saveSpeechConfig(config: SpeechServiceConfig)
    suspend fun clearSpeechConfig()
    suspend fun getSpeechConfigStatus(): SpeechServiceConfigStatus {
        val config = getSpeechConfig()
        return SpeechServiceConfigStatus(
            endpoint = config?.endpoint.orEmpty(),
            credentialConfigured = !config?.subscriptionKey.isNullOrBlank()
        )
    }

    /** Internal credential-bearing API. Never expose its result to a UI or platform API. */
    suspend fun getGoogleSpeechConfig(): GoogleSpeechConfig?
    suspend fun saveGoogleSpeechConfig(config: GoogleSpeechConfig)
    suspend fun clearGoogleSpeechConfig()
    suspend fun getGoogleSpeechConfigStatus(): GoogleSpeechConfigStatus =
        GoogleSpeechConfigStatus(
            credentialConfigured = !getGoogleSpeechConfig()?.apiKey.isNullOrBlank(),
        )

    /** Internal credential-bearing API. Never expose its result to a UI or platform API. */
    suspend fun getElevenLabsSpeechConfig(): ElevenLabsSpeechConfig?
    suspend fun saveElevenLabsSpeechConfig(config: ElevenLabsSpeechConfig)
    suspend fun clearElevenLabsSpeechConfig()
    suspend fun getElevenLabsSpeechConfigStatus(): ElevenLabsSpeechConfigStatus =
        ElevenLabsSpeechConfigStatus(
            credentialConfigured = !getElevenLabsSpeechConfig()?.apiKey.isNullOrBlank(),
        )
}

enum class SpeechPlaybackStatus {
    IDLE,
    PREPARING,
    PLAYING,
    PAUSED,
    FAILED,
}

data class SpeechPlaybackState(
    val requestId: Long = 0,
    val status: SpeechPlaybackStatus = SpeechPlaybackStatus.IDLE,
    val error: String? = null,
)

interface SpeechService {
    suspend fun speak(text: String, voice: Voice? = null, pitch: Double? = null, rate: Double? = null)
    suspend fun speakWithCachePolicy(
        text: String,
        voice: Voice? = null,
        pitch: Double? = null,
        rate: Double? = null,
        cacheAudio: Boolean = true
    ) = speak(text, voice, pitch, rate)
    suspend fun speakSegments(segments: List<SpeechSegment>, voice: Voice? = null, pitch: Double? = null, rate: Double? = null)
    suspend fun speakSegmentsWithCachePolicy(
        segments: List<SpeechSegment>,
        voice: Voice? = null,
        pitch: Double? = null,
        rate: Double? = null,
        cacheAudio: Boolean = true
    ) = speakSegments(segments, voice, pitch, rate)
    /**
     * Playback used by the Communication session, which owns engine choice, fallback to
     * [TtsEngine.SYSTEM], and History. Speak with exactly [engine]: a cloud engine that is
     * unconfigured, offline, or fails must throw rather than fall back on its own.
     */
    suspend fun speakWithoutHistory(
        text: String,
        voice: Voice? = null,
        pitch: Double? = null,
        rate: Double? = null,
        cacheAudio: Boolean = true,
        engine: TtsEngine,
    ) = speakWithCachePolicy(text, voice, pitch, rate, cacheAudio)
    /** Audio-route-aware overload of [speakWithoutHistory] used by the Communication session (#406). */
    suspend fun speakWithoutHistory(
        text: String,
        voice: Voice? = null,
        pitch: Double? = null,
        rate: Double? = null,
        cacheAudio: Boolean = true,
        engine: TtsEngine,
        audioRoute: AudioRouteDecision,
    ) = speakWithoutHistory(text, voice, pitch, rate, cacheAudio, engine)
    /** Segmented counterpart to [speakWithoutHistory]. */
    suspend fun speakSegmentsWithoutHistory(
        segments: List<SpeechSegment>,
        voice: Voice? = null,
        pitch: Double? = null,
        rate: Double? = null,
        cacheAudio: Boolean = true,
        engine: TtsEngine,
    ) = speakSegmentsWithCachePolicy(segments, voice, pitch, rate, cacheAudio)
    /** Audio-route-aware overload of [speakSegmentsWithoutHistory] (#406). */
    suspend fun speakSegmentsWithoutHistory(
        segments: List<SpeechSegment>,
        voice: Voice? = null,
        pitch: Double? = null,
        rate: Double? = null,
        cacheAudio: Boolean = true,
        engine: TtsEngine,
        audioRoute: AudioRouteDecision,
    ) = speakSegmentsWithoutHistory(segments, voice, pitch, rate, cacheAudio, engine)
    /** Synthesize speech into the reusable cache without playing it or adding History. */
    suspend fun cacheSpeech(
        text: String,
        voice: Voice? = null,
        pitch: Double? = null,
        rate: Double? = null
    ): Boolean = false
    suspend fun speakRecordedAudio(audioFilePath: String, textForHistory: String? = null, voice: Voice? = null): Boolean = false
    /** Audio-route-aware overload of [speakRecordedAudio] (#406). */
    suspend fun speakRecordedAudio(
        audioFilePath: String,
        textForHistory: String? = null,
        voice: Voice? = null,
        audioRoute: AudioRouteDecision,
    ): Boolean = speakRecordedAudio(audioFilePath, textForHistory, voice)
    suspend fun pause()
    suspend fun stop()
    suspend fun resume()
    fun isPlaying(): Boolean
    fun isPaused(): Boolean
    fun playbackState(): SpeechPlaybackState = when {
        isPaused() -> SpeechPlaybackState(status = SpeechPlaybackStatus.PAUSED)
        isPlaying() -> SpeechPlaybackState(status = SpeechPlaybackStatus.PLAYING)
        else -> SpeechPlaybackState()
    }
    suspend fun guessPronunciation(text: String, language: String = "en"): String? = null
}

/** Application hook used when a voice change requires board audio to be regenerated. */
interface BoardSpeechCache {
    suspend fun cacheAll()
}

/**
 * Prediction result containing word and letter suggestions.
 */
data class PredictionResult(
    val words: List<String> = emptyList(),
    val letters: List<Char> = emptyList()
)

/** Local predictions that update when the language or learned vocabulary changes. */
interface TextPredictionService {
    /** Observing starts model loading; callers never need to train or check readiness. */
    fun predictions(context: String, maxWords: Int = 5, maxLetters: Int = 5):
        Flow<PredictionResult>

    /** One-shot clients can retry a loading model (null) but keep a genuine empty result. */
    suspend fun predictionSnapshot(context: String, maxWords: Int, maxLetters: Int): PredictionResult? =
        predictions(context, maxWords, maxLetters).first()

    /** Reload after persisted communication history changes. Does not block speech. */
    fun refresh()
}
