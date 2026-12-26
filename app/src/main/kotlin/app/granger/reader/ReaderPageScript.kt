package app.granger.reader

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface

/**
 * Script run in every page after it loads (by [ZimWebViewClient]). A tap that lands on plain content in the middle
 * 60 % of the width shows or hides the reader's chrome; taps on links, controls, headings (collapsible sections) and anything the page already handled, and near the edges, don't.
 * The listener runs in the capture phase so a page handler that stops propagation can't hide a tap from it. A tapped
 * link's address and words go to [GrangerBridge.noteLink] first, before the WebView follows it, so a PDF it opens can
 * be named by them.
 */
object ReaderPageScript {
    const val BRIDGE_NAME = "GrangerBridge"

    val SOURCE = app.granger.core.online.ReaderPage.TAP_SCRIPT
}

/**
 * The padding a page gets for the reader's bars over it (Plan U3c Decision 5): [topDp] and [bottomDp] (CSS px are dp
 * here) on the root, so the first and last lines clear the bars at rest, and as scroll padding, so the Contents' jumps
 * and #anchors land below the top bar. [leftDp] and [rightDp] keep the lines' starts clear of the rail on its side,
 * while the page's background still runs under it. The top is kept for the read-aloud script's first visible block.
 *
 * A page that scrolls inside its own full-screen box instead of the root (Kiwix main pages: mwoffliner's `#container`
 * is `position:absolute; left:0; top:0; height:100%; overflow:auto`) ignores the root's padding, so that box gets the
 * same four, border-box: a body child, or its first child, that is absolute or fixed, starts at the viewport's top
 * left, is at least 90 % of its height and scrolls. Run at document start the body isn't there yet, so the script runs
 * again when the DOM is loaded; it is idempotent, and [ReaderWebView.applyChromePadding] runs it once more after load.
 *
 * Wikipedia's skin pins `html` and `body` to the viewport's height (`height:100%`) and lets the article overflow them,
 * so the root's bottom padding sits after the first screen and the article's end gets none (Plan LL1 Task 10: the
 * footer's band never opened). On a page that scrolls the root, a root or body its content overflows is let grow.
 *
 * A page that fills the screen and doesn't scroll (the offline maps: `#map` is `height:100vh; overflow:hidden`, in the
 * flow of the page) starts below the top padding, so its last lines (a map's scale and its OpenStreetMap credit) ended
 * up under the screen's edge, out of reach (GRA-204). Such a body child is made as high as what the bars leave, and
 * the root border-box so the page doesn't scroll by the padding. The child is marked, to be fitted again when the bars
 * change. The map only gets its `overflow:hidden` from a class its own script adds after the page has loaded, so while
 * there is no such child, the body's children are watched for a new class or style.
 *
 * The top follows the bars (Plan I8 G12): the reader pads for them while they show and only for the camera's cutout
 * while they're away, so full-screen reading has the space. When the top changes on a page scrolled down, the page
 * scrolls by the same amount, so the words in view don't jump.
 */
fun chromePaddingScript(topDp: Int, bottomDp: Int, leftDp: Int = 0, rightDp: Int = 0): String = """
    (function () {
      function pad(s) {
        s.setProperty('padding-top', '${topDp}px', 'important');
        s.setProperty('padding-bottom', '${bottomDp}px', 'important');
        s.setProperty('padding-left', '${leftDp}px', 'important');
        s.setProperty('padding-right', '${rightDp}px', 'important');
      }
      function scroller(el) {
        if (!el) return false;
        var cs = getComputedStyle(el);
        if (cs.position !== 'absolute' && cs.position !== 'fixed') return false;
        if (!/(auto|scroll)/.test(cs.overflowY + ' ' + cs.overflow)) return false;
        var r = el.getBoundingClientRect();
        return r.top <= 2 && r.left <= 2 && r.height >= window.innerHeight * 0.9;
      }
      // Fits a screen-high box that doesn't scroll between the bars; watches for one until there is one.
      function fit() {
        var kids = document.body.children, found = false;
        for (var j = 0; j < kids.length; j++) {
          var cs = getComputedStyle(kids[j]);
          var fills = kids[j].hasAttribute('data-granger-fit') ||
            (cs.position !== 'absolute' && cs.position !== 'fixed' && cs.overflowY === 'hidden' &&
              Math.abs(parseFloat(cs.height) - window.innerHeight) <= 2);
          if (!fills) continue;
          found = true;
          kids[j].setAttribute('data-granger-fit', '');
          kids[j].style.setProperty('height', 'calc(100vh - ${topDp + bottomDp}px)', 'important');
          document.documentElement.style.setProperty('box-sizing', 'border-box', 'important');
        }
        if (window.__grangerFit) window.__grangerFit.disconnect();
        window.__grangerFit = null;
        if (found) return;
        window.__grangerFit = new MutationObserver(fit);
        for (var k = 0; k < kids.length; k++) {
          window.__grangerFit.observe(kids[k], { attributes: true, attributeFilter: ['class', 'style'] });
        }
      }
      function apply() {
        var was = window.__grangerTop;
        var s = document.documentElement.style;
        pad(s);
        s.setProperty('scroll-padding-top', '${topDp}px');
        s.setProperty('scroll-padding-bottom', '${bottomDp}px');
        window.__grangerTop = $topDp;
        if (!document.body) return;
        var kids = document.body.children, boxed = false;
        for (var i = 0; i < kids.length; i++) {
          var el = scroller(kids[i]) ? kids[i] : scroller(kids[i].firstElementChild) ? kids[i].firstElementChild : null;
          if (!el) continue;
          boxed = true;
          pad(el.style);
          el.style.setProperty('box-sizing', 'border-box', 'important');
          el.style.setProperty('scroll-padding-top', '${topDp}px');
          el.style.setProperty('scroll-padding-bottom', '${bottomDp}px');
        }
        if (boxed) return;
        fit();
        [document.documentElement, document.body].forEach(function (e) {
          var cs = getComputedStyle(e);
          var box = parseFloat(cs.height) + parseFloat(cs.paddingTop) + parseFloat(cs.paddingBottom);
          if (e.scrollHeight > box + 2) {
            e.style.setProperty('height', 'auto', 'important');
            e.style.setProperty('min-height', '100%', 'important');
          }
        });
        // The top changed with the bars (Plan I8 G12): the words in view stay where they are; at the page's top they
        // move into the space (or out of the bars' way).
        // The page's scroll listener (ReadAloudPage) takes the shift off what it reports, so it doesn't move the chrome.
        if (typeof was === 'number' && was !== $topDp && window.scrollY > 0) {
          var y0 = window.scrollY;
          window.scrollBy(0, $topDp - was);
          window.__grangerShift = (window.__grangerShift || 0) + (window.scrollY - y0);
        }
      }
      apply();
      if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', apply, { once: true });
    })();
""".trimIndent()

/**
 * Puts the page [fraction] of the way down: the window, or on a page that scrolls in its own full-screen box (Kiwix main
 * pages' `#container`; the same test as [chromePaddingScript]'s, the padding being in place by now) that box.
 */
fun scrollToFractionScript(fraction: Float): String = """
    (function () {
      var whole = document.documentElement.scrollHeight - window.innerHeight;
      if (whole > 1) { window.scrollTo(0, whole * $fraction); return; }
      if (!document.body) return;
      function box(el) {
        if (!el) return false;
        var cs = getComputedStyle(el);
        if (cs.position !== 'absolute' && cs.position !== 'fixed') return false;
        return /(auto|scroll)/.test(cs.overflowY + ' ' + cs.overflow) && el.scrollHeight > el.clientHeight;
      }
      var kids = document.body.children;
      for (var i = 0; i < kids.length; i++) {
        var el = box(kids[i]) ? kids[i] : box(kids[i].firstElementChild) ? kids[i].firstElementChild : null;
        if (el) { el.scrollTop = (el.scrollHeight - el.clientHeight) * $fraction; return; }
      }
    })();
""".trimIndent()

/**
 * The page's only way into the app, added to the WebView as [ReaderPageScript.BRIDGE_NAME]. JavaScript calls arrive
 * on a WebView background thread, so [onToggleChrome] and [onUserScroll] are posted to the main thread.
 */
class GrangerBridge(
    private val onToggleChrome: () -> Unit,
    private val onUserScroll: (dyDp: Float, byHand: Boolean) -> Unit = { _, _ -> },
) {
    private val main = Handler(Looper.getMainLooper())

    /** The last link tapped on the page: its address and its words. */
    @Volatile private var tappedLink: Pair<String, String>? = null

    /**
     * A link was tapped: [href], its absolute address, and [text], its words. Kept here at once, not posted: the page
     * waits for this call to return before following the link, so it is in place when [linkTextFor] asks.
     */
    @JavascriptInterface
    fun noteLink(href: String?, text: String?) {
        tappedLink = href.orEmpty() to text.orEmpty().replace(SPACES, " ").trim()
    }

    /** The words of the last link tapped, when it went to [url] (its #fragment aside); empty for any other. */
    fun linkTextFor(url: String): String {
        val (href, text) = tappedLink ?: return ""
        return if (sameAddress(href, url)) text else ""
    }

    /**
     * How far down its own box a page that scrolls in one has gone (Kiwix main pages' `#container`), 0 to 1; null until
     * it reports on this page. The window doesn't move on such a page, so the view can't tell.
     */
    @Volatile var boxFraction: Float? = null

    @JavascriptInterface
    fun onBoxScroll(fraction: Double) {
        boxFraction = fraction.toFloat().coerceIn(0f, 1f)
    }

    @JavascriptInterface
    fun toggleChrome() {
        main.post(onToggleChrome)
    }

    /**
     * The page scrolled, not by the read-aloud script: [dy] dp, down when positive. [byHand] when a finger moved it
     * (a drag, or the fling after one); false for the page's own moves (restoring the place, a Contents jump), which
     * stop the voice following but leave the chrome alone.
     */
    @JavascriptInterface
    fun onUserScroll(dy: Double, byHand: Boolean) {
        main.post { onUserScroll(dy.toFloat(), byHand) }
    }

    private companion object {
        val SPACES = Regex("\\s+")

        /** [a] and [b] are one address: the same once %-escapes are decoded and any #fragment is dropped. */
        fun sameAddress(a: String, b: String): Boolean {
            fun bare(url: String) = Uri.decode(url.substringBefore('#'))
            return a.isNotEmpty() && bare(a) == bare(b)
        }
    }
}
