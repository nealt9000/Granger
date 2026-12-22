package app.granger.shell

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Cover images are untrusted bytes from inside a book. They are measured before they are decoded, rejected if absurd,
 * and decoded no larger than the rail needs. Anything that goes wrong means no cover (the letter tile shows instead).
 */
internal object RailCovers {
    /** No cover wider or taller than this is decoded at all. */
    const val MAX_SIDE = 8192

    /** A decoded cover and its file's [stamp] then: a book's new cover is written to the old one's path. */
    private class Cover(val bitmap: Bitmap, val stamp: Long)

    private val cache = object : LruCache<String, Cover>(cacheBytes(Runtime.getRuntime().maxMemory())) {
        override fun sizeOf(key: String, value: Cover): Int = value.bitmap.byteCount
    }

    /** Covers that failed to decode, with their file's stamp, so a bad one isn't retried on every recomposition. */
    private val failed = HashMap<String, Long>()

    /**
     * An eighth of the app's heap. A grid cover can take over 1 MB, so the 4 MB this used to be held less than a
     * screenful and every scroll back decoded again (GRA-127).
     */
    fun cacheBytes(maxHeap: Long): Int = (maxHeap / 8).coerceIn(MIN_CACHE_BYTES.toLong(), MAX_CACHE_BYTES.toLong()).toInt()

    /** The cover if it's decoded already: no file access, so it can be asked while composing. */
    fun cached(path: String, targetPx: Int): Bitmap? = cache.get(key(path, targetPx))?.bitmap

    /** The app is in the background: keep only a few covers. */
    fun trim() = cache.trimToSize(MIN_CACHE_BYTES)

    private fun key(path: String, targetPx: Int) = "$path@$targetPx"

    private fun stampOf(path: String): Long = File(path).let { it.lastModified() * 31 + it.length() }

    /** The largest power of two that keeps the decoded image at least [targetPx] on its shorter side. */
    fun sampleSize(width: Int, height: Int, targetPx: Int): Int {
        var sample = 1
        val shorter = minOf(width, height)
        while (shorter / (sample * 2) >= targetPx) sample *= 2
        return sample
    }

    /** Blocking; call off the main thread. Null when the file is missing, not an image, oversized or won't decode. */
    fun load(path: String, targetPx: Int): Bitmap? {
        val key = key(path, targetPx)
        val stamp = stampOf(path)
        cache.get(key)?.let { if (it.stamp == stamp) return it.bitmap }
        if (synchronized(failed) { failed[key] == stamp }) return null
        val bitmap = try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > MAX_SIDE || bounds.outHeight > MAX_SIDE) {
                null
            } else {
                val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, targetPx) }
                BitmapFactory.decodeFile(path, options)
            }
        } catch (_: Throwable) { // Includes OutOfMemoryError; a bad cover must never take the rail down.
            null
        }
        if (bitmap != null) {
            cache.put(key, Cover(bitmap, stamp))
        } else {
            cache.remove(key)
            synchronized(failed) { failed[key] = stamp }
        }
        return bitmap
    }

    private const val MIN_CACHE_BYTES = 4 * 1024 * 1024
    private const val MAX_CACHE_BYTES = 48 * 1024 * 1024
}

/** The cover at [path] sized for a [size] tile, decoded off the main thread; null while loading or if unusable. */
@Composable
internal fun rememberRailCover(path: String?, size: Dp): ImageBitmap? {
    val px = with(LocalDensity.current) { size.roundToPx() }
    // Keyed, so a new path never shows the last one's picture while it loads (Plan LB3 round 2).
    // One decoded before shows from the first frame, so scrolling back doesn't flash the letter tile.
    val cover = remember(path, px) { mutableStateOf(path?.let { RailCovers.cached(it, px) }?.asImageBitmap()) }
    LaunchedEffect(path, px) {
        val loaded = if (path == null) null else withContext(Dispatchers.IO) { RailCovers.load(path, px) }
        if (loaded !== cover.value?.asAndroidBitmap()) cover.value = loaded?.asImageBitmap()
    }
    return cover.value
}
