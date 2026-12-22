package app.granger.ebook

import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import com.github.barteksc.pdfviewer.PDFView
import org.readium.r2.navigator.preferences.Theme

/**
 * Draws the PDF in [navigator], the navigator fragment's view, in the reader's theme, without laying it out again:
 * the place and the zoom stay. [night] is the viewer's own inversion; [sepia] is a filter over the whole view, so the
 * space around the pages is tinted with them. A viewer still to be made takes Night from [BookNavigator.Pdf.night].
 */
fun showPdfTheme(navigator: View, night: Boolean, sepia: Boolean) {
    navigator.pdfView()?.run {
        setNightMode(night)
        invalidate()
    }
    if (sepia) {
        navigator.setLayerType(View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(SepiaPaper) })
    } else {
        navigator.setLayerType(View.LAYER_TYPE_NONE, null)
    }
}

/** White becomes the e-books' Sepia page and black its ink (Readium's own, as [toEpub] uses); the rest falls between. */
internal val SepiaPaper: ColorMatrix = run {
    val paper = Theme.SEPIA.backgroundColor
    val ink = Theme.SEPIA.contentColor
    fun scale(channel: (Int) -> Int) = (channel(paper) - channel(ink)) / 255f
    ColorMatrix(
        floatArrayOf(
            scale(Color::red), 0f, 0f, 0f, Color.red(ink).toFloat(),
            0f, scale(Color::green), 0f, 0f, Color.green(ink).toFloat(),
            0f, 0f, scale(Color::blue), 0f, Color.blue(ink).toFloat(),
            0f, 0f, 0f, 1f, 0f,
        ),
    )
}

private fun View.pdfView(): PDFView? = when (this) {
    is PDFView -> this
    is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).pdfView() }
    else -> null
}
