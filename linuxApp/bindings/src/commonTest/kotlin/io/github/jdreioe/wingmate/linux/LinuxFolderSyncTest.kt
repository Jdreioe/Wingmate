package io.github.jdreioe.wingmate.linux

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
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
        fun callJson(method: String, params: String = "{}"): String {
            if (current != this) {
                core?.close()
                core = LinuxCore(dir.toString())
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
}
