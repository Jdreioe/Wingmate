package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.application.AccessInputController
import io.github.jdreioe.wingmate.application.AccessInputEffect
import io.github.jdreioe.wingmate.application.BackupFacade
import io.github.jdreioe.wingmate.application.BackupMediaAccess
import io.github.jdreioe.wingmate.application.BoardSetUseCase
import io.github.jdreioe.wingmate.application.BoardsFacade
import io.github.jdreioe.wingmate.application.CommunicationFacade
import io.github.jdreioe.wingmate.application.CommunicationSessionFacade
import io.github.jdreioe.wingmate.application.EditingAccessController
import io.github.jdreioe.wingmate.application.NativeFailure
import io.github.jdreioe.wingmate.application.NativeFailureKind
import io.github.jdreioe.wingmate.application.PredictionFacade
import io.github.jdreioe.wingmate.application.PronunciationFacade
import io.github.jdreioe.wingmate.application.RemoteScreenSyncUseCase
import io.github.jdreioe.wingmate.application.SecureEditingCredentialStorage
import io.github.jdreioe.wingmate.application.SelectionDebouncer
import io.github.jdreioe.wingmate.application.TouchExitController
import io.github.jdreioe.wingmate.application.TouchExitEffect
import io.github.jdreioe.wingmate.application.touchExitIsActive
import io.github.jdreioe.wingmate.domain.PointerEmphasisStyle
import io.github.jdreioe.wingmate.application.SettingsFacade
import io.github.jdreioe.wingmate.application.SettingsStateManager
import io.github.jdreioe.wingmate.application.SpeechFacade
import io.github.jdreioe.wingmate.application.StarterScreenLanguage
import io.github.jdreioe.wingmate.application.StarterScreenSize
import io.github.jdreioe.wingmate.application.SymbolSearchFacade
import io.github.jdreioe.wingmate.application.TypingEffectKind
import io.github.jdreioe.wingmate.application.TYPING_SCREEN_ID
import io.github.jdreioe.wingmate.application.TypingScreenFacade
import io.github.jdreioe.wingmate.di.sharedModules
import io.github.jdreioe.wingmate.domain.AacLogger
import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.BoardSetRepository
import io.github.jdreioe.wingmate.domain.CommunicationAction
import io.github.jdreioe.wingmate.domain.CommunicationSession
import io.github.jdreioe.wingmate.domain.CommunicationSessionDataSource
import io.github.jdreioe.wingmate.domain.ConfigRepository
import io.github.jdreioe.wingmate.domain.FileStorage
import io.github.jdreioe.wingmate.domain.GoogleVoiceModel
import io.github.jdreioe.wingmate.domain.Message
import io.github.jdreioe.wingmate.domain.MessagePart
import io.github.jdreioe.wingmate.domain.fromScreenButton
import io.github.jdreioe.wingmate.domain.Phrase
import io.github.jdreioe.wingmate.domain.PhraseRepository
import io.github.jdreioe.wingmate.domain.PronunciationDictionaryRepository
import io.github.jdreioe.wingmate.domain.SaidText
import io.github.jdreioe.wingmate.domain.SaidTextRepository
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.SettingsRepository
import io.github.jdreioe.wingmate.domain.StartupMode
import io.github.jdreioe.wingmate.domain.SpeechSegment
import io.github.jdreioe.wingmate.domain.SpeechService
import io.github.jdreioe.wingmate.domain.SpeechServiceConfig
import io.github.jdreioe.wingmate.domain.TextEditingPolicy
import io.github.jdreioe.wingmate.domain.TextPredictionService
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.UsageLogWrite
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.VoiceProvider
import io.github.jdreioe.wingmate.domain.VoiceRepository
import io.github.jdreioe.wingmate.domain.backupSpeech
import io.github.jdreioe.wingmate.domain.backupVoiceFor
import io.github.jdreioe.wingmate.domain.backupVoiceLanguages
import io.github.jdreioe.wingmate.domain.backupVoicesFor
import io.github.jdreioe.wingmate.domain.isFolderPhrase
import io.github.jdreioe.wingmate.domain.isGridPhrase
import io.github.jdreioe.wingmate.domain.likelyNextMessages
import io.github.jdreioe.wingmate.domain.resolvedGoogleModel
import io.github.jdreioe.wingmate.domain.resolvedProvider
import io.github.jdreioe.wingmate.domain.withBackupVoice
import io.github.jdreioe.wingmate.domain.obf.BoardActivationBehavior
import io.github.jdreioe.wingmate.domain.obf.BoardReturnBehavior
import io.github.jdreioe.wingmate.domain.obf.BoardSettingsOverrides
import io.github.jdreioe.wingmate.domain.obf.MAX_KEYGUARD_CELL_GAP_DP
import io.github.jdreioe.wingmate.domain.obf.MAX_KEYGUARD_OUTER_MARGIN_DP
import io.github.jdreioe.wingmate.domain.obf.MessageBarAction
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.domain.obf.ObfButtonActionEffect
import io.github.jdreioe.wingmate.domain.obf.ObfButtonShape
import io.github.jdreioe.wingmate.domain.obf.ObfGrid
import io.github.jdreioe.wingmate.domain.obf.PageBackgroundFit
import io.github.jdreioe.wingmate.domain.obf.RemoteConflictResolution
import io.github.jdreioe.wingmate.domain.obf.RemoteScreenStorage
import io.github.jdreioe.wingmate.domain.obf.RemoteStorageKind
import io.github.jdreioe.wingmate.domain.obf.RemoteSyncOutcome
import io.github.jdreioe.wingmate.domain.obf.ResolvedBoardSettings
import io.github.jdreioe.wingmate.domain.obf.ScreenKind
import io.github.jdreioe.wingmate.domain.obf.backgroundImage
import io.github.jdreioe.wingmate.domain.obf.effectiveKeyguardSpacing
import io.github.jdreioe.wingmate.domain.obf.fieldItems
import io.github.jdreioe.wingmate.domain.obf.moveOrSwapField
import io.github.jdreioe.wingmate.domain.obf.orderedPredictionButtonIds
import io.github.jdreioe.wingmate.domain.obf.pageSettingsOverrides
import io.github.jdreioe.wingmate.domain.obf.parseObfButtonAction
import io.github.jdreioe.wingmate.domain.obf.resolveBoardSettings
import io.github.jdreioe.wingmate.domain.obf.withBackgroundImage
import io.github.jdreioe.wingmate.domain.obf.withFieldSpan
import io.github.jdreioe.wingmate.infrastructure.AzureTtsClient
import io.github.jdreioe.wingmate.application.BoardSetSpeechCacheUseCase
import io.github.jdreioe.wingmate.domain.withLanguageOverride
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.jdreioe.wingmate.domain.obf.RemoteScreenCredentialStorage
import io.github.jdreioe.wingmate.infrastructure.OAuthBrowser
import io.github.jdreioe.wingmate.infrastructure.OAuthClientConfig
import io.github.jdreioe.wingmate.domain.obf.UnsupportedRemoteScreenCredentialStorage
import io.github.jdreioe.wingmate.domain.obf.SpeechScreenEdit
import io.github.jdreioe.wingmate.domain.obf.SpeechScreenSource
import io.github.jdreioe.wingmate.domain.obf.SpeechUpdateResult
import io.github.jdreioe.wingmate.infrastructure.BoardImportResult
import io.github.jdreioe.wingmate.infrastructure.BoardImportService
import io.github.jdreioe.wingmate.infrastructure.OpenSymbolsClient
import io.github.jdreioe.wingmate.platform.FilePicker
import io.github.jdreioe.wingmate.platform.ShareService
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path.Companion.toPath
import org.koin.core.KoinApplication
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Clock
import kotlin.jvm.JvmOverloads

/**
 * Isolated Linux KDE Wingmate core built directly on `:shared` Koin modules and facades.
 * All calls enter through [callJson], returning `{"ok": ...}` or `{"error": {...}}`.
 */
class LinuxCore @JvmOverloads constructor(
    dataDirectory: String,
    private val speechHost: LinuxSpeechHost = NoopLinuxSpeechHost,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val preloadFailureChanged: (Boolean) -> Unit = {},
    canDecodePng: (ByteArray) -> Boolean = { true },
    remoteStorage: RemoteScreenStorage? = null,
    private val credentials: RemoteScreenCredentialStorage = UnsupportedRemoteScreenCredentialStorage,
    cloudConfigs: List<OAuthClientConfig> = emptyList(),
    private val browser: OAuthBrowser? = null,
    httpClientFactory: () -> HttpClient = ::createPlatformHttpClient,
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val store = LinuxStore(dataDirectory, fileSystem = fileSystem)
    private val fileAccess = LinuxFileAccess(store.cacheDir / "zips", fileSystem = fileSystem)
    private val httpClient: HttpClient = httpClientFactory()
    private val pictograms = OfflinePictograms(store, fileSystem, httpClient, canDecodePng)
    private val accessController = AccessInputController()
    private val touchExit = TouchExitController()
    // Per-target repeat suppression shared by every input method (pointer, hold, dwell, keys, switch).
    private val selectionDebouncer = SelectionDebouncer()
    private val selectionMutex = Mutex()
    private val stateMutex = Mutex()
    private var screenEdit: ScreenEditSession? = null
    private val folderSync = LinuxFolderSync(store, fileSystem)
    private val cloud = browser?.let { LinuxCloudSync(httpClient, cloudConfigs, it, credentials, folderSync, store) }
    private val providers = if (remoteStorage != null) RemoteStorageKind.entries.filter { it.isCloudDrive }
        else cloud?.providers.orEmpty()
    private val screenMutex = Mutex()
    /** Screen calls that change nothing, so they run without [screenMutex]. */
    private val screenReads = setOf(
        "screens.list",
        "screens.snapshot",
        "screens.returnAfterSelection",
        "screens.canStayOnCurrentPage",
        "screens.wordFinder",
        "screens.gridLayout",
        "screens.previewMove",
        "screens.previewResize",
        "screens.messageBarActions",
        "screens.buttonVisibility",
        "screens.settingsEditor",
        "screens.previewSpeech",
        "screens.starterCatalog",
        "screens.starterPreview",
        "screens.printPages",
    )
    private val exportMutex = Mutex()
    @Volatile private var systemVoices: List<Voice> = emptyList()
    @Volatile private var lastClearedMessage: Message? = null
    // Guarded by stateMutex. Session-only; a restart ends every Undo.
    private val deletedPhrases = LinkedHashMap<Long, DeletedPhrase>()
    private var lastDeletionId = 0L
    @Volatile private var editingUnlockedUntilMillis: Long = 0L
    @Volatile private var localSpeechNotice: String? = null
    // Last usage record write failed. Content-free; cleared by a later write, Clear or opting out.
    @Volatile private var usageLogWriteFailed = false
    private val usageLogDir = store.root / "usage-log"

    private val koinApp: KoinApplication = koinApplication {
        modules(
            sharedModules() + module {
                single<HttpClient> { httpClient }
                single<FileSystem> { fileSystem }
                // Qt owns lifecycle and debounce, so shared sync has no independent background jobs.
                single {
                    RemoteScreenSyncUseCase(
                        boardSetUseCase = get(),
                        boardSetRepository = store,
                        importService = get(),
                        storage = remoteStorage ?: cloud ?: folderSync,
                        linkedFileStorage = folderSync,
                        credentials = credentials,
                        cloudDriveFiles = cloud?.files,
                        settingsRepository = store.folderSettings,
                    )
                }
                single<BoardRepository> { store }
                single<BoardSetRepository> { store }
                single<SettingsRepository> { store }
                single<PronunciationDictionaryRepository> { store.asPronunciationRepository() }
                single<PhraseRepository> { store.asPhraseRepository() }
                single<VoiceRepository> { store }
                single<SaidTextRepository> { store }
                single<CommunicationSessionDataSource> { store }
                single<ConfigRepository> { store }
                single<FileStorage> { store }
                single<SecureEditingCredentialStorage> { store }
                single<BackupMediaAccess> { store }
                single<ShareService> { store }
                single<FilePicker> { fileAccess }
                single { SettingsStateManager(get(), dispatcher = Dispatchers.Default) }
                // Own folder so "Show usage record" reveals only the record.
                single(named("logDir")) { usageLogDir.toString() }
                single {
                    LinuxSpeechService(
                        host = speechHost,
                        httpClient = get(),
                        configRepository = get(),
                        settingsRepository = get(),
                        voiceRepository = get(),
                        pronunciationRepository = get(),
                        saidTextRepository = get(),
                        speechCacheDir = store.speechCacheDir,
                        fileSystem = fileSystem,
                        speechCacheLimit = store::speechCacheLimit,
                        systemVoicesProvider = { systemVoices },
                    )
                }
                single<SpeechService> { get<LinuxSpeechService>() }
            },
        )
    }

    private val koin get() = koinApp.koin
    private val communicationSession: CommunicationSession get() = koin.get()
    private val sessionFacade: CommunicationSessionFacade get() = koin.get()
    private val communicationFacade: CommunicationFacade get() = koin.get()
    private val typingScreenFacade: TypingScreenFacade get() = koin.get()
    private val boardsFacade: BoardsFacade get() = koin.get()
    private val boardSetUseCase: BoardSetUseCase get() = koin.get()
    private val boardImportService: BoardImportService get() = koin.get()
    private val speechFacade: SpeechFacade get() = koin.get()
    private val pronunciationFacade: PronunciationFacade get() = koin.get()
    private val settingsFacade: SettingsFacade get() = koin.get()
    private val settingsStateManager: SettingsStateManager get() = koin.get()
    private val predictionService: TextPredictionService get() = koin.get()
    private val symbolSearchFacade: SymbolSearchFacade get() = koin.get()
    private val backupFacade: BackupFacade get() = koin.get()
    private val editingAccess: EditingAccessController get() = koin.get()
    private val phraseRepository: PhraseRepository get() = koin.get()
    private val saidTextRepository: SaidTextRepository get() = koin.get()
    private val speechService: SpeechService get() = koin.get()
    private val linuxSpeech: LinuxSpeechService get() = koin.get()
    private val aacLogger: AacLogger get() = koin.get()

    private val preloadOnline = MutableStateFlow(false)

    init {
        // Shared import/edit hooks run inline. Only the background pass may synthesize on desktop.
        koin.get<BoardSetSpeechCacheUseCase>().setOnline(false)
        runBlocking {
            OpenSymbolsClient.setProxyBaseUrl(
                "https://wingmate-opensymbols-proxy.jdreioe.workers.dev",
            )
            settingsStateManager.applyLoadedSettings(store.get())
            koin.get<RemoteScreenSyncUseCase>() // Register local-only deletion tracking.
            editingAccess.refresh()
            // Bootstrap and close both read the session synchronously, including after a Screen-only edit.
            communicationSession.state.first { it.isInitialized }
            val current = settingsStateManager.getCurrentSettings()
            accessController.rearmDelayMillis = current.dwellRearmDelayMillis
        }
    }

    private val preloadJob = koin.get<kotlinx.coroutines.CoroutineScope>().launch(Dispatchers.Default) {
        val cache = BoardSetSpeechCacheUseCase(store, store, store, store, linuxSpeech)
        combine(preloadOnline, store.speechRevision) { online, _ -> online }.collectLatest { online ->
            if (!online) {
                preloadFailureChanged(false)
                return@collectLatest
            }
            // Coalesce multi-write imports and voice changes. Cancellation takes effect immediately.
            delay(300)
            try {
                cache.cacheAll()
                preloadFailureChanged(false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                preloadFailureChanged(true)
            }
        }
    }

    fun cancelNetwork() {
        preloadJob.cancel()
        cloud?.cancel()
        runBlocking { pictograms.cancel() }
        runCatching { httpClient.close() }
    }

    fun close() {
        runBlocking { preloadJob.cancelAndJoin() }
        pictograms.close()
        runCatching {
            // Drain the writer before persisting the final active and Held messages.
            runBlocking {
                val scope = koin.get<kotlinx.coroutines.CoroutineScope>(named("communicationSessionScope"))
                scope.coroutineContext[kotlinx.coroutines.Job]?.cancelAndJoin()
            }
            val s = sessionFacade.state()
            val snap = io.github.jdreioe.wingmate.domain.CommunicationSessionSnapshot(
                activeMessage = s.activeMessage,
                heldMessage = s.heldMessage,
            )
            // Always persist the final session (even when cleared/empty!) so cleared text never resurrects on restart
            runBlocking {
                store.saveSessionAndSync(snap)
            }
        }
        runCatching { koin.get<kotlinx.coroutines.CoroutineScope>().coroutineContext[kotlinx.coroutines.Job]?.cancel() }
        runCatching { runBlocking { store.close() } }
        runCatching { httpClient.close() }
        runCatching { koinApp.close() }
    }

    fun callJson(method: String, paramsJson: String = "{}"): String = try {
        val params = if (paramsJson.isBlank()) JsonObject(emptyMap())
        else json.parseToJsonElement(paramsJson).jsonObject
        val payload: JsonElement = runBlocking {
            val action = method.trim()
            if (action == "cloud.cancel") {
                cloud?.cancel()
                return@runBlocking buildJsonObject {}
            }
            // A sync holds this lock through its network calls, and one worker thread runs both
            // communication and Screen calls. Anything that only reads must not wait for it.
            val screenWrite = action.startsWith("screens.") && action !in screenReads
            // Sign-in takes the lock itself, once the person is done in the browser.
            val screenSync = action.startsWith("sync.") && action != "sync.authorize"
            if (screenWrite || screenSync || action.startsWith("backup.")) {
                screenMutex.withLock { dispatch(action, params) }
            } else dispatch(action, params)
        }
        json.encodeToString(
            buildJsonObject {
                put("ok", payload)
            },
        )
    } catch (failure: NativeFailure) {
        errorEnvelope(
            kind = failure.kind.name.lowercase(),
            message = failure.kind.defaultMessage(),
            retryable = failure.kind == NativeFailureKind.Network || failure.kind == NativeFailureKind.Persistence,
        )
    } catch (failure: IllegalArgumentException) {
        errorEnvelope("validation", failure.message ?: "Invalid request", retryable = false)
    } catch (failure: CancellationException) {
        errorEnvelope("cancelled", "Operation cancelled", retryable = false)
    } catch (failure: Throwable) {
        errorEnvelope("unexpected", failure.message ?: "Unexpected desktop error", retryable = false)
    }

    private suspend fun resolveConflict(
        sync: RemoteScreenSyncUseCase,
        params: JsonObject,
        active: String,
    ): FolderStatus {
        val id = params.str("id")
        if (id == active) return FolderStatus.Deferred
        val link = checkNotNull(store.getBoardSet(id)?.remoteLink)
        if (link.kind == RemoteStorageKind.LINKED_FILE) folderSync.prepare(active)
        val choice = requireNotNull(RemoteConflictResolution.fromWireValue(params.str("choice")))
        val review = RemoteScreenSyncUseCase.ConflictReview(params.str("revision"), params.str("localHash"))
        require(review.revision.isNotBlank() && review.localHash.isNotBlank())
        return store.commitResolution {
            when (sync.resolveReviewedConflict(id, choice, review)) {
                is RemoteSyncOutcome.CopiedRemote, is RemoteSyncOutcome.Pulled, is RemoteSyncOutcome.Pushed ->
                    FolderStatus.Resolved
                is RemoteSyncOutcome.Conflict -> FolderStatus.Changed
                else -> FolderStatus.Failed
            }
        }
    }

    private suspend fun dispatch(method: String, p: JsonObject): JsonElement = when (method) {
        "preload.online" -> {
            preloadOnline.value = p.bool("online", false)
            JsonNull
        }
        "preload.retry" -> {
            store.speechRevision.update { it + 1 }
            JsonNull
        }
        // --- Bootstrap ---
        "app.bootstrap" -> stateMutex.withLock { json.encodeToJsonElement(buildBootstrap()) }
        "app.acknowledgeCorruptStorage" -> stateMutex.withLock {
            store.acknowledgeCorruptStorage()
            json.encodeToJsonElement(buildBootstrap())
        }

        // --- Session & Message ---
        "session.state" -> stateMutex.withLock { json.encodeToJsonElement(sessionDto()) }
        "session.editText" -> stateMutex.withLock {
            sessionFacade.editText(p.str("text"))
            json.encodeToJsonElement(sessionDto())
        }
        "session.replaceRange" -> stateMutex.withLock {
            sessionFacade.replaceRange(p.int("start"), p.int("end"), p.str("replacement"))
            json.encodeToJsonElement(sessionDto())
        }
        "session.appendSpace" -> stateMutex.withLock {
            val len = sessionFacade.state().activeMessage.displayText.length
            sessionFacade.replaceRange(len, len, " ")
            json.encodeToJsonElement(sessionDto())
        }
        // Read the current Message on the FIFO session queue, including earlier keys
        // whose replies have not yet reached the Qt event loop.
        "session.buttonEdit" -> stateMutex.withLock {
            val message = sessionFacade.state().activeMessage
            val text = message.displayText
            val end = p.int("end").coerceIn(0, text.length)
            val start = p.int("start").coerceIn(0, end)
            fun Message.insert(at: Int, value: String): Message {
                if (value.isEmpty()) return this
                val part = MessagePart(value, languageTag = p.strOrNull("language"), mathMode = p.bool("mathMode", false))
                return replaceRange(at, at, part)
            }
            val edited = when (p.str("kind")) {
                "append" -> message.insert(text.length, p.str("text"))
                "prediction" -> message.insert(text.length, boardsFacade.nGramPredictionInsertion(text, p.str("word")))
                "wrap" -> if (end > start) {
                    message.insert(end, p.str("suffix")).insert(start, p.str("prefix"))
                } else {
                    message.insert(text.length, p.str("prefix") + p.str("fallback") + p.str("suffix"))
                }
                "backspace" -> if (text.isNotEmpty()) {
                    val count = if (text.last().isLowSurrogate() && text.getOrNull(text.lastIndex - 1)?.isHighSurrogate() == true) 2 else 1
                    message.replaceRange(text.length - count, text.length, null)
                } else message
                "language" -> {
                    if (end > start) sessionFacade.toggleSecondaryLanguage(start, end)
                    else sessionFacade.toggleSecondaryLanguage(0, text.length)
                    message
                }
                else -> throw NativeFailure(NativeFailureKind.Validation)
            }
            if (edited !== message) communicationSession.accept(CommunicationAction.ReplaceMessage(edited))
            json.encodeToJsonElement(sessionDto())
        }
        // A Typing Action-strip text effect at the composer selection; returns the new cursor.
        "session.typingEdit" -> stateMutex.withLock {
            val kind = TypingEffectKind.entries.firstOrNull { it.name == p.str("kind") }
                ?: throw NativeFailure(NativeFailureKind.Validation)
            val message = sessionFacade.state().activeMessage
            val edit = try {
                message.applyTypingEffect(kind, p.str("prefix", ""), p.str("suffix", ""), p.int("start"), p.int("end"))
            } catch (_: IllegalArgumentException) {
                throw NativeFailure(NativeFailureKind.Validation)
            }
            if (edit.message != message) communicationSession.accept(CommunicationAction.ReplaceMessage(edit.message))
            buildJsonObject {
                put("cursor", edit.cursor)
                put("session", json.encodeToJsonElement(sessionDto()))
            }
        }
        "session.toggleSecondaryLanguage" -> stateMutex.withLock {
            sessionFacade.toggleSecondaryLanguage(p.int("start"), p.int("end"))
            json.encodeToJsonElement(sessionDto())
        }
        "session.activatePhrase" -> {
            val speakInline = p.bool("speakInline", true)
            var usageLog = UsageLogWrite.Disabled
            val (phrase, activation, voice, snapshot) = stateMutex.withLock {
                val phraseId = p.str("phraseId")
                val found = phraseRepository.getAll().firstOrNull { it.id == phraseId && it.isGridPhrase() && !it.isHidden }
                    ?: findHistoryPhrase(phraseId)
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                val tray = typingScreenFacade.tray()
                val behavior = p.strOrNull("behavior")?.let { name ->
                    BoardActivationBehavior.entries.firstOrNull { it.name == name }
                } ?: tray.activationBehavior
                val act = sessionFacade.activatePhrase(
                    phrase = found,
                    start = p.int("start", sessionFacade.state().activeMessage.displayText.length),
                    endExclusive = p.int("end", sessionFacade.state().activeMessage.displayText.length),
                    activationBehavior = behavior,
                )
                usageLog = recordUsage { recordButtonClick(label = found.text, phraseId = found.id) }
                Quad4(found, act, resolveActiveVoice(), sessionDto() to requestHistory())
            }
            val (sessionSnap, history) = snapshot
            if (activation.shouldSpeak && speakInline) {
                val recordingPath = phrase.recordingPath
                if (recordingPath.isNullOrBlank() || !linuxSpeech.playRecording(recordingPath, phrase.text, voice, history)) {
                    val spoken = phrase.name?.ifBlank { null } ?: phrase.text
                    speakWithSystemFallback(listOf(SpeechSegment(spoken)), voice, cacheAudio = true, history = history)
                }
            }
            buildJsonObject {
                put("cursor", activation.cursor)
                put("shouldSpeak", activation.shouldSpeak)
                put("visibleInHistory", history.visibleInHistory)
                put("spokenText", phrase.name?.ifBlank { null } ?: phrase.text)
                put("recordingPath", phrase.recordingPath.orEmpty())
                put("usageLog", usageLog.name)
                put("session", json.encodeToJsonElement(if (speakInline) sessionDto() else sessionSnap))
            }
        }
        "session.appendScreenPart" -> stateMutex.withLock {
            val screenId = p.str("screenId")
            val pageId = p.str("pageId")
            val buttonId = p.str("buttonId")
            val text = p.str("text")
            val spelling = p.bool("spellingMode", false)
            val board = store.getBoard(pageId)
            val button = board?.buttons?.firstOrNull { it.id == buttonId && it.soundId != null }
            val part = if (board != null && button != null) {
                MessagePart.fromScreenButton(screenId, board, button, settingsFacade.getSettings().primaryLanguage)
            } else null
            if (part?.recordingPath != null) {
                // Keep the displayed label even when the recorded Button has a spoken override.
                communicationSession.accept(CommunicationAction.AppendPart(part.copy(displayText = text), spelling))
            } else {
                sessionFacade.appendScreenPart(
                    text, screenId, pageId, buttonId, spelling, p.strOrNull("languageTag"), p.bool("mathMode", false),
                )
            }
            json.encodeToJsonElement(sessionDto())
        }
        "session.removeLastPart" -> stateMutex.withLock {
            sessionFacade.removeLastPart(p.bool("spellingMode", false))
            json.encodeToJsonElement(sessionDto())
        }
        "session.clear" -> stateMutex.withLock {
            val currentMsg = sessionFacade.state().activeMessage
            if (currentMsg.displayText.isNotBlank()) {
                lastClearedMessage = currentMsg
            }
            sessionFacade.clear()
            json.encodeToJsonElement(sessionDto())
        }
        "session.undoClear" -> stateMutex.withLock {
            val restored = lastClearedMessage
            if (restored != null) {
                communicationSession.accept(CommunicationAction.ReplaceMessage(restored))
                lastClearedMessage = null
            }
            json.encodeToJsonElement(sessionDto())
        }
        "session.holdOrSwap" -> stateMutex.withLock {
            sessionFacade.swapHeldMessage()
            json.encodeToJsonElement(sessionDto())
        }
        "session.holdText" -> stateMutex.withLock {
            val text = p.str("text").trim()
            require(text.isNotEmpty()) { "Message text cannot be empty" }
            val current = sessionFacade.state()
            val heldExisting = current.heldMessage
            if (heldExisting != null && heldExisting.displayText.isNotBlank()) {
                throw IllegalArgumentException("A held message already exists. Swap or clear it first.")
            }
            val savedActive = current.activeMessage
            communicationSession.accept(CommunicationAction.ReplaceMessage(Message(parts = listOf(MessagePart(text)))))
            communicationSession.accept(CommunicationAction.SwapHeldMessage)
            communicationSession.accept(CommunicationAction.ReplaceMessage(savedActive))
            json.encodeToJsonElement(sessionDto())
        }
        "session.prepareAudioExport" -> stateMutex.withLock {
            val service = speechService as LinuxSpeechService
            json.encodeToJsonElement(service.prepareExport(sessionFacade.state().activeMessage, resolveActiveVoice()))
        }
        "session.synthesizeExport" -> {
            val part = json.decodeFromJsonElement<ExportPart.Speech>(p)
            JsonPrimitive((speechService as LinuxSpeechService).synthesizeExport(part).toByteString().base64())
        }
        "session.prepareSpeak" -> stateMutex.withLock {
            store.flushSessionToDisk()
            val activeMessage = sessionFacade.state().activeMessage
            val segments = buildSpeechSegments(activeMessage)
            val usageLog = recordSpokenMessage(activeMessage.displayText)
            buildJsonObject {
                put("activeText", activeMessage.displayText)
                put("usageLog", usageLog.name)
                // Captured behind the Core barrier so a later History toggle cannot change this request.
                put("visibleInHistory", settingsFacade.getSettings().historyVisible)
                put(
                    "segments",
                    kotlinx.serialization.json.buildJsonArray {
                        segments.forEach { seg ->
                            add(
                                buildJsonObject {
                                    put("text", seg.text)
                                    seg.recordingPath?.let { put("recordingPath", it) }
                                    if (seg.languageTag != null) put("languageTag", seg.languageTag)
                                    if (seg.pauseDurationMs > 0) put("pauseDurationMs", seg.pauseDurationMs)
                                },
                            )
                        }
                    },
                )
            }
        }
        "session.speakPrepared" -> {
            val activeText = p.str("activeText")
            val cacheAudio = p.bool("cacheAudio", true)
            // Missing visibility keeps the entry out of History rather than guessing it was allowed.
            val history = SpeechHistory.Record(visibleInHistory = p.bool("visibleInHistory", false))
            val segments = p["segments"]?.jsonArray?.mapNotNull { el ->
                val obj = el.jsonObject
                val t = obj.str("text")
                if (t.isBlank()) null
                else PlaybackPart(
                    text = t,
                    recordingPath = obj.strOrNull("recordingPath"),
                    pauseDurationMs = obj.long("pauseDurationMs", 0L),
                    languageTag = obj.strOrNull("languageTag"),
                )
            }.orEmpty()
            val voice = stateMutex.withLock { resolveActiveVoice() }
            if (activeText.isNotBlank()) {
                playMessage(segments.ifEmpty { listOf(PlaybackPart(activeText)) }, voice, cacheAudio, history)
            }
            stateMutex.withLock { json.encodeToJsonElement(sessionDto()) }
        }
        "session.speak" -> {
            val cacheAudio = p.bool("cacheAudio", true)
            val (voice, activeMessage, history) = stateMutex.withLock {
                store.flushSessionToDisk()
                val message = sessionFacade.state().activeMessage
                recordSpokenMessage(message.displayText)
                Triple(resolveActiveVoice(), message, requestHistory())
            }
            val activeText = activeMessage.displayText
            if (activeText.isNotBlank()) {
                val segments = buildSpeechSegments(activeMessage)
                playMessage(segments.ifEmpty { listOf(PlaybackPart(activeText)) }, voice, cacheAudio, history)
            }
            stateMutex.withLock { json.encodeToJsonElement(sessionDto()) }
        }
        "session.speakText" -> {
            val text = p.str("text")
            val recordHistory = p.bool("recordHistory", false)
            val recordingPath = p.strOrNull("recordingPath")?.ifBlank { null }
            val (voice, history) = stateMutex.withLock {
                val decision = when {
                    !recordHistory -> SpeechHistory.Skip
                    "visibleInHistory" in p -> SpeechHistory.Record(p.bool("visibleInHistory", false))
                    else -> requestHistory()
                }
                val selected = resolveActiveVoice()
                val buttonVoice = if (p.bool("button", false)) {
                    selected.withLanguageOverride(p.strOrNull("language")?.ifBlank { null } ?: store.get().primaryLanguage)
                        ?.copy(mathMode = p.bool("mathMode", false))
                } else selected
                buttonVoice to decision
            }
            val played = recordingPath != null && linuxSpeech.playRecording(recordingPath, text.ifBlank { null }, voice, history)
            if (!played && text.isNotBlank()) {
                speakWithSystemFallback(
                    // System speech picks an installed voice for a Button's language from the tag.
                    listOf(SpeechSegment(text, languageTag = p.strOrNull("languageTag") ?: p.strOrNull("language")?.ifBlank { null })),
                    voice,
                    cacheAudio = true,
                    history = history,
                )
            }
            stateMutex.withLock { json.encodeToJsonElement(sessionDto()) }
        }
        "session.speakPart" -> {
            val idx = p.int("index")
            val (part, voice) = stateMutex.withLock {
                sessionFacade.state().activeMessage.parts.getOrNull(idx) to resolveActiveVoice()
            }
            if (part != null) {
                val spoken = part.spokenText.ifBlank { part.displayText }
                val segs = listOf(PlaybackPart(spoken, languageTag = part.languageTag, recordingPath = part.recordingPath))
                playMessage(segs, voice, cacheAudio = true, history = SpeechHistory.Skip)
            }
            stateMutex.withLock { json.encodeToJsonElement(sessionDto()) }
        }
        "session.pause" -> stateMutex.withLock {
            speechService.pause()
            sessionFacade.pause()
            json.encodeToJsonElement(sessionDto())
        }
        "session.resume" -> stateMutex.withLock {
            speechService.resume()
            sessionFacade.resume()
            json.encodeToJsonElement(sessionDto())
        }
        "session.stop" -> stateMutex.withLock {
            linuxSpeech.resetLocalState()
            sessionFacade.stop()
            json.encodeToJsonElement(sessionDto())
        }
        "session.dismissNotice" -> stateMutex.withLock {
            localSpeechNotice = null
            sessionFacade.dismissNotice()
            json.encodeToJsonElement(sessionDto())
        }

        // --- Typing workspace & Typing Screen ---
        "typing.state" -> stateMutex.withLock { json.encodeToJsonElement(buildTypingState()) }
        "phrases.add" -> stateMutex.withLock {
            requireEditingUnlocked()
            val text = p.str("text").trim()
            require(text.isNotEmpty()) { "Phrase text cannot be empty" }
            val created = phraseRepository.add(
                Phrase(
                    id = "",
                    text = text,
                    name = p.strOrNull("vocalization")?.trim()?.ifEmpty { null },
                    backgroundColor = p.strOrNull("backgroundColor")?.ifBlank { null },
                    recordingPath = savedRecording(p.str("recording")),
                    imageUrl = savedImageUrl(p.strOrNull("imageUrl")),
                    parentId = p.strOrNull("categoryId")?.ifBlank { null },
                    createdAt = Clock.System.now().toEpochMilliseconds(),
                    isGridItem = true,
                    isHidden = p.bool("isHidden", false),
                ),
            )
            buildJsonObject {
                put("phrase", json.encodeToJsonElement(created))
                put("typing", json.encodeToJsonElement(buildTypingState()))
            }
        }
        "phrases.update" -> stateMutex.withLock {
            requireEditingUnlocked()
            val id = p.str("id")
            val existing = phraseRepository.getAll().firstOrNull { it.id == id && it.isGridPhrase() }
                ?: throw NativeFailure(NativeFailureKind.NotFound)
            val updated = existing.copy(
                text = p.strOrNull("text")?.trim()?.takeIf { it.isNotEmpty() } ?: existing.text,
                name = if ("vocalization" in p) p.strOrNull("vocalization")?.trim()?.ifEmpty { null } else existing.name,
                backgroundColor = if ("backgroundColor" in p) p.strOrNull("backgroundColor")?.ifBlank { null } else existing.backgroundColor,
                recordingPath = if ("recording" in p) savedRecording(p.str("recording")) else existing.recordingPath,
                imageUrl = if ("imageUrl" in p) savedImageUrl(p.strOrNull("imageUrl")) else existing.imageUrl,
                isHidden = p.bool("isHidden", existing.isHidden),
                parentId = if ("categoryId" in p) p.strOrNull("categoryId")?.ifBlank { null } else existing.parentId,
            )
            phraseRepository.update(updated)
            json.encodeToJsonElement(buildTypingState())
        }
        "phrases.delete" -> stateMutex.withLock {
            requireEditingUnlocked()
            val id = p.str("id")
            val all = phraseRepository.getAll()
            val index = all.indexOfFirst { it.id == id && it.isGridPhrase() }
            if (index < 0) throw NativeFailure(NativeFailureKind.NotFound)
            // Recording and photo files stay on disk, so the restored Phrase plays the same media.
            phraseRepository.delete(id)
            val deletionId = ++lastDeletionId
            deletedPhrases[deletionId] = DeletedPhrase(all[index], all.subList(0, index).map { it.id })
            while (deletedPhrases.size > MAX_DELETED_PHRASES) deletedPhrases.remove(deletedPhrases.keys.first())
            buildJsonObject {
                put("deletionId", deletionId)
                put("text", all[index].text)
                put("typing", json.encodeToJsonElement(buildTypingState()))
            }
        }
        "phrases.undoDelete" -> stateMutex.withLock {
            requireEditingUnlocked()
            val deletionId = p.long("deletionId", 0L)
            val deleted = deletedPhrases[deletionId] ?: throw NativeFailure(NativeFailureKind.NotFound)
            val all = phraseRepository.getAll()
            // Insert after the nearest Phrase or Category that preceded it and still exists.
            val position = deleted.precedingIds.asReversed().firstNotNullOfOrNull { id ->
                all.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            }?.plus(1) ?: 0
            val categoryExists = all.any { it.id == deleted.phrase.parentId && it.isFolderPhrase() }
            val phrase = if (categoryExists) deleted.phrase else deleted.phrase.copy(parentId = null)
            // Skips an id that is already back, so a retry never duplicates the Phrase.
            phraseRepository.restoreAtIndices(listOf(phrase to position))
            deletedPhrases.remove(deletionId)
            json.encodeToJsonElement(buildTypingState())
        }
        "phrases.moveById" -> stateMutex.withLock {
            requireEditingUnlocked()
            // Category chips and filtered grids have different indices from the shared repository.
            val all = phraseRepository.getAll()
            val id = p.str("id")
            val targetId = p.str("targetId")
            val from = all.indexOfFirst { it.id == id }
            val to = all.indexOfFirst { it.id == targetId }
            if (from < 0 || to < 0) throw NativeFailure(NativeFailureKind.NotFound)
            require(all[from].isFolderPhrase() == all[to].isFolderPhrase())
            if (from != to) phraseRepository.move(from, to)
            json.encodeToJsonElement(buildTypingState())
        }
        "categories.add" -> stateMutex.withLock {
            requireEditingUnlocked()
            val name = p.str("name").trim()
            require(name.isNotEmpty()) { "Category name cannot be empty" }
            phraseRepository.add(
                Phrase(
                    id = "",
                    text = name,
                    createdAt = Clock.System.now().toEpochMilliseconds(),
                    isGridItem = false,
                ),
            )
            json.encodeToJsonElement(buildTypingState())
        }
        "categories.rename" -> stateMutex.withLock {
            requireEditingUnlocked()
            val id = p.str("id")
            val name = p.str("name").trim()
            require(name.isNotEmpty()) { "Category name cannot be empty" }
            val existing = phraseRepository.getAll().firstOrNull { it.id == id && it.isFolderPhrase() }
                ?: throw NativeFailure(NativeFailureKind.NotFound)
            phraseRepository.update(existing.copy(text = name))
            json.encodeToJsonElement(buildTypingState())
        }
        "categories.delete" -> stateMutex.withLock {
            requireEditingUnlocked()
            val id = p.str("id")
            val children = phraseRepository.getAll().filter { it.parentId == id }
            children.forEach { child -> phraseRepository.update(child.copy(parentId = null)) }
            phraseRepository.delete(id)
            json.encodeToJsonElement(buildTypingState())
        }
        "history.clear" -> stateMutex.withLock {
            saidTextRepository.deleteAll()
            val speech = linuxSpeech.cache.clear()
            predictionService.refresh()
            buildJsonObject {
                put("typing", json.encodeToJsonElement(buildTypingState()))
                put("speech", json.encodeToJsonElement(speech))
            }
        }
        "predictions.get" -> {
            val context = p.str("context")
            val maxWords = p.int("maxWords", 6)
            val maxLetters = p.int("maxLetters", 5)
            val res = predictionService.predictionSnapshot(context, maxWords, maxLetters)
            json.encodeToJsonElement(
                LinuxPredictionDto(
                    loading = res == null,
                    words = res?.words.orEmpty(),
                    letters = res?.letters.orEmpty().map { it.toString() },
                ),
            )
        }
        "predictions.apply" -> stateMutex.withLock {
            val text = p.str("text")
            val word = p.str("word")
            val next = boardsFacade.nGramPredictionInsertion(text, word)
            sessionFacade.editText(next)
            buildJsonObject {
                put("text", next)
                put("session", json.encodeToJsonElement(sessionDto()))
            }
        }

        "sync.authorize" -> {
            stateMutex.withLock { requireEditingUnlocked() }
            val signIn = runCatching {
                val kind = requireNotNull(RemoteStorageKind.fromWireValue(p.str("provider")))
                checkNotNull(cloud).signIn(kind) { stateMutex.withLock { requireEditingUnlocked() } }
            }
            screenMutex.withLock { syncScreens(method, p, signIn) }
        }
        "sync.remove", "sync.connect", "sync.disconnect", "sync.refresh", "sync.resolve" -> {
            if (method != "sync.refresh") stateMutex.withLock { requireEditingUnlocked() }
            syncScreens(method, p)
        }

        // Keep each suspend state machine below the JVM method size limit.
        else -> dispatchScreens(method, p)
    }

    /** Call with [screenMutex] held. [signIn] is the outcome of a "sync.authorize" sign-in, null when cancelled. */
    private suspend fun syncScreens(method: String, p: JsonObject, signIn: Result<DriveGrant?>? = null): JsonElement {
        val before = store.listBoardSets()
        val sync = koin.get<RemoteScreenSyncUseCase>()
        val active = p.str("activeId").ifBlank { stateMutex.withLock { screenEdit?.original?.boardSet?.id.orEmpty() } }
        cloud?.activeId = active
        cloud?.deferred = false
        val status = try {
            var cancelled = false
            when (method) {
                "sync.authorize" -> {
                    val grant = checkNotNull(signIn).getOrThrow()
                    if (grant == null) cancelled = true else checkNotNull(cloud).connect(sync, grant)
                }
                "sync.remove" -> {
                    val drive = store.drives.single { it.id == p.str("id") }
                    sync.removeConnection(drive.id)
                }
                "sync.connect" -> folderSync.connect(p.str("path"))
                "sync.disconnect" -> store.setFolder(store.folder?.copy(enabled = false))
            }
            if (cancelled) FolderStatus.Cancelled
            else if (method == "sync.resolve") resolveConflict(sync, p, active)
            else folderSync.refresh(sync, active, providers)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            FolderStatus.Failed
        }
        val connected = store.folder?.enabled == true
        val conflicts = kotlinx.serialization.json.buildJsonArray {
            for (set in store.listBoardSets()) {
                val link = set.remoteLink?.takeIf { it.hasConflict } ?: continue
                val folder = link.kind == RemoteStorageKind.LINKED_FILE
                if (folder && !connected || !folder && link.kind !in providers) continue
                val review = try {
                    if (folder) folderSync.prepare(active)
                    sync.reviewConflict(set.id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null // The persisted conflict remains visible while offline.
                }
                add(buildJsonObject {
                    put("id", set.id)
                    put("name", set.name)
                    put("writable", review != null && link.isWritable && (!folder || folderSync.writable(link.location)))
                    put("revision", review?.revision.orEmpty())
                    put("localHash", review?.localHash.orEmpty())
                })
            }
        }
        return buildJsonObject {
            put("connected", connected)
            put("drives", kotlinx.serialization.json.buildJsonArray {
                for (kind in cloud?.providers.orEmpty()) {
                    val drive = store.drives.singleOrNull { it.kind == kind }
                    add(buildJsonObject {
                        put("provider", kind.wireValue)
                        put("id", drive?.id.orEmpty())
                        put("primary", !connected && drive != null && drive == store.drives.firstOrNull { it.kind in providers })
                        put("screens", store.listBoardSets().filter {
                            it.remoteLink?.kind == kind
                        }.joinToString { it.name })
                    })
                }
            })
            put("conflicts", conflicts)
            put("status", when {
                conflicts.isNotEmpty() && status == FolderStatus.Disconnected -> FolderStatus.Conflict
                cloud?.deferred == true && status == FolderStatus.Synced -> FolderStatus.Deferred
                else -> status
            }.name)
            if (before != store.listBoardSets()) put("screens", json.encodeToJsonElement(listScreenSummaries()))
        }
    }

    private suspend fun dispatchScreens(method: String, p: JsonObject): JsonElement = when (method) {
        // --- Screens workspace & Editor ---
        "screens.list" -> stateMutex.withLock { json.encodeToJsonElement(listScreenSummaries()) }
        "screens.beginEdit" -> stateMutex.withLock {
            requireEditingUnlocked()
            require(screenEdit == null) { "screen_edit_active" }
            val graph = boardSetUseCase.loadBoardSetGraph(p.str("boardSetId"))
                ?: throw NativeFailure(NativeFailureKind.NotFound)
            require(!graph.boardSet.isLocked) { "screen_locked" }
            screenEdit = ScreenEditSession(graph, koin)
            buildJsonObject {
                put("canUndo", false)
            }
        }
        "screens.undoEdit", "screens.finishEdit" -> stateMutex.withLock {
            val edit = requireNotNull(screenEdit)
            require(p.str("boardSetId") == edit.original.boardSet.id)
            var saved = false
            if (method == "screens.undoEdit") {
                requireScreenEditable(edit)
                edit.undo()
            } else {
                when (p.str("decision")) {
                    "check" -> if (edit.isDirty) return@withLock buildJsonObject { put("needsDecision", true) }
                    "save" -> {
                        requireScreenEditable(edit)
                        try {
                            val draft = edit.current
                            val pages = draft.boards.map { page ->
                                page.copy(images = page.images.map { image ->
                                    if (image.url?.startsWith("data:image/png;base64,") == true) {
                                        image.copy(url = savedImageUrl(image.url))
                                    } else image
                                })
                            }
                            store.commitScreen(edit.original, draft.copy(boards = pages))
                            saved = true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: IllegalArgumentException) {
                            throw e
                        } catch (_: Exception) {
                            throw NativeFailure(NativeFailureKind.Persistence)
                        }
                    }
                    "discard" -> Unit
                    else -> throw NativeFailure(NativeFailureKind.Validation)
                }
                screenEdit = null
            }
            buildJsonObject {
                put("canUndo", screenEdit?.canUndo == true)
                if (method == "screens.finishEdit") put("saved", saved)
                put("screens", json.encodeToJsonElement(listScreenSummaries(screenEdit)))
            }
        }
        "screens.snapshot" -> stateMutex.withLock {
            val boardId = p.str("boardId")
            val editor = screenEdit?.takeIf { it.ownsBoard(boardId) }?.facade() ?: boardsFacade
            val snap = editor.loadBoardSnapshot(boardId)
                ?: throw NativeFailure(NativeFailureKind.NotFound)
            json.encodeToJsonElement(snap.toDesktopSnapshot())
        }
        "screens.returnAfterSelection" -> stateMutex.withLock {
            // Where a vocabulary Button selection lands, via the shared return rule. The
            // behavior resolves Page over Screen over app default; Start Page is the root of
            // the Screen that owns the current Page. stayOnCurrentPage is the Communicator's
            // temporary Stay Here choice, which suppresses only this automatic return.
            val boardId = p.str("boardId")
            val boardStack = p.boardStack()
            val edit = screenEdit?.takeIf { it.ownsBoard(boardId) }
            val editor = edit?.facade() ?: boardsFacade
            val rootId = edit?.boardSet()?.rootBoardId ?: rootBoardIdOwning(boardId)
            val result = editor.boardReturnBehavior(
                behavior = editor.resolveBoardSettings(boardId).returnBehavior,
                currentBoardId = boardId,
                boardStack = boardStack,
                rootBoardId = rootId,
                stayOnCurrentPage = p.bool("stayOnCurrentPage", false),
            )
            buildJsonObject {
                put("boardId", result.boardId ?: boardId)
                put("boardStack", json.encodeToJsonElement(result.boardStack))
            }
        }
        "screens.canStayOnCurrentPage" -> stateMutex.withLock {
            // Whether a selection here would navigate away, so Stay Here is worth offering.
            val boardId = p.str("boardId")
            val edit = screenEdit?.takeIf { it.ownsBoard(boardId) }
            val editor = edit?.facade() ?: boardsFacade
            val rootId = edit?.boardSet()?.rootBoardId ?: rootBoardIdOwning(boardId)
            JsonPrimitive(
                editor.canStayOnCurrentPage(
                    behavior = editor.resolveBoardSettings(boardId).returnBehavior,
                    currentBoardId = boardId,
                    boardStack = p.boardStack(),
                    rootBoardId = rootId,
                )
            )
        }
        "screens.create" -> stateMutex.withLock {
            requireEditingUnlocked()
            val created = boardsFacade.createBoardSet(
                name = p.str("name").trim().ifEmpty { "New Screen" },
                rows = p.int("rows", 4).coerceIn(1, 12),
                columns = p.int("columns", 4).coerceIn(1, 12),
                rootBoardName = p.str("rootBoardName", "Home").ifBlank { "Home" },
            )
            buildJsonObject {
                put("boardSet", json.encodeToJsonElement(created))
                put("screens", json.encodeToJsonElement(listScreenSummaries()))
            }
        }
        "screens.createKeyboard" -> stateMutex.withLock {
            requireEditingUnlocked()
            val created = boardsFacade.createKeyboardBoardSet(
                name = p.str("name").trim().ifEmpty { "Keyboard" },
                preset = p.str("preset", "qwerty"),
            )
            buildJsonObject {
                put("boardSet", json.encodeToJsonElement(created))
                put("screens", json.encodeToJsonElement(listScreenSummaries()))
            }
        }
        "screens.createCalculator" -> stateMutex.withLock {
            requireEditingUnlocked()
            val created = boardsFacade.createCalculatorBoardSet(p.str("name").trim().ifEmpty { "Calculator" })
            buildJsonObject {
                put("boardSet", json.encodeToJsonElement(created))
                put("screens", json.encodeToJsonElement(listScreenSummaries()))
            }
        }
        "screens.rename" -> stateMutex.withLock {
            requireEditingUnlocked()
            val boardSetId = p.str("boardSetId")
            require(screenEdit?.ownsScreen(boardSetId) != true) { "screen_edit_active" }
            boardsFacade.renameBoardSet(boardSetId, p.str("name"))
            json.encodeToJsonElement(listScreenSummaries())
        }
        "screens.delete" -> stateMutex.withLock {
            requireEditingUnlocked()
            val boardSetId = p.str("boardSetId")
            require(screenEdit?.ownsScreen(boardSetId) != true) { "screen_edit_active" }
            boardsFacade.deleteBoardSet(boardSetId)
            json.encodeToJsonElement(listScreenSummaries())
        }
        "screens.duplicate" -> stateMutex.withLock {
            requireEditingUnlocked()
            val dup = boardsFacade.duplicateBoardSet(p.str("boardSetId"))
            buildJsonObject {
                put("boardSet", json.encodeToJsonElement(dup))
                put("screens", json.encodeToJsonElement(listScreenSummaries()))
            }
        }
        "screens.toggleLock" -> stateMutex.withLock {
            requireEditingUnlocked()
            val updated = boardsFacade.toggleBoardSetLocked(p.str("boardSetId"))
            buildJsonObject {
                put("boardSet", json.encodeToJsonElement(updated))
                put("screens", json.encodeToJsonElement(listScreenSummaries()))
            }
        }
        "screens.messageBarActions" -> stateMutex.withLock {
            val boardSetId = p.str("boardSetId")
            val ctx = screenEdit?.takeIf { it.ownsScreen(boardSetId) }?.context()
                ?: EditReadContext(store, store, boardsFacade)
            json.encodeToJsonElement(messageBarActionsEditor(boardSetId, ctx.boardSets, ctx.boards))
        }
        "screens.updateMessageBarActions" -> {
            val boardSetId = p.str("boardSetId")
            val boardId = p.str("boardId")
            editScreenForSet(boardSetId) { ctx ->
                val set = ctx.boardSets.getBoardSet(boardSetId)?.takeIf { boardId in it.boardIds }
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                if (set.isLocked) throw IllegalArgumentException("screen_locked")
                ctx.facade.updateMessageBarActions(boardSetId, p.messageBarActionChoice())
                val snap = ctx.facade.loadBoardSnapshot(boardId)
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                buildJsonObject {
                    put("editor", json.encodeToJsonElement(messageBarActionsEditor(boardSetId, ctx.boardSets, ctx.boards)))
                    put("snapshot", json.encodeToJsonElement(snap.toDesktopSnapshot()))
                }
            }
        }
        "screens.addPage" -> {
            val boardSetId = p.str("boardSetId")
            editScreenForSet(boardSetId) { ctx ->
                val page = ctx.facade.createBoard(
                    boardSetId = boardSetId,
                    name = p.str("name").trim().ifEmpty { "New Page" },
                    rows = p.int("rows", 4).coerceIn(1, 12),
                    columns = p.int("columns", 4).coerceIn(1, 12),
                )
                buildJsonObject {
                    put("board", json.encodeToJsonElement(page))
                    put("screens", json.encodeToJsonElement(listScreenSummaries(ctx)))
                }
            }
        }
        "screens.renamePage" -> {
            val boardSetId = p.str("boardSetId")
            editScreenForSet(boardSetId) { ctx ->
                ctx.facade.renameBoard(boardSetId, p.str("boardId"), p.str("name"))
                json.encodeToJsonElement(listScreenSummaries(ctx))
            }
        }
        "screens.resizePage" -> {
            val boardSetId = p.str("boardSetId")
            val boardId = p.str("boardId")
            editScreenForSet(boardSetId) { ctx ->
                ctx.facade.resizeBoard(
                    boardSetId,
                    boardId,
                    p.int("rows").coerceIn(1, 12),
                    p.int("columns").coerceIn(1, 12),
                )
                val snap = ctx.facade.loadBoardSnapshot(boardId)
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                json.encodeToJsonElement(snap.toDesktopSnapshot())
            }
        }
        "screens.setStartPage" -> {
            val boardSetId = p.str("boardSetId")
            editScreenForSet(boardSetId) { ctx ->
                ctx.facade.setRootBoard(boardSetId, p.str("boardId"))
                json.encodeToJsonElement(listScreenSummaries(ctx))
            }
        }
        "screens.deletePage" -> {
            val boardSetId = p.str("boardSetId")
            editScreenForSet(boardSetId) { ctx ->
                ctx.facade.deleteBoard(boardSetId, p.str("boardId"))
                json.encodeToJsonElement(listScreenSummaries(ctx))
            }
        }
        "screens.setButtonProperty" -> {
            val boardId = p.str("boardId")
            editScreenForBoard(boardId) { ctx ->
                val screen = ctx.boardSets.listBoardSets().firstOrNull { boardId in it.boardIds }
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                if (screen.isLocked) throw NativeFailure(NativeFailureKind.Validation)
                val board = ctx.boards.getBoard(boardId) ?: throw NativeFailure(NativeFailureKind.NotFound)
                val button = board.buttons.firstOrNull { it.id == p.str("buttonId") }
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                // Edit the original OBF record. Snapshot labels, links and media are resolved for display.
                val value = p.str("value").trim()
                val updated = when (p.str("field")) {
                    "shape" -> button.withShape(ObfButtonShape.entries.firstOrNull { it.wireValue == value }
                        ?: throw NativeFailure(NativeFailureKind.Validation))
                    "language" -> button.copy(locale = value.ifEmpty { null })
                    "borderColor" -> button.copy(borderColor = value.ifEmpty { null })
                    else -> throw NativeFailure(NativeFailureKind.Validation)
                }
                ctx.boards.saveBoard(board.copy(buttons = board.buttons.map { if (it.id == button.id) updated else it }))
                ctx.facade.touchBoardSet(screen.id)
                val snap = ctx.facade.loadBoardSnapshot(boardId) ?: throw NativeFailure(NativeFailureKind.NotFound)
                json.encodeToJsonElement(snap.toDesktopSnapshot())
            }
        }
        "screens.setRecording" -> {
            val boardId = p.str("boardId")
            val buttonId = p.str("buttonId")
            editScreenForBoard(boardId) { ctx ->
                val set = ctx.boardSets.listBoardSets().first { boardId in it.boardIds || it.rootBoardId == boardId }
                require(!set.isLocked) { "editing_locked" }
                require("recording" in p)
                val recordingPath = savedRecording(p.str("recording"))
                if (screenEdit == null) {
                    store.setButtonRecording(set, boardId, buttonId, recordingPath)
                } else {
                    val board = ctx.boards.getBoard(boardId) ?: throw NativeFailure(NativeFailureKind.NotFound)
                    ctx.boards.saveBoard(store.applyButtonRecording(board, buttonId, recordingPath))
                    ctx.facade.touchBoardSet(set.id)
                }
                json.encodeToJsonElement(ctx.facade.loadBoardSnapshot(boardId)?.toDesktopSnapshot())
            }
        }
        "screens.upsertButton" -> {
            val boardId = p.str("boardId")
            editScreenForBoard(boardId) { ctx ->
                if (ctx.boardSets.listBoardSets().any { it.isLocked && boardId in it.boardIds }) {
                    throw IllegalArgumentException("screen_locked")
                }
                val row = p.int("row")
                val col = p.int("col")
                val actions = p["actions"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
                ctx.facade.upsertBoardCellButton(
                    boardId = boardId,
                    row = row,
                    col = col,
                    label = p.strOrNull("label"),
                    vocalization = p.strOrNull("vocalization")?.ifBlank { null },
                    backgroundColor = p.strOrNull("backgroundColor")?.ifBlank { null },
                    borderColor = p.strOrNull("borderColor")?.ifBlank { null },
                    linkedBoardId = p.strOrNull("linkedBoardId")?.ifBlank { null },
                    imageUrl = if (screenEdit == null) savedImageUrl(p.strOrNull("imageUrl")) else p.strOrNull("imageUrl"),
                    clearImage = p.bool("clearImage", false),
                    actions = actions,
                    wordType = p.strOrNull("wordType")?.ifBlank { null },
                    applyAppearance = p.bool("applyAppearance", true),
                    hidden = p.bool("hidden", false),
                    shape = p.strOrNull("shape")?.ifBlank { null },
                    language = p.strOrNull("language")?.ifBlank { null },
                    mathMode = p.bool("mathMode", false),
                )
                val reqRowSpan = p["rowSpan"]?.jsonPrimitive?.intOrNull
                val reqColSpan = p["columnSpan"]?.jsonPrimitive?.intOrNull
                if (reqRowSpan != null || reqColSpan != null) {
                    val curSnap = ctx.facade.loadBoardSnapshot(boardId)
                    val curField = curSnap?.fieldItems?.firstOrNull { it.row == row && it.column == col }
                    val targetRowSpan = (reqRowSpan ?: curField?.rowSpan ?: 1).coerceAtLeast(1)
                    val targetColSpan = (reqColSpan ?: curField?.columnSpan ?: 1).coerceAtLeast(1)
                    if (curField == null || curField.rowSpan != targetRowSpan || curField.columnSpan != targetColSpan) {
                        ctx.facade.resizeBoardField(boardId, row, col, targetRowSpan, targetColSpan)
                    }
                }
                val snap = ctx.facade.loadBoardSnapshot(boardId)
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                json.encodeToJsonElement(snap.toDesktopSnapshot())
            }
        }
        "screens.clearButton" -> {
            val boardId = p.str("boardId")
            editScreenForBoard(boardId) { ctx ->
                ctx.facade.clearBoardCellButton(boardId, p.int("row"), p.int("col"))
                val snap = ctx.facade.loadBoardSnapshot(boardId)
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                json.encodeToJsonElement(snap.toDesktopSnapshot())
            }
        }
        "screens.moveCell" -> {
            val boardId = p.str("boardId")
            editScreenForBoard(boardId) { ctx ->
                val moved = ctx.facade.moveBoardField(
                    boardId,
                    p.int("fromRow"),
                    p.int("fromCol"),
                    p.int("toRow"),
                    p.int("toCol"),
                )
                val snap = ctx.facade.loadBoardSnapshot(boardId)
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                buildJsonObject {
                    put("moved", moved)
                    put("snapshot", json.encodeToJsonElement(snap.toDesktopSnapshot()))
                }
            }
        }
        "screens.resizeCell" -> {
            val boardId = p.str("boardId")
            editScreenForBoard(boardId) { ctx ->
                ctx.facade.resizeBoardField(
                    boardId,
                    p.int("row"),
                    p.int("col"),
                    p.int("rowSpan").coerceAtLeast(1),
                    p.int("columnSpan").coerceAtLeast(1),
                )
                val snap = ctx.facade.loadBoardSnapshot(boardId)
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                json.encodeToJsonElement(snap.toDesktopSnapshot())
            }
        }
        "screens.toggleButtonHidden" -> {
            val boardSetId = p.str("boardSetId")
            val boardId = p.str("boardId")
            editScreenForSet(boardSetId) { ctx ->
                ctx.facade.toggleButtonHidden(boardSetId, boardId, p.str("buttonId"))
                val snap = ctx.facade.loadBoardSnapshot(boardId)
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                json.encodeToJsonElement(snap.toDesktopSnapshot())
            }
        }
        "screens.buttonVisibility" -> stateMutex.withLock {
            val boardSetId = p.str("boardSetId")
            val editor = screenEdit?.takeIf { it.ownsScreen(boardSetId) }?.facade() ?: boardsFacade
            buttonVisibility(p, editor)
        }
        "screens.setButtonsHidden" -> {
            val boardSetId = p.str("boardSetId")
            editScreenForSet(boardSetId) { ctx -> setButtonsHidden(p, ctx) }
        }
        "screens.wordFinder" -> {
            val boardSetId = p.str("boardSetId")
            val editor = stateMutex.withLock {
                screenEdit?.takeIf { it.ownsScreen(boardSetId) }?.facade() ?: boardsFacade
            }
            val matches = editor.findWords(
                boardSetId = boardSetId,
                query = p.str("query"),
                currentBoardId = p.strOrNull("currentBoardId"),
                includeHidden = p.bool("includeHidden", false),
            ).map { m ->
                LinuxWordFinderMatchDto(
                    targetBoardId = m.targetBoardId,
                    targetBoardName = m.targetBoardName,
                    buttonId = m.buttonId,
                    label = m.label,
                    vocalization = m.vocalization,
                    isHidden = m.isHidden,
                    startsFromRoot = m.startsFromRoot,
                    formattedPath = m.formattedPath,
                    steps = m.steps.map { s ->
                        LinuxWordFinderStepDto(
                            boardId = s.boardId,
                            boardName = s.boardName,
                            buttonId = s.buttonId,
                            buttonLabel = s.buttonLabel,
                            targetBoardId = s.targetBoardId,
                            isHidden = s.isHidden,
                        )
                    },
                )
            }
            json.encodeToJsonElement(matches)
        }
        // Heavy file/ZIP imports & exports run OUTSIDE stateMutex so communication is never blocked
        "screens.importFile" -> {
            stateMutex.withLock { requireEditingUnlocked() }
            val path = p.str("path")
            when (val res = boardImportService.importBoardSetFromPathResult(path)) {
                is BoardImportResult.Success -> {
                    store.rememberRecentFile(path)
                    stateMutex.withLock {
                        buildJsonObject {
                            put("boardSet", json.encodeToJsonElement(res.boardSet))
                            put("screens", json.encodeToJsonElement(listScreenSummaries()))
                            put("warnings", res.warnings.size)
                        }
                    }
                }
                is BoardImportResult.Failure -> throw IllegalArgumentException("Import failed: ${res.code.name}")
                BoardImportResult.Cancelled -> throw CancellationException("Import cancelled")
            }
        }
        "screens.exportObz" -> exportMutex.withLock {
            val id = p.str("boardSetId")
            val path = p.str("path")
            store.nextShareDestinationPath = path
            val res = boardsFacade.shareBoardSetAsObz(id)
            if (!res.isSuccess) throw NativeFailure(NativeFailureKind.Persistence)
            buildJsonObject {
                put("path", path)
                put("fileName", res.fileName.orEmpty())
            }
        }
        "screens.exportGridset" -> exportMutex.withLock {
            val id = p.str("boardSetId")
            val path = p.str("path")
            store.nextShareDestinationPath = path
            val res = boardsFacade.shareBoardSetAsGridset(id)
            if (!res.isSuccess) throw NativeFailure(NativeFailureKind.Persistence)
            buildJsonObject {
                put("path", path)
                put("fileName", res.fileName.orEmpty())
            }
        }
        "screens.previewSpeech" -> {
            val pages = boardsFacade.previewSpeech(
                name = p.str("name", "Speech"),
                text = p.str("text"),
                paragraphsPerPage = p.int("paragraphsPerPage", 4),
            ).map { page ->
                LinuxSpeechImportPageDto(
                    title = page.name,
                    paragraphs = page.paragraphs,
                )
            }
            json.encodeToJsonElement(pages)
        }
        "screens.importSpeech" -> {
            stateMutex.withLock { requireEditingUnlocked() }
            val created = boardsFacade.importSpeech(
                name = p.str("name"),
                text = p.str("text"),
                paragraphsPerPage = p.int("paragraphsPerPage", 4),
                previousLabel = p.str("previousLabel", "Previous"),
                nextLabel = p.str("nextLabel", "Next"),
            )
            stateMutex.withLock {
                buildJsonObject {
                    put("boardSet", json.encodeToJsonElement(created))
                    put("screens", json.encodeToJsonElement(listScreenSummaries()))
                }
            }
        }
        "screens.speechSource" -> stateMutex.withLock {
            requireEditingUnlocked()
            val source = boardsFacade.speechSource(p.str("boardSetId"))
            require(source != null) { "speech_not_editable" }
            buildJsonObject {
                put("name", source.name)
                put("text", source.text)
                put("paragraphsPerPage", source.paragraphsPerPage)
            }
        }
        "screens.updateSpeech" -> stateMutex.withLock {
            requireEditingUnlocked()
            val boardSetId = p.str("boardSetId")
            require(screenEdit?.ownsScreen(boardSetId) != true) { "screen_edit_active" }
            val result = boardsFacade.updateSpeech(
                id = boardSetId,
                edited = SpeechScreenSource(p.str("name"), p.str("text"), p.int("paragraphsPerPage", 4)),
                previousLabel = p.str("previousLabel", "Previous"),
                nextLabel = p.str("nextLabel", "Next"),
                allowLostButtons = p.bool("allowLostButtons", false),
            )
            require(result != SpeechUpdateResult.NotEditable) { "speech_not_editable" }
            buildJsonObject {
                put("lostButtons", (result as? SpeechUpdateResult.WouldLoseButtons)?.count ?: 0)
                put("screens", json.encodeToJsonElement(listScreenSummaries()))
            }
        }
        "screens.starterCatalog" -> {
            val items = StarterScreenLanguage.entries.flatMap { lang ->
                StarterScreenSize.entries.map { size ->
                    LinuxStarterCatalogItemDto(
                        cells = size.cells,
                        languageCode = lang.code,
                        title = "Core ${size.cells}×${size.cells} (${lang.name})",
                        subtitle = "${lang.name} core vocabulary with ARASAAC symbols",
                    )
                }
            }
            json.encodeToJsonElement(items)
        }
        "screens.starterPreview" -> {
            val preview = boardsFacade.previewStarterScreen(p.int("cells", 6), p.str("languageCode", "en"))
            json.encodeToJsonElement(
                LinuxStarterPreviewDto(
                    boardName = preview.board.name.orEmpty(),
                    pageCount = preview.pageCount,
                    wordCount = preview.wordCount,
                    rows = preview.board.grid?.rows ?: 0,
                    columns = preview.board.grid?.columns ?: 0,
                    cells = preview.cells.map { it.toDto(store) },
                    fieldItems = preview.fields.map {
                        LinuxBoardFieldDto(it.row, it.column, it.rowSpan, it.columnSpan, it.buttonId)
                    },
                ),
            )
        }
        "screens.starterInstall" -> {
            stateMutex.withLock { requireEditingUnlocked() }
            val installed = boardsFacade.installStarterScreen(p.int("cells", 6), p.str("languageCode", "en"))
            stateMutex.withLock {
                buildJsonObject {
                    put("boardSet", json.encodeToJsonElement(installed.boardSet))
                    put("missingSymbols", installed.missingSymbols)
                    put("screens", json.encodeToJsonElement(listScreenSummaries()))
                }
            }
        }
        "screens.printPages" -> stateMutex.withLock {
            val boardSetId = p.str("boardSetId")
            val locale = settingsFacade.getSettings().primaryLanguage
            val boardSet = store.getBoardSet(boardSetId)
            val boardList = boardSet?.boardIds?.mapNotNull { store.getBoard(it) } ?: emptyList()
            val snapsByBoardId = boardList.associate { b ->
                b.id to boardsFacade.loadBoardSnapshot(b.id)
            }
            val usedBoardIds = mutableSetOf<String>()
            val pages = boardsFacade.printedPages(boardSetId, locale).mapIndexed { pageIdx, page ->
                val matchedBoard = boardList.firstOrNull { b ->
                    b.id !in usedBoardIds && (b.name.orEmpty().equals(page.title, ignoreCase = true) ||
                        (b.grid?.rows == page.rows && b.grid?.columns == page.columns && page.title.contains(b.name.orEmpty(), ignoreCase = true)))
                } ?: boardList.getOrNull(pageIdx)?.takeIf { it.id !in usedBoardIds }
                if (matchedBoard != null) usedBoardIds += matchedBoard.id
                val snap = matchedBoard?.let { snapsByBoardId[it.id] }
                val cellImgByPos = snap?.cells?.associate { (it.row to it.col) to store.localImageUrl(it.imageUrl) }.orEmpty()
                LinuxPrintedPageDto(
                    boardId = matchedBoard?.id ?: page.number.toString(),
                    title = page.title,
                    rows = page.rows,
                    columns = page.columns,
                    cells = page.cells.map { f ->
                        LinuxPrintedCellDto(
                            row = f.row,
                            column = f.column,
                            rowSpan = f.rowSpan,
                            columnSpan = f.columnSpan,
                            label = f.label,
                            backgroundColor = f.backgroundColor,
                            borderColor = null,
                            isLink = f.opens != null,
                            imageUrl = cellImgByPos[f.row to f.column],
                        )
                    },
                )
            }
            json.encodeToJsonElement(pages)
        }
        // Pure layout and drag-placement maths, called while dragging or resizing, so they take no lock.
        "screens.gridLayout" -> json.encodeToJsonElement(
            linuxGridLayout(
                viewportWidth = p.double("width"),
                viewportHeight = p.double("height"),
                columns = p.int("columns", 1),
                rows = p.int("rows", 1),
                cellGapDp = p["cellGapDp"]?.jsonPrimitive?.intOrNull,
                outerMarginDp = p["outerMarginDp"]?.jsonPrimitive?.intOrNull,
            ),
        )
        "screens.previewMove" -> previewDragMove(p)
        "screens.previewResize" -> previewDragResize(p)
        "screens.settingsEditor" -> stateMutex.withLock {
            val boardSetId = p.str("boardSetId")
            val ctx = screenEdit?.takeIf { it.ownsScreen(boardSetId) }?.context()
                ?: EditReadContext(store, store, boardsFacade)
            json.encodeToJsonElement(
                boardSettingsEditor(boardSetId, p.str("boardId"), p.bool("forPage", false), ctx),
            )
        }
        "screens.updateSettings" -> {
            val boardSetId = p.str("boardSetId")
            val boardId = p.str("boardId")
            val forPage = p.bool("forPage", false)
            editScreenForSet(boardSetId) { ctx ->
                val set = ctx.boardSets.getBoardSet(boardSetId)?.takeIf { boardId in it.boardIds }
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                if (set.isLocked) throw IllegalArgumentException("screen_locked")
                val choices = p.boardSettingsChoices()
                requireCommunicationCue(set, boardId, forPage, choices, ctx.boards)
                val background = p["background"]?.let { element ->
                    if (!forPage) throw IllegalArgumentException("invalid_page_background")
                    element.jsonObject.pageBackgroundEdit()
                }
                // Settings this editor does not own keep their saved override.
                val kept = ctx.facade.boardSettingsDraft(boardSetId, boardId, forPage)
                ctx.facade.updateBoardSettings(
                    boardSetId = boardSetId,
                    boardId = boardId,
                    forPage = forPage,
                    showLabels = choices.showLabels,
                    showSymbols = choices.showSymbols,
                    labelAtTop = choices.labelAtTop,
                    showMessageBar = choices.showMessageBar,
                    showSpeakButton = kept.showSpeakButton,
                    messageBarEditable = choices.messageBarEditable,
                    activationBehavior = choices.activationBehavior,
                    returnBehavior = choices.returnBehavior,
                    cacheSpeech = if ("cacheSpeech" in p) choices.cacheSpeech else kept.cacheSpeech,
                    cellGapDp = choices.cellGapDp,
                    outerMarginDp = choices.outerMarginDp,
                )
                background?.let { applyPageBackground(boardSetId, boardId, it, ctx) }
                val snap = ctx.facade.loadBoardSnapshot(boardId)
                    ?: throw NativeFailure(NativeFailureKind.NotFound)
                buildJsonObject {
                    put("editor", json.encodeToJsonElement(boardSettingsEditor(boardSetId, boardId, forPage, ctx)))
                    put("snapshot", json.encodeToJsonElement(snap.toDesktopSnapshot()))
                }
            }
        }

        else -> dispatchServices(method, p)
    }

    private suspend fun dispatchServices(method: String, p: JsonObject): JsonElement = when (method) {
        // --- Pronunciation Dictionary ---
        "pronunciation.list" -> json.encodeToJsonElement(pronunciationFacade.list().entries)
        "pronunciation.add" -> {
            val res = pronunciationFacade.add(p.str("word"), p.str("phoneme"), p.str("alphabet", "alias"))
            if (!res.isSuccess) throw IllegalArgumentException("Word and pronunciation are required")
            json.encodeToJsonElement(pronunciationFacade.list().entries)
        }
        "pronunciation.delete" -> {
            pronunciationFacade.delete(p.str("word"))
            json.encodeToJsonElement(pronunciationFacade.list().entries)
        }

        // --- Symbols ---
        "symbols.search" -> {
            val res = symbolSearchFacade.search(
                query = p.str("query"),
                locale = p.str("locale", settingsFacade.getSettings().primaryLanguage),
                symbolPackage = p.str("package", "all"),
                prioritizeArasaac = p.bool("prioritizeArasaac", true),
            )
            buildJsonObject {
                put("status", res.status.name)
                put(
                    "symbols",
                    json.encodeToJsonElement(
                        res.symbols.map { LinuxSymbolDto(it.id, it.name, store.localImageUrl(it.imageUrl) ?: it.imageUrl, it.source) },
                    ),
                )
            }
        }

        "symbols.download" -> pictograms.start(p.str("locale"))
        "symbols.progress" -> pictograms.status()
        "symbols.cancel" -> pictograms.cancel()
        "symbols.cacheImage" -> {
            val url = p.str("url").trim()
            if (arasaacId(url) != null) {
                buildJsonObject { put("localUrl", pictograms.getCachedImagePath(url)) }
            } else if (!url.startsWith("https://")) {
                buildJsonObject { put("localUrl", url) }
            } else {
                val ext = when {
                    url.lowercase().contains(".svg") -> "svg"
                    url.lowercase().contains(".jpg") || url.lowercase().contains(".jpeg") -> "jpg"
                    url.lowercase().contains(".webp") -> "webp"
                    else -> "png"
                }
                val fileName = "sym-${stableHexDigest128(url)}.$ext"
                val dest = store.mediaDir / fileName
                if (!fileSystem.exists(dest)) {
                    val bytes = runCatching {
                        val resp = httpClient.get(url)
                        val declaredLen = resp.headers["Content-Length"]?.toLongOrNull()
                        if (resp.status.value in 200..299 && (declaredLen == null || declaredLen <= 5L * 1024 * 1024)) {
                            val b = resp.readRawBytes()
                            if (b.isNotEmpty() && b.size <= 5 * 1024 * 1024) b else null
                        } else null
                    }.getOrNull()
                    if (bytes != null) {
                        store.atomicWriteBytes(dest.toString(), bytes, ownerOnly = true)
                    }
                }
                val resolved = if (fileSystem.exists(dest)) dest.localFileUrl() else url
                buildJsonObject { put("localUrl", resolved) }
            }
        }

        // --- Access Controller (dwell / switch / rest mode) ---
        "selection.touchExit" -> selectionMutex.withLock {
            val settings = settingsStateManager.getCurrentSettings()
            val target = p.strOrNull("targetId")?.takeIf { it.isNotEmpty() }
            // Only the run-mode grid sends gestures. Recheck timing at release as settings update asynchronously.
            val effect = when {
                !touchExitIsActive(false, settings.holdToSelectMillis, settings.selectOnTouchDown, settings.selectOnTouchExit) ->
                    touchExit.cancel()
                p.str("phase") == "begin" -> touchExit.begin(target)
                p.str("phase") == "move" -> touchExit.move(target)
                p.str("phase") == "release" -> touchExit.release(target)
                else -> touchExit.cancel()
            }
            JsonPrimitive((effect as? TouchExitEffect.Activate)?.targetId ?: touchExit.state.activeTargetId.orEmpty())
        }
        // Returns whether a communication target may activate now. Kept off stateMutex so the UI
        // thread can ask synchronously before giving selection feedback.
        "selection.tryActivate" -> selectionMutex.withLock {
            JsonPrimitive(
                selectionDebouncer.tryActivate(
                    targetId = p.str("targetId").also { require(it.isNotBlank()) { "targetId is required" } },
                    nowMillis = p.long("nowMillis"),
                    debounceMillis = settingsStateManager.getCurrentSettings().selectionDebounceMillis,
                ),
            )
        }
        "access.entered" -> {
            accessController.targetEntered(p.str("targetId"), p.long("nowMillis"))
            json.encodeToJsonElement(accessDto())
        }
        "access.exited" -> {
            accessController.targetExited(p.str("targetId"), p.long("nowMillis"))
            json.encodeToJsonElement(accessDto())
        }
        "access.tick" -> {
            val dwell = settingsFacade.getSettings().dwellToSelectMillis
            val eff = accessController.tick(p.long("nowMillis"), dwell)
            json.encodeToJsonElement(accessDto(eff?.targetId))
        }
        "access.focused" -> {
            accessController.targetFocused(p.str("targetId"), p.long("nowMillis"))
            json.encodeToJsonElement(accessDto())
        }
        "access.blurred" -> {
            accessController.targetBlurred(p.str("targetId"), p.long("nowMillis"))
            json.encodeToJsonElement(accessDto())
        }
        "access.setPaused" -> {
            accessController.setPaused(p.bool("paused", false), p.long("nowMillis"))
            json.encodeToJsonElement(accessDto())
        }
        // Bindings are the saved ones, except that switch scanning supplies its fallback Select key.
        "access.keyDown" -> {
            val settings = settingsStateManager.getCurrentSettings()
            val effect = accessController.keyDown(
                key = p.str("key"),
                selectBinding = p.strOrNull("selectKey") ?: settings.selectKeyBinding,
                restModeBinding = settings.restModeKeyBinding,
                nowMillis = p.long("nowMillis"),
            )
            json.encodeToJsonElement(accessDto((effect as? AccessInputEffect.Activate)?.targetId))
        }
        "access.keyUp" -> {
            accessController.keyUp(p.str("key"), p.long("nowMillis"))
            json.encodeToJsonElement(accessDto())
        }
        "access.clearTransientInput" -> {
            accessController.clearTransientInput(p.long("nowMillis"))
            json.encodeToJsonElement(accessDto())
        }

        // --- KRunner Unified Instant Search ---
        "krunner.query" -> json.encodeToJsonElement(buildKRunnerMatches(p.str("query")))

        else -> when {
            method.startsWith("speech.") -> dispatchSpeech(method, p)
            method.startsWith("speechCache.") -> dispatchSpeechCache(method, p)
            method.startsWith("usageLog.") -> dispatchUsageLog(method, p)
            else -> dispatchSettings(method, p)
        }
    }

    /** Settings, Editing Access and backup calls, split from [dispatch] to stay within the JVM method size limit. */
    private suspend fun dispatchSettings(method: String, p: JsonObject): JsonElement = when (method) {
        // --- Settings & Editing Access ---
        "settings.get" -> stateMutex.withLock { json.encodeToJsonElement(settingsFacade.getSettings()) }
        "settings.update" -> stateMutex.withLock {
            val current = settingsFacade.getSettings()
            val updated = current.copy(
                primaryLanguage = p.strOrNull("primaryLanguage") ?: current.primaryLanguage,
                secondaryLanguage = p.strOrNull("secondaryLanguage") ?: current.secondaryLanguage,
                userName = p.strOrNull("userName") ?: current.userName,
                speechRate = p["speechRate"]?.jsonPrimitive?.floatOrNull?.coerceIn(0.5f, 2.0f) ?: current.speechRate,
                fontSizeScale = p["fontSizeScale"]?.jsonPrimitive?.floatOrNull?.coerceIn(0.75f, 2.00f) ?: current.fontSizeScale,
                buttonScale = p["buttonScale"]?.jsonPrimitive?.floatOrNull?.coerceIn(0.75f, 1.50f) ?: current.buttonScale,
                gridColumns = p["gridColumns"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 8) ?: current.gridColumns,
                showLabels = p["showLabels"]?.jsonPrimitive?.booleanOrNull ?: current.showLabels,
                showSymbols = p["showSymbols"]?.jsonPrimitive?.booleanOrNull ?: current.showSymbols,
                labelAtTop = p["labelAtTop"]?.jsonPrimitive?.booleanOrNull ?: current.labelAtTop,
                highContrastMode = p["highContrastMode"]?.jsonPrimitive?.booleanOrNull ?: current.highContrastMode,
                historyVisible = p["historyVisible"]?.jsonPrimitive?.booleanOrNull ?: current.historyVisible,
                likelyNextPageEnabled = p["likelyNextPageEnabled"]?.jsonPrimitive?.booleanOrNull ?: current.likelyNextPageEnabled,
                welcomeFlowCompleted = p["welcomeFlowCompleted"]?.jsonPrimitive?.booleanOrNull ?: current.welcomeFlowCompleted,
                welcomeFlowStarted = p["welcomeFlowStarted"]?.jsonPrimitive?.booleanOrNull ?: current.welcomeFlowStarted,
                startupMode = p["startupMode"]?.jsonPrimitive?.contentOrNull?.let { name ->
                    StartupMode.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
                } ?: current.startupMode,
                startupBoardSetId = resolveStartupBoardSetId(p, current.startupBoardSetId),
                dwellToSelectMillis = p["dwellToSelectMillis"]?.jsonPrimitive?.longOrNull?.coerceIn(0, 5_000) ?: current.dwellToSelectMillis,
                dwellRearmDelayMillis = p["dwellRearmDelayMillis"]?.jsonPrimitive?.longOrNull?.coerceIn(0, 500) ?: current.dwellRearmDelayMillis,
                pointerEmphasisStyle = p.strOrNull("pointerEmphasisStyle")?.let { name ->
                    PointerEmphasisStyle.entries.firstOrNull { it.name == name }
                } ?: current.pointerEmphasisStyle,
                pointerEmphasisScale = p["pointerEmphasisScale"]?.jsonPrimitive?.floatOrNull?.coerceIn(1f, 3f) ?: current.pointerEmphasisScale,
                selectOnTouchDown = p["selectOnTouchDown"]?.jsonPrimitive?.booleanOrNull
                    ?: if (p["selectOnTouchExit"]?.jsonPrimitive?.booleanOrNull == true) false else current.selectOnTouchDown,
                selectOnTouchExit = if (p["selectOnTouchDown"]?.jsonPrimitive?.booleanOrNull == true) false
                    else p["selectOnTouchExit"]?.jsonPrimitive?.booleanOrNull ?: current.selectOnTouchExit,
                holdToSelectMillis = p["holdToSelectMillis"]?.jsonPrimitive?.longOrNull?.coerceIn(0, 2_000) ?: current.holdToSelectMillis,
                selectionDebounceMillis = p["selectionDebounceMillis"]?.jsonPrimitive?.longOrNull?.coerceIn(0, 1_000) ?: current.selectionDebounceMillis,
                scanningEnabled = p["scanningEnabled"]?.jsonPrimitive?.booleanOrNull ?: current.scanningEnabled,
                scanAutoAdvanceSeconds = p["scanAutoAdvanceSeconds"]?.jsonPrimitive?.floatOrNull?.coerceIn(0.4f, 5.0f) ?: current.scanAutoAdvanceSeconds,
                selectKeyBinding = p.strOrNull("selectKeyBinding") ?: current.selectKeyBinding,
                restModeKeyBinding = p.strOrNull("restModeKeyBinding") ?: current.restModeKeyBinding,
                selectionHighlightMillis = p["selectionHighlightMillis"]?.jsonPrimitive?.longOrNull?.coerceIn(0, 2_000) ?: current.selectionHighlightMillis,
                selectionSoundEnabled = p["selectionSoundEnabled"]?.jsonPrimitive?.booleanOrNull ?: current.selectionSoundEnabled,
                boardShowMessageBar = p["boardShowMessageBar"]?.jsonPrimitive?.booleanOrNull ?: current.boardShowMessageBar,
                boardShowSpeakButton = p["boardShowSpeakButton"]?.jsonPrimitive?.booleanOrNull ?: current.boardShowSpeakButton,
                wordTypeColorScheme = p.strOrNull("wordTypeColorScheme")?.let { name ->
                    io.github.jdreioe.wingmate.domain.WordTypeColorScheme.entries.firstOrNull { it.name.equals(name, true) }
                } ?: current.wordTypeColorScheme,
                speechPolicy = p.strOrNull("speechPolicy")?.let { name ->
                    io.github.jdreioe.wingmate.domain.SpeechPolicy.entries.firstOrNull { it.name.equals(name, true) }
                } ?: current.speechPolicy,
            )
            store.update(updated)
            p["krunnerIncludeHistory"]?.jsonPrimitive?.booleanOrNull?.let { store.setKRunnerIncludeHistory(it) }
            settingsStateManager.applyLoadedSettings(updated)
            accessController.rearmDelayMillis = updated.dwellRearmDelayMillis
            json.encodeToJsonElement(updated)
        }
        "krunner.setIncludeHistory" -> stateMutex.withLock {
            val enabled = p.bool("enabled", false)
            store.setKRunnerIncludeHistory(enabled)
            JsonPrimitive(enabled)
        }
        "desktop.setHideToTrayOnClose" -> stateMutex.withLock {
            val enabled = p.bool("enabled", false)
            store.setHideToTrayOnClose(enabled)
            JsonPrimitive(enabled)
        }
        "desktop.setAuditoryScanningEnabled" -> stateMutex.withLock {
            val enabled = p.bool("enabled", false)
            store.setAuditoryScanningEnabled(enabled)
            JsonPrimitive(enabled)
        }
        "desktop.setDbusExternalControlEnabled" -> stateMutex.withLock {
            val enabled = p.bool("enabled", true)
            store.setDbusExternalControlEnabled(enabled)
            JsonPrimitive(enabled)
        }
        "editingAccess.status" -> stateMutex.withLock {
            editingAccess.refresh()
            if (!editingAccess.state.value.unlocked) editingUnlockedUntilMillis = 0L
            json.encodeToJsonElement(editingAccessDto())
        }
        // Run 120k-iteration PBKDF2 hashing OUTSIDE stateMutex so local typing/communication never stalls
        "editingAccess.setCode" -> {
            editingAccess.configure(p.str("code"))
            stateMutex.withLock {
                editingUnlockedUntilMillis = Clock.System.now().toEpochMilliseconds() + EDITING_UNLOCK_TIMEOUT_MS
                json.encodeToJsonElement(editingAccessDto())
            }
        }
        "editingAccess.unlock" -> {
            val ok = editingAccess.unlock(p.str("code"))
            stateMutex.withLock {
                if (ok) {
                    editingUnlockedUntilMillis = Clock.System.now().toEpochMilliseconds() + EDITING_UNLOCK_TIMEOUT_MS
                }
                buildJsonObject {
                    put("unlocked", ok)
                    put("state", json.encodeToJsonElement(editingAccessDto()))
                }
            }
        }
        "editingAccess.lock" -> stateMutex.withLock {
            editingAccess.lock()
            editingUnlockedUntilMillis = 0L
            json.encodeToJsonElement(editingAccessDto())
        }
        "editingAccess.clear" -> {
            val code = p.strOrNull("code")?.trim().orEmpty()
            require(code.isNotEmpty()) { "Current editing access PIN is required to disable PIN protection." }
            val ok = editingAccess.disable(code)
            if (!ok) throw IllegalArgumentException("Incorrect editing access code")
            stateMutex.withLock {
                editingUnlockedUntilMillis = 0L
                json.encodeToJsonElement(editingAccessDto())
            }
        }

        // --- Backup & Restore (run ZIP/file work outside stateMutex; atomic write preserves existing files) ---
        "backup.exportToFile" -> exportMutex.withLock {
            val path = p.str("path")
            store.flushSessionToDisk()
            val result = backupFacade.exportBackup()
            val bytes = result.content ?: throw NativeFailure(NativeFailureKind.Persistence)
            store.atomicWriteBytes(path, bytes, ownerOnly = true)
            buildJsonObject {
                put("path", path)
                put("bytes", bytes.size)
            }
        }
        "backup.restoreFromFile" -> exportMutex.withLock {
            stateMutex.withLock {
                requireEditingUnlocked()
                require(screenEdit == null) { "screen_edit_active" }
            }
            val path = p.str("path")
            val archivePath = path.toPath()
            require(fileSystem.exists(archivePath)) { "Backup file does not exist" }
            val header = runCatching { fileSystem.read(archivePath) { readByteArray(2) } }.getOrNull()
            require(header != null && header.size == 2 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()) {
                "Selected file is not a valid Wingmate backup archive"
            }
            // Allow restoring directly out of a corrupt-storage quarantine state (restoring blocks if restore fails)
            val prevStateCorrupt = store.stateCorruptBackupPath
            val prevSecretsCorrupt = store.secretsCorruptBackupPath
            store.unblockForRestore()
            val usageConsent = settingsFacade.getSettings().usageLoggingEnabled
            val res = try {
                backupFacade.restoreBackup(path)
            } catch (t: Throwable) {
                store.restoreCorruptBlockIfFailed(prevStateCorrupt, prevSecretsCorrupt)
                throw t
            }
            if (!res.isSuccess) {
                store.restoreCorruptBlockIfFailed(prevStateCorrupt, prevSecretsCorrupt)
                throw IllegalArgumentException(res.message ?: "Restore failed")
            }
            store.drives.forEach { koin.get<RemoteScreenSyncUseCase>().removeConnection(it.id) }
            store.setFolder(null)
            store.clearSeparateSessionFile()
            keepUsageConsent(usageConsent)
            stateMutex.withLock {
                localSpeechNotice = null
                sessionFacade.reloadAfterRestore()
                json.encodeToJsonElement(buildBootstrap())
            }
        }
        else -> throw IllegalArgumentException("Unknown method '$method'")
    }

    /** Generated speech only. History, recordings, symbols, credentials and Messages live elsewhere. */
    private suspend fun dispatchSpeechCache(method: String, p: JsonObject): JsonElement = when (method) {
        "speechCache.status" -> json.encodeToJsonElement(linuxSpeech.cache.usage())
        "speechCache.setLimit" -> {
            val limit = runCatching { json.decodeFromJsonElement(SpeechCacheLimit.serializer(), p.getValue("limit")) }
                .getOrElse { throw IllegalArgumentException("Unknown speech cache limit") }
            store.setSpeechCacheLimit(limit)
            linuxSpeech.cache.prune()
            json.encodeToJsonElement(linuxSpeech.cache.usage())
        }
        "speechCache.clear" -> json.encodeToJsonElement(linuxSpeech.cache.clear())
        else -> throw IllegalArgumentException("Unknown method '$method'")
    }

    private suspend fun speechStatePayload(voices: List<Voice>, selected: Voice?): JsonObject = buildJsonObject {
        put("settings", json.encodeToJsonElement(settingsFacade.getSettings()))
        put("speechConfigs", json.encodeToJsonElement(buildSpeechConfigs()))
        put("voices", json.encodeToJsonElement(voices))
        put("selectedVoice", json.encodeToJsonElement(selected))
    }

    private suspend fun dispatchSpeech(method: String, p: JsonObject): JsonElement = when (method) {
        "speech.setSystemVoices" -> stateMutex.withLock {
            val arr = p["voices"]?.jsonArray ?: emptyList()
            val built = mutableListOf<Voice>()
            arr.forEachIndexed { idx, el ->
                val obj = el.jsonObject
                val name = obj.str("name")
                val lang = obj.str("language", "en-US")
                if (name.isNotBlank()) {
                    built += Voice(
                        id = idx + 1,
                        name = name,
                        displayName = obj.str("displayName", name),
                        primaryLanguage = lang,
                        selectedLanguage = lang,
                        supportedLanguages = listOf(lang),
                        gender = obj.strOrNull("gender"),
                    )
                }
            }
            systemVoices = built
            json.encodeToJsonElement(listVoicesForActiveEngine())
        }
        "speech.listVoices" -> json.encodeToJsonElement(listVoicesForActiveEngine())
        "speech.selectedVoice" -> json.encodeToJsonElement(resolveActiveVoice())
        "speech.selectVoice" -> {
            val voice = json.decodeFromJsonElement(Voice.serializer(), p["voice"] ?: error("voice required"))
            val engine = settingsFacade.getSettings().ttsEngine
            if (engine == TtsEngine.SYSTEM) {
                store.saveSelected(voice)
                val current = settingsFacade.getSettings()
                val lang = voice.selectedLanguage.ifBlank { voice.primaryLanguage ?: current.primaryLanguage }
                settingsFacade.getSettings().let { s ->
                    store.update(s.copy(voice = voice.name ?: s.voice, primaryLanguage = lang))
                    settingsStateManager.applyLoadedSettings(store.get())
                }
            } else {
                speechFacade.selectVoiceAndMaybeUpdatePrimary(voice)
            }
            buildJsonObject {
                put("selectedVoice", json.encodeToJsonElement(resolveActiveVoice()))
                put("settings", json.encodeToJsonElement(settingsFacade.getSettings()))
            }
        }
        "speech.setEngine" -> {
            speechFacade.updateTtsEngineNamed(p.str("engine"))
            val engine = settingsFacade.getSettings().ttsEngine
            val voices = listVoicesForActiveEngine()
            speechStatePayload(voices, ensureSelectedVoiceForEngine(engine, voices))
        }
        "speech.refreshVoices" -> {
            val engine = settingsFacade.getSettings().ttsEngine
            val voices = when (engine) {
                TtsEngine.SYSTEM -> systemVoices.toList()
                TtsEngine.AZURE_USER_RESOURCE, TtsEngine.AZURE_MANAGED -> speechFacade.refreshVoicesFromAzure()
                TtsEngine.GOOGLE_CLOUD -> speechFacade.refreshVoicesFromGoogle()
                TtsEngine.ELEVENLABS -> speechFacade.refreshVoicesFromElevenLabs()
            }
            ensureSelectedVoiceForEngine(engine, voices)
            json.encodeToJsonElement(voices)
        }
        "speech.backupVoices" -> json.encodeToJsonElement(backupVoiceChoices())
        "speech.setBackupVoice" -> stateMutex.withLock {
            val updated = settingsFacade.getSettings().withBackupVoice(p.str("language"), p.str("name").ifBlank { null })
            store.update(updated)
            settingsStateManager.applyLoadedSettings(updated)
            json.encodeToJsonElement(backupVoiceChoices())
        }
        "speech.testBackupVoice" -> {
            val sample = SpeechSegment(p.str("text"), languageTag = p.str("language"))
            for (part in settingsWithInstalledBackupVoices().backupSpeech(listOf(sample), resolveActiveVoice())) {
                linuxSpeech.speakSegments(part.segments, part.voice, cacheAudio = false, engine = TtsEngine.SYSTEM, history = SpeechHistory.Skip)
            }
            JsonPrimitive(true)
        }
        "speech.getConfigs" -> json.encodeToJsonElement(buildSpeechConfigs())
        "speech.saveAzureConfig" -> {
            val endpoint = p.str("endpoint").trim()
            val subscriptionKey = p.str("subscriptionKey").trim()
            if (!speechFacade.isValidAzureSpeechEndpoint(endpoint)) {
                throw IllegalArgumentException("azure_invalid_endpoint")
            }
            if (subscriptionKey.isEmpty()) {
                throw IllegalArgumentException("azure_invalid_credentials")
            }
            val voices = try {
                AzureTtsClient.getVoices(httpClient, SpeechServiceConfig(endpoint, subscriptionKey))
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val msg = err.message.orEmpty()
                if (msg.contains("401") || msg.contains("403") || msg.contains("Unauthorized", ignoreCase = true) || msg.contains("Forbidden", ignoreCase = true)) {
                    throw IllegalArgumentException("azure_invalid_credentials")
                }
                throw NativeFailure(NativeFailureKind.Network)
            }
            if (voices.isEmpty()) {
                throw IllegalArgumentException("azure_invalid_credentials")
            }
            speechFacade.saveAzureSpeechConfig(endpoint, subscriptionKey)
            val preservedOtherProviders = store.getVoices().filterNot { it.resolvedProvider() == VoiceProvider.AZURE }
            store.saveVoices(preservedOtherProviders + voices)
            speechStatePayload(voices, ensureSelectedVoiceForEngine(TtsEngine.AZURE_USER_RESOURCE, voices))
        }
        "speech.clearAzureConfig" -> {
            store.clearSpeechConfig()
            if (settingsFacade.getSettings().ttsEngine == TtsEngine.AZURE_USER_RESOURCE) {
                speechFacade.updateTtsEngineNamed(TtsEngine.SYSTEM.name)
            }
            val engine = settingsFacade.getSettings().ttsEngine
            val voices = listVoicesForActiveEngine()
            speechStatePayload(voices, ensureSelectedVoiceForEngine(engine, voices))
        }
        "speech.saveGoogleConfig" -> {
            val voices = try {
                speechFacade.saveValidatedGoogleSpeechConfig(p.str("apiKey"))
            } catch (failure: NativeFailure) {
                if (failure.kind == NativeFailureKind.Validation) {
                    throw IllegalArgumentException("google_invalid_credentials")
                }
                throw failure
            }
            speechStatePayload(voices, ensureSelectedVoiceForEngine(TtsEngine.GOOGLE_CLOUD, voices))
        }
        "speech.clearGoogleConfig" -> {
            speechFacade.clearGoogleSpeechConfig()
            if (settingsFacade.getSettings().ttsEngine == TtsEngine.GOOGLE_CLOUD) {
                speechFacade.updateTtsEngineNamed(TtsEngine.SYSTEM.name)
            }
            val engine = settingsFacade.getSettings().ttsEngine
            val voices = listVoicesForActiveEngine()
            speechStatePayload(voices, ensureSelectedVoiceForEngine(engine, voices))
        }
        "speech.saveElevenLabsConfig" -> {
            val voices = try {
                speechFacade.saveValidatedElevenLabsSpeechConfig(p.str("apiKey"))
            } catch (failure: NativeFailure) {
                if (failure.kind == NativeFailureKind.Validation) {
                    throw IllegalArgumentException("elevenlabs_invalid_credentials")
                }
                throw failure
            }
            speechStatePayload(voices, ensureSelectedVoiceForEngine(TtsEngine.ELEVENLABS, voices))
        }
        "speech.clearElevenLabsConfig" -> {
            speechFacade.clearElevenLabsSpeechConfig()
            if (settingsFacade.getSettings().ttsEngine == TtsEngine.ELEVENLABS) {
                speechFacade.updateTtsEngineNamed(TtsEngine.SYSTEM.name)
            }
            val engine = settingsFacade.getSettings().ttsEngine
            val voices = listVoicesForActiveEngine()
            speechStatePayload(voices, ensureSelectedVoiceForEngine(engine, voices))
        }
        "speech.elevenLabsUsage" -> {
            val usage = speechFacade.loadElevenLabsSubscriptionUsage()
            if (usage == null) JsonPrimitive(null as String?)
            else json.encodeToJsonElement(
                LinuxElevenLabsUsageDto(
                    creditsUsed = usage.creditsUsed,
                    includedCredits = usage.includedCredits,
                    creditsRemaining = usage.creditsRemaining,
                    estimatedSpeechMinutesRemaining = usage.estimatedSpeechMinutesRemaining,
                    resetAtEpochSeconds = usage.resetAtEpochSeconds,
                ),
            )
        }
        "speech.designElevenLabsVoice" -> {
            val previews = speechFacade.designElevenLabsVoice(p.str("description")).map { prev ->
                val audioPath = saveBase64Preview(prev.id, prev.audioBase64, "audio/mpeg")
                LinuxVoicePreviewDto(
                    previewId = prev.id,
                    audioPath = audioPath,
                )
            }
            json.encodeToJsonElement(previews)
        }
        "speech.saveDesignedElevenLabsVoice" -> {
            speechFacade.saveDesignedElevenLabsVoice(
                name = p.str("name"),
                description = p.str("description"),
                previewId = p.str("previewId"),
            )
            val voices = runCatching { speechFacade.refreshVoicesFromElevenLabs() }.getOrDefault(emptyList())
            json.encodeToJsonElement(voices)
        }
        "speech.testVoice" -> {
            val sample = p.str("text", "Hello, this is my Wingmate voice.")
            val engine = settingsFacade.getSettings().ttsEngine
            speechService.speakWithoutHistory(sample, resolveActiveVoice(), cacheAudio = false, engine = engine)
            JsonPrimitive(true)
        }
        else -> throw IllegalArgumentException("Unknown method '$method'")
    }

    // The session snapshot is loaded on a background coroutine. Startup has to see it,
    // or a restart drops the active and held drafts.
    private suspend fun awaitSessionReady() {
        repeat(200) {
            if (sessionFacade.state().isLoaded) return
            delay(10)
        }
    }

    private suspend fun buildBootstrap(): LinuxBootstrapDto {
        awaitSessionReady()
        return LinuxBootstrapDto(
            session = sessionDto(),
            settings = settingsFacade.getSettings(),
            typing = buildTypingState(),
            screens = listScreenSummaries(),
            voices = listVoicesForActiveEngine(),
            selectedVoice = resolveActiveVoice(),
            speechConfigs = buildSpeechConfigs(),
            pronunciations = pronunciationFacade.list().entries,
            editingAccess = editingAccessDto(),
            recentFiles = store.recentFiles(),
            krunnerIncludeHistory = store.krunnerIncludeHistory(),
            hideToTrayOnClose = store.hideToTrayOnClose(),
            auditoryScanningEnabled = store.auditoryScanningEnabled(),
            dbusExternalControlEnabled = store.dbusExternalControlEnabled(),
            stateCorruptBackupPath = store.stateCorruptBackupPath,
            secretsCorruptBackupPath = store.secretsCorruptBackupPath,
        )
    }

    /** Start Page of the Screen that owns [boardId]; NotFound when no Screen holds it. */
    private suspend fun rootBoardIdOwning(boardId: String): String =
        boardsFacade.listBoardSets().firstOrNull { boardId in it.boardIds }?.rootBoardId
            ?: throw NativeFailure(NativeFailureKind.NotFound)

    /** Usage record calls: opt-in, local and independent of History. */
    private suspend fun dispatchUsageLog(method: String, p: JsonObject): JsonElement = when (method) {
        "usageLog.status" -> stateMutex.withLock { json.encodeToJsonElement(usageLogStatus()) }
        "usageLog.setEnabled" -> stateMutex.withLock {
            val enabled = p.bool("enabled", false)
            settingsFacade.updateUsageLoggingEnabled(enabled)
            settingsStateManager.applyLoadedSettings(settingsFacade.getSettings())
            if (!enabled) usageLogWriteFailed = false
            json.encodeToJsonElement(usageLogStatus())
        }
        "usageLog.clear" -> stateMutex.withLock {
            try {
                aacLogger.clear()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw NativeFailure(NativeFailureKind.Persistence)
            }
            usageLogWriteFailed = false
            json.encodeToJsonElement(usageLogStatus())
        }
        // Called once per Screen Button selection that composes or speaks content.
        "usageLog.recordButton" -> stateMutex.withLock {
            val pageId = p.str("pageId")
            val buttonId = p.str("buttonId")
            val button = store.getBoard(pageId)?.buttons?.firstOrNull { it.id == buttonId }
                ?: throw NativeFailure(NativeFailureKind.NotFound)
            val label = p.str("word").ifBlank { null } ?: button.label?.ifBlank { null } ?: button.vocalization.orEmpty()
            val result = recordUsage { recordButtonClick(label = label, boardId = pageId, buttonId = buttonId) }
            buildJsonObject { put("usageLog", result.name) }
        }
        else -> throw IllegalArgumentException("Unknown method '$method'")
    }

    /** Records one usage event; storage failures never block communication. */
    private suspend fun recordUsage(write: suspend AacLogger.() -> UsageLogWrite): UsageLogWrite {
        val result = aacLogger.write()
        when (result) {
            UsageLogWrite.Recorded -> usageLogWriteFailed = false
            UsageLogWrite.Failed -> usageLogWriteFailed = true
            UsageLogWrite.Disabled -> Unit
        }
        return result
    }

    /** Usage recording is consent on this device, so a restored backup never switches it on or off. */
    private suspend fun keepUsageConsent(enabled: Boolean) {
        if (settingsFacade.getSettings().usageLoggingEnabled == enabled) return
        settingsFacade.updateUsageLoggingEnabled(enabled)
        settingsStateManager.applyLoadedSettings(settingsFacade.getSettings())
    }

    private suspend fun recordSpokenMessage(text: String): UsageLogWrite =
        if (text.isBlank()) UsageLogWrite.Disabled else recordUsage { recordSentenceSpeak(text) }

    private suspend fun usageLogStatus(): LinuxUsageLogDto {
        val count = try {
            aacLogger.eventCount()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        return LinuxUsageLogDto(
            enabled = settingsFacade.getSettings().usageLoggingEnabled,
            eventCount = count,
            folder = usageLogDir.toString(),
            writeFailed = usageLogWriteFailed,
        )
    }

    private fun sessionDto(): LinuxSessionDto {
        val s = sessionFacade.state()
        return LinuxSessionDto(
            activeMessage = s.activeMessage,
            activeText = s.activeMessage.displayText,
            heldMessage = s.heldMessage,
            heldText = s.heldMessage?.displayText.orEmpty(),
            playback = if (speechService.isPaused()) "Paused" else if (speechService.isPlaying()) "Playing" else s.playback.name,
            notice = s.notice?.name ?: localSpeechNotice,
            isSaving = s.isSaving,
            isLoaded = s.isLoaded,
        )
    }

    // Immutable copies keep previous takes usable by other items, held Messages and History.
    private fun savedRecording(value: String): String? {
        if (value.isEmpty()) return null
        val bytes = Base64.decode(value)
        require(bytes.size in 46..(44 + 60 * 32000) && bytes.decodeToString(0, 4) == "RIFF" &&
            bytes.decodeToString(8, 12) == "WAVE" && bytes.decodeToString(36, 40) == "data")
        val path = store.mediaDir / "voice-${bytes.toByteString().sha256().hex()}.wav"
        if (!fileSystem.exists(path)) store.atomicWriteBytes(path.toString(), bytes, ownerOnly = true)
        return path.toString()
    }

    // A picked photo stays in the editor until Save. Reuse an identical private copy across tiles.
    private fun savedImageUrl(value: String?): String? {
        val url = value?.takeIf { it.isNotBlank() } ?: return null
        val prefix = "data:image/png;base64,"
        if (!url.startsWith(prefix)) return url
        val bytes = Base64.decode(url.removePrefix(prefix)).toByteString()
        val path = store.mediaDir / "photo-${bytes.sha256().hex()}.png"
        if (!fileSystem.exists(path)) store.atomicWriteBytes(path.toString(), bytes.toByteArray(), ownerOnly = true)
        return path.localFileUrl()
    }

    private suspend fun buildTypingState(): LinuxTypingStateDto {
        val all = phraseRepository.getAll()
        val folders = all.filter { it.isFolderPhrase() }
        val gridPhrases = all.filter { it.isGridPhrase() }
        val tray = runCatching { typingScreenFacade.tray() }.getOrNull()
        val settings = settingsFacade.getSettings()
        val history = if (settings.historyVisible) readHistoryPhrases(likelyNext = false).reversed() else emptyList()
        val likely = if (settings.historyVisible && settings.likelyNextPageEnabled) {
            readHistoryPhrases(likelyNext = true)
        } else emptyList()
        return LinuxTypingStateDto(
            phrases = gridPhrases.map { it.copy(imageUrl = store.localImageUrl(it.imageUrl)) },
            categories = folders.map { folder ->
                LinuxCategoryDto(
                    id = folder.id,
                    name = folder.text,
                    phraseCount = gridPhrases.count { it.parentId == folder.id },
                )
            },
            history = history,
            likelyNext = likely,
            gridColumns = tray?.gridColumns ?: settings.gridColumns,
            phraseColumns = tray?.phraseColumns ?: settings.gridColumns,
            activationBehavior = (tray?.activationBehavior ?: BoardActivationBehavior.SpeakOnly).name,
            actions = tray?.stripActions().orEmpty(),
        )
    }

    /**
     * A missing key keeps the saved Screen. Null or blank clears it.
     * The built-in Typing Screen is never a startup Screen.
     */
    private suspend fun resolveStartupBoardSetId(patch: JsonObject, current: String?): String? {
        if (!patch.containsKey("startupBoardSetId")) return current
        val id = patch["startupBoardSetId"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        if (id == TYPING_SCREEN_ID) return current
        if (store.getBoardSet(id)?.kind == ScreenKind.Typing) return current
        return id
    }

    private suspend fun requireScreenEditable(edit: ScreenEditSession) {
        requireEditingUnlocked()
        require(store.getBoardSet(edit.original.boardSet.id)?.isLocked == false) { "screen_locked" }
    }

    private suspend fun editScreenForSet(
        boardSetId: String,
        command: suspend (EditReadContext) -> JsonElement,
    ): JsonElement = stateMutex.withLock {
        val edit = screenEdit
        if (edit == null) {
            requireEditingUnlocked()
            return@withLock command(EditReadContext(store, store, boardsFacade))
        }
        require(edit.ownsScreen(boardSetId)) { "screen_edit_active" }
        requireScreenEditable(edit)
        val result = edit.edit(command)
        buildJsonObject {
            put("editResult", result)
            put("canUndo", edit.canUndo)
        }
    }

    private suspend fun editScreenForBoard(
        boardId: String,
        command: suspend (EditReadContext) -> JsonElement,
    ): JsonElement = stateMutex.withLock {
        val edit = screenEdit
        if (edit == null) {
            requireEditingUnlocked()
            return@withLock command(EditReadContext(store, store, boardsFacade))
        }
        require(edit.ownsBoard(boardId)) { "screen_edit_active" }
        requireScreenEditable(edit)
        val result = edit.edit(command)
        buildJsonObject {
            put("editResult", result)
            put("canUndo", edit.canUndo)
        }
    }

    private suspend fun listScreenSummaries(edit: ScreenEditSession? = null): List<LinuxScreenSummaryDto> {
        val draftSet = edit?.boardSet()
        return boardsFacade.listBoardSets().map { saved ->
            val set = draftSet?.takeIf { it.id == saved.id } ?: saved
            val pages = set.boardIds.mapNotNull { boardId ->
                val board = (if (set === draftSet) edit.board(boardId) else store.getBoard(boardId))
                    ?: return@mapNotNull null
                LinuxPageSummaryDto(
                    id = board.id,
                    name = board.name.orEmpty(),
                    rows = board.grid?.rows ?: 0,
                    columns = board.grid?.columns ?: 0,
                    isRoot = board.id == set.rootBoardId,
                )
            }
            LinuxScreenSummaryDto(
                boardSet = set.copy(remoteLink = null),
                syncConflict = set.remoteLink?.hasConflict == true,
                pageCount = pages.size,
                pages = pages,
                isSpeech = (if (set === draftSet) edit.board(set.rootBoardId) else store.getBoard(set.rootBoardId))
                    ?.let(SpeechScreenEdit::isSpeechPage) == true,
            )
        }
    }

    private suspend fun listScreenSummaries(ctx: EditReadContext): List<LinuxScreenSummaryDto> {
        val draftSet = if (ctx.boardSets === store) null else ctx.boardSets.listBoardSets().singleOrNull()
        return boardsFacade.listBoardSets().map { saved ->
            val set = draftSet?.takeIf { it.id == saved.id } ?: saved
            val pages = set.boardIds.mapNotNull { boardId ->
                val board = (if (set === draftSet) ctx.boards.getBoard(boardId) else store.getBoard(boardId))
                    ?: return@mapNotNull null
                LinuxPageSummaryDto(
                    id = board.id,
                    name = board.name.orEmpty(),
                    rows = board.grid?.rows ?: 0,
                    columns = board.grid?.columns ?: 0,
                    isRoot = board.id == set.rootBoardId,
                )
            }
            LinuxScreenSummaryDto(
                boardSet = set.copy(remoteLink = null),
                syncConflict = set.remoteLink?.hasConflict == true,
                pageCount = pages.size,
                pages = pages,
                isSpeech = (if (set === draftSet) ctx.boards else store).getBoard(set.rootBoardId)
                    ?.let(SpeechScreenEdit::isSpeechPage) == true,
            )
        }
    }

    private suspend fun listVoicesForActiveEngine(): List<Voice> {
        val engine = settingsFacade.getSettings().ttsEngine
        return if (engine == TtsEngine.SYSTEM) systemVoices.toList() else speechFacade.listVoices()
    }

    private fun voiceMatchesEngine(voice: Voice, engine: TtsEngine): Boolean = when (engine) {
        TtsEngine.SYSTEM -> voice.provider == null && (systemVoices.isEmpty() || systemVoices.any { it.name == voice.name })
        TtsEngine.AZURE_USER_RESOURCE, TtsEngine.AZURE_MANAGED -> voice.resolvedProvider() == VoiceProvider.AZURE
        TtsEngine.GOOGLE_CLOUD -> voice.resolvedProvider() == VoiceProvider.GOOGLE
        TtsEngine.ELEVENLABS -> voice.resolvedProvider() == VoiceProvider.ELEVENLABS
    }

    private fun canKeepVoice(selected: Voice, engine: TtsEngine, available: List<Voice>): Boolean =
        voiceMatchesEngine(selected, engine) && (
            available.isEmpty() || available.any { it.name == selected.name } ||
                // Chosen before Wingmate only offered Chirp 3 HD. It still speaks.
                (engine == TtsEngine.GOOGLE_CLOUD && selected.resolvedGoogleModel() != GoogleVoiceModel.CHIRP_3_HD)
            )

    private fun pickPreferredVoice(voices: List<Voice>, primaryLanguage: String): Voice? {
        if (voices.isEmpty()) return null
        val target = primaryLanguage.trim().lowercase()
        val baseLang = target.substringBefore('-').substringBefore('_')
        return voices.firstOrNull { v ->
            v.selectedLanguage.equals(target, ignoreCase = true) ||
                v.primaryLanguage.equals(target, ignoreCase = true) ||
                v.supportedLanguages?.any { it.equals(target, ignoreCase = true) } == true
        } ?: voices.firstOrNull { v ->
            baseLang.isNotEmpty() && (
                v.selectedLanguage.lowercase().startsWith("$baseLang-") ||
                    v.primaryLanguage?.lowercase()?.startsWith("$baseLang-") == true ||
                    v.primaryLanguage?.equals(baseLang, ignoreCase = true) == true ||
                    v.supportedLanguages?.any { it.lowercase().startsWith("$baseLang-") || it.equals(baseLang, ignoreCase = true) } == true
                )
        } ?: voices.first()
    }

    private suspend fun ensureSelectedVoiceForEngine(engine: TtsEngine, availableVoices: List<Voice>): Voice? {
        val selected = speechFacade.selectedVoice()
        if (selected != null && canKeepVoice(selected, engine, availableVoices)) return selected
        val chosen = pickPreferredVoice(availableVoices, settingsFacade.getSettings().primaryLanguage) ?: return null
        store.saveSelected(chosen)
        return chosen
    }

    private suspend fun resolveActiveVoice(): Voice? {
        val engine = settingsFacade.getSettings().ttsEngine
        val available = listVoicesForActiveEngine()
        val selected = speechFacade.selectedVoice()
        if (selected != null && canKeepVoice(selected, engine, available)) return selected
        return pickPreferredVoice(available, settingsFacade.getSettings().primaryLanguage)
    }

    private suspend fun buildSpeechConfigs(): LinuxSpeechConfigsDto {
        val azure = speechFacade.getSpeechConfig()
        val google = speechFacade.getGoogleSpeechConfig()
        val el = speechFacade.getElevenLabsSpeechConfig()
        return LinuxSpeechConfigsDto(
            azureEndpoint = azure.endpoint,
            azureConfigured = azure.credentialConfigured,
            googleConfigured = google.credentialConfigured,
            elevenLabsConfigured = el.credentialConfigured,
            activeEngine = settingsFacade.getSettings().ttsEngine.name,
        )
    }

    private fun editingAccessDto(): LinuxEditingAccessDto {
        val s = editingAccess.state.value
        return LinuxEditingAccessDto(
            enabled = s.enabled,
            unlocked = s.unlocked,
            supported = s.supported,
            failedAttempts = s.failedAttempts,
            retryNotBeforeMillis = s.retryNotBeforeMillis,
            unlockedExpiresAtMillis = if (s.enabled && s.unlocked) editingUnlockedUntilMillis else 0L,
        )
    }

    private suspend fun requireEditableScreen(boardId: String): ObfBoardSet {
        requireEditingUnlocked()
        val screen = store.listBoardSets().firstOrNull { boardId in it.boardIds }
            ?: throw NativeFailure(NativeFailureKind.NotFound)
        if (screen.isLocked) throw NativeFailure(NativeFailureKind.Validation)
        return screen
    }

    /** Reads one inheritance level and what `inherit` currently resolves to there. */
    private suspend fun boardSettingsEditor(
        boardSetId: String,
        boardId: String,
        forPage: Boolean,
        ctx: EditReadContext = EditReadContext(store, store, boardsFacade),
    ): LinuxBoardSettingsEditorDto {
        val set = ctx.boardSets.getBoardSet(boardSetId)?.takeIf { boardId in it.boardIds }
            ?: throw NativeFailure(NativeFailureKind.NotFound)
        val board = ctx.boards.getBoard(boardId) ?: throw NativeFailure(NativeFailureKind.NotFound)
        val draft = ctx.facade.boardSettingsDraft(boardSetId, boardId, forPage)
        val inherited = resolveWithAppDefaults(screen = if (forPage) set.screenSettings else BoardSettingsOverrides())
        return LinuxBoardSettingsEditorDto(
            forPage = forPage,
            boardSetId = boardSetId,
            boardId = boardId,
            screenName = set.name,
            pageName = board.name.orEmpty(),
            isLocked = set.isLocked,
            choices = LinuxBoardSettingsChoicesDto(
                cacheSpeech = draft.cacheSpeech,
                showLabels = draft.showLabels,
                showSymbols = draft.showSymbols,
                labelAtTop = draft.labelAtTop,
                showMessageBar = draft.showMessageBar,
                messageBarEditable = draft.messageBarEditable,
                activationBehavior = draft.activationBehavior,
                returnBehavior = draft.returnBehavior,
                cellGapDp = draft.cellGapDp,
                outerMarginDp = draft.outerMarginDp,
            ),
            inheritedCacheSpeech = inherited.cacheSpeech,
            inherited = LinuxResolvedBoardSettingsDto(
                showLabels = inherited.showLabels,
                showSymbols = inherited.showSymbols,
                labelAtTop = inherited.labelAtTop,
                showMessageBar = inherited.showMessageBar,
                showSpeakButton = inherited.showSpeakButton,
                messageBarEditable = inherited.messageBarEditable,
                activationBehavior = inherited.activationBehavior.name,
                returnBehavior = inherited.returnBehavior.name,
                speechPolicy = inherited.speechPolicy?.name,
                messageBarActions = inherited.messageBarActions.map { it.name },
                cellGapDp = inherited.cellGapDp ?: LINUX_DEFAULT_CELL_GAP_DP,
                outerMarginDp = inherited.outerMarginDp ?: LINUX_DEFAULT_OUTER_MARGIN_DP,
            ),
            background = if (forPage) pageBackgroundOf(board) else null,
            maxCellGapDp = MAX_KEYGUARD_CELL_GAP_DP,
            maxOuterMarginDp = MAX_KEYGUARD_OUTER_MARGIN_DP,
        )
    }

    private fun io.github.jdreioe.wingmate.application.IosBoardSnapshot.toDesktopSnapshot() =
        toDto(store, pageBackgroundOf(board))

    /** The Page's background with its image resolved to a URL Qt can draw, including media an OBZ import stored. */
    private fun pageBackgroundOf(board: ObfBoard): LinuxPageBackgroundDto {
        val background = board.backgroundImage
        val image = background?.let { bg -> board.images.firstOrNull { it.id == bg.imageId } }
        val url = image?.let { boardsFacade.backgroundImageUrl(board) ?: it.path?.let(store::privateFileUrl) }
        return LinuxPageBackgroundDto(
            color = board.backgroundColor?.let(::displayHexColor),
            imageUrl = url,
            fit = background?.fit?.name ?: PageBackgroundFit.Fill.name,
        )
    }

    /** Writes a validated background edit through the shared `BoardsFacade` operations, skipping what did not change. */
    private suspend fun applyPageBackground(
        boardSetId: String,
        boardId: String,
        edit: PageBackgroundEdit,
        ctx: EditReadContext = EditReadContext(store, store, boardsFacade),
    ) {
        val board = ctx.boards.getBoard(boardId) ?: throw NativeFailure(NativeFailureKind.NotFound)
        val saved = board.backgroundImage
        when (val image = edit.image) {
            PageBackgroundImageEdit.Keep -> if (saved != null && saved.fit != edit.fit) {
                // Re-attach the stored image entry so imported media keeps its archive path.
                val entry = board.images.first { it.id == saved.imageId }
                ctx.boards.saveBoard(board.withBackgroundImage(entry, edit.fit))
                ctx.facade.touchBoardSet(boardSetId)
            }
            PageBackgroundImageEdit.Remove -> if (saved != null) {
                ctx.facade.setBoardBackgroundImage(boardSetId, boardId, null, edit.fit.name)
            }
            is PageBackgroundImageEdit.Replace -> ctx.facade.setBoardBackgroundImage(
                boardSetId,
                boardId,
                if (screenEdit == null) savedImageUrl(image.pngDataUrl) else image.pngDataUrl,
                edit.fit.name,
            )
        }
        val color = edit.color
        if (color is PageBackgroundColorEdit.Set && color.hex != board.backgroundColor) {
            ctx.facade.setBoardBackgroundColor(boardSetId, boardId, color.hex)
        }
    }

    private suspend fun resolveWithAppDefaults(
        screen: BoardSettingsOverrides,
        page: BoardSettingsOverrides = BoardSettingsOverrides(),
    ): ResolvedBoardSettings {
        val app = settingsFacade.getSettings()
        return resolveBoardSettings(
            appShowLabels = app.showLabels,
            appShowSymbols = app.showSymbols,
            appLabelAtTop = app.labelAtTop,
            appShowMessageBar = app.boardShowMessageBar,
            appShowSpeakButton = app.boardShowSpeakButton,
            appMessageBarEditable = app.boardMessageBarEditable,
            appActivationBehavior = app.boardActivationBehavior,
            appReturnBehavior = app.boardReturnBehavior,
            screen = screen,
            page = page,
        )
    }

    /**
     * Rejects a save that would leave a Page with neither labels nor symbols. A Screen edit is
     * checked against every Page, because Pages that inherit a choice pick up the new value.
     */
    private suspend fun requireCommunicationCue(
        set: ObfBoardSet,
        boardId: String,
        forPage: Boolean,
        choices: LinuxBoardSettingsChoicesDto,
        boards: BoardRepository = store,
    ) {
        val app = settingsFacade.getSettings()
        val edited = BoardSettingsOverrides(
            showLabels = choices.showLabels.toOverride(),
            showSymbols = choices.showSymbols.toOverride(),
        )
        val affected = if (forPage) listOf(boardId) else set.boardIds
        val unusable = affected.any { id ->
            val (screen, page) = if (forPage) {
                set.screenSettings to edited
            } else {
                edited to (boards.getBoard(id)?.pageSettingsOverrides() ?: BoardSettingsOverrides())
            }
            val showLabels = page.showLabels ?: screen.showLabels ?: app.showLabels
            val showSymbols = page.showSymbols ?: screen.showSymbols ?: app.showSymbols
            !showLabels && !showSymbols
        }
        if (unusable) throw IllegalArgumentException("no_communication_cue")
    }

    /** Button and hidden-Button counts for the Page and its Screen, shown before a bulk visibility change. */
    private suspend fun buttonVisibility(p: JsonObject, editor: BoardsFacade = boardsFacade): JsonElement {
        val summary = editor.buttonVisibilitySummary(p.str("boardSetId"), p.str("boardId"))
        return buildJsonObject {
            put("pageButtons", summary.pageButtons)
            put("pageHidden", summary.pageHidden)
            put("screenPages", summary.screenPages)
            put("screenButtons", summary.screenButtons)
            put("screenHidden", summary.screenHidden)
        }
    }

    /**
     * Hides or reveals every Button on one Page (`scope` "page") or on every Page of the Screen
     * ("screen") through the shared operation, then returns the refreshed Page `boardId`.
     */
    private suspend fun setButtonsHidden(p: JsonObject, ctx: EditReadContext = EditReadContext(store, store, boardsFacade)): JsonElement {
        val boardSetId = p.str("boardSetId")
        val boardId = p.str("boardId")
        val hidden = p["hidden"]?.jsonPrimitive?.booleanOrNull
            ?: throw IllegalArgumentException("Choose whether to hide or reveal Buttons")
        val set = ctx.boardSets.getBoardSet(boardSetId)?.takeIf { boardId in it.boardIds }
            ?: throw NativeFailure(NativeFailureKind.NotFound)
        if (set.isLocked) throw IllegalArgumentException("screen_locked")
        when (p.str("scope")) {
            "page" -> ctx.facade.setPageButtonsHidden(boardSetId, boardId, hidden)
            "screen" -> ctx.facade.setScreenButtonsHidden(boardSetId, hidden)
            else -> throw IllegalArgumentException("Choose a Page or Screen scope")
        }
        val snap = ctx.facade.loadBoardSnapshot(boardId) ?: throw NativeFailure(NativeFailureKind.NotFound)
        return json.encodeToJsonElement(snap.toDesktopSnapshot())
    }

    private suspend fun requireEditingUnlocked() {
        if (editingAccess.requiresUnlock()) {
            editingUnlockedUntilMillis = 0L
            throw IllegalArgumentException("editing_locked")
        }
    }

    /** Reads a Screen's saved Message bar actions and what its defaults resolve to. */
    private suspend fun messageBarActionsEditor(
        boardSetId: String,
        boardSets: BoardSetRepository = store,
        boards: BoardRepository = store,
    ): LinuxMessageBarActionsEditorDto {
        val set = boardSets.getBoardSet(boardSetId) ?: throw NativeFailure(NativeFailureKind.NotFound)
        val app = settingsFacade.getSettings()
        // Defaults come from the speak setting, including a Screen's own legacy override.
        val defaults = resolveBoardSettings(
            appShowLabels = app.showLabels,
            appShowSymbols = app.showSymbols,
            appLabelAtTop = app.labelAtTop,
            appShowSpeakButton = app.boardShowSpeakButton,
            screen = set.screenSettings.copy(messageBarActions = null),
        ).messageBarActions
        return LinuxMessageBarActionsEditorDto(
            boardSetId = set.id,
            screenName = set.name,
            isLocked = set.isLocked,
            actions = set.screenSettings.messageBarActions?.map { it.name },
            defaultActions = defaults.map { it.name },
            pagesWithOwnActions = set.boardIds
                .mapNotNull { boards.getBoard(it) }
                .filter { it.pageSettingsOverrides().messageBarActions != null }
                .map { it.name.orEmpty() },
        )
    }

    /** Pure grid construction from snapshot fields for lock-free drag-and-resize placement previews. */
    private fun gridFromFields(p: JsonObject): ObfGrid {
        val rows = p.int("rows", 1).coerceAtLeast(1)
        val cols = p.int("columns", 1).coerceAtLeast(1)
        val matrix = MutableList(rows) { MutableList<String?>(cols) { null } }
        val fields = p["fields"]?.jsonArray.orEmpty()
        for (item in fields) {
            val obj = item.jsonObject
            val buttonId = obj.strOrNull("buttonId")?.takeIf { it.isNotBlank() } ?: continue
            val r = obj.int("row", -1)
            val c = obj.int("column", -1)
            val rSpan = obj.int("rowSpan", 1).coerceAtLeast(1)
            val cSpan = obj.int("columnSpan", 1).coerceAtLeast(1)
            for (rr in r until (r + rSpan)) {
                if (rr !in 0 until rows) continue
                for (cc in c until (c + cSpan)) {
                    if (cc !in 0 until cols) continue
                    matrix[rr][cc] = buttonId
                }
            }
        }
        return ObfGrid(rows = rows, columns = cols, order = matrix)
    }

    private fun previewDragMove(p: JsonObject): JsonObject {
        val grid = gridFromFields(p)
        val fromRow = p.int("fromRow", -1)
        val fromCol = p.int("fromCol", -1)
        val toRow = p.int("toRow", -1)
        val toCol = p.int("toCol", -1)
        val sourceField = grid.fieldItems().firstOrNull {
            it.buttonId != null &&
                fromRow in it.row until (it.row + it.rowSpan) &&
                fromCol in it.column until (it.column + it.columnSpan)
        }
        if (sourceField == null || sourceField.buttonId == null) {
            return buildJsonObject {
                put("valid", false)
                put("moved", false)
                put("reason", "empty")
            }
        }
        val sourceId = sourceField.buttonId!!
        val outOfBounds = toRow < 0 || toCol < 0 ||
            toRow + sourceField.rowSpan > grid.rows ||
            toCol + sourceField.columnSpan > grid.columns
        val next = grid.moveOrSwapField(sourceField.row, sourceField.column, toRow, toCol)
        if (next == null) {
            return buildJsonObject {
                put("valid", false)
                put("moved", false)
                put("row", toRow.coerceIn(0, (grid.rows - 1).coerceAtLeast(0)))
                put("column", toCol.coerceIn(0, (grid.columns - 1).coerceAtLeast(0)))
                put("rowSpan", sourceField.rowSpan)
                put("columnSpan", sourceField.columnSpan)
                put("reason", if (outOfBounds) "bounds" else "occupied")
            }
        }
        val placed = next.fieldItems().firstOrNull { it.buttonId == sourceId } ?: sourceField
        val moved = placed.row != sourceField.row || placed.column != sourceField.column
        val targetId = grid.order.getOrNull(toRow)?.getOrNull(toCol)
        return buildJsonObject {
            put("valid", true)
            put("moved", moved)
            put("swapped", moved && targetId != null && targetId != sourceId)
            put("row", placed.row)
            put("column", placed.column)
            put("rowSpan", placed.rowSpan)
            put("columnSpan", placed.columnSpan)
            put("reason", "")
        }
    }

    private fun previewDragResize(p: JsonObject): JsonObject {
        val grid = gridFromFields(p)
        val row = p.int("row", -1)
        val col = p.int("col", -1)
        val rowSpan = p.int("rowSpan", 1).coerceAtLeast(1)
        val colSpan = p.int("columnSpan", 1).coerceAtLeast(1)
        val sourceField = grid.fieldItems().firstOrNull {
            it.buttonId != null && it.row == row && it.column == col
        }
        if (sourceField == null || sourceField.buttonId == null) {
            return buildJsonObject {
                put("valid", false)
                put("changed", false)
                put("reason", "empty")
            }
        }
        val outOfBounds = row < 0 || col < 0 || row + rowSpan > grid.rows || col + colSpan > grid.columns
        val next = grid.withFieldSpan(row, col, sourceField.buttonId!!, rowSpan, colSpan)
        return buildJsonObject {
            put("valid", next != null)
            put("changed", next != null && (rowSpan != sourceField.rowSpan || colSpan != sourceField.columnSpan))
            put("row", row)
            put("column", col)
            put("rowSpan", rowSpan)
            put("columnSpan", colSpan)
            put("reason", when {
                next != null -> ""
                outOfBounds -> "bounds"
                else -> "occupied"
            })
        }
    }

    /** A deleted Phrase with the ids that preceded it, so Undo restores its order after later edits. */
    private class DeletedPhrase(val phrase: Phrase, val precedingIds: List<String>)

    private data class PlaybackPart(
        val text: String,
        val pauseDurationMs: Long = 0,
        val languageTag: String? = null,
        val recordingPath: String? = null,
    ) {
        fun speech() = SpeechSegment(text, pauseDurationMs, languageTag)
    }

    private fun buildSpeechSegments(message: Message): List<PlaybackPart> {
        // Language spans and per-part languages stay separate. A recording stands in for its part
        // and is spoken only if playback fails. Pause shorthand stays in the text for the engine.
        val result = mutableListOf<PlaybackPart>()
        message.visitSpeech(
            available = { _ -> true },
            speech = { segments ->
                segments.forEach { segment ->
                    result += PlaybackPart(segment.text, segment.pauseDurationMs, segment.languageTag)
                }
            },
            recording = { path ->
                val part = message.parts.firstOrNull { it.recordingPath == path }
                val spoken = part?.let { it.spokenText.ifBlank { it.displayText }.trim() }.orEmpty()
                result += PlaybackPart(
                    text = spoken,
                    languageTag = part?.languageTag?.trim()?.ifBlank { null },
                    recordingPath = path,
                )
            },
        )
        return result
    }

    // Retry only the failed text, never an already queued recording. Mixed Messages get one History entry.
    private suspend fun playMessage(parts: List<PlaybackPart>, voice: Voice?, cacheAudio: Boolean, history: SpeechHistory) {
        if (parts.none { it.recordingPath != null }) {
            return speakWithSystemFallback(parts.map { it.speech() }, voice, cacheAudio, history)
        }
        val single = parts.size == 1
        val decision = if (single) history else SpeechHistory.Skip
        for (part in parts) {
            val path = part.recordingPath
            if (path == null || !linuxSpeech.playRecording(path, part.text, voice, decision)) {
                speakWithSystemFallback(listOf(part.speech()), voice, cacheAudio, decision)
            }
        }
        if (!single) linuxSpeech.recordMessage(parts.joinToString(" ") { it.text }, voice, history)
        if (history is SpeechHistory.Record && history.visibleInHistory) predictionService.refresh()
    }

    /** Captures whether speech requested now may appear in History once it finishes. */
    private suspend fun requestHistory(): SpeechHistory.Record =
        SpeechHistory.Record(visibleInHistory = settingsFacade.getSettings().historyVisible)

    /**
     * Speaks [segments] on the active engine and retries on the chosen backup voices when a cloud engine fails.
     * Both attempts share the request-time [history] decision, so fallback never changes visibility.
     */
    private suspend fun speakWithSystemFallback(
        segments: List<SpeechSegment>,
        voice: Voice?,
        cacheAudio: Boolean,
        history: SpeechHistory,
    ) {
        val engine = settingsFacade.getSettings().ttsEngine
        try {
            linuxSpeech.speakSegments(segments, voice, cacheAudio, engine, history)
            localSpeechNotice = null
        } catch (err: Throwable) {
            if (engine == TtsEngine.SYSTEM) {
                localSpeechNotice = "PlaybackFailed"
                throw IllegalStateException(err.message?.ifBlank { null } ?: "System speech synthesis failed")
            }
            try {
                val parts = settingsWithInstalledBackupVoices().backupSpeech(segments, voice)
                // A Message spoken by several voices is still one History entry.
                val partHistory = if (parts.size == 1) history else SpeechHistory.Skip
                for (part in parts) {
                    linuxSpeech.speakSegments(part.segments, part.voice, cacheAudio = false, engine = TtsEngine.SYSTEM, history = partHistory)
                }
                if (parts.size > 1) linuxSpeech.recordMessage(segments.joinToString(" ") { it.text.trim() }.trim(), voice, history)
                localSpeechNotice = "SpeechFallback"
            } catch (_: Throwable) {
                localSpeechNotice = "PlaybackFailed"
                throw IllegalStateException("Audio playback failed")
            }
        }
        if (history is SpeechHistory.Record && history.visibleInHistory) {
            predictionService.refresh()
        }
    }

    /** Leaves out voices that have been uninstalled, so their language falls back to its default voice. */
    private suspend fun settingsWithInstalledBackupVoices(): Settings {
        val settings = settingsFacade.getSettings()
        return settings.copy(backupVoices = settings.backupVoices.filterValues { name -> systemVoices.any { it.name == name } })
    }

    /** The system voices that can stand in for cloud voices in the primary and secondary language. */
    private suspend fun backupVoiceChoices(): List<LinuxBackupVoiceChoiceDto> {
        val settings = settingsWithInstalledBackupVoices()
        return settings.backupVoiceLanguages().map { language ->
            LinuxBackupVoiceChoiceDto(language, settings.backupVoiceFor(language).orEmpty(), systemVoices.backupVoicesFor(language))
        }
    }

    private fun accessDto(activated: String? = null): LinuxAccessStateDto {
        val s = accessController.state
        return LinuxAccessStateDto(
            isPaused = s.isPaused,
            currentTargetId = s.currentTargetId,
            dwellProgress = s.dwellProgress,
            activatedTargetId = activated,
        )
    }

    private suspend fun buildKRunnerMatches(rawQuery: String): List<LinuxKRunnerMatchDto> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return emptyList()

        val matches = mutableListOf<LinuxKRunnerMatchDto>()
        val lower = trimmed.lowercase()

        // Privacy-preserving trigger gating:
        // - `say <text>` / `speak <text>`: direct speech only (never leaks saved Phrases/History)
        // - `wm <query>` / `wm:<query>` / `wingmate <query>`: full Wingmate search & actions
        // - Bare unrelated queries return nothing so private Phrases/History never leak in KRunner.
        val isSayTrigger = lower.startsWith("say ") || lower.startsWith("speak ")
        val isWmPrefix = lower == "wm" ||
            lower.startsWith("wm ") ||
            lower.startsWith("wm:") ||
            lower == "wingmate" ||
            lower.startsWith("wingmate ")

        if (!isSayTrigger && !isWmPrefix) {
            return emptyList()
        }

        val directSpeakText = when {
            lower.startsWith("say ") -> trimmed.drop(4).trim()
            lower.startsWith("speak ") -> trimmed.drop(6).trim()
            else -> ""
        }
        val wmQueryText = when {
            lower.startsWith("wm ") -> trimmed.drop(3).trim()
            lower.startsWith("wm:") -> trimmed.drop(3).trim()
            lower.startsWith("wingmate ") -> trimmed.drop(9).trim()
            else -> ""
        }

        // Only create a direct "Speak:" match for `say ` / `speak ` so `wm <query>` prioritizes Phrases/Screens.
        // Use an opaque ID so spoken text is never persisted inside KRunner's match launch-count store.
        if (isSayTrigger && directSpeakText.isNotBlank()) {
            matches += LinuxKRunnerMatchDto(
                id = "speak:${directSpeakText.hashCode().toUInt().toString(16)}",
                text = directSpeakText,
                subtext = "",
                icon = "audio-speakers-symbolic",
                category = "speech",
                relevance = 1.0,
                actionKind = "speak",
                payload = directSpeakText,
            )
        }

        if (!isWmPrefix) {
            return matches
        }

        val searchTerm = wmQueryText.lowercase()

        // Utility commands via `wm`
        if (searchTerm.isEmpty() || searchTerm.contains("call") || searchTerm.contains("mic")) {
            matches += LinuxKRunnerMatchDto(
                id = "action:toggle_call_audio",
                text = "",
                subtext = "",
                icon = "audio-input-microphone-symbolic",
                category = "actions",
                relevance = 0.92,
                actionKind = "toggle_call_audio",
                payload = "",
            )
        }
        if (searchTerm.isEmpty() || searchTerm.contains("partner") || searchTerm.contains("display")) {
            matches += LinuxKRunnerMatchDto(
                id = "action:open_partner",
                text = "",
                subtext = "",
                icon = "view-presentation-symbolic",
                category = "actions",
                relevance = 0.88,
                actionKind = "open_partner",
                payload = "",
            )
        }

        if (searchTerm.length < 2) return matches

        // 2. Saved Phrases match (explicit `wm ` prefix only)
        val allPhrases = phraseRepository.getAll()
        val phrases = allPhrases.filter { it.isGridPhrase() && !it.isHidden }
        val categoryNames = allPhrases.filter { it.isFolderPhrase() }.associate { it.id to it.text }
        phrases
            .filter { it.text.lowercase().contains(searchTerm) || (it.name?.lowercase()?.contains(searchTerm) == true) }
            .take(5)
            .forEachIndexed { idx, phrase ->
                val cat = phrase.parentId?.let { categoryNames[it] }.orEmpty()
                matches += LinuxKRunnerMatchDto(
                    id = "phrase:${phrase.id}",
                    text = phrase.text,
                    subtext = cat,
                    icon = "view-conversation-balloon-symbolic",
                    category = "phrases",
                    relevance = (0.9 - idx * 0.05).coerceAtLeast(0.5),
                    actionKind = "phrase",
                    payload = phrase.name?.ifBlank { null } ?: phrase.text,
                    extraText = cat,
                )
            }

        // 3. Spoken History match (opt-in Privacy setting, off by default)
        if (store.krunnerIncludeHistory() && settingsFacade.getSettings().historyVisible) {
            readHistoryPhrases(likelyNext = false)
                .reversed()
                .distinctBy { it.text.lowercase() }
                .filter { it.text.lowercase().contains(searchTerm) }
                .take(3)
                .forEachIndexed { idx, h ->
                    matches += LinuxKRunnerMatchDto(
                        id = "history:${h.id}",
                        text = h.text,
                        subtext = "",
                        icon = "view-history-symbolic",
                        category = "history",
                        relevance = (0.72 - idx * 0.05).coerceAtLeast(0.4),
                        actionKind = "history",
                        payload = h.text,
                    )
                }
        }

        // 4. Screen Word Finder matches (explicit `wm ` prefix only)
        val boardSets = boardsFacade.listBoardSets()
        for (set in boardSets.take(3)) {
            val found = boardsFacade.findWords(set.id, searchTerm, set.rootBoardId, includeHidden = false).take(2)
            found.forEachIndexed { idx, m ->
                matches += LinuxKRunnerMatchDto(
                    id = "screen:${set.id}:${m.targetBoardId}:${m.buttonId}",
                    text = m.label,
                    subtext = m.formattedPath,
                    icon = "view-grid-symbolic",
                    category = "screens",
                    relevance = (0.68 - idx * 0.04).coerceAtLeast(0.35),
                    actionKind = "screen_word",
                    payload = m.vocalization?.ifBlank { null } ?: m.label,
                    extraText = set.name,
                )
            }
        }

        return matches.sortedByDescending { it.relevance }.take(10)
    }

    private suspend fun readHistoryPhrases(likelyNext: Boolean): List<Phrase> {
        val said = saidTextRepository.list()
        val items = if (likelyNext) likelyNextMessages(said, limit = 8) else said.filter { it.visibleInHistory }
        return items.map { it.toHistoryPhrase() }
    }

    /** A selection can arrive after History was hidden or cleared. Resolve it against current data. */
    private suspend fun findHistoryPhrase(id: String): Phrase? {
        if (!id.startsWith("history-") || !settingsFacade.getSettings().historyVisible) return null
        return saidTextRepository.list()
            .firstOrNull { it.visibleInHistory && it.historyPhraseId == id }
            ?.toHistoryPhrase()
    }

    private val SaidText.historyPhraseId: String
        get() = "history-${id?.toLong() ?: createdAt ?: date ?: 0L}"

    private fun SaidText.toHistoryPhrase() = Phrase(
        id = historyPhraseId,
        text = saidText.orEmpty(),
        name = null,
        backgroundColor = "#00000000",
        parentId = null,
        createdAt = createdAt ?: date ?: 0L,
        recordingPath = audioFilePath,
    )

    @OptIn(ExperimentalEncodingApi::class)
    private fun saveBase64Preview(id: String, base64: String, mediaType: String): String {
        val ext = if (mediaType.contains("wav", ignoreCase = true)) "wav" else "mp3"
        val bytes = Base64.decode(base64)
        val dir = store.cacheDir / "voice-previews"
        fileSystem.createDirectories(dir)
        val path = dir / "$id.$ext"
        fileSystem.write(path) { write(bytes) }
        return path.toString()
    }

    private fun errorEnvelope(kind: String, message: String, retryable: Boolean): String =
        json.encodeToString(
            buildJsonObject {
                put("error", json.encodeToJsonElement(LinuxErrorBody(kind, message, retryable)))
            },
        )

    companion object {
        private const val EDITING_UNLOCK_TIMEOUT_MS = 10 * 60 * 1000L
        private const val MAX_DELETED_PHRASES = 20
    }
}

private data class Quad4<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

private fun ObfButtonActionEffect.toDto() = buildJsonObject {
    val kind = when (val effect = this@toDto) {
        is ObfButtonActionEffect.AppendText -> {
            put("text", effect.text)
            "append"
        }
        is ObfButtonActionEffect.WrapSelection -> {
            put("prefix", effect.prefix)
            put("suffix", effect.suffix)
            put("fallback", effect.fallback)
            "wrap"
        }
        ObfButtonActionEffect.Backspace -> "backspace"
        ObfButtonActionEffect.Clear -> "clear"
        ObfButtonActionEffect.Speak -> "speak"
        ObfButtonActionEffect.Home -> "home"
        ObfButtonActionEffect.NativeKeyboard -> "typing"
        ObfButtonActionEffect.Predictions -> "prediction"
        ObfButtonActionEffect.Pause -> "pause"
        ObfButtonActionEffect.Resume -> "resume"
        ObfButtonActionEffect.Stop -> "stop"
        ObfButtonActionEffect.ToggleSecondaryLanguage -> "language"
        ObfButtonActionEffect.SwapHeldMessage -> "swap"
        is ObfButtonActionEffect.Unsupported -> "unsupported"
    }
    put("kind", kind)
}

private fun io.github.jdreioe.wingmate.application.IosBoardCell.toDto(
    store: LinuxStore,
    predictionIndex: Int = -1,
) = LinuxBoardCellDto(
    row = row,
    col = col,
    buttonId = buttonId,
    label = label,
    vocalization = vocalization,
    backgroundColor = backgroundColor,
    resolvedBackgroundColor = resolvedBackgroundColor,
    wordType = wordType,
    borderColor = borderColor,
    linkedBoardId = linkedBoardId,
    imageId = imageId,
    imageUrl = store.localImageUrl(imageUrl),
    hidden = hidden,
    actions = actions,
    effects = actions.map { parseObfButtonAction(it).toDto() }.ifEmpty {
        if (predictionIndex >= 0) listOf(ObfButtonActionEffect.Predictions.toDto()) else emptyList()
    },
    predictionIndex = predictionIndex,
    actionDetails = actions.map(::describeButtonAction),
    soundPath = soundPath,
    shape = shape,
    language = language,
    mathMode = mathMode,
)

private fun io.github.jdreioe.wingmate.application.IosBoardSnapshot.toDto(store: LinuxStore, background: LinuxPageBackgroundDto) = LinuxBoardSnapshotDto(
    board = board,
    settings = LinuxResolvedBoardSettingsDto(
        showLabels = settings.showLabels,
        showSymbols = settings.showSymbols,
        labelAtTop = settings.labelAtTop,
        showMessageBar = settings.showMessageBar,
        showSpeakButton = settings.showSpeakButton,
        messageBarEditable = settings.messageBarEditable,
        activationBehavior = settings.activationBehavior,
        returnBehavior = settings.returnBehavior,
        speechPolicy = settings.speechPolicy,
        messageBarActions = settings.messageBarActions,
        cellGapDp = settings.cellGapDp,
        outerMarginDp = settings.outerMarginDp,
    ),
    cells = orderedPredictionButtonIds(board, showHiddenButtons = false).let { ids ->
        cells.map { it.toDto(store, ids.indexOf(it.buttonId)) }
    },
    fieldItems = fieldItems.map { LinuxBoardFieldDto(it.row, it.column, it.rowSpan, it.columnSpan, it.buttonId) },
    rows = board.grid?.rows ?: 0,
    columns = board.grid?.columns ?: 0,
    background = background,
)

private fun NativeFailureKind.defaultMessage(): String = when (this) {
    NativeFailureKind.Cancelled -> "The operation was cancelled."
    NativeFailureKind.Validation -> "The request could not be validated."
    NativeFailureKind.NotFound -> "The requested item was not found."
    NativeFailureKind.Persistence -> "Could not save local data."
    NativeFailureKind.Network -> "Could not reach the network service."
}

internal fun stableHexDigest128(input: String): String {
    val bytes = input.encodeToByteArray()
    var h1 = -3750763034362895579L
    var h2 = 7319802636535982909L
    for (b in bytes) {
        val v = b.toLong() and 0xffL
        h1 = (h1 xor v) * 1099511628211L
        h2 = ((h2 xor (v + 31L)) * 1099511628211L) xor (h1 ushr 17)
    }
    return h1.toULong().toString(16).padStart(16, '0') + h2.toULong().toString(16).padStart(16, '0')
}

/** Reads the editor's choices and rejects values the shared facade would silently treat as `inherit`. */
private fun JsonObject.boardSettingsChoices(): LinuxBoardSettingsChoicesDto {
    fun choice(key: String, allowed: Set<String>): String {
        val value = str(key, "inherit")
        if (value != "inherit" && value !in allowed) throw IllegalArgumentException("invalid_board_setting")
        return value
    }
    // Absent or null inherits; anything else must be a whole size the shared rules accept.
    fun spacing(key: String, max: Int): Int? {
        val value = this[key] as? JsonPrimitive ?: return null
        if (value is JsonNull) return null
        val size = value.takeUnless { it.isString }?.intOrNull
        if (size == null || size !in 0..max) throw IllegalArgumentException("invalid_board_setting")
        return size
    }
    val toggle = setOf("on", "off")
    return LinuxBoardSettingsChoicesDto(
        cacheSpeech = choice("cacheSpeech", toggle),
        showLabels = choice("showLabels", toggle),
        showSymbols = choice("showSymbols", toggle),
        labelAtTop = choice("labelAtTop", toggle),
        showMessageBar = choice("showMessageBar", toggle),
        messageBarEditable = choice("messageBarEditable", toggle),
        activationBehavior = choice("activationBehavior", BoardActivationBehavior.entries.map { it.name }.toSet()),
        returnBehavior = choice("returnBehavior", BoardReturnBehavior.entries.map { it.name }.toSet()),
        cellGapDp = spacing("cellGapDp", MAX_KEYGUARD_CELL_GAP_DP),
        outerMarginDp = spacing("outerMarginDp", MAX_KEYGUARD_OUTER_MARGIN_DP),
    )
}

/** Qt's spacing where no Screen or Page sets one; the same look as before keyguard settings. */
internal const val LINUX_DEFAULT_CELL_GAP_DP = 6
internal const val LINUX_DEFAULT_OUTER_MARGIN_DP = 8

/**
 * Lays out a Page grid with the shared keyguard rules. Small windows shrink only this layout:
 * the saved [cellGapDp] and [outerMarginDp] stay as chosen, so enlarging the window restores them.
 * Null spacing uses the Qt defaults. One Cell gap applies between both columns and rows.
 */
internal fun linuxGridLayout(
    viewportWidth: Double,
    viewportHeight: Double,
    columns: Int,
    rows: Int,
    cellGapDp: Int?,
    outerMarginDp: Int?,
): LinuxGridLayoutDto {
    val cols = columns.coerceAtLeast(1)
    val safeRows = rows.coerceAtLeast(1)
    val width = viewportWidth.coerceAtLeast(0.0)
    val height = viewportHeight.coerceAtLeast(0.0)
    val gap = (cellGapDp ?: LINUX_DEFAULT_CELL_GAP_DP).coerceIn(0, MAX_KEYGUARD_CELL_GAP_DP).toDouble()
    val margin = (outerMarginDp ?: LINUX_DEFAULT_OUTER_MARGIN_DP).coerceIn(0, MAX_KEYGUARD_OUTER_MARGIN_DP).toDouble()
    val spacing = effectiveKeyguardSpacing(
        viewportWidthDp = width,
        viewportHeightDp = height,
        columns = cols,
        rows = safeRows,
        desiredHorizontalGapDp = gap,
        desiredVerticalGapDp = gap,
        desiredOuterMarginDp = margin,
    )
    return LinuxGridLayoutDto(
        outerMargin = spacing.outerMarginDp,
        columnGap = spacing.horizontalGapDp,
        rowGap = spacing.verticalGapDp,
        cellWidth = ((width - spacing.outerMarginDp * 2 - spacing.horizontalGapDp * (cols - 1)) / cols).coerceAtLeast(0.0),
        cellHeight = ((height - spacing.outerMarginDp * 2 - spacing.verticalGapDp * (safeRows - 1)) / safeRows).coerceAtLeast(0.0),
    )
}

/** What a Page Settings save does to the Page's background image. */
private sealed interface PageBackgroundImageEdit {
    data object Keep : PageBackgroundImageEdit
    data object Remove : PageBackgroundImageEdit
    /** A photo prepared by the Qt picker: re-encoded PNG pixels with no source path or metadata. */
    data class Replace(val pngDataUrl: String) : PageBackgroundImageEdit
}

/** A Page background color edit. [Set] with a null hex removes the color. */
private sealed interface PageBackgroundColorEdit {
    data object Keep : PageBackgroundColorEdit
    data class Set(val hex: String?) : PageBackgroundColorEdit
}

private data class PageBackgroundEdit(
    val color: PageBackgroundColorEdit,
    val image: PageBackgroundImageEdit,
    val fit: PageBackgroundFit,
)

private val hexColor = Regex("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")
private const val PNG_DATA_URL_PREFIX = "data:image/png;base64,"

/**
 * Reads `{color?, image, fit}`. A missing `color` keeps the saved one, so an imported OBF color
 * survives an unrelated edit; an empty one removes it. `image` is `keep`, `remove` or a PNG data URL.
 */
private fun JsonObject.pageBackgroundEdit(): PageBackgroundEdit {
    fun invalid(): Nothing = throw IllegalArgumentException("invalid_page_background")
    val color = if ("color" in this) {
        val hex = strOrNull("color")?.trim()?.takeIf(String::isNotEmpty)
        if (hex != null && !hexColor.matches(hex)) invalid()
        PageBackgroundColorEdit.Set(hex)
    } else {
        PageBackgroundColorEdit.Keep
    }
    val image = when (val value = str("image", "keep")) {
        "keep" -> PageBackgroundImageEdit.Keep
        "remove" -> PageBackgroundImageEdit.Remove
        else -> {
            val decoded = if (value.startsWith(PNG_DATA_URL_PREFIX)) {
                runCatching { Base64.decode(value.removePrefix(PNG_DATA_URL_PREFIX)) }.getOrNull()
            } else null
            if (decoded == null || decoded.isEmpty()) invalid()
            PageBackgroundImageEdit.Replace(value)
        }
    }
    val fit = PageBackgroundFit.entries.firstOrNull { it.name == str("fit", PageBackgroundFit.Fill.name) } ?: invalid()
    return PageBackgroundEdit(color, image, fit)
}

private val rgbColor = Regex("""rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*(?:,\s*([0-9.]+)\s*)?\)""")

/** An OBF color (`#hex`, `rgb()` or `rgba()`) as `#RRGGBB` or `#AARRGGBB` for Qt, or null when unreadable. */
private fun displayHexColor(value: String): String? {
    val trimmed = value.trim()
    if (hexColor.matches(trimmed)) return trimmed
    val match = rgbColor.matchEntire(trimmed) ?: return null
    val (r, g, b) = match.groupValues.drop(1).take(3).map { it.toInt().coerceIn(0, 255) }
    val alpha = match.groupValues[4].toDoubleOrNull()?.coerceIn(0.0, 1.0)
    fun hex(v: Int) = v.toString(16).padStart(2, '0')
    val rgb = hex(r) + hex(g) + hex(b)
    return if (alpha == null || alpha >= 1.0) "#$rgb" else "#${hex((alpha * 255).toInt())}$rgb"
}

private fun String.toOverride(): Boolean? = when (this) {
    "on" -> true
    "off" -> false
    else -> null
}

/**
 * Reads `actions` for `screens.updateMessageBarActions`: an array of [MessageBarAction] names,
 * or `null` to restore the defaults. A missing key or an unknown name is rejected so a
 * malformed request never silently resets or drops a Supporter's choice.
 */
private fun JsonObject.messageBarActionChoice(): List<String>? {
    val value = this["actions"] ?: throw IllegalArgumentException("invalid_message_bar_actions")
    if (value is JsonNull) return null
    val names = (value as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull }
        ?: throw IllegalArgumentException("invalid_message_bar_actions")
    val known = MessageBarAction.entries.map { it.name }
    return names.map { name -> name?.takeIf { it in known } ?: throw IllegalArgumentException("invalid_message_bar_actions") }
}

private fun JsonObject.str(key: String, default: String = ""): String =
    this[key]?.jsonPrimitive?.contentOrNull ?: default

private fun JsonObject.strOrNull(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull

private fun JsonObject.int(key: String, default: Int = 0): Int =
    this[key]?.jsonPrimitive?.intOrNull ?: default

private fun JsonObject.long(key: String, default: Long = 0L): Long =
    this[key]?.jsonPrimitive?.longOrNull ?: default

private fun JsonObject.double(key: String, default: Double = 0.0): Double =
    this[key]?.jsonPrimitive?.doubleOrNull ?: default

/** The Page history sent as `boardStack`, oldest first. */
private fun JsonObject.boardStack(): List<String> =
    this["boardStack"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()

private fun JsonObject.bool(key: String, default: Boolean = false): Boolean =
    this[key]?.jsonPrimitive?.booleanOrNull ?: default
