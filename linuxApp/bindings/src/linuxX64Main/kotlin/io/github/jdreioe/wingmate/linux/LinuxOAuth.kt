@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.domain.obf.RemoteScreenCredentialStorage
import io.github.jdreioe.wingmate.infrastructure.*
import kotlinx.cinterop.*
import kotlinx.coroutines.delay
import platform.posix.*
import wingmate.cloud.drive_secret
import wingmate.cloud.loopback
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.seconds

internal object SecretService : RemoteScreenCredentialStorage {
    override val isSupported = true

    private fun entry(id: String, value: String? = null, remove: Boolean = false): String? {
        val result = drive_secret(id, value, if (remove) 1 else 0) ?: return null
        return try { result.toKString() } finally { free(result) }
    }

    override suspend fun read(credentialId: String) = entry(credentialId)
    override suspend fun write(credentialId: String, secret: String) {
        check(entry(credentialId, secret) != null)
    }
    override suspend fun delete(credentialId: String) {
        check(entry(credentialId, remove = true) != null)
    }
}

internal fun desktopClients() = buildList {
    val redirect = "http://127.0.0.1:{port}/"
    if (GOOGLE_DESKTOP_CLIENT_ID.isNotBlank() && GOOGLE_DESKTOP_CLIENT_SECRET.isNotBlank()) {
        val google = CloudDriveOAuth.google(GOOGLE_DESKTOP_CLIENT_ID, redirect, GOOGLE_DESKTOP_CLIENT_SECRET)
        add(google.copy(extraAuthorizeParameters = google.extraAuthorizeParameters + ("prompt" to "consent")))
    }
    if (MICROSOFT_CLIENT_ID.isNotBlank()) add(CloudDriveOAuth.microsoft(MICROSOFT_CLIENT_ID, redirect))
}

/** A fresh IPv4 loopback listener per PKCE request. No callback data enters Qt. */
internal class LinuxOAuthBrowser : OAuthBrowser {
    override suspend fun authorize(redirectUriTemplate: String, authorizeUrlFor: (String) -> String): OAuthRedirect? {
        val port = nativeHeap.alloc<IntVar>()
        val server = loopback(port.ptr)
        val redirect = redirectUriTemplate.replace("{port}", port.value.toString())
        nativeHeap.free(port.ptr)
        check(server >= 0)
        try {
            val url = authorizeUrlFor(redirect)
            check('\'' !in url)
            check(access("/usr/bin/xdg-open", X_OK) == 0)
            check(system("/usr/bin/xdg-open '$url' >/dev/null 2>&1 &") == 0)
            val start = TimeSource.Monotonic.markNow()
            while (start.elapsedNow() < 180.seconds) {
                val client = accept(server, null, null)
                if (client < 0) {
                    delay(100)
                    continue
                }
                val path = try { callback(client) } finally { close(client) }
                if (path != null) return OAuthRedirect(redirect, redirect + path.drop(1))
            }
            return null
        } finally {
            close(server)
        }
    }

    private suspend fun callback(client: Int): String? {
        val input = ByteArray(16384)
        var size = 0
        repeat(40) {
            if (size == input.size) return null
            val n = input.usePinned {
                recv(client, it.addressOf(size), (input.size - size).toULong(), MSG_DONTWAIT).toInt()
            }
            if (n == 0) return null
            if (n < 0) {
                delay(50)
                return@repeat
            }
            size += n
            val request = input.decodeToString(0, size)
            if ("\r\n\r\n" !in request) return@repeat
            if (!request.startsWith("GET /?")) return null
            val response = "HTTP/1.1 200 OK\r\nCache-Control: no-store\r\nContent-Type: text/plain\r\nConnection: close\r\n\r\nReturn to Wingmate."
            memScoped { send(client, response.cstr.ptr, response.length.toULong(), MSG_NOSIGNAL) }
            return request.substringAfter("GET ").substringBefore(' ')
        }
        return null
    }
}
