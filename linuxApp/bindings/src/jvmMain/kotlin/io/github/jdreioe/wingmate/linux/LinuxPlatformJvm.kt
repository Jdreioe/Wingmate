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
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom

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

internal actual fun restrictFileToOwner(path: String) {
    val file = File(path)
    if (!file.exists()) return
    file.setReadable(false, false)
    file.setWritable(false, false)
    file.setExecutable(false, false)
    file.setReadable(true, true)
    file.setWritable(true, true)
}

internal actual fun restrictDirectoryToOwner(path: String) {
    val dir = File(path)
    if (!dir.exists()) return
    // One chmod like Linux; toggling bits briefly locks the owner out of the profile folder.
    Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwx------"))
}

internal actual fun fsyncFile(path: String) {
    runCatching {
        RandomAccessFile(path, "r").use { raf -> raf.fd.sync() }
    }
}

internal actual fun fsyncDirectory(path: String) {
    // Directory fsync is POSIX-specific; no-op on JVM test target
}

internal actual fun canWrite(path: String) = File(path).canWrite()

// JVM test host has no renameat2. Keep the previous inode for the same verification as Linux.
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
