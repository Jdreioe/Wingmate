package io.github.jdreioe.wingmate.linux

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.openZip
import okio.use
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LinuxCoreTest {
    @Test
    fun exportSnapshotsOverridesRecordingsPausesAndLanguagesWithoutSpeaking() {
        val dir = tempDir()
        val path = dir / "clip.wav"
        FileSystem.SYSTEM.write(path) { writeUtf8("fixture") }
        FileSystem.SYSTEM.write(dir / "session.json") {
            writeUtf8("""{"activeMessage":{"parts":[
                {"displayText":"A","spokenText":"Alpha [0.2s]"},
                {"displayText":"B","recordingPath":"$path"},
                {"displayText":"C","spokenText":"Charlie","languageTag":"fr-CA","recordingPath":"$dir/missing.wav"}
            ]},"heldMessage":{"parts":[{"displayText":"Held"}]}}""")
        }
        val (core, host) = newCore(dir)
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok")
        try {
            call("speech.setSystemVoices", """{"voices":[{"name":"English","language":"en-US"},{"name":"French","language":"fr-CA"}]}""")
            val before = kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(5000) {
                    var state = call("session.state")
                    while (!state.jsonObject.getValue("isLoaded").jsonPrimitive.boolean) {
                        kotlinx.coroutines.delay(10)
                        state = call("session.state")
                    }
                    state
                }
            }
            val plan = call("session.prepareAudioExport").jsonArray.map { it.jsonObject }
            assertEquals(before, call("session.state"))
            assertEquals("Held", before.jsonObject.getValue("heldText").jsonPrimitive.content)
            call("session.editText", """{"text":"Next"}""")
            assertEquals("Next", call("session.state").jsonObject.getValue("activeText").jsonPrimitive.content)
            assertEquals(listOf("speech", "pause", "recording", "speech"), plan.map { it.getValue("type").jsonPrimitive.content })
            assertEquals("Alpha", plan[0].getValue("text").jsonPrimitive.content)
            assertEquals(200, plan[1].getValue("millis").jsonPrimitive.int)
            assertEquals(path.toString(), plan[2].getValue("path").jsonPrimitive.content)
            assertEquals("Charlie", plan[3].getValue("text").jsonPrimitive.content)
            assertEquals("French", plan[3].getValue("voice").jsonObject.getValue("name").jsonPrimitive.content)
            assertTrue(host.spoken.isEmpty() && host.playedFiles.isEmpty())
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun cloudExportWaitsForExplicitRenderAndKeepsTheChosenProvider() {
        val dir = tempDir()
        var posts = 0
        val client = HttpClient(MockEngine { request ->
            if (request.method.value == "POST") {
                posts++
                respond(byteArrayOf(1, 2, 3))
            } else {
                respond("""[{"Name":"Microsoft Server Speech Text to Speech Voice (en-US, JennyNeural)","ShortName":"en-US-JennyNeural","Gender":"Female","Locale":"en-US","DisplayName":"Jenny"}]""",
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
            }
        }) {
            followRedirects = false
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val host = FakeSpeechHost()
        val core = LinuxCore(dir.toString(), host, httpClientFactory = { client })
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok")
        try {
            call("speech.saveAzureConfig", """{"endpoint":"https://westeurope.api.cognitive.microsoft.com/","subscriptionKey":"fixture"}""")
            call("session.editText", """{"text":"Sample"}""")
            val part = call("session.prepareAudioExport").jsonArray.single()
            assertEquals(0, posts)
            call("speech.setEngine", """{"engine":"SYSTEM"}""")
            assertEquals("AQID", call("session.synthesizeExport", part.toString()).jsonPrimitive.content)
            assertEquals(1, posts)
            assertTrue(host.spoken.isEmpty() && host.playedFiles.isEmpty())
            assertTrue(call("typing.state").jsonObject.getValue("history").jsonArray.isEmpty())
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    private val json = Json { ignoreUnknownKeys = true }

    private class FakeSpeechHost : LinuxSpeechHost {
        val spoken = mutableListOf<String>()
        val voices = mutableListOf<Pair<String, String>>()
        val playedFiles = mutableListOf<String>()
        override fun speakSystem(text: String, voiceName: String, language: String, rate: Double, pitch: Double): Boolean {
            spoken += text
            voices += voiceName to language
            return true
        }
        override fun playAudioFile(path: String): Boolean {
            playedFiles += path
            return true
        }
        override fun pauseAudio() = Unit
        override fun resumeAudio() = Unit
        override fun stopAudio() = Unit
        override fun isAudioPlaying(): Boolean = false
        override fun isAudioPaused(): Boolean = false
    }

    private fun tempDir(): Path {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "wingmate-linux-test-${Random.nextLong().toString().replace('-', '0')}"
        FileSystem.SYSTEM.createDirectories(dir)
        return dir
    }

    private fun newCore(dir: Path = tempDir(), host: FakeSpeechHost = FakeSpeechHost()): Triple<LinuxCore, FakeSpeechHost, Path> {
        val core = LinuxCore(dataDirectory = dir.toString(), speechHost = host, fileSystem = FileSystem.SYSTEM)
        return Triple(core, host, dir)
    }

    @Test
    fun buttonLanguageUsesExactThenBaseThenActiveVoiceForImmediateAndOrderedSpeech() {
        val (core, host, dir) = newCore()
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok")
        try {
            call("speech.setSystemVoices", """{"voices":[{"name":"Default","language":"en-US"},
                {"name":"French","language":"fr-FR"},{"name":"Canadian","language":"fr-CA"}]}""")
            call("session.speakText", """{"text":"One","languageTag":"fr-CA","recordHistory":true}""")
            call("session.speakText", """{"text":"Two","languageTag":"zz-ZZ"}""")
            call("session.appendScreenPart", """{"text":"Three","screenId":"s","pageId":"p","buttonId":"b","languageTag":"fr-BE"}""")
            call("session.buttonEdit", """{"kind":"append","text":" Four","language":"fr-CA"}""")
            call("session.buttonEdit", """{"kind":"append","text":" Five","language":"zz-ZZ"}""")
            call("session.buttonEdit", """{"kind":"append","text":" Six"}""")
            val prepared = call("session.prepareSpeak")
            call("session.clear")
            call("session.speakPrepared", prepared.toString())
            assertEquals(listOf("One", "Two", "Three", "Four", "Five", "Six"), host.spoken)
            val default = "Default" to "en-US"
            val canadian = "Canadian" to "fr-CA"
            assertEquals(listOf(canadian, default, "French" to "fr-BE", canadian, default, default), host.voices)
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun importedSpanKeepsItsContentsAcrossIndependentEditsLocksAndObz() {
        val (core, _, dir) = newCore()
        fun call(method: String, params: String) =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok").jsonObject
        fun importScreen(path: Path) = call("screens.importFile", """{"path":"$path"}""").getValue("boardSet").jsonObject
        fun snapshot(id: String) = call("screens.snapshot", """{"boardId":"$id"}""")
        try {
            val source = dir / "test.obf"
            FileSystem.SYSTEM.write(source) {
                writeUtf8("""{"format":"open-board-0.1","id":"start","name":"Test","buttons":[
                    {"id":"a","label":"A","vocalization":"Alpha","actions":["+go",":speak",":speak"],
                     "load_board":{"id":"start"},"background_color":"#ffeedd","image_id":"i","sound_id":"s",
                     "ext_wingmate_math_mode":true,"locale":"en-GB","border_color":"#123456","ext_wingmate_button_style":"pill"},
                    {"id":"b","label":"B","image_id":"i"}],"images":[{"id":"i","url":"https://example.invalid/i.png"}],
                    "sounds":[{"id":"s","url":"https://example.invalid/s.wav"}],
                    "grid":{"rows":1,"columns":3,"order":[["a","a","b"]]}}""")
            }
            val screen = importScreen(source)
            val board = screen.getValue("rootBoardId").jsonPrimitive.content
            val set = screen.getValue("id").jsonPrimitive.content
            val original = snapshot(board)
            fun cell(page: JsonElement) = page.jsonObject.getValue("cells").jsonArray.first().jsonObject
            val id = cell(original).getValue("buttonId").jsonPrimitive.content
            fun edit(field: String, value: String) = """{"boardId":"$board","buttonId":"$id","field":"$field","value":"$value"}"""
            fun change(field: String, value: String) {
                call("screens.setButtonProperty", edit(field, value))
                val page = snapshot(board)
                assertEquals(original["fieldItems"], page["fieldItems"])
                for (key in listOf("images", "sounds", "grid")) {
                    assertEquals(original.getValue("board").jsonObject[key], page.getValue("board").jsonObject[key])
                }
                assertEquals(original.getValue("cells").jsonArray.last(), page.getValue("cells").jsonArray.last())
                val style = listOf("shape", "borderColor", "language")
                assertEquals(cell(original) - style, cell(page) - style)
                assertEquals(value.ifEmpty { "null" }, cell(page).getValue(field).jsonPrimitive.content)
            }
            change("shape", "thought")
            change("language", "da-DK")
            change("borderColor", "#abcdef")
            val obz = dir / "test.obz"
            call("screens.exportObz", """{"boardSetId":"$set","path":"$obz"}""")
            val restored = snapshot(importScreen(obz).getValue("rootBoardId").jsonPrimitive.content)
            val restoredCell = cell(restored)
            val edited = cell(snapshot(board))
            assertEquals("thought", edited.getValue("shape").jsonPrimitive.content)
            assertEquals("da-DK", edited.getValue("language").jsonPrimitive.content)
            assertEquals("#abcdef", edited.getValue("borderColor").jsonPrimitive.content)
            for (key in listOf("shape", "language", "borderColor", "label", "vocalization", "actions", "backgroundColor", "mathMode")) {
                assertEquals(edited[key], restoredCell[key], key)
            }
            assertEquals("2", restored.getValue("fieldItems").jsonArray.first().jsonObject.getValue("columnSpan").jsonPrimitive.content)
            change("borderColor", "")
            assertEquals("da-DK", cell(snapshot(board)).getValue("language").jsonPrimitive.content)
            change("language", "")
            assertEquals("thought", cell(snapshot(board)).getValue("shape").jsonPrimitive.content)
            change("shape", "rounded")
            val lock = """{"boardSetId":"$set"}"""
            fun rejected() = assertTrue("error" in json.parseToJsonElement(
                core.callJson("screens.setButtonProperty", edit("shape", "square")),
            ).jsonObject)
            call("screens.toggleLock", lock)
            rejected()
            call("screens.toggleLock", lock)
            call("editingAccess.setCode", """{"code":"1234"}""")
            call("editingAccess.lock", "{}")
            rejected()
            assertEquals("rounded", cell(snapshot(board)).getValue("shape").jsonPrimitive.content)
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun typingPhrasesCategoriesHistoryAndKRunnerWorkEndToEnd() {
        val (core, host, dir) = newCore()
        try {
            val catReply = json.parseToJsonElement(core.callJson("categories.add", """{"name":"Meetings"}""")).jsonObject
            val catId = catReply["ok"]!!.jsonObject["categories"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content

            val addReply = json.parseToJsonElement(
                core.callJson("phrases.add", """{"text":"Can you hear me clearly?","categoryId":"$catId"}"""),
            ).jsonObject
            assertNotNull(addReply["ok"])

            // Compose, hold, swap, and speak
            core.callJson("session.editText", """{"text":"Good morning everyone"}""")
            core.callJson("session.holdOrSwap", "{}")
            core.callJson("session.editText", """{"text":"One moment please"}""")
            val speakReply = json.parseToJsonElement(core.callJson("session.speak", "{}")).jsonObject
            assertEquals("One moment please", speakReply["ok"]!!.jsonObject["activeText"]!!.jsonPrimitive.content)
            assertEquals("Good morning everyone", speakReply["ok"]!!.jsonObject["heldText"]!!.jsonPrimitive.content)
            assertEquals(listOf("One moment please"), host.spoken)

            // KRunner direct speak & privacy-gated `wm ` phrase matching (bare query must NOT leak Phrases/History)
            val krunnerSay = json.parseToJsonElement(core.callJson("krunner.query", """{"query":"say hello team"}""")).jsonObject
            val sayMatches = krunnerSay["ok"]!!.jsonArray
            assertTrue(sayMatches.any { it.jsonObject["actionKind"]!!.jsonPrimitive.content == "speak" })

            val krunnerBare = json.parseToJsonElement(core.callJson("krunner.query", """{"query":"hear me"}""")).jsonObject
            assertTrue(krunnerBare["ok"]!!.jsonArray.isEmpty())

            val krunnerPhrase = json.parseToJsonElement(core.callJson("krunner.query", """{"query":"wm hear me"}""")).jsonObject
            val phraseMatches = krunnerPhrase["ok"]!!.jsonArray
            assertTrue(phraseMatches.any { it.jsonObject["actionKind"]!!.jsonPrimitive.content == "phrase" })
            // `wm <query>` must NOT inject a direct "speak" match above matching phrases
            assertEquals("phrase", phraseMatches.first().jsonObject["actionKind"]!!.jsonPrimitive.content)

            // Moving a phrase by ID works accurately even with interleaved categories
            val firstPhrase = addReply["ok"]!!.jsonObject["phrase"]!!.jsonObject["id"]!!.jsonPrimitive.content
            val secondPhrase = json.parseToJsonElement(
                core.callJson("phrases.add", """{"text":"Second test phrase"}"""),
            ).jsonObject["ok"]!!.jsonObject["phrase"]!!.jsonObject["id"]!!.jsonPrimitive.content
            val movedTyping = json.parseToJsonElement(
                core.callJson("phrases.moveById", """{"id":"$secondPhrase","targetId":"$firstPhrase"}"""),
            ).jsonObject["ok"]!!.jsonObject["phrases"]!!.jsonArray
            assertEquals(secondPhrase, movedTyping.first().jsonObject["id"]!!.jsonPrimitive.content)

            // Display scale settings persist cleanly
            val updatedSettings = json.parseToJsonElement(
                core.callJson("settings.update", """{"fontSizeScale":1.25,"buttonScale":1.15}"""),
            ).jsonObject["ok"]!!.jsonObject
            assertEquals("1.25", updatedSettings["fontSizeScale"]!!.jsonPrimitive.content)
            assertEquals("1.15", updatedSettings["buttonScale"]!!.jsonPrimitive.content)

            // Clear + Undo Clear preserves Message
            core.callJson("session.clear", "{}")
            val restored = json.parseToJsonElement(core.callJson("session.undoClear", "{}")).jsonObject["ok"]!!.jsonObject
            assertEquals("One moment please", restored["activeText"]!!.jsonPrimitive.content)
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun vocabularyOrderAndHiddenPhotosSurviveBackup() {
        val (core, host, dir) = newCore()
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok")
        fun typing() = call("typing.state").jsonObject
        fun id(item: JsonElement) = item.jsonObject.getValue("id").jsonPrimitive.content
        try {
            val a = id(call("categories.add", """{"name":"A"}""").jsonObject.getValue("categories").jsonArray.first())
            val photo = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
            val first = id(call("phrases.add", """{"text":"First","categoryId":"$a","imageUrl":"$photo","isHidden":true}""").jsonObject.getValue("phrase"))
            val b = id(call("categories.add", """{"name":"B"}""").jsonObject.getValue("categories").jsonArray.last())
            call("phrases.add", """{"text":"Other","categoryId":"$b"}""")
            val last = id(call("phrases.add", """{"text":"Last","categoryId":"$a"}""").jsonObject.getValue("phrase"))
            call("phrases.moveById", """{"id":"$b","targetId":"$a"}""")
            call("phrases.moveById", """{"id":"$last","targetId":"$first"}""")
            call("phrases.update", """{"id":"$first","text":"Hidden"}""")
            val screen = call("screens.create", """{"name":"Photo","rows":1,"columns":1}""")
            val board = screen.jsonObject.getValue("boardSet").jsonObject.getValue("rootBoardId").jsonPrimitive.content
            call("screens.upsertButton", """{"boardId":"$board","label":"Tile","imageUrl":"$photo"}""")
            val archive = """{"path":"$dir/test.wingmate-backup"}"""
            call("backup.exportToFile", archive)
            call("phrases.delete", """{"id":"$first"}""")
            // Restore must supply the media even when the original app-owned copy is gone.
            FileSystem.SYSTEM.delete(FileSystem.SYSTEM.list(dir / "media").single())
            call("backup.restoreFromFile", archive)

            val restored = typing()
            assertEquals(listOf(b, a), restored.getValue("categories").jsonArray.map(::id))
            val inA = restored.getValue("phrases").jsonArray.filter { it.jsonObject["parentId"]?.jsonPrimitive?.content == a }
            assertEquals(listOf(last, first), inA.map(::id))
            val hidden = inA.last().jsonObject
            assertTrue(hidden.getValue("isHidden").jsonPrimitive.boolean)
            val url = hidden.getValue("imageUrl").jsonPrimitive.content
            assertTrue(url.startsWith("file://$dir/media/"))
            assertTrue(FileSystem.SYSTEM.exists(dir / "media" / url.substringAfterLast('/')))
            val page = call("screens.snapshot", """{"boardId":"$board"}""")
            val tile = page.jsonObject.getValue("cells").jsonArray.single().jsonObject
            assertEquals(url, tile.getValue("imageUrl").jsonPrimitive.content)
            val screenId = id(screen.jsonObject.getValue("boardSet"))
            val obz = dir / "photo.obz"
            call("screens.exportObz", """{"boardSetId":"$screenId","path":"$obz"}""")
            FileSystem.SYSTEM.openZip(obz).use { zip ->
                val image = zip.list("/images".toPath()).single()
                assertTrue(zip.read(image) { readByteString().base64() } == photo.substringAfter(','))
            }

            val query = """{"query":"wm hidden"}"""
            assertTrue(call("krunner.query", query).jsonArray.isEmpty())
            val activation = """{"phraseId":"$first","behavior":"SpeakOnly"}"""
            assertTrue("error" in json.parseToJsonElement(core.callJson("session.activatePhrase", activation)).jsonObject)
            assertTrue(host.spoken.isEmpty())

            call("phrases.update", """{"id":"$first","isHidden":false,"imageUrl":""}""")
            assertEquals(1, call("krunner.query", query).jsonArray.size)
            call("session.activatePhrase", activation)
            assertEquals(listOf("Hidden"), host.spoken)
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun buttonEditsPreserveSelectionLanguageAndTypedPrefix() {
        val (core, _, dir) = newCore()
        fun call(method: String, params: String) =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok").jsonObject
        fun edit(params: String) = call("session.buttonEdit", params)
        try {
            call("settings.update", """{"secondaryLanguage":"da"}""")
            call("session.editText", """{"text":"a bc"}""")
            edit("""{"kind":"language","start":2,"end":4}""")
            val wrapped = edit("""{"kind":"wrap","start":2,"end":4,"prefix":"[","suffix":"] "}""")
            assertEquals("a [bc] ", wrapped.getValue("activeText").jsonPrimitive.content)
            val span = wrapped.getValue("activeMessage").jsonObject.getValue("languageSpans").jsonArray.single().jsonObject
            assertEquals("da", span.getValue("languageTag").jsonPrimitive.content)
            edit("""{"kind":"append","text":"qu😀"}""")
            edit("""{"kind":"backspace"}""")
            val completed = edit("""{"kind":"prediction","word":"quick"}""")
            assertEquals("a [bc] quick", completed.getValue("activeText").jsonPrimitive.content)
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun screensEditorWordFinderAndBackupRoundTrip() {
        val (core, _, dir) = newCore()
        try {
            val created = json.parseToJsonElement(
                core.callJson("screens.create", """{"name":"Core Test","rows":3,"columns":3,"rootBoardName":"Home"}"""),
            ).jsonObject["ok"]!!.jsonObject
            val boardSet = created["boardSet"]!!.jsonObject
            val setId = boardSet["id"]!!.jsonPrimitive.content
            val rootBoardId = boardSet["rootBoardId"]!!.jsonPrimitive.content

            // Upsert button & verify Word Finder finds it
            val upserted = json.parseToJsonElement(
                core.callJson(
                    "screens.upsertButton",
                    """{"boardId":"$rootBoardId","row":0,"col":0,"label":"coffee","vocalization":"I want coffee","wordType":"noun"}""",
                ),
            ).jsonObject
            assertNotNull(upserted["ok"])

            // Resize button span to 1x2
            val spanned = json.parseToJsonElement(
                core.callJson(
                    "screens.resizeCell",
                    """{"boardId":"$rootBoardId","row":0,"col":0,"rowSpan":1,"columnSpan":2}""",
                ),
            ).jsonObject
            assertNotNull(spanned["ok"])

            // Word finder locates "coffee"
            val wf = json.parseToJsonElement(
                core.callJson("screens.wordFinder", """{"boardSetId":"$setId","query":"coffee","currentBoardId":"$rootBoardId"}"""),
            ).jsonObject["ok"]!!.jsonArray
            assertEquals(1, wf.size)
            assertEquals("coffee", wf[0].jsonObject["label"]!!.jsonPrimitive.content)

            // Pronunciation dictionary + Editing Access PIN lock/unlock
            core.callJson("pronunciation.add", """{"word":"KDE","phoneme":"K D E","alphabet":"alias"}""")
            val pinStatus = json.parseToJsonElement(core.callJson("editingAccess.setCode", """{"code":"1234"}""")).jsonObject["ok"]!!.jsonObject
            assertTrue(pinStatus["enabled"]!!.jsonPrimitive.boolean)
            // Lock editing and verify mutations are rejected and clear requires valid PIN
            core.callJson("editingAccess.lock", "{}")
            val lockedErr = json.parseToJsonElement(core.callJson("phrases.add", """{"text":"Blocked"}""")).jsonObject
            assertNotNull(lockedErr["error"])
            val clearWithoutPin = json.parseToJsonElement(core.callJson("editingAccess.clear", """{"code":""}""")).jsonObject
            assertNotNull(clearWithoutPin["error"])
            val unlocked = json.parseToJsonElement(core.callJson("editingAccess.unlock", """{"code":"1234"}""")).jsonObject["ok"]!!.jsonObject
            assertTrue(unlocked["unlocked"]!!.jsonPrimitive.boolean)

            // Complete backup export & restore
            val backupPath = (dir / "backup.wingmate-backup").toString()
            val exportRes = json.parseToJsonElement(
                core.callJson("backup.exportToFile", """{"path":"$backupPath"}"""),
            ).jsonObject
            assertNotNull(exportRes["ok"])
            val restoreRes = json.parseToJsonElement(
                core.callJson("backup.restoreFromFile", """{"path":"$backupPath"}"""),
            ).jsonObject
            assertNotNull(restoreRes["ok"])
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun templateCopiesKeepTheirOwnPagesAndLinksAcrossRestart() {
        val dir = tempDir()
        try {
            val (core, _, _) = newCore(dir)
            fun call(method: String, params: String = "{}") =
                json.parseToJsonElement(core.callJson(method, params)).jsonObject
            fun ok(method: String, params: String = "{}") = assertNotNull(call(method, params)["ok"], method)
            val created = mutableListOf<Pair<String, Set<String>>>()
            fun create(method: String, params: String) {
                val boardSet = ok(method, params).jsonObject.getValue("boardSet").jsonObject
                created += boardSet.getValue("id").jsonPrimitive.content to
                    boardSet.getValue("boardIds").jsonArray.map { it.jsonPrimitive.content }.toSet()
            }
            try {
                core.callJson("session.editText", """{"text":"Draft stays"}""")
                repeat(2) {
                    create("screens.createCalculator", """{"name":"Calc $it"}""")
                    create("screens.createKeyboard", """{"name":"ABC $it","preset":"alphabetical"}""")
                }
                val allPages = created.flatMap { it.second }
                assertEquals(12, allPages.size)
                assertEquals(allPages.size, allPages.toSet().size, "Copies must not share Page IDs")

                for ((index, copy) in created.withIndex()) {
                    val cells = copy.second.flatMap { boardId ->
                        val snapshot = ok("screens.snapshot", """{"boardId":"$boardId"}""").jsonObject
                        snapshot.getValue("cells").jsonArray.map { it.jsonObject }
                    }
                    val links = cells.mapNotNull { it["linkedBoardId"]?.jsonPrimitive?.contentOrNull }
                    assertTrue(links.isNotEmpty())
                    assertTrue(links.all { it in copy.second }, "Every link stays inside its own copy")
                    if (index % 2 == 0) {
                        assertTrue(cells.any { it.getValue("mathMode").jsonPrimitive.boolean })
                    } else {
                        assertTrue(cells.any { it.getValue("predictionIndex").jsonPrimitive.int >= 0 })
                        assertTrue(cells.any { "+a" in it.getValue("actions").jsonArray.map { a -> a.jsonPrimitive.content } })
                    }
                }

                // Templates stay editable like any other Screen.
                ok("screens.upsertButton", """{"boardId":"${created[0].second.first()}","row":1,"col":0,"label":"Edited"}""")
                assertEquals("Draft stays", call("session.state").getValue("ok").jsonObject.getValue("activeText").jsonPrimitive.content)

                // Editing access blocks creation without creating anything.
                ok("editingAccess.setCode", """{"code":"1234"}""")
                ok("editingAccess.lock")
                assertNotNull(call("screens.createCalculator", """{"name":"Blocked"}""")["error"])
                assertNotNull(call("screens.createKeyboard", """{"name":"Blocked","preset":"alphabetical"}""")["error"])
            } finally {
                core.close()
            }

            val (reopened, _, _) = newCore(dir)
            try {
                val screens = json.parseToJsonElement(reopened.callJson("screens.list", "{}"))
                    .jsonObject.getValue("ok").jsonArray.map { it.jsonObject.getValue("boardSet").jsonObject }
                assertEquals(
                    created.toMap(),
                    screens.associate { set ->
                        set.getValue("id").jsonPrimitive.content to
                            set.getValue("boardIds").jsonArray.map { it.jsonPrimitive.content }.toSet()
                    },
                )
            } finally {
                reopened.close()
            }
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun corruptStateFileIsQuarantinedAndNeverSilentlyOverwritten() {
        val dir = tempDir()
        try {
            FileSystem.SYSTEM.write(dir / "state.json") { writeUtf8("{ not valid json !!!") }
            val (core, _, _) = newCore(dir)
            try {
                val boot = json.parseToJsonElement(core.callJson("app.bootstrap", "{}")).jsonObject["ok"]!!.jsonObject
                val backupPath = boot["stateCorruptBackupPath"]?.jsonPrimitive?.content
                assertNotNull(backupPath)
                assertTrue(backupPath.contains("state.json.corrupt-"))
                // Mutations refuse to overwrite until acknowledged
                val addRes = json.parseToJsonElement(core.callJson("phrases.add", """{"text":"Test"}""")).jsonObject
                assertNotNull(addRes["error"])
                // After acknowledging, writes work normally while corrupt backup stays on disk
                val ackRes = json.parseToJsonElement(core.callJson("app.acknowledgeCorruptStorage", "{}")).jsonObject
                assertNotNull(ackRes["ok"])
                val addAfterAck = json.parseToJsonElement(core.callJson("phrases.add", """{"text":"Test"}""")).jsonObject
                assertNotNull(addAfterAck["ok"])
            } finally {
                core.close()
            }
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun systemSpeechFailureSetsPlaybackNoticeAndNeverReportsNetworkError() {
        val dir = tempDir()
        val failingHost = object : LinuxSpeechHost {
            override fun speakSystem(text: String, voiceName: String, language: String, rate: Double, pitch: Double): Boolean = false
            override fun playAudioFile(path: String): Boolean = false
            override fun enqueuePause(durationMs: Long) {}
            override fun pauseAudio() {}
            override fun resumeAudio() {}
            override fun stopAudio() {}
            override fun isAudioPlaying(): Boolean = false
            override fun isAudioPaused(): Boolean = false
        }
        val core = LinuxCore(dir.toString(), speechHost = failingHost, fileSystem = FileSystem.SYSTEM)
        try {
            // 1. Direct speak with recordHistory=false must fail (not silently succeed!) and set PlaybackFailed notice
            val noHistErr = json.parseToJsonElement(
                core.callJson("session.speakText", """{"text":"Hello","recordHistory":false}"""),
            ).jsonObject["error"]!!.jsonObject
            assertTrue(noHistErr["kind"]!!.jsonPrimitive.content != "network")
            val sess1 = json.parseToJsonElement(core.callJson("session.state", "{}")).jsonObject["ok"]!!.jsonObject
            assertEquals("PlaybackFailed", sess1["notice"]!!.jsonPrimitive.content)

            // Dismiss notice clears it
            val dismissed = json.parseToJsonElement(core.callJson("session.dismissNotice", "{}")).jsonObject["ok"]!!.jsonObject
            assertEquals(null, dismissed["notice"]?.takeUnless { it is kotlinx.serialization.json.JsonNull })

            // 2. session.editText writes to lightweight session.json (not full state.json)
            core.callJson("session.editText", """{"text":"Draft message"}""")

            // 3. session.speak with failing system engine must NOT report network error
            val speakErr = json.parseToJsonElement(
                core.callJson("session.speak", "{}"),
            ).jsonObject["error"]!!.jsonObject
            assertTrue(speakErr["kind"]!!.jsonPrimitive.content != "network")
            val sess2 = json.parseToJsonElement(core.callJson("session.state", "{}")).jsonObject["ok"]!!.jsonObject
            assertEquals("PlaybackFailed", sess2["notice"]!!.jsonPrimitive.content)
        } finally {
            core.close()
        }
        // After clean close, lightweight session.json persists the draft while state.json was never touched
        assertTrue(FileSystem.SYSTEM.exists(dir / "session.json"))
        assertTrue(!FileSystem.SYSTEM.exists(dir / "state.json"))
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    @Test
    fun corruptStateCanBeRestoredDirectlyFromBackupWithoutStartingFresh() {
        val dir = tempDir()
        val backupPath = (dir / "recovery.wingmate-backup").toString()
        try {
            // 1. Create good data and export a backup
            val (core1, _, _) = newCore(dir)
            try {
                core1.callJson("phrases.add", """{"text":"Recovered phrase"}""")
                val exp = json.parseToJsonElement(core1.callJson("backup.exportToFile", """{"path":"$backupPath"}""")).jsonObject
                assertNotNull(exp["ok"])
            } finally {
                core1.close()
            }

            // 2. Corrupt state.json, reopen, and restore backup directly (without Start Fresh)
            FileSystem.SYSTEM.write(dir / "state.json") { writeUtf8("{ broken json") }
            val (core2, _, _) = newCore(dir)
            try {
                val boot1 = json.parseToJsonElement(core2.callJson("app.bootstrap", "{}")).jsonObject["ok"]!!.jsonObject
                assertNotNull(boot1["stateCorruptBackupPath"]?.takeUnless { it is kotlinx.serialization.json.JsonNull })

                val restored = json.parseToJsonElement(
                    core2.callJson("backup.restoreFromFile", """{"path":"$backupPath"}"""),
                ).jsonObject["ok"]!!.jsonObject
                assertEquals(null, restored["stateCorruptBackupPath"]?.takeUnless { it is kotlinx.serialization.json.JsonNull })
                val phrases = restored["typing"]!!.jsonObject["phrases"]!!.jsonArray
                assertTrue(phrases.any { it.jsonObject["text"]!!.jsonPrimitive.content == "Recovered phrase" })
            } finally {
                core2.close()
            }
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun clearedMessageNeverResurrectsAfterStateMutationAndRestart() {
        val dir = tempDir()
        try {
            val (core1, _, _) = newCore(dir)
            try {
                core1.callJson("session.editText", """{"text":"Private draft"}""")
                core1.callJson("phrases.add", """{"text":"Saved phrase"}""")
                // Clear message, then write state again (phrases.add), then quit
                core1.callJson("session.clear", "{}")
                core1.callJson("phrases.add", """{"text":"Second phrase"}""")
            } finally {
                core1.close()
            }
            val (core2, _, _) = newCore(dir)
            try {
                val boot = json.parseToJsonElement(core2.callJson("app.bootstrap", "{}")).jsonObject["ok"]!!.jsonObject
                assertEquals("", boot["session"]!!.jsonObject["activeText"]!!.jsonPrimitive.content)
                assertEquals(2, boot["typing"]!!.jsonObject["phrases"]!!.jsonArray.size)
            } finally {
                core2.close()
            }
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun clearHistoryPurgesCachedSpeechAudioWhilePreservingEphemeralFiles() {
        val dir = tempDir()
        val (core, _, _) = newCore(dir)
        try {
            val speechDir = dir / "cache" / "speech"
            FileSystem.SYSTEM.createDirectories(speechDir)
            val cachedAudio = speechDir / "tts-12345.mp3"
            val ephemeralAudio = speechDir / "ephemeral-99999.mp3"
            FileSystem.SYSTEM.write(cachedAudio) { writeUtf8("fake audio") }
            FileSystem.SYSTEM.write(ephemeralAudio) { writeUtf8("playing now") }

            core.callJson("history.clear", "{}")
            assertTrue(!FileSystem.SYSTEM.exists(cachedAudio))
            assertTrue(FileSystem.SYSTEM.exists(ephemeralAudio))
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun azureConfigValidatesEndpointCredentialsAutoSelectsVoiceAndFallsBackOnClear() {
        val dir = tempDir()
        var rejectNext = false
        val mockClient = HttpClient(MockEngine { request ->
            if (rejectNext) {
                respond("", status = HttpStatusCode.Unauthorized)
            } else {
                respond(
                    content = """[{"Name":"Microsoft Server Speech Text to Speech Voice (en-US, JennyNeural)","ShortName":"en-US-JennyNeural","Gender":"Female","Locale":"en-US","DisplayName":"Jenny"}]""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }
        }) {
            followRedirects = false
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val core = LinuxCore(
            dataDirectory = dir.toString(),
            speechHost = FakeSpeechHost(),
            fileSystem = FileSystem.SYSTEM,
            httpClientFactory = { mockClient },
        )
        try {
            // Invalid endpoint is rejected clearly
            val badEndpoint = json.parseToJsonElement(
                core.callJson("speech.saveAzureConfig", """{"endpoint":"https://example.com","subscriptionKey":"abc"}"""),
            ).jsonObject["error"]!!.jsonObject
            assertEquals("validation", badEndpoint["kind"]!!.jsonPrimitive.content)
            assertEquals("azure_invalid_endpoint", badEndpoint["message"]!!.jsonPrimitive.content)

            // 401 from Azure is rejected and does NOT mark Azure configured
            rejectNext = true
            val badKey = json.parseToJsonElement(
                core.callJson("speech.saveAzureConfig", """{"endpoint":"https://westeurope.api.cognitive.microsoft.com/","subscriptionKey":"wrong"}"""),
            ).jsonObject["error"]!!.jsonObject
            assertEquals("validation", badKey["kind"]!!.jsonPrimitive.content)
            assertEquals("azure_invalid_credentials", badKey["message"]!!.jsonPrimitive.content)

            // Valid Azure config switches ttsEngine, loads voices, and auto-selects matching voice
            rejectNext = false
            val saved = json.parseToJsonElement(
                core.callJson("speech.saveAzureConfig", """{"endpoint":"https://westeurope.api.cognitive.microsoft.com/","subscriptionKey":"valid-key"}"""),
            ).jsonObject["ok"]!!.jsonObject
            assertEquals("AZURE_USER_RESOURCE", saved["settings"]!!.jsonObject["ttsEngine"]!!.jsonPrimitive.content)
            assertTrue(saved["speechConfigs"]!!.jsonObject["azureConfigured"]!!.jsonPrimitive.boolean)
            assertEquals("en-US-JennyNeural", saved["selectedVoice"]!!.jsonObject["name"]!!.jsonPrimitive.content)

            // Clearing active Azure config falls back to SYSTEM engine
            val cleared = json.parseToJsonElement(core.callJson("speech.clearAzureConfig", "{}")).jsonObject["ok"]!!.jsonObject
            assertEquals("SYSTEM", cleared["settings"]!!.jsonObject["ttsEngine"]!!.jsonPrimitive.content)
            assertTrue(!cleared["speechConfigs"]!!.jsonObject["azureConfigured"]!!.jsonPrimitive.boolean)
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }
}
