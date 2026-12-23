package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.PersistenceError
import io.github.jdreioe.wingmate.domain.PersistenceException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.IOException
import okio.Path
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

/**
 * One JSON value in a file, for data that can outgrow NSUserDefaults: iOS refuses to store more
 * than 4 MB there, and everything in it is then lost at the next launch. A value saved by an older
 * version is moved from [legacy] on first use. Malformed files are kept, never treated as absent.
 */
internal class IosJsonFileStore<T : Any>(
    private val file: Path,
    private val encode: (T) -> String,
    private val decode: (String) -> T,
    private val legacy: IosPreferencesJsonStore<T>,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    private val mutex = Mutex()
    private var migrated = false
    private var cached: T? = null

    suspend fun read(defaultValue: () -> T): T = withContext(Dispatchers.Default) {
        mutex.withLock { readLocked() ?: defaultValue() }
    }

    suspend fun update(defaultValue: () -> T, transform: (T) -> T): T = withContext(Dispatchers.Default) {
        mutex.withLock {
            transform(readLocked() ?: defaultValue()).also { writeLocked(it) }
        }
    }

    private suspend fun readLocked(): T? {
        if (!migrated) {
            // Written before it is removed: if the removal fails, the copy is simply redone.
            legacy.readNullable()?.let { value ->
                writeLocked(value)
                legacy.remove()
            }
            migrated = true
        }
        cached?.let { return it }
        val raw = try {
            if (!fileSystem.exists(file)) return null
            fileSystem.read(file) { readUtf8() }
        } catch (error: IOException) {
            throw PersistenceException(PersistenceError.Io, error)
        }
        return try {
            decode(raw).also { cached = it }
        } catch (error: Exception) {
            throw PersistenceException(PersistenceError.CorruptOrUnsupported, error)
        }
    }

    private fun writeLocked(value: T) {
        try {
            val directory = checkNotNull(file.parent)
            val temporary = directory / "${file.name}.tmp"
            fileSystem.createDirectories(directory)
            fileSystem.write(temporary) { writeUtf8(encode(value)) }
            fileSystem.atomicMove(temporary, file)
        } catch (error: Exception) {
            throw PersistenceException(PersistenceError.Io, error)
        }
        cached = value
    }
}

@OptIn(ExperimentalForeignApi::class)
internal fun applicationSupportDirectory(): String {
    val urls = NSFileManager.defaultManager.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask)
    return checkNotNull((urls.firstOrNull() as? NSURL)?.path) { "Application Support is unavailable" }
}
