package app.granger.ebook

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.ClientCertRequest
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import kotlin.math.abs
import org.readium.r2.shared.publication.Locator

/**
 * Watches the WebViews in Readium's page fragments for a dead renderer (killed for memory, or crashed). Readium
 * (3.4.0) doesn't handle one, and an unhandled renderer death takes the whole app down. Readium has no hook for it
 * either, so each page's WebViewClient is wrapped once Readium has set it, which it does as the page's view is made.
 *
 * All the pages share one renderer and die together; [onGone] is told once. The navigator must then be replaced.
 */
class RendererDeaths(private val fragmentManager: FragmentManager, private val onGone: () -> Unit) {
    private var told = false

    private val callbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?) = guard(v)
    }

    /** Guards the pages made from now on, in every fragment under [fragmentManager]. */
    fun watch() = fragmentManager.registerFragmentLifecycleCallbacks(callbacks, true)

    fun stop() = fragmentManager.unregisterFragmentLifecycleCallbacks(callbacks)

    /** Guards the WebViews already in [view] (a navigator restored after rotation may have its pages). */
    fun guard(view: View) {
        when (view) {
            is WebView -> {
                val client = view.webViewClient
                // A rotation's new host guards again: its own callback replaces the one that has gone.
                view.webViewClient = GuardedWebViewClient((client as? GuardedWebViewClient)?.inner ?: client, ::gone)
            }
            is ViewGroup -> for (i in 0 until view.childCount) guard(view.getChildAt(i))
        }
    }

    private fun gone() {
        if (told) return
        told = true
        onGone()
    }
}

/**
 * Holds the reader's [place] while a book is shown again after its renderer died. Readium can scroll before the new
 * renderer has laid the chapter out, and lands on an early page (3 of 36 kills on an emulator; never on opening a book).
 * For [HOLD_MS], a jump within the chapter is that, not the reader's: [lost] says to go back to [place].
 */
internal class HeldPlace(val place: Locator, private val since: Long) {
    private var returns = 0

    fun lost(now: Locator, at: Long): Boolean {
        if (at - since > HOLD_MS || returns >= MAX_RETURNS) return false
        val wanted = place.locations.progression ?: return false
        val shown = now.locations.progression ?: return false
        if (now.href != place.href || abs(shown - wanted) < SAME_PAGE) return false
        returns++
        return true
    }

    private companion object {
        const val HOLD_MS = 2_000L
        const val MAX_RETURNS = 3
        const val SAME_PAGE = 0.002 // The same page is reported a hair apart: 0.8574, then 0.8571.
    }
}

/** [inner], with a dead renderer handled. Everything else is [inner]'s, so every WebViewClient method is passed on. */
// The check flags the superclass call even where the callback is there; it stays on so a new client has to handle it.
@SuppressLint("MissingOnRenderProcessGone")
@Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
internal class GuardedWebViewClient(val inner: WebViewClient, private val onGone: () -> Unit) : WebViewClient() {
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        onGone()
        return true
    }

    override fun shouldOverrideUrlLoading(view: WebView, url: String?) = inner.shouldOverrideUrlLoading(view, url)
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = inner.shouldOverrideUrlLoading(view, request)
    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = inner.onPageStarted(view, url, favicon)
    override fun onPageFinished(view: WebView, url: String?) = inner.onPageFinished(view, url)
    override fun onLoadResource(view: WebView, url: String?) = inner.onLoadResource(view, url)
    override fun onPageCommitVisible(view: WebView, url: String?) = inner.onPageCommitVisible(view, url)
    override fun shouldInterceptRequest(view: WebView, url: String?): WebResourceResponse? = inner.shouldInterceptRequest(view, url)
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = inner.shouldInterceptRequest(view, request)
    override fun onTooManyRedirects(view: WebView, cancelMsg: Message?, continueMsg: Message?) = inner.onTooManyRedirects(view, cancelMsg, continueMsg)
    override fun onReceivedError(view: WebView, errorCode: Int, description: String?, failingUrl: String?) = inner.onReceivedError(view, errorCode, description, failingUrl)
    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) = inner.onReceivedError(view, request, error)
    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) = inner.onReceivedHttpError(view, request, errorResponse)
    override fun onFormResubmission(view: WebView, dontResend: Message?, resend: Message?) = inner.onFormResubmission(view, dontResend, resend)
    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = inner.doUpdateVisitedHistory(view, url, isReload)
    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler?, error: SslError?) = inner.onReceivedSslError(view, handler, error)
    override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest?) = inner.onReceivedClientCertRequest(view, request)
    override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler?, host: String?, realm: String?) = inner.onReceivedHttpAuthRequest(view, handler, host, realm)
    override fun shouldOverrideKeyEvent(view: WebView, event: KeyEvent?) = inner.shouldOverrideKeyEvent(view, event)
    override fun onUnhandledKeyEvent(view: WebView, event: KeyEvent?) = inner.onUnhandledKeyEvent(view, event)
    override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) = inner.onScaleChanged(view, oldScale, newScale)
    override fun onReceivedLoginRequest(view: WebView, realm: String?, account: String?, args: String?) = inner.onReceivedLoginRequest(view, realm, account, args)
    override fun onSafeBrowsingHit(view: WebView, request: WebResourceRequest, threatType: Int, callback: SafeBrowsingResponse) = inner.onSafeBrowsingHit(view, request, threatType, callback)
}
