package io.github.jdreioe.wingmate

import android.app.Application
import com.hojmoseit.wingmate.BuildConfig
import io.github.jdreioe.wingmate.application.RemoteScreenActions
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

        // Speak into phone calls (#438): the bridge feeds speech playback into the Wingmate Call extension.
        val callBridge = WingmateCallBridge(this, debugBuild = BuildConfig.DEBUG)
        loadKoinModules(module { single { callBridge } bind CallAudioSink::class })
        callBridge.refresh()

        // Remote Screens sync on start and then every 45 s while the app process lives.
        runCatching { GlobalContext.get().get<RemoteScreenActions>().startAutoSync() }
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

        val openSymbolsProxyUrl = sequenceOf(
            BuildConfig.OPENSYMBOLS_PROXY_URL,
            System.getenv("WINGMATE_OPENSYMBOLS_PROXY_URL"),
            System.getenv("OPENSYMBOLS_PROXY_URL"),
        ).firstOrNull { !it.isNullOrBlank() }

        OpenSymbolsClient.setProxyBaseUrl(openSymbolsProxyUrl)
    }
}
