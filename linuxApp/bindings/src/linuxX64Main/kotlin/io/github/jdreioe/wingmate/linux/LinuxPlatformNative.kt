@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.jdreioe.wingmate.linux

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.curl.Curl
import io.ktor.client.engine.curl.CurlClientEngineConfig
import io.ktor.client.engine.engines
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.InternalAPI
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.serialization.json.Json
import platform.posix.O_RDONLY
import platform.posix.R_OK
import platform.posix.access
import platform.posix.chmod
import platform.posix.close
import platform.posix.fsync
import platform.posix.getenv
import platform.posix.open
import platform.posix.read
import kotlin.concurrent.Volatile
import kotlin.random.Random

private val LINUX_CA_BUNDLE_CANDIDATES = listOf(
    "/etc/ssl/certs/ca-certificates.crt", // Debian / Ubuntu / Gentoo / Arch
    "/etc/ssl/ca-bundle.pem",             // openSUSE / SUSE
    "/etc/pki/tls/certs/ca-bundle.crt",   // Fedora / RHEL / CentOS / Rocky
    "/etc/ssl/cert.pem",                  // Alpine / Void / Arch
    "/etc/pki/ca-trust/extracted/pem/tls-ca-bundle.pem",
    "/var/lib/ca-certificates/ca-bundle.pem",
)

private val LINUX_CA_DIR_CANDIDATES = listOf(
    "/etc/ssl/certs",
    "/etc/pki/tls/certs",
)

private fun isReadablePath(path: String?): Boolean =
    !path.isNullOrBlank() && access(path, R_OK) == 0

internal fun resolveLinuxCaBundlePath(): String? {
    val envBundle = getenv("CURL_CA_BUNDLE")?.toKString()
        ?: getenv("SSL_CERT_FILE")?.toKString()
    if (isReadablePath(envBundle)) return envBundle
    return LINUX_CA_BUNDLE_CANDIDATES.firstOrNull { isReadablePath(it) }
}

internal fun resolveLinuxCaDirectoryPath(): String? {
    val envDir = getenv("SSL_CERT_DIR")?.toKString()
    if (isReadablePath(envDir)) return envDir
    return LINUX_CA_DIR_CANDIDATES.firstOrNull { isReadablePath(it) }
}

/**
 * Wraps Ktor's [Curl] engine to automatically configure the host distribution's
 * system CA bundle/directory so HTTPS works on openSUSE, Fedora/RHEL, Alpine,
 * Arch, and Debian/Ubuntu alike (instead of failing on Debian-only defaults).
 */
internal object LinuxCaAwareCurl : HttpClientEngineFactory<CurlClientEngineConfig> {
    override fun create(block: CurlClientEngineConfig.() -> Unit): HttpClientEngine =
        Curl.create {
            val detectedBundle = resolveLinuxCaBundlePath()
            val detectedDir = resolveLinuxCaDirectoryPath()
            if (detectedBundle != null) caInfo = detectedBundle
            if (detectedDir != null) caPath = detectedDir
            block()
        }
}

@Volatile
private var linuxCurlRegistered = false

@OptIn(InternalAPI::class)
internal fun ensureLinuxCaAwareCurlRegistered() {
    if (linuxCurlRegistered) return
    linuxCurlRegistered = true
    engines.append(LinuxCaAwareCurl, priority = 100.0)
}

@OptIn(ExperimentalStdlibApi::class)
@EagerInitialization
@Suppress("unused", "DEPRECATION")
private val linuxCaAwareCurlInitHook: Unit = ensureLinuxCaAwareCurlRegistered()

internal actual fun createPlatformHttpClient(): HttpClient {
    ensureLinuxCaAwareCurlRegistered()
    return HttpClient(LinuxCaAwareCurl) {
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
}

internal actual fun platformSecureRandomBytes(size: Int): ByteArray {
    val result = ByteArray(size)
    val fd = open("/dev/urandom", O_RDONLY)
    if (fd >= 0) {
        try {
            result.usePinned { pinned ->
                var offset = 0
                while (offset < size) {
                    val got = read(fd, pinned.addressOf(offset), (size - offset).toULong()).toInt()
                    if (got <= 0) break
                    offset += got
                }
            }
            return result
        } finally {
            close(fd)
        }
    }
    return Random.nextBytes(size)
}

internal actual fun restrictFileToOwner(path: String) {
    chmod(path, 0b110_000_000u) // 0600
}

internal actual fun restrictDirectoryToOwner(path: String) {
    chmod(path, 0b111_000_000u) // 0700
}

internal actual fun fsyncFile(path: String) {
    val fd = open(path, O_RDONLY)
    if (fd >= 0) {
        try {
            fsync(fd)
        } finally {
            close(fd)
        }
    }
}

internal actual fun fsyncDirectory(path: String) {
    val fd = open(path, O_RDONLY)
    if (fd >= 0) {
        try {
            fsync(fd)
        } finally {
            close(fd)
        }
    }
}

internal actual fun canWrite(path: String) = access(path, platform.posix.W_OK) == 0

internal actual fun publishPackage(staged: String, target: String, replace: Boolean) {
    // renameat2 with RENAME_EXCHANGE or RENAME_NOREPLACE. Fail closed on unsupported mounts.
    val flags = if (replace) 2 else 1
    val cwd = -100 // AT_FDCWD
    memScoped {
        check(platform.posix.syscall(
            platform.linux.SYS_renameat2.toLong(), cwd, staged.cstr.ptr, cwd, target.cstr.ptr, flags,
        ) == 0L)
    }
}

internal actual fun withStateLock(path: String, action: () -> Unit) {
    val fd = open(path, platform.posix.O_CREAT or platform.posix.O_RDWR, 384)
    check(fd >= 0)
    try {
        check(platform.posix.lockf(fd, platform.posix.F_LOCK, 0) == 0)
        action()
    } finally {
        close(fd)
    }
}
