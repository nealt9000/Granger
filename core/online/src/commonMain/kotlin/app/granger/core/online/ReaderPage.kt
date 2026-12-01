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

    /** Wikipedia online's look in Granger's reader colours (Plan O1 Task 3); Field by day, Night when the page is dark. */
    val ONLINE_CSS: String = """/* Wikipedia read online (Plan O1 Task 3): Wikipedia's article look in Granger's reader colours. The page declares
   `color-scheme: light dark`, so the WebView's algorithmic darkening leaves it alone and these rules colour it:
   Field by day, Night when the reader's theme is dark (prefers-color-scheme follows it). */
:root {
  color-scheme: light dark;
  --g-paper: #F3EEE4; --g-ink: #1F1813; --g-ink2: #4A453F; --g-line: #D3C9B6; --g-link: #2E4A45; --g-rail: #E8E1D3;
  --color-base: var(--g-ink); --background-color-base: var(--g-paper);
}
@media (prefers-color-scheme: dark) {
  :root {
    --g-paper: #12211E; --g-ink: #EFE4D0; --g-ink2: #C9C2B6; --g-line: #2E4540; --g-link: #F0A35E; --g-rail: #1A2E2A;
  }
  img:not([src${"$"}=".svg"]):not(.mw-file-element[data-file-type="drawing"]) { filter: brightness(.9); }
  .mw-file-element[data-file-type="drawing"], img[src*=".svg"], .mwe-math-fallback-image-inline, .mwe-math-fallback-image-display {
    background: #F3EEE4; border-radius: 2px;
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
    fun inlineStylesheet(html: String): String {
        val at = html.indexOf("$APP_PACK/$CSS_NAME")
        if (at < 0) return html
        val start = html.lastIndexOf("<link", at, ignoreCase = true)
        val end = html.indexOf('>', at)
        if (start < 0 || end < 0 || html.lastIndexOf('>', at) > start) return html
        return html.substring(0, start) + "<style id=\"$STYLE_ID\">" + ONLINE_CSS + "</style>" + html.substring(end + 1)
    }

    /** The id of the inlined stylesheet's `<style>` element. */
    const val STYLE_ID = "granger-online-css"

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
