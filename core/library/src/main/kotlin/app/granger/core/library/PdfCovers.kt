package app.granger.core.library

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs

/**
 * The platform's renderer: a cover shouldn't need the reader's engine, and this one is always there. A scan often opens
 * on a blank flyleaf, so the cover is the first page with something on it, among the first [PAGES_TRIED].
 */
object PlatformPdfCovers : PdfCovers {
    override fun firstPage(path: String, heightPx: Int): ByteArray? = try {
        ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                coverPage(renderer.pageCount, render = { renderer.render(it, heightPx) }, isBlank = { it.isBlank() }, drop = Bitmap::recycle)
                    ?.let { bitmap ->
                        ByteArrayOutputStream().use { out ->
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                            bitmap.recycle()
                            out.toByteArray()
                        }
                    }
            }
        }
    } catch (_: Exception) {
        // A PDF the platform renderer rejects (some it can't parse that PDFium can) just has no cover.
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun PdfRenderer.render(index: Int, heightPx: Int): Bitmap = openPage(index).use { page ->
        val width = (heightPx.toFloat() * page.width / page.height).toInt().coerceIn(1, heightPx * 2)
        val bitmap = Bitmap.createBitmap(width, heightPx, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        bitmap
    }

    private fun Bitmap.isBlank(): Boolean =
        isBlankPage(IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }, width)
}

/** How many pages in from the front a cover is looked for. */
internal const val PAGES_TRIED = 5

/**
 * The rendered page to use as a cover: the first of the first [PAGES_TRIED] that isn't blank, or page 1 when they all are;
 * null for a PDF with no pages. Pages passed over are given to [drop]. A later page that won't render ends the search.
 */
internal fun <T : Any> coverPage(pageCount: Int, render: (Int) -> T, isBlank: (T) -> Boolean, drop: (T) -> Unit): T? {
    if (pageCount == 0) return null
    val first = render(0)
    if (!isBlank(first)) return first
    for (index in 1 until minOf(PAGES_TRIED, pageCount)) {
        val page = try {
            render(index)
        } catch (_: Exception) {
            break
        } catch (_: OutOfMemoryError) {
            break
        }
        if (!isBlank(page)) {
            drop(first)
            return page
        }
        drop(page)
    }
    return first
}

/** A page is blank when less than this share of it is marked. Over 1,900 pages of real manuals, blank ones came to 0.00002 at most and the barest title page to 0.006. */
private const val MARKED_SHARE = 0.001f

/** How far from the paper's own tone (0-255) a pixel must be to count as a mark: more than a scan's grain. */
private const val MARK_CONTRAST = 40

/**
 * Whether a rendered page ([pixels], ARGB, [width] across) has nothing on it: hardly a pixel stands out from the
 * commonest tone, white or a scan's grey. The outer tenth on each side isn't looked at, where scans have dark edges.
 */
internal fun isBlankPage(pixels: IntArray, width: Int): Boolean {
    val height = pixels.size / width
    val tones = IntArray(pixels.size) { i ->
        val p = pixels[i]
        (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
    }
    val rows = height / 10 until height - height / 10
    val columns = width / 10 until width - width / 10
    val bins = IntArray(16)
    for (y in rows) for (x in columns) bins[tones[y * width + x] / 16]++
    val paper = bins.indices.maxBy { bins[it] } * 16 + 8
    var marked = 0
    for (y in rows) for (x in columns) if (abs(tones[y * width + x] - paper) > MARK_CONTRAST) marked++
    return marked < MARKED_SHARE * rows.count() * columns.count()
}
