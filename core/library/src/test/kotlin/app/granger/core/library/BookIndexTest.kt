package app.granger.core.library

import app.granger.core.books.PdfFixtures
import app.granger.core.books.TestEpubs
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BookIndexTest {
    @get:Rule val tmp = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val dispatcher = StandardTestDispatcher()
    private val booksDir by lazy { tmp.newFolder("books") }
    private val grangerDir by lazy { File(booksDir, "granger").apply { mkdirs() } }
    private val shelf by lazy {
        // Robolectric has no real file descriptors for the platform's PDF renderer.
        RoomBookshelf(db, { listOf(booksDir) }, { File(booksDir, "imports") }, File(tmp.root, "covers"), dispatcher,
            pdfCovers = { _, _ -> null })
    }
    private val index = BookIndex(db, dispatcher, now = { 5L })

    @After fun close() = db.close()

    @org.junit.Before fun pdfBox() = PdfFixtures.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())

    private suspend fun addPdf(ref: String, file: File): Book =
        shelf.addDownloaded(file, BookOrigin.ARCHIVE_ORG, ref)!!

    @Test fun aGutenbergBookIsIndexedOnlyOnceItsBeenCopiedOut() = test {
        val archive = GutenbergFixtures.archive(tmp.newFolder("src"))
        val pack = GutenbergFixtures.pack(archive).also { db.packDao().upsert(it) }
        val gutenberg = GutenbergBooks(db, { archive.takeIf { _ -> it == pack.id } }, { File(booksDir, "gutenberg") }, File(tmp.root, "covers"), dispatcher)
        gutenberg.sync(listOf(pack))
        index.indexPending()
        assertThat(index.search("Gutenberg number")).isEmpty()
        assertThat(db.bookDao().byOrigin(BookOrigin.GUTENBERG).map { it.indexedAt }.distinct()).containsExactly(null)

        val irish = db.bookDao().get(BookIds.of(BookOrigin.GUTENBERG, "43349"))!!
        assertThat(gutenberg.restore(irish)).isTrue()
        index.indexPending()
        val hit = index.search("Gutenberg number 43349").single()
        assertThat(hit.bookId).isEqualTo(irish.id)
        assertThat(hit.bookTitle).isEqualTo("An Irishman's Difficulties with the Dutch Language")
        assertThat(db.bookDao().get(irish.id)!!.indexedAt).isEqualTo(5L)
        // The rest are still waiting for their first open.
        assertThat(db.bookDao().byOrigin(BookOrigin.GUTENBERG).count { it.indexedAt == null }).isEqualTo(3)
    }

    @Test fun anOpenedGutenbergBookIsFoundAmongTheClassics() = test {
        // Plan GB walkthrough: "beginning of French opera" is in A Complete History of Music, in one of the few big
        // files gutenberg2zim splits a book into; Classics that mention opera, French and beginnings are the noise.
        add("faust", "<p>The French opera of Faust had its beginning in Paris.</p>", title = "Faust")
        add("war", "<p>From the beginning the French were at the opera.</p>", title = "War and Peace")
        add("enquiry", "<p>The beginning of our operations, as the French say.</p>", title = "Enquiry")
        val epub = TestEpubs.build(
            File(booksDir, "gutenberg").apply { mkdirs() }, "54392.epub", title = "A Complete History of Music",
            chapters = listOf(
                "<p>Music among the ancients.</p>",
                "<h2 id=\"chap10\">Chapter X</h2><p>The beginning of French opera came with Lully.</p>",
            ),
        )
        db.bookDao().upsert(
            book("54392", BookOrigin.GUTENBERG, "A Complete History of Music")
                .copy(sourceRef = "gutenberg_en_lcc-m/54392.epub", filePath = epub.path),
        )
        index.indexPending()

        val hits = index.search("beginning of French opera")
        assertThat(hits.first().bookId).isEqualTo(BookIds.of(BookOrigin.GUTENBERG, "54392"))
        assertThat(hits.first().snippet).contains("<b>")
        assertThat(index.passages(listOf("beginning french opera")).map { it.book.id })
            .contains(BookIds.of(BookOrigin.GUTENBERG, "54392"))
    }

    @Test fun aPdfIsIndexedByPage() = test {
        val water = addPdf("water", PdfFixtures.text(File(booksDir, "archive-org"), "water.pdf"))
        index.indexPending()

        val hit = index.search("slow sand filter").single()
        assertThat(hit.bookId).isEqualTo(water.id)
        assertThat(hit.href).isEqualTo("page/2")
        assertThat(hit.snippet).contains("<b>")
        assertThat(hit.quote).isNotNull()
        val passage = index.passages(listOf("sand filter")).single()
        assertThat(passage.href).isEqualTo("page/2")
        assertThat(passage.text).contains("ninety percent")
        val book = shelf.book(water.id)!!
        assertThat(book.indexedAt).isEqualTo(5L)
        assertThat(book.searchable).isTrue()
        // Running heads aren't in the index.
        assertThat(index.search("water book")).isEmpty()
    }

    @Test fun aScanIsMarkedUnsearchableAndIndexesNothing() = test {
        val scan = addPdf("scan", PdfFixtures.imageOnly(File(booksDir, "archive-org"), "scan.pdf"))
        index.indexPending()
        val book = shelf.book(scan.id)!!
        assertThat(book.indexedAt).isEqualTo(5L)
        assertThat(book.searchable).isFalse()
        assertThat(index.chunks(scan.id)).isEmpty()
    }

    @Test fun packDocumentsAreNeverIndexed() = test {
        val file = PdfFixtures.text(File(booksDir, "packs/z"), "doc.pdf")
        val doc = shelf.registerPackDocument("z", "docs/water.pdf", "Water", file)!!
        index.indexPending()
        assertThat(shelf.book(doc.id)!!.indexedAt).isNull()
        assertThat(index.search("slow sand filter")).isEmpty()
    }

    @Test fun chunkLabelsNameThePageOrTheChapter() = test {
        val water = addPdf("water", PdfFixtures.text(File(booksDir, "archive-org"), "water.pdf"))
        val moby = add("moby", "<p>Call me Ishmael.</p>", "<p>The whale surfaced at dawn.</p>", "<p>The end.</p>")
        index.indexPending()
        val pdf = shelf.book(water.id)!!
        assertThat(chunkLabel(pdf, "page/2", index.chunks(pdf.id))).isEqualTo("Page 2")
        val chunks = index.chunks(moby.id)
        assertThat(chunks.map { it.href })
            .containsExactly("OEBPS/c001.xhtml", "OEBPS/c002.xhtml", "OEBPS/c003.xhtml").inOrder()
        assertThat(chunkLabel(moby, "OEBPS/c003.xhtml", chunks)).isEqualTo("Chapter 3")
    }

    private fun test(block: suspend TestScope.() -> Unit) = runTest(dispatcher) { block() }

    private suspend fun add(ref: String, vararg chapters: String, title: String = ref, date: String = "2020-01-02"): Book =
        shelf.addDownloaded(TestEpubs.build(grangerDir, "${ref}_2026-01-01.epub", title = title, date = date, chapters = chapters.toList()), BookOrigin.GRANGER, ref)!!

    private fun chunkSequence(): Long =
        db.query("SELECT seq FROM sqlite_sequence WHERE name = 'book_chunks'", null).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    @Test fun indexesAndFindsAWord() = test {
        val moby = add("moby", "<p>Call me Ishmael.</p>", "<p>The whale surfaced at dawn.</p>", title = "Moby-Dick")
        index.indexPending()

        val hit = index.search("whale").single()
        assertThat(hit.bookId).isEqualTo(moby.id)
        assertThat(hit.bookTitle).isEqualTo("Moby-Dick")
        assertThat(hit.author).isEqualTo("Ann Author")
        assertThat(hit.href).isEqualTo("OEBPS/c002.xhtml")
        assertThat(hit.snippet).contains("<b>whale</b>")
        // The last word is a prefix.
        assertThat(index.search("surf").map { it.href }).containsExactly("OEBPS/c002.xhtml")
        assertThat(index.search("call ishm").map { it.href }).containsExactly("OEBPS/c001.xhtml")
        assertThat(shelf.book(moby.id)!!.indexedAt).isEqualTo(5L)
    }

    @Test fun aQuoteIsFoundAsAPhraseOrWithAWordLeftOut() = test {
        val hamlet = add("hamlet", "<p>The play opens on the battlements.</p>",
            "<p>Alas, poor Yorick! I knew him, Horatio: a fellow of infinite jest.</p>", title = "Hamlet")
        add("other", "<p>A poor fellow knew him well, and Yorick was a name he had heard.</p>", title = "Other")
        index.indexPending()

        val quote = index.quoted("alas poor yorick i knew him").single()
        assertThat(quote.book.id).isEqualTo(hamlet.id)
        assertThat(quote.href).isEqualTo("OEBPS/c002.xhtml")
        assertThat(quote.text).contains("Alas, poor Yorick")
        // Remembered with a word left out: the words still sit close together in Hamlet alone.
        assertThat(index.quoted("I knew him Horatio a of infinite jest").map { it.book.id }).containsExactly(hamlet.id)
        // Too short to be a quote; words that are only near each other in no book.
        assertThat(index.quoted("poor yorick")).isEmpty()
        assertThat(index.quoted("Yorick fellow name battlements")).isEmpty()
    }

    @Test fun aWordIsRareWhenOnlyItsOwnBooksUseIt() = test {
        val hamlet = add("hamlet", "<p>Hamlet speaks.</p>", "<p>Hamlet broods.</p>", title = "Hamlet")
        val nature = add("nature", "<p>Nature wears the colors of the spirit.</p>", title = "Nature")
        add("other", "<p>The nature of things.</p>", "<p>Human nature.</p>", title = "Other")
        index.indexPending()

        assertThat(index.isRare("hamlet", setOf(hamlet.id), minChunks = 1)).isTrue()
        assertThat(index.isRare("hamlet", emptySet(), minChunks = 1)).isFalse()
        assertThat(index.isRare("nature", setOf(nature.id), minChunks = 1)).isFalse()
        // Too few books to tell.
        assertThat(index.isRare("hamlet", setOf(hamlet.id))).isFalse()
    }

    @Test fun aQuotedLineGoesToTheOldestBookThatHasIt() = test {
        // Indexed first, and each quotes the line once, as Hamlet says it once.
        add("shandy", "<p>Alas, poor Yorick! said my uncle Toby.</p>", title = "Tristram Shandy", date = "1759")
        add("times", "<p>He sighed: alas, poor Yorick, and went out.</p>", title = "Hard Times", date = "1854")
        val hamlet = add("hamlet", "<p>Let me see. Alas, poor Yorick. I knew him, Horatio.</p>", title = "Hamlet", date = "1603")
        index.indexPending()

        assertThat(index.quoted("Alas, poor Yorick", limit = 1).map { it.book.id }).containsExactly(hamlet.id)
    }

    @Test fun hitsAreGroupedByBookAndLimited() = test {
        val many = add("many", "<p>fox one</p>", "<p>fox two</p>", "<p>fox three</p>", "<p>fox four</p>")
        val few = add("few", "<p>fox alone</p>")
        index.indexPending()

        val hits = index.search("fox", limit = 4, perBook = 3)
        assertThat(hits.map { it.bookId }).containsExactly(many.id, many.id, many.id, few.id).inOrder()
        // Each hit says how many places its book matched, though only three are listed.
        assertThat(hits.map { it.matches }).containsExactly(4, 4, 4, 1).inOrder()
        assertThat(index.search("fox", limit = 2).map { it.bookId }).containsExactly(many.id, many.id)
    }

    @Test fun thePhraseRanksAboveTheWordsApartWhateverTheIndexingOrder() = test {
        // Indexed first, and each says "peter" and "pan" more often than the book that has them together.
        val early = (1..4).map { n ->
            add("early$n", "<p>Peter Peter Peter climbed the hill, and a pan pan pan fell from the shelf.</p>", title = "Early $n")
        }
        index.indexPending()
        val peterPan = add("peter_pan", "<p>All children, except one, grow up.</p>", "<p>Peter Pan flew in at the window.</p>", title = "Peter Pan")
        index.indexPending()

        val hits = index.search("peter pan", limit = 4, perBook = 3)
        assertThat(hits.first().bookId).isEqualTo(peterPan.id)
        assertThat(hits.first().href).isEqualTo("OEBPS/c002.xhtml")
        // The words apart still match, ranked after the phrase, up to the limit.
        assertThat(hits.drop(1).map { it.bookId }).containsExactlyElementsIn(early.take(3).map { it.id }).inOrder()
        // Out of order there's no phrase: every book with both words, by rank.
        assertThat(index.search("pan peter").map { it.bookId }).containsExactlyElementsIn(early.map { it.id } + peterPan.id)
    }

    @Test fun onlyTheLastWordIsAPrefix() = test {
        val pans = add("pans", "<p>Peter panicked at the sight.</p>")
        add("petersons", "<p>The Petersons kept a pan by the door.</p>")
        index.indexPending()

        // "pan" is a prefix (panicked), "peter" a whole word (not Petersons).
        assertThat(index.search("peter pan").map { it.bookId }).containsExactly(pans.id)
        assertThat(index.search("peters pan").map { it.bookId }).isEmpty()
    }

    @Test fun indexingIsResumableAndIdempotent() = test {
        val a = add("alpha", "<p>apples everywhere</p>")
        index.indexPending()
        val b = add("beta", "<p>bananas everywhere</p>")
        index.beforeCommit = { if (it == b.id) error("disk full") }
        index.indexPending()

        assertThat(index.search("apples").map { it.bookId }).containsExactly(a.id)
        assertThat(index.search("bananas")).isEmpty()
        assertThat(db.bookDao().notIndexed().map { it.id }).containsExactly(b.id)

        index.beforeCommit = {}
        index.indexPending()
        assertThat(index.search("bananas").map { it.bookId }).containsExactly(b.id)
        assertThat(index.search("everywhere").map { it.bookId }).containsExactly(a.id, b.id)
        assertThat(db.bookDao().notIndexed()).isEmpty()
    }

    @Test fun bookChangedDuringIndexingStaysPending() = test {
        val moby = add("moby", "<p>The whale surfaced.</p>")
        // A re-download lands while the old file is being indexed.
        index.beforeCommit = {
            db.openHelper.writableDatabase.execSQL("UPDATE books SET filePath = ? WHERE id = ?", arrayOf("/new/moby.epub", moby.id))
        }
        index.indexPending()
        assertThat(db.bookDao().notIndexed().map { it.id }).containsExactly(moby.id)
    }

    @Test fun userTypedTrailingStarStillMatches() = test {
        add("talk", "<p>He said hello there.</p>")
        index.indexPending()
        assertThat(index.search("hello*")).hasSize(1)
        assertThat(index.search("hel**")).hasSize(1)
        assertThat(index.search("said hello*")).hasSize(1)
    }

    @Test fun reindexedBookMatchesOnce() = test {
        add("moby", "<p>The whale surfaced.</p>")
        index.indexPending()
        val chunks = db.bookDao().chunkCount()
        add("moby", "<p>The whale surfaced.</p>")
        index.indexPending()

        assertThat(index.search("whale")).hasSize(1)
        assertThat(db.bookDao().chunkCount()).isEqualTo(chunks)
    }

    @Test fun removedBookNeverMatches() = test {
        val moby = add("moby", "<p>The whale surfaced.</p>")
        index.indexPending()
        assertThat(shelf.remove(moby.id)).isTrue()
        index.indexPending()
        assertThat(index.search("whale")).isEmpty()
    }

    @Test fun missingFileIsSkippedAndLeftPending() = test {
        val moby = add("moby", "<p>The whale surfaced.</p>")
        File(moby.filePath).delete()
        index.indexPending()
        assertThat(db.bookDao().notIndexed().map { it.id }).containsExactly(moby.id)
        assertThat(index.search("whale")).isEmpty()
    }

    @Test fun snippetIsEmptyWhenTheFileIsGone() = test {
        val moby = add("moby", "<p>The whale surfaced.</p>")
        index.indexPending()
        File(moby.filePath).delete()
        val hit = index.search("whale").single()
        assertThat(hit.snippet).isEmpty()
    }

    @Test fun compactionRebuildsWhenOrphansDominate() = test {
        val compacting = BookIndex(db, dispatcher, now = { 5L }, compactThreshold = 1)
        add("moby", "<p>The whale surfaced.</p>")
        compacting.indexPending()
        add("moby", "<p>The whale surfaced.</p>")
        compacting.indexPending()
        // One orphan for one live chunk: not yet dominant.
        assertThat(chunkSequence()).isEqualTo(2L)

        add("moby", "<p>The whale surfaced.</p>")
        compacting.indexPending()
        // Two orphans for one live chunk: rebuilt from scratch, ids start again.
        assertThat(db.bookDao().chunkCount()).isEqualTo(1)
        assertThat(chunkSequence()).isEqualTo(1L)
        assertThat(compacting.search("whale")).hasSize(1)
        assertThat(db.bookDao().notIndexed()).isEmpty()
    }

    @Test fun quotesInQueryAreSafe() = test {
        add("talk", "<p>He said \"hello there\" and left.</p>")
        index.indexPending()

        assertThat(index.search("\"hello")).hasSize(1)
        assertThat(index.search("hello\" \"left")).hasSize(1)
        assertThat(index.search("hello\" OR \"left")).isEmpty()
        assertThat(index.search("\"\"\"")).isEmpty()
        assertThat(index.search("   ")).isEmpty()
        assertThat(index.search("")).isEmpty()
        assertThat(index.search("- * : ( )")).isEmpty()
        assertThat(index.search("NEAR hello*")).isEmpty()
    }

    @Test fun eitherSpellingOfAWordFindsTheOther() = test {
        val clouds = add("clouds", "<p>Pas. For the twelve minae, which you received when you were buying the dapple-gray horse.</p>",
            title = "The Clouds")
        index.indexPending()

        val hit = index.search("the dapple-grey horse").single()
        assertThat(hit.bookId).isEqualTo(clouds.id)
        assertThat(hit.snippet).contains("<b>dapple-gray</b>")
        assertThat(hit.quote!!.highlight).isEqualTo("the dapple-gray horse")
        assertThat(index.search("dapple grey").map { it.bookId }).containsExactly(clouds.id)
        assertThat(index.quoted("buying the dapple grey horse").map { it.book.id }).containsExactly(clouds.id)
        assertThat(index.passages(listOf("grey horse")).map { it.book.id }).containsExactly(clouds.id)
        // A word with no other spelling still has to be there.
        assertThat(index.search("dapple grey mare")).isEmpty()
    }

    @Test fun passagesMatchAnyKeyword() = test {
        add("moby", "<p>Call me Ishmael.</p>", "<p>The whale surfaced at dawn.</p>")
        index.indexPending()

        val found = index.passages(listOf("whale", "nonexistentword"))
        assertThat(found).hasSize(1)
        assertThat(found.single().text).contains("whale")
        assertThat(found.single().href).isEqualTo("OEBPS/c002.xhtml")
        assertThat(index.passages(listOf("ishmael", "whale"))).hasSize(2)
    }

    @Test fun passagesMatchAPhrasesWordsAnywhereInAChunk() = test {
        add("merchant", "<p>The quality of mercy is not strained, said Portia.</p>", "<p>Mercy alone.</p>", "<p>Portia alone.</p>")
        index.indexPending()

        assertThat(index.passages(listOf("portia mercy")).map { it.href }).containsExactly("OEBPS/c001.xhtml")
        assertThat(index.passages(listOf("portia dialogue"))).isEmpty()
        // A chunk two phrases match comes back once.
        assertThat(index.passages(listOf("portia mercy", "quality mercy", "mercy alone")).map { it.href })
            .containsExactly("OEBPS/c001.xhtml", "OEBPS/c002.xhtml")
        // Query syntax inside a keyword is just words.
        assertThat(index.passages(listOf("mercy OR nothing"))).isEmpty()
    }

    @Test fun passagesComeInChunkOrder() = test {
        add("many", "<p>fox one</p>", "<p>fox two</p>", "<p>fox three</p>")
        index.indexPending()

        assertThat(index.passages(listOf("fox"), limit = 2).map { it.href }).containsExactly("OEBPS/c001.xhtml", "OEBPS/c002.xhtml").inOrder()
    }

    @Test fun oneDamagedBookDoesNotDropTheOthers() = test {
        val bad = add("bad", "<p>fox in the bad book ${"padding ".repeat(200)}</p>")
        add("good", "<p>fox in the good book</p>")
        index.indexPending()
        // A path the zip reader rejects outright (not just an unreadable file): this book's passages go, not the other's.
        db.openHelper.writableDatabase.execSQL("UPDATE books SET filePath = ? WHERE id = ?", arrayOf<Any>("bad\u0000path", bad.id))

        val found = index.passages(listOf("fox"))
        assertThat(found.map { it.text }).containsExactly("fox in the good book")
    }

    @Test fun passagesCarryTheBook() = test {
        val moby = add("moby", "<p>The whale surfaced at dawn.</p>", title = "Moby-Dick")
        index.indexPending()

        val passage = index.passages(listOf("whale")).single()
        assertThat(passage.book.id).isEqualTo(moby.id)
        assertThat(passage.book.title).isEqualTo("Moby-Dick")
        assertThat(passage.progression).isAtLeast(0.0)
    }

    @Test fun passagesOfNothingIsEmpty() = test {
        add("moby", "<p>The whale surfaced at dawn.</p>")
        index.indexPending()

        assertThat(index.passages(emptyList())).isEmpty()
        assertThat(index.passages(listOf("\""))).isEmpty()
        assertThat(index.passages(listOf("  ", "-"))).isEmpty()
    }

    @Test fun passagesPreferTheChunkWithTheRareWord() = test {
        add("a", *Array(30) { "<p>death and age number $it</p>" })
        add("b", "<p>Methuselah lived nine hundred sixty and nine years and he died</p>")
        index.indexPending()

        val found = index.passages(listOf("methuselah", "death", "age"))
        assertThat(found.first().text).contains("Methuselah")
    }

    @Test fun passagesMatchingMoreKeywordsRankHigher() = test {
        add("a", "<p>wine one</p>", "<p>wine two</p>", "<p>wine and drunk</p>", "<p>wine three</p>")
        index.indexPending()

        assertThat(index.passages(listOf("wine", "drunk")).first().text).isEqualTo("wine and drunk")
    }

    @Test fun passagesKeepAtMostPerBook() = test {
        add("a", *Array(10) { "<p>fox $it</p>" })
        index.indexPending()

        assertThat(index.passages(listOf("fox"), perBook = 4)).hasSize(4)
    }

    @Test fun commonKeywordDoesNotCrowdOutARareOne() = test {
        add("a", *Array(200) { "<p>bible verse $it</p>" })
        add("b", "<p>a tattoo here</p>")
        index.indexPending()

        val found = index.passages(listOf("bible", "tattoo"), limit = 10, perBook = 10)
        assertThat(found.map { it.text }).contains("a tattoo here")
    }

    @Test fun bm25DecodesMatchinfo() {
        val ints = intArrayOf(1, 1, 100, 2, 15, 10)
        val blob = ByteArray(ints.size * 4)
        ints.forEachIndexed { i, v -> for (b in 0..3) blob[4 * i + b] = (v shr (8 * b)).toByte() }
        val idf = Math.log((100 - 10 + 0.5) / (10 + 0.5) + 1)
        assertThat(bm25(blob)).isWithin(1e-9).of(idf * 2 * 2.2 / (2 + 1.2))
    }

    @Test fun bestChunkAtAHighIdIsFoundPastACommonWord() = test {
        add("a", *Array(200) { "<p>bible verse $it</p>" }, "<p>bible tattoo</p>")
        index.indexPending()

        // Old per-keyword id order gave "bible" one slot (chunk 1) ahead of the tattoo chunk, which has the highest id.
        assertThat(index.passages(listOf("bible", "tattoo"), limit = 3, perBook = 3).first().text).isEqualTo("bible tattoo")
        assertThat(index.passages(listOf("bible tattoo", "bible"), limit = 3, perBook = 3).first().text).isEqualTo("bible tattoo")
    }

    @Test fun passagesInSearchesOnlyThatBook() = test {
        add("a", "<p>money evil money evil</p>", "<p>money</p>")
        val b = add("b", "<p>money</p>", "<p>money and evil</p>", "<p>evil</p>", "<p>money evil money evil money evil</p>")
        index.indexPending()

        val found = index.passagesIn(b.id, listOf("money evil"))
        assertThat(found.map { it.book.id }.toSet()).containsExactly(b.id)
        assertThat(found.map { it.text }).containsExactly("money evil money evil money evil", "money and evil").inOrder()
        assertThat(index.passagesIn(b.id, listOf("money"), limit = 2)).hasSize(2)
        assertThat(index.passagesIn(b.id, emptyList())).isEmpty()
    }
}
