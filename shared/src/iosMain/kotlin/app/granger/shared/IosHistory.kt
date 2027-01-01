package app.granger.shared

import app.granger.core.library.Book
import app.granger.core.library.BookIds
import app.granger.core.library.Bookmark
import app.granger.core.library.HistoryEntry
import app.granger.core.library.Pack
import app.granger.core.library.PackStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** A History or Saved row. [source] is the pack's title or the book's author; null once the pack or book is removed. */
data class HistoryRow(val packId: String, val path: String, val title: String, val source: String?, val available: Boolean) {
    val isBook: Boolean get() = BookIds.isBook(packId)
}

data class HistoryUi(val history: List<HistoryRow>, val saved: List<HistoryRow>)

/** The History and Saved screens' rows, as Android's `HistoryViewModel` builds them. */
class IosHistory internal constructor(
    history: Flow<List<HistoryEntry>>,
    bookmarks: Flow<List<Bookmark>>,
    packs: Flow<List<Pack>>,
    books: Flow<List<Book>>,
    scope: CoroutineScope,
) {
    private val filter = MutableStateFlow("")

    /** Null until loaded. Rows in missing, damaged or removed packs stay listed but disabled. */
    val ui: StateFlow<HistoryUi?> = combine(history, bookmarks, packs, books, filter) { history, bookmarks, packs, books, filter ->
        val byId = packs.associateBy { it.id }
        val booksById = books.associateBy { it.id }
        val needle = filter.trim()
        HistoryUi(
            history = history.sortedByDescending { it.openedAt }.map { row(it.packId, it.path, it.title, byId, booksById) }
                .filter { needle.isEmpty() || it.title.contains(needle, ignoreCase = true) || it.source.orEmpty().contains(needle, ignoreCase = true) },
            saved = bookmarks.map { row(it.packId, it.path, it.title, byId, booksById) },
        )
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** Narrows History to titles or pack titles containing [text], ignoring case. Saved stays unfiltered. */
    fun setFilter(text: String) {
        filter.value = text
    }

    private fun row(packId: String, path: String, title: String, packs: Map<String, Pack>, books: Map<String, Book>): HistoryRow {
        if (BookIds.isBook(packId)) {
            val book = books[packId]
            return HistoryRow(packId, path, book?.title ?: title, book?.author, book?.status == PackStatus.OK)
        }
        val pack = packs[packId]
        return HistoryRow(packId, path, title, pack?.title, pack?.status == PackStatus.OK)
    }
}
