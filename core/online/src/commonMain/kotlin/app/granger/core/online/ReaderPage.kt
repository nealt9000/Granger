package app.granger.core.online

/**
 * The reader's page pieces both phones load (Plan I2 Task 2, builder's call 5): Wikipedia online's stylesheet and the
 * tap/link script. Android serves the stylesheet at `<ZimUrls.base>_granger/online.css` and runs the script after each
 * page; iOS does the same through its `granger-zim:` scheme handler, with a shim that gives the script the
 * `GrangerBridge` object Android's WebView provides.
 */
object ReaderPage {
    /** The pseudo-pack Granger's own files are served from: `<ZimUrls.base>_granger/<file>`. */
    const val APP_PACK = "_granger"
    const val CSS_NAME = "online.css"

    /**
     * A page's colours: [paper] behind, [ink] and [ink2] (captions, notes) on it, [line] for rules and borders, [link], and
     * [rail] for boxes set off from the page (infoboxes, table heads).
     */
    class Palette(val paper: String, val ink: String, val ink2: String, val line: String, val link: String, val rail: String) {
        internal fun vars() = "--g-paper: $paper; --g-ink: $ink; --g-ink2: $ink2; --g-line: $line; --g-link: $link; --g-rail: $rail;"
    }

    /** Granger's reader colours: Field by day, Night at night (the app's themes, Plan T1). */
    val FIELD = Palette("#F3EEE4", "#1F1813", "#4A453F", "#D3C9B6", "#2E4A45", "#E8E1D3")
    val NIGHT = Palette("#12211E", "#EFE4D0", "#C9C2B6", "#2E4540", "#F0A35E", "#1A2E2A")

    /** Wikipedia's own colours, day and night (its Vector skin's), for the reader's "Wikipedia's own look" (Plan I8 G15). */
    val WIKIPEDIA_DAY = Palette("#FFFFFF", "#202122", "#54595D", "#A2A9B1", "#3366CC", "#F8F9FA")
    val WIKIPEDIA_NIGHT = Palette("#101418", "#EAECF0", "#A2A9B1", "#72777D", "#88A3E8", "#202122")

    /** Wikipedia online's look in Granger's reader colours (Plan O1 Task 3); Field by day, Night when the page is dark. */
    val ONLINE_CSS: String get() = onlineCss(ownLook = false)

    /**
     * Wikipedia online's stylesheet: in Granger's colours, or with [ownLook] (the reader setting, Plan I8 G15) in
     * Wikipedia's own. Its layout, widths and pictures are the same either way.
     */
    fun onlineCss(ownLook: Boolean): String = if (ownLook) onlineOwn else onlineGranger

    private val onlineGranger by lazy { onlineCss(FIELD, NIGHT, plate = FIELD.paper) }
    private val onlineOwn by lazy { onlineCss(WIKIPEDIA_DAY, WIKIPEDIA_NIGHT, plate = WIKIPEDIA_DAY.paper) }

    private fun onlineCss(day: Palette, night: Palette, plate: String): String = """/* Wikipedia read online (Plan O1 Task 3): Wikipedia's article look in Granger's reader colours. The page declares
   `color-scheme: light dark`, so the WebView's algorithmic darkening leaves it alone and these rules colour it:
   Field by day, Night when the reader's theme is dark (prefers-color-scheme follows it). */
:root {
  color-scheme: light dark;
  ${day.vars()}
  --color-base: var(--g-ink); --background-color-base: var(--g-paper);
}
@media (prefers-color-scheme: dark) {
  :root {
    ${night.vars()}
  }
  img:not([src${"$"}=".svg"]):not(.mw-file-element[data-file-type="drawing"]) { filter: brightness(.9); }
  .mw-file-element[data-file-type="drawing"], img[src*=".svg"], .mwe-math-fallback-image-inline, .mwe-math-fallback-image-display {
    background: $plate; border-radius: 2px;
  }
}
html, body { background: var(--g-paper); color: var(--g-ink); }
body {
  font-family: sans-serif; line-height: 1.6; margin: 0 16px 48px; word-wrap: break-word; overflow-wrap: break-word;
  font-size: 100%;
}
h1, h2, h3, h4 { font-family: serif; font-weight: normal; line-height: 1.25; }
h1 { font-size: 1.8em; margin: .6em 0 .4em; }
h2 { font-size: 1.45em; border-bottom: 1px solid var(--g-line); padding-bottom: .15em; margin-top: 1.4em; }
h3 { font-size: 1.2em; font-weight: bold; }
a, a:visited { color: var(--g-link); text-decoration: none; }
a.new { opacity: .7; }
p { margin: .5em 0 .8em; }
img { max-width: 100%; height: auto; }
figure, .thumb { margin: 12px 0; }
figure[typeof~="mw:File/Thumb"], figure[typeof~="mw:File/Frame"] { display: table; max-width: 100%; }
figcaption { display: table-caption; caption-side: bottom; font-size: .85em; color: var(--g-ink2); line-height: 1.4; padding-top: 4px; }
table { display: block; overflow-x: auto; max-width: 100%; border-collapse: collapse; }
td, th { border-color: var(--g-line); }
.wikitable { background: var(--g-paper); color: var(--g-ink); }
.wikitable > tr > th, .wikitable > * > tr > th { background: var(--g-rail); }
.wikitable td, .wikitable th { border: 1px solid var(--g-line); padding: .2em .4em; }
.infobox {
  font-size: .88em; width: 100% !important; float: none !important; margin: 0 0 1em; border: 1px solid var(--g-line);
  background: var(--g-rail) !important; color: var(--g-ink) !important;
}
/* A phone-width page (Plan I8 G3): a sidebar, figure or other floated box takes the whole width, so the text never
   runs in a sliver beside it ("Renaissance" beside its sidebar). Wikipedia's own narrow-screen rules need a wrapper
   inside the body that Parsoid's page lacks (its body is .mw-parser-output). */
@media (max-width: 640px) {
  .mw-parser-output .sidebar, .mw-parser-output .sidebar-left, .mw-parser-output .portalright,
  .mw-parser-output .side-box-right, .mw-parser-output .quotebox, .mw-parser-output .tright, .mw-parser-output .tleft,
  .mw-parser-output .floatright, .mw-parser-output .floatleft, .mw-parser-output .thumb, .mw-parser-output .tmulti,
  .mw-parser-output figure.mw-halign-right, .mw-parser-output figure.mw-halign-left,
  .mw-parser-output section > [style*="float"], .mw-parser-output section > div > [style*="float"] {
    float: none !important; clear: both !important; max-width: 100% !important;
    margin-left: 0 !important; margin-right: 0 !important;
  }
  .mw-parser-output .sidebar, .mw-parser-output .sidebar-left, .mw-parser-output .portalright, .mw-parser-output .quotebox,
  .mw-parser-output section > table[style*="float"], .mw-parser-output section > div > table[style*="float"] {
    width: 100% !important; box-sizing: border-box;
  }
}
.infobox th, .infobox td { padding: .25em .4em; vertical-align: top; background: transparent !important; color: inherit !important; }
.infobox-above, .infobox-title { font-size: 1.15em; font-weight: bold; text-align: center; }
.hatnote, .dablink { font-style: italic; color: var(--g-ink2); font-size: .92em; padding-left: 1.2em; margin-bottom: .6em; }
.navbox, .navbox-styles, .vertical-navbox, .sistersitebox, .metadata, .ambox, .noprint, .mw-empty-elt, .portalbox,
.side-box, .mw-editsection, .mw-cite-backlink, .reference-text .mw-cite-backlink { display: none !important; }
.mw-references-wrap, .reflist, ol.references { font-size: .82em; color: var(--g-ink2); }
sup.reference { font-size: .7em; line-height: 0; }
blockquote { border-left: 3px solid var(--g-line); margin: .8em 0; padding: 0 .9em; color: var(--g-ink2); }
.gallery { padding: 0; }
li.gallerybox { display: inline-block; vertical-align: top; max-width: 46%; margin: 4px; }
pre, code { white-space: pre-wrap; background: var(--g-rail); }
section > details > summary { cursor: pointer; }
"""

    /**
     * [html] with its link to [CSS_NAME] replaced by the stylesheet itself (Plan I8 G10, G11), as both phones serve an
     * online page: its colours and widths then never hang on a second request, and a kept or saved page (whose bytes
     * hold the link) takes today's stylesheet. Without the stylesheet a page shows plain white or black and runs wider
     * than the phone (measured: Moon at 1,009 px in a 412 px window). Any other page comes back as it was. One scan,
     * no regex: a page can be 2 MB.
     */
    fun inlineStylesheet(html: String, ownLook: Boolean = false): String {
        val at = html.indexOf("$APP_PACK/$CSS_NAME")
        if (at < 0) return html
        val start = html.lastIndexOf("<link", at, ignoreCase = true)
        val end = html.indexOf('>', at)
        if (start < 0 || end < 0 || html.lastIndexOf('>', at) > start) return html
        return html.substring(0, start) + "<style id=\"$STYLE_ID\">" + onlineCss(ownLook) + "</style>" + html.substring(end + 1)
    }

    /** The id of the inlined stylesheet's `<style>` element. */
    const val STYLE_ID = "granger-online-css"

    /**
     * Every HTML page the reader serves, as both phones serve it (Plan I8 G10, G11, G15): an online page with its
     * stylesheet inside ([inlineStylesheet]); a kept wiki page ([isWikiPage]) with [WIKI_CSS] in its head, so it takes
     * the reader's Field or Night, or with [ownLook] only [WIKI_FIT_CSS] (its width and pictures, never its colours).
     * Any other page comes back as it was.
     */
    fun prepare(html: String, ownLook: Boolean = false): String {
        val online = inlineStylesheet(html, ownLook)
        if (online !== html) return online
        if (!isWikiPage(html)) return html
        return addToHead(html, WIKI_STYLE_ID, if (ownLook) WIKI_FIT_CSS else WIKI_CSS)
    }

    /**
     * Whether [html] is a wiki article as Kiwix's MediaWiki scraper (mwoffliner) writes it today: MediaWiki's article
     * body (`mw-parser-output`) in its Vector 2022 page (`skin-vector-2022`). That is every Wikimedia pack (Wikipedia,
     * Wiktionary, Wikiquote, Wikivoyage, Wikibooks, Wikisource…) and the other wikis built the same way (Appropedia,
     * WikEM, game wikis). Their colours all come from the skin's design tokens, which [WIKI_CSS] sets, so they can take
     * the reader's theme safely. Not themed: a pack's main page drawn by Kiwix (a gallery of its own), older wiki
     * packs in mwoffliner's earlier page (not tested, so left as they were), and every site with a look of its own
     * (Stack Exchange, iFixit, LibreTexts, Gutenberg, DevDocs, WordPress sites): Android darkens those in Night, and the
     * iPhone gives a page with no ground of its own a paper one (Plan I8 F7). One scan, no regex: a page can be 2 MB.
     */
    fun isWikiPage(html: String): Boolean {
        val body = html.indexOf("<body", ignoreCase = true)
        if (body < 0) return false
        val tagEnd = html.indexOf('>', body)
        if (tagEnd < 0) return false
        val skin = html.indexOf(WIKI_SKIN, body)
        return skin in body until tagEnd && html.indexOf(WIKI_BODY, tagEnd) >= 0
    }

    private const val WIKI_SKIN = "skin-vector-2022"
    private const val WIKI_BODY = "mw-parser-output"

    /** The id of the `<style>` element a kept wiki page gets. */
    const val WIKI_STYLE_ID = "granger-wiki-css"

    /** [css] as a `<style id="[id]">` at the end of [html]'s head (after the page's own stylesheets, so it wins a tie). */
    private fun addToHead(html: String, id: String, css: String): String {
        if (html.contains("id=\"$id\"")) return html
        val head = html.indexOf("</head>", ignoreCase = true)
        if (head < 0) return html
        return html.substring(0, head) + "<style id=\"$id\">" + css + "</style>" + html.substring(head)
    }

    /**
     * A kept wiki page's fit on a phone, kept with either look (Plan I8 G11, G15): nothing wider than the page (a
     * picture set at its full size inline runs 947 px in a 412 px window on Renaissance; a sidebar 3 px past the edge
     * beside the rail on Pythagorean theorem), and in Night no picture is reversed, as a Night PDF's pictures never
     * are. Wikipedia's own night inverts the pictures it marks and its formulas; here they, and drawings made to be
     * seen on white, stand on Field's paper instead, keeping their colours.
     */
    val WIKI_FIT_CSS: String = """/* A kept wiki page on a phone (Plan I8 G15). */
.mw-parser-output img, .mw-parser-output video { max-width: 100%; height: auto; }
@media (max-width: 640px) {
  .mw-parser-output table.sidebar, .mw-parser-output table.infobox {
    display: block; max-width: 100%; box-sizing: border-box; overflow-x: auto;
  }
}
@media (prefers-color-scheme: dark) {
  .skin-invert-image img, .skin-invert, img.mwe-math-fallback-image-inline, img.mwe-math-fallback-image-display {
    filter: none !important; color-scheme: light !important; background-color: ${FIELD.paper} !important;
    color: ${FIELD.ink} !important; border-radius: 2px;
  }
  .mw-parser-output img.mw-file-element[data-file-type="drawing"], .mw-parser-output img[src*=".svg."] {
    background-color: ${FIELD.paper}; border-radius: 2px;
  }
}
"""

    /**
     * A kept wiki page in the reader's Field or Night (Plan I8 G15), in place of Wikipedia's own white or its own night
     * (#101418). The page's colours all come from the Vector skin's design tokens, so the tokens are given Granger's
     * paper, ink, lines and links (`!important`, so they hold over the skin's own night ones whatever their selector).
     * The page says `color-scheme: light dark`, so Android's algorithmic darkening leaves it alone. Pictures sit on a
     * paper plate where the skin puts a white one, and keep their colours ([WIKI_FIT_CSS]).
     */
    val WIKI_CSS: String = """/* A kept wiki page in Granger's reader colours (Plan I8 G15): Field by day, Night when the reader is dark. */
:root {
  color-scheme: light dark !important;
  ${FIELD.vars()}
}
@media (prefers-color-scheme: dark) {
  :root { ${NIGHT.vars()} }
}
:root {
  --background-color-base: var(--g-paper) !important; --background-color-neutral-subtle: var(--g-paper) !important;
  --background-color-neutral: var(--g-rail) !important; --background-color-interactive: var(--g-rail) !important;
  --background-color-interactive-subtle: var(--g-rail) !important; --background-color-notice-subtle: var(--g-rail) !important;
  --background-color-base-fixed: ${FIELD.paper} !important; --color-base-fixed: ${FIELD.ink} !important;
  --color-base: var(--g-ink) !important; --color-emphasized: var(--g-ink) !important; --color-neutral: var(--g-ink2) !important;
  --color-subtle: var(--g-ink2) !important; --color-base--subtle: var(--g-ink2) !important;
  --color-progressive: var(--g-link) !important; --color-progressive--hover: var(--g-link) !important;
  --color-progressive--active: var(--g-link) !important; --color-visited: var(--g-link) !important;
  --color-visited--hover: var(--g-link) !important; --color-visited--active: var(--g-link) !important;
  --border-color-base: var(--g-line) !important; --border-color-subtle: var(--g-line) !important;
  --border-color-muted: var(--g-line) !important;
}
html, body, .mw-page-container { background-color: var(--g-paper) !important; color: var(--g-ink) !important; }
a, a:visited { color: var(--g-link); }
.infobox { color: var(--g-ink); }
""" + WIKI_FIT_CSS

    /**
     * Run in every page after it loads. A tap that lands on plain content in the middle 60 % of the width shows or hides
     * the reader's chrome; taps on links, controls, headings and anything the page already handled, and near the edges,
     * don't. A tapped link's address and words go to `GrangerBridge.noteLink` first.
     */
    val TAP_SCRIPT: String = """
        (function () {
          if (window.__grangerTap) return;
          window.__grangerTap = true;
          document.addEventListener('click', function (e) {
            var target = e.target;
            var link = target && target.closest && target.closest('a[href]');
            if (link && window.GrangerBridge) {
              var img = link.querySelector('img[alt]');
              GrangerBridge.noteLink(link.href, link.innerText || link.textContent || link.getAttribute('title') || (img && img.alt) || '');
            }
            if (e.defaultPrevented) return;
            if (target && target.closest && target.closest('a, button, input, summary, [onclick], h1, h2, h3, h4, h5, h6, [role=button]')) return;
            var width = window.innerWidth;
            if (e.clientX < width * 0.2 || e.clientX > width * 0.8) return;
            if (window.GrangerBridge) GrangerBridge.toggleChrome();
          }, true);
        })();
    """.trimIndent()
}
