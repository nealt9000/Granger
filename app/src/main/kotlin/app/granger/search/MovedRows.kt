package app.granger.search

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput

/**
 * What each place in a list showed lately, to tell a tap meant for the row that was there from one for the row that is
 * (Plan O7: "Lago Turkana" tapped as a slower section landed above it, "Parques nacionales del lago Turkana" opened).
 */
internal class MovedRows {
    data class Row(val key: Any, val top: Int, val bottom: Int)

    private class Past(val rows: List<Row>, val until: Long)

    private var last: List<Row> = emptyList()
    private val past = ArrayDeque<Past>()

    /** The list shows [rows] since [at] (ms). */
    fun shows(rows: List<Row>, at: Long) {
        if (rows == last) return
        past.addLast(Past(last, at))
        last = rows
        forget(at)
    }

    /** The list was scrolled to [rows]: the finger moved them, so nothing here is a surprise. */
    fun scrolledTo(rows: List<Row>) {
        past.clear()
        last = rows
    }

    /** Whether [rows], on screen at [at], have another row at [y] than was there less than [SETTLE_MS] ago. */
    fun movedUnder(y: Int, rows: List<Row>, at: Long): Boolean {
        forget(at)
        val key = rows.at(y) ?: return false
        return (past.map { it.rows } + listOf(last)).any { was -> was.at(y).let { it != null && it != key } }
    }

    private fun forget(at: Long) {
        while (past.isNotEmpty() && at - past.first().until >= SETTLE_MS) past.removeFirst()
    }

    private fun List<Row>.at(y: Int): Any? = firstOrNull { y >= it.top && y < it.bottom }?.key

    companion object {
        /** About the time it takes to see a row move and hold back a tap already on its way. */
        const val SETTLE_MS = 400L
    }
}

private fun LazyListState.rows() = layoutInfo.visibleItemsInfo.map { MovedRows.Row(it.key, it.offset, it.offset + it.size) }

/**
 * Ignores a tap on a place in [list] whose row was another a moment ago ([MovedRows]). Scrolling still works, and
 * TalkBack's own taps, which name their row, always open it.
 */
@Composable
internal fun Modifier.ignoreTapsOnMovedRows(list: LazyListState): Modifier {
    val moved = remember(list) { MovedRows() }
    LaunchedEffect(list) {
        var wasScrolling = false
        snapshotFlow { list.rows() to list.isScrollInProgress }.collect { (rows, scrolling) ->
            // A scroll's last step and its end can arrive as one, so the first rows after a scroll are the scroll's too.
            if (scrolling || wasScrolling) moved.scrolledTo(rows) else moved.shows(rows, withFrameMillis { it })
            wasScrolling = scrolling
        }
    }
    return pointerInput(list) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (list.isScrollInProgress || !moved.movedUnder(down.position.y.toInt(), list.rows(), down.uptimeMillis)) return@awaitEachGesture
            // The up is taken before the row sees it, so it's no tap; a drag still reaches the list.
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (!list.isScrollInProgress) event.changes.forEach { if (it.changedToUpIgnoreConsumed()) it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}
