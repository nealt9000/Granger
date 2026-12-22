package app.granger.ebook

import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentFactory
import androidx.fragment.app.FragmentManager
import com.github.barteksc.pdfviewer.util.FitPolicy
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.readium.adapter.pdfium.document.PdfiumDocumentFactory
import org.readium.adapter.pdfium.navigator.PdfiumEngineProvider
import org.readium.adapter.pdfium.navigator.PdfiumNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.pdf.PdfNavigatorFragment
import org.readium.r2.navigator.epub.css.Color as CssColor
import org.readium.r2.navigator.epub.css.RsProperties
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.search.SearchIterator
import org.readium.r2.shared.publication.services.search.isSearchable
import org.readium.r2.shared.publication.services.search.search
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.TransformingContainer
import org.readium.r2.shared.util.resource.map
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser

/**
 * Book links: a burnt lantern that reads on the Day, Sepia and Night pages alike (at least 3.8:1 on each; the retired
 * flame managed 3.1). One colour, because the navigator's configuration is fixed when a book opens.
 */
const val BookLink: Int = 0xFFB8662A.toInt()

/**
 * The navigator's configuration. ReadiumCSS night mode paints links #63caff, which beats the theme's text colour;
 * links take [BookLink] instead, in every theme, visited or not. Readium's own inset padding is off: it reads
 * the window's cutout directly, and would add the notch again below the reader's top bar. The reader pads the page
 * itself (ReaderBookPageInsets), for the cutout and the rail over it.
 */
fun readerConfiguration(): EpubNavigatorFragment.Configuration {
    val accent = CssColor.Int(BookLink)
    return EpubNavigatorFragment.Configuration(
        readiumCssRsProperties = RsProperties(linkColor = accent, visitedColor = accent),
        selectionActionModeCallback = SelectionMenu(),
        shouldApplyInsetsPadding = false,
        decorationTemplates = readerDecorationTemplates(),
    )
}

/** Finds a phrase in an opened publication's text (the shared reader asks a [BookSearcher], made with [bind]). */
interface PublicationSearcher {
    /** Up to [max] places where [query] occurs, in book order; empty when the book can't be searched. */
    suspend fun search(publication: Publication, query: String, max: Int = 200): List<Locator>
}

/** [publication]'s search, as the shared reader asks it: each hit's locator as JSON, with its chapter and words. */
fun PublicationSearcher.bind(publication: Publication): BookSearcher = object : BookSearcher {
    override suspend fun search(query: String, max: Int): List<BookTextHit> =
        search(publication, query, max).map { it.toTextHit() }
}

/** A Readium search hit for the shared search panel. */
internal fun Locator.toTextHit(): BookTextHit =
    BookTextHit(toJSON().toString(), href.toString(), title, text.before, text.highlight, text.after)

/** Readium's search service, read page by page until it runs dry or [max] hits are in. */
@OptIn(ExperimentalReadiumApi::class)
class ReadiumBookSearcher : PublicationSearcher {
    override suspend fun search(publication: Publication, query: String, max: Int): List<Locator> {
        if (!publication.isSearchable) return emptyList()
        return withContext(Dispatchers.IO) {
            val iterator = publication.search(query) ?: return@withContext emptyList()
            drain(iterator, max)
        }
    }

    /** Reads [iterator] page by page until it runs dry or [max] hits are in, and always closes it. */
    internal suspend fun drain(iterator: SearchIterator, max: Int): List<Locator> {
        try {
            val found = mutableListOf<Locator>()
            while (found.size < max) {
                currentCoroutineContext().ensureActive()
                val page = iterator.next().getOrNull() ?: break
                found += page.locators
            }
            return found.take(max)
        } finally {
            iterator.close()
        }
    }
}

/** [container] with [BookCss] added to every HTML page [manifest] lists; other resources pass through. Wraps once. */
internal fun withBookCss(manifest: Manifest, container: Container<Resource>): Container<Resource> =
    container as? BookCssContainer ?: BookCssContainer(manifest, container)

internal class BookCssContainer(manifest: Manifest, container: Container<Resource>) : Container<Resource> by
    TransformingContainer(container, { url, resource ->
        if (manifest.linkWithHref(url)?.mediaType?.isHtml == true) {
            resource.map { bytes -> Try.success(BookCss.inject(bytes)) }
        } else {
            resource
        }
    })

/** Opens a book file for reading. */
interface BookOpener {
    /** The opened publication, which the caller closes; null when the file can't be read as a book. */
    suspend fun open(file: File): Publication?
}

/**
 * Readium's streamer over a local file. The HTTP client is only a constructor argument: nothing is fetched,
 * because every book is a file on the phone. PDFs open through PDFium (Plan P2).
 */
class ReadiumBookOpener(context: Context) : BookOpener {
    private val httpClient = DefaultHttpClient()
    private val assetRetriever = AssetRetriever(context.contentResolver, httpClient)
    private val publicationOpener = PublicationOpener(
        DefaultPublicationParser(context.applicationContext, httpClient, assetRetriever, pdfFactory = PdfiumDocumentFactory(context.applicationContext)),
    )

    override suspend fun open(file: File): Publication? {
        return try {
            val publication = open(file, fixed = false) ?: return null
            // A picture book whose pages are fixed in all but its metadata (FixedPages) opens again, laid out fixed.
            val reopen = publication.conformsTo(Publication.Profile.EPUB) && publication.metadata.layout != Layout.FIXED &&
                withContext(Dispatchers.IO) { FixedPages.scan(publication, stopAtUnsized = true).allSized }
            if (!reopen) return publication
            publication.close()
            open(file, fixed = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Opening ${file.name} failed", e)
            null
        }
    }

    private suspend fun open(file: File, fixed: Boolean): Publication? {
        val asset = assetRetriever.retrieve(file).getOrElse {
            Log.w(TAG, "Can't read ${file.name}: ${it.message}")
            return null
        }
        // Passed to open(), not the constructor: in Readium 3.4 open() calls its own parameter twice (both
        // `this.onCreatePublication()` and `onCreatePublication()` resolve to it) and the constructor's never,
        // so withBookCss wraps only once.
        return publicationOpener.open(
            asset,
            allowUserInteraction = false,
            onCreatePublication = {
                container = withBookCss(manifest, container)
                if (fixed) manifest = manifest.copy(metadata = manifest.metadata.copy(layout = Layout.FIXED))
            },
        ).getOrElse {
            Log.w(TAG, "Can't open ${file.name}: ${it.message}")
            asset.close()
            return null
        }
    }

    private companion object {
        const val TAG = "Granger"
    }
}

/**
 * What builds an open book's navigator: Readium's EPUB navigator, or its PDF navigator over PDFium. One per open
 * book; [OpenBooks] and [NavigatorHost] compare them by identity.
 */
@OptIn(ExperimentalReadiumApi::class)
sealed interface BookNavigator {
    /** The navigator fragment's class, as the fragment manager restores it. */
    val fragmentClass: String

    class Epub(val factory: EpubNavigatorFactory) : BookNavigator {
        override val fragmentClass: String = EpubNavigatorFragment::class.java.name
    }

    /**
     * A PDF. [night] and [fitWidth] are read each time PDFium lays the document out, which Readium has it do again,
     * at the same page, when the fit it is given changes; [showPdfTheme] changes the theme in between. Readium leaves the
     * viewer's fit at its default, every page scaled by the widest one, so one foldout map shrinks every other page
     * and pushes a page fitted to the width off to the right: each page is fitted on its own instead. Link taps go to
     * [links], not the viewer's own handler, so the reader can follow a link PDFium found but couldn't place.
     */
    class Pdf(publication: Publication, initialNight: Boolean, initialFitWidth: Boolean = false) : BookNavigator {
        @Volatile var night: Boolean = initialNight
        @Volatile var fitWidth: Boolean = initialFitWidth

        /** The PDF's link taps, for the reader to follow. */
        val links = PdfLinkTaps()
        val factory: PdfiumNavigatorFactory = PdfiumNavigatorFactory(
            publication,
            PdfiumEngineProvider(
                listener = object : PdfiumEngineProvider.Listener {
                    override fun onConfigurePdfView(configurator: com.github.barteksc.pdfviewer.PDFView.Configurator) {
                        configurator.nightMode(night)
                            .fitEachPage(true)
                            .pageFitPolicy(if (fitWidth) FitPolicy.WIDTH else FitPolicy.BOTH)
                            .linkHandler(links)
                    }
                },
            ),
        )
        override val fragmentClass: String = PdfNavigatorFragment::class.java.name
    }

    companion object {
        /** The class names of every navigator fragment the reader can show. */
        val fragmentClasses: Set<String> = setOf(EpubNavigatorFragment::class.java.name, PdfNavigatorFragment::class.java.name)
    }
}

/**
 * The book whose navigator may be on screen, process-wide, so [ReadiumFragmentFactory] can rebuild the navigator
 * fragment the system restores after rotation. The view model sets [current] once the book is open and clears it
 * when it is cleared; [NavigatorHost] keeps [navigatorFragments] up to date with the latest place and settings.
 */
object OpenBooks {
    /** The book id and its navigator factory. Null after process death, until the reader opens the book again. */
    @Volatile var current: Pair<String, BookNavigator>? = null

    /** What builds the navigator fragment for the factory it is paired with. */
    @Volatile internal var navigatorFragments: Pair<BookNavigator, FragmentFactory>? = null

    /** Forgets [factory]'s book, unless another book (or another reader of the same book) has replaced it. */
    fun release(factory: BookNavigator) {
        if (current?.second === factory) current = null
        if (navigatorFragments?.first === factory) navigatorFragments = null
    }
}

/**
 * Installed on the activity's fragment manager before `super.onCreate`, so a restored navigator fragment (EPUB or
 * PDF) is built from the open book. With nothing open (the process died and the book isn't reopened yet) it returns a
 * [NavigatorStandIn], which the activity drops right after `super.onCreate` ([dropNavigatorStandIns]); should one
 * survive, [NavigatorHost] replaces it once the book is open. Every other class is built as usual.
 */
class ReadiumFragmentFactory(
    /** The classes built from the open book; a parameter only so tests can stand a plain fragment in for them. */
    private val navigatorClasses: Set<String> = BookNavigator.fragmentClasses,
) : FragmentFactory() {
    override fun instantiate(classLoader: ClassLoader, className: String): Fragment {
        if (className !in navigatorClasses) return super.instantiate(classLoader, className)
        val open = OpenBooks.current ?: return NavigatorStandIn()
        // A restored fragment of the other format (a book swapped while the process was away) can't be rebuilt.
        if (open.second.fragmentClass != className && className in BookNavigator.fragmentClasses) return NavigatorStandIn()
        val fragments = OpenBooks.navigatorFragments?.takeIf { it.first === open.second } ?: return NavigatorStandIn()
        return fragments.second.instantiate(classLoader, className)
    }
}

/**
 * What a navigator restored after process death becomes. The navigator's saved state still holds its page
 * fragments, and the fragment manager restores them as this fragment's children and moves them on with it. A child
 * looks up its container in its parent's view, and a parent with no view throws ("does not have a view") from the
 * activity's `onStart`. So this fragment has a view, and drops the restored children as soon as they're created:
 * they belong to a navigator that no longer exists.
 */
class NavigatorStandIn : Fragment() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState) // Restores the children, at CREATED.
        val children = childFragmentManager.fragments
        if (children.isNotEmpty()) {
            childFragmentManager.beginTransaction().apply { children.forEach(::remove) }.commitNowAllowingStateLoss()
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        FrameLayout(inflater.context)
}

/**
 * Removes the stand-ins the fragment manager restored, before anything waits on their container: called right after
 * `super.onCreate`, while the fragments are only CREATED. A real navigator (rotation, book still open) is kept for
 * [NavigatorHost] to adopt. Returns how many were removed.
 */
fun dropNavigatorStandIns(fragmentManager: FragmentManager): Int {
    val strays = fragmentManager.fragments.filterIsInstance<NavigatorStandIn>()
    if (strays.isEmpty() || fragmentManager.isDestroyed) return 0
    fragmentManager.beginTransaction().apply { strays.forEach(::remove) }.commitNowAllowingStateLoss()
    return strays.size
}
