package app.granger.reader

import app.granger.FakeZimArchive
import app.granger.core.speech.ReadAddress
import app.granger.core.speech.UtteranceKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ICU's sentence breaks come from the framework (Robolectric); the rest is Jsoup. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArticleReadSourceTest {
    private val html = """
        <html><body>
        <h1 id="firstHeading">Rosetta Stone</h1>
        <p>The Rosetta Stone is a stele.<sup class="reference">[1]</sup> It was found in 1799.</p>
        <div class="navbox"><p>Navigation junk.</p></div>
        <h2 id="History">History</h2>
        <p>Ptolemaic era. Carved in 196 BC.</p>
        <pre>code here</pre>
        <h2>References</h2>
        <ol><li>A reference.</li></ol>
        </body></html>
    """.trimIndent()
    private val archive = FakeZimArchive("p", contents = mapOf("Rosetta_Stone" to html))
    private val source = ArticleReadSource(archive, "p", "Rosetta_Stone", "Rosetta Stone", Dispatchers.Unconfined)

    @Test fun utterancesSkipNoiseAndReferencesAndCarryAddresses() = runTest {
        val all = source.utterances(null, 100)
        assertThat(all.map { it.text }).containsExactly(
            "Rosetta Stone", "The Rosetta Stone is a stele.", "It was found in 1799.", "History", "Ptolemaic era.", "Carved in 196 BC.", "Code omitted.",
        ).inOrder()
        assertThat(all[0].kind).isEqualTo(UtteranceKind.HEADING)
        assertThat(all[6].kind).isEqualTo(UtteranceKind.CODE_OMITTED)
        assertThat(all[2].address).isEqualTo(ReadAddress.Article("p", "Rosetta_Stone", "g1", 1))
        assertThat(all[2].start).isEqualTo(30)
        assertThat(source.key).isEqualTo("pack:p/Rosetta_Stone")
    }

    @Test fun aTextbookPageReadsOnIntoTheNextPagesOfItsBook() = runTest {
        // Plan LB3 design 7: Listen carries on into the next page, as a book reads on into its next chapter.
        val pages = mapOf(
            "index/page_1" to "<html><body><nav class=\"g-book-top\"><a>Algebra · Contents</a></nav><h1>1: One</h1><p>First page.</p><nav><a>Next</a></nav></body></html>",
            "index/page_2" to "<html><body><h1>2: Two</h1><p>Second page.</p></body></html>",
            "index/page_3" to "<html><body><h1>3: Three</h1><p>Third page.</p></body></html>",
        )
        val before = app.granger.core.library.TextbookPages.shared
        app.granger.core.library.TextbookPages.shared = object : app.granger.core.library.TextbookSource {
            override fun item(packId: String, path: String) =
                pages[path]?.let { app.granger.core.zim.ZimItem(path, "text/html; charset=utf-8", it.toByteArray()) }
            override fun nextPage(packId: String, path: String) =
                path.removePrefix("index/page_").toInt().plus(1).takeIf { it <= 3 }?.let { "index/page_$it" }
        }
        try {
            val book = ArticleReadSource(FakeZimArchive("lt", contents = emptyMap()), "lt", "index/page_1", "1: One", Dispatchers.Unconfined)
            val first = book.utterances(null, 2)
            // The book's line at the top and Previous/Next at the foot are left out.
            assertThat(first.map { it.text }).containsExactly("1: One", "First page.").inOrder()
            val on = book.utterances(first.last().address, 4)
            assertThat(on.map { it.text }).containsExactly("First page.", "2: Two", "Second page.", "3: Three").inOrder()
            assertThat((on[1].address as ReadAddress.Article).path).isEqualTo("index/page_2")
            // The reader's own page still starts on its own blocks.
            assertThat(book.firstAddress()!!.path).isEqualTo("index/page_1")
            assertThat(book.utterances(on.last().address, 10).map { it.text }).containsExactly("3: Three", "Third page.").inOrder()
        } finally {
            app.granger.core.library.TextbookPages.shared = before
        }
    }

    @Test fun utterancesFromAnAddressAndSectionTitles() = runTest {
        val from = ReadAddress.Article("p", "Rosetta_Stone", "History", 0)
        assertThat(source.utterances(from, 2).map { it.text }).containsExactly("History", "Ptolemaic era.").inOrder()
        assertThat(source.sectionTitle(ReadAddress.Article("p", "Rosetta_Stone", "g4", 1))).isEqualTo("History")
        assertThat(source.sectionTitle(ReadAddress.Article("p", "Rosetta_Stone", "g1", 0))).isNull()   // under the title itself
        assertThat(source.utterances(ReadAddress.Article("p", "Rosetta_Stone", "gone", 0), 5)).isEmpty()
    }

    @Test fun addressAtPicksTheSentenceAtAnOffsetAndLocateRepairsTheSentenceIndex() = runTest {
        // g4 is the "Ptolemaic era. Carved in 196 BC." paragraph (the navbox's <p> is g2 and the History heading g3).
        assertThat(source.addressAt("g4")).isEqualTo(ReadAddress.Article("p", "Rosetta_Stone", "g4", 0))
        assertThat(source.addressAt("g4", offset = 20)).isEqualTo(ReadAddress.Article("p", "Rosetta_Stone", "g4", 1))
        assertThat(source.addressAt("nope")).isNull()
        assertThat(source.firstAddress()).isEqualTo(ReadAddress.Article("p", "Rosetta_Stone", "firstHeading", 0))
        assertThat(source.locate(ReadAddress.Article("p", "Rosetta_Stone", "g4", 9))).isEqualTo(ReadAddress.Article("p", "Rosetta_Stone", "g4", 0))
        assertThat(source.locate(ReadAddress.Article("p", "Rosetta_Stone", "nope", 0))).isNull()
    }

    @Test fun sectionsAreTheTopLevelHeadingsWithTheLeadUnderTheTitle() = runTest {
        val sectioned = """
            <html><body>
            <h1 id="firstHeading">Rosetta Stone</h1>
            <p>The Rosetta Stone is a stele.</p>
            <h2 id="History">History</h2>
            <p>Ptolemaic era.</p>
            <h3 id="Rediscovery">Rediscovery</h3>
            <p>Found in 1799. By French soldiers.</p>
            <h2 id="Reading">Reading the stone</h2>
            <p>Champollion read it.</p>
            </body></html>
        """.trimIndent()
        val s = ArticleReadSource(FakeZimArchive("p", contents = mapOf("Rosetta_Stone" to sectioned)), "p", "Rosetta_Stone", "Rosetta Stone", Dispatchers.Unconfined)
        // The h3 stays inside its h2; the lead before the first h2 is a section of its own, under the article's title.
        assertThat(s.chapters().map { it.title }).containsExactly("Rosetta Stone", "History", "Reading the stone").inOrder()
        assertThat(s.chapterStart(0)).isEqualTo(ReadAddress.Article("p", "Rosetta_Stone", "firstHeading", 0))
        assertThat(s.chapterStart(1)).isEqualTo(ReadAddress.Article("p", "Rosetta_Stone", "History", 0))
        assertThat(s.chapterStart(3)).isNull()
        val all = s.utterances(null, 100)
        assertThat(all.map { s.chapterAt(it.address) }).containsExactly(0, 0, 1, 1, 1, 1, 1, 2, 2).inOrder()
        // Reading order, for a reader's saved place.
        assertThat(s.compare(all[1].address, all[5].address)!!).isLessThan(0)
        assertThat(s.compare(all[5].address, all[5].address)).isEqualTo(0)
        assertThat(s.compare(all[5].address, ReadAddress.Article("p", "Rosetta_Stone", "gone", 0))).isNull()
    }

    @Test fun anArticleWithoutSectionsIsReadAsOne() = runTest {
        val plain = ArticleReadSource(FakeZimArchive("p", contents = mapOf("Stub" to "<html><body><h1>Stub</h1><p>Short. Text.</p></body></html>")), "p", "Stub", "Stub", Dispatchers.Unconfined)
        assertThat(plain.chapters()).isEmpty()
        assertThat(plain.chapterAt(plain.firstAddress()!!)).isNull()
    }

    @Test fun aMissingPageReadsAsNothing() = runTest {
        val empty = ArticleReadSource(FakeZimArchive("p"), "p", "Nothing", "Nothing", Dispatchers.Unconfined)
        assertThat(empty.utterances(null, 10)).isEmpty()
        assertThat(empty.firstAddress()).isNull()
    }
}
