package io.github.jdreioe.wingmate.infrastructure

import nl.adaptivity.xmlutil.EventType
import nl.adaptivity.xmlutil.XmlReader
import nl.adaptivity.xmlutil.xmlStreaming

/** A .docx part that is not well-formed XML, or declares a DTD that a Word document never has. */
internal class DocxXmlException : Exception("Word document XML could not be read")

/**
 * Turns WordprocessingML into the text `SpeechScreenImport` reads: one paragraph per `w:p`,
 * separated by blank lines, with heading paragraphs as `# text` lines.
 *
 * Headings come from `word/styles.xml` rather than style IDs, which Word localizes
 * (Danish Word names "Heading 1" `Overskrift1`). Elements are matched by local name so
 * Strict OOXML documents, which use another namespace, read the same way.
 */
internal object DocxSpeechText {
    fun convert(documentXml: String, stylesXml: String?): String {
        val headings = stylesXml?.let(::headingStyles) ?: HeadingStyles.None
        val paragraphs = mutableListOf<String>()
        val open = ArrayDeque<Paragraph>()
        readElements(documentXml) { event, path, reader ->
            val parent = path.getOrNull(path.lastIndex - 1)
            when (event) {
                EventType.START_ELEMENT -> when (reader.localName) {
                    "p" -> open.addLast(Paragraph())
                    "pStyle" -> if (parent == "pPr" && path.inParagraphProperties()) open.lastOrNull()?.styleId = reader.value()
                    "outlineLvl" -> if (parent == "pPr" && path.inParagraphProperties()) {
                        open.lastOrNull()?.outlineLevel = reader.value()?.toIntOrNull()
                    }
                    "tab" -> if (parent == "r") open.lastOrNull()?.text?.append(' ')
                    "br", "cr" -> if (parent == "r") open.lastOrNull()?.text?.append('\n')
                    "noBreakHyphen" -> if (parent == "r") open.lastOrNull()?.text?.append('-')
                }
                EventType.END_ELEMENT -> if (reader.localName == "p") {
                    open.removeLastOrNull()?.toSpeechText(headings)?.let(paragraphs::add)
                }
                // Deleted text is `w:delText`, so only `w:t` inside a run is kept.
                else -> if (path.lastOrNull() == "t" && parent == "r") open.lastOrNull()?.text?.append(reader.text)
            }
        }
        return paragraphs.joinToString("\n\n")
    }

    /** `pStyle` and `outlineLvl` count only in a paragraph's own `pPr`, not in a tracked-change record. */
    private fun List<String>.inParagraphProperties(): Boolean = getOrNull(lastIndex - 2) == "p"

    private class Paragraph {
        val text = StringBuilder()
        var styleId: String? = null
        var outlineLevel: Int? = null

        fun toSpeechText(headings: HeadingStyles): String? {
            // A blank line would split the paragraph in two, so empty lines from repeated breaks go.
            val lines = text.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) return null
            val isHeading = outlineLevel?.let { it < BODY_TEXT_LEVEL } ?: headings.isHeading(styleId)
            return if (isHeading) "# " + lines.joinToString(" ") { it.trim() } else lines.joinToString("\n")
        }
    }

    private class StyleInfo(val basedOn: String?, val namedHeading: Boolean, val outlineLevel: Int?)

    private class HeadingStyles(private val styles: Map<String, StyleInfo>, private val defaultStyleId: String?) {
        fun isHeading(styleId: String?): Boolean = isHeading(styleId ?: defaultStyleId, emptySet())

        private fun isHeading(styleId: String?, seen: Set<String>): Boolean {
            val style = styleId?.let(styles::get) ?: return false
            if (style.namedHeading) return true
            style.outlineLevel?.let { return it < BODY_TEXT_LEVEL }
            // A style based on a heading inherits its outline level.
            return style.basedOn != null && style.basedOn !in seen && isHeading(style.basedOn, seen + styleId)
        }

        companion object {
            val None = HeadingStyles(emptyMap(), null)
        }
    }

    private fun headingStyles(stylesXml: String): HeadingStyles {
        val styles = mutableMapOf<String, StyleInfo>()
        var defaultStyleId: String? = null
        var id: String? = null
        var basedOn: String? = null
        var namedHeading = false
        var outlineLevel: Int? = null
        readElements(stylesXml) { event, path, reader ->
            val parent = path.getOrNull(path.lastIndex - 1)
            when (event) {
                EventType.START_ELEMENT -> when (reader.localName) {
                    "style" -> if (reader.attribute("type") == "paragraph") {
                        id = reader.attribute("styleId")
                        if (reader.attribute("default") in setOf("1", "true", "on")) defaultStyleId = id
                        basedOn = null
                        namedHeading = false
                        outlineLevel = null
                    }
                    "name" -> if (parent == "style") namedHeading = reader.value()?.let(::isHeadingName) == true
                    "basedOn" -> if (parent == "style") basedOn = reader.value()
                    "outlineLvl" -> if (parent == "pPr" && path.getOrNull(path.lastIndex - 2) == "style") {
                        outlineLevel = reader.value()?.toIntOrNull()
                    }
                }
                EventType.END_ELEMENT -> if (reader.localName == "style") {
                    id?.let { styles[it] = StyleInfo(basedOn, namedHeading, outlineLevel) }
                    id = null
                }
                else -> Unit
            }
        }
        return HeadingStyles(styles, defaultStyleId)
    }

    /** Word's built-in names stay English in every language: `heading 1`…`heading 9` and `Title`. */
    private fun isHeadingName(name: String): Boolean {
        val normalized = name.trim().lowercase()
        return normalized == "title" || headingName.matches(normalized)
    }

    private val headingName = Regex("heading [1-9]")

    /** `w:outlineLvl` 9 is body text; 0–8 are heading levels. */
    private const val BODY_TEXT_LEVEL = 9

    /**
     * Streams [xml] to [onEvent] with the local names of the open elements (the current
     * element last), skipping `mc:Fallback` copies of content Word also stores as `mc:Choice`.
     */
    private inline fun readElements(xml: String, onEvent: (EventType, List<String>, XmlReader) -> Unit) {
        val reader = try {
            xmlStreaming.newGenericReader(xml)
        } catch (_: Exception) {
            throw DocxXmlException()
        }
        val path = mutableListOf<String>()
        var skippedDepth = 0
        try {
            while (reader.hasNext()) {
                val event = reader.next()
                when (event) {
                    EventType.DOCDECL -> throw DocxXmlException()
                    EventType.START_ELEMENT -> {
                        if (skippedDepth > 0 || reader.localName == "Fallback") {
                            skippedDepth++
                            continue
                        }
                        path += reader.localName
                        onEvent(event, path, reader)
                    }
                    EventType.END_ELEMENT -> {
                        if (skippedDepth > 0) {
                            skippedDepth--
                            continue
                        }
                        onEvent(event, path, reader)
                        path.removeLastOrNull()
                    }
                    EventType.TEXT, EventType.CDSECT, EventType.IGNORABLE_WHITESPACE, EventType.ENTITY_REF ->
                        if (skippedDepth == 0) onEvent(event, path, reader)
                    else -> Unit
                }
            }
        } catch (error: DocxXmlException) {
            throw error
        } catch (_: Exception) {
            throw DocxXmlException()
        } finally {
            reader.close()
        }
    }

    private fun XmlReader.attribute(localName: String): String? =
        (0 until attributeCount).firstOrNull { getAttributeLocalName(it) == localName }?.let(::getAttributeValue)

    private fun XmlReader.value(): String? = attribute("val")
}
