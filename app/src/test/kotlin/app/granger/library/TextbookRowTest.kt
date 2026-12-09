package app.granger.library

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.granger.book
import app.granger.core.library.BookFormat
import app.granger.core.library.BookOrigin
import app.granger.theme.GrangerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Plan LB3: a textbook on its shelf says how many pages it has and how far through it the reader is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TextbookRowTest {
    @get:Rule val compose = createComposeRule()

    private val algebra = book("book:kiwix:libretexts.org_en_k12/Bookshelves/Mathematics/Algebra", title = "Algebra")
        .copy(origin = BookOrigin.KIWIX, format = BookFormat.TEXTBOOK, filePath = "", sizeBytes = 204)

    @Test fun aTextbookShowsItsPagesAndProgress() {
        compose.setContent { GrangerTheme { BookRow(algebra, progress = 0.12, onClick = {}, onLongClick = {}) } }
        compose.onNodeWithText("Algebra").assertIsDisplayed()
        compose.onNodeWithText("204 pages").assertIsDisplayed()
        compose.onNodeWithText("12%").assertIsDisplayed()
    }

    @Test fun oneTextbookPageIsOnePage() {
        compose.setContent { GrangerTheme { BookRow(algebra.copy(sizeBytes = 1), progress = null, onClick = {}, onLongClick = {}) } }
        compose.onNodeWithText("1 page").assertIsDisplayed()
    }
}
