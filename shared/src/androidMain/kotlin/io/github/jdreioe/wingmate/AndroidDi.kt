package io.github.jdreioe.wingmate

import android.content.Context
import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.BoardSetRepository
import io.github.jdreioe.wingmate.domain.ConfigRepository
import io.github.jdreioe.wingmate.domain.CommunicationSessionDataSource
import io.github.jdreioe.wingmate.domain.FileStorage
import io.github.jdreioe.wingmate.domain.PhraseRepository
import io.github.jdreioe.wingmate.domain.PhraseRecordingService
import io.github.jdreioe.wingmate.domain.PronunciationDictionaryRepository
import io.github.jdreioe.wingmate.domain.MessageStatsRepository
import io.github.jdreioe.wingmate.domain.SaidTextRepository
import io.github.jdreioe.wingmate.domain.SettingsRepository
import io.github.jdreioe.wingmate.domain.SoundPlayer
import io.github.jdreioe.wingmate.domain.SpeechAudioRouter
import io.github.jdreioe.wingmate.domain.SpeechService
import io.github.jdreioe.wingmate.domain.VoiceRepository
import io.github.jdreioe.wingmate.application.FeatureUsageReporter
import io.github.jdreioe.wingmate.infrastructure.AndroidAudioPreviewRouter
import io.github.jdreioe.wingmate.infrastructure.AndroidFileStorage
import io.github.jdreioe.wingmate.infrastructure.AndroidBoardRepository
import io.github.jdreioe.wingmate.infrastructure.AndroidBoardSetRepository
import io.github.jdreioe.wingmate.infrastructure.AndroidAptabaseFeatureUsageReporter
import io.github.jdreioe.wingmate.infrastructure.AndroidSoundPlayer
import io.github.jdreioe.wingmate.infrastructure.AndroidSpeechService
import io.github.jdreioe.wingmate.infrastructure.AndroidGoogleApiRequestHeaders
import io.github.jdreioe.wingmate.infrastructure.GoogleApiRequestHeaders
import io.github.jdreioe.wingmate.infrastructure.AndroidImageCacher
import io.github.jdreioe.wingmate.infrastructure.AndroidPhraseRecordingService
import io.github.jdreioe.wingmate.infrastructure.AndroidSqlConfigRepository
import io.github.jdreioe.wingmate.infrastructure.AndroidPreferencesCommunicationSessionDataSource
import io.github.jdreioe.wingmate.infrastructure.AndroidSqlPhraseRepository
import io.github.jdreioe.wingmate.infrastructure.AndroidSqlPronunciationDictionaryRepository
import io.github.jdreioe.wingmate.infrastructure.AndroidSqlVoiceRepository
import io.github.jdreioe.wingmate.infrastructure.AndroidSqlSettingsRepository
import io.github.jdreioe.wingmate.infrastructure.AndroidSqlSaidTextRepository
import io.github.jdreioe.wingmate.infrastructure.JsonLinesMessageStatsRepository
import io.github.jdreioe.wingmate.infrastructure.AndroidSystemVoiceProvider
import io.github.jdreioe.wingmate.infrastructure.AndroidSecureEditingCredentialStorage
import io.github.jdreioe.wingmate.application.SecureEditingCredentialStorage
import io.github.jdreioe.wingmate.application.BackupMediaAccess
import io.github.jdreioe.wingmate.infrastructure.AndroidBackupMediaAccess
import io.github.jdreioe.wingmate.infrastructure.SystemVoiceProvider
import io.github.jdreioe.wingmate.infrastructure.ImageCacher
import io.github.jdreioe.wingmate.platform.AndroidAudioClipboard
import io.github.jdreioe.wingmate.platform.AndroidFilePicker
import io.github.jdreioe.wingmate.platform.AndroidShareService
import io.github.jdreioe.wingmate.platform.AudioClipboard
import io.github.jdreioe.wingmate.platform.FilePicker
import io.github.jdreioe.wingmate.platform.ShareService
import io.github.jdreioe.wingmate.infrastructure.AndroidLinkedRemoteFileStorage
import io.github.jdreioe.wingmate.application.KeyedRemoteScreenCredentialStorage
import io.github.jdreioe.wingmate.domain.obf.LinkedRemoteFileStorage
import io.github.jdreioe.wingmate.domain.obf.RemoteScreenCredentialStorage
import io.github.jdreioe.wingmate.domain.obf.CloudDriveSignIn
import io.github.jdreioe.wingmate.domain.obf.RemoteStorageKind
import io.github.jdreioe.wingmate.infrastructure.AndroidCustomTabsOAuthBrowser
import io.github.jdreioe.wingmate.infrastructure.AndroidGoogleDriveSignIn
import io.github.jdreioe.wingmate.infrastructure.CloudDriveOAuth
import io.github.jdreioe.wingmate.infrastructure.CompositeCloudDriveSignIn
import io.github.jdreioe.wingmate.infrastructure.OAuthPkceSignIn
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import okio.FileSystem
import okio.Path.Companion.toPath
import org.koin.core.module.Module
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

/**
 * Android platform bindings (SQLite persistence, speech, sharing, files,
 * credentials, and optional feature usage reporting), overriding the defaults
 * from [io.github.jdreioe.wingmate.di.sharedModules].
 */
fun androidModule(
    context: Context,
    aptabaseAppKey: String,
    /** Microsoft Entra public client ID for OneDrive; blank turns OneDrive off. */
    microsoftClientId: String = "",
    /** True once this app's Android OAuth client exists in Google Cloud; false turns Google Drive off. */
    googleDriveEnabled: Boolean = false,
): Module = module {
    single<Context> { context }
    single<GoogleApiRequestHeaders> { AndroidGoogleApiRequestHeaders(context) }
    single { AndroidAudioPreviewRouter(context) }
    single<SpeechAudioRouter> { get<AndroidAudioPreviewRouter>() }
    single<SpeechService> { AndroidSpeechService(get(), get(), get()) }
    single { AndroidPhraseRecordingService(context) }
    single<PhraseRecordingService> { get<AndroidPhraseRecordingService>() }
    singleOf(::AndroidSystemVoiceProvider) { bind<SystemVoiceProvider>() }
    singleOf(::AndroidSqlConfigRepository) { bind<ConfigRepository>() }
    singleOf(::AndroidPreferencesCommunicationSessionDataSource) { bind<CommunicationSessionDataSource>() }
    singleOf(::AndroidAudioClipboard) { bind<AudioClipboard>() }
    singleOf(::AndroidShareService) { bind<ShareService>() }
    singleOf(::AndroidSqlPhraseRepository) { bind<PhraseRepository>() }
    singleOf(::AndroidSqlVoiceRepository) { bind<VoiceRepository>() }
    singleOf(::AndroidSqlSettingsRepository) { bind<SettingsRepository>() }
    singleOf(::AndroidSqlPronunciationDictionaryRepository) { bind<PronunciationDictionaryRepository>() }
    singleOf(::AndroidSqlSaidTextRepository) { bind<SaidTextRepository>() }
    // noBackupFilesDir keeps Stats out of Google device backups.
    single<MessageStatsRepository> {
        JsonLinesMessageStatsRepository(get(), context.noBackupFilesDir.absolutePath.toPath() / "message-stats")
    }
    singleOf(::AndroidBoardRepository) { bind<BoardRepository>() }
    singleOf(::AndroidBoardSetRepository) { bind<BoardSetRepository>() }
    singleOf(::AndroidFileStorage) { bind<FileStorage>() }
    singleOf(::AndroidSoundPlayer) { bind<SoundPlayer>() }
    singleOf(::AndroidFilePicker) { bind<FilePicker>() }
    single<SecureEditingCredentialStorage> { AndroidSecureEditingCredentialStorage(context) }
    single<RemoteScreenCredentialStorage> {
        KeyedRemoteScreenCredentialStorage { id ->
            AndroidSecureEditingCredentialStorage(context = context, credentialKey = id)
        }
    }
    singleOf(::AndroidLinkedRemoteFileStorage) { bind<LinkedRemoteFileStorage>() }
    single { AndroidGoogleDriveSignIn(context) }
    single<CloudDriveSignIn> {
        val adapters = buildMap<RemoteStorageKind, CloudDriveSignIn> {
            if (microsoftClientId.isNotBlank()) {
                put(
                    RemoteStorageKind.ONEDRIVE,
                    OAuthPkceSignIn(
                        httpClient = HttpClient(OkHttp),
                        configs = listOf(CloudDriveOAuth.microsoft(microsoftClientId)),
                        browser = AndroidCustomTabsOAuthBrowser(),
                    ),
                )
            }
            if (googleDriveEnabled) put(RemoteStorageKind.GOOGLE_DRIVE, get<AndroidGoogleDriveSignIn>())
        }
        CompositeCloudDriveSignIn(adapters)
    }
    singleOf(::AndroidBackupMediaAccess) { bind<BackupMediaAccess>() }
    singleOf(::AndroidImageCacher) { bind<ImageCacher>() }
    single<FeatureUsageReporter> {
        AndroidAptabaseFeatureUsageReporter(
            context = context,
            settingsStateManager = get(),
            appKey = aptabaseAppKey,
            powerSavingState = get(),
        )
    }
    single { FileSystem.SYSTEM }
    // Usage-log destination for RealAacLogger (app-private files dir)
    single(named("logDir")) { context.filesDir.absolutePath }
}
