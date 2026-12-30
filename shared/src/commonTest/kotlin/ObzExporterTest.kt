import io.github.jdreioe.wingmate.application.ObzExporter
import io.github.jdreioe.wingmate.application.ObzExportErrorCode
import io.github.jdreioe.wingmate.application.ObzExportResult
import io.github.jdreioe.wingmate.application.KeyboardBoardTemplate
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.ObfButtonShape
import io.github.jdreioe.wingmate.domain.obf.OBF_BUTTON_STYLE_EXTENSION
import io.github.jdreioe.wingmate.domain.obf.OBF_WORD_TYPE_EXTENSION
import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.domain.obf.withWordType
import io.github.jdreioe.wingmate.domain.obf.wordType
import io.github.jdreioe.wingmate.domain.obf.ObfImage
import io.github.jdreioe.wingmate.domain.obf.ObfKeyboardLayout
import io.github.jdreioe.wingmate.domain.obf.ObfLicense
import io.github.jdreioe.wingmate.domain.obf.ObfLoadBoard
import io.github.jdreioe.wingmate.domain.obf.ObfSound
import io.github.jdreioe.wingmate.domain.obf.BoardActivationBehavior
import io.github.jdreioe.wingmate.domain.obf.BoardSettingsOverrides
import io.github.jdreioe.wingmate.domain.obf.OBF_SCREEN_SETTINGS_EXTENSION
import io.github.jdreioe.wingmate.domain.obf.encodeBoardSettings
import io.github.jdreioe.wingmate.domain.obf.pageSettingsOverrides
import io.github.jdreioe.wingmate.domain.obf.withPageSettingsOverrides
import io.github.jdreioe.wingmate.infrastructure.ObfParser
import io.github.jdreioe.wingmate.infrastructure.BoardImportService
import io.github.jdreioe.wingmate.infrastructure.BoardImportResult
import io.github.jdreioe.wingmate.infrastructure.InMemoryBoardRepository
import io.github.jdreioe.wingmate.infrastructure.InMemoryBoardSetRepository
import io.github.jdreioe.wingmate.infrastructure.InMemoryFileStorage
import io.github.jdreioe.wingmate.platform.ArchiveEntry
import io.github.jdreioe.wingmate.platform.ArchiveReadError
import io.github.jdreioe.wingmate.platform.ArchiveReadException
import io.github.jdreioe.wingmate.platform.ArchiveReader
import io.github.jdreioe.wingmate.platform.FilePicker
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertIs

class ObzExporterTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val exporter = ObzExporter(json)
    private val mediaLoader: suspend (String) -> ByteArray? = { path ->
        when (path) {
            "images/hello.png" -> "fake-png".encodeToByteArray()
            "sounds/pizza.mp3" -> "fake-mp3".encodeToByteArray()
            else -> null
        }
    }

    private val rootBoard = ObfBoard(
        format = "open-board-0.1",
        id = "root",
        name = "Home",
        buttons = listOf(
            ObfButton(id = "b1", label = "Hello", imageId = "img1"),
            ObfButton(id = "b2", label = "Food", loadBoard = io.github.jdreioe.wingmate.domain.obf.ObfLoadBoard(id = "food"))
        ),
        images = listOf(
            ObfImage(id = "img1", path = "images/hello.png")
        )
    )

    private val foodBoard = ObfBoard(
        format = "open-board-0.1",
        id = "food",
        name = "Food",
        buttons = listOf(
            ObfButton(id = "b3", label = "Pizza", soundId = "sound1")
        ),
        sounds = listOf(ObfSound(id = "sound1", path = "sounds/pizza.mp3", contentType = "audio/mpeg")),
        images = emptyList()
    )

    @Test
    fun manifestContainsAllBoards() = runBlocking {
        val zip = exporter.export(
            boards = listOf(rootBoard, foodBoard),
            rootBoardId = "root",
            loadMedia = mediaLoader
        )
        val zipStr = String(zip)
        assertTrue(zipStr.contains("manifest.json"))
        assertTrue(zipStr.contains("boards/root.obf"))
        assertTrue(zipStr.contains("boards/food.obf"))
    }

    @Test
    fun keyboardBoardSetRoundTripsThroughObz() = runBlocking {
        val boards = KeyboardBoardTemplate.boards()
        val rootId = boards.first().id
        val exported = exporter.exportResult(boards, rootId)
        val zip = assertIs<ObzExportResult.Success>(exported).bytes

        val paths = listOf("manifest.json") + boards.map { "boards/${it.id}.obf" }
        val entries = paths.associateWith { path -> assertNotNull(extractEntry(zip, path)) }
        val boardRepo = InMemoryBoardRepository()
        val setRepo = InMemoryBoardSetRepository()
        val storage = InMemoryFileStorage()
        val importer = BoardImportService(
            ObfParser(), boardRepo, setRepo, MapArchivePicker(entries), storage
        )
        val imported = assertIs<BoardImportResult.Success>(
            importer.importBoardSetFromPathResult("keyboard.obz")
        )

        assertEquals(3, imported.boardSet.boardIds.size)
        val root = assertNotNull(boardRepo.getBoard(imported.boardSet.rootBoardId))
        assertTrue(root.isKeyboard)
        assertEquals(ObfKeyboardLayout.Qwerty, root.keyboardLayout)
        assertTrue(root.spellingMode)
        assertTrue(root.compactGrid)

        val shift = root.buttons.first { it.label == "⇧" }
        val upper = assertNotNull(boardRepo.getBoard(assertNotNull(shift.loadBoard?.id)))
        assertTrue(upper.isKeyboard)
        assertEquals(ObfKeyboardLayout.Qwerty, upper.keyboardLayout)

        val symbols = assertNotNull(
            boardRepo.getBoard(assertNotNull(root.buttons.first { it.label == "123" }.loadBoard?.id))
        )
        assertEquals(ObfKeyboardLayout.Symbols, symbols.keyboardLayout)
        Unit
    }

    @Test
    fun manifestIsValidJson() = runBlocking {
        val zip = exporter.export(
            boards = listOf(rootBoard, foodBoard),
            rootBoardId = "root",
            loadMedia = mediaLoader
        )
        // Extract manifest.json from zip (simple approach - find it by offset)
        val manifestEntry = extractEntry(zip, "manifest.json")
        assertNotNull(manifestEntry)
        val manifestStr = manifestEntry.decodeToString()
        assertTrue(manifestStr.contains("\"format\""))
        assertTrue(manifestStr.contains("\"root\""))
        assertFalse(json.parseToJsonElement(manifestStr).containsObjectKey("extensions"))
    }

    @Test
    fun manifestIncludesScreenSettingsExtension() = runBlocking {
        val settings = BoardSettingsOverrides(
            showLabels = false,
            activationBehavior = BoardActivationBehavior.SpeakOnly
        )
        val zip = exporter.export(
            boards = listOf(rootBoard),
            rootBoardId = "root",
            loadMedia = mediaLoader,
            manifestExtensions = mapOf(
                OBF_SCREEN_SETTINGS_EXTENSION to encodeBoardSettings(settings)
            )
        )

        val manifest = extractEntry(zip, "manifest.json")?.decodeToString().orEmpty()
        assertTrue(manifest.contains(OBF_SCREEN_SETTINGS_EXTENSION))
        assertTrue(manifest.contains("speak_only"))
        assertFalse(json.parseToJsonElement(manifest).containsObjectKey("extensions"))
    }

    @Test
    fun includesImageMediaWhenProvided() = runBlocking {
        val imageBytes = "fake-png".encodeToByteArray()
        val zip = exporter.export(
            boards = listOf(rootBoard),
            rootBoardId = "root",
            loadMedia = { path ->
                if (path == "images/hello.png") imageBytes else null
            }
        )
        val extracted = extractEntry(zip, "images/img1.png")
        assertNotNull(extracted)
        assertTrue(extracted.contentEquals(imageBytes))
    }

    @Test
    fun includesSoundPathInManifest() = runBlocking {
        val zip = exporter.export(
            boards = listOf(foodBoard),
            rootBoardId = "food",
            loadMedia = mediaLoader
        )
        val manifestStr = extractEntry(zip, "manifest.json")?.decodeToString() ?: ""
        assertTrue(manifestStr.contains("sound1"))
        assertNotNull(extractEntry(zip, "sounds/sound1.mp3"))
        Unit
    }

    @Test
    fun missingPathOnlyMediaReturnsTypedFailure() = runBlocking {
        val result = exporter.exportResult(listOf(rootBoard), "root")
        val failure = assertIs<ObzExportResult.Failure>(result)
        assertEquals(ObzExportErrorCode.UNRESOLVED_MEDIA, failure.code)
        assertTrue(failure.resources.single().contains("img1"))
    }

    @Test
    fun exportedBoardsReferenceOnlyPackagedPaths() = runBlocking {
        val privateBoard = rootBoard.copy(
            images = listOf(ObfImage(id = "img1", path = "boardsets/private/images/source", contentType = "image/png"))
        )
        val result = exporter.exportResult(
            listOf(privateBoard, foodBoard),
            "root",
            loadMedia = { path -> if (path.contains("private")) byteArrayOf(1) else mediaLoader(path) }
        )
        val zip = assertIs<ObzExportResult.Success>(result).bytes
        val boardJson = extractEntry(zip, "boards/root.obf")?.decodeToString().orEmpty()
        assertFalse(boardJson.contains("boardsets/private"))
        assertTrue(boardJson.contains("images/img1.png"))
        assertTrue(boardJson.contains("boards/food.obf"))
        assertNotNull(extractEntry(zip, "images/img1.png"))
        Unit
    }

    @Test
    fun duplicateAndUnsafeIdsAreRejected() = runBlocking {
        val duplicate = exporter.exportResult(listOf(rootBoard, rootBoard), "root", mediaLoader)
        assertEquals(ObzExportErrorCode.DUPLICATE_ID, assertIs<ObzExportResult.Failure>(duplicate).code)

        val unsafe = exporter.exportResult(listOf(rootBoard.copy(id = "../root")), "../root", mediaLoader)
        assertEquals(ObzExportErrorCode.UNSAFE_ID, assertIs<ObzExportResult.Failure>(unsafe).code)
    }

    @Test
    fun repeatedMediaWithinAPageOrConflictingMediaAcrossPagesRemainInvalid() = runBlocking {
        val image = rootBoard.images.single()
        val samePage = rootBoard.copy(images = listOf(image, image))
        val differentSource = foodBoard.copy(images = listOf(image.copy(path = "images/other.png")))
        val differentCredit = foodBoard.copy(images = listOf(image.copy(license = ObfLicense(authorName = "Other"))))
        for (pages in listOf(listOf(samePage), listOf(rootBoard, differentSource), listOf(rootBoard, differentCredit))) {
            val result = exporter.exportResult(pages, "root", mediaLoader)
            assertEquals(ObzExportErrorCode.DUPLICATE_ID, assertIs<ObzExportResult.Failure>(result).code)
        }
    }

    @Test
    fun pagesSharingASymbolAndRecordingPackageEachFileOnce() = runBlocking {
        val shared = rootBoard.copy(sounds = foodBoard.sounds)
        val other = foodBoard.copy(images = rootBoard.images)
        val reads = mutableListOf<String>()
        val archive = exporter.export(listOf(shared, other), "root", loadMedia = { path ->
            reads += path
            mediaLoader(path)
        })
        assertEquals(listOf("images/hello.png", "sounds/pizza.mp3"), reads.sorted())
        for (id in listOf("root", "food")) {
            val page = json.decodeFromString<ObfBoard>(assertNotNull(extractEntry(archive, "boards/$id.obf")).decodeToString())
            assertEquals("images/img1.png", page.images.single().path)
            assertEquals("sounds/sound1.mp3", page.sounds.single().path)
        }
    }

    @Test
    fun unicodeIdsProduceSafeUtf8Entries() = runBlocking {
        val board = ObfBoard(format = "open-board-0.1", id = "hjem-æøå")
        val result = exporter.exportResult(listOf(board), board.id)
        val zip = assertIs<ObzExportResult.Success>(result).bytes
        assertNotNull(extractEntry(zip, "boards/hjem-æøå.obf"))
        Unit
    }

    @Test
    fun exportedArchiveReimportsCompleteGraphAndMedia() = runBlocking {
        val exported = exporter.exportResult(listOf(rootBoard, foodBoard), "root", mediaLoader)
        val zip = assertIs<ObzExportResult.Success>(exported).bytes
        val paths = listOf(
            "manifest.json", "boards/root.obf", "boards/food.obf",
            "images/img1.png", "sounds/sound1.mp3"
        )
        val entries = paths.associateWith { path -> assertNotNull(extractEntry(zip, path)) }
        val boardRepo = InMemoryBoardRepository()
        val setRepo = InMemoryBoardSetRepository()
        val storage = InMemoryFileStorage()
        val importer = BoardImportService(
            ObfParser(), boardRepo, setRepo, MapArchivePicker(entries), storage
        )
        val imported = assertIs<BoardImportResult.Success>(importer.importBoardSetFromPathResult("roundtrip.obz"))
        assertEquals(2, imported.boardSet.boardIds.size)
        val home = assertNotNull(boardRepo.getBoard(imported.boardSet.rootBoardId))
        assertNotNull(boardRepo.getBoard(assertNotNull(home.buttons.first { it.id == "b2" }.loadBoard?.id)))
        assertTrue(storage.exists(assertNotNull(home.images.single().path)))
        Unit
    }

    @Test
    fun obzRoundTripPreservesScreenAndPageKeyguardSpacing() = runBlocking {
        val screenSpacing = BoardSettingsOverrides(cellGapDp = 14, outerMarginDp = 28)
        val pageSpacing = BoardSettingsOverrides(cellGapDp = 6, outerMarginDp = 16)
        val rootWithSpacing = rootBoard.withPageSettingsOverrides(pageSpacing)
        val exported = exporter.exportResult(
            boards = listOf(rootWithSpacing, foodBoard),
            rootBoardId = "root",
            loadMedia = mediaLoader,
            manifestExtensions = mapOf(OBF_SCREEN_SETTINGS_EXTENSION to encodeBoardSettings(screenSpacing)),
        )
        val zip = assertIs<ObzExportResult.Success>(exported).bytes
        val paths = listOf(
            "manifest.json", "boards/root.obf", "boards/food.obf",
            "images/img1.png", "sounds/sound1.mp3"
        )
        val entries = paths.associateWith { path -> assertNotNull(extractEntry(zip, path)) }
        val boardRepo = InMemoryBoardRepository()
        val setRepo = InMemoryBoardSetRepository()
        val storage = InMemoryFileStorage()
        val importer = BoardImportService(
            ObfParser(), boardRepo, setRepo, MapArchivePicker(entries), storage
        )

        val imported = assertIs<BoardImportResult.Success>(importer.importBoardSetFromPathResult("keyguard.obz"))
        assertEquals(14, imported.boardSet.screenSettings.cellGapDp)
        assertEquals(28, imported.boardSet.screenSettings.outerMarginDp)

        val importedRoot = assertNotNull(boardRepo.getBoard(imported.boardSet.rootBoardId))
        assertEquals(6, importedRoot.pageSettingsOverrides().cellGapDp)
        assertEquals(16, importedRoot.pageSettingsOverrides().outerMarginDp)

        val importedFoodId = assertNotNull(importedRoot.buttons.first { it.id == "b2" }.loadBoard?.id)
        val importedFood = assertNotNull(boardRepo.getBoard(importedFoodId))
        assertEquals(null, importedFood.pageSettingsOverrides().cellGapDp)
        assertEquals(null, importedFood.pageSettingsOverrides().outerMarginDp)
        Unit
    }

    @Test
    fun singleBoardExportStillValid() = runBlocking {
        val zip = exporter.export(
            boards = listOf(rootBoard),
            rootBoardId = "root",
            loadMedia = mediaLoader
        )
        val extracted = extractEntry(zip, "boards/root.obf")
        assertNotNull(extracted)
        val boardJson = extracted.decodeToString()
        assertTrue(boardJson.contains("\"id\":\"root\""))
    }

    @Test
    fun roundTripPreservesExtensionsAndDataUrl() = runBlocking {
        val board = ObfBoard(
            format = "open-board-0.1",
            id = "ext-board",
            name = "Ext",
            extensions = mapOf("ext_speaker_url" to JsonPrimitive("http://example.com/link")),
            license = ObfLicense(
                type = "CC-By",
                extensions = mapOf("ext_license_note" to JsonPrimitive("keep"))
            ),
            buttons = listOf(
                ObfButton(
                    id = "b1",
                    label = "Go",
                    extensions = mapOf("ext_btn" to JsonPrimitive(true)),
                    loadBoard = ObfLoadBoard(
                        id = "other",
                        dataUrl = "http://example.com/other.obf?auth=1",
                        extensions = mapOf("ext_link" to JsonPrimitive("remote"))
                    )
                )
            ),
            images = listOf(
                ObfImage(
                    id = "i1",
                    dataUrl = "http://example.com/img.png?auth=1",
                    extensions = mapOf("ext_img" to JsonPrimitive("fresh"))
                )
            ),
            sounds = listOf(
                ObfSound(
                    id = "s1",
                    dataUrl = "http://example.com/snd.mp3?auth=1",
                    extensions = mapOf("ext_snd" to JsonPrimitive(4))
                )
            )
        )

        val exported = exporter.serializeBoard(board)
        assertFalse(json.parseToJsonElement(exported).containsObjectKey("extensions"))
        assertTrue(exported.contains("ext_speaker_url"))
        assertTrue(exported.contains("data_url"))
        assertTrue(exported.contains("ext_btn"))
        assertTrue(exported.contains("ext_link"))

        // Non-ext keys in the extensions map must never replace standard fields.
        val hostile = board.copy(
            extensions = board.extensions + (
                "id" to JsonPrimitive("hijacked")
            ) + (
                "ext_id" to JsonPrimitive("ok-ext")
            )
        )
        val hostileJson = exporter.serializeBoard(hostile)
        val reparsedHostile = ObfParser().parseBoard(hostileJson).getOrThrow()
        assertEquals("ext-board", reparsedHostile.id)
        assertFalse(reparsedHostile.extensions.containsKey("id"))
        assertEquals("ok-ext", reparsedHostile.extensions["ext_id"]?.jsonPrimitive?.contentOrNull)

        val reparsed = ObfParser().parseBoard(exported).getOrThrow()
        assertEquals("http://example.com/link", reparsed.extensions["ext_speaker_url"]?.jsonPrimitive?.contentOrNull)
        assertEquals("keep", reparsed.license?.extensions?.get("ext_license_note")?.jsonPrimitive?.contentOrNull)
        assertEquals(true, reparsed.buttons.single().extensions["ext_btn"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("http://example.com/other.obf?auth=1", reparsed.buttons.single().loadBoard?.dataUrl)
        assertEquals("remote", reparsed.buttons.single().loadBoard?.extensions?.get("ext_link")?.jsonPrimitive?.contentOrNull)
        assertEquals("http://example.com/img.png?auth=1", reparsed.images.single().dataUrl)
        assertEquals("fresh", reparsed.images.single().extensions["ext_img"]?.jsonPrimitive?.contentOrNull)
        assertEquals("http://example.com/snd.mp3?auth=1", reparsed.sounds.single().dataUrl)
        assertEquals("4", reparsed.sounds.single().extensions["ext_snd"]?.jsonPrimitive?.content)
    }

    @Test
    fun exportRemovesEmptyInternalExtensionMapsAtEveryLevel() {
        val board = ObfBoard(
            format = "open-board-0.1",
            id = "empty-extensions",
            license = ObfLicense(type = "private"),
            buttons = listOf(
                ObfButton(id = "b1", loadBoard = ObfLoadBoard(id = "other"))
            ),
            images = listOf(ObfImage(id = "i1", license = ObfLicense(type = "private"))),
            sounds = listOf(ObfSound(id = "s1", license = ObfLicense(type = "private")))
        )

        val exported = json.parseToJsonElement(exporter.serializeBoard(board))

        assertFalse(exported.containsObjectKey("extensions"))
    }

    @Test
    fun buttonShapeRoundTripsThroughObfWithUnknownFallback() {
        val board = ObfBoard(
            format = "open-board-0.1",
            id = "shape-board",
            buttons = listOf(
                ObfButton(id = "b1").withShape(ObfButtonShape.Speech),
                ObfButton(id = "b2").withShape(ObfButtonShape.Thought)
            )
        )

        val serialized = exporter.serializeBoard(board)
        assertTrue(serialized.contains(OBF_BUTTON_STYLE_EXTENSION))
        assertTrue(serialized.contains("\"speech\""))
        assertTrue(serialized.contains("\"thought\""))

        val reparsed = ObfParser().parseBoard(serialized).getOrThrow()
        assertEquals(ObfButtonShape.Speech, reparsed.buttons.first { it.id == "b1" }.shape)
        assertEquals(ObfButtonShape.Thought, reparsed.buttons.first { it.id == "b2" }.shape)
        assertEquals(
            "speech",
            reparsed.buttons.first { it.id == "b1" }.extensions[OBF_BUTTON_STYLE_EXTENSION]?.jsonPrimitive?.content
        )
    }

    @Test
    fun manualWordTypeRoundTripsWithoutPersistingGeneratedColor() = runBlocking {
        val board = ObfBoard(
            format = "open-board-0.1",
            id = "word-type-board",
            buttons = WordType.entries.mapIndexed { index, type ->
                ObfButton(id = "b$index", label = "word-$index").withWordType(type)
            }
        )

        val serialized = exporter.serializeBoard(board)
        assertTrue(serialized.contains(OBF_WORD_TYPE_EXTENSION))
        assertTrue(serialized.contains("\"question\""))

        val reparsed = ObfParser().parseBoard(serialized).getOrThrow()
        assertEquals(WordType.entries, reparsed.buttons.map { it.wordType })
        assertTrue(reparsed.buttons.all { it.backgroundColor == null })

        val obz = exporter.export(boards = listOf(board), rootBoardId = board.id)
        val entries = listOf("manifest.json", "boards/${board.id}.obf")
            .associateWith { path -> assertNotNull(extractEntry(obz, path)) }
        val boardRepo = InMemoryBoardRepository()
        val importer = BoardImportService(
            ObfParser(), boardRepo, InMemoryBoardSetRepository(), MapArchivePicker(entries), InMemoryFileStorage()
        )
        val imported = assertIs<BoardImportResult.Success>(
            importer.importBoardSetFromPathResult("word-types.obz")
        )
        val importedBoard = assertNotNull(boardRepo.getBoard(imported.boardSet.rootBoardId))
        assertEquals(WordType.entries, importedBoard.buttons.map { it.wordType })
        assertTrue(importedBoard.buttons.all { it.backgroundColor == null })
    }

    @Test
    fun hiddenButtonsRoundTripThroughObzPreservingGridPositions() = runBlocking {
        val grid = io.github.jdreioe.wingmate.domain.obf.ObfGrid(
            rows = 2,
            columns = 2,
            order = listOf(listOf("b1", "b2"), listOf("b3", null))
        )
        val board = ObfBoard(
            format = "open-board-0.1",
            id = "masked-board",
            buttons = listOf(
                ObfButton(id = "b1", label = "Visible", hidden = false),
                ObfButton(id = "b2", label = "Hidden", hidden = true),
                ObfButton(id = "b3", label = "Also visible", hidden = false),
            ),
            grid = grid,
        )

        val obz = exporter.export(boards = listOf(board), rootBoardId = board.id)
        val entries = listOf("manifest.json", "boards/${board.id}.obf")
            .associateWith { path -> assertNotNull(extractEntry(obz, path)) }
        val boardRepo = InMemoryBoardRepository()
        val importer = BoardImportService(
            ObfParser(), boardRepo, InMemoryBoardSetRepository(), MapArchivePicker(entries), InMemoryFileStorage()
        )
        val imported = assertIs<BoardImportResult.Success>(
            importer.importBoardSetFromPathResult("masked.obz")
        )
        val importedBoard = assertNotNull(boardRepo.getBoard(imported.boardSet.rootBoardId))
        assertEquals(mapOf("b1" to false, "b2" to true, "b3" to false), importedBoard.buttons.associate { it.id to it.hidden })
        assertEquals(grid.order, importedBoard.grid?.order)
    }

    @Test
    fun unknownButtonShapeValueSurvivesImportAndFallsBackToRounded() {
        // A consumer/author that knows about a future shape must not break the
        // default renderer: the raw value is preserved but resolves to Rounded.
        val board = ObfBoard(
            format = "open-board-0.1",
            id = "unknown-shape",
            buttons = listOf(
                ObfButton(id = "b1", extensions = mapOf(
                    OBF_BUTTON_STYLE_EXTENSION to JsonPrimitive("zigzag_squiggly")
                ))
            )
        )

        val serialized = exporter.serializeBoard(board)
        val reparsed = ObfParser().parseBoard(serialized).getOrThrow()
        assertEquals(ObfButtonShape.Rounded, reparsed.buttons.single().shape)
        assertEquals(
            "zigzag_squiggly",
            reparsed.buttons.single().extensions[OBF_BUTTON_STYLE_EXTENSION]?.jsonPrimitive?.content
        )
    }

    @Test
    fun internalSerializationRetainsExtensionMaps() {
        val board = rootBoard.copy(
            extensions = mapOf("ext_internal" to JsonPrimitive("preserved"))
        )

        val stored = json.encodeToString(ObfBoard.serializer(), board)
        val restored = json.decodeFromString(ObfBoard.serializer(), stored)

        assertEquals("preserved", restored.extensions["ext_internal"]?.jsonPrimitive?.content)
    }

    private fun JsonElement.containsObjectKey(key: String): Boolean = when (this) {
        is JsonObject -> key in this || values.any { it.containsObjectKey(key) }
        is JsonArray -> any { it.containsObjectKey(key) }
        else -> false
    }

    private fun extractEntry(zip: ByteArray, entryName: String): ByteArray? {
        val nameBytes = entryName.encodeToByteArray()
        var pos = 0
        while (pos < zip.size - 4) {
            // Look for local file header signature
            if (zip[pos] == 0x50.toByte() && zip[pos + 1] == 0x4B.toByte() &&
                zip[pos + 2] == 0x03.toByte() && zip[pos + 3] == 0x04.toByte()
            ) {
                val nameLen = ((zip[pos + 27].toInt() and 0xFF) shl 8) or (zip[pos + 26].toInt() and 0xFF)
                val extraLen = ((zip[pos + 29].toInt() and 0xFF) shl 8) or (zip[pos + 28].toInt() and 0xFF)
                val compSize = ((zip[pos + 21].toInt() and 0xFF) shl 24) or
                    ((zip[pos + 20].toInt() and 0xFF) shl 16) or
                    ((zip[pos + 19].toInt() and 0xFF) shl 8) or
                    (zip[pos + 18].toInt() and 0xFF)
                val headerSize = 30 + nameLen + extraLen
                val extractedName = zip.copyOfRange(pos + 30, pos + 30 + nameLen).decodeToString()
                if (extractedName == entryName) {
                    return zip.copyOfRange(pos + headerSize, pos + headerSize + compSize)
                }
                pos += headerSize + compSize
            } else {
                pos++
            }
        }
        return null
    }

    private class MapArchivePicker(private val files: Map<String, ByteArray>) : FilePicker {
        override suspend fun pickFile(title: String, extensions: List<String>): String? = null
        override suspend fun readFileAsText(path: String): String? = null
        override suspend fun openArchive(path: String): ArchiveReader = object : ArchiveReader {
            override suspend fun entries() = files.map { (name, bytes) ->
                ArchiveEntry(name, bytes.size.toLong(), bytes.size.toLong())
            }

            override suspend fun readEntry(
                name: String,
                maxBytes: Long,
                onChunk: suspend (ByteArray) -> Unit
            ) {
                val bytes = files[name]
                    ?: throw ArchiveReadException(ArchiveReadError.ENTRY_NOT_FOUND, name)
                if (bytes.size > maxBytes) throw ArchiveReadException(ArchiveReadError.ENTRY_TOO_LARGE, name)
                onChunk(bytes)
            }

            override suspend fun close() = Unit
        }
    }
}
