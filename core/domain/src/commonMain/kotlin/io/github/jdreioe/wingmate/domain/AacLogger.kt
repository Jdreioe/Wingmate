package io.github.jdreioe.wingmate.domain

/**
 * Opt-in local usage record in OBL-style JSON lines.
 *
 * `Settings.usageLoggingEnabled` is the only switch: every event checks it when written,
 * so turning it off stops recording immediately. The record never leaves the device.
 */
interface AacLogger {
    /** Fire-and-forget form of [recordButtonClick] for UI callbacks. */
    fun logButtonClick(label: String, boardId: String? = null, phraseId: String? = null)

    /** Fire-and-forget form of [recordSentenceSpeak] for UI callbacks. */
    fun logSentenceSpeak(sentence: String)

    suspend fun recordButtonClick(
        label: String,
        boardId: String? = null,
        phraseId: String? = null,
        buttonId: String? = null,
    ): UsageLogWrite

    suspend fun recordSentenceSpeak(sentence: String): UsageLogWrite

    /** Number of stored events. Throws when an existing record cannot be read. */
    suspend fun eventCount(): Int

    /** Deletes the stored record. Throws when it cannot be removed. */
    suspend fun clear()
}

/** Outcome of one usage event. [Failed] never carries event content. */
enum class UsageLogWrite { Disabled, Recorded, Failed }
