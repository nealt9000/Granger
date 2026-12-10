package app.granger.reader

import app.granger.core.library.TextbookPaths

import app.granger.invoke
import app.granger.R
import app.granger.UiText
import android.os.Bundle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.granger.core.library.Library
import app.granger.core.library.PageTitles
import app.granger.core.library.ReadingSessions
import app.granger.core.player.NowPlaying
import app.granger.player.VoiceButton
import app.granger.core.player.PlayerHub
import app.granger.core.research.ArticleText
import app.granger.core.speech.ReadAddress
import app.granger.core.speech.ReadSourceKey
import app.granger.core.zim.ZimArchive
import app.granger.core.zim.ZimHit
import app.granger.core.zim.ZimUrls
import app.granger.ebook.ReadingPrefs
import app.granger.ebook.ReadingPrefsStore
import app.granger.voice.listenStart
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import android.util.Log

/**
 * One reading tab: the article it shows and the pages reached by following links from it. Writes (positions,
 * bookmarks, the tab's current page) go to [appScope] so they finish even when the user leaves the screen first.
 * [fragment] scrolls the first page to that section (a cited passage's heading); [quote] marks the cited sentence in
 * it, until the reader goes to another page.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderViewModel(
    private val tabId: Long,
    private val library: Library,
    private val sessions: ReadingSessions,
    private val appScope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val fragment: String? = null,
    /** The player, for read-aloud (Plan V1); null leaves the voice out of this reader. */
    private val player: PlayerHub? = null,
    private val quote: String? = null,
    /** A text's saved place (Plan U2): Listen goes on from it when the page is at or before it ([listenStart]). */
    private val savedPlace: suspend (sourceKey: String) -> ReadAddress? = { null },
    /** The text size and reader theme (Plan U3c), shared with the e-books; null keeps them in this reader only (tests). */
    private val prefsStore: ReadingPrefsStore? = null,
    /** What goes under an article (Plan LL1 Task 9: its work, *In your books*, by this author); null leaves it out. */
    private val footerSource: app.granger.ebook.ArticleFooterSource? = null,
    /** The topic page in front of a Wikipedia article (Plan LL2); null leaves it out. */
    private val topics: app.granger.topic.TopicProvider? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    data class Page(val path: String, val title: String)

    /** The sentence the voice is reading on this page: its block and character range, and whether the page follows it. */
    data class Reading(val address: ReadAddress.Article, val prefix: String, val start: Int, val end: Int, val following: Boolean)

    /**
     * Search inside the pack: [hits] are title suggestions while typing, then those plus full-text results once
     * submitted. [searched] is true once [hits] answers the current [query], so an empty list means no matches.
     */
    data class PackSearch(
        val query: String = "",
        val hits: List<ZimHit> = emptyList(),
        val searched: Boolean = false,
    )

    /** The wiki's panels over the page, from the bottom bar: the article's sections, and Aa. */
    enum class Panel { CONTENTS, TEXT }

    data class State(
        /** The URL a newly created WebView should load: the start page, then the current page. */
        val url: String? = null,
        val page: Page? = null,
        val bookmarked: Boolean = false,
        val error: UiText? = null,
        /** The top bar and the side rail. Up when the reader opens and when its tab is returned to; a middle tap hides them for full-screen reading. An error keeps them up so the user can leave. */
        val chromeVisible: Boolean = true,
        /** Find in page: null when the find bar is closed. */
        val findQuery: String? = null,
        /** Search this pack: null when closed. */
        val packSearch: PackSearch? = null,
        /** The pack's title for the search placeholder; null when unknown. */
        val packTitle: String? = null,
        /** Whether the pack has a main page, so the overflow menu can offer Home. */
        val hasHome: Boolean = false,
        /** The voice is loaded on the page shown (reading, paused or run out); Read from here moves it instead of starting it. */
        val readingThisPage: Boolean = false,
        /** The sentence being read on this page, to mark and follow; null when the voice is elsewhere or silent. */
        val reading: Reading? = null,
        /** What the ⋯ menu's voice entry does now: start, pause or resume. */
        val voice: VoiceButton = VoiceButton.IDLE,
        /** The cited quote on the first page (research spec §7), to mark; null once the reader leaves that page. */
        val cite: CiteRange? = null,
        /** The panel open over the page, or null. */
        val panel: Panel? = null,
        /** The page's sections for Contents: null until read (or when there's no page). */
        val contents: List<ArticleSection>? = null,
        /**
         * On a textbook's page or contents (Plan LB3 round 2, design 5), Contents lists the book's chapters and sections
         * instead of the page's headings: null until read, and on any other page.
         */
        val book: app.granger.core.library.TextbookContents? = null,
        /** What goes under the article shown (Plan LL1 Task 9); null while unread, or when there's nothing to show. */
        val footer: app.granger.ebook.ArticleFooter? = null,
        /** The footer's full sheet is open. */
        val footerOpen: Boolean = false,
        /** The topic page for the article this tab opened on (Plan LL2), as its parts arrive; null when there's none. */
        val topic: app.granger.topic.Topic? = null,
        /** The topic page is in front of the article. */
        val topicShown: Boolean = false,
        /** The passage a search found in this article, shown on its topic page; Read it opens the article there. */
        val found: String? = null,
        /** Explore connections (the map) is open over the topic page. */
        val mapShown: Boolean = false,
        /**
         * Plan LB3 design 7: the voice read on into the next page of a textbook, which the reader turns to as it
         * follows; the screen loads this URL, then calls [turned].
         */
        val turnTo: String? = null,
    )

    /**
     * The WebView's back/forward history, saved when the screen's WebView is released (Search opened,
     * rotation) so the next WebView restores it instead of starting a new history.
     */
    var webViewState: Bundle? = null

    private val localPrefs = MutableStateFlow(ReadingPrefs())

    /** The reading preferences: [ReadingPrefs.wikiTextZoom] and [ReadingPrefs.theme] are the wiki's. */
    val prefs: StateFlow<ReadingPrefs> = prefsStore?.prefs ?: localPrefs.asStateFlow()

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val page = MutableStateFlow<Page?>(null)

    /** The tab's pack, known once the tab is read; null before then or when the tab is gone. */
    var packId: String? = null
        private set

    private var archive: ZimArchive? = null
    private var searchJob: Job? = null
    private val stackWrites = Mutex()
    private var source: ArticleReadSource? = null
    private var following = true

    /** The textbook page the reader is turning to with the voice (Plan LB3), until it's visited. */
    private var turning: String? = null

    /** The hand's scrolling since it last turned round or moved the chrome, in dp: down positive. */
    private var scrollRun = 0f

    /** The page [State.cite] belongs to; null once it's been left. */
    private var citedPath: String? = null

    init {
        viewModelScope.launch {
            val tab = sessions.tab(tabId) ?: return@launch fail(TAB_GONE)
            val archive = withContext(io) { library.archive(tab.packId) } ?: return@launch fail(PACK_UNAVAILABLE)
            // Search hits, bookmarks and last-read entries may be redirects; open the article itself so
            // relative links resolve and positions/bookmarks are keyed by its real path. An empty path (a pack
            // opened from the Library without an article) falls back to the pack's start.
            val path = (tab.path.ifEmpty { null } ?: library.startPath(tab.packId))
                ?.let { p -> withContext(io) { archive.resolvePath(p) } ?: p }
                ?: return@launch fail(NO_MAIN_PAGE)
            packId = tab.packId
            this@ReaderViewModel.archive = archive
            _state.update {
                it.copy(
                    url = ZimUrls.forEntry(tab.packId, path, fragment),
                    packTitle = archive.metadata.title.takeIf { t -> t.isNotBlank() },
                    hasHome = archive.mainPath != null,
                )
            }
            // A Wikipedia article opened just now from outside the reader (search, a card, Home, Wander, the Timeline:
            // each sets the tab's openedAt) starts at its topic page, a search's passage too (Neal, 2026-11-16: the topic
            // comes before the deep dive), shown on it as what was found. A tab returned to, or a section asked for
            // without a passage, opens the article itself, as does a link followed inside it.
            val fresh = now() - tab.openedAt in 0..FRESH_MS
            val passage = quote?.takeIf { it.isNotBlank() }
            if (topics != null && prefs.value.topicFirst && fresh && (fragment == null || passage != null) &&
                path != archive.mainPath && archive.metadata.name.startsWith(WIKIPEDIA)
            ) {
                showTopicFor(tab.packId, path)
                _state.update { it.copy(found = passage) }
            }
            if (!quote.isNullOrBlank()) {
                citedPath = path
                val cite = withContext(io) { citeIn(archive, path, quote) }
                if (citedPath == path) _state.update { it.copy(cite = cite) }
            }
        }
        viewModelScope.launch {
            page.flatMapLatest { p ->
                val pack = packId
                if (p == null || pack == null) flowOf(false) else library.isBookmarked(pack, p.path)
            }.collect { bookmarked -> _state.update { it.copy(bookmarked = bookmarked) } }
        }
        player?.let { hub ->
            viewModelScope.launch {
                combine(hub.ui, hub.voiceProgress, page) { ui, progress, p -> Triple(ui, progress, p) }
                    .collect { (ui, progress, p) ->
                        val voice = ui.now as? NowPlaying.Voice
                        val pack = packId
                        val key = if (p != null && pack != null) ReadSourceKey.article(pack, p.path) else null
                        val address = progress?.address as? ReadAddress.Article
                        // A textbook's voice runs on through its pages (Plan LB3): it's this page's while it reads here,
                        // and the page turns to follow it into the next.
                        val inBook = voice != null && pack != null && address != null && address.packId == pack &&
                            TextbookPaths.isTextbookPath(address.path) && voice.sourceKey.startsWith(ReadSourceKey.article(pack, TextbookPaths.PAGE))
                        if (inBook && following && address!!.path != p?.path && _state.value.turnTo == null && turning == null) {
                            turning = address.path
                            _state.update { it.copy(turnTo = ZimUrls.forEntry(pack!!, address.path)) }
                        }
                        val mine = voice != null && key != null && (voice.sourceKey == key || (inBook && address!!.path == p?.path))
                        if (!mine) following = true
                        val reading = if (mine && progress != null && address != null && address.path == p?.path) {
                            Reading(address, if (progress.utterance.start == 0) progress.utterance.text.take(40) else "", progress.utterance.start, progress.utterance.end, following)
                        } else {
                            null
                        }
                        _state.update { it.copy(readingThisPage = mine, reading = reading, voice = VoiceButton.of(ui, key)) }
                    }
            }
        }
    }

    // ---- read aloud (Plan V1) ----

    private fun sourceFor(pack: String, p: Page, archive: ZimArchive): ArticleReadSource =
        source?.takeIf { it.packId == pack && it.path == p.path } ?: ArticleReadSource(archive, pack, p.path, p.title, io).also { source = it }

    /**
     * Starts the voice on this page at [from] (the first block the page shows), else at the article's first sentence;
     * at the article's saved place instead when that is further on ([listenStart]).
     */
    fun readAloud(from: BlockRef?) {
        val hub = player ?: return
        val pack = packId ?: return
        val p = page.value ?: return
        val archive = archive ?: return
        viewModelScope.launch {
            val src = sourceFor(pack, p, archive)
            val visible = from?.let { src.addressAt(it.id, it.offset) } ?: src.firstAddress() ?: return@launch
            val address = listenStart(src, visible, runCatching { savedPlace(src.key) }.getOrNull())
            following = true
            hub.readAloud(src, address)
        }
    }

    /** Read from here: moves the voice within this page when it is already reading it, else starts it there. */
    fun readFrom(ref: BlockRef) {
        val hub = player ?: return
        if (!_state.value.readingThisPage) return readAloud(ref)
        val pack = packId ?: return
        val p = page.value ?: return
        val archive = archive ?: return
        viewModelScope.launch {
            val address = sourceFor(pack, p, archive).addressAt(ref.id, ref.offset) ?: return@launch
            following = true
            hub.jumpTo(address)
        }
    }

    fun stopReading() { player?.stopVoice() }

    /** The menu's entry while this page is read: pauses the voice, or resumes it at its sentence. */
    fun pauseResume() { if (_state.value.readingThisPage) player?.playPause() }

    /**
     * The page scrolled, not by the voice: it stops following the voice until [follow]. A scroll [byHand] of [dy] dp
     * (down when positive) also moves the chrome (Plan U3c Decision 5): it slides away once the page has gone
     * [HIDE_AFTER_DP] down in one direction, unless find, the pack search or a panel is open, and comes back after
     * [SHOW_AFTER_DP] up. The page's own scrolls (its place restored, a Contents jump) leave the chrome where it is.
     */
    fun onUserScroll(dy: Float = 0f, byHand: Boolean = false) {
        if (following && _state.value.reading != null) {
            following = false
            _state.update { s -> s.copy(reading = s.reading?.copy(following = false)) }
        }
        if (!byHand || dy == 0f) return
        // The distance gone in the current direction; turning round starts it again.
        scrollRun = if ((dy > 0) == (scrollRun > 0)) scrollRun + dy else dy
        val s = _state.value
        val busy = s.error != null || s.findQuery != null || s.packSearch != null || s.panel != null
        when {
            s.chromeVisible && !busy && scrollRun > HIDE_AFTER_DP -> {
                scrollRun = 0f
                _state.update { it.copy(chromeVisible = false) }
            }
            !s.chromeVisible && scrollRun < -SHOW_AFTER_DP -> {
                scrollRun = 0f
                _state.update { it.copy(chromeVisible = true) }
            }
        }
    }

    fun follow() {
        following = true
        _state.update { s -> s.copy(reading = s.reading?.copy(following = true)) }
    }

    /** Where [quote] is on [path]'s page; null when the page can't be read or the quote isn't on it. */
    private fun citeIn(archive: ZimArchive, path: String, quote: String): CiteRange? = try {
        val item = archive.read(path)
        val html = item?.let { ArticleReadSource.decode(it.bytes, it.mimeType) }.orEmpty()
        ArticleQuote.locate(ArticleText.blocks(html), fragment, quote)
    } catch (e: Exception) {
        null
    }

    private fun fail(message: UiText) {
        _state.update { it.copy(error = message, chromeVisible = true) }
    }

    /**
     * The WebView finished loading [url]. [documentTitle] is null when the page has none. The tab now shows this
     * page, on top of its back stack. Returns the scroll fraction to restore, or null to stay at the top (or at the URL's #fragment).
     */
    suspend fun onPageShown(url: String, documentTitle: String?): Float? {
        val pack = packId ?: return null
        val zim = ZimUrls.parse(url)?.takeIf { it.packId == pack } ?: return null
        // The tab keeps the page's title without its site, "Apocalypse" for "Apocalypse - Wikipedia", and the pack's
        // main page is called by the pack, not "Main Page" (Plan U3b Decision 11).
        val mainPage = zim.path == archive?.mainPath
        val title = documentTitle?.takeIf { it.isNotBlank() }?.let { PageTitles.clean(it, _state.value.packTitle, mainPage) }
            ?: titleFromPath(zim.path)
        val shown = Page(zim.path, title)
        page.value = shown
        if (citedPath != null && citedPath != zim.path) citedPath = null
        // A new page has its own sections; the same page shown again (a jump within it) keeps them.
        _state.update {
            val same = it.page?.path == shown.path
            it.copy(
                url = url, page = shown, cite = it.cite.takeIf { citedPath != null }, contents = it.contents.takeIf { _ -> it.page == shown },
                book = it.book.takeIf { _ -> it.page == shown },
                footer = it.footer.takeIf { same }, footerOpen = it.footerOpen && same,
            )
        }
        footerSource?.let { source -> if (_state.value.footer == null) loadFooter(source, pack, zim.path) }
        writeStack { sessions.pushPath(tabId, zim.path, title) }
        return if (zim.fragment != null) null else library.position(pack, zim.path)
    }

    /**
     * The WebView committed a navigation to [url] (its history changed), before the page has finished loading. A new
     * page goes on the tab's back stack now, so Back pressed while it loads returns to the page the link was on; a
     * jump within the page shown isn't a new page.
     */
    fun onPageVisited(url: String) {
        val pack = packId ?: return
        val zim = ZimUrls.parse(url)?.takeIf { it.packId == pack } ?: return
        if (zim.path == page.value?.path) return
        // Following a link while the voice reads this page stops the voice (spec §4.1); turning to the textbook page the
        // voice read on into (Plan LB3) doesn't.
        val turned = turning == zim.path
        turning = null
        if (_state.value.readingThisPage && !turned) player?.stopVoice()
        writeStack { sessions.pushPath(tabId, zim.path, titleFromPath(zim.path)) }
    }

    private fun loadFooter(source: app.granger.ebook.ArticleFooterSource, pack: String, path: String) {
        viewModelScope.launch {
            val footer = try {
                withContext(io) { source.footer(pack, path) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Granger", "Couldn't read what the library holds about the article", e)
                return@launch
            }
            _state.update { if (it.page?.path == path && !footer.isEmpty) it.copy(footer = footer) else it }
        }
    }

    fun openFooter(open: Boolean) = _state.update { it.copy(footerOpen = open && it.footer != null) }

    /** What Back does: see [back]. */
    sealed interface BackStep {
        /** Go back in the WebView's own history. */
        data object InWebView : BackStep

        /** Back from the article the tab opened on, to its topic page (Plan LL2). */
        data object Topic : BackStep

        /** Load the tab's previous page, from its stored back stack. */
        data class Load(val url: String) : BackStep

        /** At the tab's first page: leave the reader. */
        data object Leave : BackStep
    }

    /**
     * Back, from the ← arrow or the system: the WebView's own history while it has one, then the tab's stored back
     * stack (the WebView's history is lost with the reader's destination and with the process), then leaving.
     * [webPrevious] is the URL the WebView would go back to, or null when it can't go back; [webCurrent] is the one it
     * shows. The stored stack steps back with the WebView, except out of a jump within the same page.
     */
    suspend fun back(webCurrent: String?, webPrevious: String?): BackStep {
        // Back from the topic page leaves, as from the article it stands for; back from that article returns to it.
        if (_state.value.topicShown) return BackStep.Leave
        if (webPrevious == null && topicPath != null && page.value?.path == topicPath) {
            _state.update { it.copy(topicShown = true) }
            return BackStep.Topic
        }
        if (webPrevious != null) {
            val samePage = webCurrent != null && ZimUrls.parse(webPrevious)?.path?.let { it == ZimUrls.parse(webCurrent)?.path } == true
            if (!samePage) writeStack { sessions.popPath(tabId) }.await()
            return BackStep.InWebView
        }
        val pack = packId ?: return BackStep.Leave
        val previous = writeStack { sessions.popPath(tabId) }.await() ?: return BackStep.Leave
        return BackStep.Load(ZimUrls.forEntry(pack, previous, null))
    }

    /**
     * Runs a write to the tab's back stack in [appScope], so it finishes when the screen goes, after every write
     * asked for before it: each starts on the caller's (main) thread and queues on [stackWrites] there, in order.
     */
    private fun <T> writeStack(write: suspend () -> T): Deferred<T> =
        appScope.async(start = CoroutineStart.UNDISPATCHED) { stackWrites.withLock { write() } }

    /** The page turned to follow the voice ([State.turnTo]). */
    fun turned() = _state.update { it.copy(turnTo = null) }

    fun savePosition(url: String?, scrollFraction: Float) {
        val pack = packId ?: return
        val zim = url?.let(ZimUrls::parse)?.takeIf { it.packId == pack } ?: return
        appScope.launch { library.savePosition(pack, zim.path, scrollFraction) }
    }

    fun toggleBookmark() {
        val pack = packId ?: return
        val current = page.value ?: return
        val add = !_state.value.bookmarked
        appScope.launch { library.setBookmarked(pack, current.path, current.title, add) }
    }

    // ---- the topic page (Plan LL2) ----

    /** Whether this tab's pack is a Wikipedia, which has topic pages. */
    val isWikipedia: Boolean get() = archive?.metadata?.name?.startsWith(WIKIPEDIA) == true

    /** The article the topic page stands for; Back from it returns to the topic page. */
    private var topicPath: String? = null
    private var topicJob: Job? = null

    private fun showTopicFor(pack: String, path: String) {
        val source = topics ?: return
        topicPath = path
        _state.update { it.copy(topicShown = true, topic = app.granger.topic.Topic(pack, path)) }
        topicJob?.cancel()
        topicJob = viewModelScope.launch {
            source.topic(pack, path).collect { t -> _state.update { if (topicPath == path) it.copy(topic = t) else it } }
        }
    }

    /** Opens or closes Explore connections over the topic page. */
    fun showMap(open: Boolean) = _state.update { it.copy(mapShown = open && it.topic != null) }

    /** Another article's topic, for the map's re-centring; nothing without the feature. */
    fun topicOf(packId: String, path: String): kotlinx.coroutines.flow.Flow<app.granger.topic.Topic> =
        topics?.topic(packId, path) ?: kotlinx.coroutines.flow.emptyFlow()

    /** What stands round a topic, and an article's card, for the quilt. */
    suspend fun around(packId: String, path: String, plates: List<Pair<String, String>>): app.granger.topic.QuiltAround =
        topics?.around(packId, path, plates) ?: app.granger.topic.QuiltAround()

    suspend fun cardOf(packId: String, path: String): app.granger.topic.TopicArticle? = topics?.card(packId, path)

    /** Read the full article: the topic page steps aside; the article is already loaded behind it. */
    fun readFullArticle() = _state.update { it.copy(topicShown = false, chromeVisible = true) }

    /** The ⋯ menu's Topic page: shows the page now shown's topic page (it may not be the one the tab opened on). */
    fun showTopic() {
        val pack = packId ?: return
        val path = page.value?.path ?: return
        if (path == topicPath && _state.value.topic != null) _state.update { it.copy(topicShown = true) } else showTopicFor(pack, path)
    }

    /** A middle tap. Hiding the chrome also closes the find bar and any panel. Errors keep the chrome up. */
    fun toggleChrome() {
        if (_state.value.chromeVisible) searchJob?.cancel()
        _state.update {
            when {
                it.error != null -> it
                it.chromeVisible -> it.copy(chromeVisible = false, findQuery = null, packSearch = null, panel = null)
                else -> it.copy(chromeVisible = true)
            }
        }
    }

    /** The left-edge swipe: always brings the chrome up (the way back in when a page has no plain content to tap). */
    fun showChrome() {
        _state.update { it.copy(chromeVisible = true) }
    }

    /**
     * The screen went away (another screen on top, or the tab left), not a rotation: coming back to this tab shows
     * the chrome again, as opening it does.
     */
    fun onScreenLeft() = showChrome()

    fun updatePrefs(p: ReadingPrefs) {
        if (prefsStore != null) prefsStore.update(p) else localPrefs.value = p.clamped()
    }

    /**
     * Opens [panel] over the page (null closes it), closing find and the pack search. Contents reads the page's
     * sections the first time it opens on a page.
     */
    fun open(panel: Panel?) {
        if (panel != null) searchJob?.cancel()
        _state.update { if (panel == null) it.copy(panel = null) else it.copy(panel = panel, chromeVisible = true, findQuery = null, packSearch = null) }
        if (panel != Panel.CONTENTS) return
        val pack = packId ?: return
        val p = page.value ?: return
        // A textbook's page or contents lists its book (Plan LB3 round 2), read afresh each time: pages read since change it.
        if (TextbookPaths.isTextbookPath(p.path)) {
            viewModelScope.launch {
                val book = runCatching { library.textbookContents(pack, p.path) }.getOrNull()
                if (page.value != p) return@launch
                if (book != null) _state.update { it.copy(book = book) } else loadSections(pack, p)
            }
            return
        }
        loadSections(pack, p)
    }

    private fun loadSections(pack: String, p: Page) {
        if (_state.value.contents != null) return
        val archive = archive ?: return
        viewModelScope.launch {
            val sections = runCatching { sourceFor(pack, p, archive).contents() }.getOrDefault(emptyList())
            if (page.value == p) _state.update { it.copy(contents = sections) }
        }
    }

    /** The URL of a textbook page picked in Contents, to load in the reader; null without a pack. */
    fun bookPageUrl(row: app.granger.core.library.TextbookContentsRow): String? = packId?.let { ZimUrls.forEntry(it, row.path, null) }

    fun startFind() {
        searchJob?.cancel()
        _state.update { it.copy(chromeVisible = true, findQuery = it.findQuery ?: "", packSearch = null, panel = null) }
    }

    fun setFindQuery(query: String) {
        _state.update { if (it.findQuery == null) it else it.copy(findQuery = query) }
    }

    fun endFind() {
        _state.update { it.copy(findQuery = null) }
    }

    /** The pack's main page (not the last-read page), or null when the pack has none. */
    suspend fun homeUrl(): String? {
        val pack = packId ?: return null
        val archive = archive ?: return null
        val main = withContext(io) { archive.mainPath } ?: return null
        return ZimUrls.forEntry(pack, main, null)
    }

    /** A random article of the pack, or null when it has none to pick from. */
    suspend fun randomUrl(): String? {
        val pack = packId ?: return null
        val archive = archive ?: return null
        val path = withContext(io) { archive.randomPath() } ?: return null
        return ZimUrls.forEntry(pack, path, null)
    }

    fun startPackSearch() {
        if (archive == null) return
        _state.update { it.copy(chromeVisible = true, findQuery = null, panel = null, packSearch = it.packSearch ?: PackSearch()) }
    }

    /** Typing: after a short pause, shows title suggestions. A blank query clears the results. */
    fun setPackQuery(query: String) {
        if (_state.value.packSearch == null) return
        searchJob?.cancel()
        _state.update { it.copy(packSearch = PackSearch(query)) }
        val archive = archive ?: return
        if (query.isBlank()) return
        searchJob = viewModelScope.launch {
            delay(SUGGEST_DEBOUNCE_MS)
            val hits = withContext(io) { resolved(archive, archive.suggest(query, SUGGESTION_LIMIT)) }
            setHits(query, hits)
        }
    }

    /** The keyboard's Search action: the suggestions first, then full-text results not already among them. */
    fun submitPackSearch() {
        val query = _state.value.packSearch?.query?.takeIf { it.isNotBlank() } ?: return
        val archive = archive ?: return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val hits = withContext(io) {
                resolved(archive, archive.suggest(query, SUGGESTION_LIMIT) + archive.search(query, FULLTEXT_LIMIT))
            }
            setHits(query, hits)
        }
    }

    /** [hits] with redirects followed, so a result opens its real article; the first hit per path stays. */
    private fun resolved(archive: ZimArchive, hits: List<ZimHit>): List<ZimHit> =
        hits.map { it.copy(path = archive.resolvePath(it.path) ?: it.path) }.distinctBy { it.path }

    private fun setHits(query: String, hits: List<ZimHit>) {
        _state.update {
            if (it.packSearch?.query == query) it.copy(packSearch = PackSearch(query, hits, searched = true)) else it
        }
    }

    fun endPackSearch() {
        searchJob?.cancel()
        _state.update { it.copy(packSearch = null) }
    }

    companion object {
        /** A page's title when it has none of its own: the last part of its path, with spaces for underscores. */
        private fun titleFromPath(path: String) = path.substringAfterLast('/').replace('_', ' ')

        /** How far a scroll down by hand goes before the chrome slides away, and a scroll up before it comes back. */
        const val HIDE_AFTER_DP = 24f

        /** A tab opened this recently (ms) was opened from outside the reader just now: it starts at the topic page. */
        const val FRESH_MS = 10_000L
        private const val WIKIPEDIA = "wikipedia_"
        const val SHOW_AFTER_DP = 48f

        private const val SUGGEST_DEBOUNCE_MS = 200L
        private const val SUGGESTION_LIMIT = 10
        private const val FULLTEXT_LIMIT = 25

        val PACK_UNAVAILABLE = UiText.Res(R.string.reader_pack_unavailable)
        val NO_MAIN_PAGE = UiText.Res(R.string.reader_no_main_page)
        val TAB_GONE = UiText.Res(R.string.reader_tab_gone)
    }
}
