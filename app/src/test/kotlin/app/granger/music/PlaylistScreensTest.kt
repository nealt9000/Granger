package app.granger.music

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.granger.FakeShelves
import app.granger.core.library.Track
import app.granger.core.library.PackStatus
import app.granger.player.FakePlayerHub
import app.granger.theme.GrangerTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A playlist's page, the sheet that adds to one, and the artist, genre and folder pages: what each button does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h800dp")
class PlaylistScreensTest {
    @get:Rule val compose = createComposeRule()

    private val hub = FakePlayerHub()
    private lateinit var lists: FakePlaylists
    private lateinit var vm: MusicViewModel
    private var backs = 0
    private val albums = mutableListOf<String>()
    private val nav = MusicNav(onAlbum = { albums += it }, onArtist = {}, onGenre = {}, onPlaylist = {}, onFolder = {}, onBack = { backs++ })

    private fun library(vararg songs: Track) {
        val media = FakeMediaLibrary(songs.toList())
        lists = FakePlaylists(media)
        vm = MusicViewModel(null, media, FakeShelves(), lists, hub, compute = Dispatchers.Main)
    }

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(5_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    /** Shows a playlist "Trip" of [songs], once its page has loaded. */
    private fun playlist(vararg songs: Track): Long {
        library(*songs)
        val id = runBlocking { lists.create("Trip", songs.map { it.id }) }
        compose.setContent { GrangerTheme { PlaylistScreen(vm, id, nav) } }
        waitFor(hasText("Shuffle"))
        return id
    }

    private fun menu(item: String) {
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText(item).performClick()
    }

    private val a = song("a", title = "First")
    private val b = song("b", title = "Second")

    @Test fun aPlaylistPlaysShufflesAndStartsAtATappedSong() {
        val id = playlist(a, b)
        compose.onNodeWithText("Play").performClick()
        compose.onNodeWithText("Shuffle").performClick()
        compose.onNodeWithText("Second").performClick()
        val ids = listOf(a.id, b.id)
        assertThat(hub.plays.map { it.trackIds }).containsExactly(ids, ids, ids)
        assertThat(hub.plays.map { it.shuffle }).containsExactly(false, true, false).inOrder()
        assertThat(hub.plays.last().startIndex).isEqualTo(1)
        assertThat(hub.plays.map { it.source.key }.distinct()).containsExactly("playlist:$id")
    }

    @Test fun aMissingSongIsSkippedAndCannotBeTapped() {
        playlist(song("gone", title = "Gone", status = PackStatus.MISSING), b)
        compose.onNodeWithText("Gone").performClick()
        assertThat(hub.plays).isEmpty()
        compose.onNodeWithText("Play").performClick()
        assertThat(hub.plays.single().trackIds).containsExactly(b.id)
    }

    @Test fun anEmptyPlaylistSaysHowToFillIt() {
        playlist()
        compose.onNodeWithText("No songs yet. Long-press a song or album to add it.").assertExists()
        compose.onNodeWithText("Play").assertIsNotEnabled()
        compose.onNodeWithText("Shuffle").assertIsNotEnabled()
    }

    @Test fun aSongIsRemovedFromItsPlaceOnly() {
        library(a, b)
        val id = runBlocking { lists.create("Trip", listOf(a.id, b.id, a.id)) }
        compose.setContent { GrangerTheme { PlaylistScreen(vm, id, nav) } }
        waitFor(hasText("Second"))
        compose.onAllNodes(hasText("First"))[1].performTouchInput { longClick() }
        compose.onNodeWithText("Remove from playlist").performClick()
        compose.waitForIdle()
        assertThat(lists.entries.value.getValue(id)).containsExactly(a.id, b.id).inOrder()
    }

    /** Below the name dialog: a dialog that holds a text field never goes idle under Robolectric, so nobody types here. */
    @Test fun aPlaylistsNewNameShowsOnItsPage() {
        val id = playlist(a)
        vm.renamePlaylist(id, "Road")
        waitFor(hasText("Road"))
        compose.onNodeWithText("Trip").assertDoesNotExist()
    }

    @Test fun deletingAPlaylistAsksFirstAndThenLeavesThePage() {
        playlist(a)
        menu("Delete")
        compose.onNodeWithText("Trip will be deleted. The songs stay on the phone.").assertExists()
        assertThat(lists.lists.value).hasSize(1)
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { backs > 0 }
        assertThat(lists.lists.value).isEmpty()
        assertThat(backs).isEqualTo(1)
    }

    /** The add sheet, opened from a song's menu on the folder page. */
    private fun addSheet() {
        library(a, b)
        runBlocking { lists.create("Trip", listOf(b.id)) }
        compose.setContent { GrangerTheme { FolderScreen(vm, "Music/", nav) } }
        waitFor(hasText("First"))
        compose.onNodeWithText("First").performTouchInput { longClick() }
        compose.onNodeWithText("Add to playlist…").performClick()
        waitFor(hasText("New playlist"))
    }

    @Test fun aSongIsAddedToAPlaylistFromItsMenu() {
        addSheet()
        compose.onNodeWithText("Trip").performClick()
        compose.waitForIdle()
        assertThat(lists.entries.value.values.single()).containsExactly(b.id, a.id).inOrder()
        compose.onNodeWithText("New playlist").assertDoesNotExist()
    }

    /** Below the name dialog, as above. */
    @Test fun aNewPlaylistStartsWithTheSong() {
        library(a)
        vm.createPlaylist("Fresh", listOf(a))
        compose.waitUntil(5_000) { lists.lists.value.isNotEmpty() }
        assertThat(lists.lists.value.single().name).isEqualTo("Fresh")
        assertThat(lists.entries.value.values.single()).containsExactly(a.id)
    }

    @Test fun aFolderPlaysOnlyItsOwnSongs() {
        library(a, b, song("c", title = "Elsewhere", folder = "Other/"))
        compose.setContent { GrangerTheme { FolderScreen(vm, "Music/", nav) } }
        waitFor(hasText("Second"))
        compose.onNodeWithText("Elsewhere").assertDoesNotExist()
        compose.onNodeWithText("Second").performClick()
        assertThat(hub.plays.single().trackIds).containsExactly(a.id, b.id)
        assertThat(hub.plays.single().source.key).isEqualTo("folder:Music/")
    }

    @Test fun anArtistsPageHasTheirAlbumsAndSongs() {
        val mine = song("m", title = "Mine", album = "Record", albumArtists = "Ada")
        library(mine, song("n", title = "Theirs", album = "Other", albumArtists = "Bo"))
        compose.setContent { GrangerTheme { ArtistScreen(vm, "Ada", nav) } }
        waitFor(hasText("Shuffle"))
        compose.onNodeWithText("Theirs").assertDoesNotExist()
        compose.onNodeWithText("Shuffle").performClick()
        assertThat(hub.plays.single().trackIds).containsExactly(mine.id)
        assertThat(hub.plays.single().shuffle).isTrue()
        compose.onAllNodes(hasText("Record") and hasClickAction())[0].performClick()
        assertThat(albums).containsExactly(mine.albumKey)
    }

    @Test fun aGenresPagePlaysThatGenre() {
        val jazz = song("j", title = "Blue", genres = "Jazz")
        library(jazz, song("r", title = "Loud", genres = "Rock"))
        compose.setContent { GrangerTheme { GenreScreen(vm, "Jazz", nav) } }
        waitFor(hasText("Shuffle"))
        compose.onNodeWithText("Loud").assertDoesNotExist()
        compose.onNodeWithText("Play").performClick()
        assertThat(hub.plays.single().trackIds).containsExactly(jazz.id)
        assertThat(hub.plays.single().source.key).isEqualTo("genre:Jazz")
    }
}
