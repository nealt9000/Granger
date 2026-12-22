package app.granger.ebook

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentFactory
import androidx.test.core.app.ApplicationProvider
import app.granger.testPublication
import com.google.common.truth.Truth.assertThat
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.readium.r2.navigator.VisualNavigator
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private val noNavigator = Proxy.newProxyInstance(VisualNavigator::class.java.classLoader, arrayOf(VisualNavigator::class.java)) { _, method, _ ->
    error("${method.name} isn't used here")
} as VisualNavigator

/** Plays Readium's navigator: page fragments inside it, added after it is shown, as its pager does. */
class PagedNavigator : Fragment(), VisualNavigator by noNavigator {
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        FrameLayout(inflater.context).apply { id = PagerParent.PAGER_ID }

    fun addPage(): WebView {
        val page = WebPage()
        childFragmentManager.beginTransaction().add(PagerParent.PAGER_ID, page).commitNow()
        return page.web
    }
}

/** Plays Readium's page: a WebView within its view, its client set as the view is made. */
class WebPage : Fragment() {
    lateinit var web: WebView
    val finished = mutableListOf<String?>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        web = WebView(inflater.context).apply {
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) { finished += url }
            }
        }
        return FrameLayout(inflater.context).apply { addView(web) }
    }
}

/** A dead page renderer replaces the book's navigator; unhandled, as Readium leaves it, it closes the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RendererDeathsTest {
    private val compose = createAndroidComposeRule<FragmentActivity>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            shadowOf(context.packageManager).addActivityIfNotPresent(ComponentName(context, FragmentActivity::class.java))
        }
    }).around(compose)

    private val killed = object : RenderProcessGoneDetail() {
        override fun didCrash() = false
        override fun rendererPriorityAtExit() = 0
    }
    private val shown = mutableListOf<PagedNavigator>()

    private fun showBook() {
        val factory = BookNavigator.Epub(EpubNavigatorFactory(testPublication()))
        val fragments = object : FragmentFactory() {
            override fun instantiate(classLoader: ClassLoader, className: String): Fragment = PagedNavigator()
        }
        compose.setContent { NavigatorHost("b", factory, fragments, onReady = { shown += it as PagedNavigator }) }
        compose.waitForIdle()
    }

    private fun die(web: WebView) = web.webViewClient.onRenderProcessGone(web, killed)

    @After fun forget() {
        OpenBooks.current = null
        OpenBooks.navigatorFragments = null
    }

    @Test fun aDeadRendererReplacesTheNavigatorOnceForAllItsPages() {
        showBook()
        val first = shown.single()
        val pages = compose.runOnIdle { List(3) { first.addPage() } }
        // They share the renderer: every page hears of the death, and one page unhandled would still close the app.
        compose.runOnUiThread { pages.forEach { assertThat(die(it)).isTrue() } }
        compose.waitForIdle()
        assertThat(shown).hasSize(2)
        assertThat(first.isAdded).isFalse()
        assertThat(shown.last().isAdded).isTrue()
    }

    @Test fun theNewNavigatorsPagesAreGuardedToo() {
        showBook()
        repeat(2) {
            val page = compose.runOnIdle { shown.last().addPage() }
            compose.runOnUiThread { assertThat(die(page)).isTrue() }
            compose.waitForIdle()
        }
        assertThat(shown).hasSize(3)
    }

    @Test fun readiumsOwnClientStillHearsThePage() {
        showBook()
        compose.runOnIdle {
            val web = shown.single().addPage()
            web.webViewClient.onPageFinished(web, "https://readium/c1.xhtml")
            val page = shown.single().childFragmentManager.fragments.single() as WebPage
            assertThat(page.finished).containsExactly("https://readium/c1.xhtml")
        }
    }

    @Test fun pagesAlreadyThereAreGuardedOnceAndTellTheNewestWatcher() {
        val web = WebView(ApplicationProvider.getApplicationContext())
        val own = WebViewClient()
        web.webViewClient = own
        val told = mutableListOf<String>()
        compose.runOnUiThread {
            RendererDeaths(compose.activity.supportFragmentManager) { told += "old" }.guard(web)
            RendererDeaths(compose.activity.supportFragmentManager) { told += "new" }.guard(web)
        }
        assertThat((web.webViewClient as GuardedWebViewClient).inner).isSameInstanceAs(own)
        assertThat(die(web)).isTrue()
        assertThat(told).containsExactly("new")
    }

    private fun at(progression: Double, href: String = "c1.xhtml") =
        Locator(Url(href)!!, MediaType.XHTML, locations = Locator.Locations(progression = progression))

    @Test fun aBookShownAgainIsHeldAtItsPlaceForAMoment() {
        val held = HeldPlace(at(0.8574), since = 1_000)
        assertThat(held.lost(at(0.8574), 1_050)).isFalse()
        assertThat(held.lost(at(0.8571), 1_100)).isFalse()
        assertThat(held.lost(at(0.1427), 1_250)).isTrue()
        assertThat(held.lost(at(0.0, "c2.xhtml"), 1_300)).isFalse() // Another chapter is the reader's own doing.
        assertThat(held.lost(at(0.1427), 3_001)).isFalse()
    }

    @Test fun aPlaceThatNeverHoldsIsLetGo() {
        val held = HeldPlace(at(0.8574), since = 0)
        assertThat(List(5) { held.lost(at(0.1427), 100) }).containsExactly(true, true, true, false, false).inOrder()
    }

    /** A callback a later Android adds, or one missed here, would silently never reach Readium. */
    @Test fun everyClientMethodIsPassedOn() {
        fun signatures(type: Class<*>) = type.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic && !it.name.startsWith("$") }
            .map { it.name + it.parameterTypes.map { p -> p.simpleName } }
        // Hidden from apps (@hide, not in the SDK's android.jar), so neither Readium nor the wrapper can override it.
        val hidden = "onUnhandledInputEvent[WebView, InputEvent]"
        assertThat(signatures(GuardedWebViewClient::class.java))
            .containsAtLeastElementsIn(signatures(WebViewClient::class.java) - hidden)
    }
}
