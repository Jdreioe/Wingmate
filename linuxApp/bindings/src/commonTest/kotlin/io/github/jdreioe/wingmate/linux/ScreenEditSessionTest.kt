package io.github.jdreioe.wingmate.linux

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalEncodingApi::class)
class ScreenEditSessionTest {
    private class Fixture {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "wingmate-edit-${Random.nextLong()}"
        val syncParent = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "wingmate-edit-sync-${Random.nextLong()}"
        var failSave = false
        private val fs = object : ForwardingFileSystem(FileSystem.SYSTEM) {
            override fun atomicMove(source: Path, target: Path) {
                if (failSave && target == dir / "state.json") error("simulated write failure")
                super.atomicMove(source, target)
            }
        }
        var core = LinuxCore(dir.toString(), fileSystem = fs)
        fun response(method: String, params: String = "{}") =
            Json.parseToJsonElement(core.callJson(method, params)).jsonObject

        fun call(method: String, params: String = "{}"): JsonElement =
            response(method, params)["ok"] ?: error("Failed $method: ${response(method, params)}")

        private val set = call("screens.create", """{"name":"TwoPage","rows":3,"columns":3}""")
            .jsonObject.getValue("boardSet").jsonObject
        val id = set.getValue("id").jsonPrimitive.content
        val home = set.getValue("rootBoardId").jsonPrimitive.content
        val screen = """{"boardSetId":"$id"}"""
        val second = call("screens.addPage", """{"boardSetId":"$id","name":"Second"}""")
            .jsonObject.getValue("board").jsonObject.getValue("id").jsonPrimitive.content
        val photo = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        val wavBase64: String = run {
            val data = ByteArray(64)
            val header = "RIFF".encodeToByteArray() +
                byteArrayOf(100, 0, 0, 0) +
                "WAVEfmt ".encodeToByteArray() +
                byteArrayOf(16, 0, 0, 0, 1, 0, 1, 0, 0x80.toByte(), 0x3E, 0, 0, 0, 0x7D, 0, 0, 2, 0, 16, 0) +
                "data".encodeToByteArray() +
                byteArrayOf(64, 0, 0, 0) +
                data
            Base64.encode(header)
        }

        init {
            call("screens.upsertButton", """{"boardId":"$home","row":0,"col":0,"label":"A","linkedBoardId":"$second","imageUrl":"$photo","columnSpan":2}""")
            call("screens.upsertButton", """{"boardId":"$second","row":0,"col":0,"label":"B","linkedBoardId":"$home"}""")
        }

        fun page(board: String = home) = call("screens.snapshot", """{"boardId":"$board"}""")
        fun begin() = call("screens.beginEdit", screen)
        fun undo() = call("screens.undoEdit", screen)
        fun decision(value: String) = """{"boardSetId":"$id","decision":"$value"}"""
        fun finish(value: String) = call("screens.finishEdit", decision(value))
        fun persisted() = Json.decodeFromString<LinuxStateSnapshot>(fs.read(dir / "state.json") { readUtf8() })
        fun reopen() {
            core.close()
            core = LinuxCore(dir.toString(), fileSystem = fs)
        }
    }

    private fun fixture(test: Fixture.() -> Unit) {
        val fixture = Fixture()
        try {
            fixture.test()
        } finally {
            fixture.core.close()
            FileSystem.SYSTEM.deleteRecursively(fixture.dir)
            FileSystem.SYSTEM.deleteRecursively(fixture.syncParent)
        }
    }

    @Test
    fun undoRestoresLinkedPagesMediaSettingsAndSkipsPromptWhenClean() = fixture {
        val original = persisted()
        val firstPage = page()
        val secondPage = page(second)
        val buttonAId = firstPage.jsonObject.getValue("cells").jsonArray.first().jsonObject.getValue("buttonId").jsonPrimitive.content

        begin()
        // Move & resize
        call("screens.moveCell", """{"boardId":"$home","fromRow":0,"fromCol":0,"toRow":1,"toCol":0}""")
        val moved = page()
        assertTrue(moved != firstPage)
        call("screens.resizeCell", """{"boardId":"$home","row":1,"col":0,"rowSpan":2,"columnSpan":2}""")
        assertTrue(page() != moved)
        undo()
        assertEquals(moved, page())
        undo()
        assertEquals(firstPage, page())

        // Upsert (clear image + change span) -> single undo step
        call("screens.upsertButton", """{"boardId":"$home","row":0,"col":0,"label":"C","clearImage":true,"columnSpan":1}""")
        assertTrue(page() != firstPage)
        undo()
        assertEquals(firstPage, page())

        // Button style property + recording + bulk visibility + message bar + page settings + background
        call("screens.setButtonProperty", """{"boardId":"$home","buttonId":"$buttonAId","field":"shape","value":"pill"}""")
        assertTrue(page() != firstPage)
        undo()
        assertEquals(firstPage, page())

        call("screens.setRecording", """{"boardId":"$home","buttonId":"$buttonAId","recording":"$wavBase64"}""")
        assertTrue(page() != firstPage)
        undo()
        assertEquals(firstPage, page())

        call("screens.setButtonsHidden", """{"boardSetId":"$id","boardId":"$home","scope":"page","hidden":true}""")
        assertTrue(page() != firstPage)
        undo()
        assertEquals(firstPage, page())

        call("screens.updateMessageBarActions", """{"boardSetId":"$id","boardId":"$home","actions":["Speak"]}""")
        assertTrue(page() != firstPage)
        undo()
        assertEquals(firstPage, page())

        call(
            "screens.updateSettings",
            """{"boardSetId":"$id","boardId":"$home","forPage":true,"background":{"color":"#112233","image":"$photo","fit":"Fit"}}""",
        )
        assertTrue(page() != firstPage)
        undo()
        assertEquals(firstPage, page())

        // Change starting Page and delete original home Page -> undo both restores links, media, and root
        call("screens.setStartPage", """{"boardSetId":"$id","boardId":"$second"}""")
        call("screens.deletePage", """{"boardSetId":"$id","boardId":"$home"}""")
        assertTrue(page(second) != secondPage)
        assertEquals(original, persisted())
        undo()
        assertEquals(firstPage, page())
        assertEquals(secondPage, page(second))
        undo()

        // Clean draft skips decision prompt
        assertFalse("needsDecision" in finish("check").jsonObject)
        reopen()
        assertEquals(firstPage, page())
        assertEquals(secondPage, page(second))
        assertEquals(home, persisted().boardSets.single().rootBoardId)
    }

    @Test
    fun discardAndRetryKeepMessagesAndOnlyPublishTheSavedGraph() = fixture {
        val firstPage = page()
        call("session.editText", """{"text":"H"}""")
        call("session.holdOrSwap")
        call("session.editText", """{"text":"A"}""")
        fun messages() = call("session.state").jsonObject.let { it["activeText"] to it["heldText"] }
        val originalMessages = messages()

        begin()
        val remove = """{"boardSetId":"$id","boardId":"$second"}"""
        call("screens.deletePage", remove)
        assertTrue(finish("check").jsonObject.getValue("needsDecision").jsonPrimitive.boolean)
        // Published list still sees both Pages while draft is uncommitted
        assertEquals(2, call("screens.list").jsonArray.single().jsonObject.getValue("pages").jsonArray.size)
        finish("discard")
        reopen()
        assertEquals(firstPage, page())

        begin()
        call("screens.deletePage", remove)
        call(
            "screens.updateSettings",
            """{"boardSetId":"$id","boardId":"$home","forPage":true,"background":{"color":"#224466","image":"$photo","fit":"Fill"}}""",
        )
        val draft = page()
        assertTrue(draft != firstPage)
        failSave = true
        assertTrue("error" in response("screens.finishEdit", decision("save")))
        assertEquals(2, persisted().boards.size)
        assertEquals(draft, page())
        failSave = false
        val savedReply = finish("save").jsonObject
        assertTrue(savedReply.getValue("saved").jsonPrimitive.boolean)
        reopen()
        // Materialized background image URL changed from data: URL to local file URL, so verify persisted fields
        val savedBoard = persisted().boards.single()
        assertEquals(home, savedBoard.id)
        assertEquals("#224466", savedBoard.backgroundColor)
        assertTrue(savedBoard.images.all { it.path != null && it.url?.startsWith("data:") != true })
        assertEquals(originalMessages, messages())
    }

    @Test
    fun lockAndCompetingWriterCannotBeOverriddenBySaving() = fixture {
        begin()
        call("screens.clearButton", """{"boardId":"$home","row":0,"col":0}""")
        val draft = page()
        val access = """{"code":"${Random.nextInt(1000, 10000)}"}"""
        call("editingAccess.setCode", access)
        call("editingAccess.lock")
        assertTrue("error" in response("screens.finishEdit", decision("save")))
        call("editingAccess.unlock", access)
        call("screens.toggleLock", screen)
        assertTrue("error" in response("screens.finishEdit", decision("save")))
        assertTrue("error" in response("screens.undoEdit", screen))
        call("screens.toggleLock", screen)
        finish("discard")

        begin()
        call("screens.clearButton", """{"boardId":"$home","row":0,"col":0}""")
        call("editingAccess.clear", access)
        val other = LinuxCore(dir.toString())
        try {
            val result = other.callJson("screens.rename", """{"boardSetId":"$id","name":"Newer"}""")
            assertTrue("ok" in Json.parseToJsonElement(result).jsonObject)
        } finally {
            other.close()
        }
        val saveErr = response("screens.finishEdit", decision("save"))
        assertTrue("error" in saveErr)
        assertEquals(draft, page())
        finish("discard")
        reopen()
        assertTrue(page() != draft && persisted().boardSets.single().name == "Newer")
    }

    @Test
    fun unfinishedEditsStayOutOfAutomaticSyncUntilSaved() = fixture {
        FileSystem.SYSTEM.createDirectories(syncParent)
        call("sync.connect", """{"path":${Json.encodeToString(syncParent.toString())}}""")
        val syncFolder = syncParent / "Wingmate"
        val initialObz = FileSystem.SYSTEM.list(syncFolder).single { it.name.endsWith(".obz") }
        val initialBytes = FileSystem.SYSTEM.read(initialObz) { readByteArray() }

        begin()
        call("screens.upsertButton", """{"boardId":"$home","row":2,"col":2,"label":"UnsavedDraftWord"}""")
        // Even if sync.refresh runs during an edit session, unfinished edits are never exported
        call("sync.refresh", """{"activeId":"$id"}""")
        val duringEditBytes = FileSystem.SYSTEM.read(initialObz) { readByteArray() }
        assertTrue(initialBytes.contentEquals(duringEditBytes))

        // After Save, sync publishes the updated Screen
        finish("save")
        call("sync.refresh", """{"activeId":""}""")
        val afterSaveBytes = FileSystem.SYSTEM.read(initialObz) { readByteArray() }
        assertFalse(initialBytes.contentEquals(afterSaveBytes))
    }

    @Test
    fun dragMoveAndResizePreviewsMatchSharedGridRules() = fixture {
        call("screens.upsertButton", """{"boardId":"$home","row":1,"col":1,"label":"Blocker"}""")
        val snap = page().jsonObject
        val fieldsJson = snap.getValue("fieldItems").toString()

        // Valid move of 2x1 Button A from (0,0) to (2,0)
        val validMove = call(
            "screens.previewMove",
            """{"rows":3,"columns":3,"fields":$fieldsJson,"fromRow":0,"fromCol":0,"toRow":2,"toCol":0}""",
        ).jsonObject
        assertTrue(validMove.getValue("valid").jsonPrimitive.boolean)
        assertTrue(validMove.getValue("moved").jsonPrimitive.boolean)
        assertEquals(2, validMove.getValue("row").jsonPrimitive.content.toInt())
        assertEquals(0, validMove.getValue("column").jsonPrimitive.content.toInt())

        // Invalid move of 2x1 Button A to (1,0) where (1,1) is occupied by Blocker
        val blockedMove = call(
            "screens.previewMove",
            """{"rows":3,"columns":3,"fields":$fieldsJson,"fromRow":0,"fromCol":0,"toRow":1,"toCol":0}""",
        ).jsonObject
        assertFalse(blockedMove.getValue("valid").jsonPrimitive.boolean)
        assertEquals("occupied", blockedMove.getValue("reason").jsonPrimitive.content)

        // Out-of-bounds move of 2x1 Button A to (0,2)
        val oobMove = call(
            "screens.previewMove",
            """{"rows":3,"columns":3,"fields":$fieldsJson,"fromRow":0,"fromCol":0,"toRow":0,"toCol":2}""",
        ).jsonObject
        assertFalse(oobMove.getValue("valid").jsonPrimitive.boolean)
        assertEquals("bounds", oobMove.getValue("reason").jsonPrimitive.content)

        // Resize Button A from 1x2 to 1x3 (valid), vs 2x2 (blocked by Blocker at (1,1))
        val validResize = call(
            "screens.previewResize",
            """{"rows":3,"columns":3,"fields":$fieldsJson,"row":0,"col":0,"rowSpan":1,"columnSpan":3}""",
        ).jsonObject
        assertTrue(validResize.getValue("valid").jsonPrimitive.boolean)
        assertTrue(validResize.getValue("changed").jsonPrimitive.boolean)

        val blockedResize = call(
            "screens.previewResize",
            """{"rows":3,"columns":3,"fields":$fieldsJson,"row":0,"col":0,"rowSpan":2,"columnSpan":2}""",
        ).jsonObject
        assertFalse(blockedResize.getValue("valid").jsonPrimitive.boolean)
        assertEquals("occupied", blockedResize.getValue("reason").jsonPrimitive.content)
    }
}
