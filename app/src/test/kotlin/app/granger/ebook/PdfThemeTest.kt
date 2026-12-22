package app.granger.ebook

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.granger.R
import com.github.barteksc.pdfviewer.PDFView
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.preferences.Theme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfThemeTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** What [SepiaPaper] draws [grey] as, worked out as the colour filter does. */
    private fun drawn(grey: Int): Int {
        val m = SepiaPaper.array
        fun row(r: Int) = (m[r * 5] * grey + m[r * 5 + 1] * grey + m[r * 5 + 2] * grey + m[r * 5 + 3] * 255 + m[r * 5 + 4]).roundToInt()
        return Color.argb(row(3).coerceAtMost(255), row(0), row(1), row(2))
    }

    @Test fun sepiaIsTheEbooksPaperAndInk() {
        assertThat(drawn(255)).isEqualTo(Theme.SEPIA.backgroundColor)
        assertThat(drawn(0)).isEqualTo(Theme.SEPIA.contentColor)
    }

    @Test fun aThemeIsShownOnTheViewerAlreadyThere() {
        val viewer = PDFView(context, null)
        val navigator = FrameLayout(context).apply { addView(FrameLayout(context).apply { addView(viewer) }) }
        fun night() = PDFView::class.java.getDeclaredField("nightMode").apply { isAccessible = true }.getBoolean(viewer)

        showPdfTheme(navigator, night = true, sepia = false)
        assertThat(night()).isTrue()
        assertThat(navigator.layerType).isEqualTo(View.LAYER_TYPE_NONE)

        showPdfTheme(navigator, night = false, sepia = true)
        assertThat(night()).isFalse()
        assertThat(navigator.layerType).isEqualTo(View.LAYER_TYPE_HARDWARE)

        showPdfTheme(navigator, night = false, sepia = false)
        assertThat(night()).isFalse()
        assertThat(navigator.layerType).isEqualTo(View.LAYER_TYPE_NONE)
    }

    @Test fun aPdfsSettingsOfferSepia() {
        var chosen: ReadingPrefs? = null
        compose.setContent { PdfSettingsSheet(ReadingPrefs(theme = ReadingTheme.SEPIA), onChange = { chosen = it }, onDismiss = {}) }
        compose.onNodeWithText(context.getString(R.string.ebook_theme_sepia)).assertIsSelected()
        compose.onNodeWithText(context.getString(R.string.ebook_theme_night)).performClick()
        assertThat(chosen?.theme).isEqualTo(ReadingTheme.NIGHT)
    }
}
