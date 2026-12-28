package app.granger.core.library

import app.granger.core.zim.ZimArchive
import app.granger.core.zim.ZimHit
import app.granger.core.zim.ZimItem
import app.granger.core.zim.ZimMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Plan LB3 round 1 (2026-12-10): a textbook page's foot shows whatever the page ends with (K-12's Algebra pages end with
 * a video's picture and an emptied `<iframe>`), embedded videos become links, and the contents' rows are whole links.
 */
class TextbookHtmlCommonTest {
    private class Pages(private val files: Map<String, String>) : ZimArchive {
        override val uuid = "u"
        override val metadata = ZimMetadata("t", "", "eng", "2026-01-16", "libretexts.org_en_test", "mindtouch2zim", "")
        override val mainPath: String? = "index.html"
        override val hasFulltextIndex = false
        override fun resolvePath(path: String) = path.takeIf { it in files }
        override fun read(path: String) = files[path]?.let { ZimItem(path, "application/json", it.encodeToByteArray()) }
        override fun randomPath(): String? = null
        override fun suggest(query: String, limit: Int) = emptyList<ZimHit>()
        override fun search(query: String, limit: Int) = emptyList<ZimHit>()
        override fun close() {}
    }

    private val pack = Pack("u", "", "t", "", "eng", "", 0, true, PackStatus.OK, 0)
    private val pages = listOf(TextbookPage(0, 0, "1", "1: One", "b/1"), TextbookPage(1, 1, "2", "1.1: Two", "b/2"), TextbookPage(2, 1, "3", "1.2: Three", "b/3"))
    private val index = TextbookIndex(mapOf("b" to pages))

    private fun json(html: String) = "{\"htmlBody\": \"" + html.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"}"

    private fun page(body: String, words: TextbookWords = TextbookWords()): String =
        TextbookHtml.page(Pages(mapOf("content/page_content_2.json" to json(body))), "2", TextbookAt(pack, "", "b", pages, 1), "Book", index, words)!!

    /** The foot comes after the page, outside anything of the page's: in the body, after the page's own div. */
    private fun footIsLast(html: String) {
        val foot = html.indexOf("<nav class=\"g-book-nav\">")
        assertTrue(foot > 0, "the foot is there")
        assertTrue(html.substring(0, foot).endsWith("</div>"), "the foot follows the page's div")
        assertFalse(html.substring(0, foot).substringAfterLast("<div class=\"g-page\">").contains("<iframe", ignoreCase = true), "no frame left open above it")
        assertTrue(html.contains("rel=\"prev\" href=\"page_1\"") && html.contains("rel=\"next\" href=\"page_3\""))
    }

    @Test fun aPageThePackHoldsNothingForSaysSo() {
        // K-12's "College Algebra": every section's htmlBody is empty, so the reader showed only the book's line and foot.
        for (body in listOf("", " \n", "<p>&nbsp;</p>", "<div><!-- <img> --></div>", "<p></p><script>x()</script>")) {
            val html = page(body)
            assertTrue(html.contains("<p class=\"g-empty\">This page has no text in this pack.</p></div>"), "for: $body")
            footIsLast(html)
        }
        assertTrue(page("", TextbookWords(noText = "Sin texto")).contains("Sin texto"))
    }

    @Test fun aPageWithWordsOrAPictureSaysNothingOfThat() {
        for (body in listOf("<p>Factor.</p>", "plain", "<p><img src=\"content/a.png\"></p>", "<svg></svg>", "&nbsp;x")) {
            assertFalse(page(body).contains("class=\"g-empty\""), "for: $body")
        }
    }

    @Test fun aPageEndingWithAnEmbeddedVideoKeepsItsFoot() {
        // As K-12's Algebra pages end (page 4269): the video's picture, linked, then the emptied frame.
        val k12 = "<p>Video:</p><div class=\"mt-video-widget mt-video-width-55\"><div style=\"width: 450px; height: 0px; position: relative; " +
            "padding-bottom: 0;\"><a href=\"https://www.youtube.com/embed/ewEorPD4kdA?vq=hd1080\" target=\"_blank\"><div class=\"zim-removed-video\">" +
            "<img src=\"content/i.ytimg.com.fuzzy.replayweb.page/vi/ewEorPD4kdA/thumbnail.jpg\"></img></div></a><iframe style=\"display: none;\"></iframe></div></div>"
        val html = page(k12)
        footIsLast(html)
        assertFalse(html.contains("<iframe"))
        assertTrue(html.contains("src=\"../content/i.ytimg.com"), "the picture stays, from the pack")
        // The widget's zero-height box no longer lets the picture spill over the foot.
        assertTrue(html.contains(".mt-video-widget > div { width: auto !important"))
    }

    @Test fun aFrameWithAnAddressBecomesALinkToTheVideo() {
        val html = page("<p>Watch.</p><iframe src=\"https://www.youtube.com/embed/abc\" width=\"560\"></iframe>", TextbookWords(video = "Ver el video en línea"))
        footIsLast(html)
        assertTrue(html.contains("<p class=\"g-video\"><a href=\"https://www.youtube.com/embed/abc\">▶ Ver el video en línea</a></p>"))
    }

    @Test fun anUnclosedOrSelfClosedFrameSwallowsNothing() {
        // HTML has no self-closing iframe: left as it is, the rest of the page and the foot would be its hidden fallback.
        for (frame in listOf("<iframe src='//player.vimeo.com/video/1'/>", "<IFRAME src=\"https://example.org/v\">")) {
            val html = page("<p>Before.</p>$frame<p>After.</p>")
            footIsLast(html)
            assertTrue(html.contains("<p>After.</p>"), frame)
            assertTrue(html.contains("class=\"g-video\""), frame)
        }
        assertTrue(page("<iframe src='//player.vimeo.com/video/1'/>").contains("href=\"https://player.vimeo.com/video/1\""))
        assertEquals("<p>a</p><p>b</p>", TextbookHtml.withoutFrames("<p>a</p><iframe style=\"display: none;\"></iframe><p>b</p>", TextbookWords()))
        assertEquals("plain", TextbookHtml.withoutFrames("plain", TextbookWords()))
    }

    @Test fun eachRowOfTheContentsIsAWholeLink() {
        val html = TextbookHtml.contents(TextbookAt(pack, "", "b", pages, 0), "Book", "", TextbookPlace("2", 0f, setOf("2")), TextbookWords())
        assertTrue(html.contains("<li class=\"g-section g-read g-here\"><a href=\"page_2\">1.1: Two<span class=\"g-mark\" role=\"img\" aria-label=\"Already read\"> ✓</span></a>"))
        assertTrue(html.contains("ol.g-toc li > a { display: block;"))
    }
}
