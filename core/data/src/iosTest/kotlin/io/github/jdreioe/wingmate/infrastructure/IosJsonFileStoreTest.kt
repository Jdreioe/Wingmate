package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.PersistenceError
import io.github.jdreioe.wingmate.domain.PersistenceException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okio.FileSystem
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDefaults
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class IosJsonFileStoreTest {
    private val name = "wingmate.boards.${NSUUID.UUID().UUIDString}"
    private val defaults = assertNotNull(NSUserDefaults(suiteName = name))
    private val folder = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / name
    private val file = folder / "nested" / "items.json"
    private val serializer = ListSerializer(String.serializer())

    @AfterTest
    fun cleanUp() {
        defaults.removePersistentDomainForName(name)
        FileSystem.SYSTEM.deleteRecursively(folder)
    }

    @Test
    fun moreThanThePreferencesLimitIsStillThereAtTheNextLaunch() = runBlocking {
        val large = "æ".repeat(5_000_000)
        store().update(::emptyList) { it + large }

        assertEquals(listOf(large), store().read(::emptyList))
        assertNull(defaults.objectForKey("items"))
    }

    @Test
    fun itemsFromAnOlderVersionMoveToTheFileOnce() = runBlocking {
        defaults.setObject("[\"old\"]", forKey = "items")

        assertEquals(listOf("old"), store().read(::emptyList))
        assertNull(defaults.objectForKey("items"))
        store().update(::emptyList) { it + "new" }
        assertEquals(listOf("old", "new"), store().read(::emptyList))
    }

    @Test
    fun aMalformedFileIsKept() = runBlocking {
        store().update(::emptyList) { listOf("a") }
        FileSystem.SYSTEM.write(file) { writeUtf8("[\"trunc") }

        val failure = assertFailsWith<PersistenceException> { store().update(::emptyList) { it + "b" } }

        assertEquals(PersistenceError.CorruptOrUnsupported, failure.error)
        assertEquals("[\"trunc", FileSystem.SYSTEM.read(file) { readUtf8() })
    }

    private fun store(): IosJsonFileStore<List<String>> {
        val encode = { items: List<String> -> Json.encodeToString(serializer, items) }
        val decode = { raw: String -> Json.decodeFromString(serializer, raw) }
        return IosJsonFileStore(file, encode, decode, IosPreferencesJsonStore("items", encode, decode, defaults))
    }
}
