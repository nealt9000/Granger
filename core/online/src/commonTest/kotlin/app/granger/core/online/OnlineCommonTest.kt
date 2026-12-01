package app.granger.core.online

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The online parsers and the page transform, on the JVM and iOS alike (Plan I1). */
class OnlineCommonTest {
    @Test fun summaryParses() {
        val json = """{"type":"standard","title":"Moon","titles":{"canonical":"Moon","normalized":"Moon"},
            "extract":"The Moon is Earth's only natural satellite.","description":"Natural satellite of Earth",
            "thumbnail":{"source":"https://upload.wikimedia.org/a/b/Moon.jpg?x=1"},"wikibase_item":"Q405","revision":"123"}"""
        val s = WikimediaClient.summaryOf(parseObject(json)!!)!!
        assertEquals("Moon", s.key)
        assertEquals(405L, s.qid)
        assertEquals(123L, s.revision)
        assertEquals("https://upload.wikimedia.org/a/b/Moon.jpg", s.thumbnail)
        assertEquals(s, WikimediaClient.summaryFromJson(WikimediaClient.summaryToJson(s)))
        assertNull(WikimediaClient.summaryOf(parseObject("""{"type":"disambiguation","title":"X","extract":""}""")!!))
    }

    @Test fun batchFollowsNormalisationsAndRedirects() {
        val json = """{"query":{"normalized":[{"from":"moon","to":"Moon"}],"redirects":[{"from":"Luna","to":"Moon"}],
            "pages":[{"title":"Moon","extract":"Knowth (; Irish: Cnóbha) is","pageprops":{"wikibase_item":"Q405"}},{"title":"Nope","missing":true}]}}"""
        val got = WikimediaClient.batchOf(json, listOf("moon", "Luna", "Nope"))
        assertEquals(setOf("moon", "Luna"), got.keys)
        assertEquals("Knowth (Irish: Cnóbha) is", got.getValue("moon").extract)
    }

    @Test fun hitsAndRelated() {
        val hits = WikimediaClient.hitsOf("""{"pages":[{"key":"Moon","title":"Moon","description":null,"excerpt":"the <span class=\"searchmatch\">Moon</span> &amp; sky"}]}""")
        assertEquals("the Moon & sky", hits.single().excerpt)
        assertNull(hits.single().description)
        val related = WikimediaClient.relatedOf("""{"query":{"pages":[{"title":"B b","index":2},{"title":"A","index":1,"pageprops":{"wikibase_item":"Q1"}}]}}""")
        assertEquals(listOf("A", "B_b"), related.map { it.key })
        assertEquals(1L, related.first().qid)
    }

    @Test fun keysAndPictures() {
        assertEquals("AC%2FDC", WikimediaClient.enc("AC/DC"))
        assertEquals("Albert Einstein", WikimediaClient.titleOfKey("Albert_Einstein"))
        assertEquals("Café", WikimediaClient.titleOfKey("Caf%C3%A9"))
        assertEquals("Moon,_full.jpg", OnlineWikipediaArchive.fileName("_assets_/x/Moon%252C_full.jpg"))
        // Commons keys a file's folders by the MD5 of its name.
        assertTrue(OnlineWikipediaArchive.commonsThumbUrl("I/Example.jpg", 960).startsWith("https://upload.wikimedia.org/wikipedia/commons/thumb/a/a9/Example.jpg/960px-"))
    }

    @Test fun transformMakesAReaderPage() {
        val html = """<html><head><base href="//en.wikipedia.org/wiki/"><link rel="stylesheet" href="x.css"><script>1</script></head>
            <body><p><a href="./Earth">Earth</a> <a href="//commons.wikimedia.org/x">c</a></p>
            <img src="//upload.wikimedia.org/a/Moon.jpg?x=1" srcset="//upload.wikimedia.org/a/Moon2x.jpg 2x"></body></html>"""
        val out = OnlineWikipediaArchive.transform(html, "Moon")
        assertTrue("href=\"Earth\"" in out, out)
        assertTrue("https://commons.wikimedia.org/x" in out, out)
        assertTrue("src=\"_img/upload.wikimedia.org/a/Moon2x.jpg\"" in out, out)
        assertTrue("<script" !in out && "<base" !in out && "x.css" !in out, out)
        assertTrue("<h1>Moon</h1>" in out, out)
        assertEquals(listOf("_img/upload.wikimedia.org/a/Moon2x.jpg"), OnlineWikipediaArchive.picturesOf(out))
    }

    @Test fun featuredReadsTheArticleAndThePicture() {
        val en = """{"tfa":{"type":"standard","title":"Tôn Thất Đính","titles":{"canonical":"T%C3%B4n_Th%E1%BA%A5t_%C4%90%C3%ADnh","normalized":"Tôn Thất Đính"},
            "extract":"Tôn Thất Đính was a general.","thumbnail":{"source":"https://upload.wikimedia.org/a.jpg?x=1"},"wikibase_item":"Q1"},
            "image":{"title":"File:Moon_over_sea.jpg","thumbnail":{"source":"https://upload.wikimedia.org/thumb/m.jpg"},
            "description":{"text":"The Moon over the sea","html":"<p>x</p>"},"artist":{"text":"A. Photographer"},"file_page":"https://commons.wikimedia.org/wiki/File:Moon_over_sea.jpg"}}"""
        val f = WikimediaClient.featuredOf(en)!!
        assertEquals("Tôn Thất Đính", f.article!!.title)
        assertEquals("Moon over sea", f.picture!!.title)
        assertEquals("The Moon over the sea", f.picture!!.description)
        val es = """{"image":{"title":"File:X.png","thumbnail":{"source":"https://upload.wikimedia.org/x.png"}},"mostread":{}}"""
        assertNull(WikimediaClient.featuredOf(es)!!.article)
        assertNull(WikimediaClient.featuredOf("""{"news":[]}"""))
    }

    @Test fun languageLinkReadsTheOtherTitle() {
        assertEquals("Luna", WikimediaClient.languageLinkOf("""{"query":{"pages":[{"title":"Moon","langlinks":[{"lang":"es","title":"Luna"}]}]}}"""))
        assertEquals("Monte_Everest", WikimediaClient.languageLinkOf("""{"query":{"pages":[{"title":"Mount Everest","langlinks":[{"lang":"es","title":"Monte Everest"}]}]}}"""))
        assertNull(WikimediaClient.languageLinkOf("""{"query":{"pages":[{"title":"Obscure"}]}}"""))
    }

    @Test fun pagePiecesAreThere() {
        assertTrue("color-scheme: light dark" in ReaderPage.ONLINE_CSS)
        assertTrue("GrangerBridge.noteLink" in ReaderPage.TAP_SCRIPT && "toggleChrome" in ReaderPage.TAP_SCRIPT)
    }
    /** Plan I8 G10, G11: an online page carries its stylesheet itself, so its colours and widths don't hang on a request. */
    @Test fun anOnlinePageCarriesItsStylesheet() {
        val page = OnlineWikipediaArchive.transform("<html><head></head><body><p>Moon</p></body></html>", "Moon")
        val served = ReaderPage.inlineStylesheet(page)
        assertTrue("${ReaderPage.APP_PACK}/${ReaderPage.CSS_NAME}" !in served, served)
        assertTrue("<style id=\"${ReaderPage.STYLE_ID}\">${ReaderPage.ONLINE_CSS}</style>" in served, served)
        assertTrue(served.indexOf(ReaderPage.STYLE_ID) < served.indexOf("<body"), "in the head")
        assertTrue("<p>Moon</p>" in served)
        // A pack's page, or one already served, comes back as it was.
        val pack = "<html><head><link rel=\"stylesheet\" href=\"../-/style.css\"></head><body></body></html>"
        assertEquals(pack, ReaderPage.inlineStylesheet(pack))
        assertEquals(served, ReaderPage.inlineStylesheet(served))
        // A kept page saved with the link in another spelling still takes it.
        val kept = "<HTML><HEAD><LINK href=\"https://zim.granger.invalid/_granger/online.css\" rel=stylesheet></HEAD><BODY>x</BODY></HTML>"
        assertTrue(ReaderPage.STYLE_ID in ReaderPage.inlineStylesheet(kept) && "<LINK" !in ReaderPage.inlineStylesheet(kept))
    }
}
