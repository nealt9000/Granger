package app.granger.library

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import app.granger.book
import app.granger.core.library.BookFormat
import app.granger.core.library.BookOrigin
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Plan LB3 round 2 (Neal's Pixel, 2026-12-10): Library's Continue showed the newest textbook with another item's
 * picture. A cover is kept per book: a slot that moves on to another book never keeps the last one's cover.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BookCoverTest {
    @get:Rule val compose = createComposeRule()

    private val novel = book("book:import:novel", title = "A Novel").copy(coverPath = "/covers/novel.jpg")
    private val gutenberg = book("book:gutenberg:gutenberg_en_all/84", title = "Frankenstein").copy(origin = BookOrigin.GUTENBERG, coverPath = null)
    private val algebra = book("book:kiwix:libretexts.org_en_k12/Bookshelves/Mathematics/Algebra", title = "Algebra")
        .copy(origin = BookOrigin.KIWIX, format = BookFormat.TEXTBOOK, filePath = "", sizeBytes = 204, coverPath = null)

    @Test fun aTextbookInASlotThatShowedACoveredBookHasNoCover() {
        var shown by mutableStateOf(novel)
        var path: String? = "unset"
        compose.setContent {
            CompositionLocalProvider(LocalPackCovers provides { b -> if (b.id == gutenberg.id) "/covers/84.jpg" else null }) {
                path = rememberCoverPath(shown)
            }
        }
        compose.waitForIdle()
        assertThat(path).isEqualTo("/covers/novel.jpg")
        shown = algebra
        compose.waitForIdle()
        assertThat(path).isNull()
        // A book whose cover comes from its pack gets its own, and the textbook after it none again.
        shown = gutenberg
        // Its pack cover is read off the main thread: wait for it.
        repeat(100) {
            if (path == "/covers/84.jpg") return@repeat
            Thread.sleep(20)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.waitForIdle()
        }
        assertThat(path).isEqualTo("/covers/84.jpg")
        shown = algebra
        compose.waitForIdle()
        assertThat(path).isNull()
    }
}
