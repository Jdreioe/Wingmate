package io.github.jdreioe.wingmate.domain.obf

/** An existing speech Screen as editable text, in the same format a speech is imported from. */
data class SpeechScreenSource(val name: String, val text: String, val paragraphsPerPage: Int)

/** The outcome of saving edited speech text back into its Screen. */
sealed interface SpeechUpdateResult {
    data class Saved(val boardSet: ObfBoardSet) : SpeechUpdateResult

    /** Nothing was saved: [count] Buttons with their own look, recording or actions have no matching paragraph. */
    data class WouldLoseButtons(val count: Int) : SpeechUpdateResult

    /** Nothing was saved: the Screen is gone, locked, or no longer laid out as a speech. */
    data object NotEditable : SpeechUpdateResult
}

/**
 * Turns a speech Screen back into text and applies edited text to the same Screen.
 *
 * The text is rebuilt from the Pages instead of stored beside them, so Screens imported by older
 * versions can be edited, and changes made to single Buttons are part of the text.
 */
object SpeechScreenEdit {
    class Update(val graph: BoardSetGraph, val lostButtons: Int)

    private val paragraphButtonId = Regex(".*-p\\d+-paragraph-\\d+")
    private val numberedPageName = Regex("(.*) · (\\d+)")
    private val blankLines = Regex("\\n[ \\t]*(?:\\n[ \\t]*)+")

    /** Whether [board] was generated from a speech. Cheap enough to decide if a Screen offers Edit speech. */
    fun isSpeechPage(board: ObfBoard): Boolean = board.buttons.any { paragraphButtonId.matches(it.id) }

    /** The Screen's text, or null when its Pages are not a plain first-to-last speech. */
    fun source(graph: BoardSetGraph): SpeechScreenSource? {
        val pages = speechPages(graph) ?: return null
        val sections = sections(graph.boardSet.name, pages)
        val text = sections.mapIndexed { index, section ->
            val heading = "# ${section.name}".takeUnless { index == 0 && section.name == graph.boardSet.name.trim() }
            (listOfNotNull(heading) + section.pages.flatMap { it.paragraphs }.mapNotNull(::textOf)).joinToString("\n\n")
        }.filter(String::isNotEmpty).joinToString("\n\n")
        return SpeechScreenSource(graph.boardSet.name, text, paragraphsPerPage(sections))
    }

    /**
     * Rebuilds the Pages from [edited] while keeping the Screen, its settings and its Page IDs.
     * A paragraph that still exists keeps its Button, wherever it moves. Returns null when
     * [graph] is not a plain speech.
     */
    fun update(
        graph: BoardSetGraph,
        edited: SpeechScreenSource,
        previousLabel: String,
        nextLabel: String,
    ): Update? {
        val oldPages = speechPages(graph) ?: return null
        val generated = SpeechScreenImport.createGraph(
            id = graph.boardSet.id, name = edited.name, text = edited.text,
            paragraphsPerPage = edited.paragraphsPerPage, previousLabel = previousLabel, nextLabel = nextLabel,
            now = graph.boardSet.updatedAt, columns = columns(oldPages),
        )
        val takenPageIds = graph.boards.mapTo(mutableSetOf()) { it.id }
        val pageIds = generated.boards.indices.map { index ->
            oldPages.getOrNull(index)?.board?.id ?: freeId("${graph.boardSet.id}-page-", index, takenPageIds)
        }
        val removedPageIds = graph.boards.map { it.id }.filterNot { it in pageIds }
        val takenButtonIds = graph.boards.flatMapTo(mutableSetOf()) { board -> board.buttons.map { it.id } }
        // Repeated paragraphs are matched in order, so each keeps its own Button.
        val reusable = oldPages.flatMap { page -> page.paragraphs.map { it to page.board } }
            .groupBy { (button, _) -> textOf(button) }
            .mapValues { (_, buttons) -> ArrayDeque(buttons) }

        val boards = generated.boards.mapIndexed { index, page ->
            val old = oldPages.getOrNull(index)
            val media = PageMedia(old?.board)
            val buttons = page.buttons.associate { button ->
                val target = button.loadBoard?.id?.let { id -> generated.boards.indexOfFirst { it.id == id } }
                button.id to when (target) {
                    null -> reusable[textOf(button)]?.removeFirstOrNull()
                        ?.let { (kept, source) -> media.adopt(kept.withoutLinksTo(removedPageIds), source) }
                        ?: button.copy(id = freeId("${graph.boardSet.id}-p$index-paragraph-", 0, takenButtonIds))
                    else -> {
                        val previousLink = if (target < index) old?.previous else old?.next
                        val direction = if (target < index) "previous" else "next"
                        (previousLink?.let { media.adopt(it, old!!.board) }
                            ?: button.copy(id = freeId("${graph.boardSet.id}-p$index-$direction-", 0, takenButtonIds)))
                            .copy(loadBoard = ObfLoadBoard(id = pageIds[target]))
                    }
                }
            }
            (old?.board ?: page).copy(
                id = pageIds[index],
                name = page.name,
                buttons = buttons.values.toList(),
                images = media.images,
                sounds = media.sounds,
                grid = page.grid?.let { grid ->
                    grid.copy(order = grid.order.map { row -> row.map { id -> id?.let { buttons.getValue(it).id } } })
                },
            )
        }
        val updated = BoardSetGraph(
            graph.boardSet.copy(name = edited.name.trim(), rootBoardId = pageIds.first(), boardIds = pageIds),
            boards,
        )
        updated.requireValid()
        return Update(updated, lostButtons = reusable.values.sumOf { left -> left.count { (button, _) -> isCustomized(button) } })
    }

    private class SpeechPage(
        val board: ObfBoard,
        val paragraphs: List<ObfButton>,
        val previous: ObfButton?,
        val next: ObfButton?,
    )

    private class Section(val name: String, val pages: MutableList<SpeechPage>)

    /** Images and sounds belong to a Page, so a Button that moves brings its own along. */
    private class PageMedia(page: ObfBoard?) {
        private val background = page?.backgroundImage?.imageId
        val images = page?.images.orEmpty().filterTo(mutableListOf()) { it.id == background }
        val sounds = mutableListOf<ObfSound>()

        fun adopt(button: ObfButton, source: ObfBoard): ObfButton {
            var adopted = button
            source.images.firstOrNull { it.id == button.imageId }?.let { image ->
                val clash = images.firstOrNull { it.id == image.id }
                val stored = if (clash == null || clash == image) image else image.copy(id = "${image.id}-${button.id}")
                if (clash != image) images += stored
                adopted = adopted.copy(imageId = stored.id)
            }
            source.sounds.firstOrNull { it.id == button.soundId }?.let { sound ->
                val clash = sounds.firstOrNull { it.id == sound.id }
                val stored = if (clash == null || clash == sound) sound else sound.copy(id = "${sound.id}-${button.id}")
                if (clash != sound) sounds += stored
                adopted = adopted.copy(soundId = stored.id)
            }
            return adopted
        }
    }

    /** The Pages from first to last, or null when they branch, are unreachable, or hold more than Buttons. */
    private fun speechPages(graph: BoardSetGraph): List<SpeechPage>? {
        val boards = mutableListOf(graph.rootBoard ?: return null)
        while (true) {
            val unvisited = boards.last().buttons.mapNotNull { graph.resolveLinkedBoard(it.loadBoard) }
                .distinctBy { it.id }
                .filterNot { linked -> boards.any { it.id == linked.id } }
            if (unvisited.isEmpty()) break
            boards += unvisited.singleOrNull() ?: return null
        }
        if (boards.size != graph.boards.size || boards.none(::isSpeechPage)) return null
        return boards.mapIndexed { index, board ->
            val grid = board.grid ?: return null
            if (OBF_PAGE_ELEMENTS_EXTENSION in board.extensions) return null
            // A paragraph may also have been given a Page link; it is still a paragraph.
            fun linkTo(page: ObfBoard?) = page?.let {
                board.buttons.firstOrNull { button ->
                    !paragraphButtonId.matches(button.id) && graph.resolveLinkedBoard(button.loadBoard)?.id == page.id
                }
            }
            val previous = linkTo(boards.getOrNull(index - 1))
            val next = linkTo(boards.getOrNull(index + 1))
            val byId = board.buttons.associateBy { it.id }
            val inReadingOrder = grid.order.flatten().mapNotNull { byId[it] } + board.buttons
            SpeechPage(board, inReadingOrder.distinctBy { it.id }.filter { it != previous && it != next }, previous, next)
        }
    }

    /** Joins "Opening · 1", "Opening · 2" back into the one section they were split from. */
    private fun sections(screenName: String, pages: List<SpeechPage>): List<Section> {
        val names = pages.map { it.board.name.orEmpty().trim().ifEmpty { screenName.trim() } }
        fun numbered(index: Int) = names.getOrNull(index)?.let(numberedPageName::matchEntire)
            ?.let { it.groupValues[1] to it.groupValues[2].toIntOrNull() }
        val sections = mutableListOf<Section>()
        var number = 0
        pages.forEachIndexed { index, page ->
            val name = numbered(index)
            when {
                name != null && number > 0 && name == sections.last().name to number + 1 -> {
                    sections.last().pages += page
                    number++
                }
                name != null && name.second == 1 && numbered(index + 1) == name.first to 2 -> {
                    sections += Section(name.first, mutableListOf(page))
                    number = 1
                }
                else -> {
                    sections += Section(names[index], mutableListOf(page))
                    number = 0
                }
            }
        }
        return sections
    }

    /** A Page that ran over into the next one was full; otherwise the grid shows how many fit. */
    private fun paragraphsPerPage(sections: List<Section>): Int {
        val pages = sections.flatMap { it.pages }
        val fullPages = sections.flatMap { it.pages.dropLast(1) }
        val count = fullPages.maxOfOrNull { it.paragraphs.size }
            ?: pages.maxOf { ((it.board.grid?.rows ?: 1) - 1) * columns(pages) }
        return count.coerceIn(1, SpeechScreenImport.MAX_PARAGRAPHS_PER_PAGE)
    }

    /** One column repeats a paragraph across both cells of its row; two columns never do. */
    private fun columns(pages: List<SpeechPage>): Int {
        val paragraphRows = pages.flatMap { page ->
            val ids = page.paragraphs.map { it.id }
            page.board.grid?.order.orEmpty().filter { row -> row.any { it in ids } }
        }
        return if (paragraphRows.any { row -> row.filterNotNull().let { it.size != it.distinct().size } }) 1 else 2
    }

    /** What the Button says, as one paragraph; null when it has no words. */
    private fun textOf(button: ObfButton): String? =
        (button.vocalization?.takeIf(String::isNotBlank) ?: button.label).orEmpty()
            .replace("\r\n", "\n").replace('\r', '\n').trim().replace(blankLines, "\n").ifEmpty { null }

    private fun isCustomized(button: ObfButton): Boolean {
        val text = textOf(button) ?: return true
        return button != ObfButton(id = button.id, label = SpeechScreenImport.buttonLabel(text), vocalization = text)
    }

    private fun ObfButton.withoutLinksTo(pageIds: List<String>): ObfButton =
        pageIds.fold(this) { button, id ->
            (if (button.loadBoard?.id == id) button.copy(loadBoard = null) else button).withoutAlternateLinksTo(id)
        }

    private fun freeId(prefix: String, start: Int, taken: MutableSet<String>): String =
        generateSequence(start) { it + 1 }.map { "$prefix$it" }.first(taken::add)
}
