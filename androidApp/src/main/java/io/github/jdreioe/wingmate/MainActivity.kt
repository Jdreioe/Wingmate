package io.github.jdreioe.wingmate

import android.os.Bundle
import android.os.Build
import android.hardware.display.DisplayManager
import android.content.Intent
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.core.content.ContextCompat
import androidx.window.area.WindowAreaController
import androidx.window.area.WindowAreaSession
import androidx.window.area.WindowAreaInfo
import androidx.window.area.WindowAreaCapability
import androidx.window.area.WindowAreaSessionCallback
import kotlinx.coroutines.launch
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import java.util.concurrent.Executor
import io.github.jdreioe.wingmate.display.ExternalDisplayPresentation
import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.loggingClassName
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.window.core.ExperimentalWindowApi
import org.koin.core.context.GlobalContext
import io.github.jdreioe.wingmate.ui.AppTheme
import io.github.jdreioe.wingmate.ui.SpeechOutputHost
import io.github.jdreioe.wingmate.ui.AndroidAccessInputBus
@OptIn(ExperimentalWindowApi::class)
class MainActivity : ComponentActivity() {
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        AndroidAccessInputBus.dispatch(event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        AndroidAccessInputBus.dispatch(event) || super.onKeyUp(keyCode, event)

    private var presentation: ExternalDisplayPresentation? = null
    
    // Window Area API variables for rear display and dual-screen mode

    private lateinit var windowAreaController: WindowAreaController
    private lateinit var displayExecutor: Executor
    private var windowAreaSession: WindowAreaSession? = null
    private var windowAreaInfo: WindowAreaInfo? = null

    private var capabilityStatus: WindowAreaCapability.Status =
        WindowAreaCapability.Status.WINDOW_AREA_STATUS_UNSUPPORTED

    private val rearDisplayOperation = WindowAreaCapability.Operation.OPERATION_TRANSFER_ACTIVITY_TO_AREA
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) { 
            attachToExternalDisplayIfRequested()
            // Auto-open fullscreen when a new external display is connected
            if (!io.github.jdreioe.wingmate.presentation.DisplayWindowBus.show.value) {
                checkAndAutoOpenOnSecondDisplay()
            }
        }
        override fun onDisplayRemoved(displayId: Int) { dismissPresentationIfInvalid() }
        override fun onDisplayChanged(displayId: Int) { /* no-op */ }
    }

    @OptIn(ExperimentalWindowApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configureEdgeToEdgeWindow()

        // Initialize FilePicker bridge
        runCatching {
            val picker = GlobalContext.get().get<io.github.jdreioe.wingmate.platform.FilePicker>() as? io.github.jdreioe.wingmate.platform.AndroidFilePicker
            if (picker != null) {
                val launcher = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
                    picker.onFilePicked(uri)
                }
                picker.registerLauncher { extensions ->
                    val mimeTypes = extensions.map { ext ->
                        when(ext.lowercase()) {
                             "png" -> "image/png"
                             "jpg", "jpeg" -> "image/jpeg"
                             "svg" -> "image/svg+xml"
                             "obz", "zip" -> "application/zip"
                             else -> "*/*"
                        }
                    }.toTypedArray()
                    launcher.launch(mimeTypes)
                }
            }
        }

        // Initialize SAF launchers for Draw.io-style linked remote Screen files
        runCatching {
            val linkedStorage = GlobalContext.get().get<io.github.jdreioe.wingmate.domain.obf.LinkedRemoteFileStorage>()
                as? io.github.jdreioe.wingmate.infrastructure.AndroidLinkedRemoteFileStorage
            if (linkedStorage != null) {
                val openLinkedLauncher = registerForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
                ) { uri -> linkedStorage.onDocumentSelected(uri) }
                val createLinkedLauncher = registerForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")
                ) { uri -> linkedStorage.onDocumentSelected(uri) }
                val openFolderLauncher = registerForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
                ) { uri -> linkedStorage.onFolderSelected(uri) }
                linkedStorage.registerLaunchers(
                    launchOpen = { openLinkedLauncher.launch(arrayOf("*/*")) },
                    launchCreate = { suggestedName -> createLinkedLauncher.launch(suggestedName) },
                    launchFolder = { openFolderLauncher.launch(null) },
                )
            }
        }

        // Cloud drive sign-in for remote Screens: Custom Tabs (OneDrive) open from this activity,
        // and Google Drive consent (Play services) returns through this launcher.
        io.github.jdreioe.wingmate.infrastructure.AndroidCustomTabsOAuthBrowser.attachHost(this)
        runCatching {
            val googleSignIn = GlobalContext.get().get<io.github.jdreioe.wingmate.infrastructure.AndroidGoogleDriveSignIn>()
            val resolutionLauncher = registerForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
            ) { result -> googleSignIn.onResolutionResult(result.resultCode, result.data) }
            googleSignIn.registerResolutionLauncher { pendingIntent ->
                resolutionLauncher.launch(
                    androidx.activity.result.IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                )
            }
        }

        // Initialize Window Area Controller for rear display
        if (Build.VERSION.SDK_INT >= 34) {
            displayExecutor = ContextCompat.getMainExecutor(this)
            try {
                windowAreaController = WindowAreaController.getOrCreate()
            } catch (e: Throwable) {
                OperationalLogger.warn(
                    operation = "rear_display.controller",
                    outcome = "unsupported",
                    exceptionClass = e.loggingClassName(),
                )
            }
            
            if (::windowAreaController.isInitialized) {
                lifecycleScope.launch(Dispatchers.Main) {
                    try {
                        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                            windowAreaController.windowAreaInfos
                                .map { info -> info.firstOrNull { it.type == WindowAreaInfo.Type.TYPE_REAR_FACING } }
                                .onEach { info -> windowAreaInfo = info }
                                .map { it?.getCapability(rearDisplayOperation)?.status ?: WindowAreaCapability.Status.WINDOW_AREA_STATUS_UNSUPPORTED }
                                .distinctUntilChanged()
                                .collect {
                                    capabilityStatus = it
                                    OperationalLogger.debug("rear_display.capability", "changed")
                                }
                        }
                    } catch (e: Throwable) {
                        OperationalLogger.warn(
                            operation = "rear_display.capability_observation",
                            outcome = "failed",
                            exceptionClass = e.loggingClassName(),
                        )
                    }
                }
            }
        }

        // Observe the window bus to show/hide presentation
        io.github.jdreioe.wingmate.presentation.DisplayWindowBus.show
            .onEach { show ->
                if (show) {
                    // Try rear display (API34+) first - shows same content on rear
                    startRearDisplayIfPossible()
                    
                    // Only fallback to external presentation if rear display is not active
                    if (windowAreaSession == null) {
                        attachToExternalDisplayIfRequested()
                        
                        // If neither rear nor external is active, show a dedicated primary display activity
                        val dm = getSystemService(DISPLAY_SERVICE) as? DisplayManager
                        val hasExternal = dm?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)?.isNotEmpty() == true
                        if (!hasExternal) {
                            startActivity(
                                Intent(this, io.github.jdreioe.wingmate.display.PrimaryDisplayActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                }
                            )
                        }
                    }
                } else {
                    stopRearDisplayIfActive()
                    dismissPresentation()
                }
            }
            .launchIn(lifecycleScope)

        // Auto-open fullscreen if second display is already connected at startup
        checkAndAutoOpenOnSecondDisplay()

        setContent {
            AppTheme {
                Box(Modifier.fillMaxSize()) {
                    // Main app content - this will be mirrored to rear display when session is active
                    SpeechOutputHost { App() }
                }
            }
        }
        if (savedInstanceState == null) keepSplashUntilContent()
    }

    /**
     * Keeps the system splash instead of flashing a spinner while the first screen, which is
     * already loading, gets ready. If that takes long, the app's own progress shows instead.
     */
    private fun keepSplashUntilContent() {
        val preload = GlobalContext.getOrNull()?.getOrNull<StartupPreload>() ?: return
        if (preload.isContentReady) return
        val deadline = SystemClock.uptimeMillis() + MAX_SPLASH_MILLIS
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!preload.isContentReady && SystemClock.uptimeMillis() < deadline) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        configureEdgeToEdgeWindow()
    }

    @OptIn(ExperimentalWindowApi::class)
    override fun onStart() {
        super.onStart()
        (getSystemService(DISPLAY_SERVICE) as? DisplayManager)?.registerDisplayListener(displayListener, null)
        // Try attaching if the toggle is already on
        io.github.jdreioe.wingmate.presentation.DisplayWindowBus.show.value.let { show ->
            if (show) {
                startRearDisplayIfPossible()
                // Only try external display if rear is not active
                if (windowAreaSession == null) {
                    attachToExternalDisplayIfRequested()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        io.github.jdreioe.wingmate.infrastructure.AndroidCustomTabsOAuthBrowser.onHostResumed()
        runCatching {
            val powerManager = getSystemService(POWER_SERVICE) as? android.os.PowerManager
            if (powerManager != null) {
                GlobalContext.get().get<io.github.jdreioe.wingmate.application.PowerSavingState>()
                    .setPowerSaving(powerManager.isPowerSaveMode)
            }
        }
        // Remote Screens: sync when the app comes back (throttled and power-save gated in shared code).
        // During a launch, WingmateApplication starts the sync once the first screen shows.
        if (GlobalContext.getOrNull()?.getOrNull<StartupPreload>()?.isContentReady != false) {
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching {
                    GlobalContext.get().get<io.github.jdreioe.wingmate.application.RemoteScreenActions>()
                        .syncAllAutomatic()
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        io.github.jdreioe.wingmate.infrastructure.AndroidCustomTabsOAuthBrowser.onHostPaused()
    }

    override fun onStop() {
        super.onStop()
        (getSystemService(DISPLAY_SERVICE) as? DisplayManager)?.unregisterDisplayListener(displayListener)
    }

    private fun attachToExternalDisplayIfRequested() {
        val show = io.github.jdreioe.wingmate.presentation.DisplayWindowBus.show.value
        if (!show) return
        val dm = getSystemService(DISPLAY_SERVICE) as? DisplayManager ?: return
        val displays = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        val external = displays.firstOrNull() ?: return
        if (presentation?.display != external) {
            dismissPresentation()
            presentation = ExternalDisplayPresentation(this, external).also { it.show() }
        }
    }

    private fun dismissPresentationIfInvalid() {
        val dm = getSystemService(DISPLAY_SERVICE) as? DisplayManager ?: return
        val displays = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).toSet()
        val current = presentation?.display
        if (current != null && !displays.contains(current)) {
            dismissPresentation()
        }
    }

    private fun dismissPresentation() {
        presentation?.let { runCatching { it.dismiss() } }
        presentation = null
    }

    private fun checkAndAutoOpenOnSecondDisplay() {
        val dm = getSystemService(DISPLAY_SERVICE) as? DisplayManager ?: return
        val externalDisplays = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        
        OperationalLogger.debug(
            operation = "display.check",
            outcome = "completed",
            count = externalDisplays.size,
        )

        if (externalDisplays.isNotEmpty()) {
            OperationalLogger.info("display.fullscreen", "auto_opened")
            io.github.jdreioe.wingmate.presentation.DisplayWindowBus.open()
        }
    }

    @OptIn(ExperimentalWindowApi::class)
    private fun startRearDisplayIfPossible() {
        if (Build.VERSION.SDK_INT < 34) return
        if (windowAreaSession != null) return // Already active
        
        val rearDisplayArea = windowAreaInfo ?: return
        
        if (capabilityStatus == WindowAreaCapability.Status.WINDOW_AREA_STATUS_AVAILABLE) {
            // Start rear display session using TRANSFER_ACTIVITY_TO_AREA
            // This will mirror the current activity content to the rear display
            windowAreaController.transferActivityToWindowArea(
                token = rearDisplayArea.token,
                activity = this,
                executor = displayExecutor,
                windowAreaSessionCallback = object : WindowAreaSessionCallback {
                    override fun onSessionStarted(session: WindowAreaSession) {
                        windowAreaSession = session
                        OperationalLogger.info("rear_display.session", "started")
                    }
                    
                    override fun onSessionEnded(t: Throwable?) {
                        windowAreaSession = null
                        OperationalLogger.info(
                            operation = "rear_display.session",
                            outcome = "ended",
                            exceptionClass = t?.loggingClassName(),
                        )
                    }
                }
            )
        } else {
            OperationalLogger.debug("rear_display.session", "unavailable")
        }
    }
    
    @OptIn(ExperimentalWindowApi::class)
    private fun stopRearDisplayIfActive() {
        windowAreaSession?.close()
        windowAreaSession = null
    }

    private companion object {
        const val MAX_SPLASH_MILLIS = 1_000L
    }
}
