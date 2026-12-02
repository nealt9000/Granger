package app.granger.reader

import android.content.Context
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import app.granger.core.zim.ZimResolver
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ZimWebViewClientTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /**
     * Found on the Pixel 7 (release 849): a renderer the system kills or crashes took Granger down with it, because
     * an unhandled renderer death crashes the app. The client takes it and hands the dead WebView on to be replaced.
     */
    @Test fun aDeadRendererIsHandledNotFatal() {
        val gone = mutableListOf<WebView>()
        val client = ZimWebViewClient(
            resolver = ZimResolver(archiveFor = { null }),
            assets = context.assets,
            onExternalLink = {},
            onLeavingPage = {},
            onPageShown = { _, _ -> },
            onRendererGone = { gone += it },
        )
        val view = WebView(context)
        val killed = object : RenderProcessGoneDetail() {
            override fun didCrash() = false
            override fun rendererPriorityAtExit() = 0
        }

        assertThat(client.onRenderProcessGone(view, killed)).isTrue()
        assertThat(gone).containsExactly(view)
    }
    /**
     * Plan I8 G10, G11: an online article reaches the WebView with Granger's stylesheet inside it, not behind a second
     * request, so it has the reader's paper and ink and the phone's width whatever becomes of that request.
     */
    @Test fun anOnlinePageIsServedWithItsStylesheetInside() {
        val page = app.granger.core.online.OnlineWikipediaArchive.transform("<html><head></head><body><p>The Moon</p></body></html>", "Moon")
        val archive = app.granger.FakeZimArchive(uuid = "wikipedia_en_online", paths = setOf("Moon"), contents = mapOf("Moon" to page))
        val client = ZimWebViewClient(
            resolver = ZimResolver(archiveFor = { if (it == "wikipedia_en_online") archive else null }),
            assets = context.assets,
            onExternalLink = {},
            onLeavingPage = {},
            onPageShown = { _, _ -> },
        )
        val view = WebView(context)
        fun get(url: String): String {
            val request = object : android.webkit.WebResourceRequest {
                override fun getUrl() = android.net.Uri.parse(url)
                override fun isForMainFrame() = true
                override fun isRedirect() = false
                override fun hasGesture() = false
                override fun getMethod() = "GET"
                override fun getRequestHeaders() = emptyMap<String, String>()
            }
            return client.shouldInterceptRequest(view, request).data.readBytes().decodeToString()
        }

        val served = get(app.granger.core.zim.ZimUrls.forEntry("wikipedia_en_online", "Moon"))
        assertThat(served).contains("<style id=\"${app.granger.core.online.ReaderPage.STYLE_ID}\">")
        assertThat(served).contains("--g-paper: #F3EEE4")
        assertThat(served).doesNotContain("_granger/online.css")
        assertThat(served).contains("The Moon")
        // The stylesheet's own address still answers, for a page that names it some other way.
        assertThat(get(app.granger.core.zim.ZimUrls.forEntry("_granger", "online.css"))).isEqualTo(app.granger.core.online.ReaderPage.ONLINE_CSS)
    }

    /**
     * Plan I8 G15: a kept Wikipedia pack page reaches the WebView with the reader's colours in its head (Best 50,000's
     * pages had only Wikipedia's own white); with "Wikipedia's own look" on, only its fit. A pack page with a look of
     * its own (a Stack Exchange question) is served as it was. The setting is read as each page is served.
     */
    @Test fun aKeptWikiPageIsServedInTheReadersColoursUnlessItsOwnLookIsOn() {
        val wiki = "<html class=\"skin-theme-clientpref-os\"><head><link href=\"./_mw_/skins.vector.styles.css\" rel=\"stylesheet\"></head>" +
            "<body class=\"skin-vector skin-vector-2022\"><div class=\"mw-parser-output\"><p>The Moon</p></div></body></html>"
        val question = "<html><head><link rel=\"stylesheet\" href=\"../static/css/stacks.css\"></head><body class=\"question-page\"><p>Q</p></body></html>"
        val archive = app.granger.FakeZimArchive(uuid = "wikipedia_en_top_maxi", paths = setOf("Moon", "Q"), contents = mapOf("Moon" to wiki, "Q" to question))
        var ownLook = false
        val client = ZimWebViewClient(
            resolver = ZimResolver(archiveFor = { if (it == "wikipedia_en_top_maxi") archive else null }),
            assets = context.assets,
            onExternalLink = {},
            onLeavingPage = {},
            onPageShown = { _, _ -> },
            ownLook = { ownLook },
        )
        val view = WebView(context)
        fun get(path: String): String {
            val request = object : android.webkit.WebResourceRequest {
                override fun getUrl() = android.net.Uri.parse(app.granger.core.zim.ZimUrls.forEntry("wikipedia_en_top_maxi", path))
                override fun isForMainFrame() = true
                override fun isRedirect() = false
                override fun hasGesture() = false
                override fun getMethod() = "GET"
                override fun getRequestHeaders() = emptyMap<String, String>()
            }
            return client.shouldInterceptRequest(view, request).data.readBytes().decodeToString()
        }
        val page = app.granger.core.online.ReaderPage
        val themed = get("Moon")
        assertThat(themed).contains("<style id=\"${page.WIKI_STYLE_ID}\">${page.WIKI_CSS}</style></head>")
        assertThat(themed).contains("--background-color-base: var(--g-paper) !important")
        assertThat(themed).contains("The Moon")
        assertThat(get("Q")).isEqualTo(question)

        ownLook = true
        val own = get("Moon")
        assertThat(own).contains("<style id=\"${page.WIKI_STYLE_ID}\">${page.WIKI_FIT_CSS}</style></head>")
        assertThat(own).doesNotContain("--g-paper")
        assertThat(get("Q")).isEqualTo(question)
    }
}
