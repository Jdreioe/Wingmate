package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.domain.obf.RemoteScreenCredentialStorage
import io.github.jdreioe.wingmate.infrastructure.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.openZip
import okio.use
import okio.ByteString.Companion.toByteString
import kotlin.test.*
import kotlin.uuid.Uuid

class LinuxCloudSyncTest {
    @Test fun google() = exercise(CloudDriveOAuth.google("public", "http://127.0.0.1/"))
    @Test fun microsoft() = exercise(CloudDriveOAuth.microsoft("public", "http://127.0.0.1/"))

    private fun exercise(config: OAuthClientConfig) {
        val fs = FileSystem.SYSTEM
        val root = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "drive-${Uuid.random()}"
        val secrets = mutableMapOf<String, String>()
        val vault = object : RemoteScreenCredentialStorage {
            override val isSupported = true
            override suspend fun read(credentialId: String) = secrets[credentialId]
            override suspend fun write(credentialId: String, secret: String) { secrets[credentialId] = secret }
            override suspend fun delete(credentialId: String) { secrets.remove(credentialId) }
        }
        var denied = true
        var cancel: (() -> Unit)? = null
        var duringSignIn: (() -> Unit)? = null
        var duringRequest: (() -> Unit)? = null
        val browser = object : OAuthBrowser {
            override suspend fun authorize(redirectUriTemplate: String, authorizeUrlFor: (String) -> String): OAuthRedirect {
                cancel?.let {
                    it()
                    kotlinx.coroutines.awaitCancellation()
                }
                duringSignIn?.invoke()
                val state = Url(authorizeUrlFor(redirectUriTemplate)).parameters["state"]
                val outcome = if (denied) "error=access_denied" else "code=temporary"
                return OAuthRedirect(redirectUriTemplate, "$redirectUriTemplate?state=$state&$outcome")
            }
        }
        var expired = false
        var missing = false
        var writable = true
        var revision = 0
        var content = byteArrayOf()
        var requests = 0
        fun metadata() = if (config.kind.wireValue == "google_drive") {
            val md5 = content.toByteString().md5().hex()
            """{"id":"file_1234567890","name":"Shapes.obz","size":"${content.size}","headRevisionId":"r$revision","md5Checksum":"$md5"}"""
        } else {
            """{"id":"item","name":"Shapes.obz","size":${content.size},"eTag":"r$revision","file":{},"parentReference":{"driveId":"drive"}}"""
        }
        val http = HttpClient(MockEngine { request ->
            requests++
            if (secrets.isNotEmpty()) duringRequest?.invoke() // Saved credentials mean the sync itself has begun.
            val path = request.url.encodedPath
            when {
                expired -> respond("{}", HttpStatusCode.Unauthorized)
                path.endsWith("/token") -> respond("""{"access_token":"fake-access","refresh_token":"fake-refresh","expires_in":3600}""")
                path.endsWith("/files") && request.method == HttpMethod.Post -> respond(metadata())
                path.endsWith("/files") && request.url.parameters["q"].orEmpty().contains("mimeType") ->
                    respond("""{"files":[{"id":"folder_1234567890","name":"Wingmate"}]}""")
                path.endsWith("/files") -> respond("""{"files":[]}""")
                path.endsWith("/me/drive") -> respond("""{"id":"drive"}""")
                path.endsWith(":/content") -> respond(metadata())
                path.contains("/me/drive/root") -> respond("""{"value":[]}""")
                missing -> respond("{}", HttpStatusCode.NotFound)
                request.method == HttpMethod.Put || request.method == HttpMethod.Patch -> {
                    if (!writable) return@MockEngine respond("{}", HttpStatusCode.Forbidden)
                    content = (request.body as OutgoingContent.ByteArrayContent).bytes()
                    revision++
                    respond(metadata())
                }
                request.url.parameters["alt"] == "media" || path.endsWith("/content") -> respond(content)
                else -> respond(metadata())
            }
        })
        val core = LinuxCore(root.toString(), credentials = vault, cloudConfigs = listOf(config), browser = browser) { http }
        fun call(method: String, params: String = "{}"): JsonElement {
            val reply = core.callJson(method, params)
            assertFalse("fake-" in reply)
            return Json.parseToJsonElement(reply).jsonObject.getValue("ok")
        }
        fun sync(action: String = "refresh", id: String = "") = call(
            "sync.$action", """{"provider":"${config.kind.wireValue}","id":"$id"}""",
        ).jsonObject
        fun JsonObject.status() = getValue("status").jsonPrimitive.content
        fun JsonObject.drive() = getValue("drives").jsonArray.single().jsonObject
        fun screen() = call("screens.list").jsonArray.single().jsonObject.getValue("boardSet").jsonObject
        // Runs on another thread, as the desktop worker does, so a call that waits for the sync fails here.
        fun callsWithoutWaiting(vararg calls: Pair<String, String>) {
            val worker = CoroutineScope(Dispatchers.Default)
            for ((method, params) in calls) {
                val reply = worker.async { call(method, params) }
                assertNotNull(runBlocking { withTimeoutOrNull(5_000) { reply.await() } }, "$method waited for the sync")
            }
        }
        try {
            call("screens.create", """{"name":"Shapes"}""")
            val localId = screen().getValue("id")
            val page = screen().getValue("rootBoardId")
            val communication = arrayOf(
                "screens.returnAfterSelection" to """{"boardId":$page,"boardStack":[]}""",
                "screens.canStayOnCurrentPage" to """{"boardId":$page,"boardStack":[]}""",
                "screens.snapshot" to """{"boardId":$page}""",
                "screens.list" to "{}",
            )
            cancel = { call("cloud.cancel") }
            assertEquals("Cancelled", sync("authorize").status())
            cancel = null
            assertEquals("Cancelled", sync("authorize").status())
            assertTrue(secrets.isEmpty())
            denied = false
            // Buttons keep working while the browser is open and while Screens upload.
            var checks = 0
            duringSignIn = {
                callsWithoutWaiting(*communication, "screens.rename" to """{"boardSetId":$localId,"name":"Shapes"}""")
                checks++
            }
            duringRequest = {
                duringRequest = null
                callsWithoutWaiting(*communication)
                checks++
            }
            val connected = sync("authorize")
            duringSignIn = null
            assertEquals(2, checks)
            assertEquals("Synced", connected.status())
            assertEquals("Shapes", connected.drive().getValue("screens").jsonPrimitive.content)
            assertEquals(1, revision)
            val original = content
            val id = connected.drive().getValue("id").jsonPrimitive.content
            val key = secrets.keys.single()
            assertFalse(key in connected.toString())
            assertFalse(fs.read(root / "state.json") { readUtf8() }.contains("fake-"))
            fs.write(root / "package.obz") { write(content) }
            call("backup.exportToFile", """{"path":${JsonPrimitive((root / "test.wingmate-backup").toString())}}""")
            for (file in listOf("package.obz", "test.wingmate-backup")) {
                fs.openZip(root / file).use { zip ->
                    zip.listRecursively("/".toPath()).filter { zip.metadata(it).isRegularFile }.forEach { path ->
                        val data = zip.read(path) { readUtf8() }
                        assertFalse(key in data || "fake-access" in data || "fake-refresh" in data)
                    }
                }
            }
            denied = true
            assertEquals("Cancelled", sync("authorize").status())
            assertEquals(key, secrets.keys.single())
            denied = false
            missing = true
            assertEquals("Failed", sync().status())
            assertEquals(localId, screen().getValue("id"))
            missing = false
            expired = true
            call("screens.rename", """{"boardSetId":$localId,"name":"Edited"}""")
            assertEquals("SignInRequired", sync().status())
            assertEquals(1, revision)
            expired = false
            writable = false
            assertEquals("ReadOnly", sync("authorize").status())
            assertEquals(key, secrets.keys.single())
            writable = true
            assertEquals("Synced", sync().status())
            assertEquals(2, revision)
            call("screens.rename", """{"boardSetId":$localId,"name":"Unsent"}""")
            content = original
            revision++
            assertEquals("Conflict", sync().status())
            assertEquals(3, revision)
            assertEquals("Disconnected", sync("remove", id).status())
            assertTrue(secrets.isEmpty())
            val before = requests
            sync()
            assertEquals(before, requests)
            assertEquals("Unsent", screen().getValue("name").jsonPrimitive.content)
        } finally {
            core.close()
            fs.deleteRecursively(root)
        }
    }
}
