package app.granger.ebook

import app.granger.core.speech.ReadAddress
import app.granger.core.speech.UtteranceKind
import app.granger.testPublicationWithContent
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BookReadSourceTest {
    private val publication = testPublicationWithContent(
        title = "Hamlet",
        chapters = linkedMapOf(
            "c001.xhtml" to "<h1>Act I</h1><p>Who's there? Nay, answer me. Stand and unfold yourself.</p><p>Long live the king!</p><aside epub:type=\"footnote\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><p>A footnote.</p></aside>",
            "c002.xhtml" to "<h2>Act II</h2><p>Second act begins.</p>",
        ),
    )
    private val source = BookReadSource(publication, "book:granger:hamlet", "Hamlet", Dispatchers.Unconfined)

    @Test fun utterancesWalkTheBookInOrderWithHeadingsAndNoFootnotes() = runTest {
        val all = source.utterances(null, 50)
        assertThat(all.map { it.text }).containsExactly(
            "Act I", "Who's there?", "Nay, answer me.", "Stand and unfold yourself.", "Long live the king!", "Act II", "Second act begins.",
        ).inOrder()
        assertThat(all[0].kind).isEqualTo(UtteranceKind.HEADING)
        assertThat(all.map { it.paragraph }).containsExactly(0, 1, 1, 1, 2, 3, 4).inOrder()
        assertThat(all[1].pauseAfterMs).isEqualTo(350L)
        assertThat(all[3].pauseAfterMs).isEqualTo(700L)
        val a = all[2].address as ReadAddress.Book
        assertThat(a.bookId).isEqualTo("book:granger:hamlet")
        assertThat(a.sentence).isEqualTo(1)
        assertThat(source.key).isEqualTo("book:book:granger:hamlet")
        // Every sentence has a locator the navigator can decorate: the element's, with the sentence as its text.
        val locator = source.locatorOf(all[2])!!
        assertThat(locator.text.highlight).isEqualTo("Nay, answer me.")
        assertThat(locator.text.before).isEqualTo("Who's there? ")
        assertThat(locator.href.toString()).isEqualTo("c001.xhtml")
    }

    @Test fun utterancesFromAnAddressReopenTheIteratorThere() = runTest {
        val all = source.utterances(null, 50)
        val from = all[4].address                       // "Long live the king!"
        val fresh = BookReadSource(publication, "book:granger:hamlet", "Hamlet", Dispatchers.Unconfined)
        assertThat(fresh.utterances(from, 10).map { it.text }).containsExactly("Long live the king!", "Act II", "Second act begins.").inOrder()
        assertThat(fresh.locate(from)).isEqualTo(from)
        assertThat(fresh.locate(ReadAddress.Book("book:granger:hamlet", "not json", 0))).isNull()
    }

    @Test fun sectionTitleComesFromTheTableOfContentsWhenTheLocatorHasNone() = runTest {
        val withToc = testPublicationWithContent(
            title = "Hamlet",
            chapters = linkedMapOf("c001.xhtml" to "<p>Who's there?</p>", "c002.xhtml" to "<p>Second act begins.</p>"),
            toc = listOf("c001.xhtml" to emptyList(), "c002.xhtml" to emptyList()),      // the helper titles entries with their href
        )
        val s = BookReadSource(withToc, "book:granger:hamlet", "Hamlet", Dispatchers.Unconfined)
        val all = s.utterances(null, 10)
        assertThat(s.sectionTitle(all[0].address)).isEqualTo("c001.xhtml")
        assertThat(s.sectionTitle(all[1].address)).isEqualTo("c002.xhtml")
    }

    @Test fun listenSkipsTheCoverAndContentsListButNotAPreface() = runTest {
        // A Classics book as the builder makes it: a cover outside the contents, then "Front matter" (the chapter list).
        val book = testPublicationWithContent(
            title = "Pride and Prejudice",
            chapters = linkedMapOf(
                "cover.xhtml" to "<p>Cover.</p>",
                "c001.xhtml" to "<p>I., II., III.</p>",
                "c002.xhtml" to "<h1>Preface</h1><p>Walt Whitman has somewhere a fine distinction.</p>",
                "c003.xhtml" to "<h1>Chapter I.</h1><p>It is a truth universally acknowledged.</p>",
            ),
            toc = listOf("c001.xhtml" to emptyList(), "c002.xhtml" to emptyList(), "c003.xhtml" to emptyList()),
            tocTitles = mapOf("c001.xhtml" to "Front matter", "c002.xhtml" to "Preface", "c003.xhtml" to "Chapter I."),
        )
        val s = BookReadSource(book, "book:granger:pride", "Pride and Prejudice", Dispatchers.Unconfined)
        assertThat(s.utterances(s.firstAfterFrontMatter(), 1).single().text).isEqualTo("Preface")
        val contents = s.addressAtHref("c001.xhtml")!!
        assertThat(s.utterances(s.pastFrontMatter(contents), 1).single().text).isEqualTo("Preface")
        // Anywhere past the front matter, Listen starts where it is.
        val chapter = s.addressAtHref("c003.xhtml")!!
        assertThat(s.pastFrontMatter(chapter)).isEqualTo(chapter)
        assertThat(BookReadSource.isFrontMatter("List of Illustrations.")).isTrue()
        assertThat(BookReadSource.isFrontMatter("Preface")).isFalse()
    }

    @Test fun addressAtHrefStartsAChapter() = runTest {
        val at = source.addressAtHref("c002.xhtml")!!
        assertThat(source.utterances(at, 1).single().text).isEqualTo("Act II")
        assertThat(source.addressAtHref("c999.xhtml")).isNull()
    }

    @Test fun chaptersAreTheContentsWithTheirStartsAndTheChapterASentenceIsIn() = runTest {
        val book = testPublicationWithContent(
            title = "Hamlet",
            chapters = linkedMapOf(
                "front.xhtml" to "<p>A play in five acts.</p>",
                "c001.xhtml" to "<h1>Act I</h1><p>Who's there?</p>",
                "c001b.xhtml" to "<p>Still Act I, the file split in two.</p>",
                "c002.xhtml" to "<h1 id=\"s1\">Act II</h1><p>Second act begins.</p><h2 id=\"s2\">Scene two</h2><p>A room in the castle. Enter Polonius.</p>",
            ),
            toc = listOf("c001.xhtml" to emptyList(), "c002.xhtml#s1" to listOf("c002.xhtml#s2")),
        )
        val s = BookReadSource(book, "book:granger:hamlet", "Hamlet", Dispatchers.Unconfined)
        assertThat(s.chapters().map { it.title to it.depth }).containsExactly("c001.xhtml" to 0, "c002.xhtml#s1" to 0, "c002.xhtml#s2" to 1).inOrder()
        // A file's entry starts at its top; an anchored one at the anchored element.
        assertThat(s.utterances(s.chapterStart(0), 1).single().text).isEqualTo("Act I")
        assertThat(s.utterances(s.chapterStart(2), 1).single().text).isEqualTo("Scene two")
        assertThat(s.chapterStart(3)).isNull()
        val all = s.utterances(null, 50)
        assertThat(all.map { it.text to s.chapterAt(it.address) }).containsExactly(
            "A play in five acts." to null,                         // before the first entry
            "Act I" to 0, "Who's there?" to 0, "Still Act I, the file split in two." to 0,   // an untitled file stays in its chapter
            "Act II" to 1, "Second act begins." to 1,
            "Scene two" to 2, "A room in the castle." to 2, "Enter Polonius." to 2,
        ).inOrder()
        // The anchored start is the same place the voice reads through, so the boundary is exact.
        assertThat(s.compare(s.chapterStart(2)!!, all[6].address)).isEqualTo(0)
        assertThat(s.compare(all[3].address, all[4].address)!!).isLessThan(0)
        assertThat(s.compare(all[8].address, all[7].address)!!).isGreaterThan(0)
    }

    /** GRA-173: a Gutenberg book is often one big file, and its file was read again for every chapter before Listen spoke. */
    @Test fun listenInAOneFileBookReadsTheFileAFixedNumberOfTimes() = runTest {
        suspend fun reads(chapters: Int): Int {
            var reads = 0
            val body = (1..chapters).joinToString("") { "<h2 id=\"ch$it\">Chapter $it</h2><p>Words of chapter $it are here.</p>" }
            val book = testPublicationWithContent(
                chapters = linkedMapOf("b.xhtml" to body), toc = (1..chapters).map { "b.xhtml#ch$it" to emptyList() }, onRead = { reads++ },
            )
            val s = BookReadSource(book, "book:gutenberg:1", "Big", Dispatchers.Unconfined)
            val page = Locator(href = Url("b.xhtml")!!, mediaType = MediaType.XHTML)
            val at = s.pastFrontMatter(s.addressAtText(page, "Words of chapter 3 are here.")!!)
            assertThat(s.utterances(at, 1).single().text).isEqualTo("Words of chapter 3 are here.")
            assertThat(s.chapterAt(at)).isEqualTo(2)
            return reads
        }
        assertThat(reads(40)).isEqualTo(reads(4))
    }

    /** Every shape of anchor starts where Readium's own iterator would, had it been opened there. */
    @Test fun anchorsOfEveryShapeStartAtTheirOwnElement() = runTest {
        val book = testPublicationWithContent(
            chapters = linkedMapOf(
                "b.xhtml" to "<p id=\"top\">Opening words.</p>" +
                    "<div id=\"div\"><hr/><div><h2>One</h2></div><p>First.</p></div>" +
                    "<div id=\"tail\"><p>Inner before tail.</p>Tail words.</div>" +
                    "<p id=\"empty\"></p><p>After the empty one.</p>" +
                    "<p id=\"note\"></p><aside><p>A note.</p></aside><p>After the note.</p>" +
                    "<p id=\"br\">Line one.<br/>Line two.</p>" +
                    "<p id=\"end\"></p>",
                "c.xhtml" to "<p>Next file.</p>",
            ),
            toc = listOf("top", "div", "tail", "empty", "note", "br", "missing", "end").map { "b.xhtml#$it" to emptyList() },
        )
        val s = BookReadSource(book, "book:gutenberg:2", "Shapes", Dispatchers.Unconfined)
        val starts = s.chapters().indices.map { s.utterances(s.chapterStart(it), 1).single().text }
        assertThat(starts).containsExactly(
            "Opening words.", "One", "Inner before tail.", "After the empty one.", "After the note.", "Line one.",
            "Opening words.",   // no such anchor: the file's top
            "Next file.",       // nothing left in its file
        ).inOrder()
    }

    /** Project Gutenberg's usual anchors: a chapter starts at its heading, not at the top of the file. */
    @Test fun anInlineAnchorStartsAtTheHeadingItIsIn() = runTest {
        val book = testPublicationWithContent(
            chapters = linkedMapOf(
                "b.xhtml" to "<p>The title page.</p><h2><a id=\"in\"></a>Chapter one</h2><p>First.</p>" +
                    "<div><p>Before.</p><a id=\"between\"></a><h2>Chapter two</h2><p>Second.</p></div>",
            ),
            toc = listOf("b.xhtml#in" to emptyList(), "b.xhtml#between" to emptyList()),
        )
        val s = BookReadSource(book, "book:gutenberg:3", "Inline", Dispatchers.Unconfined)
        assertThat(s.utterances(s.chapterStart(0), 1).single().text).isEqualTo("Chapter one")
        assertThat(s.utterances(s.chapterStart(1), 1).single().text).isEqualTo("Chapter two")
        assertThat(s.utterances(null, 10).map { s.chapterAt(it.address) }).containsExactly(null, 0, 0, 0, 1, 1).inOrder()
    }

    @Test fun aBookWithoutContentsHasNoChapters() = runTest {
        assertThat(source.chapters()).isEmpty()
        assertThat(source.chapterAt(source.utterances(null, 1).single().address)).isNull()
    }

    @Test fun addressAtAVisibleElementOrASelectionPicksItsSentence() = runTest {
        val chapterTwo = Locator(href = Url("c002.xhtml")!!, mediaType = MediaType.XHTML, locations = Locator.Locations(progression = 0.0))
        val at = source.addressAt(chapterTwo)!!
        assertThat(source.utterances(at, 1).single().text).isEqualTo("Act II")

        val fresh = BookReadSource(publication, "book:granger:hamlet", "Hamlet", Dispatchers.Unconfined)
        val all = fresh.utterances(null, 50)
        val paragraph = fresh.locatorOf(all[1])!!      // the element of "Who's there? …"
        val selection = paragraph.copy(text = Locator.Text(before = "Nay, answer me. ", highlight = "Stand and unfold", after = " yourself."))
        val picked = source.addressAt(selection)!!
        assertThat(picked.sentence).isEqualTo(2)
        assertThat(source.utterances(picked, 1).single().text).isEqualTo("Stand and unfold yourself.")
        assertThat(source.sectionTitle(picked)).isNull()   // the test publication's locators carry no chapter title
    }

    @Test fun addressAtTextFindsTheSentenceHoldingThePagesFirstWords() = runTest {
        val page = Locator(href = Url("c001.xhtml")!!, mediaType = MediaType.XHTML, locations = Locator.Locations(progression = 0.6))
        val at = source.addressAtText(page, "Stand and   unfold yourself. Long live")!!   // the page's words, whitespace as the DOM has it
        assertThat(source.utterances(at, 1).single().text).isEqualTo("Stand and unfold yourself.")
        val king = source.addressAtText(page, "Long live the king!")!!
        assertThat(source.utterances(king, 1).single().text).isEqualTo("Long live the king!")
        assertThat(source.addressAtText(page, "Second act begins.")).isNull()           // another chapter's words
        assertThat(source.addressAtText(page, "   ")).isNull()
    }
}
