package app.granger.search

import app.granger.core.catalog.BookEntry
import app.granger.core.catalog.CatalogSource
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.Downloads
import app.granger.core.downloads.EnqueueResult
import app.granger.core.library.Book
import app.granger.core.library.BookOrigin
import app.granger.core.research.DescriptionQuery
import app.granger.core.research.ResearchLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/**
 * A row of "Books that match" (GRA-226). [bookId] is the catalog's; [shelfId] the book on the phone, null when it isn't
 * there; [bytes] what Download fetches; [coming] while it is queued or downloading.
 */
data class BookCard(
    val bookId: String,
    val title: String,
    val author: String,
    val excerpt: String,
    val url: String,
    val bytes: Long,
    val shelfId: String? = null,
    val coming: Boolean = false,
)

/** Where Search's "Books that match" come from, and what Download does (GRA-226). */
interface BookCardSource {
    /** The books matching [query]; none unless it asks for a book ([BookCue]). */
    suspend fun cards(query: String): List<BookCard>

    /** Download: queues the book; false when it couldn't be. */
    suspend fun keep(card: BookCard): Boolean
}

/**
 * One query embedding for Best matches and the book cards, which ask for the same text at once: the second asker waits
 * for the first one's vector and takes it. An asker never gets its own vector back, so Best matches' timing of the
 * embedder stays true on a search run again.
 */
class SharedEmbedding(private val embed: suspend (String) -> FloatArray?) {
    enum class Asker { BEST, CARDS }

    private val mutex = Mutex()
    private var kept: Triple<String, Asker, FloatArray>? = null

    suspend fun of(text: String, asker: Asker): FloatArray? = mutex.withLock {
        val last = kept
        kept = null
        if (last != null && last.first == text && last.second != asker) return@withLock last.third
        embed(text)?.also { kept = Triple(text, asker, it) }
    }
}

class BookCardFinder(
    private val cards: BookCards,
    private val catalog: CatalogSource,
    /** The shelf's books. */
    private val shelf: Flow<List<Book>>,
    private val downloads: Downloads,
    /** The query's vector; null with search by meaning off, on a slow phone or without the model. */
    private val embed: suspend (String) -> FloatArray?,
    /** The sha256 of the embedding model on the phone; null without one. */
    private val embedder: suspend () -> String?,
    private val root: suspend () -> String?,
    private val wifiOnly: () -> Boolean,
) : BookCardSource {
    override suspend fun cards(query: String): List<BookCard> {
        if (!BookCue.asks(query)) return emptyList()
        val catalog = catalog.state.value.catalog ?: return emptyList()
        val model = embedder() ?: return emptyList()
        if (!cards.ready(model)) return emptyList()
        val vector = embed(DescriptionQuery.forMeaning(query)) ?: return emptyList()
        val installed = shelf.first().filter { it.origin == BookOrigin.GRANGER && !it.hidden }.associateBy { it.sourceRef }
        val listed = catalog.books.associateBy(BookEntry::id)
        val found = cards.top(vector, model, listed.keys, installed.keys, ResearchLanguage.of(query).map { it.tag })
        val coming = downloads.records.first()
            .filter { it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING }.mapTo(HashSet()) { it.itemId }
        return found.map { card ->
            val book = installed[card.bookId]
            val entry = listed[card.bookId]
            BookCard(
                card.bookId, book?.title ?: entry?.title.orEmpty(), book?.author ?: entry?.author.orEmpty(), card.excerpt, card.url,
                bytes = entry?.sizeBytes ?: 0, shelfId = book?.id, coming = book == null && card.bookId in coming,
            )
        }
    }

    override suspend fun keep(card: BookCard): Boolean {
        val entry = catalog.state.value.catalog?.books?.firstOrNull { it.id == card.bookId } ?: return false
        val root = root() ?: return false
        val result = try {
            downloads.enqueue(entry, root, wifiOnly())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        return result == EnqueueResult.Queued || result == EnqueueResult.AlreadyActive
    }
}
