package io.github.jdreioe.wingmate

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.hojmoseit.wingmate.BuildConfig
import io.github.jdreioe.wingmate.application.BoardSetUseCase
import io.github.jdreioe.wingmate.application.CategoryUseCase
import io.github.jdreioe.wingmate.application.PhraseUseCase
import io.github.jdreioe.wingmate.application.TypingScreenUseCase
import io.github.jdreioe.wingmate.application.VoiceUseCase
import io.github.jdreioe.wingmate.domain.CommunicationSession
import io.github.jdreioe.wingmate.domain.SettingsRepository
import io.github.jdreioe.wingmate.application.PowerSavingPolicy
import io.github.jdreioe.wingmate.application.PowerSavingState
import io.github.jdreioe.wingmate.application.RemoteScreenActions
import io.github.jdreioe.wingmate.application.SettingsStateManager
import io.github.jdreioe.wingmate.infrastructure.CallAudioSink
import io.github.jdreioe.wingmate.infrastructure.OpenSymbolsClient
import io.github.jdreioe.wingmate.infrastructure.SystemVoiceProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import io.github.jdreioe.wingmate.phonecall.WingmateCallBridge
import org.koin.core.context.loadKoinModules
import org.koin.dsl.bind
import org.koin.dsl.module
import org.koin.core.context.GlobalContext

class WingmateApplication : Application() {
    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var startedActivityCount = 0

    override fun onCreate() {
        super.onCreate()

        if (GlobalContext.getOrNull() == null) {
            initKoin(
                androidModule(
                    context = this,
                    aptabaseAppKey = BuildConfig.APTABASE_APP_KEY,
                    microsoftClientId = BuildConfig.MICROSOFT_CLIENT_ID,
                    googleDriveEnabled = BuildConfig.GOOGLE_DRIVE_ANDROID_ENABLED,
                )
            )
        }

        // First of all: these reads overlap with everything below and with creating the Activity.
        val preload = startupPreload()
        loadKoinModules(module { single { preload } })
        preload.start()

        // Keep shared background work (auto-sync, speech preloading, telemetry) aligned with
        // Battery Saver, user opt-in setting, and foreground visibility so backgrounded/low-battery states do not wake the radio.
        runCatching {
            val powerSavingState = GlobalContext.get().get<PowerSavingState>()
            val settingsStateManager = GlobalContext.get().get<SettingsStateManager>()
            powerSavingState.setOptimizationsEnabled(
                settingsStateManager.getCurrentSettings().powerSavingOptimizationsEnabled
            )
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            powerSavingState.setSystemPowerSaving(powerManager.isPowerSaveMode)
            ContextCompat.registerReceiver(
                this,
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        powerSavingState.setSystemPowerSaving(powerManager.isPowerSaveMode)
                    }
                },
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    startedActivityCount += 1
                    powerSavingState.setAppInForeground(true)
                    powerSavingState.setSystemPowerSaving(powerManager.isPowerSaveMode)
                }

                override fun onActivityStopped(activity: Activity) {
                    startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                    powerSavingState.setAppInForeground(startedActivityCount > 0)
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            })
        }

        // Speak into phone calls (#438): the bridge feeds speech playback into the Wingmate Call extension.
        val callBridge = WingmateCallBridge(this, debugBuild = BuildConfig.DEBUG)
        loadKoinModules(module { single { callBridge } bind CallAudioSink::class })
        callBridge.refresh()

        // Remote Screens sync on start and then every 45 s while foregrounded and not in power saving.
        preload.afterContent { GlobalContext.get().get<RemoteScreenActions>().startAutoSync() }
        // Skipped in Battery Saver, which should not bind TTS engines just in case.
        preload.afterContent {
            val powerSaving = GlobalContext.get().get<PowerSavingState>().isPowerSaving.value
            if (PowerSavingPolicy.allowStartupWarmUp(powerSaving)) {
                // Discover system voices now so Voice settings open instantly.
                GlobalContext.get().get<SystemVoiceProvider>().warmUp()
            }
        }

        val openSymbolsProxyUrl = sequenceOf(
            BuildConfig.OPENSYMBOLS_PROXY_URL,
            System.getenv("WINGMATE_OPENSYMBOLS_PROXY_URL"),
            System.getenv("OPENSYMBOLS_PROXY_URL"),
        ).firstOrNull { !it.isNullOrBlank() }

        OpenSymbolsClient.setProxyBaseUrl(openSymbolsProxyUrl)
    }

    private fun startupPreload(): StartupPreload {
        val koin = GlobalContext.get()
        return StartupPreload(
            scope = startupScope,
            loadStartup = {
                // The first screen also needs the saved Message; creating the session loads it.
                startupScope.launch { runCatching { koin.get<CommunicationSession>() } }
                loadStartupState(
                    loadSettings = {
                        koin.get<SettingsRepository>().get()
                            .also(koin.get<SettingsStateManager>()::applyLoadedSettings)
                    },
                    loadSelectedVoice = { koin.get<VoiceUseCase>().selected() },
                )
            },
            loadTyping = { settings ->
                coroutineScope {
                    val template = async { koin.get<TypingScreenUseCase>().getOrCreate(settings.gridColumns) }
                    val phrases = async { koin.get<PhraseUseCase>().list() }
                    val categories = async { koin.get<CategoryUseCase>().list() }
                    TypingVocabulary(template.await(), phrases.await(), categories.await())
                }
            },
            warmScreen = { koin.get<BoardSetUseCase>().loadBoardSetGraph(it) },
        )
    }
}
