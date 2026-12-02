package app.granger.library

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.granger.core.library.CollectionRow
import app.granger.core.library.ShelfCollection
import app.granger.book
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
class LibraryScreenTest {
    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val classics = CollectionRow(
        ShelfCollection("c:gc", "Granger Classics", "literature", userCreated = false, defaultKey = "gc"), emptyList(), books = listOf(book("b")),
    )

    private fun show(ui: LibraryUi, badge: Int = 0) = compose.setContent {
        LibraryContent(
            ui, SnackbarHostState(),
            onOpenCollection = { calls += "collection:$it" },
            onSearch = { calls += "search" }, onReadiness = { calls += "readiness" }, downloadsBadge = badge,
            onDownloads = { calls += "downloads" }, onGetMore = { calls += "more" }, onImport = { calls += "import" },
            onOpenSource = { calls += "source:$it" },
            onOpenShelf = { calls += "shelf:$it" },
        )
    }

    private fun SemanticsNodeInteraction.left() = getBoundsInRoot().left

    @Test fun theHeaderIsSearchDownloadsGetMoreMore() {
        show(LibraryUi(emptyList(), emptyLibrary = false))
        val lefts = listOf("Search", "Downloads", "Get more", "More").map { compose.onNodeWithContentDescription(it).left() }
        assertThat(lefts).isInStrictOrder()
        // History is the rail's; Readiness is in the overflow, so the title fits at 360 dp.
        compose.onNodeWithContentDescription("History").assertDoesNotExist()
        compose.onNodeWithContentDescription("Outfitting").assertDoesNotExist()
        for (d in listOf("Search", "Downloads", "Get more")) compose.onNodeWithContentDescription(d).performClick()
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Outfitting").performClick()
        assertThat(calls).containsExactly("search", "downloads", "more", "readiness").inOrder()
    }

    @Test fun theDownloadsBadgeCountsWhatsComing() {
        show(LibraryUi(emptyList(), emptyLibrary = false), badge = 3)
        compose.onNodeWithText("3").assertIsDisplayed()
    }

    @Test fun eachKindOpensToItsCollections() {
        show(LibraryUi(listOf(KindRow(BOOKS_KIND, app.granger.UiText.Raw("Books"), "literature", listOf(classics))), emptyLibrary = false))
        compose.onNodeWithText("Granger Classics").performClick()
        compose.onNodeWithText("Books").performClick()
        compose.onNodeWithText("Granger Classics").assertDoesNotExist()
        assertThat(calls).containsExactly("collection:c:gc")
    }

    /** Plan U3c Decision 2: the Library is books, so an empty one offers the book sources (and Import), not packs. */
    @Test fun anEmptyLibraryOffersTheBookSources() {
        show(LibraryUi(emptyList(), emptyLibrary = true))
        compose.onNodeWithText("No books yet").assertIsDisplayed()
        compose.onNodeWithText("Books by kind").performClick()
        compose.onNodeWithText("Archive.org books").performClick()
        compose.onNodeWithText("Import your own EPUB, PDF, TXT or Markdown books").performClick()
        compose.onNodeWithText("Get packs and books →").assertDoesNotExist()
        compose.onNodeWithText(".zim", substring = true).assertDoesNotExist()
        assertThat(calls).containsExactly("source:BOOKS", "source:ARCHIVE_ORG_BOOKS", "import").inOrder()
    }

    /** Plan LB: the website's shelves under Reading now, each with its card line and count; a tap opens the shelf. */
    @Test fun theShelvesFollowTheWebsitesOrderAndOpen() {
        val cards = LibraryShelves.ALL.mapIndexed { i, def -> ShelfCard(def, packs = i + 1, bytes = 1_000_000_000L * (i + 1)) }
        show(LibraryUi(emptyList(), emptyLibrary = false, shelves = cards))
        compose.onNodeWithText("Shelves".uppercase()).assertExists()
        compose.onNodeWithText("55 packs, plus Granger's books").assertExists()
        compose.onNodeWithText("The clinic you carry.").assertIsDisplayed()
        compose.onNodeWithText("1 pack · 1.0 GB").assertExists()
        val tops = listOf("Medicine & first aid", "Science & math", "General reference").map { compose.onNodeWithText(it).getBoundsInRoot().top }
        assertThat(tops).isInStrictOrder()
        compose.onNodeWithText("Food, water & survival").performClick()
        assertThat(calls).containsExactly("shelf:food")
    }
}
