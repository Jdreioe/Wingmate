import io.github.jdreioe.wingmate.application.BoardSetUseCase
import io.github.jdreioe.wingmate.application.NoopFeatureUsageReporter
import io.github.jdreioe.wingmate.application.ObzExportResult
import io.github.jdreioe.wingmate.application.StarterScreenInstallResult
import io.github.jdreioe.wingmate.application.StarterScreenInstaller
import io.github.jdreioe.wingmate.application.StarterScreenLanguage
import io.github.jdreioe.wingmate.application.StarterScreenSize
import io.github.jdreioe.wingmate.domain.obf.ObfMediaUrlLoader
import io.github.jdreioe.wingmate.infrastructure.BoardImportResult
import io.github.jdreioe.wingmate.infrastructure.BoardImportService
import io.github.jdreioe.wingmate.infrastructure.InMemoryBoardRepository
import io.github.jdreioe.wingmate.infrastructure.InMemoryBoardSetRepository
import io.github.jdreioe.wingmate.infrastructure.InMemoryFileStorage
import io.github.jdreioe.wingmate.infrastructure.ObfParser
import io.github.jdreioe.wingmate.platform.ArchiveEntry
import io.github.jdreioe.wingmate.platform.ArchiveReader
import io.github.jdreioe.wingmate.platform.FilePicker
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StarterScreenInstallerTest {
    private val boards = InMemoryBoardRepository()
    private val boardSets = InMemoryBoardSetRepository()
    private val storage = InMemoryFileStorage()

    /** Production shares one loader between the installer and the import, as Koin does. */
    private fun installer(loader: ObfMediaUrlLoader) = StarterScreenInstaller(
        loader,
        BoardImportService(ObfParser(), boards, boardSets, BytesPicker, storage, urlLoader = loader),
        BytesPicker,
        ObfParser(),
    )

    @Test
    fun installsTheChosenScreenAndCountsSymbolsThatStayOnline() = runBlocking {
        val starter = repositoryFile("starter-screens/obz/core-4x4-da.obz").readBytes()
        val requested = mutableListOf<String>()
        val loader = ObfMediaUrlLoader { url ->
            requested += url
            when {
                url.endsWith(".obz") -> starter
                url.contains("/5441/") -> null // "vil": unreachable, stays a remote reference
                else -> byteArrayOf(1)
            }
        }

        val result = installer(loader)
            .install(StarterScreenSize.Grid4x4, StarterScreenLanguage.forLocale("da-DK"))

        val installed = assertIs<StarterScreenInstallResult.Installed>(result)
        assertEquals("${StarterScreenInstaller.BASE_URL}core-4x4-da.obz", requested.first())
        assertEquals("Kerneord 4×4", installed.boardSet.name)
        assertEquals(1, installed.missingSymbols)
        val repeated = requested.groupingBy { it }.eachCount().filter { (url, count) -> count > 1 && "/5441/" !in url }
        assertTrue(repeated.isEmpty(), "symbols shared by several Pages download once: $repeated")
    }

    @Test
    fun previewReadsTheHomePageWithoutSavingAndInstallReusesTheDownload() = runBlocking {
        val starter = repositoryFile("starter-screens/obz/core-6x6-en.obz").readBytes()
        var screenDownloads = 0
        val installer = installer(ObfMediaUrlLoader { url -> if (url.endsWith(".obz")) starter.also { screenDownloads++ } else byteArrayOf(1) })

        val preview = assertNotNull(installer.preview(StarterScreenSize.Grid6x6, StarterScreenLanguage.English))

        assertEquals(6, preview.home.grid?.columns)
        assertTrue(preview.home.buttons.any { it.label == "want" })
        assertTrue(preview.pageCount > 100 && preview.wordCount > 2_000, "$preview")
        assertTrue(boardSets.listBoardSets().isEmpty(), "a preview installs nothing")
        installer.install(StarterScreenSize.Grid6x6, StarterScreenLanguage.English)
        assertEquals(1, screenDownloads)
    }

    @Test
    fun installedStarterCanBeSharedAndReopenedOfflineWithItsSymbolCredits() = runBlocking {
        val starter = repositoryFile("starter-screens/obz/core-4x4-da.obz").readBytes()
        val installed = installer(ObfMediaUrlLoader { url ->
            if (url.endsWith(".obz")) starter else byteArrayOf(1)
        }).install(StarterScreenSize.Grid4x4, StarterScreenLanguage.Danish)
        val screen = assertIs<StarterScreenInstallResult.Installed>(installed).boardSet
        val screens = BoardSetUseCase(boardSets, boards, NoopFeatureUsageReporter(), fileStorage = storage)
        val archive = assertIs<ObzExportResult.Success>(screens.exportBoardSetAsObzResult(screen.id))

        val restored = InMemoryBoardRepository()
        val files = InMemoryFileStorage()
        val importer = BoardImportService(ObfParser(), restored, InMemoryBoardSetRepository(), BytesPicker, files)
        val copy = assertIs<BoardImportResult.Success>(
            importer.importBoardSetFromBytesResult(archive.bytes, remotePackage = true)
        ).boardSet
        val originals = boards.getBoards(screen.boardIds).flatMap { it.images }
        val images = restored.getBoards(copy.boardIds).flatMap { it.images }
        assertEquals(originals.map { it.id to it.license }, images.map { it.id to it.license })
        assertTrue(images.all { files.exists(assertNotNull(it.path)) })
    }

    @Test
    fun offlineInstallSavesNothing() = runBlocking {
        val result = installer(ObfMediaUrlLoader { null })
            .install(StarterScreenSize.Grid8x8, StarterScreenLanguage.German)

        assertEquals(StarterScreenInstallResult.DownloadFailed, result)
        assertTrue(boardSets.listBoardSets().isEmpty())
    }

    @Test
    fun unsupportedAppLanguagesFallBackToEnglish() {
        assertEquals(StarterScreenLanguage.German, StarterScreenLanguage.forLocale("de_AT"))
        assertEquals(StarterScreenLanguage.English, StarterScreenLanguage.forLocale("fr-FR"))
        assertEquals(StarterScreenLanguage.English, StarterScreenLanguage.forLocale(null))
    }

    private fun repositoryFile(path: String): File =
        generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, path) }.first { it.exists() }

    private object BytesPicker : FilePicker {
        override suspend fun pickFile(title: String, extensions: List<String>): String? = null
        override suspend fun readFileAsText(path: String): String? = null
        override suspend fun openArchive(path: String): ArchiveReader? = null
        override suspend fun openArchiveBytes(content: ByteArray): ArchiveReader {
            val path = Files.createTempFile("wingmate-starter-test", ".obz")
            Files.write(path, content)
            val zip = java.util.zip.ZipFile(path.toFile())
            return object : ArchiveReader {
                override suspend fun entries() = zip.entries().toList()
                    .map { ArchiveEntry(it.name, it.size, it.compressedSize, it.isDirectory) }
                override suspend fun readEntry(name: String, maxBytes: Long, onChunk: suspend (ByteArray) -> Unit) {
                    onChunk(zip.getInputStream(zip.getEntry(name)).use { it.readBytes() })
                }
                override suspend fun close() {
                    try {
                        zip.close()
                    } finally {
                        Files.deleteIfExists(path)
                    }
                }
            }
        }
    }
}
