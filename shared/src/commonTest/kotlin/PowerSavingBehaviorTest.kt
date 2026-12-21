import io.github.jdreioe.wingmate.application.BoardSetSpeechCacheUseCase
import io.github.jdreioe.wingmate.application.BoardSetUseCase
import io.github.jdreioe.wingmate.application.DefaultEditingAccessStore
import io.github.jdreioe.wingmate.application.EditingAccessController
import io.github.jdreioe.wingmate.application.InMemorySecureEditingCredentialStorage
import io.github.jdreioe.wingmate.application.NoopFeatureUsageReporter
import io.github.jdreioe.wingmate.application.ObzExporter
import io.github.jdreioe.wingmate.application.PowerSavingState
import io.github.jdreioe.wingmate.application.RemoteScreenSyncUseCase
import io.github.jdreioe.wingmate.application.SettingsFacade
import io.github.jdreioe.wingmate.application.SettingsUseCase
import io.github.jdreioe.wingmate.domain.AacLogger
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.SpeechSegment
import io.github.jdreioe.wingmate.domain.SpeechService
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.obf.BoardSettingsOverrides
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.RemoteFileContent
import io.github.jdreioe.wingmate.domain.obf.RemoteFileMetadata
import io.github.jdreioe.wingmate.domain.obf.RemoteScreenCredentialStorage
import io.github.jdreioe.wingmate.domain.obf.RemoteScreenLink
import io.github.jdreioe.wingmate.domain.obf.RemoteScreenStorage
import io.github.jdreioe.wingmate.domain.obf.RemoteStorageKind
import io.github.jdreioe.wingmate.domain.obf.RemoteWriteResult
import io.github.jdreioe.wingmate.infrastructure.AptabaseEndpoint
import io.github.jdreioe.wingmate.infrastructure.AptabaseFeatureUsageReporter
import io.github.jdreioe.wingmate.infrastructure.BoardImportService
import io.github.jdreioe.wingmate.infrastructure.InMemoryBoardRepository
import io.github.jdreioe.wingmate.infrastructure.InMemoryBoardSetRepository
import io.github.jdreioe.wingmate.infrastructure.InMemorySettingsRepository
import io.github.jdreioe.wingmate.infrastructure.InMemoryVoiceRepository
import io.github.jdreioe.wingmate.infrastructure.ObfParser
import io.github.jdreioe.wingmate.platform.ArchiveReader
import io.github.jdreioe.wingmate.platform.FilePicker
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class PowerSavingBehaviorTest {

    @Test
    fun speechCacheSkipsPreloadingDuringPowerSavingAndResumesAfterward() = runTest {
        val sets = InMemoryBoardSetRepository()
        val boards = InMemoryBoardRepository()
        val settings = InMemorySettingsRepository().apply {
            update(Settings(ttsEngine = TtsEngine.AZURE_USER_RESOURCE, primaryLanguage = "en-US"))
        }
        val voices = InMemoryVoiceRepository().apply {
            saveSelected(Voice(name = "en-US-AvaNeural", selectedLanguage = "en-US"))
        }
        val speech = CountingSpeechService()
        val powerState = PowerSavingState(initialPowerSaving = true)
        val cache = BoardSetSpeechCacheUseCase(sets, boards, settings, voices, speech, powerState)

        boards.saveBoard(
            ObfBoard(
                format = "open-board-0.1",
                id = "home",
                buttons = listOf(ObfButton(id = "hello", label = "Hello", vocalization = "Hello")),
            )
        )
        sets.saveBoardSet(
            ObfBoardSet(
                id = "set-1",
                name = "Core",
                rootBoardId = "home",
                boardIds = listOf("home"),
                createdAt = 1,
                updatedAt = 1,
                screenSettings = BoardSettingsOverrides(cacheSpeech = true),
            )
        )

        cache.cacheAll()
        assertEquals(0, speech.cachedTexts.size)

        powerState.setPowerSaving(false)
        cache.cacheAll()
        assertEquals(listOf("Hello"), speech.cachedTexts)
    }

    @Test
    fun aptabaseReporterDefersNetworkFlushesDuringPowerSaving() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var requestCount = 0
        val engine = MockEngine(
            MockEngineConfig().apply {
                this.dispatcher = dispatcher
                addHandler {
                    requestCount += 1
                    respond("", HttpStatusCode.OK)
                }
            }
        )
        val powerSaving = MutableStateFlow(true)
        val reporter = AptabaseFeatureUsageReporter(
            httpClient = HttpClient(engine),
            endpoint = AptabaseEndpoint.fromAppKey("A-EU-1234567890")!!,
            systemProps = JsonObject(emptyMap()),
            consent = MutableStateFlow(true),
            dispatcher = dispatcher,
            powerSaving = powerSaving,
        )
        runCurrent()

        reporter.report("phrase_played")
        advanceTimeBy(5.minutes)
        assertEquals(0, requestCount)

        powerSaving.value = false
        runCurrent()
        reporter.report("app_started")
        advanceTimeBy(AptabaseFeatureUsageReporter.FLUSH_DELAY + 1.seconds)
        assertEquals(1, requestCount)
    }

    @Test
    fun remoteSyncPausesAutomaticPollingInPowerSavingAndBackgroundWhileKeepingManualSyncWorking() = runTest {
        val sets = InMemoryBoardSetRepository()
        val boards = InMemoryBoardRepository()
        val boardUseCase = BoardSetUseCase(sets, boards, NoopFeatureUsageReporter(), ObzExporter())
        val parser = ObfParser()
        val importService = BoardImportService(parser, boards, sets, DummyFilePicker())
        val storage = CountingRemoteScreenStorage()
        val powerState = PowerSavingState(initialPowerSaving = true, initialForeground = true)

        boards.saveBoard(ObfBoard(format = "open-board-0.1", id = "home"))
        sets.saveBoardSet(
            ObfBoardSet(
                id = "set-remote",
                name = "Shared",
                rootBoardId = "home",
                boardIds = listOf("home"),
                createdAt = 1,
                updatedAt = 1,
            )
        )
        val localHash = boardUseCase.screenFingerprint("set-remote")
        sets.saveBoardSet(
            sets.getBoardSet("set-remote")!!.copy(
                remoteLink = RemoteScreenLink(
                    kind = RemoteStorageKind.GOOGLE_DRIVE,
                    location = "file-123",
                    displayName = "Shared.obz",
                    lastSyncedRemoteRevision = "rev-1",
                    lastSyncedRemoteHash = "hash-1",
                    lastSyncedLocalHash = localHash,
                ),
            )
        )

        val sync = RemoteScreenSyncUseCase(
            boardSetUseCase = boardUseCase,
            boardSetRepository = sets,
            importService = importService,
            storage = storage,
            credentials = DummyCredentials(),
            backgroundScope = backgroundScope,
            powerSavingState = powerState,
        )

        // Automatic sync is skipped while power saving is active.
        assertTrue(sync.syncAllAutomatic(force = false).isEmpty())
        assertEquals(0, storage.headCalls)

        // Periodic sync does not wake up while power saving is on.
        val job = sync.startPeriodicAutoSync(intervalMillis = 1_000L)
        advanceTimeBy(10_000L)
        assertEquals(0, storage.headCalls)

        // Turning off power saving while backgrounded still keeps periodic polling suspended.
        powerState.setAppInForeground(false)
        powerState.setPowerSaving(false)
        advanceTimeBy(10_000L)
        assertEquals(0, storage.headCalls)

        // Returning to foreground with power saving off resumes periodic sync.
        powerState.setAppInForeground(true)
        advanceTimeBy(1_500L)
        assertEquals(1, storage.headCalls)
        job?.cancel()

        // Turning power saving back on pauses automatic sync, while manual sync (force = true) still works.
        powerState.setPowerSaving(true)
        assertTrue(sync.syncAllAutomatic(force = false).isEmpty())
        assertEquals(1, storage.headCalls)
        sync.syncAllAutomatic(force = true)
        assertEquals(2, storage.headCalls)
    }

    @Test
    fun settingsFacadeUpdatesPowerSavingAndForegroundState() {
        val powerState = PowerSavingState()
        val settingsRepo = InMemorySettingsRepository()
        val facade = SettingsFacade(
            settingsUseCase = SettingsUseCase(settingsRepo, null),
            editingAccess = EditingAccessController(
                DefaultEditingAccessStore(InMemorySecureEditingCredentialStorage())
            ),
            aacLogger = DummyAacLogger(),
            featureUsageReporter = NoopFeatureUsageReporter(),
            powerSavingState = powerState,
        )

        assertFalse(powerState.isPowerSaving.value)
        assertTrue(powerState.isAppInForeground.value)

        facade.setPowerSavingMode(true)
        facade.setAppInForeground(false)
        assertTrue(powerState.isPowerSaving.value)
        assertFalse(powerState.isAppInForeground.value)
    }

    private class CountingSpeechService : SpeechService {
        val cachedTexts = mutableListOf<String>()
        override suspend fun speak(text: String, voice: Voice?, pitch: Double?, rate: Double?) = Unit
        override suspend fun speakSegments(segments: List<SpeechSegment>, voice: Voice?, pitch: Double?, rate: Double?) = Unit
        override suspend fun cacheSpeech(text: String, voice: Voice?, pitch: Double?, rate: Double?): Boolean {
            cachedTexts += text
            return true
        }
        override suspend fun pause() = Unit
        override suspend fun resume() = Unit
        override suspend fun stop() = Unit
        override fun isPlaying(): Boolean = false
        override fun isPaused(): Boolean = false
    }

    private class CountingRemoteScreenStorage : RemoteScreenStorage {
        var headCalls = 0
        override suspend fun head(link: RemoteScreenLink, secret: String?): RemoteFileMetadata {
            headCalls += 1
            return RemoteFileMetadata(revision = "rev-1", exists = true)
        }
        override suspend fun download(link: RemoteScreenLink, secret: String?): RemoteFileContent =
            RemoteFileContent(bytes = ByteArray(0), revision = "rev-1", contentHash = "hash-1")
        override suspend fun upload(
            link: RemoteScreenLink,
            secret: String?,
            bytes: ByteArray,
            expectedRevision: String?,
            commitMessage: String,
        ): RemoteWriteResult = RemoteWriteResult(revision = "rev-2", contentHash = "hash-2")
    }

    private class DummyCredentials : RemoteScreenCredentialStorage {
        override val isSupported: Boolean = true
        override suspend fun read(credentialId: String): String? = null
        override suspend fun write(credentialId: String, secret: String) = Unit
        override suspend fun delete(credentialId: String) = Unit
    }

    private class DummyFilePicker : FilePicker {
        override suspend fun pickFile(title: String, extensions: List<String>): String? = null
        override suspend fun readFileAsText(path: String): String? = null
        override suspend fun openArchive(path: String): ArchiveReader? = null
    }

    private class DummyAacLogger : AacLogger {
        override fun logButtonClick(label: String, boardId: String?, phraseId: String?) = Unit
        override fun logSentenceSpeak(sentence: String) = Unit
        override fun setEnabled(enabled: Boolean) = Unit
    }
}
