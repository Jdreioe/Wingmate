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
import io.github.jdreioe.wingmate.application.PowerSavingPolicy
import io.github.jdreioe.wingmate.application.PowerSavingState
import io.github.jdreioe.wingmate.application.RemoteScreenActions
import io.github.jdreioe.wingmate.application.SettingsStateManager
import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.BoardSetRepository
import io.github.jdreioe.wingmate.infrastructure.CallAudioSink
import io.github.jdreioe.wingmate.infrastructure.OpenSymbolsClient
import io.github.jdreioe.wingmate.infrastructure.SystemVoiceProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import io.github.jdreioe.wingmate.phonecall.WingmateCallBridge
import org.koin.core.context.loadKoinModules
import org.koin.dsl.bind
import org.koin.dsl.module
import org.koin.core.context.GlobalContext

class WingmateApplication : Application() {
    private val warmUpScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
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
        runCatching { GlobalContext.get().get<RemoteScreenActions>().startAutoSync() }
        // Defer non-essential startup warm-up when launching in Battery Saver so cold start
        // avoids unnecessary TTS engine binding and full-database JSON decoding.
        val allowWarmUp = runCatching {
            val powerSaving = GlobalContext.get().get<PowerSavingState>().isPowerSaving.value
            PowerSavingPolicy.allowStartupWarmUp(powerSaving)
        }.getOrDefault(true)
        if (allowWarmUp) {
            // Warm up system TTS voice discovery off the main thread so Voice settings open instantly.
            runCatching { GlobalContext.get().get<SystemVoiceProvider>().warmUp() }
            // Overlap Screen/Page JSON decoding with Activity and Compose startup so large
            // symbol-heavy boards are already cached in memory when the workspace renders.
            warmUpScope.launch {
                runCatching { GlobalContext.get().get<BoardSetRepository>().listBoardSets() }
            }
            warmUpScope.launch {
                runCatching { GlobalContext.get().get<BoardRepository>().listBoards() }
            }
        }

        val openSymbolsProxyUrl = sequenceOf(
            BuildConfig.OPENSYMBOLS_PROXY_URL,
            System.getenv("WINGMATE_OPENSYMBOLS_PROXY_URL"),
            System.getenv("OPENSYMBOLS_PROXY_URL"),
        ).firstOrNull { !it.isNullOrBlank() }

        OpenSymbolsClient.setProxyBaseUrl(openSymbolsProxyUrl)
    }
}
