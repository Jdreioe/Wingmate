package io.github.jdreioe.wingmate

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.github.jdreioe.wingmate.domain.AbbreviationRepository
import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.BoardSetRepository
import io.github.jdreioe.wingmate.domain.CommunicationSessionDataSource
import io.github.jdreioe.wingmate.domain.ConfigRepository
import io.github.jdreioe.wingmate.domain.FileStorage
import io.github.jdreioe.wingmate.domain.PhraseRepository
import io.github.jdreioe.wingmate.domain.PronunciationDictionaryRepository
import io.github.jdreioe.wingmate.domain.SaidTextRepository
import io.github.jdreioe.wingmate.domain.SettingsRepository
import io.github.jdreioe.wingmate.domain.SpeechAudioRouter
import io.github.jdreioe.wingmate.domain.SpeechService
import io.github.jdreioe.wingmate.domain.VoiceRepository
import io.github.jdreioe.wingmate.application.FeatureUsageReporter
import io.github.jdreioe.wingmate.infrastructure.AptabaseEndpoint
import io.github.jdreioe.wingmate.application.PowerSavingState
import io.github.jdreioe.wingmate.application.SettingsStateManager
import io.github.jdreioe.wingmate.infrastructure.AptabaseFeatureUsageReporter
import io.github.jdreioe.wingmate.infrastructure.iosAptabaseSystemProps
import kotlinx.coroutines.flow.map
import io.github.jdreioe.wingmate.infrastructure.IosBoardRepository
import io.github.jdreioe.wingmate.infrastructure.IosBoardSetRepository
import io.github.jdreioe.wingmate.infrastructure.IosCommunicationSessionDataSource
import io.github.jdreioe.wingmate.infrastructure.IosConfigRepository
import io.github.jdreioe.wingmate.infrastructure.GoogleApiRequestHeaders
import io.github.jdreioe.wingmate.infrastructure.IosGoogleApiRequestHeaders
import io.github.jdreioe.wingmate.infrastructure.IosFileStorage
import io.github.jdreioe.wingmate.infrastructure.IosPhraseRepository
import io.github.jdreioe.wingmate.infrastructure.IosAbbreviationRepository
import io.github.jdreioe.wingmate.infrastructure.IosPronunciationDictionaryRepository
import io.github.jdreioe.wingmate.infrastructure.IosSaidTextRepository
import io.github.jdreioe.wingmate.infrastructure.IosSettingsRepository
import io.github.jdreioe.wingmate.infrastructure.IosShareService
import io.github.jdreioe.wingmate.infrastructure.IosSpeechService
import io.github.jdreioe.wingmate.infrastructure.IosVoiceRepository
import io.github.jdreioe.wingmate.infrastructure.IosSecureEditingCredentialStorage
import io.github.jdreioe.wingmate.application.SecureEditingCredentialStorage
import io.github.jdreioe.wingmate.application.AbbreviationFacade
import io.github.jdreioe.wingmate.application.BackupMediaAccess
import io.github.jdreioe.wingmate.application.BackupSharingFacade
import io.github.jdreioe.wingmate.application.SpeechFacade
import io.github.jdreioe.wingmate.application.SettingsFacade
import io.github.jdreioe.wingmate.application.BoardsFacade
import io.github.jdreioe.wingmate.application.CommunicationFacade
import io.github.jdreioe.wingmate.application.CommunicationSessionFacade
import io.github.jdreioe.wingmate.application.TypingScreenFacade
import io.github.jdreioe.wingmate.application.PredictionFacade
import io.github.jdreioe.wingmate.application.PronunciationFacade
import io.github.jdreioe.wingmate.application.SymbolSearchFacade
import io.github.jdreioe.wingmate.infrastructure.OpenSymbolsClient
import io.github.jdreioe.wingmate.infrastructure.IosBackupMediaAccess
import io.github.jdreioe.wingmate.platform.ShareService
import io.github.jdreioe.wingmate.platform.FilePicker
import io.github.jdreioe.wingmate.platform.IosFilePicker
import okio.FileSystem
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatform
import io.github.jdreioe.wingmate.infrastructure.IosLinkedRemoteFileStorage
import io.github.jdreioe.wingmate.infrastructure.IosCloudKitScreenBridge
import io.github.jdreioe.wingmate.infrastructure.IosCloudKitScreenShareStorage
import io.github.jdreioe.wingmate.domain.obf.CloudShareScreenStorage
import io.github.jdreioe.wingmate.domain.obf.CloudDriveSignIn
import io.github.jdreioe.wingmate.infrastructure.IosCloudDriveSignIn
import io.github.jdreioe.wingmate.infrastructure.IosWebAuthenticationBridge
import io.github.jdreioe.wingmate.application.KeyedRemoteScreenCredentialStorage
import io.github.jdreioe.wingmate.application.RemoteScreenActions
import io.github.jdreioe.wingmate.domain.obf.LinkedFileHandle
import io.github.jdreioe.wingmate.domain.obf.LinkedRemoteFileStorage
import io.github.jdreioe.wingmate.domain.obf.RemoteScreenCredentialStorage
import io.github.jdreioe.wingmate.domain.obf.SyncFolderHandle
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module

// Every iOS platform binding (persistence, HTTP, speech, sharing, files), overriding the
// in-memory defaults from initKoin.
private fun iosModule(
    deviceSpeech: IosDeviceSpeech,
    audioRouter: SpeechAudioRouter,
    aptabaseEndpoint: AptabaseEndpoint?,
) =
    module(createdAtStart = false) {
        // Ktor client for iOS (Darwin engine)
        single<HttpClient> {
            HttpClient(Darwin) {
                followRedirects = false
                install(ContentNegotiation) {
                    json(Json { ignoreUnknownKeys = true })
                }
            }
        }
        single<GoogleApiRequestHeaders> { IosGoogleApiRequestHeaders() }
        // OS-backed file system (needed by AacLogger and other common code)
        single { FileSystem.SYSTEM }
        // Persist speech config and selected voice on iOS
        singleOf(::IosSettingsRepository) { bind<SettingsRepository>() }
        singleOf(::IosConfigRepository) { bind<ConfigRepository>() }
        singleOf(::IosVoiceRepository) { bind<VoiceRepository>() }
        singleOf(::IosSaidTextRepository) { bind<SaidTextRepository>() }
        single<BoardRepository> { IosBoardRepository() }
        singleOf(::IosBoardSetRepository) { bind<BoardSetRepository>() }
        singleOf(::IosPhraseRepository) { bind<PhraseRepository>() }
        single<CommunicationSessionDataSource> { IosCommunicationSessionDataSource() }
        // Cloud voices play in Kotlin; the device voice is Swift's AVSpeechSynthesizer.
        single<SpeechAudioRouter> { audioRouter }
        single<SpeechService> {
            IosSessionSpeechService(
                cloud = IosSpeechService(
                    httpClient = get(),
                    configRepository = get(),
                    pronunciationDictionaryRepository = getOrNull(),
                    saidRepo = getOrNull(),
                    settingsRepository = getOrNull(),
                    voiceRepository = getOrNull(),
                    googleApiRequestHeaders = get(),
                ),
                device = deviceSpeech,
                audioRouter = audioRouter,
            )
        }

        // Share service
        singleOf(::IosShareService) { bind<ShareService>() }

        // Pronunciation dictionary and abbreviations (persisted)
        singleOf(::IosPronunciationDictionaryRepository) { bind<PronunciationDictionaryRepository>() }
        singleOf(::IosAbbreviationRepository) { bind<AbbreviationRepository>() }
        singleOf(::IosFileStorage) { bind<FileStorage>() }
        single<SecureEditingCredentialStorage> { IosSecureEditingCredentialStorage() }
        single<RemoteScreenCredentialStorage> {
            KeyedRemoteScreenCredentialStorage { id ->
                IosSecureEditingCredentialStorage(service = "io.github.jdreioe.wingmate.remote-screen", account = id)
            }
        }
        singleOf(::IosLinkedRemoteFileStorage) { bind<LinkedRemoteFileStorage>() }
        singleOf(::IosCloudKitScreenShareStorage) { bind<CloudShareScreenStorage>() }
        single<CloudDriveSignIn> { IosCloudDriveSignIn(get()) }
        singleOf(::IosBackupMediaAccess) { bind<BackupMediaAccess>() }
        singleOf(::IosFilePicker) { bind<FilePicker>() }
        // Usage-log destination for RealAacLogger (app documents dir)
        single(named("logDir")) { IosFileStorage.documentsDirectory() }
        // Without an app key the common no-op reporter stays in place.
        if (aptabaseEndpoint != null) {
            val systemProps = iosAptabaseSystemProps()
            single<FeatureUsageReporter> {
                AptabaseFeatureUsageReporter(
                    httpClient = get(),
                    endpoint = aptabaseEndpoint,
                    systemProps = systemProps,
                    consent = get<SettingsStateManager>().settings.map { it.featureUsageReportingEnabled },
                    powerSaving = get<PowerSavingState>().isPowerSaving,
                )
            }
        }
    }

/**
 * The iOS composition root and the only place Swift reaches Koin. IosViewModel.start()
 * calls [start] once on the main thread; Swift then resolves feature facades here.
 */
class IosDiBridge {
    /**
     * Starts the shared graph with iOS bindings. Later calls are ignored.
     * [aptabaseAppKey] enables opt-in feature usage reporting; blank leaves it off.
     */
    fun start(
        deviceSpeech: IosDeviceSpeech,
        audioRouter: SpeechAudioRouter,
        openSymbolsProxyUrl: String?,
        aptabaseAppKey: String?,
    ) {
        if (KoinPlatform.getKoinOrNull() != null) return
        OpenSymbolsClient.setProxyBaseUrl(openSymbolsProxyUrl)
        initKoin(iosModule(deviceSpeech, audioRouter, AptabaseEndpoint.fromAppKey(aptabaseAppKey)))
    }

    fun backupFacade(): BackupSharingFacade = KoinPlatform.getKoin().get()
    fun speechFacade(): SpeechFacade = KoinPlatform.getKoin().get()
    fun settingsFacade(): SettingsFacade = KoinPlatform.getKoin().get()
    fun powerSavingState(): PowerSavingState = KoinPlatform.getKoin().get()
    fun isPowerSavingActive(): Boolean =
        KoinPlatform.getKoinOrNull()?.getOrNull<PowerSavingState>()?.isPowerSaving?.value ?: false
    fun boardsFacade(): BoardsFacade = KoinPlatform.getKoin().get()
    fun remoteScreenActions(): RemoteScreenActions = KoinPlatform.getKoin().get()
    fun registerLinkedRemoteFile(urlString: String, displayName: String? = null): LinkedFileHandle {
        val storage = KoinPlatform.getKoin().get<LinkedRemoteFileStorage>() as IosLinkedRemoteFileStorage
        return storage.registerUrl(urlString, displayName)
    }
    fun registerSyncFolder(urlString: String, displayName: String? = null): SyncFolderHandle {
        val storage = KoinPlatform.getKoin().get<LinkedRemoteFileStorage>() as IosLinkedRemoteFileStorage
        return storage.registerFolderUrl(urlString, displayName)
    }
    /** Registers the Swift CloudKit adapter used for iCloud shared Screens (iOS → iOS). */
    fun registerCloudKitScreenBridge(bridge: IosCloudKitScreenBridge) = IosCloudKitScreenShareStorage.register(bridge)
    /** Registers Google Drive / OneDrive sign-in. Blank client IDs leave that provider hidden. */
    fun registerCloudDriveSignIn(bridge: IosWebAuthenticationBridge, googleClientId: String?, microsoftClientId: String?) =
        IosCloudDriveSignIn.register(bridge, googleClientId, microsoftClientId)
    fun communicationFacade(): CommunicationFacade = KoinPlatform.getKoin().get()
    fun communicationSessionFacade(): CommunicationSessionFacade = KoinPlatform.getKoin().get()
    fun typingScreenFacade(): TypingScreenFacade = KoinPlatform.getKoin().get()
    fun predictionFacade(): PredictionFacade = KoinPlatform.getKoin().get()
    fun pronunciationFacade(): PronunciationFacade = KoinPlatform.getKoin().get()
    fun abbreviationFacade(): AbbreviationFacade = KoinPlatform.getKoin().get()
    fun symbolSearchFacade(): SymbolSearchFacade = KoinPlatform.getKoin().get()
}
