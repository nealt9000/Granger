package app.granger.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import app.granger.search.MovedRows.Row
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A tap on a result that just slid under the finger opens nothing (GRA-074, finding 6). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MovedRowsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aRowIsMovedOnlyWhereAnotherWasLessThanAMomentAgo() {
        val before = listOf(Row("lake", 0, 50))
        val after = listOf(Row("park", 0, 50), Row("lake", 50, 100))
        val moved = MovedRows()
        moved.shows(before, 0)
        moved.shows(after, 1000)
        assertThat(moved.movedUnder(10, after, 1100)).isTrue()
        // Nothing was there before, so nothing else was meant.
        assertThat(moved.movedUnder(60, after, 1100)).isFalse()
        assertThat(moved.movedUnder(10, after, 1000 + MovedRows.SETTLE_MS)).isFalse()
        // Laid out but not yet noted.
        assertThat(moved.movedUnder(10, before, 2000)).isTrue()
    }

    @Test fun scrollingIsNoSurprise() {
        val moved = MovedRows()
        moved.shows(listOf(Row("a", 0, 50), Row("b", 50, 100)), 0)
        val scrolled = listOf(Row("b", 0, 50), Row("c", 50, 100))
        moved.scrolledTo(scrolled)
        assertThat(moved.movedUnder(10, scrolled, 10)).isFalse()
    }

    private var rows by mutableStateOf(listOf("lake") + (1..30).map { "row $it" })
    private val opened = mutableListOf<String>()

    private fun list() {
        compose.setContent {
            val state = rememberLazyListState()
            LazyColumn(Modifier.fillMaxSize().testTag("list").ignoreTapsOnMovedRows(state), state = state) {
                items(rows, key = { it }) { row -> Box(Modifier.fillMaxWidth().height(50.dp).testTag(row).clickable { opened += row }) }
            }
        }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
    }

    private fun tapTheTop() = compose.onNodeWithTag("list").performTouchInput { click(Offset(20f, 10f)) }

    /** "park" takes "lake"'s place, as a slower section's rows do. */
    private fun parkLands() {
        compose.runOnIdle { rows = listOf("park") + rows.drop(1) }
        compose.waitForIdle()
    }

    @Test fun aTapAsARowTakesAnothersPlaceIsIgnoredAndTheNextOneOpensIt() {
        list()
        tapTheTop()
        compose.runOnIdle { assertThat(opened).containsExactly("lake") }
        parkLands()
        tapTheTop()
        compose.runOnIdle { assertThat(opened).containsExactly("lake") }
        compose.mainClock.advanceTimeBy(MovedRows.SETTLE_MS)
        tapTheTop()
        compose.runOnIdle { assertThat(opened).containsExactly("lake", "park").inOrder() }
    }

    @Test fun talkBacksTapAndAScrollStillWorkRightAfterAMove() {
        list()
        parkLands()
        compose.onNodeWithTag("park").performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertThat(opened).containsExactly("park") }
        compose.onNodeWithTag("list").performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithTag("park").assertDoesNotExist()
        compose.runOnIdle { assertThat(opened).containsExactly("park") }
    }

    @Test fun aTapRightAfterAFingersScrollOpensTheRow() {
        list()
        compose.onNodeWithTag("list").performTouchInput {
            down(Offset(20f, 200f))
            repeat(4) { moveBy(Offset(0f, -30f)) }
            // Held still before the up, so there's no fling left to stop.
            advanceEventTime(200)
            up()
        }
        compose.waitForIdle()
        tapTheTop()
        compose.runOnIdle { assertThat(opened).hasSize(1); assertThat(opened.single()).isNotEqualTo("lake") }
    }
}
