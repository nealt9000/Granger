package app.granger.audiobooks

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.granger.FakeShelves
import app.granger.core.library.CollectionRow
import app.granger.core.library.MediaType
import app.granger.core.library.Shelf
import app.granger.core.library.ShelfCollection
import app.granger.music.FakeMediaLibrary
import app.granger.player.FakePlayerHub
import app.granger.player.audiobook
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Undoing a move to a collection is on the collection's shelf (GRA-225). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h1000dp")
class AudiobookShelfScreenTest {
    @get:Rule val compose = createComposeRule()
    private val media = FakeMediaLibrary()
    private val shelves = FakeShelves()
    private var back = 0

    private fun show() {
        val book = audiobook("Hobbit")
        media.bookList.value = listOf(book)
        val collection = ShelfCollection("c:mine", "Mine", "audiobooks", userCreated = true, defaultKey = null)
        val type = MediaType("audiobooks", "Audiobooks", builtIn = true, sortOrder = 0)
        shelves.shelfList.value = listOf(Shelf(type, listOf(CollectionRow(collection, emptyList(), audiobooks = listOf(book)))))
        val vm = AudiobooksViewModel("c:mine", media, shelves, FakeListening(), FakePlayerHub())
        compose.setContent { AudiobookShelfScreen(vm, onBook = {}, onBack = { back++ }) }
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Hobbit")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aLongPressOffersRemoveFromCollection() {
        show()
        compose.onNodeWithText("Hobbit").performTouchInput { longClick() }
        compose.onNodeWithText("Remove from collection").performClick()
        compose.waitForIdle()
        assertThat(shelves.unfiled).containsExactly(media.bookList.value.single().id)
    }

    @Test fun theCollectionsMenuDeletesItAfterAskingAndLeaves() {
        show()
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Nothing is removed from the phone", substring = true).assertExists()
        assertThat(shelves.deleted).isEmpty()
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()
        assertThat(shelves.deleted).containsExactly("c:mine")
        assertThat(back).isEqualTo(1)
    }
}
