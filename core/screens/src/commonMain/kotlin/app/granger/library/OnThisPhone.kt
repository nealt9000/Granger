package app.granger.library

import app.granger.core.library.isBookPack

import app.granger.UiText
import app.granger.core.catalog.BookEntry
import app.granger.core.catalog.BookSet
import app.granger.core.catalog.Catalog
import app.granger.core.catalog.PackEntry
import app.granger.core.catalog.Shelves
import app.granger.core.library.Book
import app.granger.core.library.BookOrigin
import app.granger.core.library.BookPosition
import app.granger.core.library.CollectionRow
import app.granger.core.library.Filing
import app.granger.core.library.HistoryEntry
import app.granger.core.library.IndexPages
import app.granger.core.library.KeptArticle
import app.granger.core.library.Pack
import app.granger.core.library.PackBooks
import app.granger.core.library.PackStatus
import app.granger.core.library.isPackBook
import app.granger.core.library.onShelf
import app.granger.online.OnlineSources
import app.granger.sources.KiwixList

/**
 * The catalog's entry for the installed [pack] (Plan LB2: the one match both phones use): by its ZIM's UUID, then by its
 * ZIM name. Null with no catalog, or for a pack the catalog doesn't list (copied onto the phone).
 */
fun catalogEntryOf(pack: Pack, catalog: Catalog?): PackEntry? {
    val all = catalog?.packs ?: return null
    return all.firstOrNull { it.zimUuid == pack.id } ?: all.firstOrNull { pack.name.isNotBlank() && it.zimName == pack.name }
}

/** Library's two sides (Plan LB2): what's kept here, and the shelves to get more from. */
enum class LibrarySide { ON_PHONE, GET_MORE }

/** Which side Library was last on (builder's call 1); null before the first choice. */
interface LibrarySidePrefs {
    var side: LibrarySide?
}

/** A side kept for as long as the app runs (tests, and a phone without stored prefs). */
class MemoryLibrarySidePrefs(override var side: LibrarySide? = null) : LibrarySidePrefs

/** A pack on this phone, as its shelf lists it, with the page being read in it when there is one (Continue's line). */
data class PhonePack(val pack: Pack, val reading: ContinueItem.Page? = null) {
    val bytes: Long get() = pack.sizeBytes
}

/** A collection's books on one shelf ([books] of them, [bytes] on the phone), opening the whole collection. */
data class PhoneCollection(val row: CollectionRow, val books: Int, val bytes: Long) {
    val id: String get() = row.collection.id
}

/**
 * A shelf on this phone (Plan LB2, board D): its packs, its books by collection and its kept articles. [shelf] is null
 * for Your files: imports, archive.org's texts, the user's own collections and packs the catalog doesn't list.
 */
data class PhoneShelf(
    val shelf: ShelfDef?,
    val packs: List<PhonePack> = emptyList(),
    val collections: List<PhoneCollection> = emptyList(),
    val kept: List<KeptArticle> = emptyList(),
) {
    val bytes: Long get() = packs.sumOf { it.bytes } + collections.sumOf { it.bytes } + kept.sumOf { it.bytes }
    val books: Int get() = collections.sumOf { it.books }

    /** How many things are here, for Get more's "1 here": each pack, each collection and each kept article. */
    val count: Int get() = packs.size + collections.size + kept.size
    val isEmpty: Boolean get() = count == 0

    /** "2 packs · 3 books · 2 articles", each only when there's one. */
    val line: UiText get() = KiwixList.dotted(
        listOfNotNull(
            if (packs.isNotEmpty()) UiText.Plural("sources_packs", packs.size, packs.size) else null,
            if (books > 0) UiText.Plural("common_books", books, books) else null,
            if (kept.isNotEmpty()) UiText.Plural("lb2_articles", kept.size, kept.size) else null,
        ),
    )
}

/** On this phone (Plan LB2): the shelves where something is kept, in the shelves' order, then Your files. */
data class OnThisPhoneUi(val shelves: List<PhoneShelf> = emptyList(), val yourFiles: PhoneShelf = PhoneShelf(null)) {
    val totalBytes: Long get() = shelves.sumOf { it.bytes }
    val isEmpty: Boolean get() = shelves.isEmpty() && yourFiles.isEmpty

    fun shelf(id: String): PhoneShelf? = shelves.firstOrNull { it.shelf?.id == id }

    /** How many things shelf [id] holds here (0 when none). */
    fun here(id: String): Int = shelf(id)?.count ?: 0
}

/**
 * Continue on Library's On this phone (Plan LB2 call 4): books being read and pack pages, most recent first. A page is
 * a pack's latest page that isn't its main page or an index page (Home's rule).
 */
sealed interface ContinueItem {
    val at: Long
    val key: String

    data class BookItem(val book: Book, val progress: Float, override val at: Long) : ContinueItem {
        override val key: String get() = "book:${book.id}"
    }

    data class Page(val packId: String, val packTitle: String, val path: String, val title: String, override val at: Long) : ContinueItem {
        override val key: String get() = "page:$packId"
    }
}

/**
 * Where each local thing goes (Plan LB2, builder's calls 3 and 5), and Continue (call 4). Pure: both phones draw from it.
 */
object OnThisPhone {
    /** Continue holds this many at most (call 4). */
    const val CONTINUE = 8

    private val IDS = LibraryShelves.ALL.mapTo(HashSet()) { it.id }

    /**
     * A book set's shelf (call 5): the shelf its books' domains name most, else by the catalog's `shelf`: Literature for
     * literature and children's books, Science & math for learning, Making for manuals, otherwise Games & hobbies.
     */
    fun shelfOfSet(set: BookSet): String =
        set.books.map { it.domain }.filter { it in IDS }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            ?: shelfOfKind(set.shelf)

    /** The shelf for a catalog `shelf` kind with no domain (call 5). */
    fun shelfOfKind(kind: String): String = when (kind) {
        Shelves.LITERATURE, Shelves.CHILDREN -> LibraryShelves.LITERATURE
        Shelves.LEARNING -> LibraryShelves.SCIENCE
        Shelves.MANUALS -> LibraryShelves.MAKING
        else -> LibraryShelves.GAMES
    }

    /**
     * A catalog book's shelf (calls 3 and 5): its domain when that names a shelf; a reading edition's, the shelf of the
     * pack it replaces; a set book's, its set's; else Literature (Granger Classics and the rest of Granger's own).
     */
    fun shelfOfEntry(book: BookEntry, catalog: Catalog?): String {
        book.domain.takeIf { it in IDS }?.let { return it }
        if (catalog != null) {
            LibraryShelves.editionShelf(book, catalog)?.let { return it }
            if (book.inSet) catalog.bookSet(book.bookSet)?.let { return shelfOfSet(it) }
        }
        return LibraryShelves.LITERATURE
    }

    /**
     * A book on the phone's shelf (call 3): a Granger book by its catalog entry ([shelfOfEntry]), a pack book by its
     * pack's catalog entry, a Gutenberg book on Literature when the catalog doesn't list its pack. Null (Your files) for
     * imports, archive.org's texts and the books of a pack the catalog doesn't list.
     */
    fun shelfOfBook(book: Book, catalog: Catalog?): String? = when {
        book.origin == BookOrigin.GRANGER -> (catalog?.item(book.sourceRef) as? BookEntry)?.let { shelfOfEntry(it, catalog) } ?: LibraryShelves.LITERATURE
        book.origin.isPackBook -> {
            val name = PackBooks.packNameOf(book)
            catalog?.packs?.firstOrNull { it.zimName == name }?.let(LibraryShelves::shelfOf)
                ?: if (book.origin == BookOrigin.GUTENBERG) LibraryShelves.LITERATURE else null
        }
        else -> null
    }

    /** What a book takes on the phone by itself: a pack's book is in its pack unless it's held without it (Plan BK). */
    private fun ownBytes(book: Book): Long = if (!book.origin.isPackBook || book.loose != null) book.sizeBytes else 0L

    /**
     * On this phone from what's here: [packs] (Library's), the books' collections ([bookCollections], the Library's books
     * kind with its folders' children), [kept] articles (on General reference: they're Wikipedia's) and Continue's
     * [pages] (one per pack, for its line). Each book counts once toward a size.
     */
    fun of(
        catalog: Catalog?,
        packs: List<Pack>,
        bookCollections: List<CollectionRow>,
        kept: List<KeptArticle>,
        pages: List<ContinueItem.Page> = emptyList(),
    ): OnThisPhoneUi {
        val packsOn = HashMap<String?, MutableList<PhonePack>>()
        val collectionsOn = HashMap<String?, MutableList<PhoneCollection>>()
        val counted = HashSet<String>()
        val shownPacks = HashSet<String>()
        fun bytesOf(books: List<Book>) = books.sumOf { if (counted.add(it.id)) ownBytes(it) else 0L }
        val rows = bookCollections.filter { it.children.isEmpty() && (it.collection.userCreated || it.books.isNotEmpty() || it.packs.isNotEmpty()) }
            .distinctBy { it.collection.id }
        for (row in rows) {
            val books = row.books.filter { it.onShelf && it.status == PackStatus.OK }
            if (row.collection.userCreated || row.collection.defaultKey == null) {
                if (row.collection.userCreated || books.isNotEmpty()) collectionsOn.getOrPut(null) { mutableListOf() } += PhoneCollection(row, books.size, bytesOf(books))
                continue
            }
            val bookPacks = row.packs.filter { it.status == PackStatus.OK }
            if (bookPacks.isNotEmpty()) {
                // A book pack's collection: on its pack's shelf, the pack's size with its books.
                val shelf = bookPacks.firstNotNullOfOrNull { catalogEntryOf(it, catalog) }?.let(LibraryShelves::shelfOf)
                shownPacks += bookPacks.map { it.id }
                val size = bookPacks.sumOf { p -> if (counted.add("pack:${p.id}")) p.sizeBytes else 0L } + bytesOf(books)
                collectionsOn.getOrPut(shelf) { mutableListOf() } += PhoneCollection(row, books.size, size)
                continue
            }
            books.groupBy { shelfOfBook(it, catalog) }.forEach { (shelf, those) ->
                collectionsOn.getOrPut(shelf) { mutableListOf() } += PhoneCollection(row, those.size, bytesOf(those))
            }
        }
        val reading = pages.associateBy { it.packId }
        for (pack in packs) {
            if (pack.status != PackStatus.OK || pack.id in shownPacks || OnlineSources.isOnline(pack.id) || Filing.isSuperseded(pack)) continue
            val shelf = catalogEntryOf(pack, catalog)?.let(LibraryShelves::shelfOf)
            packsOn.getOrPut(shelf) { mutableListOf() } += PhonePack(pack, reading[pack.id])
        }
        fun shelfOf(def: ShelfDef?, id: String?) = PhoneShelf(
            def,
            packsOn[id].orEmpty().sortedBy { it.pack.title.lowercase() },
            collectionsOn[id].orEmpty().sortedBy { it.row.collection.name.lowercase() },
            if (id == LibraryShelves.REFERENCE) kept else emptyList(),
        )
        return OnThisPhoneUi(
            shelves = LibraryShelves.ALL.map { shelfOf(it, it.id) }.filterNot { it.isEmpty },
            yourFiles = shelfOf(null, null),
        )
    }

    /**
     * Continue's pack pages (call 4) from [history] (newest first): for each OK pack on the phone, its latest page that
     * isn't the pack's main page ([mainPaths], by pack id) or an index page. Books, online sources and unknown packs
     * aren't pages.
     */
    fun pages(
        history: List<HistoryEntry>,
        packs: List<Pack>,
        mainPaths: Map<String, String>,
        /**
         * Plan LB3: whether a textbook's pages count. Library's Continue shows the textbook as a book, so leaves them out;
         * the iPhone's Home, which shows no books, keeps them ("Algebra · 3.4: Solving Inequalities", the page's title).
         */
        textbookPages: Boolean = false,
    ): List<ContinueItem.Page> {
        val byId = packs.filter { it.status == PackStatus.OK && !OnlineSources.isOnline(it.id) }.associateBy { it.id }
        val seen = HashSet<String>()
        return history.sortedByDescending { it.openedAt }.mapNotNull { h ->
            val pack = byId[h.packId] ?: return@mapNotNull null
            if (h.path.isEmpty() || h.packId in seen || h.path == mainPaths[h.packId] || IndexPages.isIndex(h.path)) return@mapNotNull null
            // A textbook's pages (Plan LB3) continue as the book, from its place, not as loose pages of its pack.
            if (!textbookPages && pack.isBookPack && app.granger.core.library.TextbookPaths.isTextbookPath(h.path)) return@mapNotNull null
            seen += h.packId
            ContinueItem.Page(h.packId, pack.title, h.path, h.title.ifBlank { h.path.substringAfterLast('/') }, h.openedAt)
        }
    }

    /**
     * Continue (call 4): books on the shelf opened and not finished, and [pages], most recent first, [CONTINUE] at most.
     */
    fun continuing(books: List<Book>, positions: Map<String, BookPosition>, pages: List<ContinueItem.Page>): List<ContinueItem> {
        val reading = books.filter { it.onShelf && it.status == PackStatus.OK }.mapNotNull { b ->
            positions[b.id]?.takeIf { it.totalProgression < ReadingShelf.FINISHED }?.let { ContinueItem.BookItem(b, it.totalProgression.toFloat(), it.updatedAt) }
        }
        return (reading + pages).sortedByDescending { it.at }.take(CONTINUE)
    }
}
