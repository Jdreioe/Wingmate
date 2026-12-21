package io.github.jdreioe.wingmate.domain.obf

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeechScreenEditTest {
    private val text = "Hej alle.\n\nTak fordi I kom.\n\nDet her er min tale.\n\n# Afslutning\n\nTo linjer\ni ét afsnit.\n\nFarvel."

    private fun speech(text: String = this.text, perPage: Int = 2, columns: Int = 1) =
        SpeechScreenImport.createGraph("speech", "Min tale", text, perPage, "Forrige", "Næste", 1L, columns)

    private fun BoardSetGraph.edit(text: String, name: String = "Min tale", perPage: Int = 2) = assertNotNull(
        SpeechScreenEdit.update(this, SpeechScreenSource(name, text, perPage), "Forrige", "Næste"),
    )

    private fun BoardSetGraph.changeButton(spoken: String, change: (ObfButton) -> ObfButton) = copy(
        boards = boards.map { board ->
            board.copy(buttons = board.buttons.map { if (it.vocalization == spoken) change(it) else it })
        },
    )

    private fun BoardSetGraph.spoken() = boards.map { board -> board.buttons.mapNotNull { it.vocalization } }

    @Test
    fun anImportedSpeechReadsBackAsItsOwnTextAndSavingItUnchangedKeepsEveryPage() {
        for (columns in 1..2) {
            val graph = speech(columns = columns)
            assertEquals(SpeechScreenSource("Min tale", text, 2), SpeechScreenEdit.source(graph))
            val update = graph.edit(text)
            assertEquals(graph, update.graph)
            assertEquals(0, update.lostButtons)
        }
    }

    @Test
    fun aShortSpeechKeepsTheRoomItsPageHad() {
        assertEquals(4, SpeechScreenEdit.source(speech("Hej.", perPage = 4))?.paragraphsPerPage)
        assertEquals(8, SpeechScreenEdit.source(speech("Hej.", perPage = 8, columns = 2))?.paragraphsPerPage)
    }

    @Test
    fun repeatedHeadingsStaySeparateSections() {
        val repeated = "# Vers\n\nEt.\n\n# Vers\n\nTo."
        assertEquals(repeated, SpeechScreenEdit.source(speech(repeated))?.text)
    }

    @Test
    fun aParagraphThatMovesToAnotherPageBringsItsLookImageAndRecording() {
        val graph = speech().changeButton("Hej alle.") {
            it.copy(label = "Hej", backgroundColor = "#ff0000", imageId = "image", soundId = "sound")
        }.let { graph ->
            graph.copy(boards = graph.boards.mapIndexed { index, board ->
                // Every Page numbers its media itself, so the same id means different files.
                board.copy(
                    images = listOf(ObfImage(id = "image", path = "page-$index.png")),
                    sounds = listOf(ObfSound(id = "sound", path = "page-$index.m4a")),
                )
            })
        }.changeButton("Det her er min tale.") { it.copy(imageId = "image", soundId = "sound") }

        val update = graph.edit("Ny åbning.\n\nTak fordi I kom.\n\nDet her er min tale.\n\nHej alle.")

        assertEquals(0, update.lostButtons)
        val page = update.graph.boards[1]
        val (resident, moved) = page.buttons
        assertEquals("Hej", moved.label)
        assertEquals("#ff0000", moved.backgroundColor)
        assertEquals("page-0.png", page.images.single { it.id == moved.imageId }.path)
        assertEquals("page-0.m4a", page.sounds.single { it.id == moved.soundId }.path)
        assertEquals("page-1.png", page.images.single { it.id == resident.imageId }.path)
        assertEquals("page-1.m4a", page.sounds.single { it.id == resident.soundId }.path)
    }

    @Test
    fun growingAndShrinkingKeepsTheScreenItsPagesAndWorkingLinks() {
        val graph = speech().let { it.copy(boardSet = it.boardSet.copy(cacheWholeSentences = false)) }
        val longer = graph.edit("A.\n\nB.\n\nC.\n\nD.\n\nE.\n\nF.\n\nG.", name = " Ny tale ").graph
        assertEquals(listOf(listOf("A.", "B."), listOf("C.", "D."), listOf("E.", "F."), listOf("G.")), longer.spoken())
        assertEquals(graph.boards.map { it.id }, longer.boards.take(3).map { it.id })
        assertEquals("speech", longer.boardSet.id)
        assertEquals("Ny tale", longer.boardSet.name)
        assertFalse(longer.boardSet.cacheWholeSentences)
        assertEquals("Ny tale · 4", longer.boards.last().name)
        assertEquals(7, assertNotNull(SpeechScreenEdit.source(longer)).text.split("\n\n").size)

        val shorter = longer.edit("A.").graph
        assertEquals(listOf(graph.boardSet.rootBoardId), shorter.boardSet.boardIds)
        assertTrue(shorter.boards.single().buttons.none { it.loadBoard != null })
    }

    @Test
    fun onlyCustomizedButtonsWithoutAMatchingParagraphCountAsLost() {
        val graph = speech().changeButton("Farvel.") { it.copy(backgroundColor = "#00ff00") }
        assertEquals(0, graph.edit(text.replace("Hej alle.", "Goddag.")).lostButtons)
        assertEquals(1, graph.edit(text.replace("Farvel.", "Vi ses.")).lostButtons)
    }

    @Test
    fun repeatedParagraphsEachKeepTheirOwnButton() {
        val graph = speech("Kom så!\n\nKom så!").let { graph ->
            val board = graph.boards.single()
            graph.copy(boards = listOf(board.copy(
                buttons = listOf(board.buttons[0], board.buttons[1].copy(backgroundColor = "#0000ff")),
            )))
        }
        val buttons = graph.edit("Kom så!\n\nKom så!\n\nKom så!", perPage = 3).graph.boards.single().buttons
        assertEquals(listOf(null, "#0000ff", null), buttons.map { it.backgroundColor })
        assertEquals(3, buttons.map { it.id }.distinct().size)
    }

    @Test
    fun aParagraphWithAPageLinkStaysInTheTextAndLosesOnlyALinkToARemovedPage() {
        val graph = speech()
        val linked = graph.changeButton("Hej alle.") { it.copy(loadBoard = ObfLoadBoard(id = graph.boards[1].id)) }
        assertEquals(text, SpeechScreenEdit.source(linked)?.text)

        val onePage = linked.edit("Hej alle.").graph
        assertEquals(listOf(listOf("Hej alle.")), onePage.spoken())
        assertNull(onePage.boards.single().buttons.single().loadBoard)
    }

    @Test
    fun screensThatAreNotAPlainSpeechAreNotOfferedAsText() {
        val graph = speech()
        val ordinary = ObfBoard("open-board-0.1", "home", buttons = listOf(ObfButton("b", "Ja")), grid = ObfGrid(1, 1, listOf(listOf("b"))))
        assertFalse(SpeechScreenEdit.isSpeechPage(ordinary))
        assertTrue(SpeechScreenEdit.isSpeechPage(graph.boards.first()))
        assertNull(SpeechScreenEdit.source(BoardSetGraph(ObfBoardSet("s", "S", "home", listOf("home"), createdAt = 1, updatedAt = 1), listOf(ordinary))))

        val withExtraPage = graph.copy(
            boardSet = graph.boardSet.copy(boardIds = graph.boardSet.boardIds + "home"), boards = graph.boards + ordinary,
        )
        assertNull(SpeechScreenEdit.source(withExtraPage))
    }
}
