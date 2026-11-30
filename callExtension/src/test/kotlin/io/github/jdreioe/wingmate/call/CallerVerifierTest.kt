package io.github.jdreioe.wingmate.call

import org.junit.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CallerVerifierTest {
    private val wingmateCert = "C0:64:9A:9D:08:E4:BB:A1:D6:85:FD:DA:9B:77:72:9F:3E:89:D5:5C:41:D9:F0:DB:11:D0:21:BC:69:FB:2D:58"
    private val wingmate = AllowedCaller("com.hojmoseit.wingmate", wingmateCert)

    /** Fake package manager: uid → (package, certificate it was signed with). */
    private fun verifier(installed: Map<Int, Pair<String, ByteArray>>) = CallerVerifier(
        allowed = listOf(wingmate),
        packagesForUid = { uid -> listOfNotNull(installed[uid]?.first) },
        hasCertificate = { pkg, sha -> installed.values.any { it.first == pkg && it.second.contentEquals(sha) } },
    )

    @Test
    fun `accepts Wingmate signed with its own certificate`() {
        assertTrue(verifier(mapOf(10 to ("com.hojmoseit.wingmate" to wingmate.certificate))).isAllowed(10))
    }

    @Test
    fun `rejects an app that only reuses Wingmate's package name`() {
        val otherCert = AllowedCaller("x", "00".repeat(32)).certificate
        val verifier = verifier(mapOf(10 to ("com.hojmoseit.wingmate" to otherCert)))
        assertFalse(verifier.isAllowed(10))
        assertFailsWith<SecurityException> { verifier.enforce(10) }
    }

    @Test
    fun `rejects other apps and unknown uids`() {
        val verifier = verifier(mapOf(11 to ("com.example.app" to wingmate.certificate)))
        assertFalse(verifier.isAllowed(11))
        assertFalse(verifier.isAllowed(12))
    }

    @Test
    fun `release builds don't trust the debug build of Wingmate`() {
        assertTrue(AllowedCallers.forBuild(debug = false).none { it.packageName.endsWith(".dev") })
    }
}
