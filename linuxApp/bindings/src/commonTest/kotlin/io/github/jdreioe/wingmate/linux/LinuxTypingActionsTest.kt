package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.domain.SpeechSegment
import io.github.jdreioe.wingmate.domain.TtsEngine
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinuxTypingActionsTest {
    private val json = Json { ignoreUnknownKeys = true }

    private class RecordingHost : LinuxSpeechHost {
        val events = mutableListOf<String>()
        override fun speakSystem(text: String, voiceName: String, language: String, rate: Double, pitch: Double): Boolean {
            events += "say:$language:$text"
            return true
        }
        override fun playAudioFile(path: String): Boolean = true
        override fun enqueuePause(durationMs: Long) {
            events += "pause:$durationMs"
        }
        override fun pauseAudio() = Unit
        override fun resumeAudio() = Unit
        override fun stopAudio() = Unit
        override fun isAudioPlaying(): Boolean = false
        override fun isAudioPaused(): Boolean = false
    }

    private fun withCore(block: (call: (String, String) -> JsonObject, host: RecordingHost) -> Unit) {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "wingmate-typing-actions-${Random.nextLong().toString().replace('-', '0')}"
        FileSystem.SYSTEM.createDirectories(dir)
        val host = RecordingHost()
        // Cloud voices are fakes: every request fails, so speech falls back to the offline voice.
        val core = LinuxCore(
            dataDirectory = dir.toString(),
            speechHost = host,
            fileSystem = FileSystem.SYSTEM,
            httpClientFactory = { HttpClient(MockEngine { respond("", HttpStatusCode.ServiceUnavailable) }) },
        )
        try {
            core.callJson("speech.setSystemVoices", """{"voices":[{"name":"English","language":"en-US"},{"name":"Danish","language":"da-DK"}]}""")
            block({ method, params ->
                json.parseToJsonElement(core.callJson(method, params)).jsonObject.getValue("ok").jsonObject
            }, host)
        } finally {
            core.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun stripOffersEachEngineItsControlsWithoutRepeatingTheMessageBar() = withCore { call, _ ->
        val actions = call("typing.state", "{}").getValue("actions").jsonArray.map { it.jsonObject }
        fun engines(id: String) = actions.single { it.getValue("id").jsonPrimitive.content == id }
            .getValue("engines").jsonArray.map { it.jsonPrimitive.content }.toSet()

        assertEquals(TtsEngine.entries.map { it.name }.toSet(), engines("typing:ssml:pause-05"))
        assertEquals(setOf("AZURE_USER_RESOURCE", "AZURE_MANAGED"), engines("typing:ssml:emphasis-strong"))
        assertEquals(setOf("ELEVENLABS"), engines("typing:tag:whispers"))
        val ids = actions.map { it.getValue("id").jsonPrimitive.content }
        assertFalse("typing:playback:hold" in ids)
        assertFalse("typing:playback:secondary" in ids)
    }

    @Test
    fun editsApplyAtTheSelectionAndKeepLanguagesAndHeldMessage() = withCore { call, _ ->
        call("settings.update", """{"secondaryLanguage":"da-DK"}""")
        call("session.editText", """{"text":"Held one"}""")
        call("session.holdOrSwap", "{}")
        call("session.editText", """{"text":"Say hej now"}""")
        call("session.toggleSecondaryLanguage", """{"start":4,"end":7}""")

        fun edit(kind: String, start: Int, end: Int, prefix: String, suffix: String = "") = call(
            "session.typingEdit",
            """{"kind":"$kind","start":$start,"end":$end,"prefix":${json.encodeToString(prefix)},"suffix":${json.encodeToString(suffix)}}""",
        )
        val wrapped = edit("WrapSelection", 4, 7, "<emphasis level=\"strong\">", "</emphasis>")
        val strong = "Say <emphasis level=\"strong\">hej</emphasis> now"
        val session = wrapped.getValue("session").jsonObject
        assertEquals(strong, session.getValue("activeText").jsonPrimitive.content)
        assertEquals(strong.indexOf(" now"), wrapped.getValue("cursor").jsonPrimitive.int)
        val span = session.getValue("activeMessage").jsonObject.getValue("languageSpans").jsonArray.single().jsonObject
        val range = span.getValue("range").jsonObject
        assertEquals("hej", strong.substring(range.getValue("start").jsonPrimitive.int, range.getValue("endExclusive").jsonPrimitive.int))
        assertEquals("Held one", session.getValue("heldText").jsonPrimitive.content)

        // An empty selection inserts at the cursor; a selection is kept, not replaced.
        val paused = edit("InsertText", 3, 3, " [1.0s]")
        assertEquals("Say [1.0s] <emphasis", paused.getValue("session").jsonObject.getValue("activeText").jsonPrimitive.content.take(20))
        assertEquals(10, paused.getValue("cursor").jsonPrimitive.int)
        val empty = edit("WrapSelection", 0, 0, "<say-as interpret-as=\"spell-out\">", "</say-as>")
        assertEquals("<say-as interpret-as=\"spell-out\">".length, empty.getValue("cursor").jsonPrimitive.int)
    }

    @Test
    fun offlineFallbackSpeaksTimedPlainSegmentsAfterAnEngineSwitch() = withCore { call, host ->
        call("settings.update", """{"secondaryLanguage":"da-DK"}""")
        call("speech.setEngine", """{"engine":"AZURE_USER_RESOURCE"}""")
        call("session.editText", """{"text":"Say hej [0.5s] now"}""")
        call("session.toggleSecondaryLanguage", """{"start":4,"end":7}""")
        call("session.typingEdit", """{"kind":"WrapSelection","start":15,"end":18,"prefix":"<emphasis level=\"strong\">","suffix":"</emphasis>"}""")
        call("speech.setEngine", """{"engine":"ELEVENLABS"}""")
        call("session.typingEdit", """{"kind":"InsertText","start":0,"end":0,"prefix":"[whispers] "}""")

        val spoken = call("session.speak", "{}")

        assertEquals("SpeechFallback", spoken.getValue("notice").jsonPrimitive.content)
        assertEquals(4, host.events.size, host.events.toString())
        assertTrue(host.events[0].startsWith("say:") && host.events[0].endsWith(":Say"))
        assertEquals("say:da-DK:hej", host.events[1])
        assertEquals("pause:500", host.events[2])
        assertTrue(host.events[3].endsWith(":now"))
    }

    @Test
    fun segmentsKeepOnlyMarkupTheEngineUnderstands() {
        val draft = listOf(SpeechSegment("[sighs] Hello [0.5s] <emphasis level=\"strong\">world</emphasis>"))

        assertEquals(
            listOf(SpeechSegment("Hello", pauseDurationMs = 500), SpeechSegment("world")),
            speechSegmentsFor(TtsEngine.SYSTEM, draft),
        )
        assertEquals(
            listOf(SpeechSegment("[sighs] Hello", pauseDurationMs = 500), SpeechSegment("world")),
            speechSegmentsFor(TtsEngine.ELEVENLABS, draft),
        )
        assertEquals(
            listOf(SpeechSegment("Hello <break time=\"0.5s\"/> <emphasis level=\"strong\">world</emphasis>")),
            speechSegmentsFor(TtsEngine.AZURE_USER_RESOURCE, draft),
        )
    }
}
