package io.github.jdreioe.wingmate.call

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import rikka.shizuku.Shizuku

/** Starts and holds the shell-user [CallAudioHelperService] through Shizuku. Thread-safe. */
internal class ShizukuHelper(packageName: String) {
    private val args = Shizuku.UserServiceArgs(ComponentName(packageName, CallAudioHelperService::class.java.name))
        .daemon(false)
        .processNameSuffix("call_audio")
        .debuggable(BuildConfig.DEBUG)
        // Combine APK versionCode with the internal helper protocol version so Shizuku replaces a
        // surviving helper process even when dev builds keep versionCode = 1.
        .version(BuildConfig.VERSION_CODE * 100 + HELPER_PROTOCOL_VERSION)

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var helper: ICallAudioHelper? = null
    @Volatile private var connected = CountDownLatch(1)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            helper = service?.takeIf { it.pingBinder() }?.let(ICallAudioHelper.Stub::asInterface)
            connected.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            helper = null
        }
    }

    /** The running helper, if any. */
    fun current(): ICallAudioHelper? = helper?.takeIf { it.asBinder().isBinderAlive }

    /**
     * Returns the helper, starting it if needed. Blocks up to [timeoutMs]; never call on the main
     * thread. Caller must have checked Shizuku is running and permitted.
     */
    fun obtain(timeoutMs: Long = 5_000): ICallAudioHelper? {
        current()?.let { return it }
        val latch = synchronized(this) {
            current()?.let { return it }
            CountDownLatch(1).also { connected = it }
        }
        mainHandler.post { runCatching { Shizuku.bindUserService(args, connection) } }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return current()
    }

    fun release() {
        mainHandler.post { runCatching { Shizuku.unbindUserService(args, connection, true) } }
        helper = null
    }

    private companion object {
        const val HELPER_PROTOCOL_VERSION = 2
    }
}
