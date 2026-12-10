package app.granger.core.library

import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Plan LB3: a LibreTexts pack's textbooks, from the fixture manifest tools/bookpacks/build.py made of
 * testdata/libretexts/libretexts-test.zim (tools/test-zim/make_mindtouch_zim.py): book rows, their pages in the reader,
 * and their place as the reader moves through them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TextbooksTest {
    @get:Rule val tmp = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val dispatcher = StandardTestDispatcher()
    private val archives = HashMap<String, FakeZimArchive>()
    private var clock = 1_000L
    private val books by lazy { ManifestBooks(db, { archives[it] }, { File(tmp.root, "kiwix") }, File(tmp.root, "covers"), dispatcher, { clock }) }
    private val manifests by lazy { BookManifests(db, { archives[it] }, dispatcher) }
    private val textbooks by lazy { Textbooks(db) { clock } }
    private val sessions by lazy { RoomReadingSessions(db) { clock } }
    private val pages by lazy { TextbookPages(db, { archives[it] }) }

    @After fun close() = db.close()

    private fun test(block: suspend TestScope.() -> Unit) = runTest(dispatcher) { block() }

    private fun body(html: String) = "application/json" to """{"htmlBody": ${org.json.JSONObject.quote(html)}}""".toByteArray()

    private suspend fun install(uuid: String = "u-lt"): Pack {
        val files = mapOf(
            "content/page_content_14.json" to body("<h2>Whole numbers</h2><p>Integers.</p><img src=\"content/x/dot.png\"/>"),
            "content/page_content_15.json" to body("<p>A fraction is \\(\\frac{a}{b}\\).</p><script>alert(1)</script><p>After.</p>"),
            "content/page_content_18.json" to body(
                "<a href=\"#/Bookshelves/Mathematics/Algebra/01%3A_Real_Numbers/1.01%3A_Integers\">integers</a> " +
                    "<a href=\"#/Bookshelves/Mathematics/Loose_Page\">loose</a> <a href=\"https://example.org/\">out</a>",
            ),
            "content/page_content_50.json" to body("<p>Not a book.</p>"),
            "mathjax/es5/tex-chtml.js" to ("application/javascript" to "x".toByteArray()),
        )
        archives[uuid] = FakeZimArchive(uuid, "Test LibreTexts", name = "libretexts.org_en_test", files = files, paths = setOf("index.html"))
        val pack = Pack(
            id = uuid, filePath = "/packs/$uuid.zim", title = "Test LibreTexts", description = "", language = "eng",
            date = "2026-01-16", sizeBytes = 1_000L, hasFulltextIndex = true, status = PackStatus.OK, addedAt = 0L,
            name = "libretexts.org_en_test", scraper = "mindtouch2zim 0.1.1",
        )
        db.packDao().upsert(pack)
        val file = File(tmp.root, "sidecars/lt.gbooks").also { f ->
            f.parentFile!!.mkdirs()
            javaClass.getResourceAsStream("/gbooks/libretexts.org_en_test.gbooks")!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        }
        manifests.attach(mapOf(uuid to ManifestFile(file, SHA)))
        val installed = db.packDao().get(uuid)!!
        books.sync(listOf(installed))
        return installed
    }

    private val algebra = "book:kiwix:libretexts.org_en_test/Bookshelves/Mathematics/Algebra"

    @Test fun textbooksAreBookRowsWithTheirPageCounts() = test {
        val pack = install()
        assertThat(pack.isBookPack).isTrue()
        val rows = db.bookDao().byOrigin(BookOrigin.KIWIX).sortedBy { it.ord }
        assertThat(rows.map { Triple(it.title, it.groupName, it.pageCount) }).containsExactly(
            Triple("Algebra", "Mathematics", 8), Triple("Economics", "", 2), Triple("Digital Photography Basics", "Photography", 2),
        ).inOrder()
        val row = rows.first()
        assertThat(row.id).isEqualTo(algebra)
        assertThat(row.format).isEqualTo(BookFormat.TEXTBOOK)
        assertThat(row.filePath).isEmpty()
        assertThat(rows[2].author).isEqualTo("Politzer")
        // Nothing to copy out: it reads from its pack.
        assertThat(books.restore(row)).isTrue()
    }

    @Test fun theManifestReadsTextbooksAndTheirPages() = test {
        val pack = install()
        val items = BookManifest.items(pack.bookManifest!!)!!
        assertThat(items.map { it.format }.distinct()).containsExactly(BookFormat.TEXTBOOK)
        val index = BookManifest.textbookIndex(pack.bookManifest!!)!!
        assertThat(index.books["Bookshelves/Mathematics/Algebra"]!!.map { it.pageId to it.depth })
            .containsExactly("13" to 0, "14" to 1, "15" to 1, "16" to 2, "17" to 0, "18" to 1, "19" to 0, "20" to 1).inOrder()
        assertThat(index.byPageId["45"]).isEqualTo("Bookshelves/Photography/Book:_Digital_Photography_Basics_(Politzer)" to 1)
    }

    @Test fun openingATextbookOpensItsContentsInItsPack() = test {
        install()
        val tab = sessions.openTab(algebra, "", "Algebra")
        val opened = db.sessionDao().tab(tab)!!
        assertThat(opened.packId).isEqualTo("u-lt")
        assertThat(opened.path).isEqualTo("index/book_13")
    }

    @Test fun thePlaceFollowsThePagesAndNextMarksAPageRead() = test {
        install()
        val tab = sessions.openTab("u-lt", "index/page_13", "1: Real Numbers")
        sessions.pushPath(tab, "index/page_14", "1.1: Integers")
        var place = textbooks.place(algebra)
        assertThat(place.pageId).isEqualTo("14")
        assertThat(place.read).containsExactly("13")
        // Saving the page left after the next one opened leaves the place on the next one.
        RoomLibrary(db, FakeZimOpener(), { emptyList() }).savePosition("u-lt", "index/page_13", 0.5f)
        assertThat(textbooks.place(algebra).pageId).isEqualTo("14")
        // Reaching the end of a page reads it; jumping ahead doesn't read what was skipped.
        textbooks.scrolled("u-lt", "index/page_14", 1f)
        sessions.pushPath(tab, "index/page_17", "2: Equations")
        place = textbooks.place(algebra)
        assertThat(place.read).containsExactly("13", "14")
        val position = db.bookDao().position(algebra)!!
        assertThat(position.totalProgression).isWithin(1e-6).of(2.0 / 8)
        assertThat(position.chapterTitle).isEqualTo("2: Equations")
    }

    @Test fun aBookIsFinishedOnlyWhenEveryPageIsRead() = test {
        install()
        val economics = "book:kiwix:libretexts.org_en_test/Bookshelves/Economics"
        textbooks.opened("u-lt", "index/page_32")
        textbooks.scrolled("u-lt", "index/page_32", 1f)
        assertThat(db.bookDao().position(economics)!!.totalProgression).isWithin(1e-6).of(0.5)
        textbooks.opened("u-lt", "index/page_33")
        textbooks.scrolled("u-lt", "index/page_33", 0.99f)
        assertThat(db.bookDao().position(economics)!!.totalProgression).isEqualTo(1.0)
        // A page outside any book, or another pack's, changes nothing.
        textbooks.opened("u-lt", "index/page_50")
        textbooks.opened("u-other", "index/page_14")
        assertThat(db.bookDao().position(algebra)).isNull()
    }

    @Test fun aPageIsMadeFromItsCleanHtmlWithTheBookAroundIt() = test {
        install()
        val html = pages.item("u-lt", "index/page_15")!!.bytes.decodeToString()
        assertThat(html).contains("<title>Algebra · 1.2: Fractions</title>")
        assertThat(html).contains("<h1>1.2: Fractions</h1>")
        assertThat(html).contains("_granger/online.css")
        assertThat(html).doesNotContain("alert(1)")
        assertThat(html).contains("../mathjax/es5/tex-chtml.js")
        assertThat(html).contains("href=\"book_13\"")
        assertThat(html).contains("rel=\"prev\" href=\"page_14\"")
        assertThat(html).contains("rel=\"next\" href=\"page_16\"")
        assertThat(html).contains("1.2.1: Mixed numbers")
        val integers = pages.item("u-lt", "index/page_14")!!.bytes.decodeToString()
        assertThat(integers).contains("src=\"../content/x/dot.png\"")
        assertThat(integers).doesNotContain("tex-chtml.js")
        val links = pages.item("u-lt", "index/page_18")!!.bytes.decodeToString()
        assertThat(links).contains("href=\"page_14\"")
        assertThat(links).contains("href=\"../index.html#/Bookshelves/Mathematics/Loose_Page\"")
        assertThat(links).contains("href=\"https://example.org/\"")
        // A page outside the books reads clean, without the book's line; any other path is the pack's own.
        val loose = pages.item("u-lt", "index/page_50")!!.bytes.decodeToString()
        assertThat(loose).contains("Not a book.")
        assertThat(loose).doesNotContain("<nav class=\"g-book-nav\"")
        assertThat(pages.item("u-lt", "index.html")).isNull()
        assertThat(pages.item("u-lt", "index/page_999")).isNull()
    }

    @Test fun theContentsShowChaptersSectionsAndWhatIsRead() = test {
        install()
        var html = pages.item("u-lt", "index/book_13")!!.bytes.decodeToString()
        assertThat(html).contains("<h1>Algebra</h1>")
        assertThat(html).contains("0 of 8 pages read")
        assertThat(html).contains("class=\"g-start\" href=\"page_13\">Start reading")
        textbooks.opened("u-lt", "index/page_14")
        textbooks.scrolled("u-lt", "index/page_14", 1f)
        html = pages.item("u-lt", "index/book_13")!!.bytes.decodeToString()
        assertThat(html).contains("1 of 8 pages read")
        assertThat(html).contains("href=\"page_14\">Continue · 1.1: Integers")
        assertThat(html).contains("g-section g-read g-here\"><a href=\"page_14\">1.1: Integers<span class=\"g-mark\"")
        // Chapters hold their sections; a subsection sits inside its section.
        assertThat(html).contains("<li class=\"g-section\"><a href=\"page_15\">1.2: Fractions</a><ol><li class=\"g-section\"><a href=\"page_16\">")
        assertThat(html.split("<ol").size).isEqualTo(html.split("</ol>").size)
    }

    /** Plan LB3 round 2: the reader's Contents control on a textbook page lists the book, not the page's headings. */
    @Test fun theReadersContentsListTheBooksPagesWithReadAndCurrentMarked() = test {
        install()
        val library = PackLibrary(db, { app.granger.core.zim.ZimOpenResult.Failed("unused") }, { emptyList() }, dispatcher, { clock })
        textbooks.opened("u-lt", "index/page_14")
        textbooks.scrolled("u-lt", "index/page_14", 1f)
        textbooks.opened("u-lt", "index/page_15")
        val onPage = library.textbookContents("u-lt", "index/page_15#frag")!!
        assertThat(onPage.bookId).isEqualTo(algebra)
        assertThat(onPage.bookTitle).isEqualTo("Algebra")
        assertThat(onPage.rows.map { "${"  ".repeat(it.depth)}${it.title}${if (it.read) " ✓" else ""}${if (it.current) " <" else ""}" }).containsExactly(
            "1: Real Numbers", "  1.1: Integers ✓", "  1.2: Fractions <", "    1.2.1: Mixed numbers", "2: Equations",
            "  2.1: Linear equations", "Back Matter", "  Index",
        ).inOrder()
        assertThat(onPage.rows[1].path).isEqualTo("index/page_14")
        assertThat(Triple(onPage.pagesRead, onPage.total, onPage.currentIndex)).isEqualTo(Triple(1, 8, 2))
        // On the book's own contents the place is marked; a page in no book, and any other path, has none.
        assertThat(library.textbookContents("u-lt", "index/book_13")!!.currentIndex).isEqualTo(2)
        assertThat(library.textbookContents("u-lt", "index/page_50")).isNull()
        assertThat(library.textbookContents("u-lt", "index.html")).isNull()
        assertThat(library.textbookContents("u-other", "index/page_14")).isNull()
    }

    @Test fun theWordsFollowTheAppLanguageAsEachPageIsMade() = test {
        install()
        var language = "en"
        val pages = TextbookPages(db, { archives[it] }) {
            if (language == "es") TextbookWords(next = "Siguiente", start = "Empezar a leer", contents = "Índice") else TextbookWords()
        }
        assertThat(pages.item("u-lt", "index/page_14")!!.bytes.decodeToString()).contains("Next ›")
        assertThat(pages.item("u-lt", "index/book_13")!!.bytes.decodeToString()).contains(">Start reading<")
        // A change of language, with no restart: the next page made, or the same one made again, carries the new words.
        language = "es"
        assertThat(pages.item("u-lt", "index/page_14")!!.bytes.decodeToString()).contains("Siguiente ›")
        assertThat(pages.item("u-lt", "index/book_13")!!.bytes.decodeToString()).contains(">Empezar a leer<")
    }

    @Test fun placesAndWordsRoundTrip() {
        val place = TextbookPlace("14", 0.25f, setOf("13", "14"))
        assertThat(TextbookPlace.parse(place.toJson())).isEqualTo(place)
        assertThat(TextbookPlace.parse("{\"href\":\"ch1.xhtml\"}")).isEqualTo(TextbookPlace())
        assertThat(TextbookHtml.percentDecode("01%3A_Real%20Numbers")).isEqualTo("01:_Real Numbers")
        assertThat(TextbookPaths.pageIdOf("/index/page_14#x")).isEqualTo("14")
        assertThat(TextbookPaths.pageIdOf("index/page_")).isNull()
        assertThat(TextbookPaths.contentsIdOf("index/book_13")).isEqualTo("13")
    }

    companion object {
        /** The sha256 of testdata/libretexts/libretexts-test.zim, which the fixture manifest names. */
        const val SHA = "9a985b40452459664258b254f2b1225861c04266770d41b784236603c6fcdb86"
    }
}
