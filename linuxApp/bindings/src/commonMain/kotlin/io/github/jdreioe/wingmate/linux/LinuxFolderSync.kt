package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.application.RemoteScreenSyncUseCase
import io.github.jdreioe.wingmate.domain.obf.LinkedRemoteFileStorage
import io.github.jdreioe.wingmate.domain.obf.RemoteFileChoice
import io.github.jdreioe.wingmate.domain.obf.RemoteFileContent
import io.github.jdreioe.wingmate.domain.obf.RemoteFileMetadata
import io.github.jdreioe.wingmate.domain.obf.RemoteScreenLink
import io.github.jdreioe.wingmate.domain.obf.RemoteScreenStorage
import io.github.jdreioe.wingmate.domain.obf.RemoteStorageErrorCode
import io.github.jdreioe.wingmate.domain.obf.RemoteStorageException
import io.github.jdreioe.wingmate.domain.obf.RemoteStorageKind
import io.github.jdreioe.wingmate.domain.obf.RemoteSyncOutcome
import io.github.jdreioe.wingmate.domain.obf.RemoteWriteResult
import io.github.jdreioe.wingmate.domain.obf.SyncConnection
import io.github.jdreioe.wingmate.domain.obf.UnsupportedLinkedRemoteFileStorage
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.uuid.Uuid

private const val MAX_PACKAGE = 50L * 1024 * 1024

internal enum class FolderStatus { Disconnected, Cancelled, SignInRequired, Synced, ReadOnly, Failed, Conflict, Changed, Resolved, Deferred }

/** Qt picks the parent. Only the initial connection may create its Wingmate directory. */
internal class LinuxFolderSync(private val store: LinuxStore, private val fs: FileSystem) :
    RemoteScreenStorage, LinkedRemoteFileStorage by UnsupportedLinkedRemoteFileStorage {
    override val isSupported = true
    private lateinit var directory: Path
    private var activeLocation: String? = null
    private var readOnly = false
    private var deferred = false
    private var listed = false

    suspend fun connect(parent: String) {
        check(store.folder?.enabled != true)
        val path = parent.toPath()
        require(path.isAbsolute && '\u0000' !in parent && fs.metadata(path).isDirectory)
        val folder = fs.canonicalize(path) / SyncConnection.WINGMATE_SYNC_FOLDER_NAME
        if (!fs.exists(folder)) fs.createDirectory(folder)
        check(fs.canonicalize(folder) == folder && fs.metadata(folder).isDirectory)
        fs.list(folder)
        val previous = store.folder
        val connection = if (previous?.folderLocation == folder.toString()) previous.copy(enabled = true)
        else SyncConnection(
            id = Uuid.random().toString(),
            kind = RemoteStorageKind.LINKED_FILE,
            folderLocation = folder.toString(),
        )
        store.setFolder(connection)
    }

    suspend fun prepare(activeId: String) {
        val connection = checkNotNull(store.folder?.takeIf { it.enabled })
        directory = connection.folderLocation.toPath()
        checkDirectory()
        activeLocation = store.getBoardSet(activeId)?.remoteLink?.location
        readOnly = !canWrite(directory.toString())
        deferred = false
        listed = false
    }

    fun writable(location: String) = canWrite(directory.toString()) && canWrite(location)

    suspend fun refresh(
        sync: RemoteScreenSyncUseCase,
        activeId: String,
        providers: List<RemoteStorageKind>,
    ): FolderStatus {
        val folderEnabled = store.folder?.enabled == true
        if (folderEnabled) prepare(activeId)
        val outcomes = sync.syncAllAutomatic(force = true) { kind ->
            kind in providers || (kind == RemoteStorageKind.LINKED_FILE && folderEnabled)
        }
        return when {
            outcomes.any { it is RemoteSyncOutcome.Conflict } -> FolderStatus.Conflict
            outcomes.any { it is RemoteSyncOutcome.Error && it.code == RemoteStorageErrorCode.UNAUTHORIZED } ->
                FolderStatus.SignInRequired
            (folderEnabled && !listed) || outcomes.any {
                it is RemoteSyncOutcome.Offline || it is RemoteSyncOutcome.Error &&
                    it.code != RemoteStorageErrorCode.READ_ONLY && it.code != RemoteStorageErrorCode.UNSUPPORTED_PLATFORM
            } -> FolderStatus.Failed
            outcomes.any {
                it is RemoteSyncOutcome.ReadOnlyLocalEdits ||
                    it is RemoteSyncOutcome.Error && it.code == RemoteStorageErrorCode.READ_ONLY
            } ->
                FolderStatus.ReadOnly
            !folderEnabled && store.drives.none { it.kind in providers } -> FolderStatus.Disconnected
            folderEnabled && readOnly -> FolderStatus.ReadOnly
            folderEnabled && deferred -> FolderStatus.Deferred
            else -> FolderStatus.Synced
        }
    }

    private fun checkDirectory() {
        check(fs.canonicalize(directory) == directory && fs.metadata(directory).isDirectory)
    }

    private fun packagePath(location: String): Path {
        checkDirectory()
        val path = location.toPath()
        check(path.parent == directory && path.name.endsWith(".obz", ignoreCase = true))
        check('\u0000' !in location)
        return path
    }

    override suspend fun listFolderScreenFiles(folderLocation: String): List<RemoteFileChoice> {
        checkDirectory()
        val files = fs.list(directory).filter { it.name.endsWith(".obz", ignoreCase = true) }
        listed = true
        return files.map { RemoteFileChoice(it.toString(), it.name) }
    }

    override suspend fun createFolderScreenFile(folderLocation: String, fileName: String): RemoteFileChoice {
        check(listed)
        val path = packagePath((directory / fileName).toString())
        requireWritable(path)
        check(fs.metadataOrNull(path) == null)
        // Reserve only the name. An empty placeholder could be mistaken for a partial upload.
        return RemoteFileChoice(path.toString(), fileName)
    }

    private fun requireWritable(path: Path) {
        if (!canWrite(directory.toString()) || (fs.exists(path) && !canWrite(path.toString()))) {
            readOnly = true
            throw RemoteStorageException(RemoteStorageErrorCode.READ_ONLY, "Read-only folder or package")
        }
    }

    private fun read(path: Path): RemoteFileContent {
        val meta = fs.metadata(path)
        check(meta.isRegularFile && meta.symlinkTarget == null && checkNotNull(meta.size) in 1L..MAX_PACKAGE)
        val bytes = fs.read(path) {
            val result = readByteArray(checkNotNull(meta.size))
            check(exhausted())
            result
        }
        val after = fs.metadata(path)
        check(after.isRegularFile && after.symlinkTarget == null &&
            after.size == meta.size && after.lastModifiedAtMillis == meta.lastModifiedAtMillis)
        val hash = bytes.toByteString().sha256().hex()
        return RemoteFileContent(bytes, "sha256:$hash", hash)
    }

    override suspend fun head(link: RemoteScreenLink, secret: String?): RemoteFileMetadata {
        val path = packagePath(link.location)
        if (fs.metadataOrNull(path) == null) {
            // Retry an interrupted first publish only. A missing established file may be mid-sync.
            check(link.lastSyncedAt == null)
            return RemoteFileMetadata(null, exists = false)
        }
        val revision = read(path).revision
        if (!canWrite(link.location)) readOnly = true
        if (link.location == activeLocation && revision != link.lastSyncedRemoteRevision) {
            deferred = true
            throw RemoteStorageException(RemoteStorageErrorCode.UNSUPPORTED_PLATFORM, "Screen in use")
        }
        return RemoteFileMetadata(revision)
    }

    override suspend fun download(link: RemoteScreenLink, secret: String?): RemoteFileContent {
        val file = read(packagePath(link.location))
        // Require a complete ZIP end record before the shared importer or conflict detection.
        val bytes = file.bytes
        check((bytes.size - 22 downTo maxOf(0, bytes.size - 65557)).any { i ->
            bytes[i] == 80.toByte() && bytes[i + 1] == 75.toByte() &&
                bytes[i + 2] == 5.toByte() && bytes[i + 3] == 6.toByte() &&
                i + 22 + (bytes[i + 20].toInt() and 255) + (bytes[i + 21].toInt() and 255) * 256 == bytes.size
        })
        return file
    }

    override suspend fun upload(
        link: RemoteScreenLink,
        secret: String?,
        bytes: ByteArray,
        expectedRevision: String?,
        commitMessage: String,
    ): RemoteWriteResult {
        check(bytes.size.toLong() in 1L..MAX_PACKAGE)
        val path = packagePath(link.location)
        requireWritable(path)
        val staged = directory / ".wingmate-${Uuid.random()}.tmp"
        val hash = bytes.toByteString().sha256().hex()
        var cleanup = false
        try {
            fs.write(staged, mustCreate = true) {
                cleanup = true
                write(bytes)
            }
            fsyncFile(staged.toString())
            checkDirectory()
            requireWritable(path)
            val replace = expectedRevision != null
            val changed = if (replace) read(path).revision != expectedRevision else fs.exists(path)
            if (changed) conflict()
            publishPackage(staged.toString(), link.location, replace)
            // An uncoordinated writer can race even the final hash check. Exchange keeps its inode.
            cleanup = false
            if (replace) {
                if (runCatching { read(staged).revision }.getOrNull() != expectedRevision) {
                    if (read(path).contentHash == hash) {
                        publishPackage(staged.toString(), link.location, true)
                        cleanup = read(staged).contentHash == hash
                    }
                    conflict()
                }
                cleanup = true
            }
            fsyncDirectory(directory.toString())
            return RemoteWriteResult("sha256:$hash", hash)
        } finally {
            if (cleanup) fs.delete(staged)
        }
    }

    private fun conflict(): Nothing =
        throw RemoteStorageException(RemoteStorageErrorCode.CONFLICT, "Package changed while saving")
}
