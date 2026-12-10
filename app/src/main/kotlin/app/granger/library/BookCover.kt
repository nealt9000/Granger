package app.granger.library

import app.granger.invoke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.granger.core.library.Book
import app.granger.core.library.BookFormat
import app.granger.shell.rememberRailCover
import app.granger.theme.MediaTile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A cover for a book that has no cover file of its own yet (a Gutenberg book not yet opened: [GutenbergCovers]); null
 * when there is none. Called off the main thread.
 */
val LocalPackCovers = staticCompositionLocalOf<suspend (Book) -> String?> { { null } }

/**
 * A 2:3 book cover. The cover file is decoded off the main thread, bounds-checked and sized for the cell; with no
 * cover, or one that won't decode, the [MediaTile]: the title over a lantern rule, the same in Field and Night (a cover is an object).
 */
@Composable
fun BookCover(book: Book, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp))) {
        val path = rememberCoverPath(book)
        val cover = rememberRailCover(path, maxWidth)
        if (cover != null) {
            Image(cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            MediaTile(book.title, kind = null)
        }
    }
}

/**
 * The cover file to show for [book]: its own, else the pack's ([LocalPackCovers]), else null for the [MediaTile].
 *
 * Kept per book (Plan LB3 round 2, Neal's Pixel 2026-12-10): `produceState` remembers its value without keys, so when a
 * slot moved on to another book (Continue's large tile, as a textbook became the newest) the earlier book's cover
 * stayed, and a textbook, which has no cover, showed another item's picture.
 */
@Composable
internal fun rememberCoverPath(book: Book): String? {
    val packCovers = LocalPackCovers.current
    val path = remember(book.id, book.coverPath) { mutableStateOf(book.coverPath) }
    LaunchedEffect(book.id, book.coverPath) {
        if (path.value == null) path.value = withContext(Dispatchers.IO) { packCovers(book) }
    }
    return path.value
}

/** What a book's cell says about its format: nothing for an e-book; "PDF", and whether a scan can't be searched. */
fun formatLabel(book: Book): app.granger.UiText? = when {
    book.format != BookFormat.PDF -> null
    book.searchable -> app.granger.UiText.Raw("PDF")
    else -> app.granger.UiText.Res(app.granger.R.string.library_pdf_not_searchable)
}
