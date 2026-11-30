package io.github.jdreioe.wingmate.call

import io.github.jdreioe.wingmate.call.protocol.CallExtensionStatus

/**
 * The first thing standing between the user and speaking into calls. Shizuku can also run
 * without the Shizuku app (Sui on rooted phones), so a running binder wins over "not installed".
 */
internal fun resolveStatus(
    shizukuInstalled: Boolean,
    shizukuRunning: Boolean,
    permissionGranted: Boolean,
    inCall: Boolean,
): CallExtensionStatus = when {
    !shizukuRunning && !shizukuInstalled -> CallExtensionStatus.SHIZUKU_NOT_INSTALLED
    !shizukuRunning -> CallExtensionStatus.SHIZUKU_NOT_RUNNING
    !permissionGranted -> CallExtensionStatus.SHIZUKU_PERMISSION_REQUIRED
    !inCall -> CallExtensionStatus.NOT_IN_CALL
    else -> CallExtensionStatus.READY
}
