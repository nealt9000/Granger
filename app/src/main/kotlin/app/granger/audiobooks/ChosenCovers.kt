package app.granger.audiobooks

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import app.granger.core.library.CHOSEN_COVERS
import app.granger.screens.logWarn
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The covers the user picks for audiobooks: JPEG copies under [filesDir]'s [CHOSEN_COVERS], at most [MAX_SIDE] px a
 * side, so the picked photo can later move or go. Every copy gets a new name, since covers are cached by path.
 */
class ChosenCovers(
    resolver: ContentResolver,
    filesDir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Tests pass their own: off a device, ImageDecoder can't read through a [ContentResolver]. */
    private val open: (Uri) -> ImageDecoder.Source = { ImageDecoder.createSource(resolver, it) },
) : ChosenCoverFiles {
    private val dir = File(filesDir, CHOSEN_COVERS)

    override suspend fun save(source: String): String? = withContext(io) {
        val name = UUID.randomUUID().toString()
        val part = File(dir, "$name.part")
        try {
            val image = decode(source.toUri())
            dir.mkdirs()
            val written = part.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            val out = File(dir, "$name.jpg")
            if (written && part.renameTo(out)) out.absolutePath else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logWarn("Couldn't read the picked cover", e)
            null
        } finally {
            part.delete()
        }
    }

    override suspend fun delete(path: String) {
        withContext(io) { File(path).takeIf { it.parentFile == dir }?.delete() }
    }

    /** Upright (the photo's rotation applied), sampled down, and on white where it's transparent (JPEG has no alpha). */
    private fun decode(uri: Uri): Bitmap {
        val image = ImageDecoder.decodeBitmap(open(uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = MAX_SIDE.toFloat() / maxOf(info.size.width, info.size.height)
            if (scale < 1f) {
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }
        if (!image.hasAlpha()) return image
        return createBitmap(image.width, image.height).also {
            Canvas(it).apply {
                drawColor(Color.WHITE)
                drawBitmap(image, 0f, 0f, null)
            }
        }
    }

    companion object {
        const val MAX_SIDE = 1200
    }
}
