package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.Voice

/**
 * Platform-specific system voice provider
 */
interface SystemVoiceProvider {
    suspend fun getSystemVoices(forceRefresh: Boolean = false): List<Voice>
    fun getDefaultSystemVoice(): Voice

    /** Pre-warms system voice discovery in the background so opening Voice settings is fast. */
    fun warmUp() {}

    /** Clears any cached voice discovery result. */
    fun invalidateCache() {}
}
