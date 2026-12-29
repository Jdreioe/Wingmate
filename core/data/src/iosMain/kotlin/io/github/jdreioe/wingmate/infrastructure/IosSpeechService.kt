package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.AudioRouteDecision
import io.github.jdreioe.wingmate.domain.ConfigRepository
import io.github.jdreioe.wingmate.domain.PronunciationDictionaryRepository
import io.github.jdreioe.wingmate.domain.SaidText
import io.github.jdreioe.wingmate.domain.SaidTextRepository
import io.github.jdreioe.wingmate.domain.SpeechService
import io.github.jdreioe.wingmate.domain.SpeechPlaybackState
import io.github.jdreioe.wingmate.domain.SpeechPlaybackStatus
import io.github.jdreioe.wingmate.domain.SpeechTextProcessor
import io.github.jdreioe.wingmate.domain.SpeechSegment
import io.github.jdreioe.wingmate.domain.SettingsRepository
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.VoiceProvider
import io.github.jdreioe.wingmate.domain.resolvedProvider
import io.github.jdreioe.wingmate.domain.VoiceRepository
import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.loggingClassName
import io.ktor.client.HttpClient
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioPlayerDelegateProtocol
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosSpeechService(
    private val httpClient: HttpClient,
    private val configRepository: ConfigRepository,
    private val pronunciationDictionaryRepository: PronunciationDictionaryRepository? = null,
    private val saidRepo: SaidTextRepository? = null,
    private val settingsRepository: SettingsRepository? = null,
    private val voiceRepository: VoiceRepository? = null,
    private val googleApiRequestHeaders: GoogleApiRequestHeaders = NoGoogleApiRequestHeaders,
) : SpeechService {

    private val sentenceAudioCache = SpeechAudioCache(maxBytes = 32L * 1024 * 1024)
    private val sentenceAudioCacheMutex = Mutex()
    private var currentPlayer: AVAudioPlayer? = null
    private var currentPlayerRequestId: Long = 0

    /** Plays speech that started before it was completely generated, instead of [currentPlayer]. */
    private var arrivingPlayer: IosArrivingSpeechPlayer? = null
    private var requestGeneration: Long = 0
    private var activeRequestJob: Job? = null
    private var state = SpeechPlaybackState()
    private val playerDelegate = object : NSObject(), AVAudioPlayerDelegateProtocol {
        override fun audioPlayerDidFinishPlaying(player: AVAudioPlayer, successfully: Boolean) {
            handlePlayerFinished(player, successfully)
        }
    }

    init {
        configureAudioSession()
    }

    private fun configureAudioSession() {
        // No-op in common metadata; the Swift app can configure the session at runtime.
    }

    private suspend fun beginRequest(): Long = withContext(Dispatchers.Main) {
        activeRequestJob?.cancel()
        activeRequestJob = null
        requestGeneration += 1
        arrivingPlayer?.stop()
        arrivingPlayer = null
        currentPlayer?.stop()
        currentPlayer = null
        currentPlayerRequestId = 0
        state = SpeechPlaybackState(requestGeneration, SpeechPlaybackStatus.PREPARING)
        requestGeneration
    }

    private suspend fun <T> executeRequest(requestId: Long, block: suspend () -> T): T = try {
        coroutineScope {
            val job = coroutineContext[Job]
            withContext(Dispatchers.Main) {
                if (requestGeneration != requestId) throw CancellationException("Speech request was replaced")
                activeRequestJob = job
            }
            block()
        }
    } catch (cancelled: CancellationException) {
        if (requestGeneration == requestId) {
            state = SpeechPlaybackState(requestId, SpeechPlaybackStatus.IDLE)
        }
        throw cancelled
    } catch (error: Throwable) {
        failRequest(requestId)
        throw error
    }

    private fun failRequest(requestId: Long) {
        if (requestGeneration == requestId) {
            state = SpeechPlaybackState(requestId, SpeechPlaybackStatus.FAILED, "Speech could not be played")
        }
    }

    override suspend fun speak(text: String, voice: Voice?, pitch: Double?, rate: Double?) {
        speakWithCachePolicy(text, voice, pitch, rate, cacheAudio = true)
    }

    override suspend fun speakWithCachePolicy(text: String, voice: Voice?, pitch: Double?, rate: Double?, cacheAudio: Boolean) {
        speakText(text, voice, pitch, rate, cacheAudio, recordInHistory = true)
    }

    override suspend fun speakWithoutHistory(
        text: String,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        engine: TtsEngine,
    ) = speakWithoutHistory(text, voice, pitch, rate, cacheAudio, engine, AudioRouteDecision.SystemDefault)

    override suspend fun speakWithoutHistory(
        text: String,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        engine: TtsEngine,
        audioRoute: AudioRouteDecision,
    ) {
        speakText(
            text = text,
            voice = voice,
            pitch = pitch,
            rate = rate,
            cacheAudio = cacheAudio,
            recordInHistory = false,
            requestedEngine = engine,
            audioRoute = audioRoute,
        )
    }

    private suspend fun speakText(
        text: String,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        recordInHistory: Boolean,
        requestedEngine: TtsEngine? = null,
        audioRoute: AudioRouteDecision = AudioRouteDecision.SystemDefault,
    ) {
        val normalizedText = SpeechTextProcessor.normalizeShorthandSsml(text)
        if (normalizedText.isBlank()) return
        val requestId = beginRequest()

        executeRequest(requestId) {
            val engine = requestedEngine
                ?: settingsRepository?.get()?.ttsEngine
                ?: TtsEngine.AZURE_USER_RESOURCE
            val effectiveVoice = (voice ?: defaultVoice()).forCloudProvider(engine).let { base ->
                base.copy(pitch = pitch ?: base.pitch, rate = rate ?: base.rate)
            }
            if (engine == TtsEngine.SYSTEM) error("System speech is handled by the iOS host")
            val cacheKey = speechCacheKey(normalizedText, engine, effectiveVoice, pitch, rate)
            val cached = if (cacheAudio) sentenceAudioCacheMutex.withLock { sentenceAudioCache[cacheKey] } else null
            val arriving = ArrivingSpeech(requestId, audioRoute)
            val audioBytes = cached ?: synthesize(normalizedText, effectiveVoice, engine, arriving)
                ?: error("The selected cloud speech engine is not configured")
            if (cacheAudio && cached == null) sentenceAudioCacheMutex.withLock { sentenceAudioCache[cacheKey] = audioBytes }
            if (!arriving.isPlayed) playAudio(requestId, audioBytes, audioRoute)
            if (recordInHistory) trySaveHistory(normalizedText, effectiveVoice, pitch, rate, null)
        }
    }

    override suspend fun speakSegments(segments: List<SpeechSegment>, voice: Voice?, pitch: Double?, rate: Double?) {
        speakSegmentsWithCachePolicy(segments, voice, pitch, rate, cacheAudio = true)
    }

    override suspend fun speakSegmentsWithCachePolicy(segments: List<SpeechSegment>, voice: Voice?, pitch: Double?, rate: Double?, cacheAudio: Boolean) {
        speakSegmentList(segments, voice, pitch, rate, cacheAudio, recordInHistory = true)
    }

    override suspend fun speakSegmentsWithoutHistory(
        segments: List<SpeechSegment>,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        engine: TtsEngine,
    ) = speakSegmentsWithoutHistory(segments, voice, pitch, rate, cacheAudio, engine, AudioRouteDecision.SystemDefault)

    override suspend fun speakSegmentsWithoutHistory(
        segments: List<SpeechSegment>,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        engine: TtsEngine,
        audioRoute: AudioRouteDecision,
    ) {
        speakSegmentList(
            segments = segments,
            voice = voice,
            pitch = pitch,
            rate = rate,
            cacheAudio = cacheAudio,
            recordInHistory = false,
            requestedEngine = engine,
            audioRoute = audioRoute,
        )
    }

    private suspend fun speakSegmentList(
        segments: List<SpeechSegment>,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        recordInHistory: Boolean,
        requestedEngine: TtsEngine? = null,
        audioRoute: AudioRouteDecision = AudioRouteDecision.SystemDefault,
    ) {
        if (segments.isEmpty()) return
        val requestId = beginRequest()
        executeRequest(requestId) {
            val combinedText = segments.joinToString(separator = "") { it.text }
            val engine = requestedEngine
                ?: settingsRepository?.get()?.ttsEngine
                ?: TtsEngine.AZURE_USER_RESOURCE
            val effectiveVoice = (voice ?: defaultVoice()).forCloudProvider(engine).let { base ->
                base.copy(pitch = pitch ?: base.pitch, rate = rate ?: base.rate)
            }
            if (engine == TtsEngine.SYSTEM) error("System speech is handled by the iOS host")
            val cacheKey = speechCacheKey(segments.joinToString(), engine, effectiveVoice, pitch, rate)
            val cached = if (cacheAudio) sentenceAudioCacheMutex.withLock { sentenceAudioCache[cacheKey] } else null
            val arriving = ArrivingSpeech(requestId, audioRoute)
            val audioBytes = cached ?: synthesizeSegments(segments, effectiveVoice, engine, arriving)
                ?: error("The selected cloud speech engine is not configured")
            if (cacheAudio && cached == null) sentenceAudioCacheMutex.withLock { sentenceAudioCache[cacheKey] = audioBytes }
            if (!arriving.isPlayed) playAudio(requestId, audioBytes, audioRoute)
            if (recordInHistory) trySaveHistory(combinedText, effectiveVoice, pitch, rate, null)
        }
    }

    override suspend fun cacheSpeech(text: String, voice: Voice?, pitch: Double?, rate: Double?): Boolean {
        val normalizedText = SpeechTextProcessor.normalizeShorthandSsml(text).trim()
        if (normalizedText.isEmpty()) return true
        if (settingsRepository?.get()?.ttsEngine == TtsEngine.SYSTEM) return false
        val engine = settingsRepository?.get()?.ttsEngine ?: TtsEngine.AZURE_USER_RESOURCE
        val effectiveVoice = (voice ?: defaultVoice()).forCloudProvider(engine).let { base ->
            base.copy(pitch = pitch ?: base.pitch, rate = rate ?: base.rate)
        }
        val cacheKey = speechCacheKey(normalizedText, engine, effectiveVoice, pitch, rate)
        if (sentenceAudioCacheMutex.withLock { cacheKey in sentenceAudioCache }) return true

        val bytes = runCatching { synthesize(normalizedText, effectiveVoice, engine) }.getOrNull()
        if (bytes == null) {
            return false
        }
        sentenceAudioCacheMutex.withLock { sentenceAudioCache[cacheKey] = bytes }
        return true
    }

    override suspend fun speakRecordedAudio(audioFilePath: String, textForHistory: String?, voice: Voice?): Boolean =
        speakRecordedAudio(audioFilePath, textForHistory, voice, AudioRouteDecision.SystemDefault)

    override suspend fun speakRecordedAudio(
        audioFilePath: String,
        textForHistory: String?,
        voice: Voice?,
        audioRoute: AudioRouteDecision,
    ): Boolean {
        if (!NSFileManager.defaultManager.fileExistsAtPath(audioFilePath)) return false
        val requestId = beginRequest()
        return runCatching {
            playFile(requestId, audioFilePath, audioRoute)
            val spokenText = textForHistory?.trim().orEmpty()
            if (spokenText.isNotEmpty()) {
                val selectedVoice = voice ?: defaultVoice()
                trySaveHistory(spokenText, selectedVoice, selectedVoice.pitch, selectedVoice.rate, audioFilePath)
            }
            true
        }.onFailure { error ->
            if (error is CancellationException) throw error
            failRequest(requestId)
            OperationalLogger.warn("speech_recording.play", "failed")
        }.getOrDefault(false)
    }

    override suspend fun pause() = withContext(Dispatchers.Main) {
        val arriving = arrivingPlayer
        if (arriving != null) {
            arriving.pause()
            state = SpeechPlaybackState(requestGeneration, SpeechPlaybackStatus.PAUSED)
        } else {
            currentPlayer?.takeIf { it.playing }?.let {
                it.pause()
                state = SpeechPlaybackState(currentPlayerRequestId, SpeechPlaybackStatus.PAUSED)
            }
        }
        Unit
    }

    override suspend fun stop() = withContext(Dispatchers.Main) {
        requestGeneration += 1
        activeRequestJob?.cancel()
        activeRequestJob = null
        arrivingPlayer?.stop()
        arrivingPlayer = null
        currentPlayer?.stop()
        currentPlayer = null
        currentPlayerRequestId = 0
        state = SpeechPlaybackState(requestGeneration, SpeechPlaybackStatus.IDLE)
    }

    override suspend fun resume() = withContext(Dispatchers.Main) {
        if (state.status != SpeechPlaybackStatus.PAUSED) return@withContext
        arrivingPlayer?.let {
            it.resume()
            state = SpeechPlaybackState(requestGeneration, SpeechPlaybackStatus.PLAYING)
            return@withContext
        }
        val player = currentPlayer ?: return@withContext
        if (!player.play()) {
            failRequest(currentPlayerRequestId)
            error("Audio playback could not be resumed")
        }
        state = SpeechPlaybackState(currentPlayerRequestId, SpeechPlaybackStatus.PLAYING)
        Unit
    }

    override fun isPlaying(): Boolean =
        (arrivingPlayer != null || currentPlayer?.playing == true) && state.status == SpeechPlaybackStatus.PLAYING

    override fun isPaused(): Boolean =
        (arrivingPlayer != null || currentPlayer != null) && state.status == SpeechPlaybackStatus.PAUSED

    override fun playbackState(): SpeechPlaybackState = state

    private suspend fun speechCacheKey(content: String, engine: TtsEngine, voice: Voice, pitch: Double?, rate: Double?): String =
        SpeechCacheIdentity.speech(content, engine, voice, pitch, rate, pronunciationDictionaryRepository?.getAll().orEmpty())

    // Synthesizes with exactly [engine]; the session may have chosen it before settings changed.
    private suspend fun synthesize(
        message: String,
        voice: Voice,
        engine: TtsEngine,
        arriving: ArrivingSpeech? = null,
    ): ByteArray? = withContext(Dispatchers.Default) {
        // Cache keys use the Message's own text; only the request drops audio tags.
        val text = if (engine == TtsEngine.ELEVENLABS) message else SpeechTextProcessor.stripAudioTags(message)
        when (engine) {
            TtsEngine.ELEVENLABS -> {
                val config = configRepository.getElevenLabsSpeechConfig() ?: return@withContext null
                arriving?.play { onAudio -> ElevenLabsTtsClient.stream(httpClient, text, voice, config, onAudio = onAudio) }
                    ?: ElevenLabsTtsClient.synthesize(httpClient, text, voice, config)
            }
            TtsEngine.GOOGLE_CLOUD -> {
                val config = configRepository.getGoogleSpeechConfig() ?: return@withContext null
                arriving?.play { onAudio ->
                    GoogleTtsClient.stream(
                        httpClient, listOf(SpeechSegment(text)), voice, config,
                        applicationHeaders = googleApiRequestHeaders,
                        onAudio = onAudio,
                    )
                } ?: GoogleTtsClient.synthesize(httpClient, text, voice, config, applicationHeaders = googleApiRequestHeaders)
            }
            TtsEngine.AZURE_USER_RESOURCE, TtsEngine.AZURE_MANAGED -> {
                val config = configRepository.getSpeechConfig() ?: return@withContext null
                val dict = pronunciationDictionaryRepository?.getAll().orEmpty()
                val ssml = AzureTtsClient.generateSsml(text, voice.forAzureProvider(), dict)
                arriving?.play { onAudio -> AzureTtsClient.stream(httpClient, ssml, config, onAudio) }
                    ?: AzureTtsClient.synthesize(httpClient, ssml, config)
            }
            TtsEngine.SYSTEM -> null
        }
    }

    private suspend fun synthesizeSegments(
        messageSegments: List<SpeechSegment>,
        voice: Voice,
        engine: TtsEngine,
        arriving: ArrivingSpeech,
    ): ByteArray? = withContext(Dispatchers.Default) {
        val segments = SpeechTextProcessor.segmentsFor(engine, messageSegments)
        when (engine) {
            TtsEngine.ELEVENLABS -> {
                val config = configRepository.getElevenLabsSpeechConfig() ?: return@withContext null
                val text = ElevenLabsTtsClient.requestText(segments)
                arriving.play { onAudio -> ElevenLabsTtsClient.stream(httpClient, text, voice, config, onAudio = onAudio) }
            }
            TtsEngine.GOOGLE_CLOUD -> {
                val config = configRepository.getGoogleSpeechConfig() ?: return@withContext null
                arriving.play { onAudio ->
                    GoogleTtsClient.stream(
                        httpClient, segments, voice, config,
                        applicationHeaders = googleApiRequestHeaders,
                        onAudio = onAudio,
                    )
                }
            }
            TtsEngine.AZURE_USER_RESOURCE, TtsEngine.AZURE_MANAGED -> {
                val config = configRepository.getSpeechConfig() ?: return@withContext null
                val dict = pronunciationDictionaryRepository?.getAll().orEmpty()
                val ssml = AzureTtsClient.generateSsml(segments, voice.forAzureProvider(), dict)
                arriving.play { onAudio -> AzureTtsClient.stream(httpClient, ssml, config, onAudio) }
            }
            TtsEngine.SYSTEM -> null
        }
    }

    /** Speech of one request, played while the provider still generates it. */
    private inner class ArrivingSpeech(private val requestId: Long, private val audioRoute: AudioRouteDecision) {
        /** False when the clip did not play while it arrived, so all of it still has to. */
        var isPlayed = false
            private set

        suspend fun play(receive: suspend (onAudio: suspend (ByteArray) -> Unit) -> ByteArray): ByteArray {
            var brokenAfterSeconds: Double? = null
            var clip: ByteArray? = null
            val player = withContext(Dispatchers.Main) {
                check(requestGeneration == requestId) { "Speech request was replaced" }
                IosArrivingSpeechPlayer(
                    volume = audioRoute.playerVolume,
                    onStarted = {
                        if (state.status != SpeechPlaybackStatus.PAUSED) {
                            state = SpeechPlaybackState(requestId, SpeechPlaybackStatus.PLAYING)
                        }
                    },
                    onEnded = { finish() },
                    onInterrupted = { finish() },
                    onBroken = { heardSeconds ->
                        val finished = clip
                        if (finished == null) brokenAfterSeconds = heardSeconds else continueWith(finished, heardSeconds)
                    },
                ).also { arrivingPlayer = it }
            }
            try {
                val audio = receive { audio -> withContext(Dispatchers.Main) { player.append(audio) } }
                withContext(Dispatchers.Main) {
                    check(requestGeneration == requestId) { "Speech request was replaced" }
                    player.complete()
                    clip = audio
                    brokenAfterSeconds?.let { continueWith(audio, it) }
                    isPlayed = true
                }
                return audio
            } catch (failure: Throwable) {
                // Silent at once; the session then speaks all of it on the backup voice.
                withContext(NonCancellable + Dispatchers.Main) {
                    player.stop()
                    if (arrivingPlayer === player) arrivingPlayer = null
                }
                throw failure
            }
        }

        private fun finish() {
            if (requestGeneration != requestId) return
            arrivingPlayer = null
            state = SpeechPlaybackState(requestId, SpeechPlaybackStatus.IDLE)
        }

        /** Hands the rest of the finished clip to AVAudioPlayer, which follows output changes itself. */
        private fun continueWith(clip: ByteArray, heardSeconds: Double) {
            if (requestGeneration != requestId) return
            val wasPaused = state.status == SpeechPlaybackStatus.PAUSED
            arrivingPlayer = null
            runCatching {
                val player = audioPlayer(clip).apply { currentTime = heardSeconds }
                startPlayer(requestId, player, audioRoute)
                if (wasPaused) {
                    player.pause()
                    state = SpeechPlaybackState(requestId, SpeechPlaybackStatus.PAUSED)
                }
            }.onFailure { failRequest(requestId) }
        }
    }

    private suspend fun playFile(
        requestId: Long,
        path: String,
        audioRoute: AudioRouteDecision = AudioRouteDecision.SystemDefault,
    ) = withContext(Dispatchers.Main) {
        check(requestGeneration == requestId) { "Speech request was replaced" }
        val url = NSURL.fileURLWithPath(IosFileStorage.localPath(path))
        val audioPlayer = AVAudioPlayer(contentsOfURL = url, error = null)
        startPlayer(requestId, audioPlayer, audioRoute)
    }

    private fun Voice.forAzureProvider(): Voice =
        if (resolvedProvider() == VoiceProvider.GOOGLE || name == "system-default") {
            copy(name = "en-US-JennyNeural")
        } else {
            this
        }

    private fun Voice.forCloudProvider(engine: TtsEngine): Voice {
        val language = selectedLanguage.takeIf(String::isNotBlank)
            ?: primaryLanguage?.takeIf(String::isNotBlank)
            ?: "en-US"
        return when (engine) {
            TtsEngine.ELEVENLABS -> this.also { require(it.resolvedProvider() == VoiceProvider.ELEVENLABS) }
            TtsEngine.GOOGLE_CLOUD -> if (resolvedProvider() == VoiceProvider.GOOGLE) this else {
                Voice(primaryLanguage = language, selectedLanguage = language)
            }
            TtsEngine.AZURE_USER_RESOURCE,
            TtsEngine.AZURE_MANAGED,
            -> if (isAzureCloudVoice()) this else {
                Voice(name = "en-US-JennyNeural", primaryLanguage = language, selectedLanguage = language)
            }
            TtsEngine.SYSTEM -> this
        }
    }

    private fun Voice.isAzureCloudVoice(): Boolean =
        provider == VoiceProvider.AZURE ||
            (provider == null && resolvedProvider() == VoiceProvider.AZURE && name?.contains("Neural") == true)

    private suspend fun playAudio(
        requestId: Long,
        audioBytes: ByteArray,
        audioRoute: AudioRouteDecision = AudioRouteDecision.SystemDefault,
    ) = withContext(Dispatchers.Main) {
        require(audioBytes.isNotEmpty()) { "Speech synthesis returned no audio" }
        check(requestGeneration == requestId) { "Speech request was replaced" }
        startPlayer(requestId, audioPlayer(audioBytes), audioRoute)
    }

    private fun audioPlayer(audioBytes: ByteArray): AVAudioPlayer {
        val data = audioBytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = audioBytes.size.toULong())
        }
        return AVAudioPlayer(data = data, error = null)
    }

    private val AudioRouteDecision.playerVolume: Float get() = if (duckAudio) PREVIEW_DUCKED_VOLUME else 1.0f

    private fun startPlayer(
        requestId: Long,
        audioPlayer: AVAudioPlayer,
        audioRoute: AudioRouteDecision = AudioRouteDecision.SystemDefault,
    ) {
        audioPlayer.delegate = playerDelegate
        audioPlayer.volume = audioRoute.playerVolume
        check(audioPlayer.prepareToPlay()) { "Audio playback could not be prepared" }
        currentPlayer = audioPlayer
        currentPlayerRequestId = requestId
        if (!audioPlayer.play()) {
            currentPlayer = null
            currentPlayerRequestId = 0
            error("Audio playback could not be started")
        }
        state = SpeechPlaybackState(requestId, SpeechPlaybackStatus.PLAYING)
    }

    companion object {
        private const val PREVIEW_DUCKED_VOLUME: Float = 0.55f
    }

    private fun handlePlayerFinished(player: AVAudioPlayer, successfully: Boolean) {
        if (currentPlayer !== player) return
        val requestId = currentPlayerRequestId
        currentPlayer = null
        currentPlayerRequestId = 0
        state = if (successfully) {
            SpeechPlaybackState(requestId, SpeechPlaybackStatus.IDLE)
        } else {
            SpeechPlaybackState(requestId, SpeechPlaybackStatus.FAILED, "Speech playback failed")
        }
    }

    private suspend fun defaultVoice(): Voice =
        runCatching { voiceRepository?.getSelected() }.getOrNull()
            ?: Voice(
                id = null,
                name = "en-US-JennyNeural",
                displayName = "Default Voice",
                primaryLanguage = "en-US",
                selectedLanguage = "en-US"
            )

    private suspend fun trySaveHistory(text: String, voice: Voice?, pitch: Double?, rate: Double?, filePath: String?) {
        val repo = saidRepo ?: return
        runCatching {
            val now = Clock.System.now().toEpochMilliseconds()
            val visibleInHistory = settingsRepository?.get()?.historyVisible ?: true
            repo.add(
                SaidText(
                    date = now,
                    saidText = text,
                    voiceName = voice?.name ?: voice?.displayName,
                    pitch = pitch ?: voice?.pitch,
                    speed = rate ?: voice?.rate,
                    audioFilePath = filePath,
                    createdAt = now,
                    primaryLanguage = voice?.selectedLanguage ?: voice?.primaryLanguage,
                    visibleInHistory = visibleInHistory
                )
            )
        }
    }
}
