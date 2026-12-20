import io.github.jdreioe.wingmate.domain.obf.ZipBuilder
import io.github.jdreioe.wingmate.platform.ArchiveReadException
import io.github.jdreioe.wingmate.platform.ZipDirectoryEntry
import io.github.jdreioe.wingmate.platform.readZipDirectory
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ZipDirectoryTest {
    @Test
    fun findsDeflatedEntriesWhoseSizesFollowTheirData() {
        val document = "<w:document>" + "Hej. ".repeat(200) + "</w:document>"
        val zip = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                zip.setComment("Google Docs")
                zip.putNextEntry(ZipEntry("word/"))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("word/document.xml"))
                zip.write(document.toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()

        val entries = readZipDirectory(zip)

        assertEquals(listOf("word/", "word/document.xml"), entries.map { it.entry.name })
        assertTrue(entries.first().entry.isDirectory)
        val documentEntry = entries.last()
        assertEquals(document.length.toLong(), documentEntry.entry.uncompressedSize)
        assertEquals(document, documentEntry.inflate(zip))
    }

    @Test
    fun readsStoredEntriesAndRefusesBytesThatAreNotAZip() {
        val zip = ZipBuilder.build(listOf("board.obf" to "{}".encodeToByteArray())).getOrThrow()
        val stored = readZipDirectory(zip).single()
        assertEquals(0, stored.compression)
        assertEquals("{}", zip.copyOfRange(stored.dataOffset, stored.dataOffset + 2).decodeToString())

        assertFailsWith<ArchiveReadException> { readZipDirectory("<html>Sign in</html>".encodeToByteArray()) }
        assertFailsWith<ArchiveReadException> { readZipDirectory(zip.copyOf(zip.size - 30)) }
    }

    private fun ZipDirectoryEntry.inflate(zip: ByteArray): String {
        val inflater = Inflater(true)
        inflater.setInput(zip, dataOffset, entry.compressedSize.toInt())
        val output = ByteArray(entry.uncompressedSize.toInt())
        inflater.inflate(output)
        inflater.end()
        return output.decodeToString()
    }
}
