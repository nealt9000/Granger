package app.granger.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.granger.FakeBookshelf
import app.granger.FakeLibrary
import app.granger.FakeRailHidden
import app.granger.FakeRailPins
import app.granger.FakeReadingSessions
import app.granger.book
import app.granger.core.library.HistoryEntry
import app.granger.online.Availability
import app.granger.online.LocalMarks
import app.granger.online.LocalReach
import app.granger.online.MarkSource
import app.granger.online.MarkTags
import app.granger.online.ReachControl
import app.granger.online.ReachState
import app.granger.pack
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** History greys the pages that need the internet while it can't be reached (GRA-074, finding 4). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HistoryOfflineTest {
    @get:Rule val compose = createComposeRule()

    private object Marks : MarkSource {
        override val version = MutableStateFlow(0)
        override suspend fun of(packId: String, path: String) = if (path == "Kept") Availability.OnPhone(true) else Availability.Online
    }

    private class Reach(start: ReachState) : ReachControl {
        override val state = MutableStateFlow(start)
        override fun setLocalOnly(on: Boolean) { state.value = if (on) ReachState.LOCAL_ONLY else ReachState.ONLINE }
    }

    private val reach = Reach(ReachState.LOCAL_ONLY)
    private val opened = mutableListOf<Long>()
    private val asked = mutableListOf<String>()

    private fun history() {
        val library = FakeLibrary().apply { packList.value = listOf(pack("w", "Wikipedia")) }
        val shelf = FakeBookshelf().apply { bookList.value = listOf(book("book:granger:1", "Emma", author = "Jane Austen")) }
        val sessions = FakeReadingSessions().apply {
            historyList.value = listOf(HistoryEntry("w", "Web", "Web", 3L), HistoryEntry("w", "Kept", "Kept", 2L), HistoryEntry("book:granger:1", "", "Emma", 1L))
        }
        val vm = HistoryViewModel(sessions, library, shelf, FakeRailPins(), FakeRailHidden())
        compose.setContent {
            CompositionLocalProvider(LocalMarks provides Marks, LocalReach provides reach) {
                HistoryScreen(vm, onOpenTab = { opened += it }, onBack = {}, onNeedsInternet = { _, path, _ -> asked += path })
            }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithTag(MarkTags.NEEDS_INTERNET, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() || reach.state.value.online }
    }

    @Test fun offlineOnlyThePageReadOnlineGreysAndSaysWhatItTakes() {
        history()
        compose.onAllNodesWithTag(MarkTags.NEEDS_INTERNET, useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithText("Web").performClick()
        compose.runOnIdle { assertThat(asked).containsExactly("Web"); assertThat(opened).isEmpty() }
        for (title in listOf("Kept", "Emma")) { compose.onNodeWithText(title).performClick(); compose.waitForIdle() }
        compose.runOnIdle { assertThat(asked).containsExactly("Web"); assertThat(opened).hasSize(2) }
    }

    @Test fun onlineNothingGreys() {
        reach.setLocalOnly(false)
        history()
        compose.onAllNodesWithTag(MarkTags.NEEDS_INTERNET, useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("Web").performClick()
        compose.runOnIdle { assertThat(asked).isEmpty(); assertThat(opened).hasSize(1) }
    }
}
