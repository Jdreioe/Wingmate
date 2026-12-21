package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.domain.obf.RemoteFileContent
import io.github.jdreioe.wingmate.domain.obf.RemoteFileMetadata
import io.github.jdreioe.wingmate.domain.obf.RemoteScreenLink
import io.github.jdreioe.wingmate.domain.obf.RemoteScreenStorage
import io.github.jdreioe.wingmate.domain.obf.RemoteStorageKind
import io.github.jdreioe.wingmate.domain.obf.RemoteWriteResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.openZip
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class LinuxFolderSyncTest {
    private val fs = FileSystem.SYSTEM
    private val root = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "wingmate-folder-${Uuid.random()}"
    private val parent = root / "exchange"
    private val folder = parent / "Wingmate"
    private val file = folder / "Shapes.obz"

    // Shared Koin modules own singleton instances. Model the two desktop processes by
    // closing each profile before opening the other, exercising persisted baselines too.
    private var current: Profile? = null
    private var core: LinuxCore? = null

    private inner class Profile(val dir: Path) {
        var provider: RemoteScreenStorage? = null
        fun callJson(method: String, params: String = "{}"): String {
            if (current != this) {
                core?.close()
                core = LinuxCore(dir.toString(), remoteStorage = provider)
                current = this
            }
            return checkNotNull(core).callJson(method, params)
        }
    }

    private fun Profile.call(method: String, params: String = "{}") =
        checkNotNull(Json.parseToJsonElement(callJson(method, params)).jsonObject["ok"]) { method }

    private fun Profile.sync(method: String = "refresh", active: String = "") =
        call("sync.$method", """{"path":${JsonPrimitive(parent.toString())},"activeId":"$active"}""").jsonObject.getValue("status").jsonPrimitive.content

    private fun Profile.screen() = call("screens.list").jsonArray.single().jsonObject.getValue("boardSet").jsonObject
    private fun Profile.id() = screen().getValue("id").jsonPrimitive.content
    private fun Profile.rename(name: String) {
        call("screens.rename", """{"boardSetId":"${id()}","name":"$name"}""")
    }

    private fun profiles(test: (Profile, Profile) -> Unit) {
        fs.createDirectories(parent)
        val a = Profile(root / "a")
        val b = Profile(root / "b")
        try {
            a.call("screens.create", """{"name":"Shapes"}""")
            a.call("session.editText", """{"text":"private-draft"}""")
            assertEquals("Synced", a.sync("connect"))
            assertEquals("Synced", b.sync("connect"))
            core?.close()
            current = null
            core = null
            // Simulate an existing profile with the non-default local speech preference.
            runBlocking {
                val store = LinuxStore(b.dir.toString())
                val screen = store.listBoardSets().single()
                store.saveBoardSet(screen.copy(cacheWholeSentences = false))
                store.close()
            }
            test(a, b)
        } finally {
            core?.close()
            fs.deleteRecursively(root)
        }
    }

    @Test
    fun portableRoundTripDefersOpenScreenPreservesPreferencesAndDoesNotEcho() = profiles { a, b ->
        val id = b.id()
        b.call("screens.toggleLock", """{"boardSetId":"$id"}""")
        val zip = fs.openZip(file)
        for (entry in zip.listRecursively("/".toPath()).filter { zip.metadata(it).isRegularFile }) {
            assertFalse(zip.read(entry) { readUtf8() }.contains("private-draft"))
        }
        a.rename("New shapes")
        a.call("screens.addPage", """{"boardSetId":"${a.id()}","name":"Squares"}""")
        assertEquals("Synced", a.sync())
        assertEquals(listOf(file), fs.list(folder))
        b.call("session.editText", """{"text":"active-draft"}""")
        assertEquals("Deferred", b.sync(active = id))
        assertEquals("Shapes", b.screen()["name"]?.jsonPrimitive?.content)
        assertEquals("Synced", b.sync())
        assertEquals(id, b.id())
        assertEquals("true", b.screen()["isLocked"]?.jsonPrimitive?.content)
        assertEquals("false", b.screen()["cacheWholeSentences"]?.jsonPrimitive?.content)
        assertEquals("New shapes", b.screen()["name"]?.jsonPrimitive?.content)
        assertEquals(2, b.screen()["boardIds"]?.jsonArray?.size)
        assertEquals("active-draft", b.call("session.state").jsonObject["activeText"]?.jsonPrimitive?.content)
        val saved = fs.metadata(file).lastModifiedAtMillis
        repeat(2) {
            assertFalse("screens" in a.call("sync.refresh").jsonObject)
            assertFalse("screens" in b.call("sync.refresh").jsonObject)
        }
        assertEquals(saved, fs.metadata(file).lastModifiedAtMillis)
    }

    @Test
    fun offlinePartialAndDisconnectedEditsNeverOverwriteEitherCopy() = profiles { a, b ->
        val id = b.id()
        val offline = root / "offline"
        fs.atomicMove(parent, offline)
        b.rename("Local")
        assertEquals("Failed", b.sync())
        assertFalse(fs.exists(parent))
        fs.atomicMove(offline, parent)
        val complete = fs.read(file) { readByteArray() }
        for (length in listOf(0, complete.size / 2)) {
            fs.write(file) { write(complete, 0, length) }
            assertEquals("Failed", b.sync())
            assertEquals(length.toLong(), fs.metadata(file).size)
        }
        fs.write(file) { write(complete) }
        assertEquals("Synced", b.sync())
        assertEquals("Synced", a.sync())
        assertEquals("Local", a.screen()["name"]?.jsonPrimitive?.content)
        assertEquals("Disconnected", b.sync("disconnect"))
        b.rename("Offline change")
        a.rename("Other change")
        assertEquals("Synced", a.sync())
        val other = fs.read(file) { readByteString() }
        assertEquals("Disconnected", b.sync())
        assertEquals("Conflict", b.sync("connect"))
        assertEquals("Conflict", b.sync())
        assertEquals(id, b.id())
        assertEquals("Offline change", b.screen()["name"]?.jsonPrimitive?.content)
        assertEquals(other, fs.read(file) { readByteString() })
        assertEquals(listOf(file), fs.list(folder))
    }

    @Test
    fun restoreDoesNotReconnectAndLinkedFilesCannotRedirectWrites() = profiles { a, b ->
        val backup = root / "backup.wingmate-backup"
        b.call("backup.exportToFile", """{"path":${JsonPrimitive(backup.toString())}}""")
        b.call("backup.restoreFromFile", """{"path":${JsonPrimitive(backup.toString())}}""")
        assertEquals("Disconnected", b.sync())
        val outside = root / "outside.obz"
        fs.atomicMove(file, outside)
        val saved = fs.read(outside) { readByteString() }
        a.rename("Changed")
        assertEquals("Failed", a.sync())
        assertFalse(fs.exists(file))
        fs.createSymlink(file, outside)
        assertEquals("Failed", a.sync())
        assertEquals(saved, fs.read(outside) { readByteString() })
        assertTrue(fs.metadata(file).symlinkTarget != null)
    }

    @Test
    fun editingLockProtectsConnectionButAutomaticSyncContinuesAndLocalDeleteStaysDeleted() = profiles { a, b ->
        b.call("editingAccess.setCode", """{"code":"1234"}""")
        b.call("editingAccess.lock")
        assertTrue("error" in Json.parseToJsonElement(b.callJson("sync.disconnect")).jsonObject)
        a.rename("Updated")
        a.sync()
        assertEquals("Synced", b.sync())
        assertEquals("Updated", b.screen()["name"]?.jsonPrimitive?.content)
        b.call("editingAccess.unlock", """{"code":"1234"}""")
        b.call("screens.delete", """{"boardSetId":"${b.id()}"}""")
        assertEquals("Synced", b.sync())
        assertTrue(b.call("screens.list").jsonArray.isEmpty())
        assertTrue(fs.exists(file))
    }

    private fun Profile.review() = call("sync.refresh").jsonObject.getValue("conflicts").jsonArray.single().jsonObject

    private fun JsonObject.choose(choice: String) = JsonObject(this + ("choice" to JsonPrimitive(choice))).toString()

    private fun Profile.resolve(review: JsonObject, choice: String) =
        call("sync.resolve", review.choose(choice)).jsonObject.getValue("status").jsonPrimitive.content

    @Test
    fun cancelledReviewSurvivesRestartAndReplacementRequiresEditingAndPreservesLock() = profiles { a, b ->
        b.rename("Local")
        b.call("screens.toggleLock", """{"boardSetId":"${b.id()}"}""")
        a.rename("Shared")
        a.sync()
        val remote = fs.read(file) { readByteString() }
        val review = b.review()
        // Dismiss without submitting, then reopen the profile.
        a.screen()
        assertEquals(review, b.review())
        assertEquals("Local", b.screen()["name"]?.jsonPrimitive?.content)
        b.call("editingAccess.setCode", """{"code":"1234"}""")
        b.call("editingAccess.lock")
        assertTrue("error" in Json.parseToJsonElement(b.callJson("sync.resolve", review.choose("use_remote"))).jsonObject)
        assertEquals(review, b.review())
        b.call("editingAccess.unlock", """{"code":"1234"}""")
        assertEquals("Resolved", b.resolve(review, "use_remote"))
        assertEquals("Shared", b.screen()["name"]?.jsonPrimitive?.content)
        assertEquals("true", b.screen()["isLocked"]?.jsonPrimitive?.content)
        assertEquals(remote, fs.read(file) { readByteString() })
    }

    @Test
    fun staleOverwriteNeedsNewDecisionAndRetryPublishesLocalScreen() = profiles { a, b ->
        b.rename("Local")
        a.rename("Shared")
        a.sync()
        val review = b.review()
        a.rename("Latest")
        a.sync()
        val latest = fs.read(file) { readByteString() }
        assertEquals("Changed", b.resolve(review, "keep_local"))
        assertEquals(latest, fs.read(file) { readByteString() })
        assertEquals("Resolved", b.resolve(b.review(), "keep_local"))
        assertEquals("Synced", a.sync())
        assertEquals("Local", a.screen()["name"]?.jsonPrimitive?.content)
    }

    private class FakeDrive(var bytes: ByteArray) : RemoteScreenStorage {
        var revision = "r1"
        var afterDownload: () -> Unit = {}
        var interruptWrite = false
        override suspend fun head(link: RemoteScreenLink, secret: String?) = RemoteFileMetadata(revision)
        override suspend fun download(link: RemoteScreenLink, secret: String?) =
            RemoteFileContent(bytes, revision, revision).also { afterDownload() }

        override suspend fun upload(
            link: RemoteScreenLink, secret: String?, bytes: ByteArray, expectedRevision: String?, commitMessage: String,
        ): RemoteWriteResult {
            check(!link.readOnly && revision == expectedRevision && !interruptWrite)
            this.bytes = bytes
            revision += "-saved"
            return RemoteWriteResult(revision, revision)
        }
    }

    // Start from the existing portable baseline, then simulate an already linked cloud file.
    private fun Profile.useDrive(kind: RemoteStorageKind, readOnly: Boolean): FakeDrive {
        check(current != this)
        runBlocking {
            val store = LinuxStore(dir.toString())
            val screen = store.listBoardSets().single()
            store.setFolder(null)
            store.saveBoardSet(screen.copy(remoteLink = checkNotNull(screen.remoteLink).copy(
                kind = kind, location = "synthetic-id", readOnly = readOnly,
            )))
            store.close()
        }
        return FakeDrive(fs.read(file) { readByteArray() }).also { provider = it }
    }

    @Test
    fun readOnlyDriveRaceDiscardsStagedCopyAndRetryPreservesBothVersions() = profiles { a, b ->
        b.rename("Local")
        a.rename("Shared")
        a.call("screens.addPage", """{"boardSetId":"${a.id()}","name":"Squares"}""")
        a.sync()
        val drive = b.useDrive(RemoteStorageKind.GOOGLE_DRIVE, readOnly = true)
        val review = b.review()
        assertEquals("false", review["writable"]?.jsonPrimitive?.content)
        assertEquals("Failed", b.resolve(review, "keep_local"))
        drive.afterDownload = { drive.revision = "r2" }
        assertEquals("Changed", b.resolve(review, "save_remote_as_copy"))
        assertEquals("Local", b.screen()["name"]?.jsonPrimitive?.content)
        val retry = b.review()
        val state = b.dir / "state.json"
        val saved = b.dir / "saved.json"
        fs.atomicMove(state, saved)
        fs.createDirectory(state)
        try {
            assertEquals("Failed", b.resolve(retry, "save_remote_as_copy"))
            assertEquals("Local", b.screen()["name"]?.jsonPrimitive?.content)
        } finally {
            fs.delete(state)
            fs.atomicMove(saved, state)
        }
        a.screen()
        assertEquals(retry, b.review())
        assertEquals("Resolved", b.resolve(retry, "save_remote_as_copy"))
        a.screen()
        assertEquals("Failed", b.resolve(retry, "save_remote_as_copy"))
        val sets = b.call("screens.list").jsonArray.map { it.jsonObject.getValue("boardSet").jsonObject }
        assertEquals(mapOf("Local" to 1, "Shared (remote copy)" to 2),
            sets.associate { it.getValue("name").jsonPrimitive.content to it.getValue("boardIds").jsonArray.size })
        assertEquals(2, sets.size)
        assertTrue(fs.read(file) { readByteArray() }.contentEquals(drive.bytes))
        // A subsequent change must conflict with the still-unsent original instead of replacing it.
        drive.revision = "r3"
        assertEquals("Local", b.review()["name"]?.jsonPrimitive?.content)
    }

    @Test
    fun interruptedOneDriveOverwriteCanBeRetried() = profiles { a, b ->
        b.rename("Local")
        a.rename("Shared")
        a.sync()
        val drive = b.useDrive(RemoteStorageKind.ONEDRIVE, readOnly = false)
        val review = b.review()
        drive.interruptWrite = true
        assertEquals("Failed", b.resolve(review, "keep_local"))
        assertEquals(review, b.review())
        assertTrue(fs.read(file) { readByteArray() }.contentEquals(drive.bytes))
        drive.interruptWrite = false
        assertEquals("Resolved", b.resolve(review, "keep_local"))
        fs.write(file) { write(drive.bytes) }
        a.sync()
        assertEquals("Local", a.screen()["name"]?.jsonPrimitive?.content)
    }
}
