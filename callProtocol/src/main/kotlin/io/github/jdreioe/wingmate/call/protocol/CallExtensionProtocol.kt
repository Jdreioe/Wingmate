package io.github.jdreioe.wingmate.call.protocol

import android.content.Intent

/** Constants shared by Wingmate and the Wingmate Call extension. */
object CallExtensionProtocol {
    /** Bumped when [ICallExtension] gains methods. Clients check it before calling newer ones. */
    const val VERSION = 1

    const val EXTENSION_PACKAGE = "com.hojmoseit.wingmate.call"
    const val EXTENSION_DEBUG_PACKAGE = "$EXTENSION_PACKAGE.dev"
    const val ACTION_BIND = "io.github.jdreioe.wingmate.call.action.BIND"

    /** Explicit intent for binding the extension installed as [packageName]. */
    fun bindIntent(packageName: String = EXTENSION_PACKAGE): Intent =
        Intent(ACTION_BIND).setPackage(packageName)
}

/** What the extension needs before it can speak into a call, in the order a user fixes it. */
enum class CallExtensionStatus(val code: Int) {
    READY(0),
    NOT_IN_CALL(1),
    SHIZUKU_NOT_INSTALLED(2),
    SHIZUKU_NOT_RUNNING(3),
    SHIZUKU_PERMISSION_REQUIRED(4),

    /** A code from a newer extension this client doesn't know. */
    UNKNOWN(-1);

    companion object {
        fun fromCode(code: Int): CallExtensionStatus = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

/** Outcome of [ICallExtension.speak]. */
enum class CallExtensionSpeakResult(val code: Int) {
    PLAYED(0),
    STOPPED(1),

    /** Status isn't [CallExtensionStatus.READY]; ask for the status. */
    NOT_READY(2),

    /** The audio couldn't be decoded. */
    INVALID_AUDIO(3),

    /** This phone doesn't expose a way to inject call audio. */
    DEVICE_UNSUPPORTED(4),
    FAILED(5),

    /** A code from a newer extension this client doesn't know. */
    UNKNOWN(-1);

    companion object {
        fun fromCode(code: Int): CallExtensionSpeakResult = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}
