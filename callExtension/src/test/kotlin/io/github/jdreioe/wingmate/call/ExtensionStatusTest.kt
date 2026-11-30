package io.github.jdreioe.wingmate.call

import io.github.jdreioe.wingmate.call.protocol.CallExtensionStatus
import org.junit.Test
import kotlin.test.assertEquals

class ExtensionStatusTest {
    @Test
    fun `reports setup steps in the order the user fixes them`() {
        assertEquals(CallExtensionStatus.SHIZUKU_NOT_INSTALLED, resolveStatus(false, false, false, true))
        assertEquals(CallExtensionStatus.SHIZUKU_NOT_RUNNING, resolveStatus(true, false, false, true))
        assertEquals(CallExtensionStatus.SHIZUKU_PERMISSION_REQUIRED, resolveStatus(true, true, false, true))
        assertEquals(CallExtensionStatus.NOT_IN_CALL, resolveStatus(true, true, true, false))
        assertEquals(CallExtensionStatus.READY, resolveStatus(true, true, true, true))
    }

    @Test
    fun `a running Shizuku without the manager app (Sui) counts as running`() {
        assertEquals(CallExtensionStatus.READY, resolveStatus(false, true, true, true))
    }
}
