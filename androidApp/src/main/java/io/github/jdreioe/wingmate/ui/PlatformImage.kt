package io.github.jdreioe.wingmate.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** Decodes image bytes, or returns null when they are not a supported image. */
fun ByteArray.toComposeImageBitmap(): ImageBitmap? =
    BitmapFactory.decodeByteArray(this, 0, size)?.asImageBitmap()

/**
 * Decodes image bytes no larger than about [maxPixels] on their longest side, so a
 * full-size photo does not cost tens of megabytes. Returns null for unsupported data.
 */
fun ByteArray.decodeSampledBitmap(maxPixels: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(this, 0, size, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxPixels || bounds.outHeight / (sample * 2) >= maxPixels) sample *= 2
    return BitmapFactory.decodeByteArray(this, 0, size, BitmapFactory.Options().apply { inSampleSize = sample })
}

/**
 * Process-wide memory cache for decoded symbol [ImageBitmap]s so large symbol-heavy Pages
 * do not re-decode PNGs on the UI thread when switching or reopening Pages.
 */
internal object ObfBitmapCache {
    const val BUTTON_SYMBOL_MAX_PIXELS = 256

    private val maxBytes: Int = (Runtime.getRuntime().maxMemory() / 8L)
        .coerceIn(8L * 1024L * 1024L, 32L * 1024L * 1024L)
        .toInt()

    private val cache = object : LruCache<String, ImageBitmap>(maxBytes) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }

    fun get(key: String): ImageBitmap? = cache.get(key)

    fun put(key: String, bitmap: ImageBitmap) {
        cache.put(key, bitmap)
    }

    fun decodeAndCache(
        key: String,
        bytes: ByteArray,
        maxPixels: Int = BUTTON_SYMBOL_MAX_PIXELS,
    ): ImageBitmap? {
        cache.get(key)?.let { return it }
        val decoded = bytes.decodeSampledBitmap(maxPixels)?.asImageBitmap() ?: return null
        cache.put(key, decoded)
        return decoded
    }

    /**
     * O(1) content fingerprint sampling up to 24 bytes (start, middle, end) plus size,
     * safe to call on the UI thread to distinguish images that share a relative path.
     */
    fun fastBytesFingerprint(bytes: ByteArray): Long {
        val len = bytes.size
        var hash = len.toLong() * 0x9E3779B97F4A7C15UL.toLong()
        if (len == 0) return hash
        val startEnd = minOf(8, len)
        for (i in 0 until startEnd) {
            hash = hash * 31L + bytes[i].toLong()
        }
        if (len > 16) {
            val midStart = (len / 2) - 4
            for (i in midStart until midStart + 8) {
                hash = hash * 31L + bytes[i].toLong()
            }
        }
        val tailStart = maxOf(startEnd, len - 8)
        for (i in tailStart until len) {
            hash = hash * 31L + bytes[i].toLong()
        }
        return hash
    }

    fun clear() {
        cache.evictAll()
    }
}
