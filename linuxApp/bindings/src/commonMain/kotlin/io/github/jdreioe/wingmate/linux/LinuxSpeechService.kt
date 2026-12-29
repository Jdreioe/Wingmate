package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.domain.AudioRouteDecision
import io.github.jdreioe.wingmate.domain.ConfigRepository
import io.github.jdreioe.wingmate.domain.Message
import io.github.jdreioe.wingmate.domain.PronunciationDictionaryRepository
import io.github.jdreioe.wingmate.domain.SaidText
import io.github.jdreioe.wingmate.domain.SaidTextRepository
import io.github.jdreioe.wingmate.domain.SettingsRepository
import io.github.jdreioe.wingmate.domain.SpeechPlaybackState
import io.github.jdreioe.wingmate.domain.SpeechPlaybackStatus
import io.github.jdreioe.wingmate.domain.SpeechSegment
import io.github.jdreioe.wingmate.domain.SpeechService
import io.github.jdreioe.wingmate.domain.SpeechTextProcessor
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.VoiceProvider
import io.github.jdreioe.wingmate.domain.VoiceRepository
import io.github.jdreioe.wingmate.domain.resolvedProvider
import io.github.jdreioe.wingmate.infrastructure.AzureTtsClient
import io.github.jdreioe.wingmate.infrastructure.ElevenLabsTtsClient
import io.github.jdreioe.wingmate.infrastructure.GoogleTtsClient
import io.github.jdreioe.wingmate.infrastructure.speechFileExtension
import io.ktor.client.HttpClient
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/** What the player did with arriving audio. The codes are part of the C API. */
enum class AudioStreamReply(val code: Int) {
    Playing(1),

    /** This host only plays finished files. */
    NeedsFile(0),

    /** The speech was stopped or replaced, so the rest need not be downloaded. */
    NotWanted(-1),
    ;

    companion object {
        fun of(code: Int): AudioStreamReply = entries.firstOrNull { it.code == code } ?: NeedsFile
    }
}

/**
 * Native C++ audio/TTS hooks wired into the Linux Kotlin/Native runtime.
 */
interface LinuxSpeechHost {
    fun speakSystem(text: String, voiceName: String, language: String, rate: Double, pitch: Double): Boolean
    fun playAudioFile(path: String): Boolean

    /**
     * Plays MP3 or WAV that is still arriving: the first call starts a stream and later calls continue it.
     * Empty [audio] only asks whether the speech is still wanted.
     */
    fun streamAudio(audio: ByteArray): AudioStreamReply = AudioStreamReply.NeedsFile

    /** Ends the stream: a [complete] one plays to its end, otherwise it goes silent at once. */
    fun endAudioStream(complete: Boolean) = Unit
    fun enqueuePause(durationMs: Long) = Unit
    fun pauseAudio()
    fun resumeAudio()
    fun stopAudio()
    fun isAudioPlaying(): Boolean
    fun isAudioPaused(): Boolean
}

internal object NoopLinuxSpeechHost : LinuxSpeechHost {
    override fun speakSystem(text: String, voiceName: String, language: String, rate: Double, pitch: Double): Boolean = true
    override fun playAudioFile(path: String): Boolean = true
    override fun pauseAudio() = Unit
    override fun resumeAudio() = Unit
    override fun stopAudio() = Unit
    override fun isAudioPlaying(): Boolean = false
    override fun isAudioPaused(): Boolean = false
}

/**
 * Whether a speech request writes a History entry. [Record.visibleInHistory] is captured from
 * `Settings.historyVisible` when the speech is requested, so a settings change during synthesis
 * or playback cannot retroactively expose or hide the entry (matches `QueuedCommunicationSession`).
 */
internal sealed interface SpeechHistory {
    data object Skip : SpeechHistory
    data class Record(val visibleInHistory: Boolean) : SpeechHistory
}

internal class LinuxSpeechService(
    private val host: LinuxSpeechHost,
    private val httpClient: HttpClient,
    private val configRepository: ConfigRepository,
    private val settingsRepository: SettingsRepository,
    private val voiceRepository: VoiceRepository,
    private val pronunciationRepository: PronunciationDictionaryRepository,
    private val saidTextRepository: SaidTextRepository,
    speechCacheDir: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    speechCacheLimit: () -> SpeechCacheLimit = { SpeechCacheLimit.Mb100 },
    private val systemVoicesProvider: () -> List<Voice> = { emptyList() },
) : SpeechService {

    @Volatile private var requestId: Long = 0L
    @Volatile private var playing: Boolean = false
    @Volatile private var paused: Boolean = false
    suspend fun prepareExport(message: Message, selected: Voice?): List<ExportPart> {
        val settings = settingsRepository.get()
        val engine = settings.ttsEngine
        val voices = if (engine == TtsEngine.SYSTEM) systemVoicesProvider() else voiceRepository.getVoices()
        val dictionary = pronunciationRepository.getAll()
        val parts = mutableListOf<ExportPart>()
        message.visitSpeech(
            available = { fileSystem.metadataOrNull(it.toPath())?.isRegularFile == true },
            recording = { parts += ExportPart.Recording(it) },
            speech = { chunks ->
                for (segment in speechSegmentsFor(engine, chunks)) {
                    if (segment.text.isNotBlank()) {
                        val tag = segment.languageTag?.takeUnless { it.equals(settings.primaryLanguage, true) }
                        val match = tag?.let { matchVoiceForLanguage(it, engine, voices) }
                        val voice = match ?: selected ?: Voice(selectedLanguage = settings.primaryLanguage)
                        val language = match?.let { tag } ?: voice.selectedLanguage.ifBlank { settings.primaryLanguage }
                        val text = when (engine) {
                            TtsEngine.AZURE_MANAGED, TtsEngine.AZURE_USER_RESOURCE -> segment.text
                            else -> applyPlainPronunciations(segment.text, dictionary)
                        }
                        parts += ExportPart.Speech(engine, text, voice.copy(
                            selectedLanguage = language,
                            rate = voice.rate ?: settings.speechRate.toDouble(),
                            pitch = voice.pitch ?: 1.0,
                        ))
                    }
                    if (segment.pauseDurationMs > 0) parts += ExportPart.Pause(segment.pauseDurationMs.coerceAtMost(5000))
                }
            },
        )
        return parts
    }

    /** Render bytes directly. Export never enters the playback queue, cache or History. */
    suspend fun synthesizeExport(part: ExportPart.Speech): ByteArray {
        val (engine, text, voice) = part
        return when (engine) {
            TtsEngine.AZURE_USER_RESOURCE -> {
                val ssml = AzureTtsClient.generateSsml(text, voice, pronunciationRepository.getAll())
                AzureTtsClient.synthesize(httpClient, ssml, requireNotNull(configRepository.getSpeechConfig()))
            }
            TtsEngine.GOOGLE_CLOUD -> GoogleTtsClient.synthesize(
                httpClient, text, voice, requireNotNull(configRepository.getGoogleSpeechConfig()), voice.pitch, voice.rate,
            )
            TtsEngine.ELEVENLABS -> ElevenLabsTtsClient.synthesize(
                httpClient, text, voice, requireNotNull(configRepository.getElevenLabsSpeechConfig()), voice.rate,
            )
            else -> error("Unsupported cloud speech engine")
        }
    }


    val cache = LinuxSpeechCache(
        dir = speechCacheDir,
        fileSystem = fileSystem,
        limit = speechCacheLimit,
        isPlaybackActive = { playing || host.isAudioPlaying() || host.isAudioPaused() },
    )

    override suspend fun speak(text: String, voice: Voice?, pitch: Double?, rate: Double?) {
        speakWithCachePolicy(text, voice, pitch, rate, cacheAudio = true)
    }

    override suspend fun speakWithCachePolicy(
        text: String,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
    ) {
        val settings = settingsRepository.get()
        speakSegmentsInternal(
            listOf(SpeechSegment(text)),
            voice,
            pitch,
            rate,
            cacheAudio,
            settings.ttsEngine,
            SpeechHistory.Record(settings.historyVisible),
        )
    }

    override suspend fun speakSegments(
        segments: List<SpeechSegment>,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
    ) {
        speakSegmentsWithCachePolicy(segments, voice, pitch, rate, cacheAudio = true)
    }

    override suspend fun speakSegmentsWithCachePolicy(
        segments: List<SpeechSegment>,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
    ) {
        val settings = settingsRepository.get()
        speakSegmentsInternal(segments, voice, pitch, rate, cacheAudio, settings.ttsEngine, SpeechHistory.Record(settings.historyVisible))
    }

    override suspend fun speakWithoutHistory(
        text: String,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        engine: TtsEngine,
    ) {
        speakSegmentsInternal(
            listOf(SpeechSegment(text)),
            voice,
            pitch,
            rate,
            cacheAudio,
            engine,
            SpeechHistory.Skip,
        )
    }

    override suspend fun speakWithoutHistory(
        text: String,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        engine: TtsEngine,
        audioRoute: AudioRouteDecision,
    ) {
        speakSegmentsInternal(
            listOf(SpeechSegment(text)),
            voice,
            pitch,
            rate,
            cacheAudio,
            engine,
            SpeechHistory.Skip,
        )
    }

    override suspend fun speakSegmentsWithoutHistory(
        segments: List<SpeechSegment>,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        engine: TtsEngine,
    ) {
        speakSegmentsInternal(segments, voice, pitch, rate, cacheAudio, engine, SpeechHistory.Skip)
    }

    override suspend fun speakSegmentsWithoutHistory(
        segments: List<SpeechSegment>,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        engine: TtsEngine,
        audioRoute: AudioRouteDecision,
    ) {
        speakSegmentsInternal(segments, voice, pitch, rate, cacheAudio, engine, SpeechHistory.Skip)
    }

    /** Speaks [segments] on [engine], recording History per the request-time [history] decision. */
    suspend fun speakSegments(
        segments: List<SpeechSegment>,
        voice: Voice?,
        cacheAudio: Boolean,
        engine: TtsEngine,
        history: SpeechHistory,
    ) {
        speakSegmentsInternal(segments, voice, null, null, cacheAudio, engine, history)
    }

    private suspend fun speakSegmentsInternal(
        segments: List<SpeechSegment>,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        engine: TtsEngine,
        history: SpeechHistory,
    ) {
        // History keeps the composed markup so a Message can be reused with any voice.
        val combinedText = segments.joinToString(" ") { it.text.trim() }.trim()
        val activeSegments = speechSegmentsFor(engine, segments)
        if (activeSegments.none { it.text.isNotBlank() }) return

        val settings = settingsRepository.get()
        val hasLanguageOverride = activeSegments.any { seg ->
            val tag = seg.languageTag?.trim().orEmpty()
            tag.isNotEmpty() && !tag.equals(settings.primaryLanguage, ignoreCase = true)
        }
        val hasPauses = activeSegments.any { it.pauseDurationMs > 0 }
        if (!hasLanguageOverride && !hasPauses) {
            val joined = activeSegments.joinToString(" ") { it.text.trim() }.trim()
            speakInternal(joined, voice, pitch, rate, cacheAudio, engine, history, historyText = combinedText)
            return
        }

        val availableVoices = if (engine == TtsEngine.SYSTEM) systemVoicesProvider() else voiceRepository.getVoices()

        for (seg in activeSegments) {
            val segLang = seg.languageTag?.trim()?.ifBlank { null }
            // Match exact locale, then base language. Keep the active voice AND its
            // language on a miss so providers never receive an unsupported locale.
            // A cloud voice already set to this language keeps its identity, so preloaded Button audio is reused.
            val keepsVoice = engine != TtsEngine.SYSTEM && voice?.selectedLanguage.equals(segLang, ignoreCase = true)
            val matched = segLang?.takeUnless { it.equals(settings.primaryLanguage, ignoreCase = true) || keepsVoice }
                ?.let { matchVoiceForLanguage(it, engine, availableVoices) }
            speakInternal(
                rawText = seg.text,
                voice = matched ?: voice,
                pitch = pitch,
                rate = rate,
                cacheAudio = cacheAudio,
                engine = engine,
                history = SpeechHistory.Skip,
                languageOverride = matched?.let { segLang },
            )
            if (seg.pauseDurationMs > 0) {
                host.enqueuePause(seg.pauseDurationMs.coerceAtMost(5_000L))
            }
        }

        if (combinedText.isNotEmpty()) {
            val now = Clock.System.now().toEpochMilliseconds()
            val primaryVoice = voice ?: voiceRepository.getSelected()
            record(
                history,
                SaidText(
                    saidText = combinedText,
                    date = now,
                    createdAt = now,
                    voiceName = primaryVoice?.name ?: settings.voice,
                    primaryLanguage = settings.primaryLanguage,
                ),
            )
        }
    }

    private fun matchVoiceForLanguage(langTag: String, engine: TtsEngine, voices: List<Voice>): Voice? {
        val targetNorm = langTag.replace('_', '-').lowercase()
        val targetBase = targetNorm.substringBefore('-')
        val providerFilter: VoiceProvider? = when (engine) {
            TtsEngine.SYSTEM -> null
            TtsEngine.AZURE_USER_RESOURCE, TtsEngine.AZURE_MANAGED -> VoiceProvider.AZURE
            TtsEngine.GOOGLE_CLOUD -> VoiceProvider.GOOGLE
            TtsEngine.ELEVENLABS -> VoiceProvider.ELEVENLABS
        }
        val candidates = if (providerFilter != null) {
            voices.filter { it.resolvedProvider() == providerFilter }
        } else {
            voices
        }
        return candidates.firstOrNull { v ->
            val vLang = v.selectedLanguage.ifBlank { v.primaryLanguage.orEmpty() }.replace('_', '-').lowercase()
            vLang == targetNorm || (v.supportedLanguages?.any { it.replace('_', '-').lowercase() == targetNorm } == true)
        } ?: candidates.firstOrNull { v ->
            val vLang = v.selectedLanguage.ifBlank { v.primaryLanguage.orEmpty() }.replace('_', '-').lowercase()
            vLang.substringBefore('-') == targetBase ||
                (v.supportedLanguages?.any { it.replace('_', '-').lowercase().substringBefore('-') == targetBase } == true)
        }
    }

    override suspend fun speakRecordedAudio(
        audioFilePath: String,
        textForHistory: String?,
        voice: Voice?,
    ): Boolean = playRecording(
        audioFilePath,
        textForHistory,
        voice,
        SpeechHistory.Record(settingsRepository.get().historyVisible),
    )

    /** Plays a recorded Phrase, recording [textForHistory] per the request-time [history] decision. */
    suspend fun playRecording(
        audioFilePath: String,
        textForHistory: String?,
        voice: Voice?,
        history: SpeechHistory,
    ): Boolean {
        cache.beginRequest()
        cache.protect(audioFilePath.toPath())
        requestId += 1
        playing = true
        paused = false
        val ok = host.playAudioFile(audioFilePath)
        playing = host.isAudioPlaying()
        if (ok && !textForHistory.isNullOrBlank()) recordMessage(textForHistory, voice, history, audioFilePath)
        return ok
    }

    suspend fun recordMessage(text: String, voice: Voice?, history: SpeechHistory, path: String? = null) {
        if (history == SpeechHistory.Skip) return
        val settings = settingsRepository.get()
        val now = Clock.System.now().toEpochMilliseconds()
        record(
            history,
            SaidText(
                saidText = text,
                date = now,
                createdAt = now,
                voiceName = voice?.name ?: settings.voice,
                primaryLanguage = settings.primaryLanguage,
                audioFilePath = path,
            ),
        )
    }

    private suspend fun record(history: SpeechHistory, entry: SaidText) {
        if (history is SpeechHistory.Record) {
            saidTextRepository.add(entry.copy(visibleInHistory = history.visibleInHistory))
        }
    }

    private suspend fun speakInternal(
        rawText: String,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        engine: TtsEngine,
        history: SpeechHistory,
        languageOverride: String? = null,
        historyText: String = rawText,
    ) {
        val normalized = SpeechTextProcessor.normalizeShorthandSsml(rawText).trim()
        if (normalized.isEmpty()) return

        val settings = settingsRepository.get()
        val effectiveVoice = voice ?: voiceRepository.getSelected() ?: Voice(
            name = settings.voice,
            primaryLanguage = settings.primaryLanguage,
            selectedLanguage = settings.primaryLanguage,
        )
        val effectiveRate = rate ?: effectiveVoice.rate ?: settings.speechRate.toDouble()
        val effectivePitch = pitch ?: effectiveVoice.pitch ?: 1.0
        val language = languageOverride?.ifBlank { null }
            ?: effectiveVoice.selectedLanguage.ifBlank {
                effectiveVoice.primaryLanguage?.ifBlank { null } ?: settings.primaryLanguage
            }
        val dictionary = pronunciationRepository.getAll()

        cache.beginRequest()
        requestId += 1
        playing = true
        paused = false

        val keep = cacheAudio && cache.keepsNewSpeech()
        var cachedPath: String? = null
        try {
            when (engine) {
                TtsEngine.SYSTEM -> {
                    val plain = applyPlainPronunciations(SpeechTextProcessor.stripAudioTags(normalized), dictionary)
                    val ok = host.speakSystem(
                        text = plain,
                        voiceName = effectiveVoice.name.orEmpty(),
                        language = language,
                        rate = effectiveRate,
                        pitch = effectivePitch,
                    )
                    if (!ok) error("System speech synthesis failed")
                }

                else -> {
                    val stream = PlayingStream()
                    val file = try {
                        cloudAudio(
                            engine, effectiveVoice, language, effectiveRate, effectivePitch, normalized, dictionary, keep, stream,
                        )
                    } catch (_: SpeechNotWanted) {
                        null
                    }
                    cachedPath = if (keep) file?.toString() else null
                    if (file != null && !stream.playing && !host.playAudioFile(file.toString())) error("Audio playback failed")
                }
            }

            val now = Clock.System.now().toEpochMilliseconds()
            record(
                history,
                SaidText(
                    saidText = historyText,
                    date = now,
                    createdAt = now,
                    voiceName = effectiveVoice.name ?: settings.voice,
                    primaryLanguage = language,
                    audioFilePath = cachedPath,
                ),
            )
        } finally {
            playing = host.isAudioPlaying()
            paused = host.isAudioPaused()
        }
    }

    override suspend fun cacheSpeech(text: String, voice: Voice?, pitch: Double?, rate: Double?): Boolean {
        currentCoroutineContext().ensureActive()
        val settings = settingsRepository.get()
        // Playback reuses nothing while the cache is off, so preloading would only charge the provider twice.
        if (settings.ttsEngine == TtsEngine.SYSTEM || !cache.keepsNewSpeech()) return false
        val selected = requireNotNull(voice)
        require(!selected.name.isNullOrBlank())
        val normalized = SpeechTextProcessor.normalizeShorthandSsml(text).trim()
        if (normalized.isEmpty()) return false
        cloudAudio(
            settings.ttsEngine, selected, selected.selectedLanguage.ifBlank { settings.primaryLanguage },
            rate ?: settings.speechRate.toDouble(), pitch ?: 1.0, normalized, pronunciationRepository.getAll(),
            cacheAudio = true,
        )
        return true
    }

    /** The same synthesis inputs and files serve background preparation and foreground speech. */
    private suspend fun cloudAudio(
        engine: TtsEngine,
        effectiveVoice: Voice,
        language: String,
        effectiveRate: Double,
        effectivePitch: Double,
        normalized: String,
        dictionary: List<io.github.jdreioe.wingmate.domain.PronunciationEntry>,
        cacheAudio: Boolean,
        playWhileArriving: PlayingStream? = null,
    ): Path = when (engine) {
        TtsEngine.SYSTEM -> error("System speech cannot be cached")
        TtsEngine.AZURE_USER_RESOURCE,
        TtsEngine.AZURE_MANAGED,
        -> {
            val config = configRepository.getSpeechConfig()
                ?: error("Azure Speech is not configured")
            val azureVoice = if (effectiveVoice.resolvedProvider() == VoiceProvider.AZURE && !effectiveVoice.name.isNullOrBlank()) {
                effectiveVoice
            } else {
                voiceRepository.getVoices().firstOrNull { it.resolvedProvider() == VoiceProvider.AZURE }
                    ?: error("Select an Azure voice first")
            }
            val clean = SpeechTextProcessor.stripAudioTags(normalized)
            val ssml = AzureTtsClient.generateSsml(
                text = clean,
                voice = azureVoice.copy(pitch = effectivePitch, rate = effectiveRate),
                dictionary = dictionary,
            )
            generatedAudio(cacheAudio, "azure", "${azureVoice.name.orEmpty()}|$language|$effectiveRate|$effectivePitch|$ssml") {
                playWhileArriving?.playAll { onAudio -> AzureTtsClient.stream(httpClient, ssml, config, onAudio) }
                    ?: AzureTtsClient.synthesize(httpClient, ssml, config)
            }
        }

        TtsEngine.GOOGLE_CLOUD -> {
            val config = configRepository.getGoogleSpeechConfig()
                ?: error("Google Cloud TTS is not configured")
            val googleVoice = if (effectiveVoice.resolvedProvider() == VoiceProvider.GOOGLE && !effectiveVoice.name.isNullOrBlank()) {
                effectiveVoice
            } else {
                voiceRepository.getVoices().firstOrNull { it.resolvedProvider() == VoiceProvider.GOOGLE }
                    ?: error("Select a Google Cloud voice first")
            }
            val clean = applyPlainPronunciations(SpeechTextProcessor.stripAudioTags(normalized), dictionary)
            generatedAudio(cacheAudio, "google", "${googleVoice.name.orEmpty()}|$language|$effectiveRate|$effectivePitch|$clean") {
                playWhileArriving?.playAll { onAudio ->
                    GoogleTtsClient.stream(
                        httpClient, listOf(SpeechSegment(clean)), googleVoice, config, effectivePitch, effectiveRate,
                        onAudio = onAudio,
                    )
                } ?: GoogleTtsClient.synthesize(httpClient, clean, googleVoice, config, effectivePitch, effectiveRate)
            }
        }

        TtsEngine.ELEVENLABS -> {
            val config = configRepository.getElevenLabsSpeechConfig()
                ?: error("ElevenLabs is not configured")
            val elVoice = if (effectiveVoice.resolvedProvider() == VoiceProvider.ELEVENLABS && !effectiveVoice.name.isNullOrBlank()) {
                effectiveVoice
            } else {
                voiceRepository.getVoices().firstOrNull { it.resolvedProvider() == VoiceProvider.ELEVENLABS }
                    ?: error("Select an ElevenLabs voice first")
            }
            val spoken = applyPlainPronunciations(normalized, dictionary)
            generatedAudio(cacheAudio, "elevenlabs", "${elVoice.name.orEmpty()}|$language|$effectiveRate|$effectivePitch|$spoken") {
                if (playWhileArriving == null) {
                    ElevenLabsTtsClient.synthesize(httpClient, spoken, elVoice, config, effectiveRate)
                } else {
                    playWhileArriving.playAll { onAudio ->
                        ElevenLabsTtsClient.stream(httpClient, spoken, elVoice, config, effectiveRate, onAudio = onAudio)
                    }
                }
            }
        }
    }

    /** Ends a download whose speech was stopped or replaced. That is not a failure, so no backup voice speaks. */
    private class SpeechNotWanted : Exception()

    /** Speech played while the provider still generates it. */
    private inner class PlayingStream {
        private var reply: AudioStreamReply? = null

        /** False when the host only plays finished files, or the audio was already cached. */
        val playing get() = reply == AudioStreamReply.Playing

        suspend fun playAll(receive: suspend (onAudio: suspend (ByteArray) -> Unit) -> ByteArray): ByteArray {
            var complete = false
            try {
                return coroutineScope {
                    // The provider may be silent for seconds, and a stopped download holds up later speech.
                    val stopWatch = launch {
                        while (true) {
                            delay(100)
                            if (host.streamAudio(ByteArray(0)) == AudioStreamReply.NotWanted) throw SpeechNotWanted()
                        }
                    }
                    receive { audio ->
                        if (reply != AudioStreamReply.NeedsFile) reply = host.streamAudio(audio)
                        if (reply == AudioStreamReply.NotWanted) throw SpeechNotWanted()
                    }.also { stopWatch.cancel() }
                }.also { complete = true }
            } finally {
                // A clip that broke off goes silent; the session then speaks all of it on the backup voice.
                if (playing) host.endAudioStream(complete)
            }
        }
    }

    private fun applyPlainPronunciations(text: String, dictionary: List<io.github.jdreioe.wingmate.domain.PronunciationEntry>): String {
        var result = text
        dictionary.forEach { entry ->
            if (entry.word.isNotBlank() && entry.phoneme.isNotBlank() && entry.alphabet.equals("alias", ignoreCase = true)) {
                val regex = Regex("\\b${Regex.escape(entry.word)}\\b", RegexOption.IGNORE_CASE)
                result = regex.replace(result, entry.phoneme)
            }
        }
        return result
    }

    /** Reuses or stores kept audio for [identity], or writes a one-off file when speech is not kept. */
    private suspend fun generatedAudio(keep: Boolean, provider: String, identity: String, synthesize: suspend () -> ByteArray): Path {
        if (keep) {
            // A clip that was played while it arrived may be WAV.
            for (extension in listOf("mp3", "wav")) {
                cache.claimExisting(cache.pathFor(provider, identity, extension))?.let { return it }
            }
            val bytes = synthesize()
            val path = cache.pathFor(provider, identity, speechFileExtension(bytes))
            currentCoroutineContext().ensureActive()
            cache.store(path, bytes)
            return path
        }
        val request = requestId
        val bytes = synthesize()
        val path = cache.ephemeralPathFor(provider, speechFileExtension(bytes), request)
        currentCoroutineContext().ensureActive()
        cache.store(path, bytes)
        return path
    }

    override suspend fun pause() {
        paused = true
        host.pauseAudio()
    }

    override suspend fun resume() {
        paused = false
        host.resumeAudio()
    }

    fun resetLocalState() {
        playing = false
        paused = false
    }

    override suspend fun stop() {
        // C++ AudioSpeechEngine handles audio cancellation synchronously via monotonic request IDs;
        // do not call host.stopAudio() asynchronously from the session reducer, which would race with a new Speak.
        playing = false
        paused = false
    }

    override fun isPlaying(): Boolean = playing || host.isAudioPlaying()

    override fun isPaused(): Boolean = paused || host.isAudioPaused()

    override fun playbackState(): SpeechPlaybackState = when {
        isPaused() -> SpeechPlaybackState(requestId, SpeechPlaybackStatus.PAUSED)
        isPlaying() -> SpeechPlaybackState(requestId, SpeechPlaybackStatus.PLAYING)
        else -> SpeechPlaybackState(requestId, SpeechPlaybackStatus.IDLE)
    }
}
