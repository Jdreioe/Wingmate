package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.application.BackupMediaAccess
import io.github.jdreioe.wingmate.application.SecureEditingCredentialStorage
import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.BoardSetRepository
import io.github.jdreioe.wingmate.domain.CategoryItem
import io.github.jdreioe.wingmate.domain.CommunicationSessionDataSource
import io.github.jdreioe.wingmate.domain.CommunicationSessionSnapshot
import io.github.jdreioe.wingmate.domain.CommunicationStorageError
import io.github.jdreioe.wingmate.domain.CommunicationStorageResult
import io.github.jdreioe.wingmate.domain.ConfigRepository
import io.github.jdreioe.wingmate.domain.ElevenLabsSpeechConfig
import io.github.jdreioe.wingmate.domain.FileStorage
import io.github.jdreioe.wingmate.domain.FileStorageWriteException
import io.github.jdreioe.wingmate.domain.GoogleSpeechConfig
import io.github.jdreioe.wingmate.domain.Phrase
import io.github.jdreioe.wingmate.domain.PhraseRepository
import io.github.jdreioe.wingmate.domain.PronunciationDictionaryRepository
import io.github.jdreioe.wingmate.domain.PronunciationEntry
import io.github.jdreioe.wingmate.domain.SaidText
import io.github.jdreioe.wingmate.domain.SaidTextRepository
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.SettingsRepository
import io.github.jdreioe.wingmate.domain.SpeechServiceConfig
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.VoiceRepository
import io.github.jdreioe.wingmate.domain.legacyCategoryFolders
import io.github.jdreioe.wingmate.domain.obf.BoardSetGraph
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfSound
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.domain.obf.SyncConnection
import io.github.jdreioe.wingmate.domain.obf.requireValid
import io.github.jdreioe.wingmate.platform.ShareService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlin.time.Clock

@Serializable
internal data class LinuxStateSnapshot(
    val boards: List<ObfBoard> = emptyList(),
    val boardSets: List<ObfBoardSet> = emptyList(),
    val settings: Settings = Settings(),
    val folder: SyncConnection? = null,
    val drives: List<SyncConnection> = emptyList(),
    val pronunciations: List<PronunciationEntry> = emptyList(),
    val phrases: List<Phrase> = emptyList(),
    val voices: List<Voice> = emptyList(),
    val selectedVoice: Voice? = null,
    val history: List<SaidText> = emptyList(),
    val communicationSession: CommunicationSessionSnapshot = CommunicationSessionSnapshot(),
    val recentFiles: List<String> = emptyList(),
    val krunnerIncludeHistory: Boolean = false,
    val hideToTrayOnClose: Boolean = false,
    val auditoryScanningEnabled: Boolean = false,
    val dbusExternalControlEnabled: Boolean = true,
    val speechCacheLimit: SpeechCacheLimit = SpeechCacheLimit.Mb100,
)

@Serializable
private data class LegacyCategoriesPayload(val categories: List<CategoryItem> = emptyList())

@Serializable
internal data class LinuxSecretsSnapshot(
    val azureSpeechConfig: SpeechServiceConfig? = null,
    val googleSpeechConfig: GoogleSpeechConfig? = null,
    val elevenLabsSpeechConfig: ElevenLabsSpeechConfig? = null,
    val editingAccessCredential: String? = null,
)

/**
 * Local-first atomic file store for the Linux KDE desktop client.
 * Keeps communication data in `state.json` and credentials/editing PIN in `secrets.json` (0600).
 */
internal class LinuxStore(
    dataDirectory: String,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val json: Json = Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = false },
) : BoardRepository,
    BoardSetRepository,
    SettingsRepository,
    VoiceRepository,
    SaidTextRepository,
    CommunicationSessionDataSource,
    ConfigRepository,
    FileStorage,
    SecureEditingCredentialStorage,
    BackupMediaAccess,
    ShareService {

    val root: Path = dataDirectory.toPath().also {
        fileSystem.createDirectories(it)
        restrictDirectoryToOwner(it.toString())
    }
    val cacheDir: Path = root / "cache"
    val speechCacheDir: Path = cacheDir / "speech"
    val mediaDir: Path = root / "media"
    val filesDir: Path = root / "files"
    private val stateFile: Path = root / "state.json"
    private val sessionFile: Path = root / "session.json"
    private val secretsFile: Path = root / "secrets.json"

    private val writeMutex = Mutex()
    private val sessionWriteMutex = Mutex()
    @Volatile
    private var sessionDirty: Boolean = false
    @Volatile
    private var closed: Boolean = false
    @Volatile
    var stateCorruptBackupPath: String? = null
        private set
    @Volatile
    var secretsCorruptBackupPath: String? = null
        private set
    @Volatile
    private var statePersistenceBlocked: Boolean = false
    @Volatile
    private var secretsPersistenceBlocked: Boolean = false
    private var diskRevision: ByteString? = null
    @Volatile
    private var state: LinuxStateSnapshot = loadState()
    @Volatile
    private var currentSession: CommunicationSessionSnapshot = loadSessionSnapshot(state.communicationSession)
    @Volatile
    private var secrets: LinuxSecretsSnapshot = loadSecrets()
    @Volatile
    var lastSharedBytes: ByteArray? = null
        private set
    @Volatile
    var nextShareDestinationPath: String? = null

    init {
        fileSystem.createDirectories(cacheDir)
        fileSystem.createDirectories(speechCacheDir)
        fileSystem.createDirectories(mediaDir)
        fileSystem.createDirectories(filesDir)
        cleanupStaleTmpFiles()
    }

    private fun cleanupStaleTmpFiles() {
        runCatching {
            fileSystem.list(root).forEach { p ->
                if (p.name.endsWith(".json.tmp")) {
                    runCatching { fileSystem.delete(p) }
                }
            }
        }
    }

    private fun quarantineCorruptFile(file: Path, baseName: String): String {
        val ts = Clock.System.now().toEpochMilliseconds()
        val backup = root / "$baseName.corrupt-$ts"
        runCatching { fileSystem.atomicMove(file, backup) }
        return backup.toString()
    }

    private fun loadState(): LinuxStateSnapshot {
        if (!fileSystem.exists(stateFile)) {
            diskRevision = null
            return LinuxStateSnapshot()
        }
        return try {
            val text = fileSystem.read(stateFile) { readUtf8() }
            val loaded = json.decodeFromString<LinuxStateSnapshot>(text)
            diskRevision = text.encodeUtf8().sha256()
            val legacyCats = json.decodeFromString<LegacyCategoriesPayload>(text).categories
            if (legacyCats.isEmpty()) loaded
            else loaded.copy(
                phrases = loaded.phrases + legacyCategoryFolders(
                    legacyCats,
                    loaded.phrases,
                    Clock.System.now().toEpochMilliseconds(),
                ),
            )
        } catch (_: Throwable) {
            diskRevision = null
            stateCorruptBackupPath = quarantineCorruptFile(stateFile, "state.json")
            statePersistenceBlocked = true
            LinuxStateSnapshot()
        }
    }

    private fun loadSessionSnapshot(fallback: CommunicationSessionSnapshot): CommunicationSessionSnapshot {
        // Always attempt to load the lightweight session.json even if state.json was corrupt,
        // so the Communicator's active or held draft is preserved for recovery.
        if (fileSystem.exists(sessionFile)) {
            val loaded = runCatching {
                json.decodeFromString<CommunicationSessionSnapshot>(fileSystem.read(sessionFile) { readUtf8() })
            }.getOrNull()
            if (loaded != null) return loaded
        }
        return fallback
    }

    private fun loadSecrets(): LinuxSecretsSnapshot {
        if (!fileSystem.exists(secretsFile)) return LinuxSecretsSnapshot()
        return try {
            val text = fileSystem.read(secretsFile) { readUtf8() }
            json.decodeFromString<LinuxSecretsSnapshot>(text)
        } catch (_: Throwable) {
            secretsCorruptBackupPath = quarantineCorruptFile(secretsFile, "secrets.json")
            secretsPersistenceBlocked = true
            LinuxSecretsSnapshot()
        }
    }

    suspend fun acknowledgeCorruptStorage() = writeMutex.withLock {
        statePersistenceBlocked = false
        secretsPersistenceBlocked = false
        stateCorruptBackupPath = null
        secretsCorruptBackupPath = null
        sessionWriteMutex.withLock {
            currentSession = CommunicationSessionSnapshot()
            sessionDirty = false
            runCatching { if (fileSystem.exists(sessionFile)) fileSystem.delete(sessionFile) }
        }
    }

    suspend fun unblockForRestore() = writeMutex.withLock {
        statePersistenceBlocked = false
        secretsPersistenceBlocked = false
        stateCorruptBackupPath = null
        secretsCorruptBackupPath = null
    }

    suspend fun restoreCorruptBlockIfFailed(prevStateCorrupt: String?, prevSecretsCorrupt: String?) = writeMutex.withLock {
        if (!prevStateCorrupt.isNullOrBlank()) {
            stateCorruptBackupPath = prevStateCorrupt
            statePersistenceBlocked = true
        }
        if (!prevSecretsCorrupt.isNullOrBlank()) {
            secretsCorruptBackupPath = prevSecretsCorrupt
            secretsPersistenceBlocked = true
        }
    }

    suspend fun clearSeparateSessionFile() = sessionWriteMutex.withLock {
        currentSession = state.communicationSession
        sessionDirty = false
        runCatching { if (fileSystem.exists(sessionFile)) fileSystem.delete(sessionFile) }
    }

    suspend fun flushSessionToDisk() = sessionWriteMutex.withLock {
        if (closed || statePersistenceBlocked || !sessionDirty) return@withLock
        runCatching {
            writeSessionFileLocked(currentSession, syncDir = true)
            sessionDirty = false
        }
    }

    suspend fun saveSessionAndSync(snapshot: CommunicationSessionSnapshot) = sessionWriteMutex.withLock {
        if (closed || statePersistenceBlocked) return@withLock
        currentSession = snapshot
        runCatching {
            writeSessionFileLocked(snapshot, syncDir = true)
            sessionDirty = false
        }
    }

    suspend fun close() {
        runCatching { flushSessionToDisk() }
        writeMutex.withLock {
            closed = true
        }
    }

    fun atomicWriteBytes(targetPath: String, bytes: ByteArray, ownerOnly: Boolean = false) {
        val target = targetPath.toPath()
        val parent = target.parent
        if (parent != null) {
            fileSystem.createDirectories(parent)
        }
        val tmpName = ".${target.name}-${Random.nextLong().toString().replace('-', '0')}.tmp"
        val tmp = if (parent != null) parent / tmpName else tmpName.toPath()
        try {
            fileSystem.write(tmp) { write(bytes) }
            if (ownerOnly) restrictFileToOwner(tmp.toString())
            fsyncFile(tmp.toString())
            fileSystem.atomicMove(tmp, target)
            if (ownerOnly) restrictFileToOwner(target.toString())
            if (parent != null) fsyncDirectory(parent.toString())
        } catch (t: Throwable) {
            runCatching { fileSystem.delete(tmp) }
            throw t
        }
    }

    private fun writeSessionFileLocked(snapshot: CommunicationSessionSnapshot, syncDir: Boolean) {
        if (closed) return
        if (statePersistenceBlocked) throw IllegalStateException("storage_corrupt_blocked")
        fileSystem.createDirectories(root)
        restrictDirectoryToOwner(root.toString())
        val tmp = root / "session-${Random.nextLong().toString().replace('-', '0')}.json.tmp"
        try {
            fileSystem.write(tmp) { writeUtf8(json.encodeToString(snapshot)) }
            restrictFileToOwner(tmp.toString())
            if (syncDir) fsyncFile(tmp.toString())
            fileSystem.atomicMove(tmp, sessionFile)
            restrictFileToOwner(sessionFile.toString())
            if (syncDir) fsyncDirectory(root.toString())
        } catch (t: Throwable) {
            runCatching { fileSystem.delete(tmp) }
            throw t
        }
    }

    // Notify only for changes that affect Button audio, never for typing or History writes.
    val speechRevision = MutableStateFlow(0L)

    private fun commitStateLocked(updated: LinuxStateSnapshot) {
        persistState(updated)
        val old = state
        state = updated
        if (old.boards !== updated.boards || old.boardSets !== updated.boardSets ||
            old.selectedVoice != updated.selectedVoice || old.pronunciations !== updated.pronunciations ||
            old.settings.primaryLanguage != updated.settings.primaryLanguage ||
            old.settings.speechRate != updated.settings.speechRate || old.settings.ttsEngine != updated.settings.ttsEngine ||
            // Turning the cache back on starts the preloading that Off skipped.
            (old.speechCacheLimit == SpeechCacheLimit.Off) != (updated.speechCacheLimit == SpeechCacheLimit.Off)
        ) speechRevision.update { it + 1 }
    }

    private fun commitSecretsLocked(updated: LinuxSecretsSnapshot) {
        persistSecrets(updated)
        secrets = updated
        speechRevision.update { it + 1 }
    }

    private fun persistState(updated: LinuxStateSnapshot = state) {
        if (closed) return
        if (statePersistenceBlocked) {
            throw IllegalStateException("storage_corrupt_blocked")
        }
        fileSystem.createDirectories(root)
        restrictDirectoryToOwner(root.toString())
        val tmp = root / "state-${Random.nextLong().toString().replace('-', '0')}.json.tmp"
        // Merge the independent currentSession snapshot only for serialization without overwriting currentSession
        val toSerialize = updated.copy(communicationSession = currentSession)
        try {
            val bytes = json.encodeToString(toSerialize).encodeUtf8()
            fileSystem.write(tmp) { write(bytes) }
            restrictFileToOwner(tmp.toString())
            fsyncFile(tmp.toString())
            // All state writers share the same file. A stale writer must never replace a newer profile.
            withStateLock((root / "state.lock").toString()) {
                val revision = if (fileSystem.exists(stateFile)) fileSystem.read(stateFile) { readByteString().sha256() } else null
                require(revision == diskRevision) { "screen_conflict" }
                fileSystem.atomicMove(tmp, stateFile)
                diskRevision = bytes.sha256()
            }
            restrictFileToOwner(stateFile.toString())
            fsyncDirectory(root.toString())
        } catch (t: Throwable) {
            runCatching { fileSystem.delete(tmp) }
            throw t
        }
    }

    private fun persistSecrets(updated: LinuxSecretsSnapshot = secrets) {
        if (closed) return
        if (secretsPersistenceBlocked) {
            throw IllegalStateException("storage_corrupt_blocked")
        }
        fileSystem.createDirectories(root)
        restrictDirectoryToOwner(root.toString())
        val tmp = root / "secrets-${Random.nextLong().toString().replace('-', '0')}.json.tmp"
        try {
            fileSystem.write(tmp) { writeUtf8(json.encodeToString(updated)) }
            restrictFileToOwner(tmp.toString())
            fsyncFile(tmp.toString())
            fileSystem.atomicMove(tmp, secretsFile)
            restrictFileToOwner(secretsFile.toString())
            fsyncDirectory(root.toString())
        } catch (t: Throwable) {
            runCatching { fileSystem.delete(tmp) }
            throw t
        }
    }

    fun recentFiles(): List<String> = state.recentFiles

    fun krunnerIncludeHistory(): Boolean = state.krunnerIncludeHistory

    fun hideToTrayOnClose(): Boolean = state.hideToTrayOnClose

    fun auditoryScanningEnabled(): Boolean = state.auditoryScanningEnabled

    fun dbusExternalControlEnabled(): Boolean = state.dbusExternalControlEnabled

    suspend fun setKRunnerIncludeHistory(enabled: Boolean) = writeMutex.withLock {
        if (state.krunnerIncludeHistory == enabled) return@withLock
        commitStateLocked(state.copy(krunnerIncludeHistory = enabled))
    }

    suspend fun setHideToTrayOnClose(enabled: Boolean) = writeMutex.withLock {
        if (state.hideToTrayOnClose == enabled) return@withLock
        commitStateLocked(state.copy(hideToTrayOnClose = enabled))
    }

    suspend fun setAuditoryScanningEnabled(enabled: Boolean) = writeMutex.withLock {
        if (state.auditoryScanningEnabled == enabled) return@withLock
        commitStateLocked(state.copy(auditoryScanningEnabled = enabled))
    }

    suspend fun setDbusExternalControlEnabled(enabled: Boolean) = writeMutex.withLock {
        if (state.dbusExternalControlEnabled == enabled) return@withLock
        commitStateLocked(state.copy(dbusExternalControlEnabled = enabled))
    }

    fun speechCacheLimit(): SpeechCacheLimit = state.speechCacheLimit

    suspend fun setSpeechCacheLimit(limit: SpeechCacheLimit) = writeMutex.withLock {
        if (state.speechCacheLimit == limit) return@withLock
        commitStateLocked(state.copy(speechCacheLimit = limit))
    }

    suspend fun rememberRecentFile(path: String) = writeMutex.withLock {
        commitStateLocked(state.copy(recentFiles = (listOf(path) + state.recentFiles.filterNot { it == path }).take(10)))
    }

    // Only the resolving coroutine sees intermediate Pages, copies and links. Other reads
    // continue using the published snapshot. LinuxCore serializes Screen writers.
    private class ScreenEdit(var snapshot: LinuxStateSnapshot) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<ScreenEdit>
    }

    private suspend fun screenState() = coroutineContext[ScreenEdit]?.snapshot ?: state

    private suspend fun editScreens(change: suspend (LinuxStateSnapshot) -> LinuxStateSnapshot) {
        val edit = coroutineContext[ScreenEdit]
        if (edit != null) {
            edit.snapshot = change(edit.snapshot)
        } else writeMutex.withLock {
            val updated = change(state)
            if (updated !== state) commitStateLocked(updated)
        }
    }

    suspend fun commitResolution(resolve: suspend () -> FolderStatus): FolderStatus {
        val original = state
        val edit = ScreenEdit(original)
        val status = withContext(edit) { resolve() }
        if (status != FolderStatus.Resolved) return status
        writeMutex.withLock {
            check(state.boards === original.boards && state.boardSets === original.boardSets)
            commitStateLocked(state.copy(boards = edit.snapshot.boards, boardSets = edit.snapshot.boardSets))
        }
        return status
    }

    /** Replace just this Screen in one durable write, retaining concurrent changes elsewhere. */
    suspend fun commitScreen(original: BoardSetGraph, draft: BoardSetGraph) = writeMutex.withLock {
        val set = original.boardSet
        val ids = set.boardIds.toSet()
        val saved = state.boardSets.firstOrNull { it.id == set.id }
        val pages = state.boards.associateBy { it.id }
        require(saved == set && !set.isLocked && set.boardIds.map { pages[it] } == original.boards) { "screen_conflict" }
        require(draft.boardSet.boardIds.none { it !in ids && it in pages }) { "screen_conflict" }
        val graph = draft.canonicalizeBoardLinks()
        graph.requireValid()
        val updated = graph.boardSet.copy(updatedAt = Clock.System.now().toEpochMilliseconds())
        commitStateLocked(state.copy(
            boards = state.boards.filterNot { it.id in ids } + graph.boards.map(::withLocalImagePaths),
            boardSets = state.boardSets.map { if (it.id == set.id) updated else it },
        ))
    }

    // --- BoardRepository ---
    override suspend fun getBoard(id: String): ObfBoard? = listBoards().firstOrNull { it.id == id }

    // Qt renders the URL. The OBZ and Gridset exporters use the path to embed the same bytes.
    private fun withLocalImagePaths(board: ObfBoard): ObfBoard = board.copy(
        images = board.images.map { image ->
            val url = image.url
            if (url != null && url.startsWith("${mediaDir.localFileUrl()}/")) image.copy(path = url) else image
        },
    )

    internal fun applyButtonRecording(board: ObfBoard, buttonId: String, path: String?): ObfBoard {
        val old = board.buttons.first { it.id == buttonId }
        val sound = path?.let { ObfSound(id = "sound-${Random.nextLong()}", contentType = "audio/wav", path = it) }
        val buttons = board.buttons.map { if (it.id == buttonId) it.copy(soundId = sound?.id) else it }
        val sounds = board.sounds.filterNot { it.id == old.soundId && buttons.none { b -> b.soundId == it.id } }
        return board.copy(buttons = buttons, sounds = sounds + listOfNotNull(sound))
    }

    // Save only the selected sound and Screen timestamp in one state write. Imported Buttons may share a sound.
    suspend fun setButtonRecording(set: ObfBoardSet, boardId: String, buttonId: String, path: String?) = writeMutex.withLock {
        val board = state.boards.first { it.id == boardId }
        val updated = applyButtonRecording(board, buttonId, path)
        commitStateLocked(state.copy(
            boards = state.boards.map { if (it.id == boardId) updated else it },
            boardSets = state.boardSets.map { if (it.id == set.id) it.copy(updatedAt = Clock.System.now().toEpochMilliseconds()) else it },
        ))
    }

    override suspend fun saveBoard(board: ObfBoard) = editScreens { state ->
        state.copy(boards = state.boards.filterNot { it.id == board.id } + withLocalImagePaths(board))
    }

    override suspend fun saveBoards(boards: List<ObfBoard>) = editScreens { state ->
        if (boards.isEmpty()) return@editScreens state
        val incoming = boards.mapTo(mutableSetOf()) { it.id }
        state.copy(boards = state.boards.filterNot { it.id in incoming } + boards.map(::withLocalImagePaths))
    }

    override suspend fun listBoards(): List<ObfBoard> = screenState().boards

    override suspend fun deleteBoard(id: String) = editScreens { state ->
        state.copy(boards = state.boards.filterNot { it.id == id })
    }

    // --- BoardSetRepository ---
    override suspend fun getBoardSet(id: String): ObfBoardSet? = listBoardSets().firstOrNull { it.id == id }

    override suspend fun saveBoardSet(boardSet: ObfBoardSet) = editScreens { state ->
        val previous = getBoardSet(boardSet.id)
        // Periodic checks refresh only the timestamp. Avoid rewriting the whole profile for those.
        val previousLink = previous?.remoteLink
        if (previousLink != null) {
            val refreshed = previousLink.copy(lastSyncedAt = boardSet.remoteLink?.lastSyncedAt)
            if (boardSet == previous.copy(remoteLink = refreshed)) return@editScreens state
        }
        val sets = if (previous == null) state.boardSets + boardSet
        else state.boardSets.map { if (it.id == boardSet.id) boardSet else it }
        state.copy(boardSets = sets)
    }

    override suspend fun listBoardSets(): List<ObfBoardSet> = screenState().boardSets

    override suspend fun deleteBoardSet(id: String) = editScreens { state ->
        state.copy(boardSets = state.boardSets.filterNot { it.id == id })
    }

    // Keep folder access separate from ordinary settings patches and portable backups.
    val folder: SyncConnection? get() = state.folder

    suspend fun setFolder(connection: SyncConnection?) = writeMutex.withLock {
        // Disconnect suspends all I/O but retains baselines for a safe same-folder reconnect.
        val sets = if (connection?.folderLocation == state.folder?.folderLocation) state.boardSets
        else state.boardSets.map { if (it.remoteLink?.kind?.isCloudDrive == true) it else it.copy(remoteLink = null) }
        commitStateLocked(state.copy(folder = connection, boardSets = sets))
    }

    val drives get() = state.drives

    val folderSettings = object : SettingsRepository {
        override suspend fun get() = Settings(syncConnections = listOfNotNull(folder) + drives)
        override suspend fun update(settings: Settings): Settings {
            writeMutex.withLock {
                val connections = settings.syncConnections
                commitStateLocked(state.copy(
                    folder = connections.singleOrNull { !it.kind.isCloudDrive },
                    drives = connections.filter { it.kind.isCloudDrive },
                ))
            }
            return settings
        }
    }

    // --- SettingsRepository ---
    override suspend fun get(): Settings = state.settings

    override suspend fun update(settings: Settings): Settings = writeMutex.withLock {
        commitStateLocked(state.copy(settings = settings))
        settings
    }

    // --- PronunciationDictionary helpers ---
    fun allPronunciations(): List<PronunciationEntry> = state.pronunciations

    suspend fun addPronunciationInternal(entry: PronunciationEntry) = writeMutex.withLock {
        val next = state.pronunciations.filterNot { it.word.equals(entry.word, ignoreCase = true) } + entry
        commitStateLocked(state.copy(pronunciations = next))
    }

    suspend fun deletePronunciationInternal(word: String) = writeMutex.withLock {
        commitStateLocked(state.copy(pronunciations = state.pronunciations.filterNot { it.word.equals(word, ignoreCase = true) }))
    }

    suspend fun clearPronunciationsInternal() = writeMutex.withLock {
        commitStateLocked(state.copy(pronunciations = emptyList()))
    }

    // --- PhraseRepository ---
    // Note: getAll() clashes with PronunciationDictionaryRepository.getAll() -> split into delegates below!
    fun allPhrases(): List<Phrase> = state.phrases

    suspend fun addPhraseInternal(phrase: Phrase): Phrase = writeMutex.withLock {
        val created = phrase.copy(
            id = phrase.id.ifBlank { "phrase-${Random.nextLong().toString().replace('-', '0')}" },
            createdAt = if (phrase.createdAt == 0L) Clock.System.now().toEpochMilliseconds() else phrase.createdAt,
        )
        commitStateLocked(state.copy(phrases = state.phrases + created))
        created
    }

    suspend fun updatePhraseInternal(phrase: Phrase): Phrase = writeMutex.withLock {
        val updated = state.phrases.map { if (it.id == phrase.id) phrase else it }
        commitStateLocked(state.copy(phrases = updated))
        phrase
    }

    suspend fun deletePhraseInternal(id: String) = writeMutex.withLock {
        commitStateLocked(state.copy(phrases = state.phrases.filterNot { it.id == id }))
    }

    suspend fun deletePhrasesInternal(ids: List<String>) = writeMutex.withLock {
        val set = ids.toSet()
        commitStateLocked(state.copy(phrases = state.phrases.filterNot { it.id in set }))
    }

    suspend fun movePhraseInternal(fromIndex: Int, toIndex: Int) = writeMutex.withLock {
        val list = state.phrases.toMutableList()
        if (fromIndex !in list.indices) return@withLock
        val item = list.removeAt(fromIndex)
        list.add(toIndex.coerceIn(0, list.size), item)
        commitStateLocked(state.copy(phrases = list))
    }

    suspend fun restorePhrasesAtIndicesInternal(entries: List<Pair<Phrase, Int>>) = writeMutex.withLock {
        if (entries.isEmpty()) return@withLock
        val list = state.phrases.toMutableList()
        val existingIds = list.mapTo(mutableSetOf()) { it.id }
        entries
            .filter { (p, _) -> p.id.isNotBlank() && existingIds.add(p.id) }
            .sortedBy { it.second }
            .forEach { (p, idx) -> list.add(idx.coerceIn(0, list.size), p) }
        commitStateLocked(state.copy(phrases = list))
    }

    // --- VoiceRepository ---
    override suspend fun getVoices(): List<Voice> = state.voices

    override suspend fun saveVoices(list: List<Voice>) = writeMutex.withLock {
        commitStateLocked(state.copy(voices = list))
    }

    override suspend fun saveSelected(voice: Voice) = writeMutex.withLock {
        commitStateLocked(state.copy(selectedVoice = voice))
    }

    override suspend fun getSelected(): Voice? = state.selectedVoice

    // --- SaidTextRepository ---
    override suspend fun add(item: SaidText): SaidText = writeMutex.withLock {
        val nextId = item.id ?: ((state.history.mapNotNull { it.id }.maxOrNull() ?: 0) + 1)
        val saved = item.copy(id = nextId)
        commitStateLocked(state.copy(history = state.history + saved))
        saved
    }

    override suspend fun list(): List<SaidText> = state.history

    override suspend fun deleteAll() = writeMutex.withLock {
        commitStateLocked(state.copy(history = emptyList()))
    }

    override suspend fun addAll(items: List<SaidText>) = writeMutex.withLock {
        if (items.isEmpty()) return@withLock
        commitStateLocked(state.copy(history = state.history + items))
    }

    // --- CommunicationSessionDataSource ---
    override suspend fun load(): CommunicationStorageResult<CommunicationSessionSnapshot> =
        CommunicationStorageResult.Success(currentSession)

    override suspend fun save(snapshot: CommunicationSessionSnapshot): CommunicationStorageResult<Unit> = sessionWriteMutex.withLock {
        if (statePersistenceBlocked) {
            return@withLock CommunicationStorageResult.Failure(CommunicationStorageError.WriteFailed)
        }
        runCatching {
            // Persist ONLY the tiny session.json and independent currentSession field (never touches `state`)!
            writeSessionFileLocked(snapshot, syncDir = false)
            currentSession = snapshot
            sessionDirty = true
            CommunicationStorageResult.Success(Unit)
        }.getOrElse {
            CommunicationStorageResult.Failure(CommunicationStorageError.WriteFailed)
        }
    }

    // --- ConfigRepository ---
    override suspend fun getSpeechConfig(): SpeechServiceConfig? = secrets.azureSpeechConfig

    override suspend fun saveSpeechConfig(config: SpeechServiceConfig) = writeMutex.withLock {
        val trimmed = config.copy(endpoint = config.endpoint.trim(), subscriptionKey = config.subscriptionKey.trim())
        require(trimmed.endpoint.isNotEmpty() && trimmed.subscriptionKey.isNotEmpty()) { "Azure Speech endpoint and key are required" }
        commitSecretsLocked(secrets.copy(azureSpeechConfig = trimmed))
    }

    override suspend fun clearSpeechConfig() = writeMutex.withLock {
        commitSecretsLocked(secrets.copy(azureSpeechConfig = null))
    }

    override suspend fun getGoogleSpeechConfig(): GoogleSpeechConfig? = secrets.googleSpeechConfig

    override suspend fun saveGoogleSpeechConfig(config: GoogleSpeechConfig) = writeMutex.withLock {
        val trimmed = config.copy(apiKey = config.apiKey.trim())
        require(trimmed.apiKey.isNotEmpty()) { "Google Cloud API key is required" }
        commitSecretsLocked(secrets.copy(googleSpeechConfig = trimmed))
    }

    override suspend fun clearGoogleSpeechConfig() = writeMutex.withLock {
        commitSecretsLocked(secrets.copy(googleSpeechConfig = null))
    }

    override suspend fun getElevenLabsSpeechConfig(): ElevenLabsSpeechConfig? = secrets.elevenLabsSpeechConfig

    override suspend fun saveElevenLabsSpeechConfig(config: ElevenLabsSpeechConfig) = writeMutex.withLock {
        val trimmed = config.copy(apiKey = config.apiKey.trim())
        require(trimmed.apiKey.isNotEmpty()) { "ElevenLabs API key is required" }
        commitSecretsLocked(secrets.copy(elevenLabsSpeechConfig = trimmed))
    }

    override suspend fun clearElevenLabsSpeechConfig() = writeMutex.withLock {
        commitSecretsLocked(secrets.copy(elevenLabsSpeechConfig = null))
    }

    // --- FileStorage ---
    private fun resolvePrivateFile(fileName: String): Path {
        val clean = fileName.replace('\\', '/').trimStart('/').replace("..", "_").replace(':', '_')
        return filesDir / clean
    }

    /** A `file://` URL Qt can draw for media an import stored under [filesDir], or null when it is gone. */
    fun privateFileUrl(fileName: String): String? =
        resolvePrivateFile(fileName).takeIf { fileSystem.exists(it) }?.let { it.localFileUrl() }

    override suspend fun save(fileName: String, content: String) {
        try {
            val target = resolvePrivateFile(fileName)
            target.parent?.let { fileSystem.createDirectories(it) }
            fileSystem.write(target) { writeUtf8(content) }
        } catch (_: Throwable) {
            throw FileStorageWriteException()
        }
    }

    override suspend fun load(fileName: String): String? = runCatching {
        val target = resolvePrivateFile(fileName)
        if (fileSystem.exists(target)) fileSystem.read(target) { readUtf8() } else null
    }.getOrNull()

    override suspend fun saveBytes(fileName: String, content: ByteArray) {
        try {
            val target = resolvePrivateFile(fileName)
            target.parent?.let { fileSystem.createDirectories(it) }
            fileSystem.write(target) { write(content) }
        } catch (_: Throwable) {
            throw FileStorageWriteException()
        }
    }

    override suspend fun loadBytes(fileName: String): ByteArray? = runCatching {
        if (fileName.startsWith("file://")) return read(fileName)
        if (fileName.toPath().parent == mediaDir) return read(fileName.toPath().localFileUrl())
        val target = resolvePrivateFile(fileName)
        if (fileSystem.exists(target)) fileSystem.read(target) { readByteArray() } else null
    }.getOrNull()

    override suspend fun exists(fileName: String): Boolean =
        fileSystem.exists(resolvePrivateFile(fileName))

    override suspend fun delete(fileName: String) {
        runCatching {
            val target = resolvePrivateFile(fileName)
            if (fileSystem.exists(target)) fileSystem.delete(target)
        }
    }

    // --- SecureEditingCredentialStorage ---
    override val isSupported: Boolean = true

    override suspend fun read(): String? = secrets.editingAccessCredential

    override suspend fun write(value: String) = writeMutex.withLock {
        commitSecretsLocked(secrets.copy(editingAccessCredential = value))
    }

    override suspend fun delete() = writeMutex.withLock {
        commitSecretsLocked(secrets.copy(editingAccessCredential = null))
    }

    override fun secureRandomBytes(size: Int): ByteArray = platformSecureRandomBytes(size)

    // --- BackupMediaAccess ---
    override fun localImageUrl(url: String?): String? {
        val id = url?.let(::arasaacId) ?: return url
        val path = pictogramPath(id)
        return if (fileSystem.metadataOrNull(path)?.size in 1L..MAX_SYMBOL_BYTES) path.localFileUrl() else url
    }

    // Share the original single-symbol cache so a bulk retry also reuses previously picked images.
    fun pictogramPath(id: Long): Path = mediaDir / "sym-${stableHexDigest128(arasaacUrl(id))}.png"

    override suspend fun read(path: String): ByteArray? = runCatching {
        val p = fileSystem.canonicalize(path.localFilePath())
        // Imported file URLs must never cause arbitrary local files to be included in an export.
        if (path.startsWith("file://") && p.parent != fileSystem.canonicalize(mediaDir)) return null
        fileSystem.read(p) { readByteArray() }
    }.getOrNull()

    override suspend fun restore(archiveName: String, bytes: ByteArray): String {
        fileSystem.createDirectories(mediaDir)
        val safeName = archiveName.substringAfterLast('/').substringAfterLast('\\').replace(':', '_').replace("..", "_").ifBlank { "media-${Random.nextLong()}" }
        val target = mediaDir / safeName
        atomicWriteBytes(target.toString(), bytes, ownerOnly = true)
        return target.toString()
    }

    override suspend fun deleteRestored(path: String) {
        runCatching {
            val p = path.toPath()
            if (fileSystem.exists(p)) fileSystem.delete(p)
        }
    }

    // --- ShareService ---
    override fun shareAudio(filePath: String): Boolean = false

    override fun shareText(text: String): Boolean = true

    override fun shareFile(fileName: String, content: ByteArray): Boolean = runCatching {
        lastSharedBytes = content
        val dest = nextShareDestinationPath
        nextShareDestinationPath = null
        if (!dest.isNullOrBlank()) {
            atomicWriteBytes(dest, content, ownerOnly = false)
        }
        true
    }.getOrDefault(false)

    // --- Explicit repository facades avoiding getAll()/delete() signature clashes ---
    fun asPhraseRepository(): PhraseRepository = object : PhraseRepository {
        override suspend fun getAll(): List<Phrase> = allPhrases()
        override suspend fun add(phrase: Phrase): Phrase = addPhraseInternal(phrase)
        override suspend fun update(phrase: Phrase): Phrase = updatePhraseInternal(phrase)
        override suspend fun delete(id: String) = deletePhraseInternal(id)
        override suspend fun deleteAll(ids: List<String>) = deletePhrasesInternal(ids)
        override suspend fun move(fromIndex: Int, toIndex: Int) = movePhraseInternal(fromIndex, toIndex)
        override suspend fun restoreAtIndices(entries: List<Pair<Phrase, Int>>) = restorePhrasesAtIndicesInternal(entries)
    }

    fun asPronunciationRepository(): PronunciationDictionaryRepository = object : PronunciationDictionaryRepository {
        override suspend fun getAll(): List<PronunciationEntry> = allPronunciations()
        override suspend fun add(entry: PronunciationEntry) = addPronunciationInternal(entry)
        override suspend fun delete(word: String) = deletePronunciationInternal(word)
        override suspend fun clear() = clearPronunciationsInternal()
    }
}

// Qt expects file:///C:/... for a Windows drive. Keep existing Unix URLs unchanged.
internal fun Path.localFileUrl(): String =
    if (volumeLetter != null) "file:///" + toString().replace('\\', '/') else "file://$this"

internal fun String.localFilePath(): Path {
    val path = removePrefix("file://")
    return if (path.startsWith('/') && path.getOrNull(2) == ':') path.drop(1).toPath() else path.toPath()
}
