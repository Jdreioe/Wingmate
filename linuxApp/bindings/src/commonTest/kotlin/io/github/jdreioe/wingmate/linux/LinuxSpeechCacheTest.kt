package io.github.jdreioe.wingmate.linux

import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinuxSpeechCacheTest {
    /** Refuses to delete [locked], like a file another process made read-only. */
    private class LockedFileSystem(var locked: Path? = null) : ForwardingFileSystem(SYSTEM) {
        override fun delete(path: Path, mustExist: Boolean) {
            if (path == locked) throw IOException("Synthetic permission failure")
            super.delete(path, mustExist)
        }
    }

    private fun tempDir(): Path =
        (FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "wingmate-speech-cache-${Random.nextLong().toString().replace('-', '0')}")
            .also { FileSystem.SYSTEM.createDirectories(it) }

    @Test
    fun clearReportsFilesItCouldNotRemoveAndMeasuresWhatRemains() = runTest {
        val dir = tempDir()
        val fs = LockedFileSystem()
        val cache = LinuxSpeechCache(dir, fs, limit = { SpeechCacheLimit.Mb100 }, isPlaybackActive = { false })
        try {
            val stuck = cache.pathFor("azure", "Synthetic stuck", "mp3")
            cache.store(stuck, ByteArray(300))
            cache.store(cache.pathFor("azure", "Synthetic free", "mp3"), ByteArray(200))
            fs.locked = stuck

            val result = cache.clear()
            assertEquals(1, result.removedFiles)
            assertEquals(200L, result.freedBytes)
            assertEquals(1, result.failedFiles)
            assertEquals(0, result.inUseFiles)
            assertEquals(LinuxSpeechCacheDto(300L, 1, SpeechCacheLimit.Mb100), result.remaining)

            fs.locked = null
            assertEquals(0, cache.clear().remaining.fileCount)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun turningCachingOffKeepsExistingAudioButDropsFinishedOneOffFiles() = runTest {
        val dir = tempDir()
        var playing = true
        val cache = LinuxSpeechCache(dir, FileSystem.SYSTEM, limit = { SpeechCacheLimit.Off }, isPlaybackActive = { playing })
        try {
            val kept = cache.pathFor("google", "Synthetic kept", "mp3")
            cache.store(kept, ByteArray(10))
            val first = cache.ephemeralPathFor("google", "mp3", requestId = 1)
            cache.store(first, ByteArray(10))
            assertFalse(cache.keepsNewSpeech())

            // A one-off file still playing survives the next request; once playback ends it is dropped.
            cache.beginRequest()
            val second = cache.ephemeralPathFor("google", "mp3", requestId = 2)
            cache.store(second, ByteArray(10))
            assertTrue(FileSystem.SYSTEM.exists(first))
            playing = false
            cache.beginRequest()
            cache.prune()
            assertFalse(FileSystem.SYSTEM.exists(first))
            assertFalse(FileSystem.SYSTEM.exists(second))
            assertTrue(FileSystem.SYSTEM.exists(kept))
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }
}
