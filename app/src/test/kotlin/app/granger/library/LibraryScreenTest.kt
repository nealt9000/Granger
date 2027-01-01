package app.granger.library

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithTag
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

    private fun show(ui: LibraryUi, badge: Int = 0, preparing: app.granger.core.library.BookVectorsProgress = app.granger.core.library.BookVectorsProgress()) = compose.setContent {
        LibraryContent(
            ui, SnackbarHostState(),
            onOpenCollection = { calls += "collection:$it" },
            onSearch = { calls += "search" }, onReadiness = { calls += "readiness" }, downloadsBadge = badge,
            onDownloads = { calls += "downloads" }, onGetMore = { calls += "more" }, onImport = { calls += "import" },
            onOpenSource = { calls += "source:$it" },
            onOpenShelf = { calls += "shelf:$it" },
            onSide = { calls += "side:$it" },
            onOpenPhoneShelf = { calls += "phone:$it" },
            preparing = preparing,
            onOpenPage = { calls += "page:${it.packId}/${it.path}" },
            onOpenPack = { calls += "pack:$it" },
            onOpenBook = { calls += "book:${it.id}" },
        )
    }

    /** GRA-242: the menu is on the row itself, asks first, and doesn't open the collection. */
    @Test fun aCollectionTheUserMadeIsDeletedFromItsRow() {
        val mine = CollectionRow(ShelfCollection("c:mine", "Trail reads", "literature", userCreated = true, defaultKey = null), emptyList())
        val phone = OnThisPhoneUi(yourFiles = PhoneShelf(null, collections = listOf(PhoneCollection(mine, 0, 0))))
        val video = CollectionRow(ShelfCollection("c:v", "Talks", "video", userCreated = true, defaultKey = null), emptyList())
        compose.setContent {
            LibraryContent(
                LibraryUi(listOf(KindRow("video", app.granger.UiText.Raw("Video"), "video", listOf(video))), emptyLibrary = true, onPhone = phone),
                SnackbarHostState(), onOpenCollection = { calls += "collection:$it" }, onSearch = {}, onReadiness = {},
                downloadsBadge = 0, onDownloads = {}, onGetMore = {}, onImport = {}, onDeleteCollection = { calls += "delete:$it" },
            )
        }
        for (id in listOf("c:mine", "c:v")) {
            compose.onNodeWithTag(OtpTags.LIST).performScrollToNode(androidx.compose.ui.test.hasTestTag(collectionMenuTag(id)))
            compose.onNodeWithTag(collectionMenuTag(id)).performClick()
            compose.onNodeWithText("Delete").performClick()
            compose.onNodeWithText("Delete collection?").assertExists()
            compose.onNodeWithText("Delete").performClick()
        }
        assertThat(calls).containsExactly("delete:c:mine", "delete:c:v").inOrder()
    }

    private fun SemanticsNodeInteraction.left() = getBoundsInRoot().left

    /** Plan LB2: Get more is a side now, so the header is Search, Downloads and More. */
    @Test fun theHeaderIsSearchDownloadsMore() {
        show(LibraryUi(emptyList(), emptyLibrary = false))
        val lefts = listOf("Search", "Downloads", "More").map { compose.onNodeWithContentDescription(it).left() }
        assertThat(lefts).isInStrictOrder()
        // History is the rail's; Readiness is in the overflow, so the title fits at 360 dp.
        compose.onNodeWithContentDescription("History").assertDoesNotExist()
        compose.onNodeWithContentDescription("Outfitting").assertDoesNotExist()
        compose.onNodeWithContentDescription("Get more").assertDoesNotExist()
        for (d in listOf("Search", "Downloads")) compose.onNodeWithContentDescription(d).performClick()
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Outfitting").performClick()
        assertThat(calls).containsExactly("search", "downloads", "readiness").inOrder()
    }

    @Test fun theDownloadsBadgeCountsWhatsComing() {
        show(LibraryUi(emptyList(), emptyLibrary = false), badge = 3)
        compose.onNodeWithText("3").assertIsDisplayed()
    }

    /** GRA-204: a three-digit count was cut by the button's circle; it reads "99+" whole, and TalkBack hears the count. */
    @Test fun aLongDownloadsCountIsShortenedNotCut() {
        show(LibraryUi(emptyList(), emptyLibrary = false), badge = 437)
        compose.onNodeWithText("99+").assertIsDisplayed()
        compose.onNodeWithContentDescription("Downloads")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "437"))
            .performClick()
        // Drawn over the button, so its circle doesn't clip it: not one of its children.
        compose.onNode(hasText("99+") and hasAnyAncestor(hasContentDescription("Downloads")), useUnmergedTree = true).assertDoesNotExist()
        assertThat(calls).containsExactly("downloads")
    }

    /** Collections that aren't books (Video, a kind the user made) stay as rows on On this phone. */
    @Test fun aKindThatIsntBooksOpensToItsCollections() {
        val video = CollectionRow(ShelfCollection("c:v", "Lectures", "video", userCreated = false, defaultKey = "v"), emptyList(), books = listOf(book("b")))
        show(LibraryUi(listOf(KindRow("video", app.granger.UiText.Raw("Video"), "video", listOf(video))), emptyLibrary = false))
        compose.onNodeWithText("Lectures").performClick()
        compose.onNodeWithText("Video").performClick()
        compose.onNodeWithText("Lectures").assertDoesNotExist()
        assertThat(calls).containsExactly("collection:c:v")
    }

    /** Plan LB2: with nothing kept, On this phone says so and points to Get more (and Import). */
    @Test fun nothingKeptPointsToGetMore() {
        show(LibraryUi(emptyList(), emptyLibrary = true))
        compose.onNodeWithText("Nothing is kept on this phone yet.").assertIsDisplayed()
        compose.onNodeWithText("Get more →").performClick()
        compose.onNodeWithText("Import your own EPUB, PDF, TXT or Markdown books").performClick()
        assertThat(calls).containsExactly("side:GET_MORE", "import").inOrder()
    }

    /** Plan LB2, board B: the switch under the title changes the side. */
    @Test fun theSwitchChangesTheSide() {
        show(LibraryUi(emptyList(), emptyLibrary = true))
        compose.onNodeWithTag(OtpTags.GET_MORE).performClick()
        compose.onNodeWithTag(OtpTags.ON_PHONE).performClick()
        assertThat(calls).containsExactly("side:GET_MORE", "side:ON_PHONE").inOrder()
    }

    /** Plan LB2: Continue (books and pack pages), By shelf with words and sizes, then Your files. */
    @Test fun onThisPhoneShowsContinueTheShelvesAndYourFiles() {
        val page = ContinueItem.Page("lt", "LibreTexts", "Chapter_3", "Chapter 3", 20)
        val reading = ContinueItem.BookItem(book("homer", "The Odyssey"), 0.4f, 10)
        val wikimed = app.granger.pack("u-wikimed", "WikiMed").copy(sizeBytes = 2_000_000_000)
        val mine = CollectionRow(ShelfCollection("c:my-books", "My books", "literature", userCreated = false, defaultKey = "my-books"), emptyList(), books = listOf(book("m")))
        val phone = OnThisPhoneUi(
            shelves = listOf(PhoneShelf(LibraryShelves.of("medicine"), packs = listOf(PhonePack(wikimed)))),
            yourFiles = PhoneShelf(null, collections = listOf(PhoneCollection(mine, 1, 1_000))),
        )
        show(LibraryUi(emptyList(), emptyLibrary = false, onPhone = phone, continuing = listOf(page, reading)))
        compose.onNodeWithText("CONTINUE").assertExists()
        compose.onNodeWithContentDescription("Chapter 3, in LibreTexts").performClick()
        compose.onNodeWithContentDescription("The Odyssey, 40% read").performClick()
        compose.onNodeWithText("BY SHELF").assertExists()
        compose.onNodeWithTag(OtpTags.tile("medicine")).assert(androidx.compose.ui.test.hasText("1 pack", substring = true))
        compose.onAllNodesWithText("2.0 GB").assertCountEquals(2) // the total and the tile
        compose.onNodeWithTag(OtpTags.tile("medicine")).performClick()
        compose.onNodeWithText("My books").performClick()
        assertThat(calls).containsExactly("page:lt/Chapter_3", "book:homer", "phone:medicine", "collection:c:my-books").inOrder()
    }

    /** Plan LB, on Get more's side since LB2: the website's shelves, each with its card line, count and what's here. */
    @Test fun theShelvesFollowTheWebsitesOrderAndOpen() {
        val cards = LibraryShelves.ALL.mapIndexed { i, def -> ShelfCard(def, packs = i + 1, bytes = 1_000_000_000L * (i + 1), here = if (i == 0) 1 else 0) }
        show(LibraryUi(emptyList(), emptyLibrary = false, shelves = cards, side = LibrarySide.GET_MORE))
        compose.onNodeWithText("1 here").assertExists()
        compose.onNodeWithText("Shelves".uppercase()).assertExists()
        compose.onNodeWithText("55 packs, plus Granger's books").assertExists()
        compose.onNodeWithText("The clinic you carry.").assertIsDisplayed()
        compose.onNodeWithText("1 pack · 1.0 GB").assertExists()
        val tops = listOf("Medicine & first aid", "Science & math", "General reference").map { compose.onNodeWithText(it).getBoundsInRoot().top }
        assertThat(tops).isInStrictOrder()
        compose.onNodeWithText("Food, water & survival").performClick()
        compose.onNodeWithTag(OtpTags.LIST).performScrollToNode(androidx.compose.ui.test.hasTestTag(OtpTags.EVERYTHING))
        compose.onNodeWithTag(OtpTags.EVERYTHING).performClick()
        assertThat(calls).containsExactly("shelf:food", "more").inOrder()
    }

    /** Plan LB2, board D: a shelf on this phone lists its packs (with the page being read), books, kept articles, then more. */
    @Test fun aShelfOnThisPhoneListsWhatsKeptThenMore() {
        val wiki = app.granger.pack("u-wiki", "Wikipedia").copy(sizeBytes = 1_000_000_000)
        val page = ContinueItem.Page("u-wiki", "Wikipedia", "Moon", "Moon", 5)
        val classics = PhoneCollection(classics, 1, 300)
        val kept = app.granger.core.library.KeptArticle("en", "Brú_na_Bóinne", null, "en/x", 50_000, true, 0, null)
        val shelf = PhoneShelf(LibraryShelves.of("reference"), packs = listOf(PhonePack(wiki, page)), collections = listOf(classics), kept = listOf(kept))
        val actions = PhoneShelfActions(
            onBack = { calls += "back" }, onOpenPack = { calls += "pack:$it" }, onOpenPage = { calls += "page:${it.path}" },
            onOpenCollection = { calls += "collection:$it" }, onOpenKept = { calls += "kept:${it.title}" }, onMore = { calls += "more:$it" },
        )
        compose.setContent { PhoneShelfContent(LibraryUi(emptyList(), false, onPhone = OnThisPhoneUi(listOf(shelf))), "reference", actions) }
        compose.onNodeWithText("General reference").assertExists()
        compose.onNodeWithText("1 pack · 1 book · 1 article", substring = true).assertExists()
        compose.onNodeWithText("PACKS").assertExists()
        compose.onNodeWithText("Reading: Moon", substring = true).assertExists()
        compose.onNodeWithTag(OtpTags.pack("u-wiki")).performClick()
        compose.onNodeWithText("Granger Classics").performClick()
        compose.onNodeWithText("Brú na Bóinne").performClick()
        compose.onNodeWithTag(OtpTags.SHELF_LIST).performScrollToNode(androidx.compose.ui.test.hasTestTag(OtpTags.MORE_ON_SHELF))
        compose.onNodeWithTag(OtpTags.MORE_ON_SHELF).performClick()
        assertThat(calls).containsExactly("page:Moon", "collection:c:gc", "kept:Brú_na_Bóinne", "more:reference").inOrder()
    }

    @Test fun searchByMeaningBeingPreparedIsSaidWithItsCountAndThatItMaySlowTheApp() {
        show(LibraryUi(emptyList(), emptyLibrary = false), preparing = app.granger.core.library.BookVectorsProgress("Linear B", 120, 271, 1))
        compose.onNodeWithTag(PreparingMeaningTags.LIBRARY).assertIsDisplayed()
        compose.onNodeWithText("Preparing search by meaning: Linear B").assertIsDisplayed()
        compose.onNodeWithText("120 of 271 · may slow the app · 1 more book after it").assertIsDisplayed()
    }

    @Test fun nothingIsSaidWhenNoBookIsBeingPrepared() {
        show(LibraryUi(emptyList(), emptyLibrary = false))
        compose.onNodeWithTag(PreparingMeaningTags.LIBRARY).assertDoesNotExist()
    }

    @Test fun preparingIsNotSaidOnTheGetMoreSide() {
        show(LibraryUi(emptyList(), emptyLibrary = false, side = LibrarySide.GET_MORE), preparing = app.granger.core.library.BookVectorsProgress("Linear B"))
        compose.onNodeWithTag(PreparingMeaningTags.LIBRARY).assertDoesNotExist()
    }
}
