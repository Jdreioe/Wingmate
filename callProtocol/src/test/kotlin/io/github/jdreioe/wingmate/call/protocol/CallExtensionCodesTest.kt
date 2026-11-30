package io.github.jdreioe.wingmate.call.protocol

import org.junit.Test
import kotlin.test.assertEquals

class CallExtensionCodesTest {
    @Test
    fun `codes from a newer extension map to UNKNOWN instead of a wrong state`() {
        assertEquals(CallExtensionStatus.UNKNOWN, CallExtensionStatus.fromCode(99))
        assertEquals(CallExtensionSpeakResult.UNKNOWN, CallExtensionSpeakResult.fromCode(99))
    }

    @Test
    fun `wire codes are unique and stable`() {
        assertEquals(CallExtensionStatus.entries.size, CallExtensionStatus.entries.map { it.code }.toSet().size)
        assertEquals(CallExtensionSpeakResult.entries.size, CallExtensionSpeakResult.entries.map { it.code }.toSet().size)
        assertEquals(CallExtensionStatus.SHIZUKU_PERMISSION_REQUIRED, CallExtensionStatus.fromCode(4))
        assertEquals(CallExtensionSpeakResult.DEVICE_UNSUPPORTED, CallExtensionSpeakResult.fromCode(4))
    }
}
