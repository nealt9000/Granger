package app.granger.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.granger.audiobooks.AUDIOBOOKS_TYPE_ID
import app.granger.core.library.AudioShelves
import app.granger.core.library.CollectionRow
import app.granger.core.library.Library
import app.granger.core.library.Shelf
import app.granger.core.library.Shelves
import app.granger.music.MUSIC_TYPE_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import app.granger.core.library.Filing
import app.granger.core.library.bookSource
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch

/**
 * An archive source the empty Music and Audiobooks screens (and an empty Listen) link to. The three archive.org links are its texts,
 * spoken-word and music views. [titleKey] names it (Android: `title`).
 */
enum class SourceLink(val titleKey: String) {
    GRANGER("library_link_granger"), KIWIX("library_link_kiwix"),
    ARCHIVE_ORG("library_link_archive"), LIBRIVOX("library_link_librivox"),
    ARCHIVE_ORG_SPOKEN("library_link_archive"), ARCHIVE_ORG_MUSIC("library_link_archive"),
}

/**
 * One Library row: a kind of thing the phone holds, opening to its collections (Plan U3b Decision 4). [mediaTypeId] is
 * the media type its collections are filed under; [id] keeps its collapsed state.
 */
data class KindRow(val id: String, val title: app.granger.UiText, val mediaTypeId: String, val collections: List<CollectionRow>) {
    /** Every collection here, each folder followed by its children. */
    val allCollections: List<CollectionRow> get() = collections.flatMap { it.withChildren }
}

/**
 * The Library: the books the phone holds, by kind. [manifests] are the Kiwix book packs' manifests by their collection's
 * default key, for the rows' noun and provider (Plan KB2 Task 4.2).
 */
data class LibraryUi(
    val kinds: List<KindRow>,
    val emptyLibrary: Boolean,
    val manifests: Map<String, app.granger.core.library.ManifestCollection> = emptyMap(),
    /** Each Kiwix book pack collection's provider by default key, from the catalog (Plan KB2): when its manifest names none. */
    val providers: Map<String, String> = emptyMap(),
    /** The reading shelf (Plan O4 Task 5): reading now and finished. */
    val shelf: ReadingShelfUi = ReadingShelfUi(emptyList(), emptyList()),
    /** Plan BK: each book pack collection's catalog title by default key, for one made by a book kept without its pack. */
    val titles: Map<String, String> = emptyMap(),
    /** Library's shelves (Plan LB): every shelf in the website's order with its count; empty without a catalog. */
    val shelves: List<ShelfCard> = emptyList(),
    /** On this phone (Plan LB2): what's kept here, shelf by shelf, then Your files. */
    val onPhone: OnThisPhoneUi = OnThisPhoneUi(),
    /** Continue (Plan LB2 call 4): books and pack pages, most recent first. */
    val continuing: List<ContinueItem> = emptyList(),
    /** The side Library shows (call 1): the last one chosen, else On this phone when anything is here. */
    val side: LibrarySide = LibrarySide.ON_PHONE,
) {
    /** [row]'s name as shown: a collection still named by its pack's ZIM name (no pack here) takes the catalog's title. */
    fun nameOf(row: CollectionRow, shown: String): String {
        val key = row.collection.defaultKey ?: return shown
        return titles[key]?.takeIf { Filing.isKiwixBooksCollection(key) && row.collection.name == key.substringAfter("kiwixbooks-") } ?: shown
    }
}

const val BOOKS_KIND = "books"

/**
 * The Library's rows (Plan U3c Decision 2: the Library is books), each only when it holds something. Literature's
 * collections that hold a book are Books (Granger Classics, My books, Archive.org texts, imports, and the user's own);
 * any other media type with books in it (Video, one the user made) comes after, in its own order. Packs and maps are
 * Browse's ([app.granger.browse.browseSections]), so the Kiwix folder and a collection holding only packs aren't
 * here; a collection holding both stays. Music and Audiobooks are Listen's ([listenKinds], Plan U2 Decision 4). No
 * schema change: the media types stay as they are.
 */
fun libraryKinds(shelves: List<Shelf>): List<KindRow> {
    // The user's own stay while emptied or holding only packs (GRA-242): the row is where they're deleted from.
    fun Shelf.bookCollections() = collections.filter { row -> row.collection.userCreated || row.withChildren.any { it.books.isNotEmpty() } }
    val literature = shelves.firstOrNull { it.mediaType.id == LITERATURE }
    val rest = shelves.filter { it.mediaType.id != LITERATURE && it.mediaType.id !in AUDIO_TYPE_IDS }
    return (
        listOfNotNull(literature?.let { KindRow(BOOKS_KIND, app.granger.UiText.Res("library_books"), LITERATURE, it.bookCollections()) }) +
            rest.map { KindRow(it.mediaType.id, it.mediaType.shownName(), it.mediaType.id, it.bookCollections()) }
        ).filter { it.collections.isNotEmpty() }
}

/**
 * Listen's shelves (Plan U2 Decisions 4 and 7): Music, then Audiobooks, each only when it holds something that plays
 * ([AudioShelves]: an audiobook that's missing or won't open doesn't make a shelf). Podcasts join them once
 * they exist.
 */
fun listenKinds(shelves: List<Shelf>): List<KindRow> {
    val byId = shelves.associateBy { it.mediaType.id }
    val audio = AudioShelves.of(shelves)
    val held = mapOf(MUSIC_TYPE_ID to audio.music, AUDIOBOOKS_TYPE_ID to audio.audiobooks)
    // With nothing that plays, the user's own collections still show (GRA-242), so they can be deleted.
    return AUDIO_TYPE_IDS
        .mapNotNull { id ->
            byId[id]?.let { shelf ->
                val rows = if (held[id] == true) shelf.collections else shelf.collections.filter { it.collection.userCreated }
                KindRow(id, shelf.mediaType.shownName(), id, rows)
            }
        }
        .filter { it.collections.isNotEmpty() }
}

private const val LITERATURE = "literature"

/** The media types Listen holds rather than the Library, in Listen's order. */
private val AUDIO_TYPE_IDS = listOf(MUSIC_TYPE_ID, AUDIOBOOKS_TYPE_ID)

/**
 * The Library tab's model (shared since Plan I5 Task 2). Android's `LibraryViewModel` is a thin subclass that imports
 * content URIs through its `ImportRunner`.
 */
open class LibraryModel(
    private val shelves: Shelves,
    private val library: Library,
    private val importer: FileImports,
    private val appScope: CoroutineScope,
    /** What a Kiwix book pack's manifest says of its collection; read off the main thread. */
    private val manifestOf: (app.granger.core.library.Pack) -> app.granger.core.library.ManifestCollection? = ::manifestCollectionOf,
    private val io: kotlinx.coroutines.CoroutineDispatcher = app.granger.screens.ioDispatcher,
    /** Where a book pack's provider comes from when its manifest names none (Plan KB2); null leaves it out. */
    private val catalog: app.granger.core.catalog.CatalogSource? = null,
    /** The books and their positions, for the reading shelf (Plan O4 Task 5); null leaves it out. */
    private val bookshelf: app.granger.core.library.Bookshelf? = null,
    /** The library's knowledge languages, main first (Plan L3): the shelves count their packs (Plan LB). */
    private val knowledge: kotlinx.coroutines.flow.Flow<List<String>> = kotlinx.coroutines.flow.flowOf(listOf(app.granger.core.catalog.ENGLISH)),
    /** History, newest first, for Continue's pack pages (Plan LB2); empty leaves them out. */
    private val history: kotlinx.coroutines.flow.Flow<List<app.granger.core.library.HistoryEntry>> = kotlinx.coroutines.flow.flowOf(emptyList()),
    /** The articles kept on the phone, for On this phone (Plan LB2). */
    private val kept: kotlinx.coroutines.flow.Flow<List<app.granger.core.library.KeptArticle>> = kotlinx.coroutines.flow.flowOf(emptyList()),
    /** Which side Library was last on (Plan LB2 call 1). */
    private val sidePrefs: LibrarySidePrefs = MemoryLibrarySidePrefs(),
) : ViewModel() {
    private val _notice = MutableStateFlow<app.granger.UiText?>(null)

    /** What the last import did, shown once as a snackbar. */
    val notice: StateFlow<app.granger.UiText?> = _notice

    fun dismissNotice() {
        _notice.value = null
    }

    /** Imports the chosen files one by one. Runs in the app scope so leaving the screen doesn't stop it. */
    fun importFiles(files: List<PickedFile>) {
        if (files.isEmpty()) return
        appScope.launch {
            _notice.value = importer.importAll(files).text()
        }
    }

    private val chosenSide = MutableStateFlow(sidePrefs.side)

    /** Library's side switch (Plan LB2): remembered for the next open (call 1). */
    fun setSide(side: LibrarySide) {
        sidePrefs.side = side
        chosenSide.value = side
    }

    private val catalogNow = (catalog?.state ?: kotlinx.coroutines.flow.flowOf(null)).map { it?.catalog }.distinctUntilChanged()

    /** Each OK pack's main page, read once per pack (opening an archive reads its file), for Continue to leave out. */
    private val mainPaths = HashMap<String, String?>()

    private fun mainPathOf(packId: String): String? = mainPaths.getOrPut(packId) { runCatching { library.archive(packId)?.mainPath }.getOrNull() }

    /** Continue's pack pages (Plan LB2 call 4): one per pack, newest first. */
    private val pages = kotlinx.coroutines.flow.combine(history, library.packs) { h, packs ->
        val ok = packs.filter { it.status == app.granger.core.library.PackStatus.OK }
        val mains = ok.filter { p -> h.any { it.packId == p.id } }.mapNotNull { p -> mainPathOf(p.id)?.let { p.id to it } }.toMap()
        OnThisPhone.pages(h, packs, mains)
    }.flowOn(io).onStart { emit(emptyList()) }
        // One reader of the main pages: Continue and On this phone share it.
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    private fun continuing() = (
        bookshelf?.let { b -> kotlinx.coroutines.flow.combine(b.books, b.positions, pages) { books, positions, p -> OnThisPhone.continuing(books, positions, p) } }
            ?: pages.map { OnThisPhone.continuing(emptyList(), emptyMap(), it) }
        ).distinctUntilChanged()

    /** On this phone (Plan LB2): packs, books by collection and kept articles, filed to shelves off the main thread. */
    private fun onPhone() = kotlinx.coroutines.flow.combine(catalogNow, library.packs, shelves.shelves, kept, pages) { c, packs, all, k, p ->
        val books = libraryKinds(all).firstOrNull { it.id == BOOKS_KIND }?.allCollections.orEmpty()
        OnThisPhone.of(c, packs, books, k, p)
    }.flowOn(io)

    private val base = kotlinx.coroutines.flow.combine(shelves.shelves, manifests(), providers(), reading(), shelfCards()) { shelves, manifests, providers, shelf, cards ->
        // Empty means no books: packs alone fill Browse, and music alone fills Listen.
        libraryKinds(shelves).let {
            LibraryUi(it, emptyLibrary = it.none { kind -> kind.allCollections.any { row -> row.books.isNotEmpty() } }, manifests = manifests, providers = providers.first, shelf = shelf, titles = providers.second, shelves = cards)
        }
    }

    /** Null until the first load finishes. */
    val ui: StateFlow<LibraryUi?> = kotlinx.coroutines.flow.combine(base, onPhone(), continuing(), chosenSide) { ui, phone, cont, chosen ->
        val side = chosen ?: if (phone.isEmpty && cont.isEmpty()) LibrarySide.GET_MORE else LibrarySide.ON_PHONE
        ui.copy(
            onPhone = phone, continuing = cont, side = side,
            shelves = ui.shelves.map { it.copy(here = phone.here(it.shelf.id)) },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Library's shelves with their counts (Plan LB), worked out off the main thread whenever the catalog or languages change. */
    private fun shelfCards() = kotlinx.coroutines.flow.combine(
        catalogNow,
        knowledge.distinctUntilChanged(),
    ) { c, langs -> if (c == null) emptyList() else LibraryShelves.cards(c, langs) }
        .flowOn(io)
        .onStart { emit(emptyList()) }

    private fun reading() = bookshelf?.let { b -> kotlinx.coroutines.flow.combine(b.books, b.positions) { books, positions -> ReadingShelf.of(books, positions) } }
        ?: kotlinx.coroutines.flow.flowOf(ReadingShelfUi(emptyList(), emptyList()))

    /** The catalog's book pack providers by their collections' default key (Plan KB2): `kiwixbooks-<ZIM name>`. */
    private fun providers() = (catalog?.state ?: kotlinx.coroutines.flow.flowOf(null))
        .map { state -> bookPackProviders(state?.catalog) to bookPackTitles(state?.catalog) }
        .distinctUntilChanged()

    /** The manifests of the Kiwix book packs on the phone, by their collection's default key. */
    private fun manifests() = library.packs
        .map { packs -> packs.filter { it.bookSource == app.granger.core.library.BookOrigin.KIWIX } }
        .distinctUntilChanged()
        .map { packs -> packs.mapNotNull { pack -> manifestOf(pack)?.let { Filing.defaultKey(pack) to it } }.toMap() }
        .flowOn(io)
        .onStart { emit(emptyMap()) }

    /** Deletes a collection the user made; what it held goes back to its usual collection, files and all. */
    fun deleteCollection(id: String) {
        appScope.launch { shelves.deleteCollection(id) }
    }

    /** Re-scan pack folders; called whenever the screen resumes (an SD card may have come back). */
    fun refresh() {
        viewModelScope.launch { library.refresh() }
    }
}

/** Plan BK: the catalog's title of each Kiwix book pack, by its collection's default key (`kiwixbooks-<ZIM name>`). */
fun bookPackTitles(catalog: app.granger.core.catalog.Catalog?): Map<String, String> =
    catalog?.packs.orEmpty().filter { it.isBookPack && it.zimName.isNotBlank() && it.title.isNotBlank() }
        .associate { Filing.kiwixBooksKey(it.zimName) to it.title }

/**
 * The catalog's provider of each Kiwix book pack (Plan KB2), by its collection's default key (`kiwixbooks-<ZIM name>`):
 * what a collection says when its manifest names no one (nautilus packs: "From Kiwix · Prunelle").
 */
fun bookPackProviders(catalog: app.granger.core.catalog.Catalog?): Map<String, String> =
    catalog?.packs.orEmpty().filter { it.isBookPack && it.provider.isNotBlank() && it.zimName.isNotBlank() }
        .associate { Filing.kiwixBooksKey(it.zimName) to it.provider }
