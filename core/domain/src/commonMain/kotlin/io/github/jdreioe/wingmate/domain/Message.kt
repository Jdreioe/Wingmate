package io.github.jdreioe.wingmate.domain

import io.github.jdreioe.wingmate.domain.obf.BoardActivationBehavior
import io.github.jdreioe.wingmate.domain.obf.BoardSetGraph
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.domain.obf.agreeVerb
import io.github.jdreioe.wingmate.domain.obf.buttonSpeechPart
import io.github.jdreioe.wingmate.domain.obf.inflectedForms
import io.github.jdreioe.wingmate.domain.obf.resolvedWordType
import io.github.jdreioe.wingmate.domain.obf.shouldAddBoardSelection
import io.github.jdreioe.wingmate.domain.obf.shouldSpeakSelectionImmediately
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed interface MessagePartSource {
    @Serializable
    @SerialName("typed")
    data object Typed : MessagePartSource

    @Serializable
    @SerialName("phrase")
    data class Phrase(val phraseId: String) : MessagePartSource

    @Serializable
    @SerialName("screen_button")
    data class ScreenButton(
        val screenId: String,
        val pageId: String,
        val buttonId: String,
        val word: ScreenWord? = null,
    ) : MessagePartSource
}

/** Keep the original word when the Page changes or a held Message is resumed. */
@Serializable
data class ScreenWord(val base: String, val type: WordType, val locale: String) {
    val forms: List<String> get() = listOf(base) + inflectedForms(base, type, locale)
}

@Serializable
data class MessagePart(
    val displayText: String,
    val spokenText: String = displayText,
    val source: MessagePartSource = MessagePartSource.Typed,
    val languageTag: String? = null,
    val recordingPath: String? = null,
    val mathMode: Boolean = false,
) {
    companion object

    val screenWord: ScreenWord? get() = (source as? MessagePartSource.ScreenButton)?.word
}

@Serializable
data class MessageLanguageSpan(
    val range: TextSpan,
    val languageTag: String,
)

@Serializable
data class MessageEditProvenance(
    val range: TextSpan,
    val originalPart: MessagePart,
)

/**
 * A structured Message whose exact rendered text is the concatenation of its parts.
 * Text edits preserve untouched parts and downgrade only edited fragments to typed text.
 */
@Serializable
data class Message(
    val parts: List<MessagePart> = emptyList(),
    val languageSpans: List<MessageLanguageSpan> = emptyList(),
    val editProvenance: List<MessageEditProvenance> = emptyList(),
) {
    companion object

    val displayText: String
        get() = parts.joinToString("") { it.displayText }

    val spokenText: String
        get() = parts.joinToString("") { it.spokenText }

    fun insertPhrase(cursor: Int, phrase: Phrase): Message = replaceRange(
        start = cursor,
        endExclusive = cursor,
        replacement = MessagePart(
            displayText = phrase.text,
            spokenText = phrase.name?.ifBlank { null } ?: phrase.text,
            source = MessagePartSource.Phrase(phrase.id),
            recordingPath = phrase.recordingPath,
        ),
    )

    fun insertPart(cursor: Int, part: MessagePart): Message = replaceRange(
        start = cursor,
        endExclusive = cursor,
        replacement = part,
    )

    fun appendPart(part: MessagePart, spellingMode: Boolean): Message {
        if (part.displayText.isEmpty()) return this
        val needsSeparator = !spellingMode && displayText.isNotEmpty() &&
            !displayText.last().isWhitespace() && !part.displayText.first().isWhitespace()
        val appended = if (needsSeparator) {
            part.copy(
                displayText = " ${part.displayText}",
                spokenText = " ${part.spokenText}",
            )
        } else {
            part
        }
        return insertPart(displayText.length, appended)
    }

    /** Change only the selected word, retaining its symbol, separator and language. */
    fun selectWordForm(expected: MessagePart, form: String): Message {
        if (parts.lastOrNull() != expected || expected.screenWord?.forms?.contains(form) != true) return this
        val text = expected.displayText.takeWhile { it.isWhitespace() } + form
        if (text == expected.displayText) return this
        val end = displayText.length
        val edit = TextSpan(end - expected.displayText.length, end)
        return copy(
            parts = parts.dropLast(1) + expected.copy(displayText = text, spokenText = text),
            languageSpans = languageSpans.map { it.copy(range = it.range.adjustForReplacement(edit, text.length)) },
            editProvenance = editProvenance.map { it.copy(range = it.range.adjustForReplacement(edit, text.length)) },
        )
    }

    fun removeLastPart(spellingMode: Boolean): Message {
        val last = parts.lastOrNull() ?: return this
        if (spellingMode && last.displayText.length > 1) {
            return replaceRange(
                start = displayText.length - 1,
                endExclusive = displayText.length,
                replacement = null,
            )
        }
        return replaceRange(
            start = displayText.length - last.displayText.length,
            endExclusive = displayText.length,
            replacement = null,
        )
    }

    fun toggleLanguage(range: TextSpan, languageTag: String): Message {
        val tag = languageTag.trim()
        if (tag.isEmpty()) return this
        val normalized = TextEditingPolicy.normalize(range, displayText.length)
        if (normalized.length == 0) return this
        val tagged = languageSpans.filter { it.languageTag == tag }.map { it.range }
        val updated = TextEditingPolicy.toggle(tagged, normalized, displayText.length)
        return copy(
            languageSpans = (
                languageSpans.filterNot { it.languageTag == tag } +
                    updated.map { MessageLanguageSpan(it, tag) }
                ).sortedBy { it.range.start },
        )
    }

    fun replaceRange(start: Int, endExclusive: Int, replacement: MessagePart?): Message {
        val textLength = displayText.length
        val from = start.coerceIn(0, textLength)
        val to = endExclusive.coerceIn(from, textLength)
        val replacementLength = replacement?.displayText?.length ?: 0
        val edit = TextSpan(from, to)
        val adjustedLanguageSpans = languageSpans
            .groupBy { it.languageTag }
            .flatMap { (languageTag, spans) ->
                TextEditingPolicy.adjustForReplacement(
                    textLength = textLength,
                    edit = edit,
                    replacementLength = replacementLength,
                    spans = spans.map { it.range },
                ).map { MessageLanguageSpan(it, languageTag) }
            }
            .sortedBy { it.range.start }
        val newlyEditedParts = structuredPartsTouchedBy(edit)
        val adjustedProvenance = (editProvenance + newlyEditedParts)
            .distinct()
            .map { provenance ->
                provenance.copy(
                    range = provenance.range.adjustForReplacement(edit, replacementLength)
                )
            }
        val updated = Message(
            parts = replacedParts(from, to, replacement),
            languageSpans = adjustedLanguageSpans,
            editProvenance = adjustedProvenance,
        )
        return updated.restoreMatchingProvenance()
    }

    private fun replacedParts(
        start: Int,
        endExclusive: Int,
        replacement: MessagePart?,
    ): List<MessagePart> = buildList {
        addAll(sliceParts(0, start))
        replacement?.takeIf { it.displayText.isNotEmpty() }?.let(::add)
        addAll(sliceParts(endExclusive, displayText.length))
    }.mergeAdjacentTypedParts()

    private fun structuredPartsTouchedBy(edit: TextSpan): List<MessageEditProvenance> {
        var offset = 0
        return parts.mapNotNull { part ->
            val partStart = offset
            val partEnd = partStart + part.displayText.length
            offset = partEnd
            val touches = if (edit.length == 0) {
                edit.start > partStart && edit.start < partEnd
            } else {
                edit.start < partEnd && edit.endExclusive > partStart
            }
            if (touches && part.source != MessagePartSource.Typed) {
                MessageEditProvenance(TextSpan(partStart, partEnd), part)
            } else {
                null
            }
        }
    }

    private fun restoreMatchingProvenance(): Message {
        val matching = editProvenance.filter { provenance ->
            val range = provenance.range
            range.start >= 0 &&
                range.endExclusive <= displayText.length &&
                displayText.substring(range.start, range.endExclusive) == provenance.originalPart.displayText
        }
        if (matching.isEmpty()) return this

        var restoredParts = parts
        matching.sortedByDescending { it.range.start }.forEach { provenance ->
            val working = copy(parts = restoredParts)
            restoredParts = working.replacedParts(
                provenance.range.start,
                provenance.range.endExclusive,
                provenance.originalPart,
            )
        }
        return copy(
            parts = restoredParts,
            editProvenance = editProvenance - matching.toSet(),
        )
    }

    private fun sliceParts(start: Int, endExclusive: Int): List<MessagePart> {
        if (start >= endExclusive) return emptyList()
        var offset = 0
        return buildList {
            parts.forEach { part ->
                val partStart = offset
                val partEnd = offset + part.displayText.length
                offset = partEnd
                val sliceStart = maxOf(start, partStart)
                val sliceEnd = minOf(endExclusive, partEnd)
                if (sliceStart >= sliceEnd) return@forEach
                if (sliceStart == partStart && sliceEnd == partEnd) {
                    add(part)
                } else {
                    add(typedPart(part.displayText.substring(sliceStart - partStart, sliceEnd - partStart)))
                }
            }
        }
    }
}

private fun TextSpan.adjustForReplacement(edit: TextSpan, replacementLength: Int): TextSpan {
    if (length == 0 && edit.length == 0 && start == edit.start) {
        return TextSpan(start, start + replacementLength)
    }
    val delta = replacementLength - edit.length
    fun adjustStart(position: Int): Int = when {
        position <= edit.start -> position
        position >= edit.endExclusive -> position + delta
        else -> edit.start
    }
    fun adjustEnd(position: Int): Int = when {
        position <= edit.start -> position
        position >= edit.endExclusive -> position + delta
        else -> edit.start + replacementLength
    }
    val adjustedStart = adjustStart(start)
    val adjustedEnd = adjustEnd(endExclusive).coerceAtLeast(adjustedStart)
    return TextSpan(adjustedStart, adjustedEnd)
}

data class PhraseActivation(
    val message: Message,
    val shouldSpeak: Boolean,
)

/** Typing Screen Phrase activation: inserts and/or speaks per the activation behavior and speech policy. */
fun Message.activatePhrase(
    phrase: Phrase,
    cursor: Int,
    activationBehavior: BoardActivationBehavior,
    speechPolicy: SpeechPolicy,
): PhraseActivation = PhraseActivation(
    message = if (shouldAddBoardSelection(activationBehavior)) insertPhrase(cursor, phrase) else this,
    shouldSpeak = shouldSpeakSelectionImmediately(speechPolicy, activationBehavior),
)

private fun typedPart(text: String): MessagePart = MessagePart(text)

private fun List<MessagePart>.mergeAdjacentTypedParts(): List<MessagePart> = buildList {
    this@mergeAdjacentTypedParts.forEach { part ->
        val previous = lastOrNull()
        if (
            previous?.source == MessagePartSource.Typed &&
            part.source == MessagePartSource.Typed &&
            previous.languageTag == part.languageTag &&
            previous.recordingPath == part.recordingPath &&
            previous.mathMode == part.mathMode
        ) {
            removeAt(lastIndex)
            add(
                previous.copy(
                    displayText = previous.displayText + part.displayText,
                    spokenText = previous.spokenText + part.spokenText,
                )
            )
        } else {
            add(part)
        }
    }
}

// --- Screen ↔ Message mapping: the domain owns the translation; the UI only supplies the graph ---

fun MessagePart.Companion.fromScreenButton(
    screenId: String,
    board: ObfBoard,
    button: ObfButton,
    primaryLanguage: String,
): MessagePart? {
    val speechPart = board.buttonSpeechPart(button, primaryLanguage)
    val recordingPath = speechPart?.recordingPath ?: button.soundId
        ?.let { soundId -> board.sounds.firstOrNull { it.id == soundId } }
        ?.path
        ?.takeIf(String::isNotBlank)
    if (speechPart == null && recordingPath == null) return null
    return MessagePart(
        displayText = speechPart?.text.orEmpty(),
        spokenText = speechPart?.text.orEmpty(),
        source = MessagePartSource.ScreenButton(
            screenId = screenId,
            pageId = board.id,
            buttonId = button.id,
        ),
        languageTag = speechPart?.language ?: button.locale,
        recordingPath = recordingPath,
        mathMode = speechPart?.mathMode ?: button.mathMode,
    )
}

/** Called only for ordinary vocabulary selections that will be added to the Message. */
fun MessagePart.withSmartGrammar(
    message: Message,
    board: ObfBoard,
    button: ObfButton,
    settings: Settings,
): MessagePart {
    if (!settings.smartGrammarEnabled || board.spellingMode || mathMode || button.soundId != null ||
        recordingPath != null || spokenText != displayText
    ) return this
    val origin = source as? MessagePartSource.ScreenButton ?: return this
    val locale = button.locale ?: board.locale ?: settings.primaryLanguage
    val type = button.resolvedWordType(locale, displayText) ?: return this
    val word = ScreenWord(displayText, type, locale)
    if (word.forms.size < 2) return this
    val text = if (type == WordType.Verb) {
        val previous = message.displayText.trimEnd().takeLastWhile { !it.isWhitespace() }
        agreeVerb(displayText, previous, locale)
    } else displayText
    return copy(displayText = text, spokenText = text, source = origin.copy(word = word))
}

fun Message.toScreenButtons(graph: BoardSetGraph): List<ObfButton> = parts.mapIndexed { index, part ->
    val source = part.source as? MessagePartSource.ScreenButton
    val original = source
        ?.takeIf { it.screenId == graph.boardSet.id }
        ?.let { graph.boardsById[it.pageId] }
        ?.buttons
        ?.firstOrNull { it.id == source.buttonId }
    original ?: ObfButton(
        id = source?.buttonId ?: "message-part-$index",
        label = part.displayText.trimStart(),
        vocalization = part.spokenText.trimStart(),
        locale = part.languageTag,
    ).withMathMode(part.mathMode)
}

fun legacyScreenMessage(
    screenId: String,
    graph: BoardSetGraph,
    buttons: List<ObfButton>,
    primaryLanguage: String,
): Message = buttons.fold(Message()) { message, button ->
    val board = graph.boards.firstOrNull { candidate ->
        candidate.buttons.any { it.id == button.id }
    } ?: graph.boards.firstOrNull()
    val part = board?.let { MessagePart.fromScreenButton(screenId, it, button, primaryLanguage) }
        ?: MessagePart(button.vocalization ?: button.label.orEmpty())
    message.appendPart(part, spellingMode = board?.spellingMode == true)
}
