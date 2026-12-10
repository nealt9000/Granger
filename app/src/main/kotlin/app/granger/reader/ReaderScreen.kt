package app.granger.reader

import app.granger.core.library.TextbookPaths

import app.granger.invoke
import app.granger.resolve
import androidx.compose.ui.res.stringResource
import app.granger.UiText
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.areSystemBarsVisible
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.granger.Features
import app.granger.theme.FieldColors
import app.granger.theme.GrangerTheme
import app.granger.theme.NightColors
import app.granger.R
import app.granger.topic.TopicPage
import app.granger.core.zim.ZimHit
import app.granger.ebook.WikiTextSheet
import app.granger.player.VoiceButton
import app.granger.core.zim.ZimResolver
import app.granger.core.zim.ZimUrls
import app.granger.shell.ChromeSlideMs
import app.granger.shell.LocalShellOverlay
import app.granger.shell.SafeDrawingIgnoringBars
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Find-in-page results: [active] is 0-based. */
private data class FindMatches(val active: Int, val count: Int, val done: Boolean)

/**
 * The web-style reader. It opens (and comes back) with its chrome up: the bars here and the shell's rail and
 * mini-player (through [onChromeVisibleChange]), over the page, which is padded for them. The chrome and the system
 * bars slide away on a scroll down by hand and come back on a scroll up, a middle tap (which also hides them), a
 * system-bar swipe or the shell's edge swipe; the page is never laid out again for them. Selecting text offers
 * Search ([onSearchText]) and Research ([onResearch], with the article it was selected in); a rising [showChromeRequest] (the shell's edge swipe) shows the chrome.
 * The bars are the readers' shared ones ([wikiBarActions]): the page's title, Main page, Listen and ⋯ above; Contents,
 * the pack's search, Aa and the bookmark below.
 * Back, the ← arrow or the system's, steps back through the pages read in this tab; at its first page it calls [onBack].
 */
@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    resolver: ZimResolver,
    onChromeVisibleChange: (Boolean) -> Unit,
    showChromeRequest: Int = 0,
    onSearchText: (String) -> Unit,
    onResearch: (text: String, packId: String, path: String, title: String) -> Unit = { _, _, _, _ -> },
    /** A tapped PDF in the pack (Plan P2): opened in the e-book reader over this page; [linkText] may name it. */
    onOpenDocument: (packId: String, path: String, linkText: String) -> Unit = { _, _, _ -> },
    /** Whether an article is on the timeline (Plan H5b), so ⋯ offers Show in time only for dated articles. */
    isDated: suspend (packId: String, path: String) -> Boolean = { _, _ -> false },
    /** Opens the full-screen Timeline on this article. */
    onShowInTime: (packId: String, path: String) -> Unit = { _, _ -> },
    /** Opens a book from the article's footer (Plan LL1 Task 9), at its saved place. */
    onOpenBook: (bookId: String) -> Unit = {},
    /** Opens a book at a passage that mentions the article's subject. */
    onOpenPassage: (bookId: String, mention: app.granger.core.library.BookMention) -> Unit = { _, _ -> },
    /** Opens an article in a new tab, at its own topic page (Plan LL2: a closest topic, a contemporary, the other language). */
    onOpenArticle: (packId: String, path: String, title: String) -> Unit = { _, _, _ -> },
    /** Opens a book at a chapter near the topic in meaning. */
    onOpenBookAt: (bookId: String, chapter: String) -> Unit = { _, _ -> },
    /** Starts Home's Wander at this article (Plan LL2: Wander from here). */
    onWander: ((packId: String, path: String) -> Unit)? = null,
    /** A broad topic's trail: Explore's landing (null, null), a subject (its id), or a room (the subject's id and the room's). */
    onOpenPlace: ((subject: String?, room: String?) -> Unit)? = null,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val night = GrangerTheme.extras.night
    var webView by remember { mutableStateOf<ReaderWebView?>(null) }
    // Bumped when the page's renderer dies, to build a new WebView on the page it was showing.
    var rendererDeaths by remember { mutableIntStateOf(0) }
    // Set when Back loads the tab's previous page from its stored stack: once shown, the WebView's history is cleared
    // so it holds only that page, and the next Back goes on down the stored stack instead of forward again.
    var clearHistoryOnShow by remember { mutableStateOf(false) }
    var matches by remember { mutableStateOf<FindMatches?>(null) }
    var topicBooksOpen by remember { mutableStateOf(false) }
    val searchText by rememberUpdatedState(onSearchText)
    val research by rememberUpdatedState(onResearch)

    fun saveScroll() {
        webView?.let { viewModel.savePosition(it.url, it.scrollFraction()) }
    }

    /** Loads [url] in the same WebView, so Back returns to the page being left. */
    fun navigate(url: String) {
        val view = webView ?: return
        saveScroll()
        view.loadUrl(url)
    }

    /** ← and system Back: back through the tab's pages (see [ReaderViewModel.back]), then out of the reader. */
    fun goBack() {
        val view = webView
        val history = view?.copyBackForwardList()
        val previous = if (view?.canGoBack() == true) history?.getItemAtIndex(history.currentIndex - 1)?.url.orEmpty() else null
        val current = history?.currentItem?.url
        scope.launch {
            when (val step = viewModel.back(current, previous)) {
                ReaderViewModel.BackStep.InWebView -> {
                    saveScroll()
                    view?.goBack()
                }
                is ReaderViewModel.BackStep.Load -> {
                    clearHistoryOnShow = true
                    navigate(step.url)
                }
                ReaderViewModel.BackStep.Topic -> Unit // the topic page is back in front
                ReaderViewModel.BackStep.Leave -> onBack()
            }
        }
    }

    // The shell's left-edge swipe asks for the chrome; only a request newer than the one seen at entry counts, so an old swipe isn't replayed.
    val requestAtEntry = remember { showChromeRequest }
    LaunchedEffect(showChromeRequest) { if (isNewChromeRequest(requestAtEntry, showChromeRequest)) viewModel.showChrome() }
    LaunchedEffect(state.chromeVisible) { onChromeVisibleChange(state.chromeVisible) }
    SystemBarsHidden(!state.chromeVisible, onSwipedBack = viewModel::showChrome)
    ChromeBackOnReturn(viewModel::onScreenLeft)

    BackHandler { goBack() }
    // Declared later, so it takes Back first while the find bar is open.
    BackHandler(enabled = state.findQuery != null) { viewModel.endFind() }
    BackHandler(enabled = state.packSearch != null) { viewModel.endPackSearch() }
    BackHandler(enabled = state.panel != null) { viewModel.open(null) }
    // Fires when the app goes to the background and when this screen is left or popped.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { saveScroll() }

    val findQuery = state.findQuery
    LaunchedEffect(findQuery, webView) {
        val view = webView ?: return@LaunchedEffect
        if (findQuery.isNullOrEmpty()) {
            view.clearMatches()
            matches = null
        } else {
            view.findAllAsync(findQuery)
        }
    }

    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    // The reader theme (Aa): Match app follows the app; Day and Night are the page's own.
    val pageNight = prefs.wikiNight(night)
    val zoom = prefs.wikiTextZoom
    LaunchedEffect(zoom, webView) { webView?.settings?.textZoom = zoom }
    // "Wikipedia's own look" (Plan I8 G15) is read as each page is served: a change shows the page again in its new look.
    val ownLook by rememberUpdatedState(prefs.wikiOwnLook)
    var lookShown by remember { mutableStateOf(prefs.wikiOwnLook) }
    LaunchedEffect(prefs.wikiOwnLook, webView) {
        val view = webView ?: return@LaunchedEffect
        if (lookShown != prefs.wikiOwnLook) {
            lookShown = prefs.wikiOwnLook
            view.reload()
        }
    }

    val datedPage = state.page?.path
    val dated by androidx.compose.runtime.produceState(false, datedPage, viewModel.packId) {
        val pack = viewModel.packId
        value = datedPage != null && pack != null && runCatching { isDated(pack, datedPage) }.getOrDefault(false)
    }
    // Keep or Remove an online article from ⋯ (Plan O2 Task 5), as the topic page's button does.
    val marks = app.granger.online.LocalMarks.current
    val markVersion = marks?.version?.collectAsState()?.value ?: 0
    val keepItem = run {
        val pack = viewModel.packId ?: return@run null
        val path = state.page?.path ?: return@run null
        if (marks == null || !app.granger.online.OnlineSources.isOnline(pack)) return@run null
        val kept = remember(pack, path, markVersion) { marks.kept(pack, path) }
        if (kept != null) ReaderMenuItem(R.string.reader_remove_kept) { scope.launch { marks.remove(pack, path) } }
        else ReaderMenuItem(R.string.reader_keep) { scope.launch { marks.keep(pack, path) } }
    }
    // Keep, two ways (Plan LB): the whole pack sits beside Keep in the same menu, with its size.
    val wholePack by androidx.compose.runtime.produceState<app.granger.library.WholePackOffer?>(null, viewModel.packId, markVersion) {
        val pack = viewModel.packId
        value = if (marks == null || pack == null || !app.granger.online.OnlineSources.isOnline(pack)) null
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.granger.online.wholePackOf(marks, pack) }
    }
    val keepPackItem = wholePack?.takeIf { keepItem != null }?.let { offer ->
        ReaderMenuItem(app.granger.UiText.Res(R.string.lb_keep_whole_pack_size, app.granger.formatBytes(offer.sizeBytes))) { marks?.getPack(offer.id) }
    }
    val bars = wikiBarActions(
        packTitle = state.packTitle,
        hasPack = state.error == null,
        hasPage = state.page != null,
        hasHome = state.hasHome,
        bookmarked = state.bookmarked,
        onBack = ::goBack,
        onHome = { scope.launch { viewModel.homeUrl()?.let(::navigate) } },
        onRandom = {
            scope.launch {
                val url = viewModel.randomUrl()
                if (url != null) navigate(url) else Toast.makeText(context, R.string.reader_no_random_article, Toast.LENGTH_SHORT).show()
            }
        },
        onFind = viewModel::startFind,
        onShowInTime = if (!dated) null else ({ viewModel.packId?.let { pack -> state.page?.let { onShowInTime(pack, it.path) } } }),
        onTopic = if (Features.TOPIC_PAGE && state.packTitle != null && viewModel.isWikipedia) viewModel::showTopic else null,
        onSearchPack = viewModel::startPackSearch,
        onContents = { viewModel.open(ReaderViewModel.Panel.CONTENTS) },
        onTextSettings = { viewModel.open(ReaderViewModel.Panel.TEXT) },
        onToggleBookmark = viewModel::toggleBookmark,
        voice = state.voice,
        keep = keepItem,
        keepPack = keepPackItem,
        onListen = if (!Features.READ_ALOUD || !Features.PLAYER) null else ({
            val view = webView
            if (view == null) viewModel.readAloud(null)
            else view.evaluateJavascript(ReadAloudScript.call("firstVisible")) { json -> viewModel.readAloud(BlockRef.parse(json)) }
        }),
    )

    // The bars' heights with their insets, for the page's padding: the nominal ones until the bars are measured, so a
    // page loading before then is padded already. The bottom is kept while the bars are away, so a toggle doesn't change it.
    val density = LocalDensity.current
    val nominalTop = ReaderTopBarInsets.getTop(density) + with(density) { ReaderTopBarHeight.roundToPx() }
    val nominalBottom = ReaderBottomBarInsets.getBottom(density) + with(density) { ReaderBottomBarHeight.roundToPx() }
    var topBarPx by remember { mutableIntStateOf(nominalTop) }
    var bottomBarPx by remember { mutableIntStateOf(nominalBottom) }
    // The top follows the chrome (Plan I8 G12): with the bars and the mini-player away, the page takes their space, all
    // but the camera's cutout; the page script keeps the words in view still as it changes.
    val cutoutTop = WindowInsets.displayCutout.getTop(density)
    val padTop = with(density) { pageTopPx(state.chromeVisible, topBarPx, cutoutTop).toDp().value.roundToInt() }
    val padBottom = with(density) { bottomBarPx.toDp().value.roundToInt() }
    // The rail's place over the page, past what the page box already clears (a cutout): constant, as the shell keeps
    // it while the rail is away, so the lines' starts clear the rail at rest and nothing reflows when it slides.
    val direction = LocalLayoutDirection.current
    val overlay = LocalShellOverlay.current
    val pageInsets = ReaderPageInsets
    val padLeft = with(density) { (overlay.getLeft(density, direction) - pageInsets.getLeft(density, direction)).coerceAtLeast(0).toDp().value.roundToInt() }
    val padRight = with(density) { (overlay.getRight(density, direction) - pageInsets.getRight(density, direction)).coerceAtLeast(0).toDp().value.roundToInt() }
    // An article with a footer (Plan LL1 Task 9) ends above a band the footer's card takes once the page is read to its end.
    // The band is the card's own height, measured while it waits unseen, so a two-line summary doesn't reach the article.
    var footerCardPx by remember { mutableIntStateOf(0) }
    val footerPad = if (state.footer == null) 0 else maxOf(FOOTER_BAND_DP, with(density) { footerCardPx.toDp().value.roundToInt() } + FOOTER_GAP_DP)
    var atEnd by remember { mutableStateOf(false) }
    fun checkEnd() {
        atEnd = webView?.let { !it.canScrollVertically(1) } ?: false
    }
    // A page still growing under the card (pictures arriving) takes it away again without waiting for a scroll.
    LaunchedEffect(atEnd, webView) {
        while (atEnd) {
            kotlinx.coroutines.delay(FOOTER_RECHECK_MS)
            checkEnd()
        }
    }
    LaunchedEffect(webView, padTop, padBottom, padLeft, padRight, footerPad) { webView?.setChromePadding(padTop, padBottom + footerPad, padLeft, padRight) }
    LaunchedEffect(state.footer, state.page?.path, webView) {
        // After the padding has gone in: a short page shows its end at once.
        kotlinx.coroutines.delay(FOOTER_SETTLE_MS)
        checkEnd()
    }

    // Behind the page is the page's colour, as the WebView's own (ReaderWebView), or a landscape cutout's band shows the
    // app's theme when the reader's differs. An error's words are in the app's colours, so it keeps the app's background.
    val behindPage = if (state.error != null) MaterialTheme.colorScheme.background else (if (pageNight) NightColors else FieldColors).background
    Box(Modifier.fillMaxSize().background(behindPage)) {
        // The page has the whole screen whether the chrome shows or not (Plan U3c Decision 5): the bars here, and the
        // shell's rail and mini-player, slide over it and away, and the page is padded inside for them.
        Box(
            Modifier
                .fillMaxSize()
                .testTag(ReaderTags.PAGE)
                // An error has no bottom bar, so its message keeps clear of the navigation bar itself.
                .windowInsetsPadding(if (state.error != null) SafeDrawingIgnoringBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal) else ReaderPageInsets),
        ) {
            val error = state.error
            val startUrl = state.url
            when {
                error != null -> Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
                    Text(error.resolve(), textAlign = TextAlign.Center)
                }
                // A new reader theme builds the WebView again (its history kept, as for a rotation): a WebView
                // darkens pages only when its context's theme is dark.
                startUrl != null -> key(pageNight, rendererDeaths) { AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { activity ->
                        val context = ContextThemeWrapper(activity, if (pageNight) R.style.Theme_Granger_Night else R.style.Theme_Granger_Field)
                        val client = ZimWebViewClient(
                            resolver = resolver,
                            assets = context.assets,
                            onExternalLink = { url -> openExternal(context, url) },
                            onLeavingPage = { view -> viewModel.savePosition(view.url, (view as ReaderWebView).scrollFraction()) },
                            onPageShown = { view, url ->
                                if (clearHistoryOnShow) {
                                    clearHistoryOnShow = false
                                    view.clearHistory()
                                }
                                // Before the place is restored, so it is restored on the padded page.
                                (view as ReaderWebView).applyChromePadding()
                                view.forgetBoxScroll()
                                val title = view.title?.takeUnless { it == url }
                                scope.launch {
                                    viewModel.onPageShown(url, title)?.let { (view as ReaderWebView).scrollToFraction(it) }
                                }
                            },
                            onVisited = viewModel::onPageVisited,
                            onOpenDocument = { packId, path, linkText ->
                                // Leaving the article for the document: keep the place on the page, as any link does.
                                webView?.let { viewModel.savePosition(it.url, it.scrollFraction()) }
                                onOpenDocument(packId, path, linkText)
                            },
                            ownLook = { ownLook },
                            onRendererGone = { view ->
                                // The dead WebView's history can't be saved: the new one opens on the page shown last.
                                (view as ReaderWebView).rendererGone = true
                                viewModel.webViewState = null
                                webView = null
                                rendererDeaths++
                            },
                        )
                        ReaderWebView(
                            context = context,
                            client = client,
                            night = pageNight,
                            onToggleChrome = viewModel::toggleChrome,
                            onSelectionAction = { action, text ->
                                when (action) {
                                    SelectionAction.SEARCH -> searchText(text.take(200))
                                    SelectionAction.RESEARCH -> {
                                        val page = viewModel.state.value.page
                                        val pack = viewModel.packId
                                        if (page != null && pack != null) research(text, pack, page.path, page.title)
                                    }
                                    SelectionAction.READ_ALOUD -> BlockRef.parse(text)?.let(viewModel::readFrom)
                                }
                            },
                            onUserScroll = { dy, byHand ->
                                viewModel.onUserScroll(dy, byHand)
                                checkEnd()
                            },
                        ).also {
                            it.setFindListener { active, count, done -> matches = FindMatches(active, count, done) }
                            it.settings.textZoom = zoom
                            it.setChromePadding(padTop, padBottom + footerPad, padLeft, padRight)
                            webView = it
                            val saved = viewModel.webViewState
                            if (saved == null || it.restoreState(saved) == null) it.loadUrl(startUrl)
                        }
                    },
                    onRelease = {
                        if (!it.rendererGone) {
                            viewModel.savePosition(it.url, it.scrollFraction())
                            viewModel.webViewState = Bundle().apply { it.saveState(this) }
                        }
                        it.destroy()
                    },
                ) }
            }
            // A cited quote is marked once its page has loaded (the page script is in by then).
            val cite = state.cite
            val citedPage = state.page?.path
            LaunchedEffect(cite, citedPage, webView) {
                val view = webView ?: return@LaunchedEffect
                if (cite == null) view.evaluateJavascript(ReadAloudScript.call("clearCite"), null)
                else if (citedPage != null) view.evaluateJavascript(ReadAloudScript.call("cite", cite.blockId, cite.prefix, cite.start, cite.end), null)
            }
            // A textbook's voice read on into its next page (Plan LB3): the reader turns to it.
            val turnTo = state.turnTo
            LaunchedEffect(turnTo, webView) {
                if (turnTo == null || webView == null) return@LaunchedEffect
                navigate(turnTo)
                viewModel.turned()
            }
            // The voice's sentence is marked in the page and scrolled into view while the page follows it.
            val reading = state.reading
            LaunchedEffect(reading, webView) {
                val view = webView ?: return@LaunchedEffect
                if (reading == null) {
                    view.evaluateJavascript(ReadAloudScript.call("clear"), null)
                } else {
                    view.evaluateJavascript(
                        ReadAloudScript.call("mark", reading.address.blockId, reading.prefix, reading.start, reading.end, reading.following), null,
                    )
                }
            }
            if (reading != null && !reading.following) {
                val followLift by animateDpAsState(
                    with(density) { if (state.chromeVisible) bottomBarPx.toDp() else ReaderBottomBarInsets.getBottom(density).toDp() },
                    tween(ChromeSlideMs),
                    label = "follow",
                )
                AssistChip(
                    onClick = viewModel::follow,
                    label = { Text(stringResource(R.string.reader_follow)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_replay), contentDescription = null, Modifier.size(18.dp)) },
                    // Above the bottom bar while it shows.
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = followLift + 16.dp).testTag(ReaderTags.FOLLOW),
                )
            }
            val footer = state.footer
            if (footer != null && reading == null) {
                // Above the bottom bar while it shows; on the screen's foot while it's away, not over an empty strip.
                val footerLift by animateDpAsState(
                    with(density) { if (state.chromeVisible) bottomBarPx.toDp() else ReaderBottomBarInsets.getBottom(density).toDp() },
                    tween(ChromeSlideMs),
                    label = "footer",
                )
                ArticleFooterCard(
                    footer, onOpen = { viewModel.openFooter(true) },
                    // In the band the page leaves at its end, clear of the rail like the lines. Measured before the end is
                    // reached, though not placed, so its height is known for the band.
                    Modifier.align(Alignment.BottomCenter)
                        .absolutePadding(left = padLeft.dp, right = padRight.dp, bottom = footerLift),
                    shown = atEnd,
                    onHeight = { footerCardPx = it },
                )
            }
        }
        SlidingBar(state.chromeVisible, top = true, onHeight = { topBarPx = it }) {
            if (findQuery != null) {
                FindBar(
                    query = findQuery,
                    matches = matches,
                    onQueryChange = viewModel::setFindQuery,
                    onNext = { forward -> webView?.findNext(forward) },
                    onClose = viewModel::endFind,
                )
            } else {
                ReaderTopBar(title = state.page?.title ?: state.packTitle.orEmpty(), actions = bars)
            }
        }
        if (state.error == null) SlidingBar(state.chromeVisible, top = false, onHeight = { bottomBarPx = it }) { ReaderBottomBar(bars) }
        // The search and the panels over the page and its bars, clear of the shell's rail and mini-player above them.
        ClearOfShell {
            // The topic page (Plan LL2) stands in front of the article, which is already loaded behind it.
            val topic = state.topic
            if (Features.TOPIC_PAGE && state.topicShown && topic != null) {
                TopicPage(
                    topic = topic,
                    packTitle = state.packTitle,
                    onBack = ::goBack,
                    onReadFull = viewModel::readFullArticle,
                    onOther = { other -> onOpenArticle(other.packId, other.path, other.title) },
                    onOpenArticle = onOpenArticle,
                    onOpenPassage = onOpenPassage,
                    onOpenBookAt = onOpenBookAt,
                    onAllBooks = { topicBooksOpen = true },
                    onShowInTime = if (topic.time == null) null else ({ onShowInTime(topic.packId, topic.path) }),
                    found = state.found,
                    onWander = onWander?.let { w -> { w(topic.packId, topic.path) } },
                    onExplore = { viewModel.showMap(true) },
                    onOpenPlace = onOpenPlace,
                )
                if (state.mapShown) {
                    app.granger.topic.TopicQuilt(
                        start = topic,
                        topicOf = viewModel::topicOf,
                        around = viewModel::around,
                        cardOf = viewModel::cardOf,
                        actions = app.granger.topic.QuiltActions(
                            onOpenArticle = onOpenArticle, onOpenBookAt = onOpenBookAt, onOpenPassage = onOpenPassage, onOpenPlace = onOpenPlace,
                            onClose = { viewModel.showMap(false) },
                        ),
                    )
                }
            }
            val packSearch = state.packSearch
            if (state.chromeVisible && packSearch != null) {
                PackSearchPanel(
                    search = packSearch,
                    packTitle = state.packTitle,
                    onQueryChange = viewModel::setPackQuery,
                    onSubmit = viewModel::submitPackSearch,
                    onOpen = { hit ->
                        viewModel.packId?.let { navigate(ZimUrls.forEntry(it, hit.path, null)) }
                        viewModel.endPackSearch()
                    },
                    onClose = viewModel::endPackSearch,
                )
            }
            when (state.panel) {
                ReaderViewModel.Panel.CONTENTS -> {
                    val book = state.book
                    // A textbook's page lists its book's chapters and sections (Plan LB3 round 2); any other page its sections.
                    if (book != null || (state.contents == null && state.page?.path?.let(TextbookPaths::isTextbookPath) == true)) {
                        TextbookContentsPanel(
                            book = book,
                            onOpen = { row ->
                                viewModel.open(null)
                                viewModel.bookPageUrl(row)?.let { navigate(it) }
                            },
                            onDismiss = { viewModel.open(null) },
                        )
                    } else WikiContentsPanel(
                        sections = state.contents,
                        onJump = { section ->
                            webView?.evaluateJavascript(ReadAloudScript.call("jump", section.blockId, section.prefix), null)
                            viewModel.open(null)
                        },
                        onDismiss = { viewModel.open(null) },
                    )
                }
                ReaderViewModel.Panel.TEXT -> WikiTextSheet(
                    prefs, viewModel::updatePrefs, onDismiss = { viewModel.open(null) },
                    showTopicSetting = Features.TOPIC_PAGE && viewModel.isWikipedia,
                )
                null -> Unit
            }
            val topicBooks = state.topic?.books
            if (topicBooksOpen && state.topicShown && topicBooks != null) {
                ArticleFooterSheet(
                    topicBooks,
                    onOpenBook = { id -> topicBooksOpen = false; onOpenBook(id) },
                    onOpenPassage = { id, m -> topicBooksOpen = false; onOpenPassage(id, m) },
                    onDismiss = { topicBooksOpen = false },
                )
            }
            val footer = state.footer
            if (state.footerOpen && footer != null) {
                ArticleFooterSheet(
                    footer,
                    onOpenBook = { id -> viewModel.openFooter(false); onOpenBook(id) },
                    onOpenPassage = { id, m -> viewModel.openFooter(false); onOpenPassage(id, m) },
                    onDismiss = { viewModel.openFooter(false) },
                )
            }
        }
    }
}

/**
 * The wiki's bars (Plan U3c Decision 4). Top: ←, the page's title, the pack's main page (a button since the walkthrough:
 * one tap home), Listen, and ⋯ with Random article and Find in page. While the page is read aloud, Pause and Stop need
 * the room, and Main page moves to the top of ⋯. Bottom: Contents, Search (the pack), Aa and the bookmark. With an
 * error ([hasPack] false) only ← is left; the page's own actions (Listen, Contents, Aa, the star, Find) wait for a page
 * ([hasPage]).
 */
internal fun wikiBarActions(
    packTitle: String?,
    hasPack: Boolean,
    hasPage: Boolean,
    hasHome: Boolean,
    bookmarked: Boolean,
    onBack: () -> Unit,
    onHome: () -> Unit = {},
    onRandom: () -> Unit = {},
    onFind: () -> Unit = {},
    /** Opens the Timeline on this article; null when it has no date there (Plan H5b). */
    onShowInTime: (() -> Unit)? = null,
    /** Shows this article's topic page (Plan LL2); null outside Wikipedia or with the feature off. */
    onTopic: (() -> Unit)? = null,
    onSearchPack: () -> Unit = {},
    onContents: () -> Unit = {},
    onTextSettings: () -> Unit = {},
    onToggleBookmark: () -> Unit = {},
    /** Starts the voice on this page (Plan V1); null leaves Listen out. */
    onListen: (() -> Unit)? = null,
    /** Whether the voice is on this page: then Listen leaves the bar, for the mini player's controls (Plan U3c walkthrough). */
    voice: VoiceButton = VoiceButton.IDLE,
    /** Keep or Remove for an online article (Plan O2 Task 5); null leaves it out. */
    keep: ReaderMenuItem? = null,
    /** Keep, two ways (Plan LB): the whole pack beside Keep; null leaves it out. */
    keepPack: ReaderMenuItem? = null,
): ReaderBarActions =
    ReaderBarActions(
        onBack = onBack,
        onMainPage = onHome.takeIf { hasPack && hasHome },
        onListen = onListen?.takeIf { hasPage && voice == VoiceButton.IDLE },
        menu = if (!hasPack) emptyList() else listOfNotNull(
            ReaderMenuItem(R.string.reader_random_article, onRandom),
            ReaderMenuItem(R.string.reader_find_in_page, onFind).takeIf { hasPage },
            onShowInTime?.let { ReaderMenuItem(R.string.reader_show_in_time, it) }?.takeIf { hasPage },
            onTopic?.let { ReaderMenuItem(R.string.topic_menu, it) }?.takeIf { hasPage },
            keep?.takeIf { hasPage },
            keepPack?.takeIf { hasPage },
        ),
        onContents = onContents.takeIf { hasPage },
        onSearch = onSearchPack.takeIf { hasPack },
        searchLabel = searchLabel(packTitle),
        onTextSettings = onTextSettings.takeIf { hasPage },
        onBookmark = onToggleBookmark.takeIf { hasPage },
        bookmarked = bookmarked,
    )

/** The pack search's prompt: "Search Wikipedia", or "Search this pack" when the pack's title isn't known. */
internal fun searchLabel(packTitle: String?): UiText =
    if (packTitle != null) UiText.Res(R.string.reader_search_pack, packTitle) else UiText.Res(R.string.reader_search_this_pack)

/** The search field in place of the top bar, with the results listed under it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PackSearchPanel(
    search: ReaderViewModel.PackSearch,
    packTitle: String?,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onOpen: (ZimHit) -> Unit,
    onClose: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopAppBar(
            title = {
                TextField(
                    value = search.query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    placeholder = { Text(searchLabel(packTitle).resolve(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                    ),
                )
            },
            navigationIcon = {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.reader_close_search)) }
            },
        )
        if (search.searched && search.hits.isEmpty()) {
            Text(stringResource(R.string.reader_no_pack_matches), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
        }
        LazyColumn(Modifier.fillMaxWidth().imePadding().navigationBarsPadding()) {
            items(search.hits, key = { it.path }) { hit ->
                ListItem(
                    headlineContent = { Text(hit.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = hit.snippet?.let { snippet ->
                        { Text(AnnotatedString.fromHtml(snippet), maxLines = 3, overflow = TextOverflow.Ellipsis) }
                    },
                    modifier = Modifier.clickable { onOpen(hit) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FindBar(
    query: String,
    matches: FindMatches?,
    onQueryChange: (String) -> Unit,
    onNext: (forward: Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TopAppBar(
        windowInsets = ReaderTopBarInsets,
        title = {
            TextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = { Text(stringResource(R.string.reader_find_in_page)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onNext(true) }),
                suffix = {
                    val count = when {
                        query.isEmpty() || matches == null -> null
                        matches.count > 0 -> stringResource(R.string.reader_find_count, matches.active + 1, matches.count)
                        matches.done -> stringResource(R.string.reader_find_no_matches)
                        else -> null
                    }
                    if (count != null) Text(count, style = MaterialTheme.typography.bodySmall)
                },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
            )
        },
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.reader_close_find)) }
        },
        actions = {
            val any = (matches?.count ?: 0) > 0
            IconButton(onClick = { onNext(false) }, enabled = any) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.reader_previous_match))
            }
            IconButton(onClick = { onNext(true) }, enabled = any) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.reader_next_match))
            }
        },
    )
}

/**
 * Hides the status and navigation bars while [hidden]; a swipe from an edge shows them briefly, and calls
 * [onSwipedBack] so the reader can bring its chrome back with them. Readers on screen at once (a crossfade between
 * two) share one count of hide requests, so the outgoing reader's cleanup can't show the bars the incoming one just hid.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SystemBarsHidden(hidden: Boolean, onSwipedBack: () -> Unit = {}) {
    val view = LocalView.current
    DisposableEffect(view, hidden) {
        val window = view.context.findActivity()?.window ?: return@DisposableEffect onDispose {}
        val controller = WindowCompat.getInsetsController(window, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hidden) BarsHideRequests.count++
        BarsHideRequests.apply(controller)
        onDispose {
            if (hidden) BarsHideRequests.count--
            BarsHideRequests.apply(controller)
        }
    }
    // The transient bars a swipe brings: seen as the bars turning visible again after they went while hidden.
    val barsVisible = WindowInsets.areSystemBarsVisible
    val swipedBack by rememberUpdatedState(onSwipedBack)
    val watch = remember { TransientBarsWatch() }
    LaunchedEffect(hidden, barsVisible) { if (watch.swipedBack(hidden, barsVisible)) swipedBack() }
}

/**
 * Tells a system-bar swipe from the bars just being slow to go: while the reader wants them hidden, they must first
 * be seen hidden, and then come back. Asking for them hidden again starts over.
 */
internal class TransientBarsWatch {
    private var seenHidden = false

    /** The bars' visibility now; true once when, after hiding, they show while still [hidden]. */
    fun swipedBack(hidden: Boolean, barsVisible: Boolean): Boolean {
        if (!hidden) {
            seenHidden = false
            return false
        }
        if (!barsVisible) {
            seenHidden = true
            return false
        }
        if (!seenHidden) return false
        seenHidden = false
        return true
    }
}

/** How many readers currently want the system bars hidden. Touched only on the main thread. */
internal object BarsHideRequests {
    var count = 0

    fun apply(controller: WindowInsetsControllerCompat) {
        if (count > 0) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
    }
}

/**
 * Calls [onLeft] when a reader's screen goes away (left, or another screen put on top), but not for a rotation:
 * the view model, and with it full-screen reading, carries over that.
 */
@Composable
internal fun ChromeBackOnReturn(onLeft: () -> Unit) {
    val activity = LocalContext.current.findActivity()
    val left by rememberUpdatedState(onLeft)
    DisposableEffect(activity) {
        onDispose { if (activity?.isChangingConfigurations != true) left() }
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun openExternal(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, R.string.reader_no_app_for_link, Toast.LENGTH_SHORT).show()
    }
}

/** A shell edge-swipe request counts only when it is newer than the counter value this reader started with. */
internal fun isNewChromeRequest(atEntry: Int, current: Int): Boolean = current > atEntry

object ReaderTags {
    const val PAGE = "reader_page"
    const val FOLLOW = "reader_follow"
}

/**
 * The page's top padding (Plan I8 G12): the bars' height with the mini-player's while the chrome shows; with it away, only
 * the camera's cutout, so full-screen reading has the space they took. It was the bars' height either way (U3c Decision
 * 5), which left a blank band at the top of the page.
 */
internal fun pageTopPx(chromeVisible: Boolean, barsTopPx: Int, cutoutTopPx: Int): Int = if (chromeVisible) barsTopPx else cutoutTopPx
