package io.github.jdreioe.wingmate.phonecall

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.widget.Toast
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.call.protocol.CallExtensionProtocol
import io.github.jdreioe.wingmate.call.protocol.CallExtensionSpeakResult
import io.github.jdreioe.wingmate.call.protocol.CallExtensionStatus
import io.github.jdreioe.wingmate.call.protocol.ICallExtension
import io.github.jdreioe.wingmate.infrastructure.CallAudioSink
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What Settings → Speak into phone calls shows. */
sealed interface CallBridgeState {
    /** The extension needs Android 14+. */
    data object UnsupportedAndroid : CallBridgeState
    data object NotInstalled : CallBridgeState
    data object Connecting : CallBridgeState
    data class Connected(val status: CallExtensionStatus) : CallBridgeState
}

/** True while Wingmate can speak into an active call, e.g. to show the "Introduce me" button. */
val CallBridgeState.speaksIntoCall: Boolean
    get() = this == CallBridgeState.Connected(CallExtensionStatus.READY)

/**
 * Wingmate's side of the Wingmate Call extension (#438): keeps a binding to the extension and
 * sends every phrase Wingmate plays into an active phone call or any app using the microphone
 * (Zoom, WhatsApp, Meet, Teams, Voice Recorder, etc.). Wingmate keeps playing the phrase locally
 * as usual, so the user hears it too.
 *
 * Phrase audio goes to the extension as a file descriptor only; nothing about it is logged.
 */
class WingmateCallBridge(
    private val context: Context,
    debugBuild: Boolean,
) : CallAudioSink {
    /** Debug Wingmate prefers the debug extension; release Wingmate only uses the release one. */
    private val extensionPackages = if (debugBuild) {
        listOf(CallExtensionProtocol.EXTENSION_DEBUG_PACKAGE, CallExtensionProtocol.EXTENSION_PACKAGE)
    } else {
        listOf(CallExtensionProtocol.EXTENSION_PACKAGE)
    }

    private val _state = MutableStateFlow<CallBridgeState>(CallBridgeState.Connecting)
    val state: StateFlow<CallBridgeState> = _state.asStateFlow()

    /** Binding and status checks. */
    private val control = Executors.newSingleThreadExecutor()
    /** speak() blocks for the phrase's duration, so phrases queue here. */
    private val speaker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val phraseGeneration = AtomicLong()
    private val refreshPending = AtomicBoolean(false)

    @Volatile private var extension: ICallExtension? = null
    @Volatile private var boundPackage: String? = null

    init {
        // Calls and other apps using the microphone start and stop outside Wingmate; follow both
        // audio mode changes (cellular / VoIP calls) and active recordings so the UI updates
        // without polling.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val audioManager = context.getSystemService(AudioManager::class.java)
            audioManager?.addOnModeChangedListener(control) { refreshNow() }
            audioManager?.registerAudioRecordingCallback(
                object : AudioManager.AudioRecordingCallback() {
                    override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                        refresh()
                    }
                },
                mainHandler,
            )
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            extension = ICallExtension.Stub.asInterface(service)
            refresh()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            // Android rebinds when the extension process restarts.
            extension = null
            _state.value = CallBridgeState.Connecting
        }

        override fun onBindingDied(name: ComponentName) = resetBinding()

        override fun onNullBinding(name: ComponentName) = resetBinding()
    }

    /** Re-reads whether the extension is installed and what it needs. Safe from any thread. */
    fun refresh() {
        if (!refreshPending.compareAndSet(false, true)) return
        control.execute {
            refreshPending.set(false)
            refreshNow()
        }
    }

    fun requestShizukuPermission() {
        val ext = extension ?: return
        control.execute { runCatching { ext.requestShizukuPermission() } }
    }

    override val isLikelyActive: Boolean
        get() = _state.value.speaksIntoCall

    override fun isActive(): Boolean =
        runCatching { extension?.status == CallExtensionStatus.READY.code }.getOrDefault(false)

    override fun onPlaybackStarted(file: File) {
        val ext = extension ?: return refresh()
        // Open now: the caller may delete the file once local playback ends.
        val audio = runCatching { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }
            .getOrNull() ?: return
        val generation = phraseGeneration.incrementAndGet()
        // A new phrase replaces the one in the call, like it does locally. The stop must land
        // before the new speak() starts, or it would cut off the new phrase instead.
        val previousStopped = stopInCall(ext)
        speaker.execute {
            audio.use {
                runCatching { previousStopped.get() }
                if (generation != phraseGeneration.get()) return@execute
                val result = runCatching { CallExtensionSpeakResult.fromCode(ext.speak(it)) }
                    .getOrDefault(CallExtensionSpeakResult.FAILED)
                if (result.isFailure()) showFailure()
            }
        }
    }

    override fun onPlaybackStopped() {
        phraseGeneration.incrementAndGet()
        extension?.let(::stopInCall)
    }

    /** Runs on [control]: speak() holds the speaker thread until its phrase ends. */
    private fun stopInCall(ext: ICallExtension): Future<*> = control.submit { runCatching { ext.stop() } }

    private fun refreshNow() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            _state.value = CallBridgeState.UnsupportedAndroid
            return
        }
        val installed = extensionPackages.firstOrNull(::isInstalled)
        if (installed == null) {
            if (boundPackage != null) unbind()
            _state.value = CallBridgeState.NotInstalled
            return
        }
        if (boundPackage != installed) {
            if (boundPackage != null) unbind()
            bind(installed)
        }
        val ext = extension
        _state.value = if (ext == null) {
            CallBridgeState.Connecting
        } else {
            runCatching { CallBridgeState.Connected(CallExtensionStatus.fromCode(ext.status)) }
                .getOrDefault(CallBridgeState.Connecting)
        }
    }

    private fun bind(packageName: String) {
        val bound = runCatching {
            context.bindService(CallExtensionProtocol.bindIntent(packageName), connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        boundPackage = packageName.takeIf { bound }
        if (!bound) runCatching { context.unbindService(connection) }
    }

    private fun unbind() {
        runCatching { context.unbindService(connection) }
        boundPackage = null
        extension = null
    }

    private fun resetBinding() {
        control.execute {
            unbind()
            refreshNow()
        }
    }

    @Suppress("DEPRECATION") // The int overload works on every API level.
    private fun isInstalled(packageName: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(packageName, 0)
    }.isSuccess

    /** NOT_READY just means "not in a call", so only real failures are shown. */
    private fun CallExtensionSpeakResult.isFailure() = when (this) {
        CallExtensionSpeakResult.PLAYED,
        CallExtensionSpeakResult.STOPPED,
        CallExtensionSpeakResult.NOT_READY -> false
        CallExtensionSpeakResult.INVALID_AUDIO,
        CallExtensionSpeakResult.DEVICE_UNSUPPORTED,
        CallExtensionSpeakResult.FAILED,
        CallExtensionSpeakResult.UNKNOWN -> true
    }

    private fun showFailure() {
        mainHandler.post {
            Toast.makeText(context, R.string.phone_call_speak_failed, Toast.LENGTH_LONG).show()
        }
    }
}
