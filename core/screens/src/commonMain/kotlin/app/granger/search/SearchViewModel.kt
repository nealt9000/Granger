package app.granger.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.granger.core.library.BookHit
import app.granger.core.library.BookIndex
import app.granger.core.library.MediaIndex
import app.granger.core.library.MediaResults
import app.granger.core.library.PackSearch
import app.granger.core.library.ReadingSessions
import app.granger.core.library.SearchHit
import app.granger.core.library.TitleSearch
import app.granger.core.text.SpokenTitleMatcher
import app.granger.voiceinput.Dictation
import app.granger.voiceinput.VoiceInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Best matches for a query, in up to two steps ([app.granger.core.research.BestMatches.stream] in the app). */
fun interface BestMatchSearch {
    fun stream(query: String): Flow<app.granger.core.research.BestMatches.Result>

    /** Readies the search (the embedder) before the first query; nothing by default. */
    suspend fun warm() {}
}

/** A single word's dictionary entry ([app.granger.core.research.PassageFinder.entry] in the app), or null. */
fun interface WordEntry { suspend fun entry(word: String): app.granger.core.research.Passage? }

/** The music and audiobooks matching a query ([app.granger.core.library.MediaIndex.search] in the app). */
fun interface MediaSearch { suspend fun search(query: String): MediaResults }

/** Wikipedia online's search for a query (Plan O1 Task 7): its titles, then its full-text hits. */
fun interface OnlineSearch { suspend fun search(query: String): Pair<List<SearchHit>, List<SearchHit>> }

/**
 * A run of results under one heading (Music has three). Each shows its first [preview] rows, and Show all for the rest;
 * [fetch] is how many are asked for, so a group that fills it may have more than Search knows of.
 */
enum class SearchGroup(val preview: Int, val fetch: Int) {
    BEST(3, app.granger.core.research.BestMatches.LIMIT),
    TITLES(8, PackSearch.TITLE_LIMIT),
    ARTISTS(3, MEDIA_FETCH),
    ALBUMS(5, MEDIA_FETCH),
    SONGS(5, MEDIA_FETCH),
    AUDIOBOOKS(5, MEDIA_FETCH),
    FULL_TEXT(8, PackSearch.FULL_TEXT_LIMIT),
    BOOKS(8, BookIndex.LIMIT),
}

private const val MEDIA_FETCH = 25

/** [MediaIndex.search] asked for as many of each kind as Search's groups fetch. */
suspend fun MediaIndex.searchForGroups(query: String): MediaResults = search(
    query,
    artists = SearchGroup.ARTISTS.fetch, albums = SearchGroup.ALBUMS.fetch,
    songs = SearchGroup.SONGS.fetch, audiobooks = SearchGroup.AUDIOBOOKS.fetch,
)

/**
 * Where the search field's text lives, written synchronously on every keystroke: Android keeps it in Compose state
 * (`ComposeSearchFieldText`, so the field never reads a value that lags the keyboard), the iPhone and tests a plain value.
 */
interface SearchFieldText {
    var value: String
}

/** The search field's text as a plain value (the iPhone's field keeps its own and tells the model). */
class PlainSearchFieldText(override var value: String = "") : SearchFieldText

/**
 * Search over titles (books on the shelf among them), then music and audiobooks, then books, then article text (shown
 * as Titles, Articles, Books, Music, Audiobooks). [initialQuery] (for example text selected in the reader, or a
 * recent search) is searched straight away; opening a hit remembers the query and opens a rail tab.
 *
 * Shared with the iPhone since Plan I7 Task 7c (moved from the app; Android's call sites and tests unchanged).
 */
@OptIn(FlowPreview::class)
class SearchViewModel(
    private val search: TitleSearch,
    private val sessions: ReadingSessions,
    initialQuery: String = "",
    private val media: MediaSearch = MediaSearch { MediaResults() },
    /** Voice input (Plan A1); null leaves Search without a mic. */
    voice: VoiceInput? = null,
    /** The library's names, for "Did you mean" after a spoken search ([app.granger.voiceinput.SpokenTitles]). */
    private val spokenNames: Flow<List<String>> = emptyFlow(),
    /** Where the title matcher runs (a few milliseconds over a large library); tests pass their own. */
    private val matching: CoroutineDispatcher = Dispatchers.Default,
    /** Best matches (Plan SQ); null leaves Search without them. */
    private val best: BestMatchSearch? = null,
    /** The Define card's lookup (Plan SQ Task 5.4); null leaves Search without it. */
    private val define: WordEntry? = null,
    /** Wikipedia online's titles and pages for a query (Plan O1 Task 7); null leaves Search to the phone. */
    private val online: OnlineSearch? = null,
    /** Whether Granger can reach the internet (Plan O3's Reach); coming back online searches the query again. */
    private val reachOnline: Flow<Boolean> = emptyFlow(),
    /** Where the field's text is kept; a plain value when null (Android passes its Compose state). */
    fieldText: SearchFieldText? = null,
    /** The packs that would answer a search that found little in what's kept (Plan GX, G23); null names none. */
    private val pointerSource: PackPointerSource? = null,
    /** "Books that match" for a query that asks for a book (GRA-226); null leaves Search without them. */
    private val cardSource: BookCardSource? = null,
) : ViewModel() {
    data class State(
        val query: String = "",
        val titles: List<SearchHit> = emptyList(),
        /** Music and audiobooks, shown after [titles]. */
        val media: MediaResults = MediaResults(),
        /** Full-text hits whose article is not already in [titles]; a snippet without the query in it is dropped. */
        val fullText: List<SearchHit> = emptyList(),
        /** Hits inside books, one per book: its first (best) hit, which says how many places [BookHit.matches]. */
        val books: List<BookHit> = emptyList(),
        val searching: Boolean = false,
        /** Packs whose text isn't searched, only their titles ([TitleSearch.titleOnly]); said under the results. */
        val titleOnly: List<String> = emptyList(),
        /** Recent searches, newest first; shown while the field is empty. */
        val recent: List<String> = emptyList(),
        /** Groups opened with Show all; closed again by a new query. */
        val expanded: Set<SearchGroup> = emptySet(),
        /** Groups whose search returned as many as it was asked for, so more may match than are listed. */
        val capped: Set<SearchGroup> = emptySet(),
        /**
         * After a spoken search, the library name the words most likely meant, when it isn't what was searched
         * (Plan A1: the recognizer misspells names, *the domapada*). Typing clears it.
         */
        val didYouMean: String? = null,
        /** Best matches (Plan SQ): the articles and chapters that best answer the query, each with its passage. */
        val best: List<app.granger.core.research.BestMatches.Match> = emptyList(),
        /** Best matches are being looked for. */
        val bestLoading: Boolean = false,
        /** The words Best matches searched for, bolded in their sentences. */
        val bestWords: List<String> = emptyList(),
        /** A single-word query's dictionary entry, shown as a small Define card (Plan SQ Task 5.4). */
        val define: app.granger.core.research.Passage? = null,
        /** The query reads as medical: the results carry the medical banner (Plan SQ Decision 8). */
        val medical: Boolean = false,
        /** What the results are narrowed to; kept from query to query. */
        val filter: SearchFilter = SearchFilter.ALL,
        /** [didYouMean] came from a typed search that found nothing, not a spoken one. */
        val typedSuggestion: Boolean = false,
        /** Wikipedia online's titles for the query (Plan O1 Task 7), shown under the phone's in Titles. */
        val onlineTitles: List<SearchHit> = emptyList(),
        /** Wikipedia online's full-text hits, shown under the phone's in Articles. */
        val onlinePages: List<SearchHit> = emptyList(),
        /** Packs that would answer the query (Plan GX, G23), when little was found in what's kept; under the results. */
        val pointers: List<PackPointer> = emptyList(),
        /** Books whose introduction matches a query that asks for a book (GRA-226), from their own search. */
        val bookCards: List<BookCard> = emptyList(),
        val bookCardsLoading: Boolean = false,
    ) {
        /** "Books that match" under the filter, without a book already listed under Titles. */
        val bookCardsShown: List<BookCard>
            get() = if (!showing(SearchFilter.BOOKS)) emptyList() else {
                val titled = titles.flatMap { listOf(it) + it.also }.mapTo(HashSet()) { it.packId }
                bookCards.filter { it.shelfId == null || it.shelfId !in titled }
            }

        /** Results found in what's kept: titles, articles and books (Wikipedia online's don't count). */
        val keptResults: Int get() = titles.size + fullText.size + books.size
        /** The phone's titles, in words, so an online hit for an article already listed is dropped (the local copy wins). */
        private val localWords: Set<String>
            get() = (titles.flatMap { listOf(it) + it.also } + fullText).mapTo(HashSet()) { SearchLines.titleKey(it.title) }

        /** Online titles not already listed. */
        val onlineTitlesShown: List<SearchHit>
            get() = localWords.let { seen -> onlineTitles.filter { SearchLines.titleKey(it.title) !in seen } }

        /** Articles: the phone's full-text hits, then Wikipedia online's not already listed above. */
        val articles: List<SearchHit>
            get() {
                val seen = localWords + onlineTitles.map { SearchLines.titleKey(it.title) }
                return fullText + onlinePages.filter { SearchLines.titleKey(it.title) !in seen }
            }

        // By kind is shared (core:screens SearchKinds, Plan I5 Task 2).

        /** The kinds of result the query found, for the filter chips: shown when it found more than one. */
        val kinds: Set<SearchFilter>
            get() = SearchKinds.found(
                titles,
                articleText = fullText.isNotEmpty() || onlineTitles.isNotEmpty() || onlinePages.isNotEmpty(),
                bookText = books.isNotEmpty(),
                media = !media.isEmpty,
                bestArticles = best.any { !it.isBook },
                bestBooks = best.any { it.isBook } || bookCards.isNotEmpty(),
            )

        /** Whether the [filter] shows results of [kind]. */
        fun showing(kind: SearchFilter): Boolean = SearchKinds.showing(filter, kind)

        /** Best matches under the [filter]. */
        val bestFiltered: List<app.granger.core.research.BestMatches.Match>
            get() = SearchKinds.best(filter, best) { it.isBook }

        /**
         * Titles under the [filter]: articles are pack titles, books the shelf's. A row holding both (Pride and Prejudice
         * the article, with the book under it) keeps the part the filter wants, led by it.
         */
        val titlesFiltered: List<SearchHit>
            get() = SearchKinds.titles(filter, titles, onlineTitlesShown)

        private val app.granger.core.research.BestMatches.Match.isBook: Boolean
            get() = passage.kind == app.granger.core.research.SourceKind.BOOK

        /** The search has finished and found nothing at all: the empty state's one plain line shows. */
        val nothingFound: Boolean
            get() = query.isNotBlank() && !searching && !bestLoading && !bookCardsLoading && titles.isEmpty() && media.isEmpty &&
                fullText.isEmpty() && books.isEmpty() && best.isEmpty() && bookCards.isEmpty() && define == null && onlineTitles.isEmpty() && onlinePages.isEmpty()

        /** The keyword groups found nothing (Best matches by meaning may still list something): a typo is likely. */
        val keywordsFoundNothing: Boolean
            get() = query.isNotBlank() && !searching && titles.isEmpty() && media.isEmpty && fullText.isEmpty() && books.isEmpty() &&
                onlineTitles.isEmpty() && onlinePages.isEmpty()

        /** The rows of [group] on screen: its preview, or all of [all] once expanded. */
        fun <T> shown(group: SearchGroup, all: List<T>): List<T> = if (group in expanded) all else all.take(group.preview)
    }

    /** The trimmed query, and how many times [refresh] has asked for it again. */
    private data class Request(val text: String, val generation: Int = 0)

    private val query = MutableStateFlow(Request(initialQuery.trim()))

    /** The running search for titles a slip away ([TitleSearch.nearTitles]); a new query cancels it. */
    private var nearJob: kotlinx.coroutines.Job? = null
    /** Wikipedia online's search for the current query (Plan O1 Task 7). */
    private var onlineJob: kotlinx.coroutines.Job? = null

    /** The running Best matches search; a new query cancels it. */
    private var bestJob: kotlinx.coroutines.Job? = null

    /** The running book card search; a new query cancels it. */
    private var cardJob: kotlinx.coroutines.Job? = null

    /** The running dictionary lookup for the Define card; a new query cancels it. */
    private var defineJob: kotlinx.coroutines.Job? = null

    /** The running music and audiobook search; a new query cancels it. */
    private var mediaJob: kotlinx.coroutines.Job? = null

    /** The running look for packs that would answer (Plan GX, G23); a new query cancels it. */
    private var pointerJob: kotlinx.coroutines.Job? = null
    private val _state = MutableStateFlow(State(query = initialQuery))
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * The search field's text, as Compose state written synchronously on every keystroke. The field must not read its
     * value from a flow: a value that lags a dispatch behind the keyboard is pushed back into the field and scrambles
     * fast typing (seen on the Pixel 6, 2026-10-17).
     */
    private val textHolder: SearchFieldText = (fieldText ?: PlainSearchFieldText()).also { it.value = initialQuery }

    /** The field's text as typed (not trimmed). */
    val searchText: String get() = textHolder.value

    /**
     * The library's names, read from the first spoken search (or typed search that found nothing) on, so they are ready
     * by the time they're wanted. Declared before [init]: its search may ask for them straight away.
     */
    private val names: StateFlow<List<String>> by lazy { spokenNames.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList()) }

    /** The last query that came from the mic: its suggestion is the spoken one, not a typed one. */
    private var lastSpoken: String? = null

    init {
        // The embedder loads while the query is typed, not after it (Plan SQ: 2.6 s on the Pixel 6's first query).
        best?.let { source -> viewModelScope.launch(matching) { source.warm() } }
        viewModelScope.launch(matching) { search.warm() }
        viewModelScope.launch {
            // Local only turned off, or the signal back: the open query gets its online results (O5 Pixel 7 finding).
            var was: Boolean? = null
            reachOnline.distinctUntilChanged().collect { now ->
                if (was == false && now) refresh()
                was = now
            }
        }
        viewModelScope.launch {
            sessions.recentSearches().collect { recent -> _state.update { it.copy(recent = recent) } }
        }
        viewModelScope.launch {
            // The seed query and a refresh are searched at once; anything typed afterwards is debounced.
            var seed = true
            var generation = 0
            var lastText = ""
            query.debounce {
                val wait = if ((seed || it.generation != generation) && it.text.isNotBlank()) 0L else DEBOUNCE_MS
                seed = false
                generation = it.generation
                wait
            }.distinctUntilChanged().collectLatest { request ->
                val q = request.text
                nearJob?.cancel()
                bestJob?.cancel()
                cardJob?.cancel()
                defineJob?.cancel()
                onlineJob?.cancel()
                pointerJob?.cancel()
                mediaJob?.cancel()
                // A refresh keeps the groups opened with Show all.
                val again = q == lastText
                lastText = q
                if (q.isBlank()) {
                    _state.update {
                        it.copy(
                            titles = emptyList(), media = MediaResults(), fullText = emptyList(), books = emptyList(), searching = false,
                            best = emptyList(), bestLoading = false, bestWords = emptyList(), define = null, medical = false,
                            expanded = emptySet(), capped = emptySet(), onlineTitles = emptyList(), onlinePages = emptyList(),
                            pointers = emptyList(), bookCards = emptyList(), bookCardsLoading = false,
                        )
                    }
                    return@collectLatest
                }
                _state.update {
                    it.copy(
                        searching = true, expanded = if (again) it.expanded else emptySet(), capped = emptySet(),
                        medical = looksMedical(q),
                        // A typed suggestion belongs to the query it was made for.
                        didYouMean = if (it.typedSuggestion) null else it.didYouMean, typedSuggestion = false,
                        define = if (again) it.define else null,
                    )
                }
                // Wikipedia online (Plan O1 Task 7): asked beside the phone's search, never waited for. No signal or
                // Local only answers nothing, and nothing is said (O3 adds its line).
                if (!again) _state.update {
                    it.copy(onlineTitles = emptyList(), onlinePages = emptyList(), pointers = emptyList(), bookCards = emptyList())
                }
                _state.update { it.copy(bookCardsLoading = false) }
                online?.let { source ->
                    onlineJob = viewModelScope.launch {
                        val found = try { source.search(q) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                        if (found != null && query.value.text == q) _state.update { it.copy(onlineTitles = found.first, onlinePages = found.second) }
                    }
                }
                // A single word may have a dictionary entry: a small Define card above the results (Plan SQ Task 5.4).
                define?.takeIf { isOneWord(q) }?.let { lookup ->
                    defineJob = viewModelScope.launch {
                        val entry = try {
                            withContext(matching) { lookup.entry(q) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null
                        }
                        if (query.value.text == q) _state.update { it.copy(define = entry) }
                    }
                }
                // Best matches search by meaning too: they wait for a longer pause than the keystroke debounce, unless the
                // query was submitted (a refresh), and the next query cancels them.
                best?.let { source ->
                    val submitted = request.generation > 0
                    bestJob = viewModelScope.launch {
                        if (!submitted) kotlinx.coroutines.delay(BEST_PAUSE_MS)
                        _state.update { it.copy(bestLoading = true) }
                        try {
                            // The meaning hits first, then the merged ranking (Plan SQ: ~1.7 s and ~3.5 s on the Pixel 6).
                            source.stream(q).collect { found ->
                                if (query.value.text == q) _state.update { it.copy(best = found.matches, bestLoading = !found.final, bestWords = found.keywords) }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (query.value.text == q) _state.update { it.copy(bestLoading = false) }
                        }
                    }
                }
                // Books that match (GRA-226): their own search, after the same pause as Best matches.
                cardSource?.takeIf { BookCue.asks(q) }?.let { source ->
                    val submitted = request.generation > 0
                    cardJob = viewModelScope.launch {
                        if (!submitted) kotlinx.coroutines.delay(BEST_PAUSE_MS)
                        _state.update { it.copy(bookCardsLoading = true) }
                        val found = try {
                            source.cards(q)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            emptyList()
                        }
                        if (query.value.text == q) _state.update { it.copy(bookCards = found, bookCardsLoading = false) }
                    }
                }
                // Each group's results land with its cap, so its Show all label is right from the first frame.
                val titles = search.titles(q)
                _state.update {
                    it.copy(titles = titles.hits, capped = it.capped.cap(SearchGroup.TITLES, titles.hits.size, titles.more))
                }
                // Titles a slip away (Plan SQ: typos) take longer: they arrive beside the other groups, placed after the
                // ranked titles. The next query cancels them.
                nearJob = viewModelScope.launch {
                    val found = try {
                        search.nearTitles(q, titles.hits)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        emptyList()
                    }
                    if (found.isNotEmpty() && query.value.text == q) _state.update { it.copy(titles = titles.withNear(found)) }
                }
                // The media index is in memory and quick, but on a cold start or after a library change it may still be
                // building: books and articles go on beside it, and a failure there must not cost them (GRA-151).
                val mediaSearch = viewModelScope.launch {
                    val found = try {
                        media.search(q)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MediaResults()
                    }
                    if (query.value.text == q) _state.update {
                        val capped = it.capped.cap(SearchGroup.ARTISTS, found.artists.size).cap(SearchGroup.ALBUMS, found.albums.size)
                            .cap(SearchGroup.SONGS, found.songs.size).cap(SearchGroup.AUDIOBOOKS, found.audiobooks.size)
                        it.copy(media = found, capped = capped)
                    }
                }
                mediaJob = mediaSearch
                // Books come before article text: the book index answers in a moment, full text over big packs may not.
                // One row per book (Plan U3b Decision 10); the search's cap counts its hits, as it stopped on those.
                val books = search.books(q)
                _state.update {
                    it.copy(books = books.distinctBy { hit -> hit.bookId }, capped = it.capped.cap(SearchGroup.BOOKS, books.size))
                }
                val shown = titles.hits.map { it.packId to it.path }.toSet()
                // Counted before the titles are taken out: the search stopped at its limit either way.
                val allText = search.fullText(q)
                val titleOnly = search.titleOnly()
                // A book pack's text hit is its book (Plan KB2 Task 4.5): it joins the books, after the book index's own
                // hits and once, opening the book where the reader left it.
                val (bookText, articleText) = allText.filterNot { hit -> (hit.packId to hit.path) in shown }
                    .partition { hit -> app.granger.core.library.BookIds.isBook(hit.packId) }
                _state.update {
                    it.copy(
                        fullText = articleText
                            .map { hit -> hit.copy(snippet = hit.snippet?.takeIf { s -> SearchLines.snippetMatches(s, q) }) },
                        books = (it.books + bookText.map { hit -> SearchLines.bookHitOf(hit, q) }).distinctBy { hit -> hit.bookId },
                        titleOnly = titleOnly,
                        capped = it.capped.cap(SearchGroup.FULL_TEXT, allText.size),
                    )
                }
                // Not finished, and never "nothing found", until the music and audiobooks have answered too.
                mediaSearch.join()
                _state.update { it.copy(searching = false) }
                // Little found in what's kept: the packs that would answer it (Plan GX, G23), once Wikipedia online has
                // answered too, so its best title can name the topic.
                pointerSource?.let { source ->
                    if (PackPointers.little(_state.value.keptResults)) {
                        val online = onlineJob
                        pointerJob = viewModelScope.launch {
                            online?.join()
                            val found = try {
                                source.pointers(q, _state.value.onlineTitles.firstOrNull())
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                emptyList()
                            }
                            if (query.value.text == q) _state.update { it.copy(pointers = found) }
                        }
                    } else {
                        _state.update { it.copy(pointers = emptyList()) }
                    }
                }
                // Typed and found nothing by its words: the library name it most likely meant, offered, never applied
                // (Plan SQ Task 4.5). A spoken search has its own suggestion.
                if (_state.value.keywordsFoundNothing && _state.value.didYouMean == null) suggestTyped(q)
            }
        }
    }

    /** ✕ on a pointer (Plan GX, G23): gone, and never named again. */
    fun dismissPointer(pointer: PackPointer) {
        pointerSource?.dismiss(pointer)
        _state.update { it.copy(pointers = it.pointers - pointer) }
    }

    /** Keep on a pointer: the pack is queued, and the pointer goes. */
    fun keepPointer(pointer: PackPointer) {
        val source = pointerSource ?: return
        _state.update { it.copy(pointers = it.pointers - pointer) }
        viewModelScope.launch { source.keep(pointer) }
    }

    /** Download on a book card: queued, and the row says so. */
    fun keepBook(card: BookCard) {
        val source = cardSource ?: return
        viewModelScope.launch {
            if (source.keep(card)) _state.update { s -> s.copy(bookCards = s.bookCards.map { if (it.bookId == card.bookId) it.copy(coming = true) else it }) }
        }
    }

    /** Remembers the query, opens the card's book (on the phone, so [BookCard.shelfId] is set) and returns its tab id. */
    suspend fun openCard(card: BookCard): Long {
        sessions.recordSearch(query.value.text)
        return sessions.openTab(checkNotNull(card.shelfId), "", card.title)
    }

    private suspend fun suggestTyped(q: String) {
        if (q == lastSpoken) return
        val library = withTimeoutOrNull(NAMES_WAIT_MS) { names.first { it.isNotEmpty() } } ?: names.value
        val match = withContext(matching) { SpokenTitleMatcher.best(q, library) } ?: return
        if (SpokenTitleMatcher.normalize(match.name) == SpokenTitleMatcher.normalize(q)) return
        if (query.value.text == q) _state.update { it.copy(didYouMean = match.name, typedSuggestion = true) }
    }

    /** Narrows the results to [filter] (All shows everything again). */
    fun setFilter(filter: SearchFilter) {
        _state.update { it.copy(filter = filter) }
    }

    fun onQueryChange(text: String) {
        setQuery(text)
        _state.update { it.copy(didYouMean = null) }
    }

    private fun setQuery(text: String) {
        textHolder.value = text
        query.update { it.copy(text = text.trim()) }
        _state.update { it.copy(query = text) }
    }

    /** Speaking a search (Plan A1): null when there's no mic. The words fill the field as they come. */
    val dictation: Dictation? = voice?.let { Dictation(it, viewModelScope) }

    /** Whether the mic shows: voice input is set up and the phone can listen in the app's language now. */
    val micShown: StateFlow<Boolean> = voice?.status?.map { it.micShown }?.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
        ?: MutableStateFlow(false)


    /** The mic: listens, fills the field as the words come, then searches at once and offers "Did you mean". */
    fun speak() {
        val dictation = dictation ?: return
        names.value // starts reading the library's names
        _state.update { it.copy(didYouMean = null) }
        dictation.start(onText = ::setQuery) { heard ->
            lastSpoken = heard.trim()
            setQuery(heard)
            refresh()
            viewModelScope.launch { suggest(heard) }
        }
    }

    private suspend fun suggest(heard: String) {
        val library = withTimeoutOrNull(NAMES_WAIT_MS) { names.first { it.isNotEmpty() } } ?: names.value
        val match = withContext(matching) { SpokenTitleMatcher.best(heard, library) } ?: return
        val said = SpokenTitleMatcher.stripVerb(SpokenTitleMatcher.normalize(heard))
        if (SpokenTitleMatcher.normalize(match.name) == said) return
        // Only if the field still holds what was heard: typing since then has moved on.
        if (searchText == heard) _state.update { it.copy(didYouMean = match.name) }
    }

    /** "Did you mean …?" tapped: searches that name instead. */
    fun acceptSuggestion() {
        val name = state.value.didYouMean ?: return
        onQueryChange(name)
        refresh()
    }

    /**
     * Searches the current query again: on submit, and when Search is shown again. Results are otherwise kept for an
     * unchanged query, so coming Back from a book opened (and so indexed) since would show the old ones.
     */
    fun refresh() {
        if (query.value.text.isNotBlank()) query.update { it.copy(generation = it.generation + 1) }
    }

    private var shown = false

    /** Search is on screen (resumed); every time after the first, the query is searched again ([refresh]). */
    fun onShown() {
        if (shown) refresh() else shown = true
    }

    /** Show all, or Show fewer, for [group]. */
    fun toggle(group: SearchGroup) {
        _state.update { it.copy(expanded = if (group in it.expanded) it.expanded - group else it.expanded + group) }
    }

    /** Remembers the current query as a recent search; called when a music or audiobook result is opened or played. */
    suspend fun recordSearch() {
        sessions.recordSearch(query.value.text)
    }

    /** Remembers the current query as a recent search, opens the hit in a new rail tab and returns its id. */
    suspend fun open(hit: SearchHit): Long {
        sessions.recordSearch(query.value.text)
        return sessions.openTab(hit.packId, hit.path, hit.title)
    }

    /**
     * Remembers the current query, opens (or reuses) the book's tab and returns its id; the place to open at is the hit's
     * (Android's `openBook` adds it).
     */
    suspend fun openBookTab(hit: BookHit): Long {
        sessions.recordSearch(query.value.text)
        return sessions.openTab(hit.bookId, "", hit.bookTitle)
    }

    /** These groups, with [group] added when its [count] reaches its fetch or its search said it had [more]. */
    private fun Set<SearchGroup>.cap(group: SearchGroup, count: Int, more: Boolean = false) =
        if (more || count >= group.fetch) this + group else this

    companion object {
        /** One word of at least two letters: a query the Define card looks up (shared: [SearchDefine.isOneWord]). */
        fun isOneWord(q: String): Boolean = SearchDefine.isOneWord(q)

        /** A medical query, by the same lexicons Ask used (Plan SQ Decision 8). */
        fun looksMedical(q: String): Boolean =
            app.granger.core.research.Medical.looksMedical(q) || app.granger.core.research.PersonalMedical.strong(q)

        const val DEBOUNCE_MS = 250L
        /** How much longer than [DEBOUNCE_MS] typing must pause before Best matches are looked for (Plan SQ Decision 5). */
        const val BEST_PAUSE_MS = 350L
        /** How long "Did you mean" waits for the library's names on the very first spoken search. */
        const val NAMES_WAIT_MS = 2_000L
    }
}
