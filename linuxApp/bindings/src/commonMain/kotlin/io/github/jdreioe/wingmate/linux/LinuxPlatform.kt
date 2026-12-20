package io.github.jdreioe.wingmate.linux

import io.ktor.client.HttpClient

internal expect fun createPlatformHttpClient(): HttpClient

internal expect fun platformSecureRandomBytes(size: Int): ByteArray

internal expect fun restrictFileToOwner(path: String)

internal expect fun restrictDirectoryToOwner(path: String)

internal expect fun fsyncFile(path: String)

internal expect fun fsyncDirectory(path: String)

internal expect fun canWrite(path: String): Boolean

/** Publish without clobbering a new file, or exchange and leave the displaced file at staged. */
internal expect fun publishPackage(staged: String, target: String, replace: Boolean)

internal expect fun withStateLock(path: String, action: () -> Unit)
