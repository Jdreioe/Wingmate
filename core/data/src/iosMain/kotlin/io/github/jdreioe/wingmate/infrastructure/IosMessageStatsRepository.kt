package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.MessageStatsRepository
import kotlinx.cinterop.ExperimentalForeignApi
import okio.FileSystem
import okio.IOException
import okio.Path.Companion.toPath
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileProtectionComplete
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey

/** Files here are unreadable while the device is locked, and stay out of iCloud and computer backups. */
@OptIn(ExperimentalForeignApi::class)
fun iosMessageStatsRepository(): MessageStatsRepository = JsonLinesMessageStatsRepository(
    fileSystem = FileSystem.SYSTEM,
    directory = applicationSupportDirectory().toPath() / "MessageStats",
    prepareDirectory = { directory ->
        val path = directory.toString()
        val manager = NSFileManager.defaultManager
        if (!manager.fileExistsAtPath(path)) {
            // New files take over the protection of the directory they are created in.
            val created = manager.createDirectoryAtPath(
                path = path,
                withIntermediateDirectories = true,
                attributes = mapOf<Any?, Any?>(NSFileProtectionKey to NSFileProtectionComplete),
                error = null,
            )
            val excluded = NSURL.fileURLWithPath(path, isDirectory = true)
                .setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
            if (!created || !excluded) throw IOException("Stats directory could not be prepared")
        }
    },
)
