package io.github.jdreioe.wingmate.linux

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.openZip
import okio.use
import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.test.*

class OfflinePictogramsTest {
    @Test
    fun interruptedBatchRetriesOnlyMissingImagesAndBacksUpReferencedMediaOffline() = runBlocking {
        val fs = FileSystem.SYSTEM
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "pictograms-${Random.nextLong()}"
        val png = Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")
        val requests = MutableStateFlow(emptyList<String>())
        val blocked = CompletableDeferred<Unit>()
        val retry = MutableStateFlow(false)
        val client = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            requests.update { it + path }
            when {
                path == "/api/pictograms/all/da" -> respond("""[{"_id":1},{"_id":1},{"_id":2},{"_id":3},{"_id":4},{"_id":5}]""")
                path.endsWith("/2") && !retry.value -> respond(png.copyOf(40))
                path.endsWith("/5") && !retry.value -> {
                    blocked.complete(Unit)
                    awaitCancellation()
                }
                else -> respond(png)
            }
        })
        var core = LinuxCore(dir.toString(), httpClientFactory = { client })
        fun call(method: String, args: String = "{}"): JsonElement {
            val reply = Json.parseToJsonElement(core.callJson(method, args)).jsonObject
            return reply["ok"] ?: fail("$method failed: ${reply["error"] ?: reply}")
        }
        suspend fun finished(): JsonObject = withTimeout(10_000) {
            var state = call("symbols.progress").jsonObject
            while (state.getValue("running").jsonPrimitive.boolean) {
                delay(10)
                state = call("symbols.progress").jsonObject
            }
            state
        }
        try {
            val screen = call("screens.create", """{"name":"Sample","rows":1,"columns":1}""").jsonObject.getValue("boardSet").jsonObject
            val board = screen.getValue("rootBoardId").jsonPrimitive.content
            val set = screen.getValue("id").jsonPrimitive.content
            val staticUrl = "https://static.arasaac.org/pictograms/1/1_300.png"
            call("screens.upsertButton", """{"boardId":"$board","label":"Tile","imageUrl":"$staticUrl"}""")
            call("phrases.add", """{"text":"Sample","imageUrl":"${arasaacUrl(2)}"}""")
            val language = """{"locale":"da-DK"}"""
            call("symbols.download", language)
            withTimeout(10_000) { blocked.await() }
            call("session.editText", """{"text":"Synthetic"}""")
            call("symbols.cancel")
            val partial = finished()
            assertTrue(partial.getValue("cancelled").jsonPrimitive.boolean)
            assertEquals(4, partial.getValue("completed").jsonPrimitive.int)
            assertEquals(5, partial.getValue("total").jsonPrimitive.int)
            assertEquals(1, partial.getValue("failed").jsonPrimitive.int)
            assertEquals(3, fs.list(dir / "media").size)

            retry.value = true
            call("symbols.download", language)
            val done = finished()
            assertEquals(5, done.getValue("completed").jsonPrimitive.int)
            assertEquals(0, done.getValue("failed").jsonPrimitive.int)
            assertEquals(1, requests.value.count { it.endsWith("/1") })
            assertEquals(2, requests.value.count { it.endsWith("/2") })
            core.close()

            val offline = HttpClient(MockEngine { requests.update { it + "offline" }; error("Offline") })
            core = LinuxCore(dir.toString(), httpClientFactory = { offline })
            fun verifyImages() {
                fun image(items: JsonElement): String {
                    val url = items.jsonArray.single().jsonObject.getValue("imageUrl").jsonPrimitive.content
                    assertTrue(url.startsWith("file://"))
                    assertContentEquals(png, fs.read(url.localFilePath()) { readByteArray() })
                    return url
                }
                val tile = image(call("screens.snapshot", """{"boardId":"$board"}""").jsonObject.getValue("cells"))
                image(call("typing.state").jsonObject.getValue("phrases"))
                val page = call("screens.printPages", """{"boardSetId":"$set"}""").jsonArray.single().jsonObject
                assertEquals(tile, image(page.getValue("cells")))
            }
            verifyImages()
            assertTrue(call("symbols.cacheImage", """{"url":"$staticUrl"}""").jsonObject.getValue("localUrl").jsonPrimitive.content.startsWith("file://"))
            val archive = dir / "test.wingmate-backup"
            val args = """{"path":${JsonPrimitive(archive.toString())}}"""
            call("backup.exportToFile", args)
            fs.openZip(archive).use { assertEquals(2, it.list("/media".toPath()).size) }
            fs.list(dir / "media").forEach { fs.delete(it) }
            call("backup.restoreFromFile", args)
            verifyImages()
            assertFalse("offline" in requests.value)
        } finally {
            core.close()
            fs.deleteRecursively(dir)
        }
    }
}
