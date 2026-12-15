package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.application.TypingEffectKind
import io.github.jdreioe.wingmate.application.TypingTray
import io.github.jdreioe.wingmate.application.TypingTrayElementKind
import io.github.jdreioe.wingmate.domain.Message
import io.github.jdreioe.wingmate.domain.MessagePart
import io.github.jdreioe.wingmate.domain.SpeechSegment
import io.github.jdreioe.wingmate.domain.SpeechTextProcessor
import io.github.jdreioe.wingmate.domain.TtsEngine
import kotlinx.serialization.Serializable

/** One effect of a Typing Action-strip Button; [kind] is a [TypingEffectKind] name. */
@Serializable
data class LinuxTypingEffectDto(
    val kind: String,
    val prefix: String = "",
    val suffix: String = "",
)

/**
 * A Typing Action-strip Button for the Qt client. [engines] lists the [TtsEngine]
 * names the shared engine-scope rule allows, so Qt can follow engine changes without
 * reloading the Typing Screen. [labelKey] is set while the Button keeps its default label.
 */
@Serializable
data class LinuxTypingActionDto(
    val id: String,
    val label: String,
    val labelKey: String?,
    val effects: List<LinuxTypingEffectDto>,
    val engines: List<String>,
)

// Effects the Qt Message bar already offers on the Typing Screen.
private val messageBarEffects = setOf(
    TypingEffectKind.Speak,
    TypingEffectKind.Pause,
    TypingEffectKind.Resume,
    TypingEffectKind.Stop,
    TypingEffectKind.Backspace,
    TypingEffectKind.Clear,
    TypingEffectKind.HoldMessage,
    TypingEffectKind.SecondaryLanguage,
)

/**
 * The Typing Screen's Action-strip Buttons in template order. A Button whose only
 * effect repeats a Message bar control is left out, so Hold, Language and playback
 * controls appear once.
 */
internal fun TypingTray.stripActions(): List<LinuxTypingActionDto> =
    elements
        .filter { it.kind == TypingTrayElementKind.ActionStrip }
        .flatMap { it.actions }
        .filterNot { action -> action.effects.singleOrNull()?.kind in messageBarEffects }
        .map { action ->
            LinuxTypingActionDto(
                id = action.id,
                label = action.label,
                labelKey = action.defaultLabelKey,
                effects = action.effects.map { LinuxTypingEffectDto(it.kind.name, it.prefix, it.suffix) },
                engines = TtsEngine.entries.filter(action::isVisibleForTtsEngine).map { it.name },
            )
        }

/** A Typing Action-strip edit and where the composer cursor lands afterwards. */
internal data class TypingEdit(val message: Message, val cursor: Int)

/**
 * Applies one text effect at the composer selection [start, end). An insertion goes
 * before a selection instead of replacing it, so markup such as a pause or an audio
 * tag never deletes communication, and avoids doubling a neighboring space. Wrapping keeps the selected parts and their
 * languages; with no selection it inserts both halves with the cursor between them.
 */
internal fun Message.applyTypingEffect(
    kind: TypingEffectKind,
    prefix: String,
    suffix: String,
    start: Int,
    end: Int,
): TypingEdit {
    val to = end.coerceIn(0, displayText.length)
    val from = start.coerceIn(0, to)
    fun Message.insert(at: Int, text: String) = if (text.isEmpty()) this else replaceRange(at, at, MessagePart(text))
    return when (kind) {
        TypingEffectKind.InsertText -> {
            // Template insertions carry their own spaces; skip one where the Message already has it.
            var text = prefix
            if (text.startsWith(' ') && (from == 0 || displayText[from - 1].isWhitespace())) text = text.drop(1)
            if (text.endsWith(' ') && displayText.getOrNull(from)?.isWhitespace() == true) text = text.dropLast(1)
            TypingEdit(insert(from, text), from + text.length)
        }
        TypingEffectKind.WrapSelection -> if (to > from) {
            TypingEdit(insert(to, suffix).insert(from, prefix), to + prefix.length + suffix.length)
        } else {
            TypingEdit(insert(from, prefix + suffix), from + prefix.length)
        }
        TypingEffectKind.Backspace -> when {
            to > from -> TypingEdit(replaceRange(from, to, null), from)
            from == 0 -> TypingEdit(this, 0)
            else -> {
                val pair = displayText[from - 1].isLowSurrogate() && displayText.getOrNull(from - 2)?.isHighSurrogate() == true
                val at = from - if (pair) 2 else 1
                TypingEdit(replaceRange(at, from, null), at)
            }
        }
        else -> throw IllegalArgumentException("$kind is not a text effect")
    }
}

/**
 * Splits the Message into speech segments at language changes from secondary-language
 * spans or per-part languages. Text keeps its own spacing.
 */
internal fun Message.speechSegments(): List<SpeechSegment> = buildList {
    visitSpeech({ false }, { addAll(it) }, {})
}

/** Flush text on both sides of each available recording without losing absolute span offsets. */
internal fun Message.visitSpeech(
    available: (String) -> Boolean,
    speech: (List<SpeechSegment>) -> Unit,
    recording: (String) -> Unit,
) {
    val chunks = mutableListOf<SpeechSegment>()
    fun flush() {
        speech(chunks.map { it.copy(text = it.text.trim()) }.filter { it.text.isNotEmpty() })
        chunks.clear()
    }
    var offset = 0
    for (part in parts) {
        val partStart = offset
        val partEnd = partStart + part.displayText.length
        offset = partEnd
        val path = part.recordingPath
        if (!path.isNullOrBlank() && available(path)) {
            flush()
            recording(path)
            continue
        }
        val boundaries = buildSet {
            add(partStart)
            add(partEnd)
            languageSpans.forEach { span ->
                if (span.range.start in (partStart + 1)..<partEnd) add(span.range.start)
                if (span.range.endExclusive in (partStart + 1)..<partEnd) add(span.range.endExclusive)
            }
        }.sorted()
        boundaries.zipWithNext().forEach { (start, end) ->
            val whole = start == partStart && end == partEnd
            val text = if (whole) part.spokenText.ifBlank { part.displayText } else part.displayText.substring(start - partStart, end - partStart)
            val tag = languageSpans.firstOrNull { start >= it.range.start && start < it.range.endExclusive }?.languageTag
                ?: part.languageTag?.trim()?.ifBlank { null }
            val last = chunks.lastOrNull()
            if (last != null && last.languageTag == tag) {
                chunks[chunks.lastIndex] = last.copy(text = last.text + text)
            } else {
                chunks += SpeechSegment(text = text, languageTag = tag)
            }
        }
    }
    flush()
}

private val pauseShorthand = Regex("""\[(\d+(?:\.\d+)?)s\]""")
private val pauseElement = Regex("""<\s*(?:break|pause)\b([^<>]*?)/\s*>""", RegexOption.IGNORE_CASE)
private val pauseLength = Regex("""(?:time|duration)\s*=\s*["']\s*(\d+(?:\.\d+)?)\s*(ms|s)?\s*["']""", RegexOption.IGNORE_CASE)
private val markupTag = Regex("""</?[A-Za-z][\w:.-]*(?:\s[^<>]*)?/?>""")
private val repeatedSpaces = Regex("""[ \t]{2,}""")

private fun String.withPauseElements(): String =
    pauseShorthand.replace(SpeechTextProcessor.normalizeShorthandSsml(this)) { "<break time=\"${it.groupValues[1]}s\"/>" }

// Milliseconds of a `<break>` or `<pause>` element's attributes; unitless values are milliseconds.
private fun pauseMillis(attributes: String): Long {
    val match = pauseLength.find(attributes) ?: return 500L
    val value = match.groupValues[1].toDouble()
    return if (match.groupValues[2].equals("s", ignoreCase = true)) (value * 1000).toLong() else value.toLong()
}

/**
 * Prepares [segments] for [engine]. Azure receives SSML with pause shorthand as
 * `<break>` elements. Every other engine, including the offline fallback, gets plain
 * text without SSML elements, split so each pause follows the speech before it;
 * only ElevenLabs keeps its audio tags.
 */
internal fun speechSegmentsFor(engine: TtsEngine, segments: List<SpeechSegment>): List<SpeechSegment> {
    if (engine == TtsEngine.AZURE_USER_RESOURCE || engine == TtsEngine.AZURE_MANAGED) {
        return segments
            .map { it.copy(text = SpeechTextProcessor.stripAudioTags(it.text.withPauseElements()).trim()) }
            .filter { it.text.isNotEmpty() || it.pauseDurationMs > 0 }
    }
    val result = mutableListOf<SpeechSegment>()
    fun addText(raw: String, languageTag: String?) {
        val spoken = if (engine == TtsEngine.ELEVENLABS) raw else SpeechTextProcessor.stripAudioTags(raw)
        val plain = repeatedSpaces.replace(markupTag.replace(spoken, ""), " ").trim()
        if (plain.isNotEmpty()) result += SpeechSegment(plain, languageTag = languageTag)
    }
    fun addPause(millis: Long, languageTag: String?) {
        if (millis <= 0) return
        val last = result.lastOrNull()
        if (last == null) result += SpeechSegment("", millis, languageTag)
        else result[result.lastIndex] = last.copy(pauseDurationMs = last.pauseDurationMs + millis)
    }
    for (segment in segments) {
        val text = segment.text.withPauseElements()
        var index = 0
        for (pause in pauseElement.findAll(text)) {
            addText(text.substring(index, pause.range.first), segment.languageTag)
            addPause(pauseMillis(pause.groupValues[1]), segment.languageTag)
            index = pause.range.last + 1
        }
        addText(text.substring(index), segment.languageTag)
        addPause(segment.pauseDurationMs, segment.languageTag)
    }
    return result
}
