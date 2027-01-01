package app.granger.listen

import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.granger.core.library.CollectionRow
import app.granger.core.library.ShelfCollection
import app.granger.library.KindRow
import app.granger.player.audiobook
import app.granger.sources.GetMoreLink
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h1000dp")
class ListenScreenTest {
    @get:Rule val compose = createComposeRule()
    private val calls = mutableListOf<String>()

    private val actions = ListenActions(
        onOpenPlayer = { calls += "player" },
        onPlayPause = { calls += "playPause" },
        onOpenMusic = { calls += "music:$it" },
        onOpenAudiobooks = { calls += "audiobooks:$it" },
        onOpenCollection = { calls += "collection:$it" },
        onOpenSource = { calls += "source:$it" },
        onFindOnPhone = { calls += "phone" },
        onGetMore = { calls += "more" },
    )

    private fun row(type: String, name: String) = CollectionRow(
        ShelfCollection("c:$name", name, type, userCreated = false, defaultKey = name), emptyList(), audiobooks = listOf(audiobook(name)),
    )

    @Test fun withNoAudioItOffersTheSourcesAndThePhone() {
        compose.setContent { ListenContent(ListenUi(nowPlaying = null, shelves = emptyList()), actions) }
        compose.onNodeWithText("Nothing to listen to yet").assertExists()
        for (link in AUDIO_SOURCES) compose.onNodeWithText(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(link.title)).performClick()
        compose.onNodeWithText("Find music on this phone").performClick()
        assertThat(calls).containsExactly(
            "source:${GetMoreLink.LIBRIVOX}", "source:${GetMoreLink.ARCHIVE_ORG_AUDIOBOOKS}", "source:${GetMoreLink.ARCHIVE_ORG_MUSIC}", "phone",
        ).inOrder()
        compose.onNodeWithTag(NOW_PLAYING_TAG).assertDoesNotExist()
    }

    /** GRA-242: an emptied Music or Audiobooks collection of the user's has its row and menu under the empty message. */
    @Test fun theUsersEmptyCollectionsCanBeDeletedFromListen() {
        fun own(type: String) = KindRow(
            type, app.granger.UiText.Raw(type), type,
            listOf(CollectionRow(ShelfCollection("c:$type", "My $type", type, userCreated = true, defaultKey = null), emptyList())),
        )
        compose.setContent {
            ListenContent(ListenUi(nowPlaying = null, shelves = listOf(own("music"), own("audiobooks"))), actions) { calls += "delete:$it" }
        }
        compose.onNodeWithText("Nothing to listen to yet").assertExists()
        for (id in listOf("c:music", "c:audiobooks")) {
            compose.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasTestTag(app.granger.library.collectionMenuTag(id)))
            compose.onNodeWithTag(app.granger.library.collectionMenuTag(id)).performClick()
            compose.onNodeWithText("Delete").performClick()
            compose.onNodeWithText("Delete").performClick()
        }
        assertThat(calls).containsExactly("delete:c:music", "delete:c:audiobooks").inOrder()
    }

    @Test fun theShelvesHaveTheLibrarysRows() {
        val ui = ListenUi(
            nowPlaying = null,
            shelves = listOf(
                KindRow("music", app.granger.UiText.Raw("Music"), "music", listOf(row("music", "Phone"))),
                KindRow("audiobooks", app.granger.UiText.Raw("Audiobooks"), "audiobooks", listOf(row("audiobooks", "LibriVox"))),
            ),
        )
        compose.setContent { ListenContent(ui, actions) }
        compose.onNodeWithText("Nothing to listen to yet").assertDoesNotExist()
        compose.onNodeWithText("All music").performClick()
        compose.onNodeWithText("Phone").performClick()
        compose.onNodeWithText("All audiobooks").performClick()
        compose.onNodeWithText("LibriVox").performClick()
        // A shelf collapses, as in the Library.
        compose.onNodeWithText("Music").performClick()
        compose.onNodeWithText("All music").assertDoesNotExist()
        assertThat(calls).containsExactly("music:null", "music:c:Phone", "audiobooks:null", "audiobooks:c:LibriVox").inOrder()
    }

    @Test fun theNowPlayingCardOpensThePlayerAndPlays() {
        val card = NowPlayingCard(NowPlayingCard.NOW_PLAYING, app.granger.UiText.Raw("Blue in Green"), app.granger.UiText.Raw("Miles Davis"), null, CardKind.MUSIC, live = true, playing = true)
        val music = KindRow("music", app.granger.UiText.Raw("Music"), "music", listOf(row("music", "Phone")))
        compose.setContent { ListenContent(ListenUi(card, shelves = listOf(music)), actions) }
        compose.onNodeWithText("Now playing").assertExists()
        compose.onNodeWithText("Blue in Green").performClick()
        compose.onNodeWithContentDescription("Pause").performClick()
        // The header: Get more, and the phone's own music in the overflow.
        compose.onNodeWithContentDescription("Get more").performClick()
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Find music on this phone").performClick()
        assertThat(calls).containsExactly("player", "playPause", "more", "phone").inOrder()
    }
}
