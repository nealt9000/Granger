package app.granger.music

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.granger.R
import app.granger.core.library.PlaylistItem
import kotlin.math.sign

internal const val PLAYLIST_DRAG_HANDLE = "playlist-drag-handle"

/** Songs start after the page's Play and Shuffle row. */
private const val FIRST_ROW = 1

/** Scroll speed at the list's edge: pixels a second for each pixel the dragged row is past it. */
private const val EDGE_SPEED = 12f

/**
 * Dragging a playlist's songs into another order. [rows] is the order on screen: the playlist's own, except while a row
 * is dragged. The row follows the finger, and takes a neighbour's place once its edge passes that row's middle.
 */
@Stable
internal class PlaylistDrag(private val list: LazyListState, items: List<PlaylistItem>, private val onMove: (from: Int, to: Int) -> Unit) {
    var rows by mutableStateOf(items)
        private set
    private var saved = items
    private var dragged by mutableStateOf<PlaylistItem?>(null)

    /** Where the finger holds the dragged row's top, in the list's viewport. */
    private var top by mutableFloatStateOf(0f)

    val dragging: Boolean get() = dragged != null
    fun isDragged(item: PlaylistItem) = item == dragged

    fun key(item: PlaylistItem) = "${item.ordinal}:${item.track.id}"

    /** The playlist changed: show it, dropping a drag that began in the old order. */
    fun sync(items: List<PlaylistItem>) {
        if (items == saved) return
        saved = items
        cancel()
    }

    fun start(item: PlaylistItem) {
        if (dragging) return
        top = info(item)?.offset?.toFloat() ?: return
        dragged = item
    }

    fun dragBy(dy: Float) {
        if (!dragging) return
        top += dy
        settle()
    }

    fun cancel() {
        dragged = null
        rows = saved
    }

    fun drop() {
        settle()
        val item = dragged ?: return
        val to = saved[rows.indexOf(item)].ordinal
        dragged = null
        if (to == item.ordinal) return
        // The order the playlist is about to have, so nothing jumps while it's saved.
        saved = moved(saved, item.ordinal, to)
        rows = saved
        onMove(item.ordinal, to)
    }

    /** How far to draw the dragged row from its place in the list. */
    fun translation(): Float {
        val at = dragged?.let(::info) ?: return 0f
        return drawnTop() - at.offset
    }

    /** Moves the dragged row to the place it's held over. */
    fun settle() {
        val item = dragged ?: return
        val at = info(item) ?: return
        val from = rows.indexOf(item)
        // The last move isn't laid out yet, so these offsets are the old order's: the next layout settles it.
        if (at.index != from + FIRST_ROW) return
        val songs = list.layoutInfo.visibleItemsInfo.filter { it.index >= FIRST_ROW }
        val y = drawnTop()
        val to = songs.lastOrNull { it.index > at.index && y + at.size > it.offset + it.size / 2f }
            ?: songs.firstOrNull { it.index < at.index && y < it.offset + it.size / 2f }
            ?: return
        // The list keeps its first visible row in place by key; moving that row would scroll the page along with it.
        if (minOf(at.index, to.index) <= list.firstVisibleItemIndex) {
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
        rows = rows.toMutableList().apply { add(to.index - FIRST_ROW, removeAt(from)) }
    }

    /** How far the dragged row is held past the list's top (negative) or bottom edge. */
    fun past(): Float {
        val at = dragged?.let(::info) ?: return 0f
        val view = list.layoutInfo
        val bottom = view.viewportEndOffset - view.afterContentPadding
        return when {
            top < view.viewportStartOffset -> top - view.viewportStartOffset
            top + at.size > bottom -> top + at.size - bottom
            else -> 0f
        }
    }

    /** [top], kept among the songs. */
    private fun drawnTop(): Float {
        val seen = list.layoutInfo.visibleItemsInfo
        val first = seen.firstOrNull { it.index == FIRST_ROW }?.offset?.toFloat()
        val last = seen.firstOrNull { it.index == rows.lastIndex + FIRST_ROW }?.offset?.toFloat()
        return top.coerceAtMost(last ?: top).coerceAtLeast(first ?: Float.NEGATIVE_INFINITY)
    }

    private fun info(item: PlaylistItem) = key(item).let { key -> list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } }
}

/** [items] once the entry at ordinal [from] is at [to]; the entries between shift by one, those with no row included. */
internal fun moved(items: List<PlaylistItem>, from: Int, to: Int): List<PlaylistItem> = items.map {
    val o = it.ordinal
    it.copy(
        ordinal = when {
            o == from -> to
            o in (from + 1)..to -> o - 1
            o in to until from -> o + 1
            else -> o
        },
    )
}.sortedBy { it.ordinal }

@Composable
internal fun rememberPlaylistDrag(list: LazyListState, items: List<PlaylistItem>, onMove: (from: Int, to: Int) -> Unit): PlaylistDrag {
    val move by rememberUpdatedState(onMove)
    val drag = remember(list) { PlaylistDrag(list, items) { from, to -> move(from, to) } }
    LaunchedEffect(items) { drag.sync(items) }
    if (drag.dragging) LaunchedEffect(Unit) { snapshotFlow { list.layoutInfo }.collect { drag.settle() } }
    // Held past an edge, the list scrolls that way until its end.
    val edge by remember(drag) { derivedStateOf { sign(drag.past()) } }
    if (edge != 0f) LaunchedEffect(edge) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val step = drag.past() * EDGE_SPEED * (now - last) / 1e9f
            last = now
            if (list.dispatchRawDelta(step) == 0f && step != 0f) break
        }
    }
    return drag
}

/** A song row's handle: it drags at once, with no long press, so the row's menu and the page's scroll stay out of it. */
@Composable
internal fun PlaylistDragHandle(drag: PlaylistDrag, item: PlaylistItem) {
    Box(
        Modifier.size(48.dp).testTag(PLAYLIST_DRAG_HANDLE).pointerInput(drag, item) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                drag.start(item)
                var dropped = false
                try {
                    dropped = drag(down.id) { change ->
                        val dy = change.positionChange().y
                        change.consume()
                        drag.dragBy(dy)
                    }
                } finally {
                    // Cancelled too when the row goes away under the finger.
                    if (drag.isDragged(item)) { if (dropped) drag.drop() else drag.cancel() }
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_drag_handle), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
