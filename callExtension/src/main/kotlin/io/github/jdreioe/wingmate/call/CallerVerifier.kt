package io.github.jdreioe.wingmate.call

import android.content.pm.PackageManager

/** A Wingmate build allowed to use the extension: its package and signing certificate SHA-256. */
internal class AllowedCaller(val packageName: String, certificateSha256: String) {
    /** Accepts `AB:CD:…` (keytool) or `abcd…` (apksigner). */
    val certificate: ByteArray = certificateSha256.replace(":", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    init {
        require(certificate.size == 32) { "SHA-256 must be 32 bytes" }
    }
}

internal object AllowedCallers {
    /** Wingmate from Google Play (Play app signing certificate). */
    private val wingmatePlay = AllowedCaller(
        "com.hojmoseit.wingmate",
        "C0:64:9A:9D:08:E4:BB:A1:D6:85:FD:DA:9B:77:72:9F:3E:89:D5:5C:41:D9:F0:DB:11:D0:21:BC:69:FB:2D:58",
    )

    /** Wingmate release builds installed outside Play, signed with the upload key (Infisical `WINGMATE_KEYSTORE_*`). */
    private val wingmateUploadKey = AllowedCaller(
        "com.hojmoseit.wingmate",
        "19:3E:55:87:8E:75:0F:F5:50:C9:9A:41:7D:9B:B0:35:19:2A:71:01:81:B6:5D:F4:12:1A:1A:6F:62:84:51:FF",
    )

    /** Local debug builds of Wingmate, signed with the maintainer's debug keystore. */
    private val wingmateDebug = AllowedCaller(
        "com.hojmoseit.wingmate.dev",
        "cd65eec388da1fecdded45864aa7b96e0a3b2babd00460287598a753af9e31e8",
    )

    /** Release builds of the extension only trust release-signed Wingmate. */
    fun forBuild(debug: Boolean): List<AllowedCaller> {
        val release = listOf(wingmatePlay, wingmateUploadKey)
        return if (debug) release + wingmateDebug else release
    }
}

/**
 * Decides whether a binder caller is Wingmate. Only the phone call audio of the user's own
 * Wingmate may go through the extension, so every [ICallExtension] call is checked.
 */
internal class CallerVerifier(
    private val allowed: List<AllowedCaller>,
    private val packagesForUid: (uid: Int) -> List<String>,
    private val hasCertificate: (packageName: String, sha256: ByteArray) -> Boolean,
) {
    fun isAllowed(uid: Int): Boolean = packagesForUid(uid).any { packageName ->
        allowed.any { it.packageName == packageName && hasCertificate(packageName, it.certificate) }
    }

    fun enforce(uid: Int) {
        if (!isAllowed(uid)) throw SecurityException("Only Wingmate may use Wingmate Call")
    }

    companion object {
        /**
         * Uses [PackageManager.hasSigningCertificate], which also matches earlier certificates in a
         * rotation lineage, so a future Wingmate signing-key upgrade keeps working.
         */
        fun create(packageManager: PackageManager, allowed: List<AllowedCaller>) = CallerVerifier(
            allowed = allowed,
            packagesForUid = { uid -> packageManager.getPackagesForUid(uid)?.toList().orEmpty() },
            hasCertificate = { packageName, sha256 ->
                packageManager.hasSigningCertificate(packageName, sha256, PackageManager.CERT_INPUT_SHA256)
            },
        )
    }
}
