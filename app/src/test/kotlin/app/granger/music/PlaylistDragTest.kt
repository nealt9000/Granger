package app.granger.music

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import app.granger.FakeShelves
import app.granger.core.library.PlaylistItem
import app.granger.core.library.Track
import app.granger.player.FakePlayerHub
import app.granger.player.QueueSheet
import app.granger.theme.GrangerTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A playlist's songs are dragged into order by their handles, and the queue puts any of its songs on a playlist. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h800dp")
class PlaylistDragTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var lists: FakePlaylists
    private var playlist = 0L

    /** Shows a playlist of [ids]; those not in [known] have no row, as after a removed download. */
    private fun show(ids: List<String>, known: List<String> = ids.distinct()) {
        val songs = known.map { song(it, title = "Song $it") }
        val library = FakeMediaLibrary(songs)
        lists = FakePlaylists(library)
        playlist = runBlocking { lists.create("Trip", ids.map { song(it).id }) }
        val vm = MusicViewModel(null, library, FakeShelves(), lists, FakePlayerHub(), compute = Dispatchers.Main)
        compose.setContent { GrangerTheme { PlaylistScreen(vm, playlist, MusicNav({}, {}, {}, {}, {}, {})) } }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Song", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun order() = lists.entries.value.getValue(playlist)
    private fun ids(vararg refs: String) = refs.map { song(it).id }
    private fun handles() = compose.onAllNodesWithTag(PLAYLIST_DRAG_HANDLE, useUnmergedTree = true)
    private fun rowHeight() = handles().fetchSemanticsNodes().let { it[1].positionInRoot.y - it[0].positionInRoot.y }

    /** Drags row [i]'s handle by [rows] rows in small steps, then lifts. */
    private fun drag(i: Int, rows: Float) {
        val step = rowHeight() * rows / 20
        handles()[i].performTouchInput { down(center) }
        repeat(20) { compose.onRootTouch { moveBy(Offset(0f, step)) } }
        compose.onRootTouch { up() }
        compose.waitForIdle()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onRootTouch(block: androidx.compose.ui.test.TouchInjectionScope.() -> Unit) {
        onNode(hasScrollToIndexAction()).performTouchInput(block)
        waitForIdle()
    }

    @Test fun aSongIsDraggedDownAndUp() {
        show(listOf("a", "b", "c", "d"))
        drag(0, 2f)
        assertThat(order()).isEqualTo(ids("b", "c", "a", "d"))
        drag(3, -3f)
        assertThat(order()).isEqualTo(ids("d", "b", "c", "a"))
        // The page shows the same order.
        val tops = listOf("d", "b", "c", "a").map { compose.onNodeWithText("Song $it", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y }
        assertThat(tops).isInStrictOrder()
    }

    @Test fun heldPastTheEndsItStopsAtTheFirstOrLastSong() {
        show(listOf("a", "b", "c"))
        drag(1, -4f)
        assertThat(order()).isEqualTo(ids("b", "a", "c"))
        drag(0, 5f)
        assertThat(order()).isEqualTo(ids("a", "c", "b"))
    }

    @Test fun aTapOrASmallDragMovesNothingAndOpensNoMenu() {
        show(listOf("a", "b"))
        handles()[0].performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onAllNodes(hasText("Move down")).assertCountEquals(0)
        drag(0, 0.3f)
        assertThat(order()).isEqualTo(ids("a", "b"))
    }

    /** The same song twice moves by its own entry, and an entry with no row keeps its place. */
    @Test fun entriesMoveByOrdinal() {
        show(listOf("a", "gone", "a", "b"), known = listOf("a", "b"))
        drag(0, 1f)
        assertThat(order()).isEqualTo(ids("gone", "a", "a", "b"))
        drag(2, -1f)
        assertThat(order()).isEqualTo(ids("gone", "a", "b", "a"))
    }

    @Test fun heldAtTheBottomEdgeTheListScrolls() {
        val refs = (10..49).map { "$it" }
        show(refs)
        compose.mainClock.autoAdvance = false
        handles()[0].performTouchInput { down(center) }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performTouchInput { moveTo(Offset(centerX, height - 5f)) }
        compose.mainClock.advanceTimeBy(20_000)
        list.performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertThat(order().last()).isEqualTo(song("10").id)
        assertThat(order().dropLast(1)).isEqualTo(refs.drop(1).map { song(it).id })
    }

    /** With the first song of the page dragged down, the page itself stays where it was. */
    @Test fun aScrolledPageStaysPut() {
        val refs = (10..49).map { "$it" }
        show(refs)
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(11)
        compose.waitForIdle()
        drag(0, 2f)
        assertThat(order().subList(9, 14)).isEqualTo(ids("19", "21", "22", "20", "23"))
        compose.onNodeWithText("Song 21", useUnmergedTree = true).assertExists()
    }

    @Test fun theMenuStillMovesASongUpAndDown() {
        show(listOf("a", "b"))
        compose.onNodeWithText("Song a").performTouchInput { longClick() }
        compose.onNodeWithText("Move down").performClick()
        compose.waitForIdle()
        assertThat(order()).isEqualTo(ids("b", "a"))
    }

    @Test fun oneSongHasNoHandle() {
        show(listOf("a"))
        handles().assertCountEquals(0)
    }

    @Test fun theOrderAfterAMoveIsTheStores() {
        val items = listOf(0, 2, 3, 5).map { PlaylistItem(it, song("$it")) }
        fun after(from: Int, to: Int) = moved(items, from, to).map { it.ordinal to it.track.title }
        assertThat(after(0, 3)).containsExactly(1 to "2", 2 to "3", 3 to "0", 5 to "5").inOrder()
        assertThat(after(5, 2)).containsExactly(0 to "0", 2 to "5", 3 to "2", 4 to "3").inOrder()
    }

    private fun queue(editable: Boolean, onAdd: ((Track) -> Unit)?) = compose.setContent {
        val songs = listOf(song("a", title = "First"), song("b", title = "Second"))
        GrangerTheme { QueueSheet(songs, current = 0, onMove = { _, _ -> }, onRemove = {}, onDismiss = {}, editable = editable, onAddToPlaylist = onAdd) }
    }

    @Test fun aQueuedSongIsAddedToAPlaylist() {
        val added = mutableListOf<String>()
        queue(editable = true) { added += it.title }
        compose.onNodeWithContentDescription("Add Second to playlist").performClick()
        assertThat(added).containsExactly("Second")
    }

    @Test fun theSavedQueuesSongsToo() {
        val added = mutableListOf<String>()
        queue(editable = false) { added += it.title }
        compose.onNodeWithContentDescription("Add First to playlist").performClick()
        assertThat(added).containsExactly("First")
    }

    @Test fun noButtonWithoutPlaylists() {
        queue(editable = true, onAdd = null)
        compose.onAllNodesWithContentDescription("Add First to playlist").assertCountEquals(0)
    }
}
