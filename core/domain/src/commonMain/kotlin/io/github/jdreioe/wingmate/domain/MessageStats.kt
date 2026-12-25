package io.github.jdreioe.wingmate.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class MessageStatsOutcome {
    @SerialName("spoken")
    Spoken,

    /** Emptied without being spoken. */
    @SerialName("deleted")
    Deleted,

    /** Emptied after its Buttons were spoken one by one as they were selected, so it was heard. */
    @SerialName("spoken_in_parts")
    SpokenInParts,
}

/**
 * How one Message ended. Written only while the Communicator has turned on Stats, kept only on
 * this device, and never sent to feature usage reporting.
 */
@Serializable
data class MessageStatsEvent(
    val outcome: MessageStatsOutcome,
    /** Epoch milliseconds. */
    val endedAt: Long,
    /** First insertion, or null when it was not seen, such as a Message restored at launch. */
    val startedAt: Long? = null,
    /** From the first insertion until the Message ended, without the time it was held. */
    val composeMillis: Long? = null,
    /** [composeMillis] with each pause capped at [MessageStatsTracker.MAX_PAUSE_MILLIS]. */
    val activeMillis: Long? = null,
    /** [activeMillis] until the last change instead of the end. Null when recorded before this was measured. */
    val typingMillis: Long? = null,
    /** From the last change until the Message ended, without the time it was held. Null like [typingMillis]. */
    val finishedMillis: Long? = null,
    /** The spoken text, or the longest text a deleted Message reached. Null when text is not saved. */
    val text: String? = null,
    val characters: Int = 0,
    val words: Int = 0,
    /** Words the Message gained while it was composed; less than [words] when a spoken Message was extended. */
    val addedWords: Int = 0,
    val insertedCharacters: Int = 0,
    val removedCharacters: Int = 0,
    val edits: Int = 0,
    /** Null when recorded before this was measured, or when no change to the Message was seen. */
    val writing: MessageStatsWriting? = null,
    val typedParts: Int = 0,
    val phraseParts: Int = 0,
    val buttonParts: Int = 0,
    /** The same text was spoken again without changing it. */
    val repeated: Boolean = false,
    val language: String? = null,
    /** Taken from History, from before Stats were recorded. See [withEarlierHistory]. */
    val fromHistory: Boolean = false,
)

/**
 * What helped or held up the writing, as counts without text.
 *
 * The system keyboard never says where its text came from, so its changes are read from their
 * size and place. See [MessageStatsTracker.MIN_HELPED_CHARACTERS].
 */
@Serializable
data class MessageStatsWriting(
    /** Begun words the keyboard finished in one change: a picked suggestion. */
    val completedWords: Int = 0,
    /** Whole words the keyboard added in one change: a next-word suggestion or swipe typing. */
    val wholeWords: Int = 0,
    /** Text the keyboard swapped in one change: autocorrect, or a suggestion with another spelling. */
    val replacements: Int = 0,
    /** Words the keyboard added several at a time: dictation or paste. */
    val bulkWords: Int = 0,
    /** Prediction Buttons selected on a Screen. */
    val predictionButtons: Int = 0,
    /** Characters [completedWords] and [predictionButtons] added beyond the one selection each took. */
    val savedCharacters: Int = 0,
    /** Pauses between changes of at least [MessageStatsTracker.LONG_PAUSE_MILLIS]. */
    val longPauses: Int = 0,
    /** Their full length together, without time the Message was held. */
    val longPauseMillis: Long = 0,
)

/** What a change to the Message came from. */
enum class MessageChangeOrigin { Keyboard, PredictionButton, Other }

/** Private, on-device storage for [MessageStatsEvent]. Not part of any backup. */
interface MessageStatsRepository {
    suspend fun add(event: MessageStatsEvent)

    /** Oldest first. */
    suspend fun list(): List<MessageStatsEvent>

    /** Removes the text of every stored event and keeps the numbers. */
    suspend fun removeText()
    suspend fun clear()
}
