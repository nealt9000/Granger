package app.granger.sources

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.granger.UiText
import app.granger.core.catalog.BookEntry
import app.granger.core.catalog.CatalogError
import app.granger.core.catalog.CatalogItem
import app.granger.core.catalog.CatalogSource
import app.granger.core.catalog.CatalogState
import app.granger.core.catalog.ModelEntry
import app.granger.core.catalog.ModelRole
import app.granger.core.catalog.PackEntry
import app.granger.core.catalog.VoiceEntry
import app.granger.core.catalog.downloadBytes
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.DownloadVolume
import app.granger.core.downloads.DownloadVolumes
import app.granger.core.downloads.Downloads
import app.granger.core.downloads.EnqueueResult
import app.granger.core.downloads.ItemKind
import app.granger.core.downloads.SidecarKind
import app.granger.core.downloads.isActive
import app.granger.core.library.Book
import app.granger.core.library.BookIds
import app.granger.core.library.BookOrigin
import app.granger.core.library.GutenbergNames
import app.granger.core.library.Library
import app.granger.core.library.Pack
import app.granger.core.library.isBookPack
import app.granger.library.shelf.sortedByShelfKey
import app.granger.screens.bytesText
import app.granger.screens.ioDispatcher
import app.granger.screens.phoneLanguage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Shared since Plan I4b Task 6: Get more's model for both phones. Android builds it through the app's
// `SourceViewModel(…, bookshelf, volumes, …, tier, …)` factory (SourceViewModels.kt), which supplies the Android-only
// collaborators below; the iPhone calls this constructor directly.

data class VolumeRow(
    val path: String,
    val label: String,
    val removable: Boolean,
    val freeBytes: Long,
    val totalBytes: Long,
    val grangerBytes: Long,
    /** Bytes still to download onto this volume. */
    val queuedBytes: Long,
)

data class ItemRow(
    val id: String,
    val title: String,
    val details: UiText,
    /** What the entry is, from the catalog; blank when it has none. */
    val description: UiText,
    val sizeBytes: Long,
    val status: ItemStatus,
    /** The library pack this entry is installed as, if any: Open opens it (Plan U3b Decision 3). */
    val packId: String?,
    /** How Ask can search this pack; null for anything else, and for maps. */
    val ask: AskReach? = null,
    /** The pack's flavours, when it has more than one (Plan KB Decision 8); the [id] is the chosen one's. */
    val flavours: List<FlavourChoice> = emptyList(),
    /** Get fetches another flavour than the one on the phone: the action reads Switch. */
    val switches: Boolean = false,
    /** The full licence, for the row's details (its short name is in [details]); blank for anything but a pack. */
    val license: String = "",
    /** A folded family's row (Plan KB Decision 10): the family it opens, its packs A–Z. */
    val opensFamily: String? = null,
    /** A folded family's row: its name as shown ([title] is its English name, which sorts and searches). */
    val familyLabel: UiText? = null,
    /** The set a set's row is of (Plan WF Decision 3); null for any other row. */
    val setId: String? = null,
    /** A set's row: How much, smallest first; the [id] is the chosen slice's chosen pictures. */
    val slices: List<SliceChoice> = emptyList(),
    /** A set's row: the pictures choices for the chosen slice. */
    val pictures: List<PictureChoice> = emptyList(),
    /** A set's chosen slice is inside a bigger one on the phone: "Inside your Top 1 million", with no Get. */
    val insideOf: UiText? = null,
    /** A set's Switch, between flavours of one slice: what goes and what comes. */
    val switchFrom: FlavourChoice? = null,
    val switchTo: FlavourChoice? = null,
    /** A set's row: the subjects list it opens with Add a subject ("subjects:wikipedia_en:wikipedia_en_top"). */
    val subjects: String? = null,
    /** A subject's line (Plan WF Decision 4): "Adds about 69,600 articles to your Best 50,000 (95% new)". */
    val adds: UiText? = null,
    /** The subject is inside the Wikipedia on the phone: Get is quiet. */
    val covered: Boolean = false,
    /** The pack on Kiwix's online library, for Preview before Get; null for anything Kiwix doesn't host. */
    val previewUrl: String? = null,
    /** The shelf book this entry is installed as (a Granger book): Open reads it (Plan KB2 Task 4.3). */
    val bookId: String? = null,
    /** A folded row on Get more → Books (Project Gutenberg's subjects): the source screen it opens (Plan KB2 Task 4.1). */
    val opensScope: CatalogScope? = null,
    /** The row's one meta line on Get more → Books: "65 MB · From Kiwix · irp.fas.org"; null elsewhere. */
    val meta: UiText? = null,
    /** A catalog book set's row on Get more → Books (Plan KB2 Task 3.2): the set whose screen it opens. */
    val opensSet: String? = null,
) {
    /** Whether Open has something to open: an installed pack or book. */
    val opens: Boolean get() = packId != null || bookId != null
}

/** What a Remove dialog says goes with the file (Plan KB2 Task 4.2). */
/** [bodyKey] names the dialog's words (Android's `body` resolves it). */
enum class RemoveKind(val bodyKey: String) {
    /** A model or a voice: just the file. */
    FILE("sources_remove_body"),
    /** A book: its place, bookmarks and highlights are kept. */
    BOOK("sources_remove_book_body"),
    /** A web pack: the bookmarks and places saved in it go too. */
    WEB_PACK("sources_remove_pack_body"),
    /** A book pack: its books go, their places, bookmarks and highlights are kept. */
    BOOK_PACK("sources_remove_book_pack_body"),
    DOCUMENT_PACK("sources_remove_document_pack_body"),
}

/**
 * One slice of a set's row: "Best 50,000 articles · 7.0 GB" for the chosen pictures; [note] when it doesn't offer them
 * ("With pictures only"); [inside] when a bigger slice on the phone holds it.
 */
data class SliceChoice(
    val zimName: String,
    val label: String,
    val sizeBytes: Long,
    val chosen: Boolean,
    val installed: Boolean = false,
    val inside: UiText? = null,
    val note: UiText? = null,
)

/** One pictures choice of a set's row; one the chosen slice doesn't offer is not [enabled], with its [reason]. */
data class PictureChoice(val flavour: String, val label: UiText, val chosen: Boolean, val enabled: Boolean = true, val reason: UiText? = null)

/** One flavour of a pack's row: "With pictures · 6.9 GB"; [installed] when it is the one on the phone. */
data class FlavourChoice(val id: String, val label: UiText, val sizeBytes: Long, val chosen: Boolean, val installed: Boolean = false)

/**
 * A Get that asks first (Plan KB Decision 9): [title] is [sizeBytes], [freeBytes] free on [volumeLabel] (null when no
 * volume is known: "this phone"); [smaller] is the pack's next smaller flavour, offered instead, when it has one.
 */
data class SizeCheck(
    val itemId: String,
    val title: String,
    val sizeBytes: Long,
    val freeBytes: Long,
    val volumeLabel: String?,
    val smaller: FlavourChoice? = null,
)

/** What a folded section's rows are, for its "Show all 40 books" and "Show fewer books". */
enum class SectionNoun { PACKS, BOOKS }

/**
 * A heading and the rows shown under it. A [foldable] section shows its first [SourceViewModel.FOLDED_ROWS] rows until
 * Show all; [total] counts all of them, which are [noun] ("Show all 40 books"). [title] is the section's key: a catalog
 * category, or one of [SourceViewModel]'s own; [heading] is what it says.
 */
data class Section(
    val title: String,
    val rows: List<ItemRow>,
    val total: Int = rows.size,
    val foldable: Boolean = false,
    val noun: SectionNoun = SectionNoun.PACKS,
    val heading: UiText = UiText.Raw(title),
)

/**
 * A preset's items counted by kind, with their size: [packs], [books] and [others] (models and voices). [onPhone] are
 * installed, [downloading] queued or downloading; [remainingCount] of [remainingBytes] are what Get all would queue.
 */
data class PresetRow(
    val id: String,
    val title: String,
    val itemCount: Int,
    val remainingCount: Int,
    val remainingBytes: Long,
    val packs: Int = 0,
    val books: Int = 0,
    val others: Int = 0,
    val totalBytes: Long = 0,
    val onPhone: Int = 0,
    val downloading: Int = 0,
    /** On the phone in an older version than the catalog's: not "to get". */
    val updates: Int = 0,
    /** The collection preset this row is a volume of (classics volumes spec), shown under it; blank for a collection. */
    val setOf: String = "",
    /** How many volumes this collection has, where they aren't listed under it (Books by kind); 0 where they are. */
    val volumes: Int = 0,
    /** For a volume: where its books are in [SourceUi.sections], so a tap can go there; -1 when none are listed. */
    val booksAt: Int = -1,
)

/** A preset's lines (Plan U3b Decision 13). */
object PresetText {
    /** "12 packs and 347 books · 17.7 GB"; a collection whose volumes aren't listed counts them: "437 books · 10 volumes · 1.2 GB". */
    fun summary(row: PresetRow): UiText {
        val kinds = listOfNotNull(
            row.packs.takeIf { it > 0 }?.let { UiText.Plural("sources_packs", it, it) },
            row.books.takeIf { it > 0 }?.let { UiText.Plural("common_books", it, it) },
            row.others.takeIf { it > 0 }?.let { UiText.Plural("sources_models", it, it) },
        )
        val joined = when (kinds.size) {
            0 -> UiText.Raw("")
            1 -> kinds[0]
            2 -> UiText.Res("sources_two_kinds", kinds[0], kinds[1])
            else -> UiText.Res("sources_three_kinds", kinds[0], kinds[1], kinds[2])
        }
        val volumes = row.volumes.takeIf { it > 0 }?.let { UiText.Plural("sources_volumes", it, it) }
        return KiwixList.dotted(listOfNotNull(joined, volumes, UiText.Raw(bytesText(row.totalBytes))))
    }

    /** "All on this phone"; else "3 downloading", "9 of 12 to get", "437 to update", or several. */
    fun status(row: PresetRow): UiText {
        if (row.onPhone >= row.itemCount) return UiText.Res("sources_preset_all_here")
        val toGet = row.itemCount - row.onPhone - row.downloading - row.updates
        return KiwixList.dotted(
            listOfNotNull(
                if (row.downloading > 0) UiText.Res("sources_preset_downloading", row.downloading) else null,
                if (toGet > 0) UiText.Res("sources_preset_to_get", toGet, row.itemCount) else null,
                if (row.updates > 0) UiText.Res("sources_preset_to_update", row.updates) else null,
            ),
        )
    }
}

/** [titleKey] names the tab (Android's `title` resolves it). */
enum class SourceTab(val titleKey: String) {
    BROWSE("sources_tab_browse"), INSTALLED("sources_tab_installed"), UPDATES("sources_tab_updates"),
}

data class SourceUi(
    val tab: SourceTab = SourceTab.BROWSE,
    val query: String = "",
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val catalogProblem: UiText? = null,
    val volumes: List<VolumeRow> = emptyList(),
    val selectedVolume: String? = null,
    val wifiOnly: Boolean = true,
    val presets: List<PresetRow> = emptyList(),
    val sections: List<Section> = emptyList(),
    val notice: UiText? = null,
    /** The Kiwix screen's category chips, in order; empty elsewhere. */
    val categories: List<String> = emptyList(),
    /** The chosen chip; null is All. */
    val category: String? = null,
    /** The readiness domain the Kiwix list is filtered to (Plan H1, spec §4.1); null when it isn't. */
    val domainTitle: String? = null,
    /** A big Get waiting on its question (Plan KB Decision 9). */
    val sizeCheck: SizeCheck? = null,
    /** One folded family's A–Z list ("Developer docs"), when this screen is one (Plan KB Decision 10); else null. */
    val familyTitle: UiText? = null,
    /**
     * The All languages chip (Plan L3): shown when the list leaves out packs in other languages than the library's, or
     * while it's on; [allLanguages] is whether it's on.
     */
    val languageChip: Boolean = false,
    val allLanguages: Boolean = false,
    /** The screen's own title, when it isn't its scope's: a book set's ("African Storybook · English", Plan KB2). */
    val screenTitle: UiText? = null,
    /** A shelf's reading editions (Plan LB call 4, G6), each with what a reading edition is under them. */
    val editions: List<ItemRow> = emptyList(),
    /** A shelf's Granger collections (Granger Classics, Clásicos Granger), each opening its screen (Plan LB). */
    val grangerOwn: List<ItemRow> = emptyList(),
)

/** One row per volume, with what is still to download onto it. */
fun volumeRows(volumes: List<DownloadVolume>, records: List<DownloadRecord>): List<VolumeRow> {
    val active = records.filter { it.isActive }
    return volumes.map { v ->
        VolumeRow(
            path = v.root,
            label = v.label,
            removable = v.removable,
            freeBytes = v.freeBytes,
            totalBytes = v.totalBytes,
            grangerBytes = v.grangerBytes,
            queuedBytes = active.filter { it.filePath.startsWith(v.root + "/") }
                .sumOf { it.sizeBytes - it.bytesDone },
        )
    }
}

/** One archive source (Granger, Kiwix or Models): the catalog items in [scope], with the downloads around them. */
class SourceViewModel(
    private val scope: CatalogScope,
    private val catalog: CatalogSource,
    private val downloads: Downloads,
    private val library: Library,
    /** The volumes downloads can go to (Android: its `VolumeSource`, each root as a path). */
    private val volumes: DownloadVolumes,
    private val prefs: DownloadPrefs,
    private val appScope: CoroutineScope,
    /** The shelf's books (`Bookshelf.books`): a Granger book put there by hand reads Installed without a download. */
    private val books: Flow<List<Book>>,
    /** Takes a removed Granger book's entry off the shelf, by book id (Android: `Bookshelf.remove`). */
    private val removeBook: suspend (bookId: String) -> Unit,
    /** Whether this phone can run a model of a role (Android: `DeviceTier.canRun`); one it can't reads Needs more memory. */
    private val canRun: (ModelRole) -> Boolean,
    /** Ask runs here (the app's `askOn`): off, rows say nothing of how Ask would search, and Ask's model isn't offered. */
    private val askOn: Boolean,
    /** Search by meaning runs here (the app's `meaningSearch`, Plan SQ Phase 6): the embedder's line says Search uses it. */
    private val meaningSearch: Boolean,
    /**
     * Whether an installed book pack's books count as documents, for Remove's words (Android: `countsDocuments`, which
     * may read the pack's manifest; called off the main thread).
     */
    private val countsDocuments: (Pack) -> Boolean,
    private val io: CoroutineDispatcher = ioDispatcher,
    /** Opened from Readiness: the Kiwix list filtered to this domain until the chip is closed. */
    private val domain: String? = null,
    /** Opened from a folded family's row: that family's packs A–Z, with their own search (Plan KB Decision 10). */
    private val family: String? = null,
    /** The library's languages, main first (Plan L3): the lists show their packs, until All languages. */
    knowledge: Flow<List<String>> = flowOf(listOf(app.granger.core.catalog.ENGLISH)),
    /** How the app names a Granger voice by its catalog id ("Voz de Granger (Owl)"); null keeps the catalog's English title. */
    private val voiceTitle: ((voiceId: String) -> String)? = null,
    /** The catalog book set a [CatalogScope.BOOK_SET] screen shows (Plan KB2 Task 3.2); null elsewhere. */
    private val bookSet: String? = null,
    /**
     * Library's shelf a [CatalogScope.KIWIX] screen shows (Plan LB, [app.granger.library.LibraryShelves]): its packs in
     * one list, featured first, with the reading editions and Granger's books on it in [SourceUi.editions] and
     * [SourceUi.grangerOwn]; null elsewhere.
     */
    private val shelf: String? = null,
) : ViewModel() {
    private data class Choices(val volumes: List<DownloadVolume>, val selectedPath: String?, val wifiOnly: Boolean, val notice: UiText?, val domainCleared: Boolean)

    private data class Settings(
        val volumes: List<DownloadVolume>,
        val selectedPath: String?,
        val wifiOnly: Boolean,
        val notice: UiText?,
        val tab: SourceTab,
        val query: String,
        val expanded: Set<String>,
        val category: String?,
        val domain: String?,
        val flavours: Map<String, String> = emptyMap(),
        val sizeCheck: SizeCheck? = null,
        val sets: SetChoice = SetChoice(),
    )

    /** The library's languages and whether the list shows every language (Plan L3). */
    private data class LanguageChoice(val languages: List<String>, val all: Boolean)

    /** Each set's chosen slice (ZIM name) and pictures (flavour), by set id (Plan WF Decision 3). */
    private data class SetChoice(val slices: Map<String, String> = emptyMap(), val pictures: Map<String, String> = emptyMap())

    private val volumeList = MutableStateFlow<List<DownloadVolume>>(emptyList())
    private val selectedPath = MutableStateFlow(prefs.volumePath)
    private val wifiOnly = MutableStateFlow(prefs.wifiOnly)
    private val notice = MutableStateFlow<UiText?>(null)
    private val tab = MutableStateFlow(SourceTab.BROWSE)
    private val query = MutableStateFlow("")
    /** Sections opened with Show all, by title; closed again by a new query. */
    private val expanded = MutableStateFlow<Set<String>>(emptySet())
    private val category = MutableStateFlow<String?>(null)
    private val domainCleared = MutableStateFlow(false)
    /** Each pack's chosen flavour, by ZIM name (Plan KB Decision 8). */
    private val flavourChoice = MutableStateFlow<Map<String, String>>(emptyMap())
    private val sizeCheck = MutableStateFlow<SizeCheck?>(null)
    private val setChoice = MutableStateFlow(SetChoice())
    private val allLanguages = MutableStateFlow(false)
    private val languageChoice = combine(knowledge, allLanguages) { langs, all -> LanguageChoice(langs.ifEmpty { listOf(app.granger.core.catalog.ENGLISH) }, all) }

    private val _searchText = MutableStateFlow("")

    /**
     * The search field's text, written synchronously on every keystroke ([setQuery]). A field must not show a value
     * collected from this flow: one that lags a dispatch behind the keyboard is pushed back into the field and scrambles
     * fast typing (seen on the Pixel 6, 2026-10-17). Android's screens keep the field's own state and seed it from
     * [StateFlow.value]; the iPhone's field owns its text the same way.
     */
    val searchText: StateFlow<String> = _searchText.asStateFlow()
    private val settings = combine(
        combine(
            combine(volumeList, selectedPath, wifiOnly, notice, domainCleared, ::Choices),
            tab,
            query,
            expanded,
            category,
        ) { c, tab, query, expanded, category ->
            Settings(c.volumes, c.selectedPath, c.wifiOnly, c.notice, tab, query, expanded, category, if (c.domainCleared) null else domain)
        },
        flavourChoice,
        sizeCheck,
        setChoice,
    ) { settings, flavours, check, sets -> settings.copy(flavours = flavours, sizeCheck = check, sets = sets) }

    val ui: StateFlow<SourceUi> =
        combine(catalog.state, downloads.records, combine(library.packs, books, ::Pair), settings, languageChoice) { state, records, (packs, onShelf), s, lang ->
            buildUi(state, records, packs, onShelf, s, lang)
        }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SourceUi())

    init {
        viewModelScope.launch {
            catalog.load()
            catalog.refresh()
        }
        refreshVolumes()
    }

    /** Free space and, from Settings, the download choices change outside this screen; called on resume and after every action. */
    fun refreshVolumes() {
        selectedPath.value = prefs.volumePath
        wifiOnly.value = prefs.wifiOnly
        viewModelScope.launch { volumeList.value = withContext(io) { volumes.list() } }
    }

    fun refreshCatalog() {
        viewModelScope.launch { catalog.refresh() }
    }

    /** Gets [itemId]; a pack over [KiwixList.SIZE_CHECK_BYTES] asks first ([SourceUi.sizeCheck]). */
    fun get(itemId: String) {
        val current = catalog.state.value.catalog ?: return
        val item = current.item(itemId) ?: return
        if (item is PackEntry && item.downloadBytes > KiwixList.SIZE_CHECK_BYTES) {
            viewModelScope.launch {
                val all = volumeList.value.ifEmpty { withContext(io) { volumes.list() } }
                val volume = all.firstOrNull { it.root == prefs.volumePath } ?: all.firstOrNull()
                val group = KiwixList.group(current.packs.filter { it.zimName == item.zimName }).firstOrNull { it.flavour(item.id) != null }
                val smaller = KiwixList.smallerThan(group, item)?.let {
                    FlavourChoice(it.id, group?.let(KiwixList::flavourLabels)?.get(it.id) ?: KiwixList.flavourLabel(it), it.downloadBytes, chosen = false)
                }
                sizeCheck.value = SizeCheck(
                    item.id, group?.title ?: item.title, item.downloadBytes, volume?.freeBytes ?: 0L, volume?.label, smaller,
                )
            }
            return
        }
        enqueueOne(item)
    }

    /** Yes to the size check: gets [itemId] (the big one, or the smaller flavour it offered). */
    fun confirmGet(itemId: String) {
        sizeCheck.value = null
        val item = catalog.state.value.catalog?.item(itemId) ?: return
        (item as? PackEntry)?.let { flavourChoice.value = flavourChoice.value + (it.zimName to it.id) }
        enqueueOne(item)
    }

    fun dismissSizeCheck() {
        sizeCheck.value = null
    }

    /** The flavour [itemId] is now its pack's choice: the row shows its size, and Get fetches it. */
    fun chooseFlavour(itemId: String) {
        val item = catalog.state.value.catalog?.item(itemId) as? PackEntry ?: return
        flavourChoice.value = flavourChoice.value + (item.zimName to item.id)
    }

    /** How much of set [setId]: the slice [zimName] is now its row's choice. */
    fun chooseSlice(setId: String, zimName: String) {
        setChoice.value = setChoice.value.let { it.copy(slices = it.slices + (setId to zimName)) }
    }

    /** With pictures, No pictures or Mini ([flavour]) for set [setId]'s row. */
    fun choosePictures(setId: String, flavour: String) {
        setChoice.value = setChoice.value.let { it.copy(pictures = it.pictures + (setId to flavour)) }
    }

    private fun enqueueOne(item: CatalogItem) {
        appScope.launch {
            notice.value = enqueue(listOf(item))
            refreshVolumes()
        }
    }

    fun getPreset(presetId: String) {
        val current = catalog.state.value.catalog ?: return
        // A set's screen gets its set's presets (Plan KB2 Task 3.2), which aren't the catalog's.
        val preset = (if (scope == CatalogScope.BOOK_SET) current.bookSet(bookSet.orEmpty())?.presets.orEmpty() else current.presets)
            .firstOrNull { it.id == presetId } ?: return
        appScope.launch {
            val records = downloads.records.first()
            val packs = library.packs.first()
            val onShelf = books.first()
            // A pack a bigger one on the phone, or in the preset, holds isn't queued (Plan WF Decision 5).
            val containment = app.granger.core.catalog.Containment(current)
            val names = packs.filter { it.status == app.granger.core.library.PackStatus.OK }.mapTo(HashSet()) { it.name }
            val presetZims = preset.items.mapNotNullTo(HashSet()) { (current.item(it) as? PackEntry)?.zimName?.ifBlank { null } }
            val todo = preset.items.mapNotNull { current.item(it) }.filter { wanted(statusOf(it, records, packs, canRun, onShelf)) }
                .filter { item -> item !is PackEntry || containment.containers(item.zimName).none { it in names || it in presetZims } }
            notice.value = if (todo.isEmpty()) {
                UiText.Res("sources_preset_already", preset.title)
            } else {
                enqueue(todo)
            }
            refreshVolumes()
        }
    }

    fun cancel(itemId: String) {
        appScope.launch {
            downloads.cancel(itemId)
            refreshVolumes()
        }
    }

    fun retry(itemId: String) {
        appScope.launch { downloads.retry(itemId) }
    }

    /**
     * What Remove deletes besides the file, for its dialog (Plan KB2 Task 4.2): a web pack takes the bookmarks and places
     * saved in it; a book or a book pack's books keep theirs. Reads a book pack's manifest, so off the main thread.
     */
    suspend fun removeKind(itemId: String): RemoveKind = withContext(io) {
        when (val item = catalog.state.value.catalog?.item(itemId)) {
            is BookEntry -> RemoveKind.BOOK
            is PackEntry -> {
                val packs = library.packs.first()
                val pack = installedPackId(item, downloads.records.first(), packs)?.let { id -> packs.firstOrNull { it.id == id } }
                when {
                    pack?.isBookPack == true -> if (countsDocuments(pack)) RemoveKind.DOCUMENT_PACK else RemoveKind.BOOK_PACK
                    pack == null && item.isBookPack -> RemoveKind.BOOK_PACK
                    else -> RemoveKind.WEB_PACK
                }
            }
            else -> RemoveKind.FILE
        }
    }

    /** Deletes an installed item. For packs the library goes first, so its bookmarks go with it. */
    fun remove(itemId: String) {
        appScope.launch {
            val entry = catalog.state.value.catalog?.item(itemId) as? PackEntry
            val packId = entry?.let { installedPackId(it, downloads.records.first(), library.packs.first()) }
            if (packId != null && !library.remove(packId)) {
                notice.value = UiText.Res("sources_couldnt_delete", entry.title)
                return@launch
            }
            downloads.remove(itemId)
            // A book's shelf entry goes with its download; its place and marks stay for a later re-download.
            if (catalog.state.value.catalog?.item(itemId) is BookEntry) {
                removeBook(BookIds.of(BookOrigin.GRANGER, itemId))
            }
            refreshVolumes()
        }
    }

    fun setTab(value: SourceTab) {
        tab.value = value
    }

    fun setQuery(value: String) {
        _searchText.value = value
        query.value = value
        expanded.value = emptySet()
    }

    /** Shows only [value]'s packs, unfolded; null shows them all again. */
    /** The ✕ on the domain chip: back to the whole Kiwix catalog with its category chips. */
    fun clearDomain() {
        domainCleared.value = true
    }

    fun setCategory(value: String?) {
        category.value = value
    }

    /** The All languages chip: every pack, or only the library's languages' (Plan L3). */
    fun setAllLanguages(on: Boolean) {
        allLanguages.value = on
    }

    /** Show all, or Show fewer, for the section titled [title]. */
    fun toggleSection(title: String) {
        expanded.value = expanded.value.let { if (title in it) it - title else it + title }
    }

    fun dismissNotice() {
        notice.value = null
    }

    private fun wanted(status: ItemStatus) = status == ItemStatus.NotInstalled || status == ItemStatus.UpdateAvailable

    /** Queues [items] in order and stops at the first one that doesn't fit. Returns the notice to show. */
    private suspend fun enqueue(items: List<CatalogItem>): UiText? {
        val all = volumeList.value.ifEmpty { withContext(io) { volumes.list() } }
        val volume = all.firstOrNull { it.root == prefs.volumePath } ?: all.firstOrNull()
            ?: return UiText.Res("sources_no_storage")
        var queued = 0
        for (item in items) {
            val problem = when (val result = downloads.enqueue(item, volume.root, prefs.wifiOnly)) {
                EnqueueResult.Queued -> null.also { queued++ }
                EnqueueResult.AlreadyActive, EnqueueResult.AlreadyInstalled -> null
                is EnqueueResult.NoSpace ->
                    UiText.Res("sources_no_space", volume.label, item.title, bytesText(result.neededBytes))
            }
            if (problem != null) return if (queued > 0) UiText.Plural("sources_queued_before", queued, problem, queued) else problem
        }
        return if (items.size > 1 && queued > 0) UiText.Plural("sources_queued", queued, queued) else null
    }

    private fun buildUi(state: CatalogState, records: List<DownloadRecord>, packs: List<Pack>, books: List<Book>, s: Settings, lang: LanguageChoice): SourceUi {
        val current = state.catalog
        val gutenberg = scope == CatalogScope.GUTENBERG
        val booksScope = scope == CatalogScope.BOOKS
        val kiwixBooks = scope == CatalogScope.KIWIX_BOOKS
        val setScope = scope == CatalogScope.BOOK_SET
        val theSet = if (setScope) current?.bookSet(bookSet.orEmpty()) else null
        val volumeRows = volumeRows(s.volumes, records)
        // With the whole Kiwix catalog listed, each item's status is worked out once, from its own records only.
        val recordsById = records.groupBy { it.itemId }
        val booksByRef = books.groupBy { it.sourceRef }
        val statuses = HashMap<String, ItemStatus>()
        val installedVectorParents = records
            .filter { it.kind == ItemKind.VECTORS && it.state == DownloadState.INSTALLED }
            .mapNotNullTo(HashSet()) { SidecarKind.VECTORS.parentOf(it.itemId) }
        fun status(item: CatalogItem): ItemStatus =
            statuses.getOrPut(item.id) { statusOf(item, recordsById[item.id].orEmpty(), packs, canRun, booksByRef[item.id].orEmpty()) }
        val installedStates = setOf(ItemStatus.Installed, ItemStatus.UpdateAvailable)
        val notHeld = setOf(ItemStatus.NotInstalled, ItemStatus.NeedsMoreMemory)
        /**
         * Whether [item] is in one of the library's languages (Plan L3): a multilingual pack counts for each of its
         * languages, `mul` and an item with no language for every one. An installed pack (or one downloading) in another
         * language always shows. Models and voices have no language here.
         */
        fun inLanguage(item: CatalogItem): Boolean {
            val code = when (item) {
                is PackEntry -> item.language
                is BookEntry -> item.language
                else -> return true
            }
            val codes = app.granger.core.catalog.Languages.codes(code)
            if (codes.isEmpty() || MULTILINGUAL in codes || codes.any { it in lang.languages }) return true
            return status(item) in installedStates || recordsById[item.id].orEmpty().any { it.isActive }
        }
        // A search looks in every language, as it looks inside the folded families (Plan L3): "Diderot" finds the French pack.
        fun shownInLanguage(item: CatalogItem) = lang.all || s.query.isNotBlank() || inLanguage(item)
        // Plan WF: the subjects list's own set and slice, from its token "subjects:<set>:<slice ZIM name>".
        val subjectsToken = family?.takeIf { scope == CatalogScope.KIWIX && it.startsWith(SUBJECTS_PREFIX) }
            ?.removePrefix(SUBJECTS_PREFIX)?.split(':')
        val subjectsSet = subjectsToken?.getOrNull(0)
        val subjectsSlice = subjectsToken?.getOrNull(1)
        val freeBytes = volumeRows.firstOrNull { it.path == s.selectedPath }?.freeBytes ?: volumeRows.firstOrNull()?.freeBytes
        val setGroups = HashMap<String, PackGroup?>()
        fun setGroup(setId: String): PackGroup? = setGroups.getOrPut(setId) {
            current?.packs?.filter { it.setId == setId && it.isSlice }
                ?.let { KiwixList.group(it, freeBytes, sets = true).firstOrNull { g -> g.setId == setId } }
        }
        /** The slice a subject's line is about: the biggest on the phone, else the one chosen, else the set's default. */
        fun referenceSlice(setId: String): Pair<PackEntry, Boolean>? {
            val group = setGroup(setId) ?: return null
            group.flavours.filter { status(it) in installedStates }.maxByOrNull { it.setRank }?.let { return it to true }
            val zim = s.sets.slices[setId] ?: subjectsSlice?.takeIf { setId == subjectsSet } ?: group.default.zimName
            return (group.flavours.firstOrNull { it.zimName == zim } ?: group.default) to false
        }
        fun addsOf(subject: PackEntry): KiwixList.Adds? {
            if (!subject.isSubject) return null
            val (slice, installed) = referenceSlice(subject.subjectOf) ?: return null
            val group = setGroup(subject.subjectOf) ?: return null
            return KiwixList.adds(subject, slice, group.flavours.maxOf { it.setRank }, group.title, installed)
        }
        fun row(item: CatalogItem): ItemRow {
            val details = when (item) {
                // Plain words (Plan KB Decision 9): "English · Updated March 2026 · CC BY-SA".
                is PackEntry -> KiwixList.details(item)
                is BookEntry -> KiwixList.dotted(listOf(UiText.Raw(item.author), KiwixList.bookLicence(item.license)))
                is ModelEntry -> UiText.Raw(item.license)
                is VoiceEntry -> KiwixList.dotted(listOf(UiText.Res("sources_voice"), UiText.Raw(item.language), UiText.Raw(item.license)))
            }
            val packId = (item as? PackEntry)?.let { installedPackId(it, recordsById[it.id].orEmpty(), packs) }
            val description = when (item) {
                is PackEntry -> UiText.Raw(item.description)
                is BookEntry -> UiText.Raw(item.description)
                // Research embeds its questions with it once dense retrieval is on (Plan R1); until then nothing uses it.
                // The large model's catalog entry stays, but Research no longer uses it (Plan R5 Task 8).
                is ModelEntry -> when (item.role) {
                    // Kept on a phone that had it, while Ask rests: it can be removed to free the space (Plan SQ Task 0.2).
                    ModelRole.SMALL -> if (askOn) UiText.Raw("") else UiText.Res("sources_model_ask_resting")
                    ModelRole.LARGE -> UiText.Res("sources_model_not_used")
                    ModelRole.EMBEDDER -> if (meaningSearch) UiText.Res("sources_model_used_by_search") else UiText.Res("sources_model_not_used_yet")
                }
                is VoiceEntry -> UiText.Raw(item.attribution)
            }
            // A phone without Ask says nothing about how Ask would search (Plan E1 phone check).
            val ask = (item as? PackEntry)?.takeIf { askOn }?.let { askReach(it, installedVectorParents) }
            // On Project Gutenberg's own screen, each pack is its subject alone.
            val title = when {
                gutenberg -> item.title.removeSuffix(GUTENBERG_SUFFIX)
                item is VoiceEntry && voiceTitle != null -> voiceTitle(item.id)
                else -> KiwixList.title(item)
            }
            val adds = (item as? PackEntry)?.let(::addsOf)
            return ItemRow(
                item.id, title, details, description, item.downloadBytes, status(item), packId, ask,
                license = (item as? PackEntry)?.license.orEmpty(),
                adds = adds?.text,
                covered = adds?.covered ?: false,
                previewUrl = (item as? PackEntry)?.let(KiwixList::previewUrl),
                bookId = (item as? BookEntry)?.takeIf { status(it) in installedStates }?.let { BookIds.of(BookOrigin.GRANGER, it.id) },
            )
        }
        /** A folded family's row: "Developer docs", "243 packs". */
        fun familyRow(folded: KiwixList.Folded, count: Int) = ItemRow(
            "family:${folded.family}", folded.words, KiwixList.foldedCount(folded, count), UiText.Raw(""), 0L, ItemStatus.NotInstalled, null,
            opensFamily = folded.family,
            familyLabel = UiText.Res(folded.label),
        )
        /**
         * A set's one row (Plan WF Decision 3): How much (the slices) × Pictures. The chosen slice is the one chosen, else
         * the biggest on the phone, else the default; its pictures the ones chosen, else those on the phone, else the
         * default's. A slice a bigger one on the phone holds reads "Inside your Top 1 million" (Decision 5).
         */
        fun setRow(group: PackGroup): ItemRow {
            val setId = group.setId!!
            val slices = KiwixList.slices(group)
            val installed = group.flavours.filter { status(it) in installedStates }
            val top = installed.maxByOrNull { it.setRank }
            val chosenSlice = slices.firstOrNull { it.zimName == s.sets.slices[setId] }
                ?: slices.firstOrNull { it.zimName == top?.zimName }
                ?: slices.first { it.zimName == group.default.zimName }
            val onPhone = chosenSlice.entries.firstOrNull { it in installed }
            val pictures = s.sets.pictures[setId] ?: onPhone?.let(KiwixList::picturesOf)
                ?: top?.let(KiwixList::picturesOf) ?: KiwixList.picturesOf(group.default)
            val entry = KiwixList.entryFor(chosenSlice, pictures)
            val base = row(entry)
            fun bigger(slice: KiwixList.Slice): PackEntry? =
                installed.filter { it.setRank > slice.rank }.maxByOrNull { it.setRank }?.takeIf { slice.entries.none { e -> e in installed } }
            fun insideText(e: PackEntry) = UiText.Res("sources_inside_your", KiwixList.shortLabel(e))
            fun choiceLabel(e: PackEntry) = UiText.Res("sources_slice_and_pictures", KiwixList.label(e), KiwixList.flavourLabel(KiwixList.picturesOf(e)))
            val covering = bigger(chosenSlice)
            val switches = onPhone != null && onPhone.id != entry.id && status(entry) == ItemStatus.NotInstalled
            val offered = group.flavours.mapTo(HashSet(), KiwixList::picturesOf)
            val chosenOffers = chosenSlice.entries.mapTo(HashSet(), KiwixList::picturesOf)
            return base.copy(
                title = group.title,
                setId = setId,
                description = KiwixList.setDescription(setId, group.flavours),
                slices = slices.map { slice ->
                    val e = KiwixList.entryFor(slice, pictures)
                    SliceChoice(
                        slice.zimName, slice.label, e.downloadBytes, chosen = slice === chosenSlice,
                        installed = slice.entries.any { it in installed },
                        inside = bigger(slice)?.let(::insideText),
                        note = if (KiwixList.picturesOf(e) != pictures) UiText.Res("sources_pictures_only", KiwixList.flavourLabel(KiwixList.picturesOf(e))) else null,
                    )
                },
                pictures = PICTURES.filter { it in offered }.map { f ->
                    PictureChoice(
                        f, KiwixList.flavourLabel(f), chosen = KiwixList.picturesOf(entry) == f, enabled = f in chosenOffers,
                        reason = if (f in chosenOffers) null else UiText.Res("sources_not_offered_for", chosenSlice.label),
                    )
                },
                insideOf = covering?.let(::insideText),
                switches = switches,
                switchFrom = onPhone?.takeIf { switches }?.let { FlavourChoice(it.id, choiceLabel(it), it.downloadBytes, chosen = false, installed = true) },
                switchTo = entry.takeIf { switches }?.let { FlavourChoice(it.id, choiceLabel(it), it.downloadBytes, chosen = true) },
                packId = base.packId ?: (if (switches) onPhone else covering)?.let { installedPackId(it, recordsById[it.id].orEmpty(), packs) },
                subjects = if (current?.packs?.any { it.subjectOf == setId && !it.sample } == true) {
                    "$SUBJECTS_PREFIX$setId:${chosenSlice.zimName}"
                } else null,
            )
        }
        /** One row for a pack and its flavours (Plan KB Decision 8): the chosen flavour, else the installed, else the default. */
        fun groupRow(group: PackGroup): ItemRow {
            if (group.isSet) return setRow(group)
            if (group.flavours.size == 1) return row(group.default)
            val installed = group.flavours.firstOrNull { status(it) in installedStates }
            val chosenId = s.flavours[group.zimName]?.takeIf { group.flavour(it) != null } ?: installed?.id ?: group.default.id
            val entry = group.flavour(chosenId)!!
            val base = row(entry)
            val switches = installed != null && installed.id != entry.id && status(entry) == ItemStatus.NotInstalled
            val labels = KiwixList.flavourLabels(group)
            return base.copy(
                title = group.title,
                flavours = group.flavours.map {
                    FlavourChoice(it.id, labels.getValue(it.id), it.downloadBytes, it.id == entry.id, installed = it.id == installed?.id)
                },
                switches = switches,
                packId = base.packId ?: if (switches) installedPackId(installed!!, recordsById[installed.id].orEmpty(), packs) else null,
            )
        }
        val needle = s.query.trim()
        val kiwix = scope == CatalogScope.KIWIX
        // A domain the catalog's model doesn't name shows the whole list, with no chip (Plan H1 Task 5).
        val domainId = s.domain?.takeIf { kiwix }
        val domainTitle = domainId?.let { id -> current?.readiness?.domains?.firstOrNull { it.id == id }?.title(phoneLanguage()) }
        val inDomain = domainTitle != null
        val shelfId = shelf?.takeIf { kiwix && family == null }
        val familyView = family?.takeIf { kiwix }?.let(KiwixList::folded)
        val words = app.granger.core.library.SearchText.words(needle)
        /** Whether [item] belongs on this list at all, before the tab and the search. */
        fun inList(item: CatalogItem): Boolean {
            // The 2 MB Ray Charles sample is a test pack (Plan WF Decision 4).
            if (item is PackEntry && item.sample) return false
            // A book set's screen (Plan KB2 Task 3.2): its books, whatever the library's languages; it was chosen.
            if (setScope) return item is BookEntry && item.bookSet == bookSet
            if (!shownInLanguage(item)) return false
            // Library's shelf (Plan LB): its packs, whichever scope they're offered in.
            if (shelfId != null) return item is PackEntry && app.granger.library.LibraryShelves.shelfOf(item) == shelfId
            // The subjects list (Plan WF Decision 4): its set's subject packs.
            if (subjectsSet != null) return item is PackEntry && item.subjectOf == subjectsSet
            // A readiness domain lists its packs whichever scope they're offered in: Food keeps Water and Food for
            // Preppers, which are offered under Books (Plan KB Decision 6).
            // Get more → Books lists every book source, Granger's and Kiwix's (Plan KB2 Task 4.1).
            if (booksScope) return BookShelves.isBookItem(item)
            // A search in Kiwix finds its book packs too (Military Medicine, African Storybook, Gutenberg), which are
            // offered under Get books: a pack looked for by name isn't "nothing matches" (walkthrough, 2026-11-18).
            val searched = kiwix && needle.isNotEmpty() && scopeOf(item) in PACK_SCOPES
            if (scopeOf(item) != scope && !(inDomain && scopeOf(item) in PACK_SCOPES) && !searched) return false
            if (familyView != null && (item !is PackEntry || item.family != familyView.family)) return false
            return !(inDomain && (item !is PackEntry || item.domain != domainId))
        }
        fun inTab(item: CatalogItem): Boolean {
            val status = status(item)
            return when (s.tab) {
                SourceTab.BROWSE -> true
                SourceTab.INSTALLED -> status == ItemStatus.Installed || status == ItemStatus.UpdateAvailable ||
                    recordsById[item.id].orEmpty().any { it.isActive }
                SourceTab.UPDATES -> status == ItemStatus.UpdateAvailable
            }
        }
        fun shown(item: CatalogItem): Boolean {
            if (!inList(item)) return false
            val inTab = inTab(item)
            val texts = when (item) {
                // The ZIM name too, so "stackoverflow" finds Stack Overflow.
                is PackEntry -> listOf(item.title, item.description, item.zimName)
                is BookEntry -> listOf(item.title, item.author, item.description)
                else -> listOf(item.title)
            }
            // As the Kiwix list matches (KiwixList.matches): every word, in any order, accents folded, so "tranvia"
            // finds "La novela en el tranvía".
            val haystack by lazy { app.granger.core.library.SearchText.fold(texts.joinToString(" ")) }
            return inTab && (words.isEmpty() || words.all { it in haystack })
        }
        val categories = if (!kiwix || current == null || inDomain || shelfId != null || familyView != null || subjectsSet != null) emptyList() else
            current.packs.filter { scopeOf(it) == scope && shownInLanguage(it) }.map { it.category }.distinct()
                .sortedWith(compareBy({ categoryRank(it) }, { it }))
        // A chip shows one category whole; a category that has left the catalog falls back to All.
        val chosen = s.category?.takeIf { it in categories }
        // The Kiwix screen lists the whole catalog, so its categories fold until Show all, except while searching.
        val folds = kiwix && needle.isEmpty() && chosen == null && !inDomain
        // Granger's book categories fold the same way, so Classics' ~350 books don't load as one list (Plan U3b Decision 13).
        val booksFold = scope == CatalogScope.GRANGER && needle.isEmpty()
        fun section(title: String, entries: List<CatalogItem>, folding: Boolean = folds, noun: SectionNoun = SectionNoun.PACKS): Section {
            val open = !folding || title in s.expanded || entries.size <= FOLDED_ROWS
            val rows = (if (open) entries else entries.take(FOLDED_ROWS)).map(::row)
            return Section(title, rows, entries.size, foldable = folding && entries.size > FOLDED_ROWS, noun = noun, heading = KiwixList.category(title))
        }
        val sections = if (current == null) emptyList() else buildList {
            // While Ask is off its model is listed only where it's installed, so it can be removed (Plan SQ Task 0.2).
            val models = current.models.filter(::shown)
                .filterNot { !askOn && it.role == ModelRole.SMALL && status(it) in notHeld }
            if (models.isNotEmpty()) add(Section(AI_MODELS, models.map(::row), heading = UiText.Res("sources_section_models")))
            if (kiwix) {
                // One row per pack, whatever its flavours (Plan KB Decision 8): chips, search and Recommended work on them.
                val free = volumeRows.firstOrNull { it.path == s.selectedPath }?.freeBytes ?: volumeRows.firstOrNull()?.freeBytes
                // Search: every word, in any order, anywhere in a pack's words; title hits first (Plan KB Decision 11).
                // Plan WF: a set (Wikipedia, Wikivoyage) is one row; its subjects leave the list for Add a subject until a
                // search or a domain looks for them, but for WikiMed, Medicine's essential.
                val subjectsAway = needle.isEmpty() && !inDomain && shelfId == null && familyView == null && subjectsSet == null
                val groups = KiwixList.group(
                    current.packs.filter { inList(it) && (chosen == null || it.category == chosen) }, free, sets = true,
                ).filter { group -> group.flavours.any(::inTab) && KiwixList.matches(group, words) }
                    .filterNot { subjectsAway && it.default.isSubject && !ownRow(it.default.zimName) }
                    .sortedByDescending { KiwixList.titleMatches(it, words) }
                if (subjectsSet != null) {
                    // Add a subject's list: A–Z, for the letter strip, each saying what it adds, named without "by Wikipedia".
                    val setTitle = setGroup(subjectsSet)?.title ?: "Wikipedia"
                    fun subjectTitle(title: String) = title.removeSuffix(" by $setTitle").removeSuffix(" ($setTitle)").trim()
                    val rows = groups.map { g -> groupRow(g).let { it.copy(title = subjectTitle(it.title)) } }
                        .sortedByShelfKey({ app.granger.core.library.ShelfKey.of(it.title) })
                    if (rows.isNotEmpty()) add(Section(SUBJECTS, rows, heading = UiText.Res("sources_section_subjects")))
                    return@buildList
                }
                if (familyView != null) {
                    // A folded family's own list: its packs A–Z, for the letter strip.
                    val rows = groups.sortedByShelfKey({ app.granger.core.library.ShelfKey.of(it.title) }).map(::groupRow)
                    if (rows.isNotEmpty()) add(Section(familyView.words, rows, heading = UiText.Res(familyView.label)))
                    return@buildList
                }
                if (shelfId != null) {
                    // Library's shelf (Plan LB): one list, the readiness tier's packs first (essential first), then the
                    // featured, then A–Z; the big families fold to a row each until a search looks inside.
                    val domain = current.readiness?.domains?.firstOrNull { it.id == shelfId }
                    val tierIds = domain?.let { d -> lang.languages.flatMap { d.essential(it) + d.comprehensive(it) }.distinct() }.orEmpty()
                    val byFlavour = groups.flatMap { g -> g.flavours.map { it.id to g } }.toMap()
                    val tier = tierIds.mapNotNull { byFlavour[it] }.distinct()
                    // The main knowledge language's packs first, then the next (walkthrough 1: Spanish main lists the
                    // Spanish packs before the English); a pack in many languages goes with the main one.
                    fun langRank(g: PackGroup): Int {
                        val codes = app.granger.core.catalog.Languages.codes(g.default.language)
                        if (codes.isEmpty() || MULTILINGUAL in codes) return 0
                        return lang.languages.indexOfFirst { it in codes }.let { if (it < 0) lang.languages.size else it }
                    }
                    val featuredGroups = groups.filter { it.featured && it !in tier }.sortedBy(::langRank)
                    val rest = groups.filterNot { it in tier || it in featuredGroups }
                        .let { if (needle.isEmpty()) it.sortedWith(compareBy({ g -> langRank(g) }, { g -> g.title.lowercase() })) else it }
                    val fold = needle.isEmpty()
                    val familyRows = if (!fold) emptyList() else rest.mapNotNull { g -> KiwixList.folded(g.default.family) }.distinct()
                        .map { f -> familyRow(f, rest.count { it.default.family == f.family }) }
                    val loose = if (!fold) rest else rest.filter { KiwixList.folded(it.default.family) == null }
                    val all = (tier + featuredGroups).map(::groupRow) + familyRows + loose.map(::groupRow)
                    val open = !fold || SHELF_PACKS in s.expanded || all.size <= FOLDED_ROWS
                    if (all.isNotEmpty()) {
                        add(Section(SHELF_PACKS, if (open) all else all.take(FOLDED_ROWS), all.size, foldable = fold && all.size > FOLDED_ROWS,
                            heading = UiText.Res("lb_shelf_packs")))
                    }
                    return@buildList
                }
                val (featured, rest) = if (inDomain) {
                    val domain = current.readiness!!.domains.first { it.id == domainId }
                    val tierIds = lang.languages.flatMap { domain.essential(it) + domain.comprehensive(it) }.distinct()
                    val byFlavour = groups.flatMap { g -> g.flavours.map { it.id to g } }.toMap()
                    val tier = tierIds.mapNotNull { byFlavour[it] }.distinct()
                        .sortedBy { g -> g.flavours.any { status(it) == ItemStatus.Installed } }
                    tier to groups.filterNot { it in tier }
                } else {
                    groups.partition { chosen == null && it.featured }
                }
                if (featured.isNotEmpty()) add(Section(RECOMMENDED, featured.map(::groupRow), heading = UiText.Res("sources_section_recommended")))
                // The big families fold to one row each, in their category, until a search looks inside (Decision 10).
                val foldFamilies = needle.isEmpty() && !inDomain
                rest.groupBy { it.default.category }
                    .toList()
                    .sortedWith(compareBy({ categoryRank(it.first) }, { it.first }))
                    .forEach { (category, entries) ->
                        val familyRows = if (!foldFamilies) emptyList() else entries
                            .mapNotNull { g -> KiwixList.folded(g.default.family) }.distinct()
                            .map { f -> familyRow(f, entries.count { it.default.family == f.family }) }
                        val loose = if (!foldFamilies) entries else entries.filter { KiwixList.folded(it.default.family) == null }
                        val total = familyRows.size + loose.size
                        val open = !folds || category in s.expanded || total <= FOLDED_ROWS
                        val rows = familyRows + (if (open) loose else loose.take((FOLDED_ROWS - familyRows.size).coerceAtLeast(0))).map(::groupRow)
                        add(Section(category, rows, total, foldable = folds && total > FOLDED_ROWS, heading = KiwixList.category(category)))
                    }
                return@buildList
            }
            if (booksScope) {
                addBookShelves(current, needle.isNotEmpty(), ::shown, ::row, ::groupRow, ::status, lang, ::inLanguage)
                return@buildList
            }
            if (setScope) {
                // A set's books by reading level (Plan KB2 Task 3.2), each level folded as Granger's categories are.
                theSet?.books.orEmpty().filter(::shown).groupBy { it.level }.entries.sortedBy { it.key }.forEach { (level, entries) ->
                    val title = "$LEVEL_PREFIX$level"
                    val open = needle.isNotEmpty() || title in s.expanded || entries.size <= FOLDED_ROWS
                    add(
                        Section(
                            title, (if (open) entries else entries.take(FOLDED_ROWS)).map(::row), entries.size,
                            foldable = needle.isEmpty() && entries.size > FOLDED_ROWS, noun = SectionNoun.BOOKS,
                            heading = if (level > 0) UiText.Res("sources_level", level) else UiText.Res("sources_shelf_other"),
                        ),
                    )
                }
                return@buildList
            }
            val packs = current.packs.filter { shown(it) && (chosen == null || it.category == chosen) }
            val (featured, rest) = if (inDomain) {
                // Recommended in a domain: its tier items (essential first), the uninstalled before the installed.
                val domain = current.readiness!!.domains.first { it.id == domainId }
                val tierIds = lang.languages.flatMap { domain.essential(it) + domain.comprehensive(it) }.distinct()
                val byId = packs.associateBy { it.id }
                val tier = tierIds.mapNotNull { byId[it] }.sortedBy { status(it) == ItemStatus.Installed }
                tier to packs.filterNot { it.id in tierIds }
            } else {
                packs.partition { kiwix && chosen == null && it.featured }
            }
            if (gutenberg) {
                // Project Gutenberg (Plan GB Decision 7): the subject packs A–Z, then the two everything-packs, each with its size.
                val (everything, subjects) = packs.partition { it.zimName.endsWith("_all") }
                if (subjects.isNotEmpty()) {
                    add(Section(SUBJECTS, subjects.sortedBy { it.title.lowercase() }.map(::row), heading = UiText.Res("sources_section_subjects")))
                }
                if (everything.isNotEmpty()) {
                    add(Section(EVERYTHING, everything.sortedBy { it.sizeBytes }.map(::row), heading = UiText.Res("sources_section_everything")))
                }
                return@buildList
            }
            if (kiwixBooks) {
                // Kiwix libraries (Plan KB Decision 7): the nautilus packs A–Z, each with its size.
                if (packs.isNotEmpty()) {
                    add(Section(LIBRARIES, packs.sortedBy { it.title.lowercase() }.map(::row), heading = UiText.Res("sources_section_libraries")))
                }
                return@buildList
            }
            if (featured.isNotEmpty()) add(Section(RECOMMENDED, featured.map(::row), heading = UiText.Res("sources_section_recommended")))
            rest.groupBy { it.category }
                .toList()
                .sortedWith(compareBy({ categoryRank(it.first) }, { it.first }))
                .forEach { (category, entries) -> add(section(category, entries)) }
            // Books come after the packs, grouped by category in catalog order.
            current.books.filter(::shown).groupBy { it.category }
                .forEach { (category, entries) -> add(section(category, entries, folding = booksFold, noun = SectionNoun.BOOKS)) }
        }
        // Granger's screen is Get more's Granger Classics, under Books: only a set of books is offered there. Starter,
        // Efficient and Comprehensive bring Kiwix's wikis and the models, which aren't books (Plan GB walkthrough).
        val offered = if (scope != CatalogScope.GRANGER && scope != CatalogScope.BOOKS) emptyList() else current?.presets.orEmpty().filter { preset ->
            preset.items.isNotEmpty() && preset.items.all { current?.item(it) is BookEntry } &&
                // A collection in another language (Clásicos Granger for an English library) waits for All languages (Plan L3).
                (lang.all || app.granger.core.catalog.Languages.normalise(preset.language) in lang.languages)
        }.sortedWith(
            // Granger's own collections first (Granger Classics, Clásicos Granger: Plan L3), the main language's first.
            compareBy(
                { it.id !in GRANGER_PRESETS },
                { lang.languages.indexOf(app.granger.core.catalog.Languages.normalise(it.language)).let { i -> if (i < 0) Int.MAX_VALUE else i } },
            ),
        )
        val presetList = if (setScope) theSet?.presets.orEmpty() else nestVolumes(offered, withVolumes = scope == CatalogScope.GRANGER)
        val presets = presetList.map { preset ->
            val items = preset.items.mapNotNull { current?.item(it) }
            val statuses = items.map(::status)
            val todo = items.filterIndexed { i, _ -> wanted(statuses[i]) }
            PresetRow(
                // On a set's own screen a level's set is just "Level 2", and under its collection a volume is just "Drama"
                // (their catalog titles repeat the set's or collection's name).
                preset.id, preset.title(phoneLanguage()).let { if (setScope || preset.setOf.isNotEmpty()) it.substringAfter(": ", it) else it },
                items.size, todo.size, todo.sumOf { it.downloadBytes },
                packs = items.count { it is PackEntry }, books = items.count { it is BookEntry },
                others = items.count { it !is PackEntry && it !is BookEntry }, totalBytes = items.sumOf { it.downloadBytes },
                onPhone = statuses.count { it == ItemStatus.Installed },
                downloading = statuses.count { it is ItemStatus.Queued || it is ItemStatus.Downloading },
                updates = statuses.count { it == ItemStatus.UpdateAvailable },
                setOf = preset.setOf,
                volumes = if (booksScope) offered.count { it.setOf == preset.id } else 0,
                booksAt = if (preset.setOf.isEmpty()) -1 else {
                    // A volume's books share its category, and a pack category can have the same name.
                    val category = (items.firstOrNull() as? BookEntry)?.category
                    sections.indexOfFirst { it.noun == SectionNoun.BOOKS && it.title == category }
                },
            )
        }
        return SourceUi(
            tab = s.tab,
            query = s.query,
            loading = current == null && state.error == null,
            refreshing = state.refreshing,
            catalogProblem = catalogProblem(state),
            volumes = volumeRows,
            selectedVolume = volumeRows.firstOrNull { it.path == s.selectedPath }?.path ?: volumeRows.firstOrNull()?.path,
            wifiOnly = s.wifiOnly,
            presets = presets,
            sections = sections,
            notice = s.notice,
            categories = categories,
            category = chosen,
            domainTitle = domainTitle,
            sizeCheck = s.sizeCheck,
            familyTitle = familyView?.let { UiText.Res(it.label) }
                ?: subjectsSet?.let { set -> UiText.Res("sources_set_subjects", setGroup(set)?.title ?: "Wikipedia") },
            languageChip = current != null && (lang.all || (scope in PACK_SCOPES || scope == CatalogScope.GRANGER) &&
                (current.packs.any { scopeOf(it) == scope && !it.sample && !inLanguage(it) } || current.books.any { scopeOf(it) == scope && !inLanguage(it) }) ||
                booksScope && (current.packs.any { BookShelves.isBookItem(it) && !it.sample && !inLanguage(it) } ||
                    (current.books + current.setBooks).any { !inLanguage(it) })),
            allLanguages = lang.all,
            screenTitle = theSet?.let { UiText.Raw(it.title(phoneLanguage())) },
            editions = if (shelfId == null || current == null) emptyList() else
                app.granger.library.LibraryShelves.editions(current, shelfId).filter { shownInLanguage(it) }
                    .map { row(it).copy(meta = BookShelves.bookMeta(it)) },
            grangerOwn = if (shelfId == null || current == null) emptyList() else
                // Granger's books with no domain are on Literature (Plan LB2 call 5).
                current.books.filter { app.granger.library.OnThisPhone.shelfOfEntry(it, current) == shelfId && shownInLanguage(it) }.groupBy { it.collection }.entries
                    // The main knowledge language's collection first (Clásicos Granger before Granger Classics in Spanish).
                    .sortedBy { (_, books) -> lang.languages.indexOf(app.granger.core.catalog.Languages.normalise(books.first().language)).let { if (it < 0) Int.MAX_VALUE else it } }
                    .map { (collection, books) ->
                    val name = current.presets.firstOrNull { it.id == collection }?.title(phoneLanguage())?.substringBefore(':')?.trim()
                        ?.ifEmpty { null } ?: collection
                    // Neal 2026-12-15: what's on this phone shows on the row, as a set's does, so a long shelf reads at a glance.
                    val here = books.count { status(it) in installedStates }
                    ItemRow(
                        "scope:${CatalogScope.GRANGER}:$collection", name, UiText.Raw(""), UiText.Raw(""), 0L,
                        if (here == books.size) ItemStatus.Installed else ItemStatus.NotInstalled, null,
                        opensScope = CatalogScope.GRANGER,
                        meta = KiwixList.dotted(listOfNotNull(
                            UiText.Plural("common_books", books.size, books.size),
                            if (here > 0) UiText.Plural("sources_on_this_phone", here, here) else null,
                        )),
                    )
                } + current.bookSets
                    // Book sets on their subject's shelf (Plan LB2 call 5), as Books by kind shows them; the reading
                    // editions' set is on its shelves already.
                    .filter { set -> set.books.isNotEmpty() && !set.books.all { it.replaces.isNotEmpty() } }
                    .filter { set -> app.granger.library.OnThisPhone.shelfOfSet(set) == shelfId && (lang.all || set.books.any(::shownInLanguage)) }
                    .map { set ->
                        ItemRow(
                            "set:${set.id}", set.title(phoneLanguage()), UiText.Raw(""), UiText.Raw(set.description), 0L,
                            if (set.books.all { status(it) in installedStates }) ItemStatus.Installed else ItemStatus.NotInstalled, null,
                            opensSet = set.id,
                            meta = BookShelves.setMeta(set, set.books.count { status(it) in installedStates }),
                        )
                    },
        )
    }

    /**
     * Get more → Books (Plan KB2 Task 4.1): a section per shelf, in order. Literature's Granger sets are [SourceUi.presets]
     * (the screen puts them first); a catalog with Granger books but no set gets one row opening Granger's screen.
     * Project Gutenberg's subject packs fold to one row opening its own list; every other book pack is its own row, A–Z.
     * A search ([searching]) is one section of every match instead: Granger books, Gutenberg packs and book packs, by
     * title (and author, description), Granger's first.
     */
    private fun MutableList<Section>.addBookShelves(
        current: app.granger.core.catalog.Catalog,
        searching: Boolean,
        shown: (CatalogItem) -> Boolean,
        row: (CatalogItem) -> ItemRow,
        groupRow: (PackGroup) -> ItemRow,
        status: (CatalogItem) -> ItemStatus,
        lang: LanguageChoice,
        inLanguage: (CatalogItem) -> Boolean,
    ) {
        val installed = setOf(ItemStatus.Installed, ItemStatus.UpdateAvailable)
        // A book set (Plan KB2 Task 3.2) shows in the library's languages, or once any of its books is here or coming.
        // Granger's reading editions are on their subjects' shelves in Library now, not a set of their own (Plan LB G6).
        val sets = current.bookSets.filter { set -> lang.all || set.books.any(inLanguage) }
            .filterNot { set -> set.books.isNotEmpty() && set.books.all { it.replaces.isNotEmpty() } }
        fun packRow(group: PackGroup) = groupRow(group).let { r ->
            r.copy(meta = BookShelves.packMeta(group.flavour(r.id) ?: group.default, r.sizeBytes))
        }
        val packs = current.packs.filter { BookShelves.isBookItem(it) && shown(it) }
        if (searching) {
            val books = (current.books + current.setBooks).filter(shown).map { row(it).copy(meta = BookShelves.bookMeta(it)) }
            val packRows = KiwixList.group(packs).sortedBy { it.title.lowercase() }.map(::packRow)
            val rows = books + packRows
            if (rows.isNotEmpty()) add(Section(BOOK_RESULTS, rows, heading = UiText.Res("sources_group_books")))
            return
        }
        for (shelf in BookShelves.ORDER) {
            val onShelf = packs.filter { BookShelves.shelfOf(it) == shelf }
            val (gutenbergPacks, others) = onShelf.partition(::isGutenberg)
            val rows = buildList {
                if (shelf == app.granger.core.catalog.Shelves.LITERATURE && current.presets.none { p -> p.items.isNotEmpty() && p.items.all { current.item(it) is BookEntry } }) {
                    val grangerBooks = current.books.filter(shown)
                    if (grangerBooks.isNotEmpty()) {
                        add(
                            ItemRow(
                                "scope:${CatalogScope.GRANGER}", "Granger Classics", UiText.Raw(""), UiText.Raw(""), 0L, ItemStatus.NotInstalled, null,
                                opensScope = CatalogScope.GRANGER,
                                meta = UiText.Plural("common_books", grangerBooks.size, grangerBooks.size),
                            ),
                        )
                    }
                }
                if (gutenbergPacks.isNotEmpty()) {
                    val subjects = gutenbergPacks.count { !it.zimName.endsWith("_all") }.takeIf { it > 0 } ?: gutenbergPacks.size
                    add(
                        ItemRow(
                            "scope:${CatalogScope.GUTENBERG}:$shelf", GutenbergNames.PROVIDER, UiText.Raw(""), UiText.Raw(""), 0L, ItemStatus.NotInstalled, null,
                            opensScope = CatalogScope.GUTENBERG,
                            meta = BookShelves.gutenbergMeta(subjects, gutenbergPacks.count { status(it) in installed }),
                        ),
                    )
                }
                // A set's one row (Plan KB2 Task 3.2): "693 books · 1.2 GB · African Storybook Initiative", opening its screen.
                addAll(
                    sets.filter { BookShelves.shelfOf(it) == shelf }.map { set ->
                        ItemRow(
                            "set:${set.id}", set.title(phoneLanguage()), UiText.Raw(""), UiText.Raw(set.description), 0L,
                            ItemStatus.NotInstalled, null,
                            opensSet = set.id,
                            meta = BookShelves.setMeta(set, set.books.count { status(it) in installed }),
                        )
                    },
                )
                addAll(KiwixList.group(others).sortedBy { it.title.lowercase() }.map(::packRow))
            }
            // Literature stays, even empty, for the Granger sets the screen puts in it.
            if (rows.isNotEmpty() || shelf == app.granger.core.catalog.Shelves.LITERATURE) {
                add(Section(shelf, rows, heading = UiText.Res(BookShelves.headingKey(shelf))))
            }
        }
    }

    private fun catalogProblem(state: CatalogState): UiText? {
        if (state.catalog == null) {
            return if (state.error != null) UiText.Res("sources_catalog_unloaded") else null
        }
        return when (state.error) {
            CatalogError.NETWORK -> UiText.Res("sources_catalog_offline")
            CatalogError.BAD_SIGNATURE -> UiText.Res("sources_catalog_bad_signature")
            CatalogError.UNSUPPORTED_FORMAT -> UiText.Res("sources_catalog_unsupported")
            CatalogError.MALFORMED -> UiText.Res("sources_catalog_malformed")
            CatalogError.OLDER_THAN_CACHED, null -> null
        }
    }

    companion object {
        /** Rows a folded section shows before Show all. */
        const val FOLDED_ROWS = 8
        // The keys of the sections the screen names itself; each shows its own heading (Section.heading).
        const val RECOMMENDED = "Recommended"
        const val SUBJECTS = "Subjects"
        const val EVERYTHING = "Everything"
        const val LIBRARIES = "Libraries"
        const val AI_MODELS = "AI models"
        /** A Library shelf's one list of packs (Plan LB). */
        const val SHELF_PACKS = "Shelf packs"
        /** Get more → Books' one section while searching (Plan KB2 Task 4.1). */
        const val BOOK_RESULTS = "Book results"
        /** A book set's level sections' keys, "level-2" (Plan KB2 Task 3.2); each shows "Level 2". */
        const val LEVEL_PREFIX = "level-"
        /** A subjects list's family token: "subjects:<set id>:<slice ZIM name>" (Plan WF Decision 4). */
        const val SUBJECTS_PREFIX = "subjects:"
        /**
         * Subjects that keep their own row in the Kiwix list (Plan WF Decision 4): WikiMed, Medicine's essential, in
         * every language (Plan L3: `wikipedia_es_medicine`).
         */
        private val OWN_ROW_SUBJECTS = Regex("^wikipedia_[a-z]{2,3}_medicine$")

        fun ownRow(zimName: String): Boolean = OWN_ROW_SUBJECTS.matches(zimName)

        /** The catalog's code for a pack in many languages: it shows in every language's list. */
        private const val MULTILINGUAL = "mul"
        private val PICTURES = listOf("maxi", "nopic", "mini")
        private const val GUTENBERG_SUFFIX = " · Project Gutenberg"
        /**
         * Classics volumes (spec 2026-11-21): [presets] with each collection's volumes ([Preset.setOf]) right after it in
         * catalog order, or ([withVolumes] false, Get more → Books) without them. A volume whose collection isn't in
         * [presets] stays where it is.
         */
        fun nestVolumes(presets: List<app.granger.core.catalog.Preset>, withVolumes: Boolean): List<app.granger.core.catalog.Preset> {
            val ids = presets.mapTo(HashSet()) { it.id }
            val (volumes, tops) = presets.partition { it.setOf.isNotEmpty() && it.setOf in ids }
            if (!withVolumes) return tops
            val bySet = volumes.groupBy { it.setOf }
            return tops.flatMap { listOf(it) + bySet[it.id].orEmpty() }
        }

        /** Granger's collection presets, one per knowledge language (Plan L3). */
        private val GRANGER_PRESETS = app.granger.core.library.FilingKeys.GRANGER_COLLECTIONS.values.toSet()

        /** The family table's categories (tools/catalog-gen/kiwix_families.json); any other sorts after, by name. */
        private val CATEGORY_ORDER = listOf(
            "Medical", "Reference", "Religion & Philosophy", "Literature & Drama", "Science & Math", "How-to",
            "Regional", "Q&A", "Maps", "Programming", "Games & Hobbies", "Other",
        )

        private fun categoryRank(category: String) = CATEGORY_ORDER.indexOf(category).let { if (it < 0) Int.MAX_VALUE else it }
    }
}
