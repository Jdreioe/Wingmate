package io.github.jdreioe.wingmate.linux

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private val stateLocks = ConcurrentHashMap<String, ReentrantLock>()

private val secureRandom = SecureRandom()

internal actual fun createPlatformHttpClient(): HttpClient = HttpClient(OkHttp) {
    followRedirects = false
    install(HttpTimeout) {
        connectTimeoutMillis = 3_000
        requestTimeoutMillis = 10_000
        socketTimeoutMillis = 10_000
    }
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true })
    }
}

internal actual fun platformSecureRandomBytes(size: Int): ByteArray =
    ByteArray(size).also(secureRandom::nextBytes)

// Fail closed if a Windows volume cannot enforce a private profile.
private fun restrictWindowsAccess(file: File) {
    val path = file.toPath()
    val view = checkNotNull(Files.getFileAttributeView(path, AclFileAttributeView::class.java))
    val owner = path.fileSystem.userPrincipalLookupService.lookupPrincipalByName(System.getProperty("user.name"))
    val entry = AclEntry.newBuilder()
        .setPrincipal(owner)
        .setType(AclEntryType.ALLOW)
        .setPermissions(AclEntryPermission.entries.toSet())
    if (file.isDirectory) entry.setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT)
    view.acl = listOf(entry.build())
}

internal actual fun restrictFileToOwner(path: String) {
    val file = File(path)
    if (!file.exists()) return
    if (File.separatorChar == '\\') return restrictWindowsAccess(file)
    file.setReadable(false, false)
    file.setWritable(false, false)
    file.setExecutable(false, false)
    file.setReadable(true, true)
    file.setWritable(true, true)
}

internal actual fun restrictDirectoryToOwner(path: String) {
    val dir = File(path)
    if (!dir.exists()) return
    if (File.separatorChar == '\\') return restrictWindowsAccess(dir)
    // One chmod like Linux; toggling bits briefly locks the owner out of the profile folder.
    Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwx------"))
}

internal actual fun fsyncFile(path: String) {
    RandomAccessFile(path, "rw").use { it.fd.sync() }
}

internal actual fun fsyncDirectory(path: String) {
    // Directory fsync is POSIX-specific; no-op on JVM test target
}

internal actual fun canWrite(path: String) = File(path).canWrite()

// The JVM has no renameat2. Keep the previous inode for the same verification as Linux.
internal actual fun publishPackage(staged: String, target: String, replace: Boolean) {
    val source = File(staged).toPath()
    val destination = File(target).toPath()
    if (!replace) {
        java.nio.file.Files.createLink(destination, source)
        java.nio.file.Files.delete(source)
        return
    }
    val previous = source.resolveSibling("${source.fileName}.previous")
    java.nio.file.Files.createLink(previous, destination)
    java.nio.file.Files.move(source, destination, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    java.nio.file.Files.move(previous, source)
}

internal actual fun withStateLock(path: String, action: () -> Unit) {
    val canonical = File(path).canonicalPath
    val inProcess = stateLocks.computeIfAbsent(canonical) { ReentrantLock() }
    inProcess.withLock {
        RandomAccessFile(path, "rw").use { file ->
            file.channel.lock().use { action() }
        }
    }
}
