package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.application.RemoteScreenSyncUseCase
import io.github.jdreioe.wingmate.domain.obf.*
import io.github.jdreioe.wingmate.infrastructure.*
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlin.concurrent.Volatile

/** A finished sign-in that is not saved yet. */
internal class DriveGrant(
    val kind: RemoteStorageKind,
    val secret: String,
    val identity: String,
    val folderLocation: String,
    val folderName: String,
)

/** Keep account material and provider operations on the Kotlin side of the Qt bridge. */
internal class LinuxCloudSync(
    http: HttpClient,
    configs: List<OAuthClientConfig>,
    browser: OAuthBrowser,
    private val credentials: RemoteScreenCredentialStorage,
    private val folder: LinuxFolderSync,
    private val store: LinuxStore,
) : RemoteScreenStorage {
    private val signIn = OAuthPkceSignIn(http, configs, browser)
    private val tokens = CloudDriveTokenManager(http, credentials, signIn)
    private val google = GoogleDriveRemoteScreenProvider(http, tokens)
    private val microsoft = OneDriveRemoteScreenProvider(http, tokens)
    // Listing and creating files use an account-only link in shared code. Attach the
    // stored key so a rotated refresh token survives even on a drive with no Screens.
    private val accountTokens = object : CloudDriveAccessTokens {
        override suspend fun accessToken(link: RemoteScreenLink, secret: String?, forceRefresh: Boolean): String {
            val drive = store.drives.single { it.kind == link.kind }
            return tokens.accessToken(link.copy(credentialId = drive.credentialId), secret, forceRefresh)
        }
    }
    val files = CloudDriveFileOperations(
        GoogleDriveRemoteScreenProvider(http, accountTokens),
        OneDriveRemoteScreenProvider(http, accountTokens),
    )
    val providers = configs.map { it.kind }
    var activeId = ""
    var deferred = false

    @Volatile private var authorization: Job? = null

    fun cancel() {
        authorization?.cancel()
    }

    /** Waits for the person to finish in their browser, so never call it while holding a lock. Null when cancelled. */
    suspend fun signIn(kind: RemoteStorageKind, checkAccess: suspend () -> Unit): DriveGrant? {
        require(kind in providers && credentials.isSupported)
        return try {
            coroutineScope {
                authorization = coroutineContext.job
                val secret = signIn.signIn(kind) ?: return@coroutineScope null
                checkAccess()
                // Validate the new grant independently of any saved credentials.
                val folder = when (kind) {
                    RemoteStorageKind.GOOGLE_DRIVE -> google.ensureWingmateFolder(secret)
                    RemoteStorageKind.ONEDRIVE -> microsoft.ensureWingmateFolder(secret)
                    else -> error("Unsupported drive")
                }
                // Graph folder paths are identical across accounts.
                val identity = if (kind == RemoteStorageKind.ONEDRIVE) microsoft.driveId(secret) else folder.location
                checkAccess()
                DriveGrant(kind, secret, identity, folder.location, folder.displayName)
            }
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            authorization = null
        }
    }

    suspend fun connect(sync: RemoteScreenSyncUseCase, grant: DriveGrant) {
        val current = store.drives.singleOrNull { it.kind == grant.kind }
        if (current == null) {
            sync.addCloudConnection(grant.kind, grant.secret, grant.identity, grant.folderLocation, grant.folderName)
        } else {
            check(current.accountLabel == grant.identity)
            credentials.write(checkNotNull(current.credentialId), grant.secret)
        }
    }

    private fun storage(link: RemoteScreenLink): RemoteScreenStorage {
        if (link.kind == RemoteStorageKind.LINKED_FILE) return folder
        check(link.kind in providers && store.drives.any { it.kind == link.kind && it.credentialId == link.credentialId })
        return if (link.kind == RemoteStorageKind.GOOGLE_DRIVE) google else microsoft
    }

    override suspend fun head(link: RemoteScreenLink, secret: String?): RemoteFileMetadata {
        val meta = storage(link).head(link, secret)
        if (link.kind.isCloudDrive && link.lastSyncedAt != null) {
            // A hidden or unshared file can also return 404. Never infer a local deletion.
            if (!meta.exists) throw RemoteStorageException(RemoteStorageErrorCode.NOT_FOUND, "Screen unavailable")
            if (meta.revision != link.lastSyncedRemoteRevision && store.getBoardSet(activeId)?.remoteLink == link) {
                deferred = true
                throw RemoteStorageException(RemoteStorageErrorCode.UNSUPPORTED_PLATFORM, "Screen in use")
            }
        }
        return meta
    }

    override suspend fun download(link: RemoteScreenLink, secret: String?) = storage(link).download(link, secret)

    override suspend fun upload(
        link: RemoteScreenLink, secret: String?, bytes: ByteArray, expectedRevision: String?, commitMessage: String,
    ) = storage(link).upload(link, secret, bytes, expectedRevision, commitMessage)
}
