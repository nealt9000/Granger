package app.granger.music

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.granger.FakeShelves
import app.granger.library.SourceLink
import app.granger.library.shelf.LibraryViewPrefs
import app.granger.player.FakePlayerHub
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MusicScreenTest {
    @get:Rule val compose = createComposeRule()

    private val media = FakeMediaLibrary()
    private val playlists = FakePlaylists(media)
    private val opened = mutableListOf<Any>()
    private val nav = MusicNav(
        onAlbum = {}, onArtist = {}, onGenre = {}, onPlaylist = { opened += it }, onFolder = {}, onBack = {},
        onOpenSource = { opened += it }, onMediaSettings = { opened += "settings" },
    )

    private fun show() {
        val vm = MusicViewModel(
            null, media, FakeShelves(), playlists, FakePlayerHub(), downloads = flowOf(emptyList()), remover = {}, viewPrefs = LibraryViewPrefs(),
        )
        compose.setContent { MusicScreen(vm, nav) }
        compose.waitUntil(5_000) { vm.ui.value != null }
    }

    /** The tabs scroll sideways on a narrow screen. */
    private fun openTab(name: String) { compose.onNodeWithText(name).performScrollTo().performClick() }

    @Test fun withNoMusicEveryTabSaysSoAndLinksToSome() {
        show()
        for (tab in listOf("Albums", "Artists", "Songs", "Genres", "Playlists", "Folders")) {
            openTab(tab)
            compose.onNodeWithText("No music yet").assertExists()
            compose.onNodeWithText("Archive.org").performClick()
            compose.onNodeWithText("Music & audiobooks settings").performClick()
            assertThat(opened).containsExactly(SourceLink.ARCHIVE_ORG_MUSIC, "settings").inOrder()
            opened.clear()
        }
    }

    @Test fun withNoMusicPlaylistsCanStillBeMadeAndOpened() {
        show()
        openTab("Playlists")
        compose.onNodeWithText("New playlist").assertExists()
        val id = runBlocking { playlists.create("Mix", emptyList()) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Mix").fetchSemanticsNodes().isNotEmpty() }
        // A list with playlists in it isn't empty: no notice there.
        compose.onNodeWithText("No music yet").assertDoesNotExist()
        compose.onNodeWithText("Mix").performClick()
        assertThat(opened).containsExactly(id)
    }

    @Test fun withMusicThePlaylistsTabHasNoNotice() {
        media.trackList.value = listOf(song("a"))
        show()
        openTab("Playlists")
        compose.onNodeWithText("New playlist").assertExists()
        compose.onNodeWithText("No music yet").assertDoesNotExist()
    }
}
