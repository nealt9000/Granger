package app.granger.core.library

import app.granger.core.zim.ZimArchive
import app.granger.core.zim.ZimHit
import app.granger.core.zim.ZimItem
import app.granger.core.zim.ZimMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Kiwix's Gutenberg packs from 2026-11, made by papers2zim 1 (Plan TD): their list in pages and a record per book, laid
 * out as `gutenberg_en_lcc-v_2026-11a.zim` is (inspected 2026-12-18). The rows are that pack's own, the long title
 * included: papers2zim cuts it short in the EPUB's file name.
 */
class GutenbergPapersCommonTest {
    private val longTitle = "An account of a useful discovery to distill double the usual quantity of sea-water, by blowing showers of " +
        "air up through the distilling liquor : and an account of the great benefit of ventilators in many instances, in " +
        "preserving the health and lives of people, in slave and other transport ships ... also an account of the good " +
        "effect of blowing showers of air up through milk, thereby to cure the ill taste which is occasioned by some kinds of food of cows."
    private val longEpub = "An account of a useful discovery to distill double the usual quantity of sea-water, by blowing showers of " +
        "air up through the distilling liquor : and an account of the great benefit of ventilators in many instances, in preserving t.71081.epub"
    private val longKey = "an-account-of-a-useful-discovery"

    private fun row(key: String, title: String, author: String, cover: String?) =
        """{"id": ${q(key)}, "title": ${q(title)}, "author": {"id": "a", "displayName": ${q(author)}, "sortName": "x"},
            "languages": ["en"], "popularity": 1.0, "flames": 3, "coverPath": ${cover?.let(::q) ?: "null"},
            "primaryCollection": "V", "availableFormats": ["epub", "html"], "description": "…"}"""

    private fun page(vararg rows: String) = """{"books": [${rows.joinToString(", ")}]}"""

    private fun record(epub: String) =
        """{"id": "k", "formats": [{"format": "epub", "path": ${q(epub)}, "available": true},
            {"format": "html", "path": "x", "available": true}, {"format": "pdf", "path": "", "available": false}]}"""

    private val epub = GutenbergList.EPUB_MIME

    private val pack = Fake(
        mapOf(
            "books-pages/title/0.json" to json(
                page(
                    row(longKey, longTitle, "Stephen Hales", "covers/71081_cover_image.webp"),
                    row("knots-splices-and-rope-work", "Knots, Splices and Rope Work", "A. Hyatt (Alpheus Hyatt) Verrill", "covers/13510_cover_image.webp"),
                ),
            ),
            "books-pages/title/1.json" to json(
                page(
                    row("no-cover", "No Cover", "Anonymous", null),
                    row("no-epub", "No EPUB", "Anonymous", "covers/9_cover_image.webp"),
                    row("", "No key", "Anonymous", "covers/8_cover_image.webp"),
                ),
            ),
            "books/$longKey.json" to json(record(longEpub)),
            "books/no-cover.json" to json(record("No Cover.555.epub")),
            longEpub to (epub to ByteArray(11)),
            "Knots, Splices and Rope Work.13510.epub" to (epub to ByteArray(7)),
            "No Cover.555.epub" to (epub to ByteArray(5)),
            "covers/13510_cover_image.webp" to ("image/webp" to ByteArray(3)),
        ),
    )

    @Test fun theListIsReadPageByPageWithIdsFromCoversElseRecords() {
        assertEquals(
            listOf(
                GutenbergListing(longTitle, "Stephen Hales", "71081", longKey),
                GutenbergListing("Knots, Splices and Rope Work", "A. Hyatt (Alpheus Hyatt) Verrill", "13510", "knots-splices-and-rope-work"),
                GutenbergListing("No Cover", "Anonymous", "555", "no-cover"),
                GutenbergListing("No EPUB", "Anonymous", "9", "no-epub"),
            ),
            GutenbergList.listings(pack),
        )
    }

    @Test fun aBooksEpubIsItsTitleElseItsRecord() {
        assertEquals(longEpub, GutenbergList.epubPath(pack, GutenbergListing(longTitle, "", "71081", longKey)))
        assertEquals("Knots, Splices and Rope Work.13510.epub", GutenbergList.epubPath(pack, GutenbergListing("Knots, Splices and Rope Work", "", "13510", "k")))
        assertNull(GutenbergList.epubPath(pack, GutenbergListing("No EPUB", "", "9", "no-epub")))
        // A record naming another book's EPUB isn't taken.
        assertNull(GutenbergList.epubPath(pack, GutenbergListing("Other", "", "71082", longKey)))
    }

    @Test fun theShelfListsEveryBookWithAnEpub() {
        val gutenberg = Pack(
            id = "u", filePath = "/p/g.zim", title = "G", description = "", language = "eng", date = "", sizeBytes = 0,
            hasFulltextIndex = false, status = PackStatus.OK, addedAt = 0, name = "gutenberg_en_lcc-v", scraper = "papers2zim-1.2.0",
        )
        assertEquals(
            listOf(
                PackBookEntry(longEpub, longTitle, "Stephen Hales", BookFormat.EPUB, 11, null),
                PackBookEntry("Knots, Splices and Rope Work.13510.epub", "Knots, Splices and Rope Work", "A. Hyatt (Alpheus Hyatt) Verrill", BookFormat.EPUB, 7, null),
                PackBookEntry("No Cover.555.epub", "No Cover", "Anonymous", BookFormat.EPUB, 5, null),
            ),
            PackBookList.list(gutenberg, pack),
        )
        assertEquals(listOf("71081", "13510", "555"), PackBookList.items(gutenberg, pack)!!.map { it.ref })
    }

    @Test fun theCoverIsFoundByItsNewName() {
        assertEquals("covers/13510_cover_image.webp", GutenbergList.coverPath(pack, "13510"))
        assertNull(GutenbergList.coverPath(pack, "71081"))
    }

    @Test fun aPackWithNeitherListListsNothingAndABadPageListsNoRows() {
        assertNull(GutenbergList.listings(Fake(emptyMap())))
        assertEquals(emptyList(), GutenbergList.listings(Fake(mapOf("books-pages/title/0.json" to json("{\"books\": [")))))
        assertEquals(emptyList(), GutenbergList.parsePage("[]"))
    }

    @Test fun anOldPackStillReadsItsScriptList() {
        val js = """var json_data = [["Walden", "Thoreau", "110", 205, "PS"]];"""
        val old = Fake(mapOf(GutenbergList.PATH to ("text/javascript" to js.encodeToByteArray())))
        assertEquals(listOf(GutenbergListing("Walden", "Thoreau", "205")), GutenbergList.listings(old))
    }

    private fun json(text: String) = "application/json" to text.encodeToByteArray()

    private fun q(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /** A pack holding [files] (path to type and bytes). */
    private class Fake(private val files: Map<String, Pair<String, ByteArray>>) : ZimArchive {
        override val uuid = "u"
        override val metadata = ZimMetadata("Project Gutenberg Library", "", "eng", "2026-11-13", "gutenberg_en_lcc-v", "papers2zim-1.2.0", "")
        override val mainPath: String? = "index.html"
        override val hasFulltextIndex = false
        override fun resolvePath(path: String) = path.takeIf { it in files }
        override fun read(path: String) = files[path]?.let { ZimItem(path, it.first, it.second) }
        override fun randomPath(): String? = null
        override fun suggest(query: String, limit: Int) = emptyList<ZimHit>()
        override fun search(query: String, limit: Int) = emptyList<ZimHit>()
        override fun close() {}
    }
}
