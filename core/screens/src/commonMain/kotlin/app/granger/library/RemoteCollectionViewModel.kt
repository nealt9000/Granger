package app.granger.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.granger.UiText
import app.granger.core.library.Book
import app.granger.core.library.BookFormat
import app.granger.core.library.Loose
import app.granger.core.library.ManifestItem
import app.granger.online.Availability
import app.granger.online.RemoteCollection
import app.granger.screens.ioDispatcher
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One book of a collection read online (Plan BK). [mark] is where it lives: on this phone, saved for now, or online (null). */
data class RemoteBookRow(
    val key: String,
    val bookId: String,
    val title: String,
    val author: String,
    val bytes: Long,
    val format: BookFormat,
    val mark: Availability?,
    /** Its reading edition's title, when Granger made one. */
    val edition: String?,
    /** The reading edition's catalog book id: a tap opens it, and "Original scan" the pack's file. */
    val editionId: String? = null,
    /** The reading edition's size, shown in place of the scan's. */
    val editionBytes: Long = 0,
    /** Whether it can be read online: the list says where its bytes are. */
    val readable: Boolean,
    /** A textbook's page count (Plan LB3); 0 for a file. */
    val pages: Int = 0,
) {
    /**
     * A textbook (Plan LB3) has no file to read by range: it reads from the kept pack only (design 8, online, isn't
     * built), so a tap on it offers to keep the pack.
     */
    val textbook: Boolean get() = format == BookFormat.TEXTBOOK
}

/** A section of the collection, in the list's order; [name] blank for the books before the first section. */
data class RemoteSection(val name: String, val rows: List<RemoteBookRow>)

/** A book coming down from the pack: [done] of [total] bytes. */
data class Opening(val key: String, val title: String, val done: Long, val total: Long, val thenKeep: Boolean)

/** The question before a big book comes down (builder's call 7: over 50 MB). */
data class BigAsk(val key: String, val title: String, val bytes: Long, val overCap: Boolean)

data class RemoteCollectionUi(
    val loading: Boolean = true,
    /** The list couldn't be had (offline with none saved, or it didn't check out). */
    val noList: Boolean = false,
    val title: String = "",
    val provider: String = "",
    val packBytes: Long = 0,
    val total: Int = 0,
    val kept: Int = 0,
    val sections: List<RemoteSection> = emptyList(),
    val filter: String = "",
    val opening: Opening? = null,
    val bigAsk: BigAsk? = null,
    /** The whole collection is queued to come to this phone. */
    val packQueued: Boolean = false,
    /** The whole collection is on this phone: its own screen is the one to read it from. */
    val packHere: Boolean = false,
    val online: Boolean = true,
    /** Over the very large line (Plan LB call 3, G7): browsing and single books lead; the whole pack is in the … menu. */
    val veryLarge: Boolean = false,
    /** The phone's free space, for the … menu's Keep the whole pack (null when unknown). */
    val freeBytes: Long? = null,
    /** The pack on Kiwix's own online library, for Open the pack's own pages; null when Kiwix doesn't host it. */
    val previewUrl: String? = null,
    /** What the catalog says of the pack, for About this pack. */
    val about: String = "",
    /** The pack's books on this phone (Kept from this pack, on a very large pack). */
    val keptRows: List<RemoteBookRow> = emptyList(),
    /** Each section's Keep all (builder's call 10), by section name, on a very large pack with sections. */
    val sectionKeeps: Map<String, SectionKeep> = emptyMap(),
    /** The question before a section is kept: its count and size, or its count alone when sizes aren't known. */
    val sectionAsk: SectionKeep? = null,
    /** A section being kept, book by book. */
    val keeping: SectionProgress? = null,
    /** Sections whose Keep all was said yes to while another was being kept: they follow, in order. */
    val queued: List<String> = emptyList(),
)

/** A section being kept (builder's call 10): [done] of [total] books. */
data class SectionProgress(val name: String, val done: Int, val total: Int)

/** What the screen does once: open a book, or say something. */
sealed interface RemoteEvent {
    data class Open(val bookId: String, val title: String) : RemoteEvent
    data class Say(val text: UiText) : RemoteEvent
    /** A textbook tapped before its pack is kept (Plan LB3 round 3): ask to keep the whole pack, as Keep does. */
    data object AskKeepPack : RemoteEvent
    /** A textbook tapped once its pack is here: the installed pack's own collection opens. */
    data object OpenInstalled : RemoteEvent
}

/**
 * A book pack's collection before (or without) the pack (Plan BK Task 4): its list, read online and kept in Saved for
 * now; each book's mark from the library's rows; opening one reads it from the pack by range; Keep this book keeps it on
 * its own; Keep the whole collection is the pack's download. Shared since Plan I5 Task 2.
 */
class RemoteCollectionViewModel(
    private val load: suspend () -> RemoteCollection?,
    books: Flow<List<Book>>,
    private val read: suspend (key: String, progress: (Long, Long) -> Unit) -> String?,
    private val keepBook: suspend (bookId: String) -> Boolean,
    private val keepPack: suspend () -> Boolean,
    /** Opens a reading edition (a catalog book) without keeping it; its library id, or null. */
    private val readEdition: suspend (editionId: String) -> String? = { null },
    /** Keeps a reading edition: the catalog book's ordinary download. */
    private val keepEdition: suspend (editionId: String) -> Boolean = { false },
    packQueued: Flow<Boolean>,
    private val capBytes: () -> Long,
    private val online: () -> Boolean,
    private val io: CoroutineDispatcher = ioDispatcher,
    /** Whether the pack is installed (Plan BK: then every book is on this phone). */
    packHere: Flow<Boolean> = kotlinx.coroutines.flow.flowOf(false),
    /** The phone's free space for downloads, for the very large pack's … menu (Plan LB); null when unknown. */
    private val freeBytes: () -> Long? = { null },
    /** Where a section's books are kept, one by one, so leaving the screen doesn't stop it (the app's scope); null keeps them here. */
    private val background: kotlinx.coroutines.CoroutineScope? = null,
    /**
     * The pack's catalog entry, for the screen when its list can't be had (Plan LB3 round 3): its title and size, so
     * Keep the whole collection is still offered; null when the catalog doesn't name it.
     */
    private val entry: suspend () -> app.granger.core.catalog.PackEntry? = { null },
) : ViewModel() {
    private val remote = MutableStateFlow<RemoteCollection?>(null)
    private val state = MutableStateFlow(RemoteCollectionUi(online = online()))
    private val events = Channel<RemoteEvent>(Channel.BUFFERED)
    private var job: Job? = null

    val event: Flow<RemoteEvent> = events.receiveAsFlow()

    /** The library's rows for this collection's books, by id, with whether each one's file is here. */
    private val held = combine(remote, books) { r, all ->
        if (r == null) emptyMap() else {
            val prefix = r.bookId(r.items.firstOrNull() ?: return@combine emptyMap()).substringBeforeLast('/') + "/"
            val editions = r.items.mapNotNullTo(HashSet()) { it.edition?.id?.takeIf(String::isNotBlank)?.let(::editionBookId) }
            all.filter { it.id.startsWith(prefix) || it.id in editions }.associate { it.id to markOf(it) }
        }
    }.flowOn(io)

    private val pack = combine(packQueued, packHere) { queued, here -> queued to here }

    val ui: StateFlow<RemoteCollectionUi> = combine(state, remote, held, pack) { s, r, marks, (queued, here) ->
        if (r == null) return@combine s.copy(packQueued = queued && !here, packHere = here)
        val onPhone = Availability.OnPhone(full = true)
        val rows = r.items.filter { it.partOf == null }.map { item ->
            val editionId = item.edition?.id?.takeIf(String::isNotBlank)
            val mark = if (editionId != null) marks[editionBookId(editionId)] else marks[r.bookId(item)]
            rowOf(r, item, if (here && editionId == null) onPhone else mark)
        }.distinctBy { it.editionId ?: "key:${it.key}" } // parts one reading edition replaces are that one book (walkthrough 1)
        val shown = if (s.filter.isBlank()) rows else rows.filter { it.title.contains(s.filter, true) || it.author.contains(s.filter, true) }
        val order = r.collection.groups
        val groupOf = r.items.associate { it.key to it.groupName }
        val sections = shown.groupBy { groupOf[it.key].orEmpty() }
            .entries.sortedBy { (name, _) -> if (name.isBlank()) -1 else order.indexOf(name).let { if (it < 0) order.size else it } }
            .map { (name, list) -> RemoteSection(name, list) }
        val veryLarge = LibraryShelves.isVeryLarge(r.pack.sizeBytes)
        // Keep all for each named section (builder's call 10), on a very large pack that isn't here.
        // A textbook isn't kept on its own (it reads from the kept pack), so it's never in a section's Keep all.
        val keeps = if (!veryLarge || here) emptyMap() else {
            val all = rows.filterNot { it.textbook }.groupBy { groupOf[it.key].orEmpty() }
            all.filterKeys { it.isNotBlank() }.mapValues { (name, list) -> SectionKeep.of(name, list) }
        }
        s.copy(
            loading = false, title = r.collection.title.ifBlank { r.pack.title }, provider = r.collection.provider.ifBlank { r.pack.provider },
            packBytes = r.pack.sizeBytes, total = rows.size, kept = rows.count { it.mark is Availability.OnPhone },
            sections = sections, packQueued = queued && !here, packHere = here,
            veryLarge = veryLarge, freeBytes = freeBytes(), previewUrl = app.granger.sources.KiwixList.previewUrl(r.pack),
            about = r.pack.description, keptRows = if (here) emptyList() else rows.filter { it.mark is Availability.OnPhone },
            sectionKeeps = keeps,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RemoteCollectionUi(online = online()))

    init {
        fetch()
    }

    /**
     * Reads the list. When it can't be had (offline with none saved, no list in the catalog, or one that doesn't check
     * out), the screen keeps the catalog's title and size, so Keep the whole collection is still there (Plan LB3 round 3).
     */
    private fun fetch() {
        viewModelScope.launch {
            val got = runCatching { load() }.getOrNull()
            if (got != null) {
                state.value = state.value.copy(noList = false)
                remote.value = got
                return@launch
            }
            val pack = runCatching { entry() }.getOrNull()
            state.value = state.value.copy(
                loading = false, noList = true, online = online(),
                title = pack?.title ?: state.value.title, provider = pack?.provider ?: state.value.provider,
                packBytes = pack?.sizeBytes ?: state.value.packBytes,
                veryLarge = pack != null && LibraryShelves.isVeryLarge(pack.sizeBytes), freeBytes = freeBytes(),
                previewUrl = pack?.let { app.granger.sources.KiwixList.previewUrl(it) }, about = pack?.description.orEmpty(),
            )
        }
    }

    /** Try again, when the list couldn't be had (Retry). */
    fun retry() {
        if (remote.value != null || state.value.loading) return
        state.value = state.value.copy(loading = true, noList = false)
        fetch()
    }

    fun setFilter(text: String) {
        state.value = state.value.copy(filter = text)
    }

    /** Taps a book: its reading edition when there is one, else the book, asking first when it's big and not here yet. */
    fun open(row: RemoteBookRow, thenKeep: Boolean = false) {
        if (state.value.opening != null) return
        if (row.textbook) {
            textbook()
            return
        }
        val edition = row.editionId
        if (edition != null && !thenKeep) {
            openEdition(row, edition)
            return
        }
        if (row.mark == null && row.bytes > BIG_BYTES && state.value.bigAsk == null) {
            state.value = state.value.copy(bigAsk = BigAsk(row.key, row.title, row.bytes, overCap = row.bytes > capBytes()))
            return
        }
        start(row.key, row.title, row.bytes, thenKeep)
    }

    /** "Original scan": the pack's own file, read by range, even when there's a reading edition. */
    fun openOriginal(row: RemoteBookRow) = open(row.copy(editionId = null))

    private fun openEdition(row: RemoteBookRow, editionId: String) {
        state.value = state.value.copy(opening = Opening(row.key, row.edition ?: row.title, 0, 0, thenKeep = false))
        job = viewModelScope.launch {
            val id = readEdition(editionId)
            state.value = state.value.copy(opening = null)
            job = null
            if (id == null) say(COULDNT_OPEN) else events.send(RemoteEvent.Open(id, row.edition ?: row.title))
        }
    }

    /** The big-book question's answers. */
    fun answerBig(read: Boolean, keep: Boolean) {
        val ask = state.value.bigAsk ?: return
        state.value = state.value.copy(bigAsk = null)
        if (read || keep) start(ask.key, ask.title, ask.bytes, thenKeep = keep)
    }

    /** Keep this book: a reading edition is the catalog book's download; a pack book is read first, then kept on its own. */
    fun keep(row: RemoteBookRow) {
        if (row.mark is Availability.OnPhone) return
        if (row.textbook) {
            textbook()
            return
        }
        row.editionId?.let { id ->
            viewModelScope.launch { say(if (keepEdition(id)) KEPT else COULDNT_KEEP) }
            return
        }
        if (row.mark == Availability.Saved) {
            viewModelScope.launch { say(if (keepBook(row.bookId)) KEPT else COULDNT_KEEP) }
            return
        }
        if (row.bytes > BIG_BYTES) {
            state.value = state.value.copy(bigAsk = BigAsk(row.key, row.title, row.bytes, overCap = row.bytes > capBytes()))
            return
        }
        start(row.key, row.title, row.bytes, thenKeep = true)
    }

    fun cancel() {
        job?.cancel()
        job = null
        state.value = state.value.copy(opening = null)
    }

    /** A section's Keep all: asks first, with the count and, when known, the size (builder's call 10). */
    fun askKeepSection(name: String) {
        val offer = ui.value.sectionKeeps[name]?.takeIf { it.count > 0 } ?: return
        if (state.value.keeping?.name == name || name in state.value.queued) return
        state.value = state.value.copy(sectionAsk = offer)
    }

    /**
     * The section question's answer: [keep] keeps its books one by one, as Keep this book keeps one (a reading edition
     * as the catalog book, a book read online already as itself, any other read from the pack first), so each can be
     * removed on its own. It runs in [background] when given, so leaving the screen doesn't stop it.
     */
    fun answerSection(keep: Boolean) {
        val ask = state.value.sectionAsk ?: return
        state.value = state.value.copy(sectionAsk = null)
        if (!keep) return
        if (remote.value == null) return
        val rows = ui.value.sections.flatMap { it.rows }.associateBy { it.key }
        val todo = ask.keys.mapNotNull { rows[it] }
        if (todo.isEmpty()) return
        // Tester feedback 2026-12-14: say at once that it's begun, and let other sections queue behind it, so a tap
        // never only greys the buttons out.
        (background ?: viewModelScope).launch {
            val first = sectionLock.withLock {
                sectionQueue.addLast(ask.name to todo)
                val idle = !sectionsRunning
                sectionsRunning = true
                state.update { if (idle) it.copy(keeping = SectionProgress(ask.name, 0, todo.size)) else it.copy(queued = it.queued + ask.name) }
                idle
            }
            say(UiText.Plural(if (first) "lb_section_keeping" else "lb_section_queued", todo.size, todo.size))
            if (first) runSections()
        }
    }

    private val sectionLock = kotlinx.coroutines.sync.Mutex()
    private val sectionQueue = ArrayDeque<Pair<String, List<RemoteBookRow>>>()
    private var sectionsRunning = false

    /** Keeps the queued sections one after another, each book on its own, then says how each went. */
    private suspend fun runSections() {
        while (true) {
            val (name, todo) = sectionLock.withLock {
                sectionQueue.removeFirstOrNull().also {
                    if (it == null) { sectionsRunning = false; state.update { s -> s.copy(keeping = null) } }
                    else state.update { s -> s.copy(keeping = SectionProgress(it.first, 0, it.second.size), queued = s.queued - it.first) }
                }
            } ?: break
            var failed = 0
            todo.forEachIndexed { i, row ->
                val ok = runCatching {
                    when {
                        row.editionId != null -> keepEdition(row.editionId)
                        row.mark == Availability.Saved -> keepBook(row.bookId)
                        else -> read(row.key) { _, _ -> }?.let { keepBook(it) } ?: false
                    }
                }.getOrDefault(false)
                if (!ok) failed++
                state.update { it.copy(keeping = SectionProgress(name, i + 1, todo.size)) }
            }
            say(if (failed == 0) UiText.Plural("lb_section_kept", todo.size, todo.size) else COULDNT_KEEP)
        }
    }

    /**
     * A textbook's tap (Plan LB3 round 3): reading one before the pack is kept isn't built (design 8), so it offers to
     * keep the whole pack; once the pack is coming it says so, and once it's here its own collection opens.
     */
    private fun textbook() {
        val now = ui.value
        viewModelScope.launch {
            when {
                now.packHere -> events.send(RemoteEvent.OpenInstalled)
                now.packQueued -> say(QUEUED)
                else -> events.send(RemoteEvent.AskKeepPack)
            }
        }
    }

    fun keepWholeCollection() {
        viewModelScope.launch { if (!keepPack()) say(COULDNT_KEEP) }
    }

    private fun start(key: String, title: String, bytes: Long, thenKeep: Boolean) {
        state.value = state.value.copy(opening = Opening(key, title, 0, bytes, thenKeep))
        job = viewModelScope.launch {
            val id = read(key) { done, total ->
                state.value.opening?.takeIf { it.key == key }?.let { state.value = state.value.copy(opening = it.copy(done = done, total = total)) }
            }
            state.value = state.value.copy(opening = null)
            job = null
            when {
                id == null -> say(COULDNT_OPEN)
                thenKeep -> say(if (keepBook(id)) KEPT else COULDNT_KEEP)
                else -> events.send(RemoteEvent.Open(id, title))
            }
        }
    }

    private suspend fun say(text: UiText) = events.send(RemoteEvent.Say(text))

    private fun rowOf(r: RemoteCollection, item: ManifestItem, mark: Availability?) = RemoteBookRow(
        key = item.key, bookId = r.bookId(item), title = item.workTitle ?: item.title, author = item.author,
        bytes = item.bytes, format = item.format, mark = mark, edition = item.edition?.title, readable = item.zimOffset != null,
        editionId = item.edition?.id?.takeIf { it.isNotBlank() }, editionBytes = item.edition?.bytes ?: 0,
        pages = if (item.format == BookFormat.TEXTBOOK) item.pageCount else 0,
    )

    companion object {
        /** Builder's call 7: a book over this asks before it comes down. */
        const val BIG_BYTES = 50L * 1024 * 1024

        private val KEPT = UiText.Res("bk_kept_notice")
        private val COULDNT_KEEP = UiText.Res("bk_couldnt_keep")
        private val COULDNT_OPEN = UiText.Res("bk_couldnt_open")
        private val QUEUED = UiText.Res("bk_keep_collection_queued")

        /** A reading edition's library id: the Granger book its catalog id names. */
        fun editionBookId(editionId: String) = app.granger.core.library.BookIds.of(app.granger.core.library.BookOrigin.GRANGER, editionId)

        /**
         * A library row's mark: kept, or the pack's own copy, is on this phone; read online is saved for now (a pack
         * book read online, or a Granger book opened without keeping, which is hidden).
         */
        fun markOf(book: Book): Availability? {
            if (SystemFileSystem.metadataOrNull(Path(book.filePath))?.isRegularFile != true) return null
            return when {
                book.loose == Loose.SAVED -> Availability.Saved
                book.origin == app.granger.core.library.BookOrigin.GRANGER && book.hidden -> Availability.Saved
                else -> Availability.OnPhone(full = true)
            }
        }
    }
}
