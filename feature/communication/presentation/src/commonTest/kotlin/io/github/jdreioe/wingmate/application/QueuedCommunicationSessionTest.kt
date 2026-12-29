package io.github.jdreioe.wingmate.application

import io.github.jdreioe.wingmate.domain.AudioOutputCapabilities
import io.github.jdreioe.wingmate.domain.AudioOutputRoute
import io.github.jdreioe.wingmate.domain.AudioRouteDecision
import io.github.jdreioe.wingmate.domain.CommunicationAction
import io.github.jdreioe.wingmate.domain.CommunicationFailureKind
import io.github.jdreioe.wingmate.domain.CommunicationPersistenceStatus
import io.github.jdreioe.wingmate.domain.CommunicationPlaybackStatus
import io.github.jdreioe.wingmate.domain.CommunicationSessionDataSource
import io.github.jdreioe.wingmate.domain.CommunicationSessionSnapshot
import io.github.jdreioe.wingmate.domain.CommunicationStorageError
import io.github.jdreioe.wingmate.domain.CommunicationStorageResult
import io.github.jdreioe.wingmate.domain.Message
import io.github.jdreioe.wingmate.domain.MessagePart
import io.github.jdreioe.wingmate.domain.MessageStatsEvent
import io.github.jdreioe.wingmate.domain.MessageStatsOutcome
import io.github.jdreioe.wingmate.domain.MessageStatsRepository
import io.github.jdreioe.wingmate.domain.MessageStatsWriting
import io.github.jdreioe.wingmate.domain.NoopSpeechAudioRouter
import io.github.jdreioe.wingmate.domain.SaidText
import io.github.jdreioe.wingmate.domain.SaidTextRepository
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.SpeechAudioRouter
import io.github.jdreioe.wingmate.domain.SpeechSegment
import io.github.jdreioe.wingmate.domain.SpeechService
import io.github.jdreioe.wingmate.domain.PredictionResult
import io.github.jdreioe.wingmate.domain.TextPredictionService
import io.github.jdreioe.wingmate.domain.TextSpan
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class QueuedCommunicationSessionTest {
    @Test
    fun `stats records spoken and deleted messages only while turned on`() = runTest {
        val stats = FakeMessageStatsRepository()
        var settings = Settings()
        val session = session(messageStats = stats, statsSettings = { settings })
        runCurrent()
        fun type(text: String) = session.accept(CommunicationAction.ReplaceMessage(Message(listOf(MessagePart(text)))))

        type("not recorded")
        session.accept(CommunicationAction.Clear)
        runCurrent()
        assertTrue(stats.events.isEmpty())

        settings = settings.copy(messageStatsEnabled = true)
        type("hello")
        session.accept(CommunicationAction.SpeakActive(null))
        session.accept(CommunicationAction.Clear)
        settings = settings.copy(messageStatsIncludeText = false)
        type("private")
        session.accept(CommunicationAction.Clear)
        runCurrent()
        assertEquals(
            listOf(MessageStatsOutcome.Spoken, MessageStatsOutcome.Deleted),
            stats.events.map { it.outcome },
        )
        assertNull(stats.events.last().text)

        type("stopped halfway")
        settings = settings.copy(messageStatsEnabled = false)
        session.accept(CommunicationAction.Clear)
        settings = settings.copy(messageStatsEnabled = true)
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()
        assertEquals(2, stats.events.size)
    }

    @Test
    fun `stats tell keyboard text and predictions apart from other text`() = runTest {
        val stats = FakeMessageStatsRepository()
        val session = session(messageStats = stats, statsSettings = { Settings(messageStatsEnabled = true) })
        runCurrent()
        session.accept(CommunicationAction.AppendPart(MessagePart("Hello"), spellingMode = true))
        session.accept(CommunicationAction.ReplaceRange(TextSpan(5, 5), " there"))
        session.accept(CommunicationAction.AppendPart(MessagePart(" friend"), spellingMode = true, isPrediction = true))
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()
        assertEquals(
            MessageStatsWriting(wholeWords = 1, predictionButtons = 1, savedCharacters = 6),
            stats.events.single().writing,
        )
    }

    @Test
    fun `message changes immediately while persistence runs in background`() = runTest {
        val dataSource = FakeSessionDataSource()
        val session = session(dataSource = dataSource)
        runCurrent()
        dataSource.saveGate = CompletableDeferred()

        session.accept(CommunicationAction.ReplaceRange(TextSpan(0, 0), "hello"))

        assertEquals("hello", session.state.value.activeMessage.displayText)
        runCurrent()
        assertEquals(CommunicationPersistenceStatus.Saving, session.state.value.persistenceStatus)
        dataSource.saveGate?.complete(Unit)
        runCurrent()
        assertEquals(CommunicationPersistenceStatus.Saved, session.state.value.persistenceStatus)
    }

    @Test
    fun `rapid speech requests keep immutable fifo order`() = runTest {
        val speech = RecordingSpeechService(blockFirstRequest = true)
        val session = session(speechService = speech)
        runCurrent()

        session.accept(CommunicationAction.SpeakPart(MessagePart("one"), null))
        session.accept(CommunicationAction.SpeakPart(MessagePart("two"), null))
        speech.firstStarted.await()
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("changed")))))
        speech.releaseFirst.complete(Unit)
        runCurrent()

        assertEquals(listOf("one", "two"), speech.spoken)
        assertEquals("changed", session.state.value.activeMessage.displayText)
        assertEquals(0, session.state.value.queuedSpeechCount)
    }

    @Test
    fun `stop cancels current playback and discards pending speech`() = runTest {
        val speech = RecordingSpeechService(blockFirstRequest = true)
        val session = session(speechService = speech)
        runCurrent()
        session.accept(CommunicationAction.SpeakPart(MessagePart("one"), null))
        session.accept(CommunicationAction.SpeakPart(MessagePart("two"), null))
        speech.firstStarted.await()

        session.accept(CommunicationAction.Stop)
        runCurrent()

        assertEquals(listOf("one"), speech.spoken)
        assertEquals(1, speech.stopCount)
        assertEquals(0, session.state.value.queuedSpeechCount)
        assertNull(session.state.value.currentSpeechRequestId)
    }

    @Test
    fun `speech still works after the Android adapter cancels its caller on stop`() = runTest {
        val speech = RecordingSpeechService(blockFirstRequest = true, cancelCallerOnStop = true)
        val history = FakeSaidTextRepository()
        val session = session(speechService = speech, saidTextRepository = history)
        runCurrent()
        session.accept(CommunicationAction.ReplaceRange(TextSpan(0, 0), "one"))
        session.accept(CommunicationAction.SpeakActive(null))
        speech.firstStarted.await()
        session.accept(CommunicationAction.SpeakPart(MessagePart("discarded"), null))

        session.accept(CommunicationAction.Stop)
        runCurrent()
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("new")))))
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()

        assertEquals(listOf("one", "new"), speech.spoken)
        assertEquals(listOf("new"), history.items.map { it.saidText })
        assertEquals(0, session.state.value.queuedSpeechCount)
        assertNull(session.state.value.lastFailure)
    }

    @Test
    fun `new speech waits for an earlier stop to finish`() = runTest {
        val speech = RecordingSpeechService(cancelCallerOnStop = true)
        val session = session(speechService = speech)
        runCurrent()
        session.accept(CommunicationAction.SpeakPart(MessagePart("old"), null))
        runCurrent()
        speech.stopGate = CompletableDeferred()

        session.accept(CommunicationAction.Stop)
        runCurrent()
        session.accept(CommunicationAction.SpeakPart(MessagePart("new"), null))
        runCurrent()
        assertEquals(listOf("old"), speech.spoken)

        speech.stopGate?.complete(Unit)
        runCurrent()
        assertEquals(listOf("old", "new"), speech.spoken)
        assertEquals(0, session.state.value.queuedSpeechCount)
    }

    @Test
    fun `retrying a failed initial load restores the saved message instead of overwriting it`() = runTest {
        val dataSource = FakeSessionDataSource(
            snapshot = CommunicationSessionSnapshot(activeMessage = Message(parts = listOf(MessagePart("saved")))),
            failLoads = true,
        )
        val session = session(dataSource = dataSource)
        runCurrent()
        assertEquals(CommunicationPersistenceStatus.Failed, session.state.value.persistenceStatus)

        dataSource.failLoads = false
        session.accept(CommunicationAction.RetryPersistence)
        runCurrent()

        assertEquals("saved", session.state.value.activeMessage.displayText)
        assertEquals("saved", dataSource.snapshot.activeMessage.displayText)
        assertEquals(CommunicationPersistenceStatus.Saved, session.state.value.persistenceStatus)
        assertNull(session.state.value.lastFailure)
    }

    @Test
    fun `pause keeps current and pending speech until resume`() = runTest {
        val speech = RecordingSpeechService(blockFirstRequest = true)
        val session = session(speechService = speech)
        runCurrent()
        session.accept(CommunicationAction.SpeakPart(MessagePart("one"), null))
        session.accept(CommunicationAction.SpeakPart(MessagePart("two"), null))
        speech.firstStarted.await()

        session.accept(CommunicationAction.Pause)
        runCurrent()

        assertEquals(CommunicationPlaybackStatus.Paused, session.state.value.playbackStatus)
        assertEquals(1, session.state.value.queuedSpeechCount)
        assertEquals(1, speech.pauseCount)

        session.accept(CommunicationAction.Resume)
        speech.releaseFirst.complete(Unit)
        runCurrent()

        assertEquals(listOf("one", "two"), speech.spoken)
        assertEquals(1, speech.resumeCount)
    }

    @Test
    fun `pause during preparation prevents audio from starting`() = runTest {
        val speech = RecordingSpeechService()
        val session = session(speechService = speech)
        runCurrent()

        session.accept(CommunicationAction.SpeakPart(MessagePart("one"), null))
        session.accept(CommunicationAction.Pause)
        runCurrent()

        assertTrue(speech.spoken.isEmpty())
        assertEquals(CommunicationPlaybackStatus.Paused, session.state.value.playbackStatus)

        session.accept(CommunicationAction.Resume)
        advanceTimeBy(20)
        runCurrent()

        assertEquals(listOf("one"), speech.spoken)
    }

    @Test
    fun `successful full message records the spoken snapshot once`() = runTest {
        val history = FakeSaidTextRepository()
        val session = session(saidTextRepository = history)
        runCurrent()
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("hello")))))
        session.accept(CommunicationAction.SpeakActive(Voice(name = "voice")))
        session.accept(CommunicationAction.ReplaceRange(TextSpan(0, 5), "changed"))
        runCurrent()

        assertEquals(listOf("hello"), history.items.map { it.saidText })
        assertEquals("changed", session.state.value.activeMessage.displayText)
    }

    @Test
    fun `prediction refresh sees persisted history and ignores preview speech`() = runTest {
        val history = FakeSaidTextRepository()
        val refreshedHistory = mutableListOf<List<String?>>()
        val predictions = object : TextPredictionService {
            override fun predictions(context: String, maxWords: Int, maxLetters: Int) =
                kotlinx.coroutines.flow.flowOf(PredictionResult())
            override fun refresh() { refreshedHistory.add(history.items.map { it.saidText }) }
        }
        val session = session(saidTextRepository = history, predictionService = predictions)
        runCurrent()
        session.accept(CommunicationAction.SpeakPart(MessagePart("preview"), null))
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("hello")))))
        session.accept(CommunicationAction.SpeakActive(null))
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("water")))))
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()

        assertEquals<List<List<String?>>>(listOf(listOf("hello"), listOf("hello", "water")), refreshedHistory)
        assertEquals(CommunicationPlaybackStatus.Idle, session.state.value.playbackStatus)
    }

    @Test
    fun `preview speech and failed speech do not enter history`() = runTest {
        val history = FakeSaidTextRepository()
        val speech = RecordingSpeechService(failText = "bad")
        val session = session(speechService = speech, saidTextRepository = history)
        runCurrent()
        session.accept(CommunicationAction.SpeakPart(MessagePart("preview"), null))
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("bad")))))
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()

        assertTrue(history.items.isEmpty())
        assertEquals(CommunicationFailureKind.Playback, session.state.value.lastFailure?.kind)
    }

    @Test
    fun `failed cloud voice falls back to the device voice and still records history`() = runTest {
        val history = FakeSaidTextRepository()
        val speech = RecordingSpeechService(failingEngines = setOf(TtsEngine.AZURE_USER_RESOURCE))
        val session = session(
            speechService = speech,
            saidTextRepository = history,
            ttsEngine = TtsEngine.AZURE_USER_RESOURCE,
        )
        runCurrent()
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("hello")))))
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()

        assertEquals(listOf(TtsEngine.AZURE_USER_RESOURCE, TtsEngine.SYSTEM), speech.engines)
        assertEquals(listOf("hello"), history.items.map { it.saidText })
        assertEquals(CommunicationFailureKind.SpeechFallback, session.state.value.lastFailure?.kind)
        assertEquals("hello", session.state.value.activeMessage.displayText)
    }

    @Test
    fun `the chosen backup voice speaks the whole message once the cloud voice has failed`() = runTest {
        val speech = RecordingSpeechService(failingEngines = setOf(TtsEngine.ELEVENLABS))
        val session = session(
            speechService = speech,
            ttsEngine = TtsEngine.ELEVENLABS,
            backupVoices = mapOf("en" to "alice", "da" to "mette"),
        )
        runCurrent()
        session.accept(
            CommunicationAction.ReplaceMessage(
                Message(
                    parts = listOf(
                        MessagePart("hello"),
                        MessagePart("hej", languageTag = "da-DK"),
                        MessagePart(displayText = "", recordingPath = "audio/button.wav"),
                        MessagePart("bye"),
                    ),
                ),
            ),
        )
        session.accept(CommunicationAction.SpeakActive(Voice(name = "cloud")))
        runCurrent()

        assertEquals(listOf<String?>("cloud", "alice", "mette", "alice"), speech.voices.toList())
        assertEquals(1, speech.engines.count { it == TtsEngine.ELEVENLABS })
    }

    @Test
    fun `when cloud and device voices both fail the message stays and nothing enters history`() = runTest {
        val history = FakeSaidTextRepository()
        val speech = RecordingSpeechService(
            failingEngines = setOf(TtsEngine.GOOGLE_CLOUD, TtsEngine.SYSTEM),
        )
        val session = session(
            speechService = speech,
            saidTextRepository = history,
            ttsEngine = TtsEngine.GOOGLE_CLOUD,
        )
        runCurrent()
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("hello")))))
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()

        assertEquals(listOf(TtsEngine.GOOGLE_CLOUD, TtsEngine.SYSTEM), speech.engines)
        assertTrue(history.items.isEmpty())
        assertEquals(CommunicationFailureKind.Playback, session.state.value.lastFailure?.kind)
        assertEquals("hello", session.state.value.activeMessage.displayText)
    }

    @Test
    fun `recording-only button joins the speech queue`() = runTest {
        val speech = RecordingSpeechService()
        val session = session(speechService = speech)
        runCurrent()

        session.accept(
            CommunicationAction.SpeakPart(
                MessagePart(displayText = "", recordingPath = "audio/button.wav"),
                null,
            )
        )
        runCurrent()

        assertEquals(listOf("audio/button.wav"), speech.recordings)
    }

    @Test
    fun `persistence failure keeps state dirty until retry succeeds`() = runTest {
        val dataSource = FakeSessionDataSource(failWrites = true)
        val session = session(dataSource = dataSource)
        runCurrent()
        session.accept(CommunicationAction.ReplaceRange(TextSpan(0, 0), "hello"))
        runCurrent()

        assertEquals("hello", session.state.value.activeMessage.displayText)
        assertEquals(CommunicationPersistenceStatus.Failed, session.state.value.persistenceStatus)
        assertNotNull(session.state.value.lastFailure)

        dataSource.failWrites = false
        session.accept(CommunicationAction.RetryPersistence)
        runCurrent()

        assertEquals(CommunicationPersistenceStatus.Saved, session.state.value.persistenceStatus)
        assertNull(session.state.value.lastFailure)
        assertEquals("hello", dataSource.snapshot.activeMessage.displayText)
    }

    @Test
    fun `active and held messages restore without queued audio`() = runTest {
        val dataSource = FakeSessionDataSource(
            snapshot = CommunicationSessionSnapshot(
                activeMessage = Message(parts = listOf(MessagePart("active"))),
                heldMessage = Message(parts = listOf(MessagePart("held"))),
            )
        )
        val session = session(dataSource = dataSource)
        runCurrent()

        assertEquals("active", session.state.value.activeMessage.displayText)
        assertEquals("held", session.state.value.heldMessage?.displayText)
        assertEquals(0, session.state.value.queuedSpeechCount)
    }

    @Test
    fun `auditory fishing previews replace prior previews instead of queueing stale speech`() = runTest {
        val speech = RecordingSpeechService(blockFirstRequest = true)
        val session = session(speechService = speech)
        runCurrent()

        session.accept(CommunicationAction.SpeakPart(MessagePart("first"), null, isPreview = true))
        runCurrent()
        speech.firstStarted.await()

        // Sliding quickly across two more Buttons cancels the active preview and drops the intermediate one.
        session.accept(CommunicationAction.SpeakPart(MessagePart("second"), null, isPreview = true))
        session.accept(CommunicationAction.SpeakPart(MessagePart("third"), null, isPreview = true))
        runCurrent()

        assertEquals(listOf("first", "third"), speech.spoken)
        assertTrue(speech.stopCount >= 1)
        assertEquals(0, session.state.value.queuedSpeechCount)
    }

    @Test
    fun `cancel preview stops an active preview without interrupting committed speech`() = runTest {
        val previewSpeech = RecordingSpeechService(blockFirstRequest = true)
        val previewSession = session(speechService = previewSpeech)
        runCurrent()

        previewSession.accept(CommunicationAction.SpeakPart(MessagePart("cue"), null, isPreview = true))
        runCurrent()
        previewSpeech.firstStarted.await()

        previewSession.accept(CommunicationAction.CancelPreview)
        runCurrent()
        assertEquals(1, previewSpeech.stopCount)
        assertEquals(CommunicationPlaybackStatus.Idle, previewSession.state.value.playbackStatus)

        // Committed speech is untouched by CancelPreview and by queued preview cancellation.
        val committedSpeech = RecordingSpeechService(blockFirstRequest = true)
        val committedSession = session(speechService = committedSpeech)
        runCurrent()

        committedSession.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("hello")))))
        committedSession.accept(CommunicationAction.SpeakActive(null))
        runCurrent()
        committedSpeech.firstStarted.await()

        committedSession.accept(CommunicationAction.SpeakPart(MessagePart("stale"), null, isPreview = true))
        committedSession.accept(CommunicationAction.CancelPreview)
        runCurrent()

        assertEquals(0, committedSpeech.stopCount)
        committedSpeech.releaseFirst.complete(Unit)
        runCurrent()
        assertEquals(listOf("hello"), committedSpeech.spoken)
        assertEquals(0, committedSession.state.value.queuedSpeechCount)
    }

    @Test
    fun `committed speech cancels active preview without losing queue count or interrupting committed playback`() = runTest {
        val speech = RecordingSpeechService(blockFirstRequest = true)
        val session = session(speechService = speech)
        runCurrent()

        session.accept(CommunicationAction.SpeakPart(MessagePart("preview"), null, isPreview = true))
        runCurrent()
        speech.firstStarted.await()

        // Lifting on a Button sends CancelPreview then committed SpeakPart.
        session.accept(CommunicationAction.CancelPreview)
        session.accept(CommunicationAction.SpeakPart(MessagePart("committed"), null, isPreview = false))
        session.accept(CommunicationAction.CancelPreview)
        runCurrent()

        assertEquals(listOf("preview", "committed"), speech.spoken)
        assertEquals(1, speech.stopCount)
        assertEquals(0, session.state.value.queuedSpeechCount)
        assertEquals(CommunicationPlaybackStatus.Idle, session.state.value.playbackStatus)
    }

    @Test
    fun `delayed native preview stop finishes before committed speech starts`() = runTest {
        val stopGate = CompletableDeferred<Unit>()
        val speech = RecordingSpeechService(blockFirstRequest = true).apply {
            this.stopGate = stopGate
        }
        val session = session(speechService = speech)
        runCurrent()

        session.accept(CommunicationAction.SpeakPart(MessagePart("preview"), null, isPreview = true))
        runCurrent()
        speech.firstStarted.await()

        // Cancel preview (native stop blocks on stopGate) and immediately enqueue committed speech.
        session.accept(CommunicationAction.CancelPreview)
        session.accept(CommunicationAction.SpeakPart(MessagePart("committed"), null, isPreview = false))
        runCurrent()

        // Committed speech MUST wait behind the stop barrier so the late preview stop cannot cut it off.
        assertEquals(listOf("preview"), speech.spoken)
        assertEquals(1, speech.stopCount)
        assertEquals(1, session.state.value.queuedSpeechCount)

        stopGate.complete(Unit)
        runCurrent()

        assertEquals(listOf("preview", "committed"), speech.spoken)
        assertEquals(1, speech.stopCount)
        assertEquals(0, session.state.value.queuedSpeechCount)
        assertEquals(CommunicationPlaybackStatus.Idle, session.state.value.playbackStatus)
    }

    @Test
    fun `chosen speaker routes the message and is restored afterwards`() = runTest {
        val speech = RecordingSpeechService()
        val router = RecordingAudioRouter(
            capabilities = AudioOutputCapabilities(hasHeadphonesOrEarpiece = true, hasSpeaker = true),
        )
        val session = session(speechService = speech, speechOutput = "speaker", audioRouter = router)
        runCurrent()

        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("hello")))))
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()

        assertEquals(listOf(AudioRouteDecision(AudioOutputRoute.Speaker)), speech.routes)
        assertEquals(speech.routes, router.prepared)
        assertEquals(1, router.restoreCount)
    }

    @Test
    fun `disabled headphone preview routing leaves audio router untouched for previews and messages`() = runTest {
        val speech = RecordingSpeechService()
        val router = RecordingAudioRouter(
            capabilities = AudioOutputCapabilities(hasHeadphonesOrEarpiece = true, hasSpeaker = true),
        )
        val history = FakeSaidTextRepository()
        val session = session(
            speechService = speech,
            saidTextRepository = history,
            routeAuditoryPreviewToHeadphones = false,
            audioRouter = router,
        )
        runCurrent()

        session.accept(CommunicationAction.SpeakPart(MessagePart("preview"), null, isPreview = true))
        runCurrent()
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("hello")))))
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()

        assertTrue(router.prepared.isEmpty())
        assertEquals(0, router.restoreCount)
        assertEquals(listOf(AudioRouteDecision.SystemDefault, AudioRouteDecision.SystemDefault), speech.routes)
        assertEquals(listOf("hello"), history.items.map { it.saidText })
    }

    @Test
    fun `enabled headphone preview routing isolates previews from speaker messages and history`() = runTest {
        val speech = RecordingSpeechService()
        val router = RecordingAudioRouter(
            capabilities = AudioOutputCapabilities(hasHeadphonesOrEarpiece = true, hasSpeaker = true),
        )
        val history = FakeSaidTextRepository()
        val session = session(
            speechService = speech,
            saidTextRepository = history,
            routeAuditoryPreviewToHeadphones = true,
            audioRouter = router,
        )
        runCurrent()

        session.accept(CommunicationAction.SpeakPart(MessagePart("water"), null, isPreview = true))
        runCurrent()
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("I want water")))))
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()

        assertEquals(
            listOf(
                AudioRouteDecision(AudioOutputRoute.HeadphonesOrEarpiece, duckAudio = false, requiresRouteOverride = true),
                AudioRouteDecision(AudioOutputRoute.Speaker, duckAudio = false, requiresRouteOverride = true),
            ),
            router.prepared,
        )
        assertEquals(router.prepared, speech.routes)
        assertEquals(2, router.restoreCount)
        assertEquals(listOf("I want water"), history.items.map { it.saidText })
    }

    @Test
    fun `single output fallback ducks previews without failing or dropping speech`() = runTest {
        val speech = RecordingSpeechService()
        val router = RecordingAudioRouter(
            capabilities = AudioOutputCapabilities(hasHeadphonesOrEarpiece = false, hasSpeaker = true),
        )
        val history = FakeSaidTextRepository()
        val session = session(
            speechService = speech,
            saidTextRepository = history,
            routeAuditoryPreviewToHeadphones = true,
            audioRouter = router,
        )
        runCurrent()

        session.accept(CommunicationAction.SpeakPart(MessagePart("cue"), null, isPreview = true))
        runCurrent()
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("hello")))))
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()

        assertEquals(listOf("cue", "hello"), speech.spoken)
        assertEquals(
            listOf(
                AudioRouteDecision(AudioOutputRoute.SystemDefault, duckAudio = true, requiresRouteOverride = false),
                AudioRouteDecision.SystemDefault,
            ),
            speech.routes,
        )
        assertEquals(
            listOf(AudioRouteDecision(AudioOutputRoute.SystemDefault, duckAudio = true, requiresRouteOverride = false)),
            router.prepared,
        )
        assertEquals(1, router.restoreCount)
        assertEquals(listOf("hello"), history.items.map { it.saidText })
    }

    @Test
    fun `failing a preview always restores audio routing before spoken message`() = runTest {
        val speech = RecordingSpeechService(failText = "broken")
        val router = RecordingAudioRouter(
            capabilities = AudioOutputCapabilities(hasHeadphonesOrEarpiece = true, hasSpeaker = true),
        )
        val session = session(
            speechService = speech,
            routeAuditoryPreviewToHeadphones = true,
            audioRouter = router,
        )
        runCurrent()

        session.accept(CommunicationAction.SpeakPart(MessagePart("broken"), null, isPreview = true))
        runCurrent()
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("clear")))))
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()

        assertEquals(
            listOf(
                AudioRouteDecision(AudioOutputRoute.HeadphonesOrEarpiece, duckAudio = false, requiresRouteOverride = true),
                AudioRouteDecision(AudioOutputRoute.Speaker, duckAudio = false, requiresRouteOverride = true),
            ),
            router.prepared,
        )
        assertEquals(2, router.restoreCount)
        assertEquals(listOf("broken", "clear"), speech.spoken)
    }

    @Test
    fun `cancelling an in-flight preview restores audio routing before spoken message`() = runTest {
        val speech = RecordingSpeechService(blockFirstRequest = true)
        val router = RecordingAudioRouter(
            capabilities = AudioOutputCapabilities(hasHeadphonesOrEarpiece = true, hasSpeaker = true),
        )
        val session = session(
            speechService = speech,
            routeAuditoryPreviewToHeadphones = true,
            audioRouter = router,
        )
        runCurrent()

        session.accept(CommunicationAction.SpeakPart(MessagePart("hover"), null, isPreview = true))
        runCurrent()
        speech.firstStarted.await()

        session.accept(CommunicationAction.CancelPreview)
        session.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart("spoken")))))
        session.accept(CommunicationAction.SpeakActive(null))
        runCurrent()

        assertEquals(
            listOf(
                AudioRouteDecision(AudioOutputRoute.HeadphonesOrEarpiece, duckAudio = false, requiresRouteOverride = true),
                AudioRouteDecision(AudioOutputRoute.Speaker, duckAudio = false, requiresRouteOverride = true),
            ),
            router.prepared,
        )
        assertEquals(2, router.restoreCount)
        assertEquals(listOf("hover", "spoken"), speech.spoken)
    }

    private fun kotlinx.coroutines.test.TestScope.session(
        dataSource: FakeSessionDataSource = FakeSessionDataSource(),
        speechService: RecordingSpeechService = RecordingSpeechService(),
        saidTextRepository: FakeSaidTextRepository = FakeSaidTextRepository(),
        predictionService: TextPredictionService? = null,
        ttsEngine: TtsEngine = TtsEngine.SYSTEM,
        routeAuditoryPreviewToHeadphones: Boolean = false,
        speechOutput: String = "",
        audioRouter: SpeechAudioRouter = NoopSpeechAudioRouter,
        messageStats: MessageStatsRepository? = null,
        statsSettings: () -> Settings = { Settings() },
        backupVoices: Map<String, String> = emptyMap(),
    ) = QueuedCommunicationSession(
        dataSource = dataSource,
        speechService = speechService,
        saidTextRepository = saidTextRepository,
        currentSettings = {
            Settings(
                primaryLanguage = "en-US",
                historyVisible = true,
                ttsEngine = ttsEngine,
                backupVoices = backupVoices,
                routeAuditoryPreviewToHeadphones = routeAuditoryPreviewToHeadphones,
                speechOutput = speechOutput,
                messageStatsEnabled = statsSettings().messageStatsEnabled,
                messageStatsIncludeText = statsSettings().messageStatsIncludeText,
            )
        },
        scope = backgroundScope,
        predictionService = predictionService,
        audioRouter = audioRouter,
        messageStats = messageStats,
    )
}

private class FakeMessageStatsRepository : MessageStatsRepository {
    val events = mutableListOf<MessageStatsEvent>()

    override suspend fun add(event: MessageStatsEvent) { events += event }
    override suspend fun list(): List<MessageStatsEvent> = events.toList()
    override suspend fun removeText() = Unit
    override suspend fun clear() = events.clear()
}

private class RecordingAudioRouter(
    private val capabilities: AudioOutputCapabilities,
) : SpeechAudioRouter {
    val prepared = mutableListOf<AudioRouteDecision>()
    var restoreCount = 0

    override fun currentCapabilities(): AudioOutputCapabilities = capabilities

    override fun prepareRoute(decision: AudioRouteDecision) {
        prepared += decision
    }

    override fun restoreRoute() {
        restoreCount++
    }
}

private class FakeSessionDataSource(
    var snapshot: CommunicationSessionSnapshot = CommunicationSessionSnapshot(),
    var failWrites: Boolean = false,
    var failLoads: Boolean = false,
) : CommunicationSessionDataSource {
    var saveGate: CompletableDeferred<Unit>? = null

    override suspend fun load(): CommunicationStorageResult<CommunicationSessionSnapshot> =
        if (failLoads) CommunicationStorageResult.Failure(CommunicationStorageError.Unavailable)
        else CommunicationStorageResult.Success(snapshot)

    override suspend fun save(
        snapshot: CommunicationSessionSnapshot,
    ): CommunicationStorageResult<Unit> {
        saveGate?.await()
        return if (failWrites) {
            CommunicationStorageResult.Failure(CommunicationStorageError.WriteFailed)
        } else {
            this.snapshot = snapshot
            CommunicationStorageResult.Success(Unit)
        }
    }
}

private class FakeSaidTextRepository : SaidTextRepository {
    val items = mutableListOf<SaidText>()

    override suspend fun add(item: SaidText): SaidText = item.also(items::add)
    override suspend fun list(): List<SaidText> = items.toList()
    override suspend fun deleteAll() = items.clear()
    override suspend fun addAll(items: List<SaidText>) {
        this.items += items
    }
}

private class RecordingSpeechService(
    private val blockFirstRequest: Boolean = false,
    private val failText: String? = null,
    private val cancelCallerOnStop: Boolean = false,
    private val failingEngines: Set<TtsEngine> = emptySet(),
) : SpeechService {
    val spoken = mutableListOf<String>()
    val engines = mutableListOf<TtsEngine>()
    val voices = mutableListOf<String?>()
    val routes = mutableListOf<AudioRouteDecision>()
    val recordings = mutableListOf<String>()
    val firstStarted = CompletableDeferred<Unit>()
    val releaseFirst = CompletableDeferred<Unit>()
    var stopCount = 0
    var pauseCount = 0
    var resumeCount = 0
    private var requestCount = 0
    private var callerJob: Job? = null
    var stopGate: CompletableDeferred<Unit>? = null

    override suspend fun speak(text: String, voice: Voice?, pitch: Double?, rate: Double?) = Unit
    override suspend fun speakSegments(
        segments: List<SpeechSegment>,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
    ) = Unit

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
        callerJob = currentCoroutineContext()[Job]
        engines += engine
        voices += voice?.name
        routes += audioRoute
        if (engine in failingEngines) error("$engine failed")
        spoken += text
        requestCount++
        if (requestCount == 1) {
            firstStarted.complete(Unit)
            if (blockFirstRequest) releaseFirst.await()
        }
        if (text == failText) error("failed")
    }

    override suspend fun speakSegmentsWithoutHistory(
        segments: List<SpeechSegment>,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        engine: TtsEngine,
    ) = speakWithoutHistory(segments.joinToString("") { it.text }, voice, pitch, rate, cacheAudio, engine, AudioRouteDecision.SystemDefault)

    override suspend fun speakSegmentsWithoutHistory(
        segments: List<SpeechSegment>,
        voice: Voice?,
        pitch: Double?,
        rate: Double?,
        cacheAudio: Boolean,
        engine: TtsEngine,
        audioRoute: AudioRouteDecision,
    ) = speakWithoutHistory(segments.joinToString("") { it.text }, voice, pitch, rate, cacheAudio, engine, audioRoute)

    override suspend fun speakRecordedAudio(
        audioFilePath: String,
        textForHistory: String?,
        voice: Voice?,
    ): Boolean {
        recordings += audioFilePath
        return true
    }

    override suspend fun pause() {
        pauseCount++
    }
    override suspend fun stop() {
        stopCount++
        stopGate?.await()
        if (cancelCallerOnStop) callerJob?.cancel()
        releaseFirst.complete(Unit)
    }
    override suspend fun resume() {
        resumeCount++
    }
    override fun isPlaying(): Boolean = false
    override fun isPaused(): Boolean = false
}
