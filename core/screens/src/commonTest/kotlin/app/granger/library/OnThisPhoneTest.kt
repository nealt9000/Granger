package app.granger.library

import app.granger.UiText
import app.granger.core.catalog.BookEntry
import app.granger.core.catalog.BookSet
import app.granger.core.catalog.Catalog
import app.granger.core.catalog.PackEntry
import app.granger.core.library.Book
import app.granger.core.library.BookIds
import app.granger.core.library.BookOrigin
import app.granger.core.library.BookPosition
import app.granger.core.library.CollectionRow
import app.granger.core.library.HistoryEntry
import app.granger.core.library.KeptArticle
import app.granger.core.library.Pack
import app.granger.core.library.PackStatus
import app.granger.core.library.ShelfCollection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** On this phone (Plan LB2 Task 2): what's kept, filed to shelves (calls 3 and 5), and Continue (call 4). */
class OnThisPhoneTest {
    private fun entry(id: String, domain: String = "", zimName: String = id, uuid: String = "u-$id") = PackEntry(
        id = id, title = id, category = "Other", language = "eng", sizeBytes = 1_000_000, sha256 = "0".repeat(64),
        urls = listOf("https://download.kiwix.org/zim/other/$id.zim"), snapshotDate = "2026-11-01", license = "CC-BY-SA",
        hasFulltextIndex = true, zimUuid = uuid, zimName = zimName, domain = domain,
    )

    private fun bookEntry(id: String, domain: String = "", replaces: List<String> = emptyList(), collection: String = "granger-classics") = BookEntry(
        id = id, title = id, category = "Fiction", language = "en", sizeBytes = 1000, sha256 = "0".repeat(64),
        urls = listOf("https://example.org/$id.epub"), releaseDate = "2026-11-01", license = "Public domain", collection = collection,
        domain = domain, replaces = replaces,
    )

    private fun pack(id: String, name: String = id, size: Long = 1_000, title: String = id, status: PackStatus = PackStatus.OK) = Pack(
        id = id, filePath = "/p/$id.zim", title = title, description = "", language = "eng", date = "2026-11", sizeBytes = size,
        hasFulltextIndex = true, status = status, addedAt = 0, name = name,
    )

    private fun book(origin: BookOrigin, ref: String, size: Long = 100, loose: String? = null) = Book(
        id = BookIds.of(origin, ref), origin = origin, sourceRef = ref, filePath = "/b/$ref", title = ref, author = "", translator = "",
        date = "", language = "en", subjects = "", description = "", coverPath = null, sizeBytes = size, status = PackStatus.OK,
        indexedAt = null, addedAt = 0, loose = loose,
    )

    private fun row(id: String, key: String?, books: List<Book> = emptyList(), packs: List<Pack> = emptyList(), user: Boolean = false) =
        CollectionRow(ShelfCollection(id, id, "literature", userCreated = user, defaultKey = key), packs, books)

    private fun kept(title: String, bytes: Long = 50) = KeptArticle("en", title, null, "en/$title", bytes, true, 0, null)

    private val catalog = Catalog(
        formatVersion = 1, generatedAt = "2026-11-01T00:00:00Z",
        packs = listOf(entry("wikimed", "medicine"), entry("libretexts", "science"), entry("knots", "making", zimName = "zimgit-knots_en"), entry("bulbapedia")),
        books = listOf(bookEntry("homer", "literature"), bookEntry("kant", "thought"), bookEntry("undomained")),
        bookSets = listOf(
            BookSet("african-storybook-en", shelf = "children", books = listOf(bookEntry("asb-en-1", collection = "african-storybook-en"))),
            BookSet("granger-reading-editions", books = listOf(bookEntry("rigging", replaces = listOf("zimgit-knots_en/Knots (6).pdf")))),
        ),
    )

    @Test fun theOneMatchIsByUuidThenByName() {
        assertEquals("wikimed", catalogEntryOf(pack("u-wikimed", name = "other"), catalog)?.id)
        assertEquals("knots", catalogEntryOf(pack("new-snapshot", name = "zimgit-knots_en"), catalog)?.id)
        assertNull(catalogEntryOf(pack("sideloaded", name = ""), catalog))
        assertNull(catalogEntryOf(pack("u-wikimed"), null))
    }

    @Test fun booksAreFiledByDomainEditionSetOrLiterature() {
        assertEquals("thought", OnThisPhone.shelfOfBook(book(BookOrigin.GRANGER, "kant"), catalog))
        assertEquals("literature", OnThisPhone.shelfOfBook(book(BookOrigin.GRANGER, "undomained"), catalog), "call 5: Granger's own")
        assertEquals("making", OnThisPhone.shelfOfBook(book(BookOrigin.GRANGER, "rigging"), catalog), "an edition: its pack's shelf")
        assertEquals("literature", OnThisPhone.shelfOfBook(book(BookOrigin.GRANGER, "asb-en-1"), catalog), "a children's set")
        assertEquals("making", OnThisPhone.shelfOfBook(book(BookOrigin.NAUTILUS, "zimgit-knots_en/Knots (6).pdf"), catalog))
        assertEquals("literature", OnThisPhone.shelfOfBook(book(BookOrigin.GUTENBERG, "gutenberg_en_poetry/12"), catalog))
        assertNull(OnThisPhone.shelfOfBook(book(BookOrigin.KIWIX, "unknown_pack/a.pdf"), catalog), "a pack the catalog doesn't list")
        assertNull(OnThisPhone.shelfOfBook(book(BookOrigin.IMPORT, "abc"), catalog))
        assertNull(OnThisPhone.shelfOfBook(book(BookOrigin.ARCHIVE_ORG, "item"), catalog))
    }

    @Test fun aSetWithNoDomainFollowsItsKind() {
        assertEquals("literature", OnThisPhone.shelfOfKind("children"))
        assertEquals("science", OnThisPhone.shelfOfKind("learning"))
        assertEquals("making", OnThisPhone.shelfOfKind("manuals"))
        assertEquals("games", OnThisPhone.shelfOfKind(""))
        val health = BookSet("health-set", shelf = "learning", books = listOf(bookEntry("a", "medicine"), bookEntry("b", "medicine"), bookEntry("c")))
        assertEquals("medicine", OnThisPhone.shelfOfSet(health), "its books' domain first")
    }

    @Test fun packsBooksAndKeptArticlesGoOnTheirShelvesAndTheRestInYourFiles() {
        val homer = book(BookOrigin.GRANGER, "homer", size = 300)
        val kant = book(BookOrigin.GRANGER, "kant", size = 200)
        val mine = book(BookOrigin.IMPORT, "sha", size = 70)
        val knotsPack = pack("u-knots", name = "zimgit-knots_en", size = 5_000)
        val knot = book(BookOrigin.NAUTILUS, "zimgit-knots_en/Knots (6).pdf", size = 999)
        val ui = OnThisPhone.of(
            catalog,
            packs = listOf(pack("u-wikimed", size = 2_000), pack("u-libretexts", size = 3_000), knotsPack, pack("side", name = "", size = 10),
                pack("broken", status = PackStatus.MISSING)),
            bookCollections = listOf(
                row("c:granger-classics", "granger-classics", listOf(homer, kant)),
                row("c:my-books", "my-books", listOf(mine)),
                row("c:kiwixbooks-zimgit-knots_en", "kiwixbooks-zimgit-knots_en", listOf(knot), listOf(knotsPack)),
                row("mine", null, listOf(homer), user = true),
            ),
            kept = listOf(kept("Brú_na_Bóinne", 40), kept("Knowth", 60)),
        )
        assertEquals(listOf("medicine", "making", "science", "reference", "literature", "thought"), ui.shelves.map { it.shelf!!.id }, "the shelves' order, only where something is")
        assertEquals(listOf("u-wikimed"), ui.shelf("medicine")!!.packs.map { it.pack.id })
        val making = ui.shelf("making")!!
        assertTrue(making.packs.isEmpty(), "a book pack shows as its collection, not twice")
        assertEquals(5_000L, making.bytes, "the pack's size; its books are inside it")
        assertEquals(2, ui.shelf("reference")!!.kept.size)
        assertEquals(100L, ui.shelf("reference")!!.bytes)
        assertEquals(1, ui.shelf("literature")!!.collections.single().books)
        assertEquals(1, ui.shelf("thought")!!.collections.single().books, "Classics split by their books' domains")
        assertEquals(listOf("side"), ui.yourFiles.packs.map { it.pack.id })
        assertEquals(listOf("c:my-books", "mine"), ui.yourFiles.collections.map { it.id }.sorted())
        assertEquals(2, ui.here("reference"))
        assertEquals(0, ui.here("games"))
        assertEquals(2_000L + 3_000 + 5_000 + 300 + 200 + 100, ui.totalBytes, "Your files aside; a book counts once")
    }

    @Test fun aShelfSaysWhatItHoldsInWords() {
        val shelf = PhoneShelf(LibraryShelves.of("reference"), packs = listOf(PhonePack(pack("a")), PhonePack(pack("b"))), kept = listOf(kept("x"), kept("y")))
        val line = shelf.line as UiText.Res
        assertEquals(UiText.Plural("sources_packs", 2, 2), line.args[0])
        assertEquals(UiText.Plural("lb2_articles", 2, 2), line.args[1])
        assertEquals(4, shelf.count)
    }

    @Test fun nothingKeptIsEmpty() {
        assertTrue(OnThisPhone.of(catalog, emptyList(), emptyList(), emptyList()).isEmpty)
    }

    @Test fun pagesAreEachPacksLatestPageNotItsMainOrAnIndex() {
        val packs = listOf(pack("lt", title = "LibreTexts"), pack("se", title = "Stack Exchange"), pack("gone", status = PackStatus.MISSING))
        val history = listOf(
            HistoryEntry("lt", "Chapter_2", "Chapter 2", 50),
            HistoryEntry("lt", "Chapter_3", "Chapter 3", 60),
            HistoryEntry("lt", "index.html", "LibreTexts", 70),
            HistoryEntry("se", "users/1/me", "User me", 80),
            HistoryEntry("gone", "a", "A", 90),
            HistoryEntry("book:granger:homer", "", "Homer", 95),
            HistoryEntry("wikipedia_en_online", "Knowth", "Knowth", 99),
        )
        val pages = OnThisPhone.pages(history, packs, mapOf("lt" to "index.html"))
        assertEquals(listOf(ContinueItem.Page("lt", "LibreTexts", "Chapter_3", "Chapter 3", 60)), pages)
    }

    @Test fun aTextbookPacksPagesContinueAsTheBookNotAsPages() {
        // Plan LB3: a LibreTexts pack with textbooks is a book pack; its textbook pages continue as the book.
        val packs = listOf(pack("lt", title = "LibreTexts").copy(bookManifest = "/s/lt.gbooks"))
        val history = listOf(
            HistoryEntry("lt", "index/page_14", "Algebra · 1.1: Integers", 50),
            HistoryEntry("lt", "index/book_13", "Algebra", 60),
        )
        assertEquals(emptyList(), OnThisPhone.pages(history, packs, emptyMap()))
        // The iPhone's Home, which shows no books, keeps the latest one.
        assertEquals(listOf("index/book_13"), OnThisPhone.pages(history, packs, emptyMap(), textbookPages = true).map { it.path })
        // Without textbooks the same pages are its own.
        assertEquals(listOf("index/book_13"), OnThisPhone.pages(history, listOf(pack("lt")), emptyMap()).map { it.path })
    }

    @Test fun continueMixesBooksAndPagesNewestFirstUpToEight() {
        val reading = (1..6).map { book(BookOrigin.GRANGER, "b$it") }
        val done = book(BookOrigin.GRANGER, "done")
        val positions = reading.mapIndexed { i, b -> b.id to BookPosition(b.id, "{}", 0.5, "", (i + 1) * 10L) }.toMap() +
            (done.id to BookPosition(done.id, "{}", 0.99, "", 1_000))
        val pages = listOf(ContinueItem.Page("lt", "LibreTexts", "c3", "Chapter 3", 65), ContinueItem.Page("se", "SE", "q/1", "Q", 5), ContinueItem.Page("x", "X", "p", "P", 1))
        val list = OnThisPhone.continuing(reading + done, positions, pages)
        assertEquals(OnThisPhone.CONTINUE, list.size)
        assertEquals("page:lt", list.first().key, "the newest")
        assertTrue(list.none { it.key == "book:${done.id}" }, "a finished book drops out")
        assertEquals(listOf(65L, 60, 50, 40, 30, 20, 10, 5), list.map { it.at })
    }
}
