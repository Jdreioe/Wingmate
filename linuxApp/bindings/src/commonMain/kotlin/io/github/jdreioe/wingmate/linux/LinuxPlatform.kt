package io.github.jdreioe.wingmate.linux

import io.ktor.client.HttpClient

internal expect fun createPlatformHttpClient(): HttpClient

internal expect fun platformSecureRandomBytes(size: Int): ByteArray

internal expect fun restrictFileToOwner(path: String)

internal expect fun restrictDirectoryToOwner(path: String)

internal expect fun fsyncFile(path: String)

internal expect fun fsyncDirectory(path: String)
