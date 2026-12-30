package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.application.TYPING_SCREEN_ID
import io.github.jdreioe.wingmate.domain.GoogleVoiceModel
import io.github.jdreioe.wingmate.domain.SpeechServiceConfig
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.VoiceProvider
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.ObfGrid
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.openZip
import okio.use
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
                {"displayText":"B","recordingPath":${JsonPrimitive(path.toString())}},
                {"displayText":"C","spokenText":"Charlie","languageTag":"fr-CA","recordingPath":${JsonPrimitive((dir / "missing.wav").toString())}}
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
        var acceptFiles = true
        /** Like the real player, refuse files that no longer exist. Off by default for synthetic recording paths. */
        var rejectMissingFiles = false
        var playing = false
        val playedFiles = mutableListOf<String>()
        /** Runs while playback is still in progress, before the speech request completes. */
        var duringPlayback: (String) -> Unit = {}
        override fun speakSystem(text: String, voiceName: String, language: String, rate: Double, pitch: Double): Boolean {
            spoken += text
            voices += voiceName to language
            duringPlayback(text)
            return true
        }
        override fun playAudioFile(path: String): Boolean {
            if (rejectMissingFiles && !FileSystem.SYSTEM.exists(path.toPath())) return false
            playedFiles += path
            duringPlayback(path)
            return acceptFiles
        }
        override fun pauseAudio() = Unit
        override fun resumeAudio() = Unit
        override fun stopAudio() = Unit
        override fun isAudioPlaying(): Boolean = playing
        override fun isAudioPaused(): Boolean = false
    }

    @Test
    fun failedCloudVoiceUsesTheBackupVoiceChosenForEachLanguage() {
        val (core, host, dir) = newCore()
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok")
        fun speak() = call(
            "session.speakPrepared",
            """{"activeText":"Hello hej","visibleInHistory":true,"segments":[{"text":"Hello"},{"text":"hej","languageTag":"da-DK"}]}""",
        ).jsonObject
        try {
            call(
                "speech.setSystemVoices",
                """{"voices":[{"name":"adam","language":"en-US"},{"name":"alice","language":"en-GB"},
                    {"name":"mads","language":"da"},{"name":"mette","language":"da"}]}""",
            )
            call("settings.update", """{"primaryLanguage":"en-US","secondaryLanguage":"da-DK"}""")
            // No provider is configured, so every cloud attempt fails.
            call("speech.setEngine", """{"engine":"ELEVENLABS"}""")
            call("speech.setBackupVoice", """{"language":"en-US","name":"alice"}""")
            val choices = call("speech.setBackupVoice", """{"language":"da-DK","name":"mette"}""").jsonArray.map { it.jsonObject }
            assertEquals(listOf("alice", "mette"), choices.map { it.getValue("selected").jsonPrimitive.content })
            assertEquals(
                listOf("mads", "mette"),
                choices[1].getValue("voices").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content },
            )

            assertEquals("SpeechFallback", speak().getValue("notice").jsonPrimitive.content)
            assertEquals(listOf("alice" to "en-US", "mette" to "da-DK"), host.voices)
            val history = call("typing.state").jsonObject.getValue("history").jsonArray
            assertEquals("Hello hej", history.single().jsonObject.getValue("text").jsonPrimitive.content)

            // Uninstalled and cleared choices both return to the language's default voice.
            call("speech.setSystemVoices", """{"voices":[{"name":"adam","language":"en-US"},{"name":"mads","language":"da"}]}""")
            call("speech.setBackupVoice", """{"language":"en-US","name":""}""")
            host.voices.clear()
            speak()
            assertEquals("mads" to "da-DK", host.voices.last())
            assertFalse(host.voices.any { it.first == "alice" })
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    // Synthetic mono 16 kHz PCM, two distinct square waves.
    private val firstTake = "UklGRkQAAABXQVZFZm10IBAAAAABAAEAgD4AAAB9AAACABAAZGF0YSAAAAAJAPf/CQD3/wkA9/8JAPf/CQD3/wkA9/8JAPf/CQD3/w=="
    private val secondTake = "UklGRkQAAABXQVZFZm10IBAAAAABAAEAgD4AAAB9AAACABAAZGF0YSAAAAAUAOz/FADs/xQA7P8UAOz/FADs/xQA7P8UAOz/FADs/w=="

    @Test
    fun recordedPartsSurviveReplacementAndReplayWithRequestTimeHistory() {
        val (core, host, dir) = newCore()
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok").jsonObject
        fun history() = call("typing.state").getValue("history").jsonArray
        try {
            val phrase = call("phrases.add", """{"text":"Alpha","recording":"$firstTake"}""").getValue("phrase").jsonObject
            val id = phrase.getValue("id").jsonPrimitive.content
            val first = phrase.getValue("recordingPath").jsonPrimitive.content
            call("session.activatePhrase", """{"phraseId":"$id","behavior":"SpeakAndAdd"}""")
            assertEquals(listOf(first), host.playedFiles)
            assertEquals(first, history().single().jsonObject.getValue("recordingPath").jsonPrimitive.content)
            call("phrases.update", """{"id":"$id","recording":"$secondTake"}""")
            val replaced = call("typing.state").getValue("phrases").jsonArray.single().jsonObject
            val second = replaced.getValue("recordingPath").jsonPrimitive.content
            assertTrue(first != second)
            assertTrue(FileSystem.SYSTEM.exists(first.toPath()))
            // Force an atomic state write failure even on systems where chmod cannot deny writes.
            val state = dir / "state.json"
            val saved = dir / "saved.json"
            FileSystem.SYSTEM.atomicMove(state, saved)
            FileSystem.SYSTEM.createDirectory(state)
            try {
                val failed = core.callJson("phrases.update", """{"id":"$id","recording":"$firstTake"}""")
                assertTrue("error" in json.parseToJsonElement(failed).jsonObject)
            } finally {
                FileSystem.SYSTEM.delete(state)
                FileSystem.SYSTEM.atomicMove(saved, state)
            }
            call("session.activatePhrase", """{"phraseId":"$id","behavior":"SpeakOnly"}""")
            assertEquals(second, host.playedFiles.last())
            call("settings.update", """{"historyVisible":false}""")
            val prepared = call("session.prepareSpeak")
            call("settings.update", """{"historyVisible":true}""")
            call("session.speakPrepared", prepared.toString())
            assertEquals(first, host.playedFiles.last())
            assertEquals(2, history().size)
            host.acceptFiles = false
            call("session.speak")
            assertEquals(listOf("Alpha"), host.spoken)
            assertEquals("Alpha", call("session.state").getValue("activeText").jsonPrimitive.content.trim())
            call("phrases.update", """{"id":"$id","recording":""}""")
            host.acceptFiles = true
            call("session.activatePhrase", """{"phraseId":"$id","behavior":"SpeakOnly"}""")
            assertEquals(2, host.spoken.size)
            call("editingAccess.setCode", """{"code":"1234"}""")
            call("editingAccess.lock")
            val locked = core.callJson("phrases.update", """{"id":"$id","recording":"$firstTake"}""")
            assertTrue("error" in json.parseToJsonElement(locked).jsonObject)
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun buttonRecordingIsLockedExportedAndRetainedInMixedMessages() {
        val (core, host, dir) = newCore()
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok")
        try {
            val set = call("screens.create", """{"name":"Test","rows":1,"columns":1}""").jsonObject.getValue("boardSet").jsonObject
            val board = set.getValue("rootBoardId").jsonPrimitive.content
            val screen = set.getValue("id").jsonPrimitive.content
            fun cell() = call("screens.snapshot", """{"boardId":"$board"}""").jsonObject.getValue("cells").jsonArray.single().jsonObject
            call("screens.upsertButton", """{"boardId":"$board","label":"Beta","vocalization":"Bravo"}""")
            val button = cell().getValue("buttonId").jsonPrimitive.content
            fun edit(take: String) = """{"boardId":"$board","buttonId":"$button","recording":"$take"}"""
            call("screens.setRecording", edit(firstTake))
            val original = cell().getValue("soundPath").jsonPrimitive.content
            call("screens.toggleLock", """{"boardSetId":"$screen"}""")
            assertTrue("error" in json.parseToJsonElement(core.callJson("screens.setRecording", edit(secondTake))).jsonObject)
            call("screens.toggleLock", """{"boardSetId":"$screen"}""")
            call("session.editText", """{"text":"Alpha"}""")
            call("session.appendScreenPart", """{"text":"Beta","screenId":"$screen","pageId":"$board","buttonId":"$button"}""")
            call("screens.setRecording", edit(secondTake))
            val replacement = cell().getValue("soundPath").jsonPrimitive.content
            assertTrue(original != replacement)
            call("session.speakPrepared", call("session.prepareSpeak").toString())
            assertEquals(listOf(original), host.playedFiles)
            assertEquals(listOf("Alpha"), host.spoken)
            val history = call("typing.state").jsonObject.getValue("history").jsonArray
            assertEquals("Alpha Bravo", history.single().jsonObject.getValue("text").jsonPrimitive.content)
            call("phrases.add", """{"text":"Alpha","recording":"$firstTake"}""")
            val archive = """{"path":${JsonPrimitive(dir.toString() + "/test.wingmate-backup")}}"""
            call("backup.exportToFile", archive)
            call("screens.setRecording", edit(""))
            FileSystem.SYSTEM.delete(original.toPath())
            FileSystem.SYSTEM.delete(replacement.toPath())
            call("backup.restoreFromFile", archive)
            val restored = call("typing.state").jsonObject.getValue("phrases").jsonArray.single().jsonObject
            val restoredPath = restored.getValue("recordingPath").jsonPrimitive.content.toPath()
            assertTrue(FileSystem.SYSTEM.read(restoredPath) { readByteString().base64() } == firstTake)
            val obz = dir / "test.obz"
            call("screens.exportObz", """{"boardSetId":"$screen","path":${JsonPrimitive(obz.toString())}}""")
            FileSystem.SYSTEM.openZip(obz).use { zip ->
                val sound = zip.list("/sounds".toPath()).single()
                assertTrue(sound.name.endsWith(".wav"))
                assertTrue(zip.read(sound) { readByteString().base64() } == secondTake)
            }
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun usageRecordIsOptInIndependentOfHistoryAndSurvivesRestartUntilCleared() {
        val dir = tempDir()
        var (core, host, _) = newCore(dir)
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok").jsonObject
        fun count() = call("usageLog.status").getValue("eventCount").jsonPrimitive.intOrNull
        try {
            val phrase = call("phrases.add", """{"text":"Synthetic alpha"}""").getValue("phrase").jsonObject
            val phraseId = phrase.getValue("id").jsonPrimitive.content
            val set = call("screens.create", """{"name":"Usage","rows":1,"columns":1}""").getValue("boardSet").jsonObject
            val board = set.getValue("rootBoardId").jsonPrimitive.content
            call("screens.upsertButton", """{"boardId":"$board","label":"Synthetic beta"}""")
            val button = call("screens.snapshot", """{"boardId":"$board"}""")
                .getValue("cells").jsonArray.single().jsonObject.getValue("buttonId").jsonPrimitive.content
            fun communicate() {
                call("session.activatePhrase", """{"phraseId":"$phraseId","behavior":"AddOnly"}""")
                call("usageLog.recordButton", """{"pageId":"$board","buttonId":"$button"}""")
                call("session.prepareSpeak")
            }

            communicate()
            assertFalse(call("usageLog.status").getValue("enabled").jsonPrimitive.boolean)
            assertEquals(0, count())
            assertFalse(FileSystem.SYSTEM.exists(dir / "usage-log" / "usage_log.obl"))

            call("usageLog.setEnabled", """{"enabled":true}""")
            // Usage recording ignores History visibility and survives clearing History.
            call("settings.update", """{"historyVisible":false}""")
            communicate()
            // Direct speech, Message part replay and voice tests are not usage events.
            call("session.speakText", """{"text":"Synthetic gamma","recordHistory":true}""")
            call("session.speakPart", """{"index":0}""")
            call("history.clear")
            assertEquals(3, count())
            val events = FileSystem.SYSTEM.read(dir / "usage-log" / "usage_log.obl") { readUtf8() }
                .lines().filter { it.isNotBlank() }.map { json.parseToJsonElement(it).jsonObject }
            assertEquals(listOf("button_click", "button_click", "sentence_speak"), events.map { it.getValue("event").jsonPrimitive.content })
            assertEquals(phraseId, events[0].getValue("phrase_id").jsonPrimitive.content)
            assertEquals(button, events[1].getValue("button_id").jsonPrimitive.content)
            assertEquals("Synthetic alpha Synthetic alpha", events[2].getValue("sentence").jsonPrimitive.content.trim())
            assertTrue(host.spoken.isNotEmpty())

            core.close()
            core = newCore(dir).first
            assertTrue(call("usageLog.status").getValue("enabled").jsonPrimitive.boolean)
            assertEquals(3, count())
            communicate()
            assertEquals(6, count())

            call("usageLog.setEnabled", """{"enabled":false}""")
            communicate()
            assertEquals(6, count())

            assertEquals(0, call("usageLog.clear").getValue("eventCount").jsonPrimitive.intOrNull)
            assertFalse(FileSystem.SYSTEM.exists(dir / "usage-log" / "usage_log.obl"))
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun usageRecordStorageFailureKeepsCommunicatingAndReportsWithoutContent() {
        val (core, _, dir) = newCore()
        fun raw(method: String, params: String = "{}") = core.callJson(method, params)
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(raw(method, params)).jsonObject.getValue("ok").jsonObject
        try {
            val secret = "Synthetic private delta"
            val phraseId = call("phrases.add", """{"text":"$secret"}""").getValue("phrase").jsonObject
                .getValue("id").jsonPrimitive.content
            call("usageLog.setEnabled", """{"enabled":true}""")
            // A non-empty directory where the record belongs makes append, read and delete all fail.
            val blocked = dir / "usage-log" / "usage_log.obl"
            FileSystem.SYSTEM.createDirectories(blocked)
            FileSystem.SYSTEM.write(blocked / "keep") { writeUtf8("x") }

            val activation = call("session.activatePhrase", """{"phraseId":"$phraseId","behavior":"AddOnly"}""")
            assertEquals("Failed", activation.getValue("usageLog").jsonPrimitive.content)
            assertEquals(secret, activation.getValue("session").jsonObject.getValue("activeText").jsonPrimitive.content.trim())
            assertEquals("Failed", call("session.prepareSpeak").getValue("usageLog").jsonPrimitive.content)

            val status = raw("usageLog.status")
            assertFalse(secret in status)
            val parsed = json.parseToJsonElement(status).jsonObject.getValue("ok").jsonObject
            assertTrue(parsed.getValue("writeFailed").jsonPrimitive.boolean)
            assertNull(parsed.getValue("eventCount").jsonPrimitive.intOrNull)
            val clear = raw("usageLog.clear")
            assertFalse(secret in clear)
            assertEquals("persistence", json.parseToJsonElement(clear).jsonObject.getValue("error").jsonObject.getValue("kind").jsonPrimitive.content)

            FileSystem.SYSTEM.deleteRecursively(blocked)
            assertEquals("Recorded", call("session.activatePhrase", """{"phraseId":"$phraseId","behavior":"AddOnly"}""").getValue("usageLog").jsonPrimitive.content)
            assertFalse(call("usageLog.status").getValue("writeFailed").jsonPrimitive.boolean)
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun usageRecordStaysOutOfBackupsAndRestoreKeepsThisDevicesChoice() {
        val (core, _, dir) = newCore()
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok").jsonObject
        try {
            call("usageLog.setEnabled", """{"enabled":true}""")
            call("session.editText", """{"text":"Synthetic epsilon"}""")
            call("session.prepareSpeak")
            assertEquals(1, call("usageLog.status").getValue("eventCount").jsonPrimitive.intOrNull)
            val archive = """{"path":${JsonPrimitive("$dir/usage.wingmate-backup")}}"""
            call("backup.exportToFile", archive)
            FileSystem.SYSTEM.openZip(dir / "usage.wingmate-backup").use { zip ->
                val entries = mutableListOf<Path>()
                fun walk(path: Path) {
                    zip.list(path).forEach { child -> if (zip.metadata(child).isDirectory) walk(child) else entries += child }
                }
                walk("/".toPath())
                assertTrue(entries.isNotEmpty())
                assertTrue(entries.none { "usage" in it.toString() })
                // The draft Message is backed up as usual; the usage events are not.
                assertTrue(entries.none { entry -> "sentence_speak" in zip.read(entry) { readUtf8() } })
            }
            call("usageLog.setEnabled", """{"enabled":false}""")
            call("backup.restoreFromFile", archive)
            assertFalse(call("usageLog.status").getValue("enabled").jsonPrimitive.boolean)
            assertFalse(call("settings.get").getValue("usageLoggingEnabled").jsonPrimitive.boolean)
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    private fun tempDir(): Path {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "wingmate-linux-test-${Random.nextLong().toString().replace('-', '0')}"
        FileSystem.SYSTEM.createDirectories(dir)
        return dir
    }

    @Test
    fun undoRestoresEachDeletedPhraseInPlaceWithItsMediaAndSurvivesRestart() {
        val (core, _, dir) = newCore()
        fun reply(method: String, params: String = "{}") = json.parseToJsonElement(core.callJson(method, params)).jsonObject
        fun call(method: String, params: String = "{}") = assertNotNull(reply(method, params)["ok"], "$method failed").jsonObject
        fun id(item: JsonElement) = item.jsonObject.getValue("id").jsonPrimitive.content
        fun texts(c: LinuxCore = core) = json.parseToJsonElement(c.callJson("typing.state")).jsonObject
            .getValue("ok").jsonObject.getValue("phrases").jsonArray.map { it.jsonObject.getValue("text").jsonPrimitive.content }
        fun undo(deletionId: Long) = reply("phrases.undoDelete", """{"deletionId":$deletionId}""")
        // The Message save finishes on a background write, so isSaving flips after
        // the snapshot. Undo must leave the session itself untouched.
        fun settled(state: JsonObject) = JsonObject(state.filterKeys { it != "isSaving" })
        try {
            val removed = id(call("categories.add", """{"name":"Removed"}""").getValue("categories").jsonArray.single())
            call("phrases.add", """{"text":"Before"}""")
            val a = call("phrases.add", """{"text":"Alpha","vocalization":"Say alpha","categoryId":"$removed","recording":"$firstTake"}""")
                .getValue("phrase").jsonObject
            val aId = id(a)
            val recording = a.getValue("recordingPath").jsonPrimitive.content
            call("phrases.add", """{"text":"Middle"}""")
            call("phrases.add", """{"text":"Beta"}""")
            // Alpha's recorded part is Held while another Message is active.
            call("session.activatePhrase", """{"phraseId":"$aId","behavior":"AddOnly"}""")
            call("session.holdOrSwap")
            call("session.editText", """{"text":"Still typing"}""")
            call("phrases.update", """{"id":"$aId","isHidden":true}""")
            val session = settled(call("session.state"))

            val first = call("phrases.delete", """{"id":"$aId"}""")
            val second = call("phrases.delete", """{"id":"${id(call("typing.state").getValue("phrases").jsonArray.last())}"}""")
            val firstDeletion = first.getValue("deletionId").jsonPrimitive.content.toLong()
            val secondDeletion = second.getValue("deletionId").jsonPrimitive.content.toLong()
            assertTrue(firstDeletion != secondDeletion)
            assertEquals(listOf("Alpha", "Beta"), listOf(first, second).map { it.getValue("text").jsonPrimitive.content })
            call("categories.delete", """{"id":"$removed"}""")
            assertEquals(listOf("Before", "Middle"), texts())

            call("editingAccess.setCode", """{"code":"1234"}""")
            call("editingAccess.lock")
            assertEquals("editing_locked", undo(firstDeletion)["error"]?.jsonObject?.getValue("message")?.jsonPrimitive?.content)
            call("editingAccess.unlock", """{"code":"1234"}""")
            call("phrases.undoDelete", """{"deletionId":$firstDeletion}""")
            assertEquals(listOf("Before", "Alpha", "Middle"), texts())

            // Force an atomic state write failure even on systems where chmod cannot deny writes.
            val state = dir / "state.json"
            val saved = dir / "saved.json"
            FileSystem.SYSTEM.atomicMove(state, saved)
            FileSystem.SYSTEM.createDirectory(state)
            try {
                assertNotNull(undo(secondDeletion)["error"])
            } finally {
                FileSystem.SYSTEM.delete(state)
                FileSystem.SYSTEM.atomicMove(saved, state)
            }
            assertEquals(listOf("Before", "Alpha", "Middle"), texts())
            call("phrases.undoDelete", """{"deletionId":$secondDeletion}""")
            assertNotNull(undo(secondDeletion)["error"])
            assertNotNull(undo(firstDeletion)["error"])
            assertEquals(session, settled(call("session.state")), "undo changed the session")
            assertTrue(FileSystem.SYSTEM.exists(recording.toPath()))
        } finally {
            core.close()
        }
        val restarted = LinuxCore(dataDirectory = dir.toString(), speechHost = FakeSpeechHost(), fileSystem = FileSystem.SYSTEM)
        try {
            assertEquals(listOf("Before", "Alpha", "Middle", "Beta"), texts(restarted))
            val alpha = json.parseToJsonElement(restarted.callJson("typing.state")).jsonObject.getValue("ok").jsonObject
                .getValue("phrases").jsonArray[1].jsonObject
            assertTrue(alpha.getValue("isHidden").jsonPrimitive.boolean)
            assertEquals("Say alpha", alpha.getValue("name").jsonPrimitive.content)
            assertEquals(null, alpha["parentId"]?.jsonPrimitive?.contentOrNull)
            val recording = alpha.getValue("recordingPath").jsonPrimitive.content
            assertTrue(FileSystem.SYSTEM.exists(recording.toPath()))
        } finally {
            restarted.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    private fun newCore(
        dir: Path = tempDir(),
        host: FakeSpeechHost = FakeSpeechHost(),
        http: HttpClient? = null,
    ): Triple<LinuxCore, FakeSpeechHost, Path> {
        val core = if (http == null) {
            LinuxCore(dataDirectory = dir.toString(), speechHost = host, fileSystem = FileSystem.SYSTEM)
        } else {
            LinuxCore(dataDirectory = dir.toString(), speechHost = host, fileSystem = FileSystem.SYSTEM, httpClientFactory = { http })
        }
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
        fun importScreen(path: Path) = call("screens.importFile", """{"path":${JsonPrimitive(path.toString())}}""").getValue("boardSet").jsonObject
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
            call("screens.exportObz", """{"boardSetId":"$set","path":${JsonPrimitive(obz.toString())}}""")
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
    fun holdAndTouchDownPreventSlideActivation() {
        val (core, _, dir) = newCore()
        try {
            fun gesture(phase: String) = json.parseToJsonElement(
                core.callJson("selection.touchExit", """{"phase":"$phase","targetId":"A"}"""),
            ).jsonObject["ok"]!!.jsonPrimitive.content

            core.callJson("settings.update", """{"selectOnTouchExit":true}""")
            assertEquals("A", gesture("begin"))
            core.callJson("settings.update", """{"holdToSelectMillis":500}""")
            assertEquals("", gesture("release"))
            assertEquals("", gesture("begin"))
            core.callJson("settings.update", """{"holdToSelectMillis":0,"selectOnTouchDown":true}""")
            assertEquals("", gesture("begin"))
            assertEquals("", gesture("release"))
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun screenSelectionChoicesAndPointerPersist() {
        val (core, _, dir) = newCore()
        try {
            fun update(patch: String) = json.parseToJsonElement(core.callJson("settings.update", patch)).jsonObject["ok"]!!.jsonObject
            update("""{"selectOnTouchExit":true}""")
            val down = update("""{"selectOnTouchDown":true}""")
            assertFalse(down["selectOnTouchExit"]!!.jsonPrimitive.boolean)
            update("""{"selectOnTouchExit":true,"pointerEmphasisStyle":"Outline","pointerEmphasisScale":5}""")
        } finally {
            core.close()
        }
        val (reopened, _, _) = newCore(dir)
        try {
            val saved = json.parseToJsonElement(reopened.callJson("settings.get")).jsonObject["ok"]!!.jsonObject
            assertTrue(saved["selectOnTouchExit"]!!.jsonPrimitive.boolean)
            assertFalse(saved["selectOnTouchDown"]!!.jsonPrimitive.boolean)
            assertEquals("Outline", saved["pointerEmphasisStyle"]!!.jsonPrimitive.content)
            assertEquals(3f, saved["pointerEmphasisScale"]!!.jsonPrimitive.content.toFloat())
        } finally {
            reopened.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun selectionTimingPersistsAndRepeatSuppressionIsPerTarget() {
        val (core, _, dir) = newCore()
        try {
            fun settings(patch: String) =
                json.parseToJsonElement(core.callJson("settings.update", patch)).jsonObject["ok"]!!.jsonObject
            fun accepted(target: String, now: Long) =
                json.parseToJsonElement(
                    core.callJson("selection.tryActivate", """{"targetId":"$target","nowMillis":$now}"""),
                ).jsonObject["ok"]!!.jsonPrimitive.boolean

            val saved = settings("""{"holdToSelectMillis":600,"selectionDebounceMillis":400}""")
            assertEquals(600L, saved["holdToSelectMillis"]!!.jsonPrimitive.content.toLong())
            assertEquals(400L, saved["selectionDebounceMillis"]!!.jsonPrimitive.content.toLong())

            // A → A inside the window is rejected; A → B stays immediate; A opens again after the window.
            assertTrue(accepted("phrase:a", 1_000))
            assertFalse(accepted("phrase:a", 1_399))
            assertTrue(accepted("phrase:b", 1_050))
            assertTrue(accepted("phrase:a", 1_400))

            // Zero disables each setting; out-of-range values are clamped to the shared mobile ranges.
            val off = settings("""{"holdToSelectMillis":0,"selectionDebounceMillis":0}""")
            assertEquals(0L, off["holdToSelectMillis"]!!.jsonPrimitive.content.toLong())
            assertTrue(accepted("phrase:a", 1_401))
            assertTrue(accepted("phrase:a", 1_402))
            val clamped = settings("""{"holdToSelectMillis":9000,"selectionDebounceMillis":9000}""")
            assertEquals(2_000L, clamped["holdToSelectMillis"]!!.jsonPrimitive.content.toLong())
            assertEquals(1_000L, clamped["selectionDebounceMillis"]!!.jsonPrimitive.content.toLong())
        } finally {
            core.close()
        }
        // Both values survive a restart from the same profile.
        val (reopened, _, _) = newCore(dir)
        try {
            val s = json.parseToJsonElement(reopened.callJson("settings.get")).jsonObject["ok"]!!.jsonObject
            assertEquals(2_000L, s["holdToSelectMillis"]!!.jsonPrimitive.content.toLong())
            assertEquals(1_000L, s["selectionDebounceMillis"]!!.jsonPrimitive.content.toLong())
        } finally {
            reopened.close()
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
            val archive = """{"path":${JsonPrimitive(dir.toString() + "/test.wingmate-backup")}}"""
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
            assertTrue(url.startsWith("${dir.localFileUrl()}/media/"))
            assertTrue(FileSystem.SYSTEM.exists(dir / "media" / url.substringAfterLast('/')))
            val page = call("screens.snapshot", """{"boardId":"$board"}""")
            val tile = page.jsonObject.getValue("cells").jsonArray.single().jsonObject
            assertEquals(url, tile.getValue("imageUrl").jsonPrimitive.content)
            val screenId = id(screen.jsonObject.getValue("boardSet"))
            val obz = dir / "photo.obz"
            call("screens.exportObz", """{"boardSetId":"$screenId","path":${JsonPrimitive(obz.toString())}}""")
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
    fun savedSelectAndRestKeysDriveSharedAccessRules() {
        val (core, _, dir) = newCore()
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok").jsonObject
        fun activated(state: JsonObject) = state["activatedTargetId"]?.jsonPrimitive?.contentOrNull
        fun paused(state: JsonObject) = state.getValue("isPaused").jsonPrimitive.boolean
        try {
            val saved = call("settings.update", """{"selectKeyBinding":"F8","restModeKeyBinding":"F7"}""")
            assertEquals("F7", saved.getValue("restModeKeyBinding").jsonPrimitive.content)
            call("access.focused", """{"targetId":"speak","nowMillis":0}""")
            assertEquals("speak", activated(call("access.keyDown", """{"key":"F8","nowMillis":10}""")))
            call("access.keyUp", """{"key":"F8","nowMillis":20}""")

            assertTrue(paused(call("access.keyDown", """{"key":"F7","nowMillis":30}""")))
            call("access.keyUp", """{"key":"F7","nowMillis":40}""")
            assertNull(activated(call("access.keyDown", """{"key":"F8","nowMillis":50}""")), "Rest blocks Select")
            assertTrue(paused(call("access.keyUp", """{"key":"F8","nowMillis":60}""")), "a short press stays resting")

            assertNull(activated(call("access.keyDown", """{"key":"F8","nowMillis":100}""")))
            assertFalse(paused(call("access.keyUp", """{"key":"F8","nowMillis":2100}""")), "a two-second hold resumes")

            // A press interrupted by leaving the window must not leave the key stuck.
            call("access.keyDown", """{"key":"F8","nowMillis":3000}""")
            call("access.clearTransientInput", """{"nowMillis":3010}""")
            call("access.focused", """{"targetId":"speak","nowMillis":3020}""")
            assertEquals("speak", activated(call("access.keyDown", """{"key":"F8","nowMillis":3030}""")))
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
                core.callJson("backup.exportToFile", """{"path":${JsonPrimitive(backupPath.toString())}}"""),
            ).jsonObject
            assertNotNull(exportRes["ok"])
            val restoreRes = json.parseToJsonElement(
                core.callJson("backup.restoreFromFile", """{"path":${JsonPrimitive(backupPath.toString())}}"""),
            ).jsonObject
            assertNotNull(restoreRes["ok"])
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun bulkButtonVisibilityHonorsScopeLocksAndSurvivesRestart() {
        val dir = tempDir()
        var core = newCore(dir).first
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject
        fun ok(method: String, params: String = "{}") = call(method, params).let { reply ->
            reply["ok"] ?: error("$method failed: ${reply["error"]}")
        }
        fun errorMessage(method: String, params: String) =
            call(method, params).getValue("error").jsonObject.getValue("message").jsonPrimitive.content
        fun hiddenLabels(boardId: String) = ok("screens.snapshot", """{"boardId":"$boardId"}""").jsonObject
            .getValue("cells").jsonArray.filter { it.jsonObject.getValue("hidden").jsonPrimitive.boolean }
            .map { it.jsonObject.getValue("label").jsonPrimitive.content }.sorted()
        try {
            val set = ok("screens.create", """{"name":"Synthetic bulk","rows":2,"columns":2}""").jsonObject.getValue("boardSet").jsonObject
            val setId = set.getValue("id").jsonPrimitive.content
            val home = set.getValue("rootBoardId").jsonPrimitive.content
            val food = ok("screens.addPage", """{"boardSetId":"$setId","name":"Food","rows":2,"columns":2}""")
                .jsonObject.getValue("board").jsonObject.getValue("id").jsonPrimitive.content
            fun button(boardId: String, row: Int, col: Int, label: String, extra: String = "") =
                ok("screens.upsertButton", """{"boardId":"$boardId","row":$row,"col":$col,"label":"$label"$extra}""")
            button(home, 0, 0, "Food", ""","linkedBoardId":"$food"""")
            button(home, 0, 1, "Stop", ""","hidden":true""")
            button(home, 1, 0, "Wide", ""","columnSpan":2""")
            button(food, 0, 0, "Apple")
            fun params(scope: String, hidden: Boolean, boardId: String = home) =
                """{"boardSetId":"$setId","boardId":"$boardId","scope":"$scope","hidden":$hidden}"""
            fun summary() = ok("screens.buttonVisibility", """{"boardSetId":"$setId","boardId":"$home"}""").jsonObject
                .mapValues { it.value.jsonPrimitive.content.toInt() }
            assertEquals(mapOf("pageButtons" to 3, "pageHidden" to 1, "screenPages" to 2, "screenButtons" to 4, "screenHidden" to 1), summary())

            // Page scope leaves other Pages alone; the reply is the refreshed Page.
            val page = ok("screens.setButtonsHidden", params("page", true)).jsonObject
            assertTrue(page.getValue("cells").jsonArray.all { it.jsonObject.getValue("hidden").jsonPrimitive.boolean })
            assertEquals(emptyList(), hiddenLabels(food))
            ok("screens.setButtonsHidden", params("screen", true))
            assertEquals(listOf("Apple"), hiddenLabels(food))
            assertEquals(mapOf("pageButtons" to 3, "pageHidden" to 3, "screenPages" to 2, "screenButtons" to 4, "screenHidden" to 4), summary())

            assertEquals("Choose a Page or Screen scope", errorMessage("screens.setButtonsHidden", params("all", false)))
            ok("screens.toggleLock", """{"boardSetId":"$setId"}""")
            assertEquals("screen_locked", errorMessage("screens.setButtonsHidden", params("screen", false)))
            ok("screens.toggleLock", """{"boardSetId":"$setId"}""")
            ok("editingAccess.setCode", """{"code":"1234"}""")
            ok("editingAccess.lock")
            assertEquals("editing_locked", errorMessage("screens.setButtonsHidden", params("screen", false)))
            assertEquals(4, summary().getValue("screenHidden"))
            ok("editingAccess.unlock", """{"code":"1234"}""")
            ok("editingAccess.clear", """{"code":"1234"}""")

            ok("screens.setButtonsHidden", params("screen", false))
            core.close()
            core = newCore(dir).first
            // Revealed after restart with links and spans intact.
            assertEquals(emptyList(), hiddenLabels(home))
            assertEquals(emptyList(), hiddenLabels(food))
            val reopened = ok("screens.snapshot", """{"boardId":"$home"}""").jsonObject
            val linked = reopened.getValue("cells").jsonArray.single { it.jsonObject.getValue("label").jsonPrimitive.content == "Food" }
            assertEquals(food, linked.jsonObject.getValue("linkedBoardId").jsonPrimitive.content)
            val wide = reopened.getValue("fieldItems").jsonArray.single { it.jsonObject.getValue("row").jsonPrimitive.content == "1" }
            assertEquals(2, wide.jsonObject.getValue("columnSpan").jsonPrimitive.content.toInt())
        } finally {
            core.close()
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
    fun screenAndPageSettingsInheritResetAndSurviveReopenAndObz() {
        val dir = tempDir()
        var core = newCore(dir).first
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject
        fun ok(method: String, params: String = "{}") = call(method, params).let { reply ->
            reply["ok"] ?: error("$method failed: ${reply["error"]}")
        }
        fun errorMessage(method: String, params: String) =
            call(method, params).getValue("error").jsonObject.getValue("message").jsonPrimitive.content
        fun text(element: JsonElement, vararg path: String) =
            path.fold(element) { node, key -> node.jsonObject.getValue(key) }.jsonPrimitive.content
        fun editor(setId: String, boardId: String, forPage: Boolean) =
            ok("screens.settingsEditor", """{"boardSetId":"$setId","boardId":"$boardId","forPage":$forPage}""")
        fun resolved(boardId: String) = ok("screens.snapshot", """{"boardId":"$boardId"}""").jsonObject.getValue("settings")
        fun saveParams(setId: String, boardId: String, forPage: Boolean, choices: String) =
            """{"boardSetId":"$setId","boardId":"$boardId","forPage":$forPage$choices}"""
        fun save(setId: String, boardId: String, forPage: Boolean, choices: String = "") =
            ok("screens.updateSettings", saveParams(setId, boardId, forPage, choices))
        try {
            // A Page whose stored overrides include settings this editor does not own.
            val obf = dir / "home.obf"
            FileSystem.SYSTEM.write(obf) {
                writeUtf8(
                    """{"format":"open-board-0.1","id":"home","name":"Home",""" +
                        """"buttons":[{"id":"b1","label":"yes"}],"grid":{"rows":1,"columns":1,"order":[["b1"]]},""" +
                        """"ext_wingmate_page_settings":{"cacheSpeech":true,"messageBarActions":["hold","clear"],""" +
                        """"cellGapDp":8,"outerMarginDp":16,"returnBehavior":"start_page"}}""",
                )
            }
            val set = ok("screens.importFile", """{"path":${JsonPrimitive(obf.toString())}}""").jsonObject.getValue("boardSet")
            val setId = text(set, "id")
            val home = text(set, "rootBoardId")
            val food = text(ok("screens.addPage", """{"boardSetId":"$setId","name":"Food"}"""), "board", "id")

            val screenEditor = editor(setId, home, forPage = false)
            assertEquals("inherit", text(screenEditor, "choices", "returnBehavior"))
            assertEquals("Stay", text(screenEditor, "inherited", "returnBehavior"))
            assertEquals("Home", text(screenEditor, "pageName"))

            // A Screen default reaches inheriting Pages; an explicit Page choice wins.
            save(setId, home, forPage = false, ""","returnBehavior":"Previous","showMessageBar":"off"""")
            assertEquals("Previous", text(resolved(food), "returnBehavior"))
            assertEquals("false", text(resolved(food), "showMessageBar"))
            assertEquals("StartPage", text(resolved(home), "returnBehavior"))
            val homeEditor = editor(setId, home, forPage = true)
            assertEquals("StartPage", text(homeEditor, "choices", "returnBehavior"))
            assertEquals("Previous", text(homeEditor, "inherited", "returnBehavior"))

            val foodChoices = ""","showSymbols":"off","messageBarEditable":"off","returnBehavior":"StartPage""""
            val saved = save(setId, food, forPage = true, foodChoices)
            assertEquals("off", text(saved, "editor", "choices", "showSymbols"))
            assertEquals("false", text(saved, "snapshot", "settings", "showSymbols"))
            assertEquals("StartPage", text(resolved(food), "returnBehavior"))

            // Labels may not disappear where symbols are already off, from either level.
            // A save writes the whole level, so this is Food's draft with labels hidden too.
            val hideFoodLabels = saveParams(setId, food, true, "$foodChoices,\"showLabels\":\"off\"")
            assertEquals("no_communication_cue", errorMessage("screens.updateSettings", hideFoodLabels))
            val hideScreenLabels = saveParams(setId, home, false, ""","showLabels":"off","returnBehavior":"Previous","showMessageBar":"off"""")
            assertEquals("no_communication_cue", errorMessage("screens.updateSettings", hideScreenLabels))
            assertEquals("inherit", text(editor(setId, food, forPage = true), "choices", "showLabels"))
            assertEquals("inherit", text(editor(setId, home, forPage = false), "choices", "showLabels"))
            val unknown = saveParams(setId, food, true, ""","returnBehavior":"Home"""")
            assertEquals("invalid_board_setting", errorMessage("screens.updateSettings", unknown))

            // Resetting Home clears only the choices this editor owns, keyguard spacing included.
            save(setId, home, forPage = true)
            val homeReset = resolved(home)
            assertEquals("Previous", text(homeReset, "returnBehavior"))
            assertEquals(null, homeReset.jsonObject["cellGapDp"]?.jsonPrimitive?.intOrNull)
            assertEquals(listOf("Hold", "Clear"), homeReset.jsonObject.getValue("messageBarActions").jsonArray.map { it.jsonPrimitive.content })

            ok("screens.toggleLock", """{"boardSetId":"$setId"}""")
            assertEquals("true", text(editor(setId, food, forPage = true), "isLocked"))
            assertEquals("screen_locked", errorMessage("screens.updateSettings", hideFoodLabels))
            ok("screens.toggleLock", """{"boardSetId":"$setId"}""")
            ok("editingAccess.setCode", """{"code":"1234"}""")
            ok("editingAccess.lock")
            assertEquals("editing_locked", errorMessage("screens.updateSettings", saveParams(setId, food, true, "")))
            ok("editingAccess.unlock", """{"code":"1234"}""")
            ok("editingAccess.clear", """{"code":"1234"}""")

            core.close()
            core = newCore(dir).first
            fun assertSettingsKept(setId: String, home: String, food: String) {
                assertEquals("Previous", text(editor(setId, home, forPage = false), "choices", "returnBehavior"))
                assertEquals("inherit", text(editor(setId, home, forPage = true), "choices", "returnBehavior"))
                val foodEditor = editor(setId, food, forPage = true)
                assertEquals("off", text(foodEditor, "choices", "showSymbols"))
                assertEquals("off", text(foodEditor, "choices", "messageBarEditable"))
                assertEquals("StartPage", text(foodEditor, "choices", "returnBehavior"))
                assertEquals("Previous", text(resolved(home), "returnBehavior"))
                assertEquals("StartPage", text(resolved(food), "returnBehavior"))
            }
            assertSettingsKept(setId, home, food)

            val obz = dir / "settings.obz"
            ok("screens.exportObz", """{"boardSetId":"$setId","path":${JsonPrimitive(obz.toString())}}""")
            val copy = ok("screens.importFile", """{"path":${JsonPrimitive(obz.toString())}}""").jsonObject.getValue("boardSet")
            val copyId = text(copy, "id")
            val pages = ok("screens.list").jsonArray
                .single { text(it, "boardSet", "id") == copyId }
                .jsonObject.getValue("pages").jsonArray
            fun pageNamed(name: String) = text(pages.single { text(it, "name") == name }, "id")
            assertSettingsKept(copyId, pageNamed("Home"), pageNamed("Food"))
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun pageBackgroundsStayOnTheirPageAndSurviveReopenBackupAndObz() {
        val dir = tempDir()
        var core = newCore(dir).first
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject
        fun ok(method: String, params: String = "{}") = call(method, params).let { reply ->
            reply["ok"] ?: error("$method failed: ${reply["error"]}")
        }
        fun errorMessage(method: String, params: String) =
            call(method, params).getValue("error").jsonObject.getValue("message").jsonPrimitive.content
        fun text(element: JsonElement, vararg path: String) =
            path.fold(element) { node, key -> node.jsonObject.getValue(key) }.jsonPrimitive.contentOrNull
        fun background(boardId: String) = ok("screens.snapshot", """{"boardId":"$boardId"}""").jsonObject.getValue("background")
        fun saveParams(setId: String, boardId: String, background: String, forPage: Boolean = true) =
            """{"boardSetId":"$setId","boardId":"$boardId","forPage":$forPage,"background":$background}"""
        fun save(setId: String, boardId: String, background: String) =
            ok("screens.updateSettings", saveParams(setId, boardId, background))
        val photo = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        try {
            val set = ok("screens.create", """{"name":"Backgrounds","rows":2,"columns":2,"rootBoardName":"Home"}""").jsonObject.getValue("boardSet")
            val setId = text(set, "id")!!
            val home = text(set, "rootBoardId")!!
            val food = text(ok("screens.addPage", """{"boardSetId":"$setId","name":"Food"}"""), "board", "id")!!
            ok("screens.upsertButton", """{"boardId":"$home","row":0,"col":0,"label":"yes"}""")

            val saved = save(setId, home, """{"color":"#336699","image":"$photo","fit":"Fit"}""")
            assertEquals("Fit", text(saved, "editor", "background", "fit"))
            val homeUrl = text(background(home), "imageUrl")!!
            assertTrue(homeUrl.startsWith("${dir.localFileUrl()}/media/"), homeUrl)
            assertEquals("#336699", text(background(home), "color"))
            save(setId, food, """{"color":"#aa0000","image":"keep","fit":"Fill"}""")
            assertEquals(null, text(background(food), "imageUrl"))
            assertEquals("#336699", text(background(home), "color"))
            assertEquals(null, text(ok("screens.settingsEditor", """{"boardSetId":"$setId","boardId":"$home"}"""), "background"))

            // Changing only the fit keeps the photo; leaving color out keeps the color.
            save(setId, home, """{"image":"keep","fit":"Fill"}""")
            assertEquals(homeUrl, text(background(home), "imageUrl"))
            assertEquals("Fill", text(background(home), "fit"))
            assertEquals("#336699", text(background(home), "color"))
            save(setId, food, """{"image":"$photo","fit":"Fit"}""")
            assertEquals("Fit", text(background(food), "fit"))
            assertEquals("Fill", text(background(home), "fit"))

            // Rejected edits change nothing: arbitrary paths, unknown values, Screen level, locks.
            val rejected = listOf(
                saveParams(setId, home, """{"image":"file:///etc/hostname","fit":"Fill"}"""),
                saveParams(setId, home, """{"color":"red","image":"remove","fit":"Fill"}"""),
                saveParams(setId, home, """{"image":"remove","fit":"Stretch"}"""),
                saveParams(setId, home, """{"image":"remove","fit":"Fill"}""", forPage = false),
            )
            rejected.forEach { assertEquals("invalid_page_background", errorMessage("screens.updateSettings", it)) }
            val removeHome = saveParams(setId, home, """{"color":"","image":"remove","fit":"Fill"}""")
            ok("screens.toggleLock", """{"boardSetId":"$setId"}""")
            assertEquals("screen_locked", errorMessage("screens.updateSettings", removeHome))
            ok("screens.toggleLock", """{"boardSetId":"$setId"}""")
            ok("editingAccess.setCode", """{"code":"1234"}""")
            ok("editingAccess.lock")
            assertEquals("editing_locked", errorMessage("screens.updateSettings", removeHome))
            ok("editingAccess.unlock", """{"code":"1234"}""")
            ok("editingAccess.clear", """{"code":"1234"}""")
            assertEquals(homeUrl, text(background(home), "imageUrl"))
            assertEquals("#336699", text(background(home), "color"))

            // A photo missing from app storage still leaves a working Page.
            FileSystem.SYSTEM.delete(homeUrl.localFilePath())
            assertEquals("yes", text(ok("screens.snapshot", """{"boardId":"$home"}""").jsonObject.getValue("cells").jsonArray.single(), "label"))

            val backup = dir / "backgrounds.wingmate-backup"
            ok("screens.updateSettings", saveParams(setId, home, """{"image":"$photo","fit":"Fit"}"""))
            ok("backup.exportToFile", """{"path":${JsonPrimitive(backup.toString())}}""")
            FileSystem.SYSTEM.list(dir / "media").forEach { FileSystem.SYSTEM.delete(it) }
            ok("backup.restoreFromFile", """{"path":${JsonPrimitive(backup.toString())}}""")
            core.close()
            core = newCore(dir).first
            val restoredUrl = text(background(home), "imageUrl")!!
            assertTrue(FileSystem.SYSTEM.exists(restoredUrl.localFilePath()), restoredUrl)
            assertEquals("Fit", text(background(home), "fit"))
            assertEquals("#aa0000", text(background(food), "color"))

            val obz = dir / "backgrounds.obz"
            ok("screens.exportObz", """{"boardSetId":"$setId","path":${JsonPrimitive(obz.toString())}}""")
            FileSystem.SYSTEM.openZip(obz).use { zip ->
                assertEquals(2, zip.list("/images".toPath()).size)
                zip.list("/".toPath()).filter { it.name.endsWith(".obf") }.forEach { board ->
                    val content = zip.read(board) { readUtf8() }
                    assertTrue("file://" !in content && dir.toString() !in content, "local path in ${board.name}")
                }
            }
            val copy = ok("screens.importFile", """{"path":${JsonPrimitive(obz.toString())}}""").jsonObject.getValue("boardSet")
            val copyId = text(copy, "id")!!
            val pages = ok("screens.list").jsonArray.single { text(it, "boardSet", "id") == copyId }.jsonObject.getValue("pages").jsonArray
            fun pageNamed(name: String) = text(pages.single { text(it, "name") == name }, "id")!!
            val copyHome = background(pageNamed("Home"))
            assertEquals("Fit", text(copyHome, "fit"))
            assertEquals("#336699", text(copyHome, "color"))
            assertTrue(FileSystem.SYSTEM.exists(text(copyHome, "imageUrl")!!.localFilePath()))
            assertEquals("Fit", text(background(pageNamed("Food")), "fit"))

            // Removing the photo and color of one Page leaves the other alone.
            save(setId, home, """{"color":"","image":"remove","fit":"Fill"}""")
            assertEquals(null, text(background(home), "imageUrl"))
            assertEquals(null, text(background(home), "color"))
            assertEquals("#aa0000", text(background(food), "color"))
            assertNotNull(text(background(food), "imageUrl"))

            // An imported OBF rgb() color shows in Qt and survives a save that leaves color alone.
            val obf = dir / "rgb.obf"
            FileSystem.SYSTEM.write(obf) {
                writeUtf8(
                    """{"format":"open-board-0.1","id":"rgb","name":"Rgb","background_color":"rgb(255, 204, 0)",""" +
                        """"buttons":[{"id":"b1","label":"yes"}],"grid":{"rows":1,"columns":1,"order":[["b1"]]}}""",
                )
            }
            val rgbSet = ok("screens.importFile", """{"path":${JsonPrimitive(obf.toString())}}""").jsonObject.getValue("boardSet")
            val rgbPage = text(rgbSet, "rootBoardId")!!
            assertEquals("#ffcc00", text(background(rgbPage), "color"))
            save(text(rgbSet, "id")!!, rgbPage, """{"image":"keep","fit":"Fit"}""")
            val stored = ok("screens.snapshot", """{"boardId":"$rgbPage"}""").jsonObject.getValue("board")
            assertEquals("rgb(255, 204, 0)", text(stored, "background_color"))
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun keyguardSpacingInheritsKeepsZeroAndSurvivesRestartBackupAndObz() {
        val dir = tempDir()
        var core = newCore(dir).first
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject
        fun ok(method: String, params: String = "{}") = call(method, params).let { reply ->
            reply["ok"] ?: error("$method failed: ${reply["error"]}")
        }
        fun errorMessage(method: String, params: String) =
            call(method, params).getValue("error").jsonObject.getValue("message").jsonPrimitive.content
        fun size(element: JsonElement, vararg path: String): Int? =
            path.fold<String, JsonElement?>(element) { node, key -> node?.jsonObject?.get(key) }?.jsonPrimitive?.intOrNull
        fun editor(setId: String, boardId: String, forPage: Boolean) =
            ok("screens.settingsEditor", """{"boardSetId":"$setId","boardId":"$boardId","forPage":$forPage}""")
        fun resolved(boardId: String) = ok("screens.snapshot", """{"boardId":"$boardId"}""").jsonObject.getValue("settings")
        fun params(setId: String, boardId: String, forPage: Boolean, spacing: String) =
            """{"boardSetId":"$setId","boardId":"$boardId","forPage":$forPage$spacing}"""
        try {
            val set = ok("screens.create", """{"name":"Keyguard","rows":2,"columns":3}""").jsonObject.getValue("boardSet")
            val setId = set.jsonObject.getValue("id").jsonPrimitive.content
            val home = set.jsonObject.getValue("rootBoardId").jsonPrimitive.content
            val food = ok("screens.addPage", """{"boardSetId":"$setId","name":"Food"}""")
                .jsonObject.getValue("board").jsonObject.getValue("id").jsonPrimitive.content

            // Nothing set: the editor shows the Qt defaults as what `inherit` means.
            val fresh = editor(setId, home, forPage = false)
            assertEquals(null, size(fresh, "choices", "cellGapDp"))
            assertEquals(LINUX_DEFAULT_CELL_GAP_DP, size(fresh, "inherited", "cellGapDp"))
            assertEquals(LINUX_DEFAULT_OUTER_MARGIN_DP, size(fresh, "inherited", "outerMarginDp"))

            // An explicit zero on the Screen reaches inheriting Pages and is not mistaken for `inherit`.
            ok("screens.updateSettings", params(setId, home, false, ""","cellGapDp":0,"outerMarginDp":0"""))
            assertEquals(0, size(editor(setId, home, forPage = false), "choices", "cellGapDp"))
            assertEquals(0, size(editor(setId, food, forPage = true), "inherited", "outerMarginDp"))
            assertEquals(0, size(resolved(food), "cellGapDp"))
            assertEquals(0, size(resolved(food), "outerMarginDp"))

            // The largest values on one Page win over the Screen there only.
            ok("screens.updateSettings", params(setId, food, true, ""","cellGapDp":48,"outerMarginDp":64"""))
            assertEquals(48, size(resolved(food), "cellGapDp"))
            assertEquals(64, size(resolved(food), "outerMarginDp"))
            assertEquals(0, size(resolved(home), "cellGapDp"))

            // Out-of-range, fractional and text sizes are refused rather than clamped or dropped.
            for (bad in listOf(""","cellGapDp":49""", ""","outerMarginDp":-1""", ""","cellGapDp":2.5""", ""","cellGapDp":"8"""")) {
                assertEquals("invalid_board_setting", errorMessage("screens.updateSettings", params(setId, food, true, bad)))
            }
            assertEquals(48, size(resolved(food), "cellGapDp"))

            val backup = """{"path":${JsonPrimitive(dir.toString() + "/spacing.wingmate-backup")}}"""
            ok("backup.exportToFile", backup)
            ok("screens.updateSettings", params(setId, food, true, ""))
            assertEquals(0, size(resolved(food), "cellGapDp"))
            ok("backup.restoreFromFile", backup)

            core.close()
            core = newCore(dir).first
            fun assertSpacingKept(setId: String, home: String, food: String) {
                assertEquals(0, size(editor(setId, home, forPage = false), "choices", "cellGapDp"))
                assertEquals(0, size(editor(setId, home, forPage = false), "choices", "outerMarginDp"))
                assertEquals(null, size(editor(setId, home, forPage = true), "choices", "cellGapDp"))
                assertEquals(48, size(editor(setId, food, forPage = true), "choices", "cellGapDp"))
                assertEquals(64, size(editor(setId, food, forPage = true), "choices", "outerMarginDp"))
            }
            assertSpacingKept(setId, home, food)

            val obz = dir / "spacing.obz"
            ok("screens.exportObz", """{"boardSetId":"$setId","path":${JsonPrimitive(obz.toString())}}""")
            val copy = ok("screens.importFile", """{"path":${JsonPrimitive(obz.toString())}}""").jsonObject.getValue("boardSet").jsonObject
            val copyId = copy.getValue("id").jsonPrimitive.content
            val pages = ok("screens.list").jsonArray
                .single { it.jsonObject.getValue("boardSet").jsonObject.getValue("id").jsonPrimitive.content == copyId }
                .jsonObject.getValue("pages").jsonArray
            fun pageNamed(name: String) = pages.single { it.jsonObject.getValue("name").jsonPrimitive.content == name }
                .jsonObject.getValue("id").jsonPrimitive.content
            assertSpacingKept(copyId, pageNamed("Home"), pageNamed("Food"))
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun gridLayoutClampsOnlyTheCurrentWindowAndRestoresSavedSpacing() {
        fun layout(width: Double, height: Double, gap: Int?, margin: Int?) =
            linuxGridLayout(width, height, columns = 4, rows = 3, cellGapDp = gap, outerMarginDp = margin)

        // Zero spacing: cells meet edge to edge and fill the window exactly.
        val zero = layout(800.0, 600.0, gap = 0, margin = 0)
        assertEquals(LinuxGridLayoutDto(0.0, 0.0, 0.0, 200.0, 200.0), zero)

        // Unset spacing keeps the Qt defaults.
        val defaults = layout(800.0, 600.0, gap = null, margin = null)
        assertEquals(LINUX_DEFAULT_OUTER_MARGIN_DP.toDouble(), defaults.outerMargin)
        assertEquals(LINUX_DEFAULT_CELL_GAP_DP.toDouble(), defaults.columnGap)

        // Large values fit a large window as saved, shrink on a small one, and return when it grows again.
        val large = layout(1200.0, 900.0, gap = 48, margin = 64)
        assertEquals(LinuxGridLayoutDto(64.0, 48.0, 48.0, (1200.0 - 128 - 144) / 4, (900.0 - 128 - 96) / 3), large)
        val small = layout(160.0, 120.0, gap = 48, margin = 64)
        assertTrue(small.outerMargin < 64.0 && small.columnGap < 48.0 && small.rowGap < 48.0)
        assertTrue(small.cellWidth >= 24.0 - 1e-9 && small.cellHeight >= 24.0 - 1e-9)
        val columnsSpan = small.outerMargin * 2 + small.cellWidth * 4 + small.columnGap * 3
        assertEquals(160.0, columnsSpan, 1e-9)
        assertEquals(large, layout(1200.0, 900.0, gap = 48, margin = 64))

        // The core call the Qt grid uses gives the same numbers; null spacing means unset.
        val core = newCore().first
        try {
            val reply = json.parseToJsonElement(
                core.callJson("screens.gridLayout", """{"width":160,"height":120,"columns":4,"rows":3,"cellGapDp":48,"outerMarginDp":64}"""),
            ).jsonObject.getValue("ok").jsonObject
            assertEquals(small.cellWidth, reply.getValue("cellWidth").jsonPrimitive.double)
            assertEquals(small.rowGap, reply.getValue("rowGap").jsonPrimitive.double)
            val unset = json.parseToJsonElement(
                core.callJson("screens.gridLayout", """{"width":800,"height":600,"columns":4,"rows":3,"cellGapDp":null}"""),
            ).jsonObject.getValue("ok").jsonObject
            assertEquals(defaults.columnGap, unset.getValue("columnGap").jsonPrimitive.double)
        } finally {
            core.close()
        }
    }

    @Test
    fun messageBarActionsKeepEmptyApartFromDefaultsAndSurviveReopenAndObz() {
        val dir = tempDir()
        var core = newCore(dir).first
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject
        fun ok(method: String, params: String = "{}") = call(method, params).let { reply ->
            reply["ok"] ?: error("$method failed: ${reply["error"]}")
        }
        fun errorMessage(method: String, params: String) =
            call(method, params).getValue("error").jsonObject.getValue("message").jsonPrimitive.content
        fun text(element: JsonElement, vararg path: String) =
            path.fold(element) { node, key -> node.jsonObject.getValue(key) }.jsonPrimitive.content
        fun names(element: JsonElement?) = (element as? JsonArray)?.map { it.jsonPrimitive.content }
        fun editor(setId: String) = ok("screens.messageBarActions", """{"boardSetId":"$setId"}""").jsonObject
        fun saved(setId: String) = names(editor(setId)["actions"])
        fun resolved(boardId: String) = names(
            ok("screens.snapshot", """{"boardId":"$boardId"}""").jsonObject.getValue("settings").jsonObject["messageBarActions"],
        )
        fun setParams(setId: String, boardId: String, actions: String) =
            """{"boardSetId":"$setId","boardId":"$boardId","actions":$actions}"""
        fun set(setId: String, boardId: String, actions: String) =
            ok("screens.updateMessageBarActions", setParams(setId, boardId, actions))
        try {
            // An imported Screen: Home has its own Page list, Food follows the Screen.
            val obf = dir / "home.obf"
            FileSystem.SYSTEM.write(obf) {
                writeUtf8(
                    """{"format":"open-board-0.1","id":"home","name":"Home",""" +
                        """"buttons":[{"id":"b1","label":"yes"}],"grid":{"rows":1,"columns":1,"order":[["b1"]]},""" +
                        """"ext_wingmate_page_settings":{"messageBarActions":["hold","clear"]}}""",
                )
            }
            val imported = ok("screens.importFile", """{"path":${JsonPrimitive(obf.toString())}}""").jsonObject.getValue("boardSet")
            val setId = text(imported, "id")
            val home = text(imported, "rootBoardId")
            val food = text(ok("screens.addPage", """{"boardSetId":"$setId","name":"Food"}"""), "board", "id")
            val other = ok("screens.create", """{"name":"Other"}""").jsonObject.getValue("boardSet")
            val otherId = text(other, "id")
            val otherHome = text(other, "rootBoardId")

            // Defaults: nothing saved, Speak from the speak setting.
            assertEquals(null, saved(setId))
            assertEquals(listOf("Speak"), names(editor(setId)["defaultActions"]))
            assertEquals(listOf("Home"), names(editor(setId)["pagesWithOwnActions"]))

            // Unrelated Screen choices set elsewhere must survive every Message bar edit.
            ok(
                "screens.updateSettings",
                """{"boardSetId":"$setId","boardId":"$home","forPage":false,"returnBehavior":"Previous","labelAtTop":"on"}""",
            )
            // The defaults follow the app's speak setting.
            ok("settings.update", """{"boardShowSpeakButton":false}""")
            assertEquals(emptyList(), names(editor(setId)["defaultActions"]))
            assertEquals(emptyList(), resolved(food))

            // A reordered subset reaches Pages that follow the Screen; Home keeps its own list.
            val reply = set(setId, food, """["Clear","Speak"]""")
            assertEquals(listOf("Clear", "Speak"), names(reply.jsonObject.getValue("editor").jsonObject["actions"]))
            assertEquals(listOf("Clear", "Speak"), resolved(food))
            assertEquals(listOf("Hold", "Clear"), resolved(home))
            assertEquals(null, saved(otherId))

            // Removing every action is saved as empty, not as the defaults.
            set(setId, food, "[]")
            assertEquals(emptyList(), saved(setId))
            assertEquals(emptyList(), resolved(food))
            // Restoring defaults clears the list, so it follows the speak setting again.
            set(setId, food, "null")
            assertEquals(null, saved(setId))
            ok("settings.update", """{"boardShowSpeakButton":true}""")
            assertEquals(listOf("Speak"), resolved(food))

            set(setId, food, """["DeleteLast","Hold"]""")
            set(otherId, otherHome, "[]")
            val foodSettings = ok("screens.snapshot", """{"boardId":"$food"}""").jsonObject.getValue("settings")
            assertEquals("Previous", text(foodSettings, "returnBehavior"))
            assertEquals("true", text(foodSettings, "labelAtTop"))

            // Malformed requests are rejected rather than resetting or dropping choices.
            assertEquals("invalid_message_bar_actions", errorMessage("screens.updateMessageBarActions", setParams(setId, food, """["Dance"]""")))
            assertEquals(
                "invalid_message_bar_actions",
                errorMessage("screens.updateMessageBarActions", """{"boardSetId":"$setId","boardId":"$food"}"""),
            )

            // Screen lock and Editing Access both block a save.
            ok("screens.toggleLock", """{"boardSetId":"$setId"}""")
            assertEquals("true", text(editor(setId), "isLocked"))
            assertEquals("screen_locked", errorMessage("screens.updateMessageBarActions", setParams(setId, food, "null")))
            ok("screens.toggleLock", """{"boardSetId":"$setId"}""")
            ok("editingAccess.setCode", """{"code":"1234"}""")
            ok("editingAccess.lock")
            assertEquals("editing_locked", errorMessage("screens.updateMessageBarActions", setParams(setId, food, "null")))
            ok("editingAccess.unlock", """{"code":"1234"}""")
            ok("editingAccess.clear", """{"code":"1234"}""")
            assertEquals(listOf("DeleteLast", "Hold"), saved(setId))

            core.close()
            core = newCore(dir).first
            assertEquals(listOf("DeleteLast", "Hold"), saved(setId))
            assertEquals(listOf("DeleteLast", "Hold"), resolved(food))
            assertEquals(emptyList(), saved(otherId))

            // OBZ transfer keeps the order, the explicit empty list and the Page's own list.
            fun pagesOf(copyId: String) = ok("screens.list").jsonArray
                .single { text(it, "boardSet", "id") == copyId }
                .jsonObject.getValue("pages").jsonArray
            fun transfer(id: String, file: String): String {
                val obz = dir / file
                ok("screens.exportObz", """{"boardSetId":"$id","path":${JsonPrimitive(obz.toString())}}""")
                return text(ok("screens.importFile", """{"path":${JsonPrimitive(obz.toString())}}""").jsonObject.getValue("boardSet"), "id")
            }
            val copyId = transfer(setId, "screen.obz")
            assertEquals(listOf("DeleteLast", "Hold"), saved(copyId))
            val copyPages = pagesOf(copyId)
            fun pageNamed(name: String) = text(copyPages.single { text(it, "name") == name }, "id")
            assertEquals(listOf("DeleteLast", "Hold"), resolved(pageNamed("Food")))
            assertEquals(listOf("Hold", "Clear"), resolved(pageNamed("Home")))
            val otherCopy = transfer(otherId, "other.obz")
            assertEquals(emptyList(), saved(otherCopy))
            assertEquals(emptyList(), resolved(text(pagesOf(otherCopy).single(), "id")))
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun returnAfterSelectionResolvesPageOverScreenAndFollowsTheSharedRule() {
        val (core, _, dir) = newCore()
        try {
            fun call(method: String, params: String) = json.parseToJsonElement(core.callJson(method, params)).jsonObject
            fun ok(method: String, params: String) = call(method, params)["ok"]!!.jsonObject

            val boardSet = ok("screens.create", """{"name":"Return","rows":2,"columns":2,"rootBoardName":"A"}""")["boardSet"]!!.jsonObject
            val setId = boardSet["id"]!!.jsonPrimitive.content
            val a = boardSet["rootBoardId"]!!.jsonPrimitive.content
            val b = ok("screens.addPage", """{"boardSetId":"$setId","name":"B"}""")["board"]!!.jsonObject["id"]!!.jsonPrimitive.content
            val c = ok("screens.addPage", """{"boardSetId":"$setId","name":"C"}""")["board"]!!.jsonObject["id"]!!.jsonPrimitive.content

            fun returnFrom(boardId: String, stack: List<String>): Pair<String, List<String>> {
                val stackJson = stack.joinToString(",") { "\"$it\"" }
                val result = ok("screens.returnAfterSelection", """{"boardId":"$boardId","boardStack":[$stackJson]}""")
                return result["boardId"]!!.jsonPrimitive.content to
                    result["boardStack"]!!.jsonArray.map { it.jsonPrimitive.content }
            }
            fun setReturn(boardId: String, forPage: Boolean, behavior: String) {
                ok("screens.updateSettings", """{"boardSetId":"$setId","boardId":"$boardId","forPage":$forPage,"returnBehavior":"$behavior"}""")
            }

            // App default is Stay.
            assertEquals(c to listOf(a, b), returnFrom(c, listOf(a, b)))

            // Screen default applies to every Page without its own choice.
            setReturn(c, forPage = false, behavior = "StartPage")
            assertEquals(a to emptyList(), returnFrom(c, listOf(a, b)))
            assertEquals(a to emptyList(), returnFrom(b, listOf(a)))

            // Page choice overrides the Screen default.
            setReturn(c, forPage = true, behavior = "Previous")
            assertEquals(b to listOf(a), returnFrom(c, listOf(a, b)))
            assertEquals(c to emptyList(), returnFrom(c, emptyList()))

            // Start Page while already on it keeps the Page and clears history.
            assertEquals(a to emptyList(), returnFrom(a, listOf(b)))

            assertNotNull(call("screens.returnAfterSelection", """{"boardId":"missing","boardStack":[]}""")["error"])
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun stayOnCurrentPageIsOfferedOnlyWhenSelectionWouldLeaveAndSuppressesTheReturn() {
        val (core, _, dir) = newCore()
        try {
            fun call(method: String, params: String) = json.parseToJsonElement(core.callJson(method, params)).jsonObject
            fun ok(method: String, params: String) = call(method, params)["ok"]!!

            val boardSet = ok("screens.create", """{"name":"Stay","rows":2,"columns":2,"rootBoardName":"A"}""").jsonObject["boardSet"]!!.jsonObject
            val setId = boardSet["id"]!!.jsonPrimitive.content
            val a = boardSet["rootBoardId"]!!.jsonPrimitive.content
            val b = ok("screens.addPage", """{"boardSetId":"$setId","name":"B"}""").jsonObject["board"]!!.jsonObject["id"]!!.jsonPrimitive.content
            fun stackJson(stack: List<String>) = stack.joinToString(",", "[", "]") { "\"$it\"" }
            fun canStay(boardId: String, stack: List<String>) =
                ok("screens.canStayOnCurrentPage", """{"boardId":"$boardId","boardStack":${stackJson(stack)}}""").jsonPrimitive.boolean
            fun returnFrom(boardId: String, stack: List<String>, stay: Boolean): String =
                ok("screens.returnAfterSelection", """{"boardId":"$boardId","boardStack":${stackJson(stack)},"stayOnCurrentPage":$stay}""")
                    .jsonObject["boardId"]!!.jsonPrimitive.content
            fun setReturn(behavior: String) {
                ok("screens.updateSettings", """{"boardSetId":"$setId","boardId":"$b","forPage":false,"returnBehavior":"$behavior"}""")
            }

            // Stay never navigates away, so there is nothing to offer.
            assertFalse(canStay(b, listOf(a)))

            setReturn("Previous")
            assertTrue(canStay(b, listOf(a)))
            assertFalse(canStay(b, emptyList()), "Previous without history keeps the Page anyway")
            assertEquals(b, returnFrom(b, listOf(a), stay = true))
            assertEquals(a, returnFrom(b, listOf(a), stay = false))

            setReturn("StartPage")
            assertTrue(canStay(b, emptyList()))
            assertFalse(canStay(a, emptyList()), "Start Page already shown")
            assertEquals(b, returnFrom(b, emptyList(), stay = true))
            assertEquals(a, returnFrom(b, emptyList(), stay = false))

            assertNotNull(call("screens.canStayOnCurrentPage", """{"boardId":"missing","boardStack":[]}""")["error"])
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun buttonActionsKeepImportedOrderWhitespaceAndRoundTripThroughObz() {
        val (core, _, dir) = newCore()
        fun reply(method: String, params: String) = json.parseToJsonElement(core.callJson(method, params)).jsonObject
        fun call(method: String, params: String = "{}") = reply(method, params).getValue("ok")
        fun cell(boardId: String) =
            call("screens.snapshot", """{"boardId":"$boardId"}""").jsonObject.getValue("cells").jsonArray.single().jsonObject
        fun actions(cell: JsonElement) = cell.jsonObject.getValue("actions").jsonArray.map { it.jsonPrimitive.content }
        fun kinds(cell: JsonElement) =
            cell.jsonObject.getValue("actionDetails").jsonArray.map { it.jsonObject.getValue("kind").jsonPrimitive.content }
        fun rootOf(set: JsonElement) = set.jsonObject.getValue("rootBoardId").jsonPrimitive.content
        // What the Button inspector sends: every unchanged field echoed back alongside the action list.
        fun inspectorSave(boardId: String, label: String, actions: List<String>) = reply(
            "screens.upsertButton",
            buildString {
                append("""{"boardId":"$boardId","row":0,"col":0,"label":"$label","backgroundColor":"rgb(10, 20, 30)",""")
                append(""""rowSpan":1,"columnSpan":1,"actions":""")
                append(actions.joinToString(",", "[", "]") { "\"$it\"" })
                append("}")
            },
        )
        try {
            val obf = dir / "imported.obf"
            FileSystem.SYSTEM.write(obf) {
                writeUtf8(
                    """{"format":"open-board-0.1","id":"home","name":"Home",
                    "buttons":[{"id":"b1","label":"Hi","background_color":"rgb(10, 20, 30)","sound_id":"s1",
                      "actions":[":vendor-unfamiliar","+ hi there ",":speak"]}],
                    "sounds":[{"id":"s1","content_type":"audio/wav","data_url":"data:audio/wav;base64,UklGRiQAAABXQVZFZm10IBAAAAABAAEAQB8AAIA+AAACABAAZGF0YQAAAAA="}],
                    "grid":{"rows":1,"columns":1,"order":[["b1"]]}}""",
                )
            }
            val imported = call("screens.importFile", """{"path":${JsonPrimitive(obf.toString())}}""").jsonObject.getValue("boardSet")
            val board = rootOf(imported)
            val original = cell(board)
            assertEquals(listOf(":vendor-unfamiliar", "+ hi there ", ":speak"), actions(original))
            assertEquals(listOf("Unsupported", "Insert", "Speak"), kinds(original))

            // A label-only edit keeps the unfamiliar first action, insertion whitespace, appearance and recording.
            assertNotNull(inspectorSave(board, "Hello", actions(original))["ok"])
            val relabeled = cell(board)
            assertEquals("Hello", relabeled.getValue("label").jsonPrimitive.content)
            assertEquals(actions(original), actions(relabeled))
            assertEquals("rgb(10, 20, 30)", relabeled.getValue("backgroundColor").jsonPrimitive.content)

            val reordered = listOf(":vendor-unfamiliar", ":speak", "+ hi there ")
            inspectorSave(board, "Hello", reordered)
            assertEquals(reordered, actions(cell(board)))

            val obz = dir / "roundtrip.obz"
            call("screens.exportObz", """{"boardSetId":"${imported.jsonObject.getValue("id").jsonPrimitive.content}","path":${JsonPrimitive(obz.toString())}}""")
            FileSystem.SYSTEM.openZip(obz).use { zip ->
                // The imported recording is still attached to the Button after both edits.
                val exported = zip.listRecursively("/".toPath()).single { it.name.endsWith(".obf") }
                val page = json.parseToJsonElement(zip.read(exported) { readUtf8() }).jsonObject
                val soundId = page.getValue("buttons").jsonArray.single().jsonObject.getValue("sound_id").jsonPrimitive.content
                assertEquals(soundId, page.getValue("sounds").jsonArray.single().jsonObject.getValue("id").jsonPrimitive.content)
            }
            val reimported = cell(rootOf(call("screens.importFile", """{"path":${JsonPrimitive(obz.toString())}}""").jsonObject.getValue("boardSet")))
            assertEquals(reordered, actions(reimported))
            assertEquals(listOf("Unsupported", "Speak", "Insert"), kinds(reimported))
            assertEquals("Hello", reimported.getValue("label").jsonPrimitive.content)

            // A locked Screen rejects the save and keeps its actions.
            call("screens.toggleLock", """{"boardSetId":"${imported.jsonObject.getValue("id").jsonPrimitive.content}"}""")
            assertEquals("screen_locked", inspectorSave(board, "Locked", listOf(":clear"))["error"]!!.jsonObject["message"]!!.jsonPrimitive.content)
            assertEquals(reordered, actions(cell(board)))
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun windowsMediaUrlPreservesDriveAndUnicode() {
        val url = "file:///C:/Prøve 東京/media/🦋.png"
        assertEquals(url, """C:\Prøve 東京\media\🦋.png""".toPath().localFileUrl())
        assertEquals("C:/Prøve 東京/media/🦋.png".toPath(), url.localFilePath())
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
                val exp = json.parseToJsonElement(core1.callJson("backup.exportToFile", """{"path":${JsonPrimitive(backupPath.toString())}}""")).jsonObject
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
                    core2.callJson("backup.restoreFromFile", """{"path":${JsonPrimitive(backupPath.toString())}}"""),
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
    fun hidingHistoryRejectsAnEarlierTypingSelectionWithoutSpeakingOrChangingTheMessage() {
        val (core, host, dir) = newCore()
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok")
        try {
            call("session.speakText", """{"text":"Synthetic item","recordHistory":true}""")
            val entry = call("typing.state").jsonObject.getValue("history").jsonArray.single().jsonObject
            val activation = """{"phraseId":${entry.getValue("id")},"behavior":"SpeakAndAdd"}"""
            call("session.editText", """{"text":"Draft"}""")
            val playbackCount = host.spoken.size

            call("settings.update", """{"historyVisible":false}""")
            val reply = json.parseToJsonElement(core.callJson("session.activatePhrase", activation)).jsonObject
            assertEquals("notfound", reply.getValue("error").jsonObject.getValue("kind").jsonPrimitive.content)
            assertEquals("Draft", call("session.state").jsonObject.getValue("activeText").jsonPrimitive.content)
            assertEquals(playbackCount, host.spoken.size)

            call("settings.update", """{"historyVisible":true}""")
            call("session.activatePhrase", activation)
            assertEquals(playbackCount + 1, host.spoken.size)
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun historyVisibilityIsCapturedWhenSpeechIsRequestedOnEverySpeechPath() {
        val dir = tempDir()
        val (core, host, _) = newCore(dir)
        fun call(method: String, params: String = "{}"): JsonElement {
            val reply = json.parseToJsonElement(core.callJson(method, params)).jsonObject
            return assertNotNull(reply["ok"], "$method failed: $reply")
        }
        fun setHistory(visible: Boolean) = call("settings.update", """{"historyVisible":$visible}""")
        fun speakMessage(text: String) {
            call("session.editText", """{"text":"$text"}""")
            val prepared = call("session.prepareSpeak").jsonObject
            call(
                "session.speakPrepared",
                buildJsonObject {
                    put("activeText", prepared.getValue("activeText"))
                    put("segments", prepared.getValue("segments"))
                    put("visibleInHistory", prepared.getValue("visibleInHistory"))
                }.toString(),
            )
        }
        /** Flips History while [text] is still playing, so completion happens after the settings change. */
        fun toggleHistoryDuring(text: String, visible: Boolean) {
            host.duringPlayback = { played ->
                if (played == text || played.endsWith(text)) {
                    host.duringPlayback = {}
                    setHistory(visible)
                }
            }
        }
        try {
            call("session.editText", """{"text":"Synthetic held"}""")
            call("session.holdOrSwap")

            // History on at request time: stays visible though History is turned off before playback finishes.
            toggleHistoryDuring("Synthetic visible one", visible = false)
            speakMessage("Synthetic visible one")

            // History off at request time: stays hidden though History is turned back on mid-playback.
            toggleHistoryDuring("Synthetic hidden message", visible = true)
            speakMessage("Synthetic hidden message")
            setHistory(false)

            // Multilingual Message, direct Phrase speech, a recording and cloud fallback, all with History off.
            call(
                "session.speakPrepared",
                """{"activeText":"Synthetic hidden multilingual","visibleInHistory":false,"segments":[
                    {"text":"Synthetic hidden"},{"text":"multilingual","languageTag":"da-DK"}]}""",
            )
            call("session.speakText", """{"text":"Synthetic hidden phrase","recordHistory":true}""")
            val recording = dir / "synthetic-recording.wav"
            call(
                "session.speakText",
                """{"text":"Synthetic hidden recording","recordHistory":true,"recordingPath":${JsonPrimitive(recording.toString())}}""",
            )
            call("speech.setEngine", """{"engine":"ELEVENLABS"}""")
            call("session.editText", """{"text":"Synthetic hidden fallback"}""")
            val fallback = call("session.speak").jsonObject
            assertEquals("SpeechFallback", fallback.getValue("notice").jsonPrimitive.content)
            call("speech.setEngine", """{"engine":"SYSTEM"}""")

            setHistory(true)
            call("session.editText", """{"text":"Synthetic visible two"}""")
            call("session.speak")

            // Toggling History and caching never touch the composed or Held Message.
            val session = call("session.state").jsonObject
            assertEquals("Synthetic visible two", session.getValue("activeText").jsonPrimitive.content)
            assertEquals("Synthetic held", session.getValue("heldText").jsonPrimitive.content)
            assertTrue(host.spoken.any { it.contains("fallback") })
            assertEquals(listOf(recording.toString()), host.playedFiles)
        } finally {
            core.close()
        }

        val (restarted, _, _) = newCore(dir)
        try {
            fun call(method: String, params: String = "{}"): JsonElement =
                json.parseToJsonElement(restarted.callJson(method, params)).jsonObject.getValue("ok")
            fun texts(list: JsonElement) = list.jsonArray.map { it.jsonObject.getValue("text").jsonPrimitive.content }
            call("krunner.setIncludeHistory", """{"enabled":true}""")
            call("settings.update", """{"likelyNextPageEnabled":true}""")
            val typing = call("typing.state").jsonObject
            val history = texts(typing.getValue("history"))
            val likelyNext = texts(typing.getValue("likelyNext"))
            val krunner = texts(call("krunner.query", """{"query":"wm synthetic"}"""))

            assertEquals(listOf("Synthetic visible two", "Synthetic visible one"), history)
            assertEquals(listOf("Synthetic visible one"), likelyNext)
            assertEquals(setOf("Synthetic visible one", "Synthetic visible two"), krunner.toSet())
        } finally {
            restarted.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun clearHistoryPurgesGeneratedSpeechButKeepsPersonalRecordings() {
        val dir = tempDir()
        var undeletable: Path? = null
        val fs = object : ForwardingFileSystem(FileSystem.SYSTEM) {
            override fun delete(path: Path, mustExist: Boolean) {
                if (path == undeletable) throw IOException("Synthetic failure")
                super.delete(path, mustExist)
            }
        }
        val core = LinuxCore(dir.toString(), FakeSpeechHost(), fs)
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok").jsonObject
        try {
            val speechDir = dir / "cache" / "speech"
            val cachedAudio = speechDir / "azure-12345.mp3"
            val ephemeralAudio = speechDir / "ephemeral-azure-99999.mp3"
            FileSystem.SYSTEM.write(cachedAudio) { writeUtf8("synthetic audio") }
            FileSystem.SYSTEM.write(ephemeralAudio) { writeUtf8("finished one-off audio") }
            val recording = call("phrases.add", """{"text":"Synthetic recorded","recording":"$firstTake"}""")
                .getValue("phrase").jsonObject.getValue("recordingPath").jsonPrimitive.content

            undeletable = cachedAudio
            val partial = call("history.clear").getValue("speech").jsonObject
            assertEquals(1, partial.getValue("failedFiles").jsonPrimitive.int)
            assertTrue(FileSystem.SYSTEM.exists(cachedAudio))

            undeletable = null
            val cleared = call("history.clear")
            assertEquals(0, cleared.getValue("speech").jsonObject.getValue("failedFiles").jsonPrimitive.int)
            assertTrue(cleared.getValue("typing").jsonObject.getValue("history").jsonArray.isEmpty())
            assertFalse(FileSystem.SYSTEM.exists(cachedAudio))
            assertFalse(FileSystem.SYSTEM.exists(ephemeralAudio))
            assertTrue(FileSystem.SYSTEM.exists(recording.toPath()))
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    /** Fake Azure provider: GET lists one voice, POST returns synthetic MP3 bytes unless [offline]. */
    private class FakeAzure {
        var offline = false
        var syntheses = 0
        val client = HttpClient(MockEngine { request ->
            check(!offline) { "Synthetic network failure" }
            if (request.method.value == "GET") {
                respond(
                    content = """[{"Name":"Synthetic Voice","ShortName":"en-US-SyntheticNeural","Gender":"Female","Locale":"en-US","DisplayName":"Synthetic"}]""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            } else {
                syntheses += 1
                respond(ByteArray(1_000 * syntheses) { 7 }, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "audio/mpeg"))
            }
        }) {
            followRedirects = false
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
    }

    @Test
    fun messageExportKeepsRecordingsAfterSpeechCacheClearAndNeverFillsTheCache() {
        val dir = tempDir()
        val recording = dir / "media" / "clip.wav"
        FileSystem.SYSTEM.createDirectories(recording.parent!!)
        FileSystem.SYSTEM.write(recording) { writeUtf8("synthetic recording") }
        FileSystem.SYSTEM.write(dir / "session.json") {
            writeUtf8("""{"activeMessage":{"parts":[
                {"displayText":"Synthetic cached","spokenText":"Synthetic cached"},
                {"displayText":"Synthetic recorded","recordingPath":${JsonPrimitive(recording.toString())}}
            ]},"heldMessage":{"parts":[{"displayText":"Synthetic held"}]}}""")
        }
        val azure = FakeAzure()
        val (core, _, _) = newCore(dir, http = azure.client)
        fun call(method: String, params: String = "{}"): JsonElement {
            val reply = json.parseToJsonElement(core.callJson(method, params)).jsonObject
            return assertNotNull(reply["ok"], "$method failed: $reply")
        }
        fun cachedFiles() = call("speechCache.status").jsonObject.getValue("fileCount").jsonPrimitive.int
        try {
            call("speech.saveAzureConfig", """{"endpoint":"https://westeurope.api.cognitive.microsoft.com/","subscriptionKey":"synthetic-key"}""")
            val session = kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(5000) {
                    while (!call("session.state").jsonObject.getValue("isLoaded").jsonPrimitive.boolean) kotlinx.coroutines.delay(10)
                    call("session.state")
                }
            }
            call("session.speakText", """{"text":"Synthetic cached","recordHistory":true,"visibleInHistory":true}""")
            assertEquals(1, cachedFiles())
            assertEquals(0, call("speechCache.clear").jsonObject.getValue("remaining").jsonObject.getValue("fileCount").jsonPrimitive.int)

            val plan = call("session.prepareAudioExport").jsonArray.map { it.jsonObject }
            assertEquals(listOf("speech", "recording"), plan.map { it.getValue("type").jsonPrimitive.content })
            assertEquals(recording.toString(), plan[1].getValue("path").jsonPrimitive.content)
            val before = azure.syntheses
            call("session.synthesizeExport", plan[0].toString())
            assertEquals(before + 1, azure.syntheses)

            // Export renders directly: nothing lands in the cache, and the Message, History and recording are untouched.
            assertEquals(0, cachedFiles())
            assertEquals(session, call("session.state"))
            assertEquals(listOf("Synthetic cached"), call("typing.state").jsonObject.getValue("history").jsonArray.map {
                it.jsonObject.getValue("text").jsonPrimitive.content
            })
            assertTrue(FileSystem.SYSTEM.exists(recording))
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun clearingSpeechCacheKeepsDataProtectsPlaybackAndReplaysOnlineAndOffline() {
        val dir = tempDir()
        val azure = FakeAzure()
        val (core, host, _) = newCore(dir, http = azure.client)
        fun call(method: String, params: String = "{}"): JsonObject {
            val reply = json.parseToJsonElement(core.callJson(method, params)).jsonObject
            return assertNotNull(reply["ok"], "$method failed: $reply").jsonObject
        }
        fun history() = call("typing.state").getValue("history").jsonArray.map { it.jsonObject }
        fun replay(entry: JsonObject) = call(
            "session.speakText",
            buildJsonObject {
                put("text", entry.getValue("text").jsonPrimitive.content)
                put("recordingPath", entry.getValue("recordingPath").jsonPrimitive.content)
            }.toString(),
        )
        fun exists(path: String) = FileSystem.SYSTEM.exists(path.toPath())
        val recording: String
        try {
            call("speech.saveAzureConfig", """{"endpoint":"https://westeurope.api.cognitive.microsoft.com/","subscriptionKey":"synthetic-key"}""")
            call("session.speakText", """{"text":"Synthetic first","recordHistory":true,"visibleInHistory":true}""")
            call("session.speakText", """{"text":"Synthetic second","recordHistory":true,"visibleInHistory":true}""")
            recording = call("phrases.add", """{"text":"Synthetic recorded","recording":"$firstTake"}""")
                .getValue("phrase").jsonObject.getValue("recordingPath").jsonPrimitive.content
            call("session.editText", """{"text":"Synthetic held"}""")
            call("session.holdOrSwap")
            call("session.editText", """{"text":"Synthetic active"}""")

            val (second, first) = history()
            val firstAudio = first.getValue("recordingPath").jsonPrimitive.content
            val secondAudio = second.getValue("recordingPath").jsonPrimitive.content
            val status = call("speechCache.status")
            assertEquals(2, status.getValue("fileCount").jsonPrimitive.content.toInt())
            assertEquals(3_000L, status.getValue("usedBytes").jsonPrimitive.content.toLong())
            assertEquals("100mb", status.getValue("limit").jsonPrimitive.content)

            // Offline replay plays the kept audio without contacting the provider.
            azure.offline = true
            host.rejectMissingFiles = true
            val offlineCached = replay(first)
            assertEquals(firstAudio, host.playedFiles.last())
            assertNull(offlineCached["notice"]?.jsonPrimitive?.contentOrNull)

            // The replayed file is still queued in the player, so clearing keeps it and says so.
            host.playing = true
            val partial = call("speechCache.clear")
            assertEquals(1, partial.getValue("removedFiles").jsonPrimitive.content.toInt())
            assertEquals(2_000L, partial.getValue("freedBytes").jsonPrimitive.content.toLong())
            assertEquals(1, partial.getValue("inUseFiles").jsonPrimitive.content.toInt())
            assertEquals(1_000L, partial.getValue("remaining").jsonObject.getValue("usedBytes").jsonPrimitive.content.toLong())
            assertTrue(exists(firstAudio))
            assertFalse(exists(secondAudio))

            host.playing = false
            val rest = call("speechCache.clear")
            assertEquals(1, rest.getValue("removedFiles").jsonPrimitive.content.toInt())
            assertEquals(0, rest.getValue("remaining").jsonObject.getValue("fileCount").jsonPrimitive.content.toInt())

            // Offline replay of cleared audio falls back to system speech and reports it.
            val offline = replay(second)
            assertEquals("SpeechFallback", offline.getValue("notice").jsonPrimitive.content)
            assertEquals("Synthetic second", host.spoken.last())

            // Online replay regenerates with the cloud voice and keeps the new audio.
            azure.offline = false
            val before = azure.syntheses
            val online = replay(second)
            assertNull(online["notice"]?.jsonPrimitive?.contentOrNull)
            assertEquals(before + 1, azure.syntheses)
            assertTrue(host.playedFiles.last().startsWith((dir / "cache" / "speech").toString()))
            assertEquals(1, call("speechCache.status").getValue("fileCount").jsonPrimitive.content.toInt())

            val live = call("session.state")
            assertEquals("Synthetic active", live.getValue("activeText").jsonPrimitive.content)
            assertEquals("Synthetic held", live.getValue("heldText").jsonPrimitive.content)
            // History text and visibility are untouched; replays did not add entries.
            assertEquals(listOf("Synthetic second", "Synthetic first"), history().map { it.getValue("text").jsonPrimitive.content })
        } finally {
            core.close()
        }

        val (restarted, _, _) = newCore(dir, http = azure.client)
        try {
            fun call(method: String, params: String = "{}") =
                json.parseToJsonElement(restarted.callJson(method, params)).jsonObject.getValue("ok").jsonObject
            val texts = call("typing.state").getValue("history").jsonArray.map { it.jsonObject.getValue("text").jsonPrimitive.content }
            assertTrue("Synthetic first" in texts && "Synthetic second" in texts)
            assertTrue(FileSystem.SYSTEM.exists(recording.toPath()))
            // Bootstrap waits for the restored session.
            val session = call("app.bootstrap").getValue("session").jsonObject
            assertEquals("Synthetic active", session.getValue("activeText").jsonPrimitive.content)
            assertEquals("Synthetic held", session.getValue("heldText").jsonPrimitive.content)
            assertTrue(call("speech.getConfigs").getValue("azureConfigured").jsonPrimitive.boolean)
            assertEquals(1, call("speechCache.status").getValue("fileCount").jsonPrimitive.content.toInt())
        } finally {
            restarted.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun speechCacheOffStopsKeepingNewSpeechAndPersists() {
        val dir = tempDir()
        val azure = FakeAzure()
        val (core, _, _) = newCore(dir, http = azure.client)
        fun reply(method: String, params: String = "{}") = json.parseToJsonElement(core.callJson(method, params)).jsonObject
        fun call(method: String, params: String = "{}") = assertNotNull(reply(method, params)["ok"], "$method failed").jsonObject
        try {
            call("speech.saveAzureConfig", """{"endpoint":"https://westeurope.api.cognitive.microsoft.com/","subscriptionKey":"synthetic-key"}""")
            assertTrue("error" in reply("speechCache.setLimit", """{"limit":"unlimited"}"""))
            assertEquals("off", call("speechCache.setLimit", """{"limit":"off"}""").getValue("limit").jsonPrimitive.content)
            call("session.speakText", """{"text":"Synthetic unkept","recordHistory":true,"visibleInHistory":true}""")
            call("session.speakText", """{"text":"Synthetic unkept","recordHistory":true,"visibleInHistory":true}""")
            val entry = call("typing.state").getValue("history").jsonArray.first().jsonObject
            assertNull(entry["recordingPath"]?.jsonPrimitive?.contentOrNull)
            // Each request reaches the provider again, and only the latest one-off file remains.
            assertEquals(2, azure.syntheses)
            assertEquals(1, call("speechCache.status").getValue("fileCount").jsonPrimitive.content.toInt())
        } finally {
            core.close()
        }
        val (restarted, _, _) = newCore(dir, http = azure.client)
        try {
            val status = json.parseToJsonElement(restarted.callJson("speechCache.status", "{}")).jsonObject.getValue("ok").jsonObject
            assertEquals("off", status.getValue("limit").jsonPrimitive.content)
        } finally {
            restarted.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun cloudPreloadRespectsConsentCancellationAndPlaybackIdentity() = runBlocking {
        val dir = tempDir()
        val store = LinuxStore(dir.toString())
        val first = Voice(name = "en-US-JennyNeural", selectedLanguage = "en-US", provider = VoiceProvider.AZURE)
        store.saveSpeechConfig(SpeechServiceConfig("https://westeurope.api.cognitive.microsoft.com/", "fake"))
        // A Danish voice must not replace the selected voice for a Danish Button, or preloaded audio is missed.
        val danish = first.copy(name = "da-DK-ChristelNeural", selectedLanguage = "da-DK")
        store.saveVoices(listOf(first, first.copy(name = "en-US-GuyNeural"), danish))
        store.saveSelected(first)
        store.update(store.get().copy(ttsEngine = TtsEngine.AZURE_USER_RESOURCE, primaryLanguage = "en-US"))
        val buttons = listOf(ObfButton("a", "Alpha"), ObfButton("b", "Beta"), ObfButton("c", "Gamma", soundId = "personal"))
        store.saveBoard(ObfBoard("open-board-0.1", "page", buttons = buttons, grid = ObfGrid(1, 3, listOf(buttons.map { it.id }))))
        store.saveBoardSet(ObfBoardSet("set", "Synthetic", "page", listOf("page"), createdAt = 1, updatedAt = 1))
        store.close()

        val passes = Channel<Boolean>(Channel.UNLIMITED)
        val started = Channel<Unit>(Channel.UNLIMITED)
        val release = Channel<Unit>(Channel.UNLIMITED)
        val host = FakeSpeechHost()
        val count = kotlinx.coroutines.flow.MutableStateFlow(0)
        val engine = MockEngine {
            val request = ++count.value
            started.send(Unit)
            if (request == 1) release.receive()
            if (request == 2) respond("", HttpStatusCode.BadRequest)
            else respond(byteArrayOf(1, 2, 3))
        }
        val core = LinuxCore(dir.toString(), host, preloadFailureChanged = { passes.trySend(it) }) {
            HttpClient(engine) { followRedirects = false }
        }
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok")
        fun save(page: Boolean, choice: String) = call(
            "screens.updateSettings",
            """{"boardSetId":"set","boardId":"page","forPage":$page,"cacheSpeech":"$choice"}""",
        )
        suspend fun completed(failed: Boolean = false) {
            assertEquals(failed, withTimeout(5000) { passes.receive() })
        }
        try {
            completed() // Starts offline.
            save(false, "on")
            completed()
            assertTrue(started.tryReceive().isFailure)
            save(true, "off")
            completed()
            call("preload.online", """{"online":true}""")
            completed()
            assertTrue(started.tryReceive().isFailure)

            save(true, "inherit")
            withTimeout(5000) { started.receive() }
            call("session.editText", """{"text":"Synthetic draft"}""")
            save(false, "off")
            completed()
            release.send(Unit)
            assertTrue(started.tryReceive().isFailure)

            save(false, "on")
            completed(failed = true)
            call("preload.retry")
            completed()
            assertTrue(host.playedFiles.isEmpty())
            assertTrue(host.spoken.isEmpty())
            assertTrue(call("typing.state").jsonObject.getValue("history").jsonArray.isEmpty())
            call("preload.retry")
            completed()
            call("session.speakText", """{"text":"Alpha","button":true}""")
            assertEquals(1, host.playedFiles.size)
            assertEquals(4, count.value)
            call("pronunciation.add", """{"word":"Alpha","phoneme":"Alfa","alphabet":"alias"}""")
            completed()
            assertEquals(5, count.value)
            call("speech.selectVoice", """{"voice":{"name":"en-US-GuyNeural","selectedLanguage":"en-US","provider":"AZURE"}}""")
            completed()
            assertEquals(7, count.value)
            call("screens.upsertButton", """{"boardId":"page","row":0,"col":0,"label":"Delta"}""")
            completed()
            assertEquals(8, count.value)
            call("screens.upsertButton", """{"boardId":"page","row":0,"col":0,"label":"Delta","language":"da-DK"}""")
            completed()
            assertEquals(9, count.value)
            save(false, "off")
            completed()
            call("session.speakText", """{"text":"Delta","button":true,"language":"da-DK"}""")
            assertEquals(9, count.value)

            // With the cache off nothing could be reused, so preloading must not reach the provider.
            call("speechCache.setLimit", """{"limit":"off"}""")
            completed()
            save(false, "on")
            completed()
            call("screens.upsertButton", """{"boardId":"page","row":0,"col":0,"label":"Echo"}""")
            completed()
            assertEquals(9, count.value)
            call("speechCache.setLimit", """{"limit":"100mb"}""")
            completed()
            assertEquals(10, count.value)
        } finally {
            core.close()
            engine.close()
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

    @Test
    fun aGoogleVoiceThatIsNoLongerOfferedStaysSelected() {
        val dir = tempDir()
        val store = LinuxStore(dir.toString())
        runBlocking {
            store.update(store.get().copy(ttsEngine = TtsEngine.GOOGLE_CLOUD))
            store.saveVoices(
                listOf(
                    Voice(name = "google|WAVENET|F", provider = VoiceProvider.GOOGLE, googleModel = GoogleVoiceModel.WAVENET),
                    Voice(name = "google|CHIRP_3_HD|Kore", provider = VoiceProvider.GOOGLE, googleModel = GoogleVoiceModel.CHIRP_3_HD),
                ),
            )
            store.saveSelected(store.getVoices().first())
        }
        val (core, _, _) = newCore(dir)
        fun call(method: String, params: String = "{}") =
            json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok")
        fun nameOf(voice: JsonElement) = voice.jsonObject.getValue("name").jsonPrimitive.content
        try {
            assertEquals(listOf("google|CHIRP_3_HD|Kore"), call("speech.listVoices").jsonArray.map(::nameOf))
            assertEquals("google|WAVENET|F", nameOf(call("speech.selectedVoice")))
            // Goes through the path that would save a replacement.
            call("speech.setEngine", """{"engine":"GOOGLE_CLOUD"}""")
            assertEquals("google|WAVENET|F", nameOf(call("speech.selectedVoice")))
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun startupPreferenceKeepsDraftsAndSkipsTheTypingScreen() {
        val dir = tempDir()
        fun textOrNull(element: JsonElement?) = element?.jsonPrimitive?.contentOrNull
        try {
            val (core, _, _) = newCore(dir)
            var setId = ""
            try {
                val defaults = json.parseToJsonElement(core.callJson("settings.get", "{}")).jsonObject.getValue("ok").jsonObject
                assertEquals("Keyboard", defaults.getValue("startupMode").jsonPrimitive.content)
                assertNull(textOrNull(defaults["startupBoardSetId"]))

                val created = json.parseToJsonElement(
                    core.callJson("screens.create", """{"name":"Garden","rows":2,"columns":2,"rootBoardName":"Home"}"""),
                ).jsonObject.getValue("ok").jsonObject
                setId = created.getValue("boardSet").jsonObject.getValue("id").jsonPrimitive.content

                val saved = json.parseToJsonElement(
                    core.callJson(
                        "settings.update",
                        """{"startupMode":"Screens","startupBoardSetId":"$setId","welcomeFlowCompleted":true}""",
                    ),
                ).jsonObject.getValue("ok").jsonObject
                assertEquals("Screens", saved.getValue("startupMode").jsonPrimitive.content)
                assertEquals(setId, saved.getValue("startupBoardSetId").jsonPrimitive.content)

                val fontOnly = json.parseToJsonElement(
                    core.callJson("settings.update", """{"fontSizeScale":1.25}"""),
                ).jsonObject.getValue("ok").jsonObject
                assertEquals("Screens", fontOnly.getValue("startupMode").jsonPrimitive.content)
                assertEquals(setId, fontOnly.getValue("startupBoardSetId").jsonPrimitive.content)
                assertEquals("1.25", fontOnly.getValue("fontSizeScale").jsonPrimitive.content)

                val rejected = json.parseToJsonElement(
                    core.callJson("settings.update", """{"startupBoardSetId":"$TYPING_SCREEN_ID"}"""),
                ).jsonObject.getValue("ok").jsonObject
                assertEquals(setId, rejected.getValue("startupBoardSetId").jsonPrimitive.content)

                core.callJson("typing.state", "{}")
                val listed = json.parseToJsonElement(core.callJson("screens.list", "{}")).jsonObject.getValue("ok").jsonArray
                assertTrue(listed.any { it.jsonObject.getValue("boardSet").jsonObject.getValue("id").jsonPrimitive.content == setId })
                assertTrue(listed.none {
                    val boardSet = it.jsonObject.getValue("boardSet").jsonObject
                    boardSet.getValue("id").jsonPrimitive.content == TYPING_SCREEN_ID ||
                        boardSet["kind"]?.jsonPrimitive?.content == "typing"
                })

                core.callJson("screens.rename", """{"boardSetId":"$setId","name":"Garden west"}""")
                core.callJson("session.editText", """{"text":"alpha-draft"}""")
                core.callJson("session.holdOrSwap", "{}")
                core.callJson("session.editText", """{"text":"beta-draft"}""")
            } finally {
                core.close()
            }

            val (restarted, _, _) = newCore(dir)
            try {
                val boot = json.parseToJsonElement(restarted.callJson("app.bootstrap", "{}")).jsonObject.getValue("ok").jsonObject
                val settings = boot.getValue("settings").jsonObject
                assertEquals("Screens", settings.getValue("startupMode").jsonPrimitive.content)
                assertEquals(setId, settings.getValue("startupBoardSetId").jsonPrimitive.content)
                val session = boot.getValue("session").jsonObject
                assertEquals("beta-draft", session.getValue("activeText").jsonPrimitive.content)
                assertEquals("alpha-draft", session.getValue("heldText").jsonPrimitive.content)
                val renamed = boot.getValue("screens").jsonArray.single {
                    it.jsonObject.getValue("boardSet").jsonObject.getValue("id").jsonPrimitive.content == setId
                }
                assertEquals("Garden west", renamed.jsonObject.getValue("boardSet").jsonObject.getValue("name").jsonPrimitive.content)

                restarted.callJson("screens.delete", """{"boardSetId":"$setId"}""")
            } finally {
                restarted.close()
            }

            val (afterDelete, _, _) = newCore(dir)
            try {
                val boot = json.parseToJsonElement(afterDelete.callJson("app.bootstrap", "{}")).jsonObject.getValue("ok").jsonObject
                val settings = boot.getValue("settings").jsonObject
                assertEquals(setId, settings.getValue("startupBoardSetId").jsonPrimitive.content)
                assertTrue(boot.getValue("screens").jsonArray.none {
                    it.jsonObject.getValue("boardSet").jsonObject.getValue("id").jsonPrimitive.content == setId
                })
                val session = boot.getValue("session").jsonObject
                assertEquals("beta-draft", session.getValue("activeText").jsonPrimitive.content)
                assertEquals("alpha-draft", session.getValue("heldText").jsonPrimitive.content)

                val cleared = json.parseToJsonElement(
                    afterDelete.callJson("settings.update", """{"startupBoardSetId":""}"""),
                ).jsonObject.getValue("ok").jsonObject
                assertEquals("Screens", cleared.getValue("startupMode").jsonPrimitive.content)
                assertNull(textOrNull(cleared["startupBoardSetId"]))
            } finally {
                afterDelete.close()
            }
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }
}
