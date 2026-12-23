package app.granger.search

import android.os.Looper
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.granger.FakeReadingSessions
import app.granger.core.library.Albums
import app.granger.core.library.ArtistHit
import app.granger.core.library.Audiobook
import app.granger.core.library.LibrarySearch
import app.granger.core.library.MediaOrigin
import app.granger.core.library.MediaResults
import app.granger.core.library.PackStatus
import app.granger.core.library.SearchHit
import app.granger.core.library.TitleResults
import app.granger.core.library.Track
import app.granger.core.player.NowPlaying
import app.granger.core.player.PlayerUi
import app.granger.media.SongPlayer
import app.granger.music.FakeMediaLibrary
import app.granger.music.MusicNow
import app.granger.music.MusicSources
import app.granger.music.song
import app.granger.player.FakePlayerHub
import app.granger.player.voiceUi
import app.granger.theme.GrangerTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * Search's Music and Audiobooks groups (GRA-152): their rows' lines, Show all, what a tap opens or plays, and the mark on
 * the song the player holds, which is how a tapped song shows it plays.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SearchMediaGroupsTest {
    @get:Rule val compose = createComposeRule()

    private object NoArticles : LibrarySearch {
        override suspend fun titles(query: String) = TitleResults(emptyList())
        override suspend fun fullText(query: String) = emptyList<SearchHit>()
    }

    private val songs = (1..7).map { song("b$it", title = "Blue song $it", album = "Kind of Blue", albumArtists = "Miles Davis", trackNo = it) }
    private val album = Albums.summaries(songs).single()
    private val book = Audiobook("ab1", MediaOrigin.PHONE, "blue", "The Blue Castle", "L. M. Montgomery", "Ann Reader", "", null, 0L, PackStatus.OK, 0L)
    private val found = MediaResults(listOf(ArtistHit("Blue Mitchell", 3, null)), listOf(album), songs, listOf(book))

    private val sessions = FakeReadingSessions()
    private val hub = FakePlayerHub()
    private val opened = mutableListOf<String>()

    private fun show(results: MediaResults = found) {
        val player = SongPlayer(FakeMediaLibrary(songs), hub)
        val scope = TestScope(UnconfinedTestDispatcher())
        val vm = SearchViewModel(NoArticles, sessions, "blue", media = MediaSearch { results })
        compose.setContent {
            // As the nav host hands it over: the player's music, heard or paused.
            val now by remember { hub.ui.map(MusicNow::of) }.collectAsState(null)
            GrangerTheme {
                SearchScreen(
                    vm, onOpenTab = {}, onOpenBook = { _, _ -> },
                    onOpenAlbum = { opened += "album $it" }, onOpenArtist = { opened += "artist $it" }, onOpenAudiobook = { opened += "audiobook $it" },
                    onPlaySong = { scope.launch { player.play(it) } }, onBack = {}, musicNow = now,
                )
            }
        }
        settle()
    }

    /** Past the search's pauses and the moment a row that just moved ignores taps (GRA-074). */
    private fun settle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_000))
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun holds(t: Track, heard: Boolean = true) {
        hub.ui.value = PlayerUi(NowPlaying.Music(t, 0, songs.size, false, 0, MusicSources.album(album).key), heard, 0L, t.durationMs, null)
        compose.waitForIdle()
    }

    private val list get() = compose.onNode(hasScrollAction())
    private fun reveal(matcher: SemanticsMatcher) { list.performScrollToNode(matcher); settle() }
    private fun row(title: String, line: String) = hasText(title) and hasText(line)
    private val songLine = "Song · Miles Davis · Kind of Blue"
    private val mark = hasContentDescription("Playing") or hasContentDescription("Paused")

    @Test fun eachGroupShowsItsRowsAndTheirLines() {
        show()
        reveal(hasText("Music"))
        reveal(row("Blue Mitchell", "Artist · 3 albums"))
        reveal(row("Kind of Blue", "Album · Miles Davis"))
        reveal(row("Blue song 1", songLine))
        reveal(hasText("Audiobooks"))
        reveal(hasText("The Blue Castle") and hasText("L. M. Montgomery", substring = true))
    }

    @Test fun aGroupWithNothingFoundHasNoHeader() {
        show(MediaResults(audiobooks = listOf(book)))
        reveal(hasText("Audiobooks"))
        compose.onNodeWithText("Music").assertDoesNotExist()
    }

    @Test fun songsShowTheirPreviewThenAllOfThem() {
        show()
        reveal(hasText("Show all 7 songs"))
        compose.onNodeWithText("Blue song 5").assertExists()
        compose.onNodeWithText("Blue song 6").assertDoesNotExist()
        compose.onNodeWithText("Show all 7 songs").performClick()
        reveal(hasText("Blue song 7"))
        reveal(hasText("Show fewer songs"))
        compose.onNodeWithText("Show fewer songs").performClick()
        reveal(hasText("Show all 7 songs"))
        compose.onNodeWithText("Blue song 6").assertDoesNotExist()
    }

    @Test fun anArtistAnAlbumAndAnAudiobookOpen() {
        show()
        for (title in listOf("Blue Mitchell", "Kind of Blue", "The Blue Castle")) {
            reveal(hasText(title))
            compose.onNodeWithText(title).performClick()
            settle()
        }
        assertThat(opened).containsExactly("artist Blue Mitchell", "album ${album.key}", "audiobook ab1").inOrder()
        assertThat(hub.plays).isEmpty()
    }

    @Test fun aTappedSongPlaysWithinItsAlbumAndIsMarked() {
        show()
        reveal(hasText("Blue song 2"))
        compose.onAllNodes(mark).assertCountEquals(0)
        compose.onNodeWithText("Blue song 2").performClick()
        settle()
        val play = hub.plays.single()
        assertThat(play.trackIds).isEqualTo(songs.map { it.id })
        assertThat(play.startIndex).isEqualTo(1)
        assertThat(play.source.key).isEqualTo(MusicSources.album(album).key)
        assertThat(opened).isEmpty()

        holds(songs[1])
        compose.onAllNodes(mark).assertCountEquals(1)
        compose.onAllNodes(row("Blue song 2", songLine) and hasContentDescription("Playing")).assertCountEquals(1)
    }

    @Test fun theMarkFollowsThePlayer() {
        show()
        reveal(hasText("Blue song 3"))
        holds(songs[2], heard = false)
        compose.onAllNodes(hasText("Blue song 3") and hasContentDescription("Paused")).assertCountEquals(1)
        // Next from the mini player: only the player's song changes.
        holds(songs[1])
        compose.onAllNodes(mark).assertCountEquals(1)
        compose.onAllNodes(hasText("Blue song 2") and hasContentDescription("Playing")).assertCountEquals(1)
        // Under the voice the song is still marked.
        val voice = voiceUi().now as NowPlaying.Voice
        hub.ui.value = PlayerUi(voice.copy(music = NowPlaying.Music(songs[0], 0, songs.size, false, 0, "x"), musicPlaying = true), true, 0L, 0L, null)
        reveal(hasText("Blue song 1"))
        compose.onAllNodes(hasText("Blue song 1") and hasContentDescription("Playing")).assertCountEquals(1)
        hub.ui.value = PlayerUi.IDLE
        compose.waitForIdle()
        compose.onAllNodes(mark).assertCountEquals(0)
    }
}
