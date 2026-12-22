package app.granger.reader

import android.annotation.SuppressLint
import android.text.TextUtils
import app.granger.R
import android.content.res.AssetManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import app.granger.core.zim.LinkAction
import app.granger.core.zim.ZimResolver
import app.granger.core.zim.ZimResponse
import app.granger.core.zim.ZimUrls
import java.io.ByteArrayInputStream
import java.nio.charset.Charset

/**
 * Serves every request from the ZIM (the Kiwix approach) and blocks everything else, so the reader
 * never touches the network. The pseudo-pack [APP_PACK] is answered from the app's `assets/reader/` instead, and
 * HTML pages get the reader's styling (`ReaderPage.prepare`), [MainPageFixes] and [DevDocsFixes]. After each page loads it runs [ReaderPageScript]. Callbacks run on the main thread.
 */
// The check flags the superclass call even where the callback is there; it stays on so a new client has to handle it.
@SuppressLint("MissingOnRenderProcessGone")
class ZimWebViewClient(
    private val resolver: ZimResolver,
    private val assets: AssetManager,
    private val onExternalLink: (url: String) -> Unit,
    private val onLeavingPage: (WebView) -> Unit,
    private val onPageShown: (WebView, url: String) -> Unit,
    /** The WebView's history changed to [url]: a new page committed (before it finishes), or a jump within one. */
    private val onVisited: (url: String) -> Unit = {},
    /**
     * A tapped link to a PDF in the pack (Plan P2): the page stays, and the e-book reader opens the document.
     * [linkText] is the link's words, when the page reported them ([ReaderWebView.tappedLinkText]); else empty.
     */
    private val onOpenDocument: (packId: String, path: String, linkText: String) -> Unit = { _, _, _ -> },
    /**
     * The page's renderer died (killed for memory, or crashed). The WebView is dead and must be dropped for a new one;
     * returning false instead would take the whole app down with it (found on the Pixel 7, release 849).
     */
    private val onRendererGone: (WebView) -> Unit = {},
    /** The reader's "Wikipedia's own look" (Plan I8 G15), read as each page is served: wiki pages keep Wikipedia's colours. */
    private val ownLook: () -> Boolean = { false },
) : WebViewClient() {
    /** File names under `assets/reader/`; nothing else is ever served from the app. */
    private val appFiles: Set<String> by lazy { assets.list(ASSET_DIR).orEmpty().toSet() }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
        val url = request.url.toString()
        ZimUrls.parse(url)?.takeIf { it.packId == APP_PACK }?.let { return appAsset(view, it.path) }
        val range = request.requestHeaders?.entries?.firstOrNull { it.key.equals("Range", ignoreCase = true) }?.value
        return when (val response = resolver.response(url, range)) {
            is ZimResponse.Content -> {
                val bytes = if (response.mimeType == "text/html") patched(view, response.bytes, response.encoding) else response.bytes
                WebResourceResponse(response.mimeType, response.encoding, ByteArrayInputStream(bytes))
            }
            is ZimResponse.Stream -> try {
                WebResourceResponse(response.mimeType, response.encoding, response.status, response.reason, response.headers, response.open())
            } catch (e: java.io.IOException) {
                notFound(view)   // the pack went away (SD card out) between the lookup and the open
            }
            ZimResponse.NotFound -> notFound(view, url)
            ZimResponse.Blocked ->
                WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
    }

    private fun appAsset(view: WebView, name: String): WebResourceResponse {
        // Wikipedia online's stylesheet is shared with the iPhone and lives in the core (Plan I2 Task 2).
        if (name == app.granger.core.online.ReaderPage.CSS_NAME) {
            return WebResourceResponse("text/css", "UTF-8", ByteArrayInputStream(app.granger.core.online.ReaderPage.onlineCss(ownLook()).toByteArray()))
        }
        if (name !in appFiles) return notFound(view)
        val mimeType = when {
            name.endsWith(".js") -> "application/javascript"
            name.endsWith(".css") -> "text/css"   // online.css, Wikipedia online's look (Plan O1 Task 3)
            else -> "application/octet-stream"
        }
        return WebResourceResponse(mimeType, "UTF-8", assets.open("$ASSET_DIR/$name"))
    }

    private fun patched(view: WebView, bytes: ByteArray, encoding: String?): ByteArray {
        val charset = encoding?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        val html = String(bytes, charset)
        // An online page carries Granger's stylesheet itself, not by a second request (Plan I8 G10, G11); a kept wiki
        // page gets the reader's colours (Plan I8 G15).
        val styled = app.granger.core.online.ReaderPage.prepare(html, ownLook())
        val fixed = DevDocsFixes.patch(MainPageFixes.patch(styled), view.context.getString(R.string.reader_devdocs_contents))
        return if (fixed === html) bytes else fixed.toByteArray(charset)
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame) return false
        return when (val action = resolver.linkAction(request.url.toString())) {
            LinkAction.Load -> {
                onLeavingPage(view)
                false
            }
            is LinkAction.Redirect -> {
                onLeavingPage(view)
                view.loadUrl(action.url)
                true
            }
            is LinkAction.External -> {
                onExternalLink(action.url)
                true
            }
            is LinkAction.OpenDocument -> {
                val linkText = (view as? ReaderWebView)?.tappedLinkText(request.url.toString()).orEmpty()
                onOpenDocument(action.packId, action.path, linkText)
                true
            }
            LinkAction.Ignore -> true
        }
    }

    override fun onPageFinished(view: WebView, url: String) {
        view.evaluateJavascript(ReaderPageScript.SOURCE, null)
        view.evaluateJavascript(ReadAloudScript.SOURCE, null)
        onPageShown(view, url)
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        onRendererGone(view)
        return true
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        if (!isReload) onVisited(url)
    }

    private fun notFound(view: WebView, url: String? = null): WebResourceResponse {
        // An online article that couldn't be fetched (no signal, Local only): it needs the internet, and keeps its own
        // title, so its tab stays named for it (Plan O1 Pixel pass). O3 adds what keeping it would take.
        val online = url?.let(ZimUrls::parse)?.takeIf {
            app.granger.online.OnlineSources.isOnline(it.packId) && !app.granger.core.online.OnlineWikipediaArchive.isIndexPicture(it.path) &&
                !it.path.startsWith(app.granger.core.online.OnlineWikipediaArchive.IMG)
        }
        if (online != null) {
            val title = TextUtils.htmlEncode(app.granger.core.online.WikimediaClient.titleOfKey(online.path))
            val line = TextUtils.htmlEncode(view.context.getString(R.string.reader_needs_internet))
            val page = "<html><head><title>$title</title><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"></head>" +
                "<body style=\"font-family:sans-serif;margin:24px 16px\"><h1 style=\"font-family:serif;font-weight:normal\">$title</h1><p>$line</p></body></html>"
            return WebResourceResponse("text/html", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(page.toByteArray()))
        }
        val page = "<html><body><p>${TextUtils.htmlEncode(view.context.getString(R.string.reader_page_not_in_pack))}</p></body></html>"
        return WebResourceResponse("text/html", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(page.toByteArray()))
    }

    companion object {
        /** `https://zim.granger.invalid/_granger/<file>` serves `assets/reader/<file>` (and the core's online.css). */
        const val APP_PACK = app.granger.core.online.ReaderPage.APP_PACK
        private const val ASSET_DIR = "reader"
    }
}
