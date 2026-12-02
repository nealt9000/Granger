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

/** Plan I8 G15: kept wiki pages take the reader's Field or Night; "Wikipedia's own look" keeps Wikipedia's colours. */
class WikiPackPageTest {
    /** The shape of a page in a kept Wikipedia pack (mwoffliner's Vector 2022 page, as Best 50,000's Moon). */
    private val vector = """<!DOCTYPE html><html class="client-nojs skin-theme-clientpref-os" lang="en"><head><meta charset="UTF-8">
        <title>Moon</title><script>RLCONF={"wgPageName":"Moon"}</script>
        <link href="./_mw_/skins.vector.styles.css" rel="stylesheet" type="text/css">
        </head><body class="skin--responsive skin-vector mediawiki ns-0 skin-vector-2022 action-view"><div class="mw-page-container">
        <div id="mw-content-text"><div class="mw-content-ltr mw-parser-output"><p>The Moon is Earth's only natural satellite.</p>
        </div></div></div></body></html>"""

    @Test fun aKeptWikiPageTakesTheReadersColours() {
        assertTrue(ReaderPage.isWikiPage(vector))
        val served = ReaderPage.prepare(vector)
        val style = "<style id=\"${ReaderPage.WIKI_STYLE_ID}\">${ReaderPage.WIKI_CSS}</style>"
        assertTrue(style in served, served)
        assertTrue(served.indexOf(style) > served.indexOf("skins.vector.styles.css"), "after the skin's own stylesheets")
        assertTrue(served.indexOf(style) < served.indexOf("</head>"), "in the head")
        assertEquals(served.replace(style, ""), vector, "nothing else changes")
        assertEquals(served, ReaderPage.prepare(served), "a page served once isn't styled twice")
    }

    @Test fun ownLookKeepsTheColoursButNotTheReversedPictures() {
        val served = ReaderPage.prepare(vector, ownLook = true)
        assertTrue("<style id=\"${ReaderPage.WIKI_STYLE_ID}\">${ReaderPage.WIKI_FIT_CSS}</style>" in served, served)
        assertTrue(ReaderPage.FIELD.paper !in served.substringBefore("skin-invert"), "no reader colours on the page")
        assertTrue("--background-color-base" !in served)
    }

    @Test fun theWikiCssGivesFieldAndNightAndNeverReversesAPicture() {
        val css = ReaderPage.WIKI_CSS
        assertTrue("color-scheme: light dark !important" in css, "Android's algorithmic darkening leaves the page alone")
        assertTrue(ReaderPage.FIELD.vars() in css && ReaderPage.NIGHT.vars() in css)
        assertTrue(css.indexOf(ReaderPage.NIGHT.vars()) > css.indexOf("prefers-color-scheme: dark"), "Night's colours only when dark")
        // The skin's design tokens, with the page's ground and ink, take Granger's.
        for (token in listOf("--background-color-base:", "--background-color-neutral-subtle:", "--color-base:", "--color-progressive:", "--border-color-base:")) {
            assertTrue(Regex(Regex.escape(token) + " var\\(--g-[a-z0-9]+\\) !important").containsMatchIn(css), token)
        }
        assertTrue("html, body, .mw-page-container { background-color: var(--g-paper) !important; color: var(--g-ink) !important; }" in css)
        // Pictures: none reversed (the skin's night inverts .skin-invert and formulas); none wider than the page.
        assertTrue("invert(" !in css)
        val fit = ReaderPage.WIKI_FIT_CSS
        assertTrue(fit in css)
        assertTrue(Regex("""\.skin-invert-image img, \.skin-invert,[^{]*\{\s*filter: none !important""").containsMatchIn(fit), fit)
        assertTrue(fit.indexOf("filter: none") > fit.indexOf("prefers-color-scheme: dark"), "only in Night, where the skin reverses")
        assertTrue(".mw-parser-output img, .mw-parser-output video { max-width: 100%; height: auto; }" in fit)
    }

    @Test fun pagesWithALookOfTheirOwnAreLeftAlone() {
        val others = listOf(
            // Stack Exchange, iFixit, a WordPress site, a Gutenberg book, DevDocs.
            """<html class="html__responsive"><head><link rel="stylesheet" href="../../static/css/stacks.css"></head><body class="question-page unified-theme"><p>Q</p></body></html>""",
            """<html lang="fr"><head></head><body class="page-background-gradient chakra-ui-light"><p>Guide</p></body></html>""",
            """<html><head></head><body class="wp-singular page-template"><p>About</p></body></html>""",
            """<html lang="en"><head></head><body><h1>A Middle High German Primer</h1></body></html>""",
            """<html class="_theme-default"><head></head><body><p>git</p></body></html>""",
            // A Kiwix-drawn main page in a Wikipedia pack (a gallery of its own, no article body).
            """<html><head></head><body class="skin-vector-2022"><div class="item"><figure><img src="a.png"></figure></div></body></html>""",
            // Older wiki pages (mwoffliner's earlier page): MediaWiki's body without the Vector 2022 page.
            """<html><head></head><body class="mw-body mediawiki"><div class="mw-parser-output"><p>x</p></div></body></html>""",
            // The skin's name only in a script, not on the body.
            """<html><head><script>var s="skin-vector-2022"</script></head><body><div class="mw-parser-output">x</div></body></html>""",
            // No head to put the style in.
            """<body class="skin-vector-2022"><div class="mw-parser-output">x</div></body>""",
        )
        for (page in others) {
            assertEquals(page, ReaderPage.prepare(page), page)
            assertEquals(page, ReaderPage.prepare(page, ownLook = true), page)
        }
    }

    @Test fun anOnlinePageInWikipediasOwnLook() {
        val page = OnlineWikipediaArchive.transform("<html><head></head><body><p>Moon</p></body></html>", "Moon")
        assertEquals(ReaderPage.inlineStylesheet(page), ReaderPage.prepare(page), "the reader's look by default")
        val own = ReaderPage.prepare(page, ownLook = true)
        assertTrue(ReaderPage.onlineCss(ownLook = true) in own)
        assertTrue(ReaderPage.WIKIPEDIA_DAY.vars() in own && ReaderPage.WIKIPEDIA_NIGHT.vars() in own)
        assertTrue(ReaderPage.FIELD.vars() !in own && ReaderPage.NIGHT.vars() !in own)
        assertEquals(ReaderPage.ONLINE_CSS, ReaderPage.onlineCss(ownLook = false))
        // The layout is the same in either look: only the palette lines differ.
        val granger = ReaderPage.onlineCss(false).lines()
        val wiki = ReaderPage.onlineCss(true).lines()
        assertEquals(granger.size, wiki.size)
        assertTrue(granger.zip(wiki).count { (a, b) -> a != b } <= 3)
    }
}
