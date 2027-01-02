package app.granger.shared

import app.granger.core.catalog.Catalog
import app.granger.core.catalog.timeIndex
import app.granger.core.library.KeptArticle
import app.granger.core.library.collectionNames
import app.granger.core.library.LibraryDatabase
import app.granger.core.library.QidIndex
import app.granger.core.library.QidIndexes
import app.granger.core.library.SavedForNow
import app.granger.core.library.TimeIndex
import app.granger.core.library.TimeIndexes
import app.granger.core.library.openLibraryDatabase
import app.granger.core.online.OnlineStores
import app.granger.core.online.OnlineWikipediaArchive
import app.granger.core.online.WikimediaClient
import app.granger.online.ArticleAvailability
import app.granger.online.ArticleCopies
import app.granger.online.Availability
import app.granger.online.KeptStore
import app.granger.online.Keeper
import app.granger.online.OfflineStores
import app.granger.online.OnlineSources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import app.granger.core.library.isBookPack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import app.granger.core.library.withoutHidden
import app.granger.core.text.hex
import app.granger.core.text.sha1
import kotlinx.io.buffered
import kotlinx.io.files.SystemFileSystem
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import app.granger.search.searchForGroups

/**
 * The iPhone's library (Plan I3 Task 6), wired as `GrangerApp` wires Android's: the library database, Saved for now,
 * kept articles, Wikipedia online read through them, the marks, and the online index set once it's on the phone.
 * Everything lives under [dir] (Application Support), in the same layout as Android's files folder.
 *
 * Swift reads settings through the closures, so a change in Settings takes effect on the next call.
 */
class IosLibrary(
    private val dir: String,
    private val client: WikimediaClient,
    /** The languages Wikipedia online reads (the knowledge languages; on the iPhone, Settings' Wikipedia). */
    private val languages: () -> List<String>,
    /** The gate is open: the privacy line seen and Local only off. */
    private val gateOpen: () -> Boolean,
    /** Offline pictures: true for Save pictures (the default), false for Text only. */
    private val savePictures: () -> Boolean,
    /** Saved for now's cap, in megabytes. */
    private val savedCapMb: () -> Long,
    /** Keep adult topics out of suggestions (Plan AF; on by default). */
    private val keepAdultOff: () -> Boolean = { true },
    /** Where pictures for cards are cached (Caches/granger). */
    private val cacheDir: String = "$dir/cache",
    /** The app's version, for the User-Agent of the records' requests. */
    private val appVersion: String = "ios",
    /** Opens a pack file by its path: CoreKiwix through Swift's KiwixArchive (Plan I4 Task 5). */
    private val opener: (path: String) -> app.granger.core.zim.ZimOpenResult = { app.granger.core.zim.ZimOpenResult.Failed("no pack reader") },
    /** Where packs live: Documents/Packs, shown in the Files app (Plan I4 builder's call 2). */
    private val packsDir: String = "$dir/Packs",
    /** Whether the network now is Wi-Fi (unmetered), and whether any is up: the download queue's network rule. */
    private val unmetered: () -> Boolean = { true },
    private val connected: () -> Boolean = { true },
    /** Big downloads on Wi-Fi only (Settings; on by default, as Android's). */
    private val wifiOnly: () -> Boolean = { true },
    /**
     * Where books live (Plan I5 Task 5): Documents/Books, shown in the Files app as packs are, since books are yours
     * (Android keeps them in its files folder on each volume, `books/`). Imports go in `imports/`, pack copies in
     * `packs/`, `gutenberg/`, `nautilus/` and `kiwix/`.
     */
    private val booksDir: String = "$dir/books",
    /** Page 1 of a PDF as a PNG, for its cover (PDFKit from Swift). */
    private val pdfCovers: app.granger.core.library.PdfCovers = app.granger.core.library.PdfCovers.NONE,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Stored paths made right for today's container before anything opens the databases (Plan I8 G8): iOS moves the
     * container on reinstalls and updates. The number of values rewritten this launch (0 when nothing moved).
     */
    val containerPathsMoved: Int = ContainerPaths.atLaunch(dir, platform.Foundation.NSHomeDirectory())

    val database: LibraryDatabase = openLibraryDatabase("$dir/library.db")
    val saved = SavedForNow("$dir/saved") { app.granger.screens.nowMillis() }
    val kept = KeptStore("$dir/kept", database.keptArticleDao(), scope)

    private val _version = MutableStateFlow(0)
    /** Moves whenever something is kept, removed or saved, so marks on screen are worked out again. */
    val version: StateFlow<Int> get() = _version

    private val stores = OfflineStores(
        saved, kept, savePictures = savePictures, capBytes = { savedCapMb() * 1024L * 1024 }, pageSaved = { _version.value++ },
    )

    // ---- Packs (Plan I4 Task 5): the shared PackLibrary over Documents/Packs, as Android's RoomLibrary over its folders.

    val packLibrary = app.granger.core.library.PackLibrary(database, opener, { listOf(packsDir) }, now = { app.granger.screens.nowMillis() })

    /** The library's packs, every status, by title. */
    val packs: kotlinx.coroutines.flow.Flow<List<app.granger.core.library.Pack>> get() = packLibrary.packs

    /** Looks at Documents/Packs again: new files are opened and listed, gone ones marked missing. */
    suspend fun refreshPacks() {
        packLibrary.refresh()
        runCatching { attachBookManifests(downloads.records.first()) }
    }

    // ---- Downloads (Plan I4 Task 6): the shared queue, records and manager; the transfer is a URLSession background session.

    /** Where downloads go: Documents, with packs in Packs/ and what follows them under a hidden .granger/ (builder's call 2). */
    val downloadRoot: String = packsDir.trimEnd('/').substringBeforeLast('/')

    init {
        app.granger.core.downloads.DownloadLayout.packs = packsDir.trimEnd('/').substringAfterLast('/')
        app.granger.core.downloads.DownloadLayout.companions = ".granger/"
        // Catalog books and archive.org's under Documents/Books, with the reader's own (Plan I5 Task 7).
        app.granger.core.downloads.DownloadLayout.books = booksDir.trimEnd('/').substringAfterLast('/')
    }

    private val downloadDb = app.granger.core.downloads.openDownloadDatabase("$dir/downloads.db")
    private val downloadDao = downloadDb.downloadDao()

    /** The app's completion handler for the background session's events (UIApplication hands one to the app delegate). */
    var backgroundEventsDone: (() -> Unit)? = null

    val transfer = app.granger.core.downloads.UrlSessionTransfer(eventsDone = {
        val done = backgroundEventsDone
        backgroundEventsDone = null
        if (done != null) kotlinx.coroutines.MainScope().launch { done() }
    })

    private val queuePrefs = DefaultsQueuePrefs("downloads")

    /** Moves when a voice has been unpacked (Plan I5 Task 8), so the voice list looks again. */
    val voicesChanged = MutableStateFlow(0)

    /**
     * Debug builds and UI tests (Plan I6 Task 7): a stand-in for the transfer and for LibriVox's and archive.org's
     * answers, so a LibriVox download runs end to end with no network ([DebugLibriVox]). Null in normal use.
     */
    internal var debugTransfer: app.granger.core.downloads.FileTransfer? = null
    internal var debugHttp: app.granger.core.archive.ArchiveHttp? = null

    private val runnerTransfer = object : app.granger.core.downloads.FileTransfer {
        override suspend fun download(request: app.granger.core.downloads.DownloadRequest, partPath: String, onProgress: (Long) -> Unit) =
            (debugTransfer ?: transfer).download(request, partPath, onProgress)
    }

    /** Files a finished audio file (a LibriVox chapter, an archive.org track): set by [IosMusic], which owns the media downloader. */
    internal var onMediaInstalled: (suspend (app.granger.core.downloads.DownloadRecord) -> Unit)? = null

    private val runner = app.granger.core.downloads.DownloadRunner(downloadDao, runnerTransfer, onInstalled = { record ->
        if (record.kind == app.granger.core.downloads.ItemKind.AUDIO) {
            // A book's chapter or an album's track: the downloaded-media scan files it (Android's MediaDownloader.onFileInstalled).
            onMediaInstalled?.invoke(record)
        } else if (record.kind == app.granger.core.downloads.ItemKind.BOOK) {
            // A Granger Classic or an archive.org text joins the shelf (Android's fileBookRecord, Plan I5 Task 7).
            fileBookRecord(record)
        } else if (record.kind == app.granger.core.downloads.ItemKind.VOICE) {
            // The verified zip becomes .granger/voices/<id>/ and goes away (Android's VoiceUnpacker, Plan I5 Task 8).
            IosVoiceUnpacker.unpack(record.filePath).onFailure { logLine("Couldn't unpack the voice ${record.itemId}: ${it.message}") }
            voicesChanged.value++
        } else {
            packLibrary.fileReplaced(record.filePath)
            packLibrary.refresh()
        }
    })

    private val queue = app.granger.core.downloads.DownloadQueue(
        downloadDao, runner, queuePrefs, { debugTransfer != null || unmetered() }, connected = { debugTransfer != null || connected() },
    )

    private val scheduler = object : app.granger.core.downloads.DownloadScheduler {
        private var job: kotlinx.coroutines.Job? = null
        override fun ensure(unmeteredOnly: Boolean, offline: Boolean) {
            if (!queue.wake()) return
            if (job?.isActive == true) return
            job = scope.launch {
                // While the app runs, the queue works through its records, looking again when a retry or Wi-Fi is due.
                while (true) {
                    when (val rest = queue.drain()) {
                        is app.granger.core.downloads.QueueRest.Later -> kotlinx.coroutines.delay(rest.delayMillis.coerceIn(2_000, 60_000))
                        else -> break
                    }
                }
            }
        }
        override suspend fun stopRun(itemId: String) = queue.stopRun(itemId)
        override suspend fun stopQueue() = queue.stopRun(null)
        override fun isRunning(itemId: String) = queue.isRunning(itemId)
    }

    private val unmeteredNow = MutableStateFlow(unmetered())

    /** The download manager the screens use (Get more, the downloads card, Outfitting), as Android's DownloadManager. */
    val downloads: app.granger.core.downloads.Downloads = app.granger.core.downloads.DownloadManager(
        downloadDao, scheduler, queuePrefs, queue.progress, unmeteredNow,
    )

    // A sidecar kind downloads only once a feature reads it (Android's sidecarWanted): the Classics' links and the packs'
    // QID indexes with the Linked Library.
    private val sidecars = app.granger.core.downloads.Sidecars(downloads, wifiOnly, wanted = { kind ->
        when (kind) {
            app.granger.core.downloads.SidecarKind.QID_INDEX, app.granger.core.downloads.SidecarKind.LINKS -> IosFeatures.LINKED_CLASSICS
            // Search vectors serve search by meaning: an iPhone without it doesn't fetch them (Android's includeVectors).
            app.granger.core.downloads.SidecarKind.VECTORS -> meaning.on
            else -> true
        }
    })

    /** The queue as the downloads card shows it: what downloads now, what waits, how much, how fast and how long. */
    val queueSummary: kotlinx.coroutines.flow.Flow<app.granger.core.downloads.QueueSummary> =
        kotlinx.coroutines.flow.combine(downloads.records, downloads.live) { records, live ->
            app.granger.core.downloads.DownloadQueueSummary.of(records, live, app.granger.screens.nowMillis(), mapOf(downloadRoot to app.granger.core.downloads.freeBytesAt(downloadRoot)))
        }

    // ---- Updates (GRA-243): Android's card, screen and daily check, now shared (`app.granger.updates`).

    val updatePrefs: app.granger.updates.UpdatePrefs = DefaultsUpdatePrefs()

    private val availableUpdates by lazy {
        app.granger.updates.AvailableUpdates(catalogSource, downloads, packLibrary, bookshelf, { listOf(downloadRoot) }, { null })
    }

    /** What's on the phone and out of date, as it changes: Home's card. */
    val updatesWaiting: kotlinx.coroutines.flow.Flow<List<app.granger.sources.PackUpdate>> get() = availableUpdates.flow

    /** The notification's "Update all", taken once by the Updates screen's model. */
    private val updateAllAsked = MutableStateFlow(false)
    fun askUpdateAll() { updateAllAsked.value = true }

    fun updates(): OwnedViewModel<app.granger.updates.UpdatesViewModel> = OwnedViewModel {
        app.granger.updates.UpdatesViewModel(
            availableUpdates, downloads, downloadPrefs, { app.granger.core.downloads.freeBytesAt(it) }, { !unmetered() }, updateAllAsked,
        )
    }

    /**
     * The daily check's rules (Android's UpdateCheck): [notify] when there is something new to say, [clear] when nothing
     * waits. Swift has already fetched the catalog and handed it to [catalogSource], so it isn't asked for again here.
     */
    suspend fun checkUpdates(mayNotify: Boolean, notify: (List<app.granger.sources.PackUpdate>) -> Unit, clear: () -> Unit) {
        val fetched = object : app.granger.core.catalog.CatalogSource by catalogSource {
            override suspend fun load() {}
            override suspend fun refresh() {}
        }
        app.granger.updates.UpdateCheck(
            { canFetchOnline() }, fetched, { availableUpdates.now() }, updatePrefs, { mayNotify }, notify, clear,
        ).run()
    }

    /**
     * UI tests (`-debugOldPack <catalog item id>`): the pack at [filePath] is recorded as an older download of [itemId],
     * so a catalog that lists another version of it offers an update.
     */
    suspend fun debugOldDownload(itemId: String, title: String, filePath: String, sizeBytes: Long) {
        val now = app.granger.screens.nowMillis()
        downloadDao.upsert(
            app.granger.core.downloads.DownloadRecord(
                itemId = itemId, hash = "0".repeat(64), kind = app.granger.core.downloads.ItemKind.PACK, title = title,
                urls = emptyList(), sizeBytes = sizeBytes, filePath = filePath, snapshotDate = "2000-01-01", wifiOnly = true,
                state = app.granger.core.downloads.DownloadState.INSTALLED, bytesDone = sizeBytes, createdAt = now, updatedAt = now,
            ),
        )
    }

    /** Big downloads on Wi-Fi only, as Settings has it now. */
    fun wifiOnlyNow(): Boolean = wifiOnly()

    /** Free bytes where downloads go. */
    fun freeBytes(): Long = app.granger.core.downloads.freeBytesAt(downloadRoot)

    /** Swift tells the queue the network changed (NWPathMonitor). */
    fun networkChanged() {
        unmeteredNow.value = unmetered()
        reach.value = canFetchOnline()
        scheduler.ensure(false)
    }

    /**
     * At start: the background session reconnected (tasks the system finished while the app was gone deliver now),
     * records left running go back to waiting and the queue starts; sidecars follow the packs whenever the records or
     * the catalog change, as Android's `followVectors` (Plan I8 G5: a catalog that came after the records waited for
     * the next download to change them).
     */
    fun startDownloads() {
        transfer.connect()
        scope.launch { runCatching { downloads.recover() } }
        // GRA-226: the book cards follow the catalog, again after each successful check, on their own so that a failed or
        // slow fetch holds nothing else up.
        scope.launch {
            catalogSource.state.filter { it.catalog != null }.map { it.catalog?.bookCards to it.fetchedAt }.distinctUntilChanged()
                .collect { (entry, _) -> bookCards.update(entry) }
        }
        scope.launch {
            combine(catalogSource.state.map { it.catalog }.distinctUntilChanged(), downloads.records) { c, r -> c to r }.collect { (c, records) ->
                runCatching { sidecars.reconcile(c, records) }
                // The embedder follows the first search vectors, once (Plan SQ Phase 6, Plan I7 call 6).
                if (meaning.on) runCatching { embedderDownloads.reconcile(c, records) }
                runCatching { attachBookManifests(records) }
            }
        }
    }

    internal val downloadPrefs = DefaultsDownloadPrefs("downloads")

    /** The embedder follows the first search vectors, once; the marker (UserDefaults) keeps a removal in Models. */
    private val embedderDownloads = app.granger.core.downloads.EmbedderDownloads(
        downloads, wifiOnly = wifiOnly,
        followed = { platform.Foundation.NSUserDefaults.standardUserDefaults.boolForKey(EMBEDDER_FOLLOWED) },
        markFollowed = { platform.Foundation.NSUserDefaults.standardUserDefaults.setBool(true, EMBEDDER_FOLLOWED) },
    )

    private val totalRamBytes: Long = platform.Foundation.NSProcessInfo.processInfo.physicalMemory.toLong()

    /**
     * Search by meaning (Plan I7 call 6): EmbeddingGemma 2 through Swift's LiteRT-LM, the packs' vector files and the
     * dense half of Best matches, as Android's. Swift sets [IosMeaning.natives] at start.
     */
    val meaning: IosMeaning = IosMeaning(
        totalRamBytes,
        records = { downloads.records.first() },
        catalogEmbedders = { catalog?.models.orEmpty().filter { it.role == app.granger.core.catalog.ModelRole.EMBEDDER }.mapTo(HashSet()) { it.id } },
        packs = { packLibrary.packs.first() },
        cacheDir = "$cacheDir/embedder",
        io = app.granger.screens.ioDispatcher,
    )

    /** The one place downloads go on the iPhone: Documents (its free space and Granger's share of it). */
    private val volumes = volumeAt(downloadRoot)

    /** [root] as the iPhone's one download volume: its free space and Granger's share of the disk. */
    @OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
    internal fun volumeAt(root: String) = app.granger.core.downloads.DownloadVolumes {
        val fm = platform.Foundation.NSFileManager.defaultManager
        val attrs = fm.attributesOfFileSystemForPath(downloadRoot, null)
        val total = (attrs?.get(platform.Foundation.NSFileSystemSize) as? platform.Foundation.NSNumber)?.longLongValue ?: 0L
        val granger = kotlinx.coroutines.runBlocking { downloads.records.first() }
            .filter { it.state == app.granger.core.downloads.DownloadState.INSTALLED }.sumOf { it.sizeBytes }
        listOf(app.granger.core.downloads.DownloadVolume(root, "This iPhone", false, freeBytes(), total, granger))
    }

    /**
     * Get more's source screen for [scope] (Plan I4 Task 6): the shared SourceViewModel Android's Get more runs, over the
     * iPhone's catalog, queue, packs and Documents. [domain] and [family] narrow it as Android's links do.
     */
    fun source(scope: app.granger.sources.CatalogScope, domain: String?, family: String?, bookSet: String?, shelf: String? = null): OwnedViewModel<app.granger.sources.SourceViewModel> =
        OwnedViewModel {
            app.granger.sources.SourceViewModel(
                scope = scope, catalog = catalogSource, downloads = downloads, library = packLibrary, volumes = volumes,
                prefs = downloadPrefs, appScope = scope_, books = bookshelf.books, removeBook = { id -> bookshelf.remove(id) },
                // The iPhone runs the embedder where Android would (Ask is off in every build).
                canRun = { IosMeaning.canRun(it, totalRamBytes) }, askOn = false, meaningSearch = meaning.on,
                countsDocuments = { pack -> pack.isBookPack },
                io = app.granger.screens.ioDispatcher, domain = domain, family = family,
                knowledge = kotlinx.coroutines.flow.flowOf(languages()), voiceTitle = null, bookSet = bookSet, shelf = shelf,
            )
        }

    private val scope_: CoroutineScope get() = scope

    // ---- Your sources (Plan I4 Task 7): Explore's list of what the library reads, as Android's Browse lists it.

    /**
     * The packs by knowledge area (the catalog entry's readiness domain, in the catalog's order), then Other, then map
     * files last; book packs are left out (their way in is their books). Each with how many PDFs and EPUBs it holds.
     * Blocking: opens each pack to read its counts.
     */
    fun yourSources(): List<SourceGroup> {
        val packs = kotlinx.coroutines.runBlocking { packLibrary.packs.first() }.filterNot { it.isBookPack }
        val c = catalog
        val domains = c?.readiness?.domains.orEmpty()
        fun domainOf(p: app.granger.core.library.Pack): String? =
            app.granger.library.catalogEntryOf(p, c)?.domain?.ifBlank { null }
        fun row(p: app.granger.core.library.Pack) = SourceRow(
            p, files = if (p.status == app.granger.core.library.PackStatus.OK) packLibrary.archive(p.id)?.metadata?.counter?.let(app.granger.core.library.PackFiles::count) ?: 0 else 0,
            map = p.name.startsWith("maps_"),
        )
        val (maps, rest) = packs.partition { it.name.startsWith("maps_") }
        val known = domains.mapTo(HashSet()) { it.id }
        val language = languages().firstOrNull() ?: "en"
        val byDomain = rest.groupBy { domainOf(it)?.takeIf { d -> d in known } ?: "other" }
        return (domains.map { d -> SourceGroup(d.id, d.title(language), byDomain[d.id].orEmpty().sortedBy { it.title.lowercase() }.map(::row)) } +
            SourceGroup("other", "Other", byDomain["other"].orEmpty().sortedBy { it.title.lowercase() }.map(::row)) +
            SourceGroup("map-files", "Maps", maps.sortedBy { it.title.lowercase() }.map(::row))
            ).filter { it.rows.isNotEmpty() }
    }

    /** What's installed with its source and licence (Settings → About → Sources and licences, GRA-206). Blocking. */
    fun credits(): List<app.granger.credits.CreditGroup> = kotlinx.coroutines.runBlocking {
        app.granger.credits.installedCredits(catalog, downloads.records.first(), packLibrary.packs.first(), bookshelf.books.first())
    }

    /** A pack's PDFs and EPUBs, A–Z (Files in this pack); null when it can't be listed. Blocking: walks the whole ZIM. */
    fun packFiles(packId: String): List<app.granger.core.library.PackFile>? = packLibrary.archive(packId)?.let(app.granger.core.library.PackFiles::list)

    /** Removes a pack: its file, row, bookmarks and places (Android's Remove in Browse). */
    suspend fun removePack(packId: String): Boolean = packLibrary.remove(packId)

    /**
     * Which packs are book collections (Android's BookManifests.attach, Plan KB2): a pack whose installed `.gbooks`
     * sidecar passes its check against the pack's checksum gets that manifest; a pack with none that is plainly a
     * container of PDFs and EPUBs is listed by its files; any other keeps none.
     */
    suspend fun attachBookManifests(records: List<app.granger.core.downloads.DownloadRecord>) {
        val installed = records.filter { it.state == app.granger.core.downloads.DownloadState.INSTALLED }
        val byItem = installed.associateBy { it.itemId }
        val manifests = installed.filter { app.granger.core.downloads.SidecarKind.ofItem(it.itemId) == app.granger.core.downloads.SidecarKind.BOOK_MANIFEST }
            .mapNotNull { m ->
                val parent = app.granger.core.downloads.SidecarKind.BOOK_MANIFEST.parentOf(m.itemId)?.let(byItem::get) ?: return@mapNotNull null
                if (!app.granger.core.library.BookManifest.verify(m.filePath, parent.hash)) return@mapNotNull null
                parent.filePath to m.filePath
            }.toMap()
        val dao = database.packDao()
        for (pack in packLibrary.packs.first()) {
            val want = manifests[pack.filePath] ?: debugManifests[pack.filePath.substringAfterLast('/')] ?: run {
                if (pack.status != app.granger.core.library.PackStatus.OK) return@run pack.bookManifest
                // Gutenberg and nautilus packs are book packs by their scraper; only a plain Kiwix website can be a container.
                if (pack.copy(bookManifest = null).isBookPack) return@run null
                val counter = packLibrary.archive(pack.id)?.metadata?.counter.orEmpty()
                if (app.granger.core.library.BookFiles.isContainer(counter)) app.granger.core.library.Pack.BOOK_FILES else null
            }
            if (want != pack.bookManifest) dao.setBookManifest(pack.id, want)
        }
    }

    /** A book pack's books (Gutenberg, nautilus, a manifest's or a container's files), in its own order; null otherwise. */
    fun packBooks(packId: String): List<app.granger.core.library.PackBookEntry>? {
        val pack = kotlinx.coroutines.runBlocking { packLibrary.packs.first() }.firstOrNull { it.id == packId } ?: return null
        val archive = packLibrary.archive(packId) ?: return null
        return app.granger.core.library.PackBookList.list(pack, archive)
    }

    /** The book packs on this iPhone (shown as collections of their books; reading them comes with the Library, I5). */
    fun bookPacks(): List<app.granger.core.library.Pack> =
        kotlinx.coroutines.runBlocking { packLibrary.packs.first() }.filter { it.isBookPack && it.status == app.granger.core.library.PackStatus.OK }.sortedBy { it.title.lowercase() }

    /**
     * Each installed pack's set and rank from the catalog (Plan WF Decision 6, Plan I7 Task 7b): while a smaller slice of
     * a set and a bigger one are both here, the smaller one's hits for articles the bigger has are left out of Search,
     * as on Android.
     */
    val packSlices: app.granger.core.library.PackSlices = app.granger.sources.CatalogPackSlices { catalog }

    /** The music and audiobooks in memory, for Best matches' media cards and CarPlay's search (Android's `mediaIndex`). */
    val mediaIndex: app.granger.core.library.MediaIndex by lazy { app.granger.core.library.MediaIndex(media, scope) }

    /**
     * The keyword side of Best matches, as Android's `LibraryPassageFinder` (Plan I7 Task 7a): the packs' full text, and
     * the books' passages from the book index with the shelf's books and their collections. Since Plan I7 Task 7b also
     * the media cards (an album or audiobook, at most two), the Wiktionary reader (the Define card) and the slices.
     */
    private val passageFinder by lazy {
        app.granger.core.library.PackPassageFinder(
            library = packLibrary,
            bookSearch = app.granger.core.library.BookIndexPassageSearch(bookIndex),
            books = { bookshelf.books.first() },
            collections = { shelves.collectionNames() },
            media = { words, languages -> app.granger.core.library.mediaCardPassages(mediaIndex, MEDIA_CARDS, words, languages) },
            slices = packSlices,
            dictionary = app.granger.core.library.DictionaryEntry::hit,
        )
    }

    /**
     * Search's Define card (Plan SQ Task 5.4, Plan I7 Task 7b): a one-word query's entry in the first installed
     * Wiktionary, one in the word's language first, as Android's `WordEntry`; null for any other query or none found.
     */
    suspend fun wordEntry(query: String): app.granger.core.research.Passage? {
        val q = query.trim()
        if (!app.granger.search.SearchDefine.isOneWord(q)) return null
        return runCatching { passageFinder.entry(q, app.granger.core.research.ResearchLanguage.of(q)) }.getOrNull()
    }

    /** The Define card's line from an entry's text (Android's `SearchRows.defineText`). */
    fun defineText(entry: String): String = app.granger.search.SearchDefine.text(entry)

    /** The Define card's label and its foot naming the Wiktionary (Android's search_define, search_define_source). */
    fun defineLabel(): app.granger.UiText = app.granger.search.SearchDefine.label
    fun defineSource(packTitle: String): app.granger.UiText = app.granger.search.SearchDefine.source(packTitle)

    /** Vectors for the books you add, made here in the background while search by meaning is on (Android's Plan R2 Task 9). */
    val bookVectors by lazy {
        app.granger.core.library.BookVectors(
            bookshelf, "$dir/vectors-own",
            embed = { docs -> meaning.embedDocuments(docs) },
            embedderSha = { meaning.bookVectorsSha() },
            io = app.granger.screens.ioDispatcher,
            log = ::logLine,
        )
    }

    /** The dense half of Best matches: the packs' and books' vector files, Android's shared finder. */
    private val denseFinder by lazy {
        app.granger.core.library.DensePassageFinder(
            packLibrary, bookshelf, shelves,
            app.granger.core.library.CombinedVectorSources(meaning.sources, bookVectors.sources),
            unescape = { app.granger.librivox.decodeEntities(it) },
            io = app.granger.screens.ioDispatcher,
            slices = packSlices,
        )
    }

    /** The query's vector, computed once for Best matches and the book cards (GRA-226). */
    private val queryVectors by lazy { app.granger.search.SharedEmbedding { q -> meaning.embed(q) } }

    /** GRA-226: the book cards the catalog names, fetched only while the gate is open. */
    private val bookCards by lazy {
        val fetch = app.granger.core.online.UrlSessionFetch(userAgent = GrangerCoreEntry.userAgent(appVersion))
        app.granger.search.BookCards(
            dir = "$dir/catalog/book-cards",
            fetch = { url, max -> if (!canFetchOnline()) null else fetch.get(url, noCache = false)?.takeIf { it.code == 200 && it.body.size <= max }?.body },
            io = app.granger.screens.ioDispatcher,
        )
    }

    /** Search's "Books that match" (GRA-226), Android's. */
    private val bookCardFinder by lazy {
        app.granger.search.BookCardFinder(
            cards = bookCards, catalog = catalogSource, shelf = bookshelf.books, downloads = downloads,
            embed = { q -> queryVectors.of(q, app.granger.search.SharedEmbedding.Asker.CARDS) },
            embedder = { meaning.bookVectorsSha() }, root = { downloadRoot }, wifiOnly = { wifiOnlyNow() },
        )
    }

    /** A new or found book: its words are indexed first, so the keyword search has it at once; its vectors follow (Android's). */
    suspend fun prepareBooks() {
        bookIndex.indexPending()
        if (meaning.on) bookVectors.embedPending()
    }

    /** The book ids of the Granger Classics the catalog files under literature (Android's `literatureBooks`, R0's fiction list). */
    private fun literatureBooks(): Set<String> = catalog?.books.orEmpty()
        .filter { it.domain == "literature" }.mapTo(HashSet()) { app.granger.core.library.BookIds.of(app.granger.core.library.BookOrigin.GRANGER, it.id) }

    /**
     * Search's Best matches (Plan SQ, I4 Task 9; books since Plan I7 Task 7a): Ask's keyword retrieval over the packs and
     * the books ranked as Android ranks it, one row per article or chapter (a pack family's copies are one row), fiction
     * weighed down unless the question is literary, a quote's book first. With search by meaning (Plan I7 call 6) the
     * query's vector through the packs' and books' vector files too, merged as Android merges them.
     */
    private val bestMatches by lazy {
        app.granger.core.research.BestMatches(
            finder = passageFinder,
            dense = denseFinder, embed = { q -> queryVectors.of(q, app.granger.search.SharedEmbedding.Asker.BEST) },
            sourceWeight = app.granger.core.research.FictionWeight(::literatureBooks),
            articleKey = {
                val families = packLibrary.packs.first().filter { it.name.isNotBlank() }.associate { it.id to app.granger.core.library.TitleMatch.family(it.name) }
                ({ p: app.granger.core.research.Passage ->
                    (if (p.kind == app.granger.core.research.SourceKind.ARTICLE) families[p.sourceId] ?: p.sourceId else p.sourceId) to p.location
                })
            },
            quoted = passageFinder::quoted,
            named = passageFinder::named,
        )
    }

    /** The Best matches for [query] over the packs and books; empty with neither. */
    suspend fun best(query: String): List<app.granger.core.research.BestMatches.Match> = bestResult(query)?.matches.orEmpty()

    /**
     * Best matches for [query] with how they were found (by meaning, its times); null with no pack, book, album or
     * audiobook, or on a failure. Only the library's languages, as Android's (Neal, 2026-11-16): a pack's or book's of
     * another language is left out.
     */
    suspend fun bestResult(query: String): app.granger.core.research.BestMatches.Result? {
        val packs = packLibrary.packs.first()
        if (packs.none { it.status == app.granger.core.library.PackStatus.OK } &&
            bookshelf.books.first().none { it.status == app.granger.core.library.PackStatus.OK } &&
            media.tracks.first().none { it.status == app.granger.core.library.PackStatus.OK } &&
            media.audiobooks.first().none { it.status == app.granger.core.library.PackStatus.OK }) return null
        val result = runCatching { bestMatches.find(query) }.getOrNull() ?: return null
        // Each query's meaning step timed, so a slow phone drops to keywords alone (Android's EmbedSpeed).
        if (result.byMeaning && result.embedMs + result.denseMs > 0) meaning.speed.record(result.embedMs + result.denseMs)
        return result.copy(matches = inLibraryLanguages(result.matches, packs))
    }

    /** Loads the embedder ahead of the first query (Search opened); nothing without search by meaning. */
    suspend fun warmBest() = bestMatches.warm()

    /**
     * Tests (Plan I7 Task 5): a vector file for pack [packId] built here, as `tools/vectors/build.py` builds the catalog's,
     * from the articles its full-text search finds for [words] (each article's passages, titled), written to [out] and
     * listed for search by meaning. Needs [IosMeaning.debugModelPath] or an installed embedder. Returns the rows written.
     */
    suspend fun debugWriteVectors(packId: String, words: List<String>, out: String): Int {
        val pack = packLibrary.packs.first().firstOrNull { it.id == packId } ?: return 0
        val archive = packLibrary.archive(packId) ?: return 0
        val vectors = ArrayList<FloatArray>()
        val hashes = ArrayList<String>()
        val keys = ArrayList<app.granger.core.vectors.ChunkKey>()
        val paths = words.flatMap { w -> archive.searchWithoutSnippets(w, 3).map { it.path } }.distinct()
        for (path in paths) {
            val item = archive.read(path) ?: continue
            val html = item.bytes.decodeToString()
            val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.get(1)?.trim().orEmpty()
            app.granger.core.research.HtmlPassages.split(html).forEachIndexed { i, part ->
                val v = meaning.embedDocument(title, part.text) ?: return@forEachIndexed
                vectors += v
                hashes += app.granger.core.text.Chunkers.hash(part.text)
                keys += app.granger.core.vectors.ChunkKey(path, i)
            }
        }
        if (vectors.isEmpty()) return 0
        app.granger.core.vectors.VectorFile.write(out, vectors, vectors.first().size, hashes, keys, app.granger.core.text.Chunkers.VERSION, NO_SHA, NO_SHA)
        meaning.debugVectors = meaning.debugVectors.filterNot { it.first == out } + (out to pack.name)
        return vectors.size
    }

    /**
     * Tests (Plan I7 Task 7b): a catalog read from [json] without its signature (the test's own slices of a set); null
     * when it doesn't parse. Hand it to [catalog], and the previous one back after.
     */
    fun debugCatalog(json: String): Catalog? =
        runCatching { kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(Catalog.serializer(), json) }.getOrNull()

    /**
     * Search over the packs (titles, near titles, full text) and the shelf's books (titles, authors and their words,
     * Plan I5 Task 5), in the library's languages, as Android's.
     */
    val packSearch: app.granger.core.library.PackSearch by lazy {
        app.granger.core.library.PackSearch(
            packLibrary, shelf = { bookshelf.books.first() },
            collectionOf = { book, packs -> app.granger.core.library.Filing.defaultName(app.granger.core.library.Filing.defaultKey(book), book, packs) },
            slices = packSlices, languages = { languages().toSet() }, bookIndex = bookIndex,
        )
    }

    // ---- Search (Plan I7 Task 7c): Android's SearchViewModel, now shared, wired as Android's GrangerNavHost wires it.

    /** The library's names for "Did you mean" (Android's `spokenTitles`, over the same table). */
    private val spokenTitles by lazy { app.granger.voiceinput.SpokenTitles(database.libraryNameDao().observe(), scope) }

    /** Tests (`-debugBestDelay <ms>`): Best matches wait this long first, so "Looking…" can be seen; 0 in use. */
    var debugBestDelayMs: Long = 0

    /**
     * UI tests (`-debugBookCard <book's title>`, GRA-226): Search shows this one book under "Books that match" for a
     * question asking for a book, without the card files or the meaning model. On the shelf under that title it opens.
     */
    var debugBookCard: String? = null

    private fun fixedCard(title: String): app.granger.search.BookCardSource = object : app.granger.search.BookCardSource {
        override suspend fun cards(query: String) = listOf(
            app.granger.search.BookCard(
                bookId = "debug", title = title, author = "Jane Austen", excerpt = "A novel of manners, first published in 1813.",
                url = "https://en.wikipedia.org/wiki/Pride_and_Prejudice", bytes = 1_200_000,
                shelfId = bookshelf.books.first().firstOrNull { it.title == title }?.id,
            ),
        )

        override suspend fun keep(card: app.granger.search.BookCard) = true
    }

    /** Whether Wikipedia online can be reached now (Android's Reach): coming back online searches the query again. */
    private val reach = MutableStateFlow(true)

    /** Swift says the gate (Local only, the privacy line) or the network moved. */
    fun reachChanged() {
        reach.value = canFetchOnline()
    }

    /**
     * Search's model, Android's: titles, near titles, music and audiobooks, books, article text, Best matches (in two
     * steps), the Define card, Wikipedia online in each knowledge language, By kind, "Did you mean" after a typed search
     * that found nothing, the medical banner, recent searches. No mic yet (I8). [initial] is searched at once.
     */
    fun searchModel(initial: String): OwnedViewModel<app.granger.search.SearchViewModel> {
        reach.value = canFetchOnline()
        return OwnedViewModel {
            app.granger.search.SearchViewModel(
                packSearch, sessions, initial,
                // Read here, so the index starts building as Search opens, not at the first query (GRA-151).
                media = mediaIndex.let { index -> app.granger.search.MediaSearch { q -> index.searchForGroups(q) } },
                spokenNames = spokenTitles.names,
                best = object : app.granger.search.BestMatchSearch {
                    override fun stream(query: String) = bestStream(query)
                    override suspend fun warm() = warmBest()
                },
                define = app.granger.search.WordEntry { word -> wordEntry(word) },
                online = app.granger.search.OnlineSearch { q -> searchOnline(q) },
                reachOnline = reach,
                pointerSource = packPointers, // Plan GX, G23
                cardSource = debugBookCard?.let(::fixedCard) ?: bookCardFinder,
            )
        }
    }

    /** Wikipedia online's titles and pages for [query] in each knowledge language (Android's `searchOnline`); none offline. */
    suspend fun searchOnline(query: String): Pair<List<app.granger.core.library.SearchHit>, List<app.granger.core.library.SearchHit>> {
        if (!canFetchOnline()) return emptyList<app.granger.core.library.SearchHit>() to emptyList()
        return app.granger.search.OnlineSearchHits.search(client, languages(), query) { lang ->
            val locale = platform.Foundation.NSLocale(localeIdentifier = lang)
            (locale.displayNameForKey(platform.Foundation.NSLocaleLanguageCode, lang) ?: lang).replaceFirstChar { it.uppercase() }
        }
    }

    /**
     * Best matches in up to two steps, as Android's `bestStream`: the meaning hits first, then the merged ranking, only in
     * the library's languages, each query's meaning step timed. One empty final result with no pack, book or media.
     */
    fun bestStream(query: String): kotlinx.coroutines.flow.Flow<app.granger.core.research.BestMatches.Result> = kotlinx.coroutines.flow.flow {
        if (debugBestDelayMs > 0) kotlinx.coroutines.delay(debugBestDelayMs)
        val packs = packLibrary.packs.first()
        if (packs.none { it.status == app.granger.core.library.PackStatus.OK } &&
            bookshelf.books.first().none { it.status == app.granger.core.library.PackStatus.OK } &&
            media.tracks.first().none { it.status == app.granger.core.library.PackStatus.OK } &&
            media.audiobooks.first().none { it.status == app.granger.core.library.PackStatus.OK }) {
            emit(app.granger.core.research.BestMatches.Result(emptyList(), emptyList(), byMeaning = false, final = true))
            return@flow
        }
        var timed = false
        bestMatches.stream(query).collect { result ->
            if (!timed && result.byMeaning && result.embedMs + result.denseMs > 0) {
                meaning.speed.record(result.embedMs + result.denseMs)
                timed = true
            }
            emit(result.copy(matches = inLibraryLanguages(result.matches, packs)))
        }
    }

    /** Only the library's languages, as Android's (Neal, 2026-11-16): a pack's or book's of another language is left out. */
    private suspend fun inLibraryLanguages(
        matches: List<app.granger.core.research.BestMatches.Match>, packs: List<app.granger.core.library.Pack>,
    ): List<app.granger.core.research.BestMatches.Match> {
        val allowed = languages().toSet()
        val packLanguages = packs.associate { it.id to it.language }
        val bookLanguages = HashMap<String, String?>()
        suspend fun allowedSource(p: app.granger.core.research.Passage): Boolean = when (p.kind) {
            app.granger.core.research.SourceKind.ARTICLE ->
                app.granger.core.library.TitleMatch.inLanguages(packLanguages[p.sourceId], allowed)
            app.granger.core.research.SourceKind.BOOK ->
                bookLanguages.getOrPut(p.sourceId) { bookshelf.book(p.sourceId)?.language?.let(::twoLetterLanguage) }?.let { it in allowed } ?: true
            else -> true
        }
        return matches.filter { allowedSource(it.passage) }
    }

    /**
     * A search hit's mark, as Android's `AvailabilityMark`: where the article can be read from, whichever pack the hit
     * is in (this phone, saved for now, or none); a book none.
     */
    suspend fun hitMark(packId: String, path: String): Mark =
        if (app.granger.core.library.BookIds.isBook(packId)) Mark.NONE else markOf(availability.of(packId, path))

    /** Settings › Clear what you've read: the pack pages in History go too (Plan LB2), the recent searches stay. */
    suspend fun clearRead() {
        sessions.clearHistory(emptySet(), sessions.recentSearches(limit = 1000).first().toSet())
    }

    /** Settings › Clear recent searches: every remembered search forgotten (Android's History clears them too). */
    suspend fun clearRecentSearches() {
        sessions.recentSearches(limit = 1000).first().forEach { sessions.forgetSearch(it) }
    }

    // ---- The tidy-up offer (Plan WF Decision 5, Plan I7 Task 7c): a bigger slice of a set is in, so the smaller may go.

    private val tidyDismissals by lazy {
        val d = platform.Foundation.NSUserDefaults.standardUserDefaults
        val key = app.granger.sources.TidyDismissals.KEY
        app.granger.sources.TidyDismissals(d.stringArrayForKey(key).orEmpty().mapNotNull { it as? String }.toSet()) { keys ->
            d.setObject(keys.toList(), key)
        }
    }

    /** The offers on Home and in Downloads, as Android's: one per smaller slice while a bigger one is in, none answered Keep. */
    val tidyOffers: kotlinx.coroutines.flow.Flow<List<app.granger.sources.TidyOffer>> by lazy {
        combine(catalogSource.state, downloads.records, packLibrary.packs, tidyDismissals.keys) { c, records, packs, keys ->
            app.granger.sources.SetTidy.offers(c.catalog, records, packs, keys)
        }.flowOn(Dispatchers.Default)
    }

    /** Remove: the smaller slice gives way to the bigger, places and bookmarks moving across; kept quiet if it couldn't. */
    suspend fun removeSmaller(offer: app.granger.sources.TidyOffer) {
        if (!app.granger.sources.SetTidy.remove(offer, packLibrary, downloads)) tidyDismissals.dismiss(offer.key)
    }

    /** Keep both: the offer doesn't come back. */
    fun keepBoth(offer: app.granger.sources.TidyOffer) = tidyDismissals.dismiss(offer.key)

    // ---- Books (Plan I5 Task 5): the shared shelf over the iPhone's library database, as Android's GrangerApp wires it.

    private val coversDir = "$dir/covers"

    /** The shelf: imports, downloads, pack documents and book packs' books, with places and marks. */
    val bookshelf: app.granger.core.library.BookshelfStore = app.granger.core.library.BookshelfStore(
        database, { listOf(booksDir) }, { "$booksDir/imports" }, coversDir,
        io = app.granger.screens.ioDispatcher, now = { app.granger.screens.nowMillis() }, pdfCovers = pdfCovers,
    )

    /** The books' words, for Search's Books and Ask's passages. */
    val bookIndex = app.granger.core.library.BookIndex(database, app.granger.screens.ioDispatcher)

    /** The rail's open items (books open as tabs, as on Android: the pack id is the book's id, the path empty). */
    val sessions: app.granger.core.library.ReadingSessions = app.granger.core.library.RoomReadingSessions(database) { app.granger.screens.nowMillis() }

    /** How books look (global), in UserDefaults; Swift tells it when the app's theme changes ([ReadingPrefsStore.setAppNight]). */
    val readingPrefs: app.granger.ebook.ReadingPrefsStore = defaultsReadingPrefs()

    private val packDocuments = IosPackDocuments(
        bookshelf, { packLibrary.archive(it) }, { "$booksDir/packs" }, app.granger.screens.ioDispatcher, { app.granger.core.downloads.freeBytesAt(it) },
    )

    private val gutenbergBooks = app.granger.core.library.PackBooks(
        database, app.granger.core.library.GutenbergSource, { packLibrary.archive(it) }, { "$booksDir/gutenberg" }, coversDir,
        app.granger.screens.ioDispatcher, { app.granger.screens.nowMillis() }, pdfCovers, ::copyOutOfPack,
    )
    private val nautilusBooks = app.granger.core.library.NautilusPackBooks(
        database, { packLibrary.archive(it) }, { "$booksDir/nautilus" }, coversDir,
        app.granger.screens.ioDispatcher, { app.granger.screens.nowMillis() }, pdfCovers, ::copyOutOfPack,
    )
    private val manifestBooks = app.granger.core.library.PackBooks(
        database, app.granger.core.library.ManifestSource, { packLibrary.archive(it) }, { "$booksDir/kiwix" }, coversDir,
        app.granger.screens.ioDispatcher, { app.granger.screens.nowMillis() }, pdfCovers, ::copyOutOfPack,
    )
    private val packBookSources = listOf(gutenbergBooks, nautilusBooks, manifestBooks)

    /** A link on a book pack's own page (or a row of its list) opens the pack's row for that book (Plan KB Decision 4). */
    private val packBookLinks = app.granger.core.library.PackBookLinks({ packLibrary.packs.first() }, packBookSources)

    /** The shelf's books, every one (hidden pack documents too), as the database has them. */
    val books: kotlinx.coroutines.flow.Flow<List<app.granger.core.library.Book>> get() = bookshelf.books

    suspend fun book(id: String): app.granger.core.library.Book? = bookshelf.book(id)

    /**
     * At start (Android's startBookWork and followGutenberg): the shelf looks at its folders again (files gone are
     * marked, files dropped into Documents/Books/imports are added), the book packs' rows follow the packs, and new
     * books' words are indexed. Off the main thread; a failure waits for the next launch.
     */
    fun startBooks() {
        scope.launch {
            runCatching { rebaseMovedBooks() }
            runCatching { bookshelf.refresh() }
            runCatching { prepareBooks() }
        }
        scope.launch {
            packLibrary.packs.map { packs -> packs.map { Triple(it.id, it.status, it.bookManifest) } }.distinctUntilChanged().collect {
                val all = packLibrary.packs.first()
                for (source in packBookSources) runCatching { source.sync(all) }
                if (nautilusBooks.adopted > 0) runCatching { bookIndex.indexPending() }
            }
        }
    }

    /**
     * Imports the file at [path] (named [displayName] where it came from) into the shelf, copied in as Android does;
     * its words are indexed after. What happened, for Swift to say.
     */
    suspend fun importBook(path: String, displayName: String): app.granger.core.library.ImportResult {
        val result = bookshelf.importFrom(displayName) { SystemFileSystem.source(kotlinx.io.files.Path(path)).buffered() }
        if (result is app.granger.core.library.ImportResult.Imported) scope.launch { runCatching { prepareBooks() } }
        return result
    }

    /**
     * The book [id] ready to open: its file there, or brought back (a pack document copied out of its pack again, a book
     * pack's book copied out on its first open, then indexed); null when it can't be had.
     */
    suspend fun openableBook(id: String): app.granger.core.library.Book? {
        val book = bookshelf.book(id)?.let { b -> MovedContainer.rebase(b, booksDir, coversDir)?.also { database.bookDao().upsert(it) } ?: b } ?: return null
        if (kotlinx.io.files.SystemFileSystem.metadataOrNull(kotlinx.io.files.Path(book.filePath))?.isRegularFile == true) return book
        val restored = packDocuments.restore(book) || packBookSources.any { runCatching { it.restore(book) }.getOrDefault(false) } ||
            runCatching { restoreOnline(book) }.getOrDefault(false)
        if (!restored) return null
        scope.launch { runCatching { bookIndex.indexPending() } }
        return bookshelf.book(id)
    }

    /**
     * A PDF or EPUB in a pack, as Android's `openPackDocument`: a book pack's file is its listed row; an EPUB in another
     * pack is a Gutenberg row when it is one; any PDF is copied out as a pack document. Null `book` with [problem] when it
     * can't be opened (an EPUB a pack doesn't list: [notListed]).
     */
    suspend fun openPackDocument(packId: String, path: String, linkText: String): PackDocumentResult {
        packBookLinks.bookFor(packId, path)?.let { return PackDocumentResult(it, null, false) }
        if (path.substringBefore('?').endsWith(".epub", ignoreCase = true)) {
            return gutenbergBooks.bookFor(packId, path)?.let { PackDocumentResult(it, null, false) } ?: PackDocumentResult(null, null, true)
        }
        return when (val opened = packDocuments.open(packId, path, linkText)) {
            is PackDocumentOpened.Ready -> PackDocumentResult(opened.book, null, false)
            is PackDocumentOpened.Failed -> PackDocumentResult(null, opened.problem, false)
        }
    }

    /**
     * The books whose files moved with the app's container (iOS gives a new container path on some installs and
     * updates): their stored paths are pointed at the same files under today's Documents/Books and covers folder, so
     * they aren't marked missing (Plan I5 Task 6). Before the shelf looks at its folders.
     */
    suspend fun rebaseMovedBooks(): Int {
        val dao = database.bookDao()
        var moved = 0
        for (book in dao.getAll()) {
            val rebased = MovedContainer.rebase(book, booksDir, coversDir) ?: continue
            // The shelf's refresh after this marks it OK again, its file being there.
            dao.upsert(rebased)
            moved++
        }
        return moved
    }

    /**
     * The launch-time rewrite of [ContainerPaths] run now on both databases, whatever the marker says (tests seed an
     * older container's rows into the open databases). The number of values rewritten.
     */
    fun rebaseContainerPaths(home: String = platform.Foundation.NSHomeDirectory()): Int =
        ContainerPaths.DATABASES.sumOf { name -> ContainerPaths.rebaseDatabase("$dir/$name", home) }

    /** Points a book's stored path elsewhere, as an older container's would be (tests of [rebaseMovedBooks]). */
    suspend fun setStoredPath(bookId: String, path: String) {
        val dao = database.bookDao()
        dao.get(bookId)?.let { dao.upsert(it.copy(filePath = path)) }
    }

    // ---- Classics from the catalog, the online bookshelf, reference links and archive.org (Plan I5 Task 7), as Android's
    // GrangerApp wires them.

    /** Where archive.org's sidecars (each text's title, author and kind) live, beside its downloads. */
    private val archiveSidecarDir: String get() = "$booksDir/archive-org"

    /** Whether something may be fetched now (Android's canFetchOnline): the gate open and a network up. */
    fun canFetchOnline(): Boolean = gateOpen() && connected()

    /** The online bookshelf's requests: Ktor on Darwin with Granger's User-Agent, refused while the gate is shut. */
    private val bookHttp: app.granger.online.PackBookHttp by lazy {
        val real = app.granger.online.KtorPackBookHttp(GrangerCoreEntry.userAgent(appVersion), gateOpen)
        object : app.granger.online.PackBookHttp by real {
            override suspend fun fetch(url: String, to: String): Boolean {
                val local = debugListDir?.let { "$it/${url.substringAfterLast('/')}" }?.takeIf(::isFile) ?: return real.fetch(url, to)
                return runCatching {
                    SystemFileSystem.source(kotlinx.io.files.Path(local)).buffered().use { i -> SystemFileSystem.sink(kotlinx.io.files.Path(to)).buffered().use { o -> i.transferTo(o) } }
                    true
                }.getOrDefault(false)
            }
        }
    }

    /**
     * Tests (`-debugListDir <folder on the Mac>`, Plan LB3 round 3): a book pack's list whose file name is in this folder
     * is read from there, not fetched, even with the network gate shut, so a UI test opens a pack's collection offline.
     */
    var debugListDir: String? = null

    /**
     * Files a finished book download (Android's fileBookRecord): an archive.org text with its sidecar's details (a
     * born-digital PDF becomes an e-book, its PDF kept as its pages), else a Granger book. Never throws: the runner would
     * mark an installed download failed.
     */
    private suspend fun fileBookRecord(record: app.granger.core.downloads.DownloadRecord) {
        try {
            val identifier = app.granger.archive.ArchiveDownloads.identifierOf(record.itemId)
            val sidecar = identifier?.takeIf { app.granger.core.archive.ArchiveQuery.isValidIdentifier(it) }
                ?.let { app.granger.archive.ArchiveDownloads.sidecarPath(archiveSidecarDir, app.granger.archive.ArchiveDownloads.sidecarKeyOf(record.itemId) ?: it) }
            val details = sidecar?.let { app.granger.archive.ArchiveDownloads.readSidecar(it)?.first }
            val book = bookshelf.addDownloaded(
                record.filePath,
                if (identifier != null) app.granger.core.library.BookOrigin.ARCHIVE_ORG else app.granger.core.library.BookOrigin.GRANGER,
                app.granger.archive.ArchiveDownloads.bookRefOf(record.itemId) ?: record.itemId,
                if (app.granger.archive.ArchiveDownloads.isPdfCopy(record.itemId)) details?.let(app.granger.archive.ArchiveDownloads::pdfCopyDetails) else details,
            )
            if (book == null) logLine("Downloaded book ${record.itemId} is not a readable EPUB or PDF")
            else scope.launch { runCatching { bookIndex.indexPending() } }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            logLine("Filing downloaded book ${record.itemId} failed: $e")
        }
    }

    /** A catalog book by id: Granger's own, or one in a set (the reading editions are a set). */
    fun catalogBook(itemId: String): app.granger.core.catalog.BookEntry? {
        val c = catalog ?: return null
        return c.books.firstOrNull { it.id == itemId } ?: c.setBooks.firstOrNull { it.id == itemId }
    }

    /** Whether a catalog row can be read now without keeping it (a Granger book, online). */
    fun canReadNow(itemId: String): Boolean = canFetchOnline() && catalog?.books?.any { it.id == itemId } == true

    /**
     * Whether a catalog pack's collection can be opened online (it has a `.gbooks` list); a pack under the 100 MB line
     * is one item, not its parts (walkthrough 1).
     */
    fun canBrowseOnline(packEntryId: String): Boolean =
        app.granger.library.LibraryShelves.browsesAsParts(catalog?.packs?.firstOrNull { it.id == packEntryId })

    /**
     * Opens a Granger Classics or Gutenberg book without keeping it (Android's readWithoutKeeping, Plan O2 Task 8): its
     * EPUB is fetched into Saved for now (checked against the catalog's hash) and registered off the shelf, under the id
     * a download would give it, so Keep takes over the same book with its place and highlights. Its id, or null.
     */
    suspend fun readWithoutKeeping(itemId: String): String? = kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) {
        val id = app.granger.core.library.BookIds.of(app.granger.core.library.BookOrigin.GRANGER, itemId)
        bookshelf.book(id)?.takeIf { it.status == app.granger.core.library.PackStatus.OK && isFile(it.filePath) }?.let { return@withContext it.id }
        val entry = catalogBook(itemId) ?: return@withContext null
        val key = app.granger.online.RemoteBookReads.bookKey(itemId)
        val file = saved.file(key) ?: run {
            SystemFileSystem.createDirectories(kotlinx.io.files.Path(cacheDir))
            val tmp = "$cacheDir/reading-$itemId.part"
            val ok = entry.urls.any { url ->
                bookHttp.fetch(url, tmp) && runCatching { app.granger.core.library.FileHashes.sha256(tmp).equals(entry.sha256, ignoreCase = true) }.getOrDefault(false)
            }
            if (!ok) {
                runCatching { SystemFileSystem.delete(kotlinx.io.files.Path(tmp), mustExist = false) }
                return@withContext null
            }
            if (!saved.putFile(key, app.granger.online.RemoteBookReads.BOOK_KIND, tmp, "application/epub+zip")) return@withContext null
            trimSaved()
            saved.file(key) ?: return@withContext null
        }
        val book = bookshelf.addDownloaded(file, app.granger.core.library.BookOrigin.GRANGER, itemId) ?: return@withContext null
        bookshelf.hide(listOf(book.id))
        book.id
    }

    /** Keeps a book opened without keeping: the ordinary download, which takes over the same book. */
    suspend fun keepBook(itemId: String): Boolean {
        val entry = catalogBook(itemId) ?: return false
        downloads.enqueue(entry, downloadRoot, wifiOnly())
        return true
    }

    /** Book packs' books read one at a time from the pack file on Kiwix's mirrors (Plan BK), on Ktor. */
    private val packBookReads by lazy {
        app.granger.online.RemoteBookReads(bookHttp, saved, "$cacheDir/reading", trim = { trimSaved() })
    }

    /** The catalog pack [packEntryId]'s collection, read online (or from Saved for now); null without one. */
    suspend fun remoteCollection(packEntryId: String): app.granger.online.RemoteCollection? {
        val entry = remotePackEntry(packEntryId) ?: return null
        return packBookReads.collection(entry, canFetchOnline() || debugListDir != null)
    }

    /** The catalog pack [packEntryId], waiting for the catalog on a cold start onto its collection (Plan LB3 round 3). */
    private suspend fun remotePackEntry(packEntryId: String): app.granger.core.catalog.PackEntry? =
        catalog?.packs?.firstOrNull { it.id == packEntryId } ?: app.granger.online.catalogPack(catalogSource, packEntryId)

    /**
     * Opens the book [key] of the catalog pack [packEntryId] without the pack: read by range into Saved for now, as the
     * row the pack would give it (hidden: read, not kept). Its id, or null. A book already here opens as it is.
     */
    suspend fun readPackBookOnline(packEntryId: String, key: String, progress: (Long, Long) -> Unit): String? {
        val remote = remoteCollection(packEntryId) ?: return null
        val item = remote.items.firstOrNull { it.key == key } ?: return null
        val id = remote.bookId(item)
        bookshelf.book(id)?.takeIf { it.status == app.granger.core.library.PackStatus.OK && isFile(it.filePath) }?.let { return it.id }
        val file = packBookReads.book(remote, item, canFetchOnline(), progress) ?: return null
        val pack = remote.pack
        val details = app.granger.core.library.BookDetails(
            title = item.title, author = item.author, date = "", subjects = emptyList(), description = item.description,
            language = item.language.ifBlank { pack.language },
        )
        val place = app.granger.core.library.PackItem(
            ref = remote.ref(item), path = item.path, title = item.title, author = item.author, format = item.format,
            sizeBytes = item.bytes, groupName = item.groupName, ord = item.ord,
            workKey = item.partOf ?: item.workKey, workTitle = item.workTitle, partNo = item.partNo,
        )
        return bookshelf.addLoose(id, remote.origin, "${pack.zimName}/${item.path}", file, details, place)?.id
    }

    /** Keeps a pack book read online on its own: its file moves out of Saved for now into `Books/kept`. */
    suspend fun keepPackBook(bookId: String): Boolean {
        val book = bookshelf.book(bookId) ?: return false
        if (book.loose == app.granger.core.library.Loose.KEPT) return true
        if (book.loose != app.granger.core.library.Loose.SAVED) return false
        val ext = if (book.format == app.granger.core.library.BookFormat.PDF) "pdf" else "epub"
        SystemFileSystem.createDirectories(kotlinx.io.files.Path("$booksDir/kept"))
        bookshelf.keepLoose(bookId, "$booksDir/kept/${sha1(bookId.encodeToByteArray()).hex()}.$ext") ?: return false
        saved.remove(app.granger.online.RemoteBookReads.bookKey(bookId))
        return true
    }

    /** Keeps a whole book pack (the ordinary download). True when it's queued, coming or already here. */
    suspend fun keepPack(packEntryId: String): Boolean {
        val entry = catalog?.packs?.firstOrNull { it.id == packEntryId } ?: return false
        return downloads.enqueue(entry, downloadRoot, wifiOnly()) !is app.granger.core.downloads.EnqueueResult.NoSpace
    }

    /** A pack book read online whose saved copy has gone comes down again from the pack file, when online. */
    private suspend fun restoreOnline(book: app.granger.core.library.Book): Boolean {
        if (book.loose != app.granger.core.library.Loose.SAVED || isFile(book.filePath)) return false
        val zimName = app.granger.core.library.PackBooks.packNameOf(book)
        val entry = catalog?.packs?.firstOrNull { p -> p.zimName == zimName && p.sidecars.any { it.kind == app.granger.core.catalog.SidecarEntry.GBOOKS } }
            ?: return false
        val remote = packBookReads.collection(entry, canFetchOnline()) ?: return false
        val item = remote.itemOf(book.id) ?: return false
        return readPackBookOnline(entry.id, item.key) { _, _ -> } != null
    }

    /** A book pack's collection read online (Plan BK), as Android's RemoteCollectionRoute builds it. */
    fun remoteCollectionModel(packEntryId: String): OwnedViewModel<app.granger.library.RemoteCollectionViewModel> = OwnedViewModel {
        app.granger.library.RemoteCollectionViewModel(
            load = { remoteCollection(packEntryId) },
            books = bookshelf.books,
            read = { key, progress -> readPackBookOnline(packEntryId, key, progress) },
            keepBook = { id -> keepPackBook(id) },
            keepPack = { keepPack(packEntryId) },
            readEdition = { id -> readWithoutKeeping(id) },
            keepEdition = { id -> keepBook(id) },
            packQueued = downloads.records.map { list -> list.any { it.itemId == packEntryId && it.state != app.granger.core.downloads.DownloadState.FAILED } },
            capBytes = { savedCapMb() * 1024L * 1024 },
            online = { canFetchOnline() },
            packHere = packLibrary.packs.map { packs ->
                val zim = catalog?.packs?.firstOrNull { it.id == packEntryId }?.zimName
                zim != null && packs.any { it.name == zim && it.status == app.granger.core.library.PackStatus.OK }
            },
            // Plan LB: the very large pack's … menu says the free space; a section's Keep all goes on after leaving.
            freeBytes = { freeBytes() },
            background = scope,
            entry = { remotePackEntry(packEntryId) },
        )
    }

    /** Plan LB: a shelf's screen (Library's shelves), the Kiwix list narrowed to the shelf's packs. */
    fun shelfSource(shelf: String): OwnedViewModel<app.granger.sources.SourceViewModel> =
        source(app.granger.sources.CatalogScope.KIWIX, null, null, null, shelf)

    /** Library's shelves in order (Plan LB): Swift draws their tiles from the LibraryUi's cards, and a shelf by id. */
    fun shelfDef(id: String): app.granger.library.ShelfDef = app.granger.library.LibraryShelves.of(id) ?: app.granger.library.LibraryShelves.ALL.last()

    /** Keep, two ways (Plan LB): the whole Wikipedia slice offered beside Keep this article in [lang]; null when there's none. */
    suspend fun wholePackOffer(lang: String): app.granger.library.WholePackOffer? {
        // Walkthrough 1: a topic page opened straight after launch asks for the catalog and waits for it.
        if (catalog == null) catalogSource.load()
        return wholePacks.of(app.granger.core.online.OnlineWikipediaArchive.packName(lang))
    }

    private val wholePacks by lazy {
        app.granger.library.WholePackLookup(
            catalogSource.state,
            installedZims = { packLibrary.packs.first().mapTo(HashSet()) { it.name } },
            coming = { downloads.records.first().filter { it.state == app.granger.core.downloads.DownloadState.QUEUED || it.state == app.granger.core.downloads.DownloadState.RUNNING }.mapTo(HashSet()) { it.itemId } },
            log = ::logLine,
        )
    }


    /** The installed pack of the catalog pack [packEntryId], once it's here (the remote collection's "Open the collection"). */
    suspend fun installedPackOf(packEntryId: String): String? {
        val zim = catalog?.packs?.firstOrNull { it.id == packEntryId }?.zimName ?: return null
        return packLibrary.packs.first().firstOrNull { it.name == zim && it.status == app.granger.core.library.PackStatus.OK }?.id
    }

    private fun isFile(path: String) = SystemFileSystem.metadataOrNull(kotlinx.io.files.Path(path))?.isRegularFile == true

    // Reference links (Plan LL1 Tasks 8–9): the Classics' `.glink` files and the QID indexes, behind IosFeatures.LINKED_CLASSICS.

    /** The online index set's QID files (Wikipedia online's Top `.gqid`), as Swift opened them. */
    private var onlineQidFiles: List<Pair<String, app.granger.InstalledSidecar>> = emptyList()

    /** Debug builds' links and QID files for the UI tests ([debugLinks]), read beside the installed ones. */
    private var debugLinksFiles: Map<String, app.granger.InstalledSidecar> = emptyMap()
    private var debugQidFiles: List<Pair<String, app.granger.InstalledSidecar>> = emptyList()

    /** Each installed pack's sidecar of [kind] by pack id, as Android's installedSidecars (without the online set). */
    private suspend fun installedPackSidecars(kind: app.granger.core.downloads.SidecarKind): Map<String, app.granger.InstalledSidecar> {
        val records = downloads.records.first().filter { it.state == app.granger.core.downloads.DownloadState.INSTALLED }
        val byItem = records.groupBy { it.itemId }
        val packsByPath = packLibrary.packs.first().associateBy { it.filePath }
        return records.filter { it.kind == kind.itemKind && kind.parentOf(it.itemId) != null }.groupBy { it.itemId }.mapNotNull { (itemId, versions) ->
            val parent = kind.parentOf(itemId)?.let(byItem::get)?.maxByOrNull { it.createdAt } ?: return@mapNotNull null
            val pack = packsByPath[parent.filePath] ?: return@mapNotNull null
            pack.id to app.granger.InstalledSidecar(versions.maxBy { it.createdAt }.filePath, parent.hash, pack.filePath.substringAfterLast('/'))
        }.toMap()
    }

    /** Each installed Classic's sidecar of [kind] by bookshelf id, with the sha256 of the EPUB it was built from. */
    private suspend fun installedBookSidecars(kind: app.granger.core.downloads.SidecarKind): Map<String, app.granger.InstalledSidecar> {
        val records = downloads.records.first().filter { it.state == app.granger.core.downloads.DownloadState.INSTALLED }
        val books = records.filter { it.kind == app.granger.core.downloads.ItemKind.BOOK && it.hash.isNotEmpty() }.groupBy { it.itemId }
        return records.filter { it.kind == kind.itemKind }.groupBy { it.itemId }.mapNotNull { (itemId, versions) ->
            val parentId = kind.parentOf(itemId) ?: return@mapNotNull null
            val book = books[parentId]?.maxByOrNull { it.createdAt } ?: return@mapNotNull null
            app.granger.core.library.BookIds.of(app.granger.core.library.BookOrigin.GRANGER, parentId) to
                app.granger.InstalledSidecar(versions.maxBy { it.createdAt }.filePath, book.hash)
        }.toMap()
    }

    /** A book on the shelves as the Linked Library shows it; null when it's gone. */
    private suspend fun libraryBook(id: String): app.granger.ebook.LibraryBook? =
        bookshelf.book(id)?.takeIf { it.status == app.granger.core.library.PackStatus.OK }?.let { app.granger.ebook.LibraryBook(it.id, it.title, it.coverPath) }

    /** Reference links in the Classics, and the reverse view under an article (In your books). */
    val referenceLinks: app.granger.ebook.ReferenceLinksSource by lazy {
        app.granger.ebook.ReferenceLinksSource(
            linksFiles = { installedBookSidecars(app.granger.core.downloads.SidecarKind.LINKS) + debugLinksFiles },
            qidFiles = {
                val installed = installedPackSidecars(app.granger.core.downloads.SidecarKind.QID_INDEX) + onlineQidFiles.toMap()
                val packs = packLibrary.packs.first() + openSources()
                app.granger.home.WanderModel.encyclopediasOf(packs, languages()).mapNotNull { p -> installed[p.id]?.let { p.id to it } } + debugQidFiles
            },
            lead = { packId, path -> linkLead(packId, path) },
            bookOf = { id -> libraryBook(id) },
            index = run {
                SystemFileSystem.createDirectories(kotlinx.io.files.Path("$dir/linked-library"))
                app.granger.core.library.MentionIndex("$dir/linked-library/mentions.sqlite")
            },
            background = scope,
            wikipediaLanguage = { id -> languageOf(id) },
            bookLanguage = { id -> bookshelf.book(id)?.language?.take(2)?.lowercase()?.ifBlank { null } },
            contentFilter = contentFilter,
        )
    }

    /** An article's title, opening lines and picture for a link's card: a pack's from its page, Wikipedia online's summary. */
    private fun linkLead(packId: String, path: String): app.granger.ebook.ArticleLead? {
        val lang = langOf(packId) ?: return packCard(packId, path, 2, app.granger.home.LeadLinks.MAX_SUMMARY)?.let { (title, summary, picture) ->
            app.granger.ebook.ArticleLead(app.granger.core.library.PageTitles.clean(title), summary, picture)
        }
        if (!gateOpen()) return null
        val s = wikipedia(lang).summary(path) ?: return null
        val thumb = if (contentFilter.noPicture(packId, path)) null else s.thumbnail?.let { picture(lang, it) }
        return app.granger.ebook.ArticleLead(app.granger.core.library.PageTitles.clean(s.title), app.granger.home.LeadLinks.summaryOf(s.extract), thumb)
    }

    /** The open book's links up to [level] that an installed Wikipedia can open; empty with the feature off or no links file. */
    suspend fun bookMentions(bookId: String, level: app.granger.ebook.LinkLevel): List<app.granger.core.library.BookMention> =
        if (!IosFeatures.LINKED_CLASSICS) emptyList()
        else kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) { runCatching { referenceLinks.mentions(bookId, level) }.getOrDefault(emptyList()) }

    /** A tapped link's card; null when no installed pack has the article any more. */
    suspend fun linkPeek(qid: Long, language: String?): app.granger.ebook.LinkPeek? =
        kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) {
            runCatching { referenceLinks.peek(qid, language) }.onFailure { logLine("A link's card failed: $it") }.getOrNull()
        }

    /** What the library holds about an article (the reader's footer); empty with the feature off. */
    suspend fun articleFooter(packId: String, path: String): app.granger.ebook.ArticleFooter =
        if (!IosFeatures.LINKED_CLASSICS) app.granger.ebook.ArticleFooter.NONE
        else kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) {
            runCatching { referenceLinks.footer(packId, path) }.getOrDefault(app.granger.ebook.ArticleFooter.NONE)
        }

    /**
     * Debug builds and UI tests (no Classic's links download in a test): a `.glink` for the book [bookId] at [epubPath],
     * naming [quote] in the chapter [href] as the item [qid], and a `.gqid` giving [qid] the article [articlePath] in the
     * pack [packId]. Both are read beside the installed ones from now on.
     */
    fun debugLinks(bookId: String, epubPath: String, href: String, quote: String, qid: Long, packId: String, articlePath: String): Boolean = runCatching {
        val folder = "$dir/linked-library/debug"
        SystemFileSystem.createDirectories(kotlinx.io.files.Path(folder))
        val sha = app.granger.core.library.FileHashes.sha256(epubPath)
        val links = "$folder/links.glink"
        val qids = "$folder/index.gqid"
        DebugSidecars.writeLinks(links, sha, bookId, href, quote, qid)
        DebugSidecars.writeQids(qids, articlePath, qid)
        debugLinksFiles = mapOf(bookId to app.granger.InstalledSidecar(links, sha))
        debugQidFiles = listOf(packId to app.granger.InstalledSidecar(qids, ""))
        true
    }.getOrDefault(false)

    // archive.org (Plan I5 Task 7; App Store rules, call 9: published before 1930 only, no waiver).

    /** archive.org's and LibriVox's requests: through Ktor while the gate is open, or the debug stand-in. */
    private val archiveHttp by lazy {
        val real = app.granger.core.archive.KtorArchiveHttp(allowed = gateOpen)
        app.granger.core.archive.ArchiveHttp { url, userAgent -> (debugHttp ?: real).get(url, userAgent) }
    }

    internal val archiveClient by lazy {
        app.granger.core.archive.ArchiveOrgClient(archiveHttp, GrangerCoreEntry.userAgent(appVersion))
    }

    /** LibriVox's catalog (Plan I6 Task 7), one request a second as on Android. */
    internal val librivoxClient by lazy {
        app.granger.core.archive.LibriVoxClient(archiveHttp, GrangerCoreEntry.userAgent(appVersion))
    }

    internal val appScope: CoroutineScope get() = scope

    /** The library's languages, main first (archive.org's and LibriVox's lists keep their books). */
    internal fun languagesNow(): List<String> = languages()

    /** archive.org's texts: search, shelves, an item's sheet, sets in parts, and Get through the shared queue. */
    fun archiveOrg(): OwnedViewModel<app.granger.archive.ArchiveModel> = archiveOrg(app.granger.core.archive.ArchiveKind.TEXTS, null)

    /**
     * archive.org's [kind] view: texts, or (Plan I6 Task 7) spoken word or music through [media], the media downloads,
     * with the App Store's rules (call 9 of I5, as Android's release build): no waiver, so spoken word shows its note only.
     */
    internal fun archiveOrg(kind: app.granger.core.archive.ArchiveKind, media: app.granger.archive.ArchiveAudio?): OwnedViewModel<app.granger.archive.ArchiveModel> =
        OwnedViewModel {
            app.granger.archive.ArchiveModel(
                client = archiveClient, downloads = downloads, bookshelf = bookshelf, prefs = app.granger.archive.FixedFilterArchivePrefs,
                volumes = volumes, downloadPrefs = downloadPrefs, sidecarPath = { archiveSidecarDir }, appScope = scope,
                kind = kind, media = media, languages = { languages() },
            )
        }

    /** What Open on an installed archive.org text reads: one book, or a set's parts in their collection. */
    suspend fun archiveOpenTarget(model: app.granger.archive.ArchiveModel, identifier: String): app.granger.archive.ArchiveOpen? = model.openTarget(identifier)

    /**
     * Debug builds and UI tests: the PDF at [pdfPath] filed as a finished archive.org download of [identifier] would be
     * (its sidecar written first, then the shelf's own filing: a born-digital PDF becomes an e-book). The book's id.
     */
    suspend fun debugArchiveText(pdfPath: String, identifier: String, title: String, author: String): String? {
        val folder = "$archiveSidecarDir"
        SystemFileSystem.createDirectories(kotlinx.io.files.Path(folder))
        val to = "$folder/$identifier.pdf"
        SystemFileSystem.source(kotlinx.io.files.Path(pdfPath)).buffered().use { i -> SystemFileSystem.sink(kotlinx.io.files.Path(to)).buffered().use { o -> i.transferTo(o) } }
        val details = app.granger.core.library.BookDetails(title, author, "1900", emptyList(), "", "en")
        val book = bookshelf.addDownloaded(to, app.granger.core.library.BookOrigin.ARCHIVE_ORG, identifier, details) ?: return null
        scope.launch { runCatching { bookIndex.indexPending() } }
        return book.id
    }

    /**
     * Debug builds and UI tests: a made-up scan's OCR text, a running head on every page and a word broken at a line's
     * end, filed as archive.org's own would be, so the shelf cleans it (GRA-128). The book's id.
     */
    suspend fun debugArchiveScan(): String? {
        val identifier = "riverroad00debu"
        val text = (10..40).joinToString("\n\n\n") { page ->
            val head = if (page % 2 == 0) "$page  THE   RIVER   ROAD." else "THE   RIVER   ROAD.  $page"
            val body = "Leaf $page tells of the river with great deter-\nmination, and of the long road beside it."
            head + "\n\n" + List(4) { body }.joinToString("\n")
        }
        val folder = "$archiveSidecarDir"
        SystemFileSystem.createDirectories(kotlinx.io.files.Path(folder))
        val to = "$folder/$identifier.txt"
        SystemFileSystem.sink(kotlinx.io.files.Path(to)).buffered().use { it.write(text.encodeToByteArray()) }
        val details = app.granger.core.library.BookDetails("The River Road", "A. Walker", "1900", emptyList(), "", "en", scanText = true)
        val book = bookshelf.addDownloaded(to, app.granger.core.library.BookOrigin.ARCHIVE_ORG, identifier, details) ?: return null
        scope.launch { runCatching { bookIndex.indexPending() } }
        return book.id
    }

    internal fun logLine(message: String) {
        platform.Foundation.NSLog("Granger: $message".replace("%", "%%"))
    }

    // ---- The Library tab (Plan I5 Task 6): the shared models over the shelf, as Android's GrangerApp wires them.

    /** The shelves: media types, collections and where each book, pack and album is filed. */
    val shelves: app.granger.core.library.Shelves by lazy {
        app.granger.core.library.RoomShelves(database, packLibrary, bookshelf, media)
    }

    /**
     * Music and audiobooks (Plan I6 Task 6): the shared library over library.db, which the phone scan (`IosMusic`) and
     * the downloaded-media scanner file into, replacing I5's read-only rows.
     */
    val media: app.granger.core.library.MediaLibrary by lazy {
        app.granger.core.library.RoomMediaLibrary(database) { app.granger.screens.nowMillis() }
    }

    /** The user's playlists. */
    val playlists: app.granger.core.library.Playlists by lazy {
        app.granger.core.library.RoomPlaylists(database) { app.granger.screens.nowMillis() }
    }

    /** Each shelf's view and sort (Android's "library_views" prefs), in UserDefaults under `library_views.`. */
    internal val shelfChoices by lazy {
        val d = platform.Foundation.NSUserDefaults.standardUserDefaults
        app.granger.library.shelf.ShelfChoices(read = { d.stringForKey("library_views.$it") }, write = { k, v -> d.setObject(v, "library_views.$k") })
    }

    /** Imports picked files; a batch that added a book has its words indexed straight after. */
    private val fileImports by lazy {
        app.granger.library.FileImports(bookshelf) { scope.launch { runCatching { prepareBooks() } } }
    }

    /** "Make all searchable…" for a book pack's collection: every book copied out of its pack and indexed. */
    private val gutenbergShelf by lazy {
        app.granger.library.GutenbergShelf(
            { book -> packBookSources.any { runCatching { it.restore(book) }.getOrDefault(false) } }, bookIndex::indexPending,
            { "$booksDir/gutenberg" }, { app.granger.core.downloads.freeBytesAt(it) }, scope,
        )
    }

    /** The Library tab's model: the reading shelf, the books' collections, imports. */
    fun libraryModel(): OwnedViewModel<app.granger.library.LibraryModel> = OwnedViewModel {
        app.granger.library.LibraryModel(
            shelves, packLibrary, fileImports, scope, catalog = catalogSource, bookshelf = bookshelf,
            // Plan LB: the shelves count their packs in the library's languages, and follow a change made in Settings
            // while Library is open (walkthrough 1), as Android's do.
            knowledge = knowledgeLanguages.languages,
            // Plan LB2: Continue's pack pages, kept articles on General reference, and the side last chosen.
            history = sessions.history, kept = kept.articles, sidePrefs = DefaultsLibrarySidePrefs(),
        )
    }

    // ---- Pack pages (Plan LB2): recorded as Android's tabs record them, so they reopen, show in Home and Library Continue.

    /** A page was read, a pack's or Wikipedia online's: it goes into History (the iPhone has no rail tabs). */
    suspend fun pageOpened(packId: String, path: String, title: String) {
        if (path.isEmpty()) return
        sessions.recordPage(packId, path, title)
    }

    // ---- History and Saved (GRA-239), Android's History screen.

    fun history(): IosHistory = IosHistory(
        sessions.history, packLibrary.bookmarks,
        // Online sources are named too, so an online article says "Wikipedia", not a removed pack (Plan O1 Task 4).
        packLibrary.packs.map { it + languages().map(OnlineSources::row) }, bookshelf.books, scope,
    )

    /** Whether the internet can be reached now, for greying what needs it (Android's Reach). */
    val reachable: StateFlow<Boolean> get() = reach

    /** Whether an article opens now (Android's rememberOpenable): on the phone or saved for now, or anything while online. */
    suspend fun opensNow(packId: String, path: String): Boolean {
        if (canFetchOnline()) return true
        return when (availability.of(packId, path)) {
            is Availability.OnPhone, Availability.Saved -> true
            Availability.Online, Availability.Nowhere -> false
        }
    }

    /** What it would take to have [path] when it can't open now (Android's `wouldTake`): its keep, and the pack that holds it. */
    suspend fun wouldTake(packId: String, path: String, title: String): app.granger.online.WouldTake {
        if (catalog == null) catalogSource.load()
        val each = if (savePictures()) app.granger.online.RoomOffers.EACH_WITH_PICTURES else app.granger.online.RoomOffers.EACH_TEXT
        val lang = langOf(packId)
        val inTop = lang != null && kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) {
            runCatching { indexes?.qidOf(packId, path) != null }.getOrDefault(false)
        }
        val installed = packLibrary.packs.first().mapTo(HashSet()) { it.name }
        val pack = if (!inTop) null else catalog?.packs.orEmpty()
            .filter { it.id.startsWith("wikipedia_${lang}_top_") && !it.id.startsWith("wikipedia_${lang}_top1m") && it.zimName !in installed }
            .minByOrNull { it.sizeBytes }?.let { app.granger.online.PackOffer(it.id, it.title, it.sizeBytes) }
        return app.granger.online.WouldTake(packId, path, title, each, pack)
    }

    /** Keeps an online article as soon as the internet is back (Android's `keepLater`); it goes on while the app runs. */
    fun keepLater(packId: String, path: String) {
        val lang = langOf(packId) ?: return
        roomKeeps.start("article-" + sha1("$lang:$path".encodeToByteArray()).hex(), listOf(lang to path))
    }

    /** The reader's star (Android's Add bookmark): Saved lists these. */
    fun isSaved(packId: String, path: String): kotlinx.coroutines.flow.Flow<Boolean> = packLibrary.isBookmarked(packId, path)

    suspend fun setSaved(packId: String, path: String, title: String, saved: Boolean) = packLibrary.setBookmarked(packId, path, title, saved)

    /** History's Clear history: History, every recent search and the recent plays go. Places, Saved and chats stay. */
    suspend fun clearHistory() {
        database.playbackDao().deleteRecentPlays()
        sessions.clearHistory(emptySet())
    }

    /** How far down a pack page the reader was, 0..1; null when it was never read. */
    suspend fun packPosition(packId: String, path: String): Float? = packLibrary.position(packId, path)

    suspend fun savePackPosition(packId: String, path: String, fraction: Float) = packLibrary.savePosition(packId, path, fraction)

    /** Each pack's page being read (Continue's rule: not its main page or an index page), newest first. */
    suspend fun packPages(): List<app.granger.library.ContinueItem.Page> = kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) {
        val history = sessions.history.first()
        val packs = packLibrary.packs.first()
        val read = history.mapTo(HashSet()) { it.packId }
        val mains = packs.filter { it.id in read && it.status == app.granger.core.library.PackStatus.OK }
            .mapNotNull { p -> runCatching { packLibrary.archive(p.id)?.mainPath }.getOrNull()?.let { p.id to it } }.toMap()
        app.granger.library.OnThisPhone.pages(history, packs, mains, textbookPages = true)
    }

    /** One collection's model ([collectionId] as the shelves name it: `c:<default key>` for an app-made one). */
    fun collection(collectionId: String): OwnedViewModel<app.granger.library.CollectionModel> = OwnedViewModel {
        app.granger.library.CollectionModel(
            collectionId, shelves, packLibrary, sessions, bookshelf, downloads, scope,
            catalog = catalogSource, viewPrefs = shelfChoices, gutenberg = gutenbergShelf,
        )
    }

    /** A file picked in Files, for [app.granger.library.LibraryModel.importFiles]; comics become PDFs on the way. */
    fun pickedFile(path: String, name: String): app.granger.library.PickedFile = pickedBook(path, name, "$cacheDir/imports")

    /** Imports picked files straight away (UI tests' `-debugImport`, through the same shared import as a pick). */
    suspend fun importPicked(files: List<app.granger.library.PickedFile>): app.granger.library.ImportSummary = fileImports.importAll(files)

    /** An installed book pack's Library collection id (Android's openPackOrCollection); null for any other pack. */
    suspend fun bookPackCollection(packId: String): String? {
        val pack = packLibrary.packs.first().firstOrNull { it.id == packId }?.takeIf { it.isBookPack } ?: return null
        return "c:${app.granger.core.library.Filing.defaultKey(pack)}"
    }

    /**
     * A Gutenberg book's cover before its first open (Android's GutenbergCovers, Plan GB Decision 3): the pack's own
     * cover picture, kept as it is under Caches; Swift draws it scaled down. Null for any other book, or none in the pack.
     */
    suspend fun packCover(book: app.granger.core.library.Book): String? = kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) {
        if (book.origin != app.granger.core.library.BookOrigin.GUTENBERG) return@withContext null
        val id = book.id.removePrefix(app.granger.core.library.BookIds.of(app.granger.core.library.BookOrigin.GUTENBERG, ""))
        val file = kotlinx.io.files.Path(cacheDir, "gutenberg-covers", sha1(id.encodeToByteArray()).hex())
        if ((SystemFileSystem.metadataOrNull(file)?.size ?: 0L) > 0L) return@withContext file.toString()
        runCatching {
            val packName = book.sourceRef.substringBefore('/')
            val pack = packLibrary.packs.first().firstOrNull { it.name == packName && it.status == app.granger.core.library.PackStatus.OK } ?: return@runCatching null
            val archive = packLibrary.archive(pack.id) ?: return@runCatching null
            val path = app.granger.core.library.GutenbergList.coverPath(archive, id) ?: return@runCatching null
            val bytes = archive.read(path)?.bytes?.takeIf { it.isNotEmpty() } ?: return@runCatching null
            SystemFileSystem.createDirectories(file.parent!!)
            SystemFileSystem.sink(file).buffered().use { it.write(bytes) }
            file.toString()
        }.getOrNull()
    }

    /** The book is open (Android shows it in a rail tab): its tab is made or brought forward. */
    suspend fun bookOpened(book: app.granger.core.library.Book) {
        sessions.openTab(book.id, "", book.title)
    }

    /** The e-book reader's shared model ([EbookReaderModel.openBook] starts it); [close] clears it. */
    fun ebookReader(): OwnedViewModel<app.granger.ebook.EbookReaderModel> =
        OwnedViewModel { app.granger.ebook.EbookReaderModel(bookshelf, readingPrefs, scope) }

    /** Saves the reader's place in [bookId]: Readium's locator JSON, as Android stores it. */
    suspend fun savePosition(bookId: String, locatorJson: String, totalProgression: Double, chapterTitle: String) =
        bookshelf.savePosition(bookId, locatorJson, totalProgression, chapterTitle)

    suspend fun position(bookId: String): app.granger.core.library.BookPosition? = bookshelf.position(bookId)

    /**
     * What Define does for a word now (Plan I5 call 8): the newest Wiktionary pack, else the system dictionary when
     * [systemDictionary] can define, else nothing.
     */
    suspend fun dictionaryChoice(systemDictionary: Boolean): app.granger.ebook.DictionaryChoice =
        app.granger.ebook.Dictionary.choose(packLibrary.packs.first(), systemDictionary)

    /** [word]'s Wiktionary entry for a book in [bookLanguage] (Plan L3), in [packId] when nothing better is installed. */
    suspend fun define(packId: String, word: String, bookLanguage: String?): app.granger.ebook.DictionaryEntry? =
        app.granger.ebook.Dictionary.entry(packLibrary, packId, app.granger.ebook.Dictionary.normalise(word), bookLanguage, languages())

    /** Any source's archive: Wikipedia online by its language, else an installed pack. Blocking. */
    fun archive(packId: String): app.granger.core.zim.ZimArchive? = langOf(packId)?.let { wikipedia(it) } ?: packLibrary.archive(packId)

    // ---- Plan LB3: LibreTexts packs as shelves of textbooks (Android's GrangerApp.textbookPages) ----

    private val textbookPages = app.granger.core.library.TextbookPages(database, { packLibrary.archive(it) })
        .also { app.granger.core.library.TextbookPages.shared = it }

    /**
     * The words the textbook pages carry, in the app's language: Swift gives how to read them from its String Catalog,
     * and they're read as each page is made (Plan LB3 round 1), not once at start.
     */
    fun setTextbookWords(words: () -> app.granger.core.library.TextbookWords) {
        textbookPages.words = words
    }

    /**
     * A textbook's page or contents made by the reader in place of the pack's entry at [path] (Plan LB3 design 5);
     * null for any other path, so the pack's own entry is served. Blocking.
     */
    fun textbookItem(packId: String, path: String): app.granger.core.zim.ZimItem? = textbookPages.item(packId, path)

    /** A textbook page's or contents' title for the reader's bar ("Algebra · 1.1: Integers"); null otherwise. Blocking. */
    fun textbookTitle(packId: String, path: String): String? = textbookPages.titleOf(packId, path)

    /**
     * The reader's Contents on a textbook's page or contents (Plan LB3 round 2): the book's chapters and sections, read
     * ones and the page open marked, as Android's reader shows them; null for any other page.
     */
    suspend fun textbookContents(packId: String, path: String): app.granger.core.library.TextbookContents? =
        kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) { packLibrary.textbookContents(packId, path) }

    /** Whether [path] is a textbook's page or contents, which a link opens in the reader, not at a topic page. */
    fun isTextbookPath(path: String): Boolean = app.granger.core.library.TextbookPaths.isTextbookPath(path)

    /**
     * Where opening the textbook [bookId] goes: `[pack id, contents path]` in the pack's reader; null when [bookId]
     * isn't a textbook (it opens in the e-book reader) or its pack isn't here. Blocking.
     */
    fun textbookStart(bookId: String): List<String>? = kotlinx.coroutines.runBlocking {
        app.granger.core.library.Textbooks(database).start(bookId)?.let { (pack, path) -> listOf(pack.id, path) }
    }

    /**
     * DEBUG: book manifests for packs copied in by `-debugPack`, by the pack's file name (UI tests: the LibreTexts
     * fixture, Plan LB3). Set before [refreshPacks]; never set in a release build.
     */
    var debugManifests: Map<String, String> = emptyMap()

    /** A pack's Wikipedia language (`wikipedia_en_top_maxi` → `en`), or an online source's; null for another pack. */
    fun languageOf(packId: String): String? = langOf(packId) ?: runBlockingPack(packId)?.name?.let { WIKIPEDIA_LANGUAGE.find(it)?.groupValues?.get(1) }

    /** A pack's title for a screen's bar (Wikipedia online's sources are "Wikipedia"). Blocking. */
    fun packTitle(packId: String): String = if (langOf(packId) != null) "Wikipedia" else runBlockingPack(packId)?.title.orEmpty().ifBlank { "Wikipedia" }

    private fun runBlockingPack(packId: String) = kotlinx.coroutines.runBlocking { packLibrary.packs.first().firstOrNull { it.id == packId } }

    /** A pack article's card from its HTML (Android's ArticleCards.card for a pack): title, lead and plate picture. */
    private fun packCard(packId: String, path: String, sentences: Int, maxChars: Int): Triple<String, String, String?>? {
        val archive = packLibrary.archive(packId) ?: return null
        val resolved = archive.resolvePath(path) ?: return null
        val item = archive.read(resolved)?.takeIf { it.mimeType.startsWith("text/html") } ?: return null
        val html = app.granger.home.PlateRule.head(item.bytes.decodeToString())
        val lead = app.granger.home.LeadLinks.parse(html, resolved, sentences, maxChars)
        val picture = if (contentFilter.noPicture(packId, resolved)) null else thumbnail(archive, resolved, html)
        return Triple(lead.title.ifBlank { resolved.substringAfterLast('/').replace('_', ' ') }, lead.summary, picture)
    }

    private val sources = OnlineSources(
        client, kotlinx.coroutines.flow.flowOf(emptyList()), languages, { true },
        indexRandom = { id -> runCatching { indexes?.randomPath(id) }.getOrNull() },
        stores = stores,
    )

    /** Wikipedia in [lang] read online, through Saved for now and the kept copies. */
    fun wikipedia(lang: String): OnlineWikipediaArchive =
        sources.archive(lang) ?: OnlineWikipediaArchive(lang, client, stores = stores)

    private val keeper = Keeper({ wikipedia(it) }, kept, withPictures = savePictures, changed = { _version.value++ })

    // The online index set (Top .gqid + .gtime per language), opened once Swift has it on the phone.
    private var indexes: QidIndexes? = null
    private var times: TimeIndexes? = null

    /** The index set's files the catalog offers for [lang]: the Top entry's QID index and time index. */
    fun indexFiles(catalog: Catalog, lang: String): List<IndexFile> {
        val item = catalog.packs.firstOrNull { it.id == "wikipedia_${lang}_top_mini" } ?: return emptyList()
        val source = OnlineWikipediaArchive.packName(lang)
        return listOfNotNull(
            item.sidecars.firstOrNull { it.kind == "gqid" }?.let { IndexFile(IndexKind.QID, source, it.url, it.sha256, it.sizeBytes, "$source.gqid") },
            item.timeIndex?.let { IndexFile(IndexKind.TIME, source, it.url, it.sha256, it.sizeBytes, "$source.gtime") },
        )
    }

    /** Opens the index files at [paths] (pairs of kind and path); false when none of them opens. */
    fun openIndexes(files: List<OpenIndex>): Boolean {
        onlineQidFiles = files.filter { it.kind == IndexKind.QID }.map { it.source to app.granger.InstalledSidecar(it.path, "") }
        val q = files.filter { it.kind == IndexKind.QID }.mapNotNull { QidIndex.open(it.path, it.source) }
        val t = files.filter { it.kind == IndexKind.TIME }.mapNotNull { TimeIndex.open(it.path, it.source) }
        indexes = if (q.isEmpty()) null else QidIndexes(q)
        contentFilter.indexes = indexes
        times = if (t.isEmpty()) null else TimeIndexes(t)
        _version.value++
        return q.isNotEmpty() || t.isNotEmpty()
    }

    val hasIndexes: Boolean get() = indexes != null
    fun qidIndexes(): QidIndexes? = indexes
    fun timeIndexes(): TimeIndexes? = times

    private val copies = ArticleCopies(
        qids = { indexes ?: QidIndexes(emptyList()) },
        packs = ::knownPacks,
        online = gateOpen,
        onlineLanguages = { languages().toSet() },
        kept = { lang, title -> kept.get(lang, title)?.withPictures },
        io = Dispatchers.Default,
    )
    private val availability = ArticleAvailability(copies, ::knownPacks) { lang, title ->
        saved.has(OnlineStores.pageKey(lang, title))
    }

    /** The packs on the phone and the online sources, as Android's `knownPacks`. */
    private suspend fun knownPacks() = packLibrary.packs.first() + languages().map(OnlineSources::row)

    /** An article's mark (spec §3): a dot for on this phone, a ring for saved for now, none for online only. */
    suspend fun mark(lang: String, title: String): Mark = markOf(availability.of(OnlineWikipediaArchive.packName(lang), title))

    private fun markOf(a: Availability): Mark = when (a) {
        is Availability.OnPhone -> if (a.full) Mark.ON_PHONE else Mark.ON_PHONE_SHORTER
        Availability.Saved -> Mark.SAVED
        else -> Mark.NONE
    }

    /** Marks for a screen's worth of articles, keyed "lang:title". */
    suspend fun marks(articles: List<String>): Map<String, Mark> = articles.associateWith { key ->
        val lang = key.substringBefore(':')
        mark(lang, key.substringAfter(':'))
    }

    /** Whether [title] is kept, and with its pictures; null when it isn't. */
    fun keptState(lang: String, title: String): KeptArticle? = kept.get(lang, title)

    /**
     * About what keeping it takes, in bytes, under the setting in force (Android's `MarkSource.keepSize`): the page
     * saved for now and, under Save pictures, the saved pictures it shows; null when nothing is saved yet.
     */
    fun keepSize(lang: String, title: String): Long? {
        val key = OnlineStores.pageKey(lang, title)
        val page = saved.bytesOf(key) ?: return null
        if (!savePictures()) return page
        val html = saved.get(key)?.bytes?.decodeToString() ?: return page
        return page + OnlineWikipediaArchive.picturesOf(html).sumOf { saved.bytesOf(OnlineStores.pictureKey(it)) ?: 0L }
    }

    /** Keeps an online article; false when it couldn't be had (no signal and nothing saved). */
    suspend fun keep(lang: String, title: String): Boolean = keeper.keep(lang, title) != null

    suspend fun remove(lang: String, title: String) = keeper.remove(lang, title)

    // ---- Keep this room (Plan O2 Task 6), as GrangerApp wires Android's RoomKeepSource.

    private val roomKeeps = IosRoomKeep("$dir/keeproom", scope, gateOpen, { l, t -> kept.get(l, t) != null }, ::keep)
        .also { it.resume() }

    /** The offer for a room ([facetId]) or a whole subject (null); null when there's nothing to keep or get. */
    suspend fun roomOffer(subjectId: String, facetId: String?): app.granger.online.RoomOffer? {
        if (catalog == null) catalogSource.load()
        val qids = referenceLinks.qidIndexes()
        val ranked = if (facetId != null) qids.topInFacet("$subjectId.$facetId", ROOM_KEEP) else qids.topIn(subjectId, ROOM_KEEP, mainOnly = true)
        val onPhone = packLibrary.packs.first()
        val names = onPhone.mapTo(HashSet()) { it.name }
        // A "mini" file has only the articles' openings: it doesn't count as holding a room (GRA-223).
        val (minis, rest) = onPhone.partition { "_mini_" in it.filePath.substringAfterLast('/') }
        val whole = rest.mapTo(HashSet()) { it.name }
        val openings = minis.mapNotNull { m -> app.granger.online.ArticleCopies.languageOf(m.id, m)?.let { m.id to it } }.toMap()
        val packs = catalog?.packs.orEmpty()
        return app.granger.online.RoomOffers.build(
            app.granger.online.RoomOffers.asKept(ranked, qids::articlesOf, openings), isKept = { l, t -> kept.get(l, t) != null },
            keepsPictures = savePictures(),
            packs = if (facetId == null) packs.filter { it.zimName !in names } else packs,
            subjectId = subjectId,
            languages = languages(),
            facetId = facetId,
            coverage = catalog?.rooms,
            installed = if (facetId == null) names else whole,
        )
    }

    fun keepRoom(roomKey: String, offer: app.granger.online.RoomOffer) = roomKeeps.start(roomKey, offer.articles)
    fun cancelRoom(roomKey: String) = roomKeeps.cancel(roomKey)
    fun roomProgress(roomKey: String): app.granger.online.KeepProgress? = roomKeeps.progress(roomKey)

    // ---- Ready offline (Plan I4 Task 8), as Android's GrangerApp.readyOffline: the last month's reads, where each can be
    // read from, its subject, and what would fill the gaps.

    /**
     * Ready offline for [reads] (pack id, path; newest first, the last 30 days, history never leaves the phone): null
     * with nothing read lately. Each keep is costed at Save pictures' or Text only's size; the Top pack and one subject
     * pack per subject the phone lacks are the offers.
     */
    suspend fun readyOffline(reads: List<ArticleRef>): app.granger.online.ReadyOfflineUi? {
        val recent = reads.distinctBy { it.packId to it.path }.take(READY_RECENT)
        if (recent.isEmpty()) return null
        val q = indexes
        val counted = recent.mapNotNull { r ->
            val lang = langOf(r.packId) ?: return@mapNotNull null
            val qid = q?.qidInAnyLanguage(r.packId, r.path, lang)
            app.granger.online.RecentRead(
                r.packId, r.path, availability.of(r.packId, r.path), qid?.let { q.subjectsOf(it).firstOrNull() },
                inPack = q?.qidOf(r.packId, r.path) != null,
            )
        }
        if (counted.isEmpty()) return null
        val each = if (savePictures()) app.granger.online.RoomOffers.EACH_WITH_PICTURES else app.granger.online.RoomOffers.EACH_TEXT
        val lang = languages().firstOrNull() ?: "en"
        val installed = packLibrary.packs.first().mapTo(HashSet()) { it.name }
        val packs = catalog?.packs.orEmpty()
        val top = packs.filter { it.id.startsWith("wikipedia_${lang}_top_") && it.zimName !in installed }
            .minByOrNull { it.sizeBytes }?.let { app.granger.online.PackOffer(it.id, it.title, it.sizeBytes) }
        val subjectPacks = app.granger.online.SubjectPacks.smallestEach(
            packs.filter { it.zimName !in installed && !it.id.startsWith("wikipedia_${lang}_top") }, languages(),
        )
        return app.granger.online.ReadyOffline.of(counted, each, top, app.granger.online.ReadyOffline.SUBJECTS, subjectPacks)
    }

    /** Keeps the online-only articles you read lately (Ready offline's suggestion: language and title), one after another. */
    fun keepTheRead(articles: List<ArticleRef>) {
        scope.launch { for (a in articles) runCatching { keeper.keep(a.packId, a.path) } }
    }

    // ---- Outfitting (Plan I4 Task 8): Readiness's report (the knowledge domains, gaps, storage by source) over the
    // catalog, the packs, the books and the download ledger, as Android's ReadinessViewModel computes it.

    /**
     * The readiness report now. Blocking reads of the packs, books and records. The shelf's books count, as on Android
     * (Plan I8 G14: without them a Granger Classics book never counted as held).
     */
    suspend fun readinessReport(): app.granger.readiness.ReadinessReport = bookshelf.books.first().let { books ->
        app.granger.readiness.ReadinessModel.report(
            catalog, packLibrary.packs.first(), books, downloads.records.first(), app.granger.screens.todayEpochDay(),
            languages(), app.granger.screens.phoneLanguage(), app.granger.readiness.CopiedBooks.bytes(books),
        )
    }

    /** This session's full checks of Outfitting's files, by file key, and the rows being checked now (Plan I8 G14). */
    private val fileResults = kotlinx.coroutines.flow.MutableStateFlow<Map<String, app.granger.core.downloads.Integrity>>(emptyMap())
    private val fileChecks = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())

    /** Outfitting's files by source (Plan I8 G14, Android's By source rows): sizes with their vectors, and their checks. */
    suspend fun outfittingFiles(): List<app.granger.readiness.OutfittingFile> = kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) {
        app.granger.readiness.OutfittingFiles.rows(downloads.records.first(), packLibrary.packs.first(), catalog, fileResults.value, fileChecks.value)
    }

    /**
     * Checks a row's files in full against their checksums (Android's Check), one after another, and records each result in
     * the ledger. Returns when done.
     */
    suspend fun checkOutfittingFile(key: String) {
        if (key in fileChecks.value) return
        fileChecks.value = fileChecks.value + key
        try {
            val files = app.granger.readiness.OutfittingFiles.filesOf(key, downloads.records.first())
            for (r in files) {
                val result = kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) {
                    val quick = app.granger.core.downloads.Integrity.quick(r)
                    when {
                        quick == app.granger.core.downloads.Integrity.MISSING || quick == app.granger.core.downloads.Integrity.INCOMPLETE -> quick
                        r.kind == app.granger.core.downloads.ItemKind.VOICE || r.hash.startsWith(app.granger.core.downloads.UNVERIFIED_PREFIX) -> quick
                        app.granger.core.downloads.fileHash(r.filePath, r.hashAlgorithm)?.equals(r.hash, ignoreCase = true) == true ->
                            app.granger.core.downloads.Integrity.VERIFIED
                        else -> app.granger.core.downloads.Integrity.CORRUPTED
                    }
                }
                fileResults.value = fileResults.value + (app.granger.readiness.OutfittingFiles.keyOf(r) to result)
                if (result == app.granger.core.downloads.Integrity.VERIFIED || result == app.granger.core.downloads.Integrity.CORRUPTED) {
                    downloads.recordCheck(r.itemId, r.hash, result == app.granger.core.downloads.Integrity.VERIFIED)
                }
            }
        } finally {
            fileChecks.value = fileChecks.value - key
        }
    }

    /** Downloads a row's files again (Android's Download again): only the damaged ones of a row with several. */
    suspend fun repairOutfittingFile(key: String) {
        val records = downloads.records.first()
        val results = fileResults.value
        val damaged = kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) { app.granger.readiness.OutfittingFiles.toRepair(key, records, results) }
        for (r in damaged) {
            fileResults.value = fileResults.value - app.granger.readiness.OutfittingFiles.keyOf(r)
            downloads.repair(r.itemId)
        }
    }

    /** Updates for kept articles (Plan O5 Task 4): checked once a day while online, when Outfitting shows. */
    val keptUpdates = app.granger.online.KeptUpdates(
        revisions = { lang, titles -> client.revisions(lang, titles) },
        lastCheck = { platform.Foundation.NSUserDefaults.standardUserDefaults.doubleForKey("online.keptUpdatesChecked").toLong() },
        setLastCheck = { platform.Foundation.NSUserDefaults.standardUserDefaults.setDouble(it.toDouble(), "online.keptUpdatesChecked") },
    )

    /** Checks the kept articles for newer versions when a day has passed (blocking; off the main thread). */
    suspend fun checkKeptUpdates() {
        val all = database.keptArticleDao().all()
        kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) { keptUpdates.check(all, gateOpen()) }
    }

    /** Re-keeps the kept articles that have a newer version (Outfitting's Update / Update all). */
    suspend fun updateKept(articles: List<app.granger.core.library.KeptArticle>) {
        for (a in articles) if (keeper.keep(a.lang, a.title) != null) keptUpdates.done(a.lang, a.title)
    }

    /** The articles you kept, newest first. */
    val keptArticles: kotlinx.coroutines.flow.Flow<List<app.granger.core.library.KeptArticle>> get() = kept.articles

    // ---- Onboarding (Plan I4 Task 8): the shared first run, Pick a start and quick wins, and the voice (Plan I5 Task 8).

    // ---- Languages and feedback (Plan I7 Task 1): the shared models; the screens come in Task 4.

    /** The knowledge languages (Android's `KnowledgeLanguages`): the phone's language by default, when the catalog has it. */
    val knowledgeLanguages: app.granger.settings.KnowledgeLanguagesModel by lazy {
        app.granger.settings.KnowledgeLanguagesModel(
            DefaultsKnowledgePrefs(),
            kotlinx.coroutines.flow.flowOf(app.granger.screens.phoneLanguage()),
            catalogSource.state.map { it.catalog?.languages.orEmpty() }.distinctUntilChanged(),
        )
    }

    /** Settings › Language's knowledge section. */
    fun languageSettings(): OwnedViewModel<app.granger.settings.LanguageSettingsModel> =
        OwnedViewModel { app.granger.settings.LanguageSettingsModel(knowledgeLanguages) }

    /** The crash log in `crashes/` (Android's layout), its reports headed with [facts]. */
    fun crashRecords(facts: app.granger.feedback.BuildFacts): app.granger.feedback.CrashRecords =
        app.granger.feedback.CrashRecords(IosCrashStore("$dir/crashes"), facts, { app.granger.screens.nowMillis() }, ::crashStamp)

    /**
     * What Send feedback's email carries (Android's `FeedbackMail.facts`): the build, the tier (Ask is off on the iPhone,
     * as in Android's release), the free space, the packs and books counted, and the crash log's reports.
     */
    suspend fun feedbackFacts(records: app.granger.feedback.CrashRecords, build: app.granger.feedback.BuildFacts): app.granger.feedback.FeedbackFacts =
        kotlinx.coroutines.withContext(app.granger.screens.ioDispatcher) {
            app.granger.feedback.FeedbackFacts(
                build = build,
                tier = "Library (Ask off)",
                freeBytes = runCatching { freeBytes() }.getOrNull(),
                packs = packLibrary.packs.first().size,
                books = app.granger.feedback.FeedbackReport.bookCount(bookshelf.books.first()),
                crashes = records.list(),
            )
        }

    /** Whether the first run was finished or skipped once. */
    val onboardingPrefs = DefaultsOnboardingPrefs()

    /**
     * The first run's model, from [startAt] (WELCOME on a first start; OUTFIT from Settings' Outfit for offline). Swift
     * keeps the knowledge language ([setKnowledge]) and the privacy line ([onPrivacySeen]).
     */
    fun onboarding(
        startAt: app.granger.onboarding.Step, phoneLanguages: List<String>, countryCode: String,
        setKnowledge: (List<String>) -> Unit, onPrivacySeen: () -> Unit,
    ): OwnedViewModel<app.granger.onboarding.OnboardingViewModel> {
        val knowledge = MutableStateFlow(languages())
        return OwnedViewModel {
            app.granger.onboarding.OnboardingViewModel(
                catalog = catalogSource, library = packLibrary, downloads = downloads, volumes = volumes, prefs = downloadPrefs,
                askTier = false, canRun = { IosMeaning.canRun(it, totalRamBytes) }, totalRamBytes = totalRamBytes,
                onboardingPrefs = onboardingPrefs, askOn = false, research = false, dense = false, countryCode = countryCode,
                offerVoice = true, io = app.granger.screens.ioDispatcher, now = { app.granger.screens.nowMillis() },
                knowledge = knowledge, setKnowledge = { langs -> knowledge.value = langs; setKnowledge(langs) },
                books = bookshelf.books,
                phoneLanguages = { phoneLanguages }, appLanguage = { app.granger.screens.phoneLanguage() },
                enqueue = { group, items, volume, wifi ->
                    downloads.enqueueGroup(group, items.map { app.granger.core.downloads.downloadSpecOf(it, group) }, volume.root, wifi)
                },
                chooseOnline = true, onPrivacySeen = onPrivacySeen, startAt = startAt,
            )
        }
    }

    // ---- Home's feeds (Plan I4 Task 8): the shared feed engine over the packs (books join in I5).

    private val homeFeedsStore = app.granger.core.library.RoomHomeFeeds(database)

    private val feedDrawer by lazy {
        app.granger.home.FeedDrawer(
        archiveOf = { packLibrary.archive(it.id) },
        chunksOf = { emptyList() },
        bookSearch = { emptyList() },
        librarySearch = packSearch,
        languages = { languages() },
        hides = contentFilter::hides,
        noPicture = contentFilter::noPicture,
        thumbnail = { archive, path, html -> thumbnail(archive, path, html) },
        )
    }

    private val feedSnapshot = packLibrary.packs.map { packs ->
        app.granger.home.LibrarySnapshot(
            packs.filter { it.status == app.granger.core.library.PackStatus.OK }, emptyList(), emptyList(), emptyList(), emptyList(), catalog,
        )
    }

    /** Home's feeds: each feed's cards, Add feed's scopes; the defaults are added once, the first time. */
    fun homeFeeds(): Owned<app.granger.home.HomeFeedsModel> = owned { scope ->
        app.granger.home.HomeFeedsModel(scope, homeFeedsStore, feedDrawer, feedSnapshot, app.granger.screens.ioDispatcher, { app.granger.screens.CivilDate.today() })
            .also { model ->
                val d = platform.Foundation.NSUserDefaults.standardUserDefaults
                scope.launch {
                    model.seedDefaults({ d.boolForKey("home.feedsSeeded") }, { d.setBool(true, "home.feedsSeeded") }, { languages() })
                }
            }
    }

        /** Gets a catalog pack (Ready offline's and Outfitting's offers): queued on this iPhone, under the Wi-Fi rule. */
    suspend fun getPack(id: String): app.granger.core.downloads.EnqueueResult? {
        val item = catalog?.let { c -> (c.packs + c.books).firstOrNull { it.id == id } } ?: return null
        return downloads.enqueue(item, downloadRoot, wifiOnly())
    }

    /** Everything kept, newest first (Outfitting's list, Settings' count). */
    suspend fun keptArticles(): List<KeptArticle> = database.keptArticleDao().observeAll().first()

    /** Saved for now's size in bytes, and Clear. */
    fun savedBytes(): Long = saved.size()
    fun clearSaved() { saved.clear(); _version.value++ }
    /** Holds Saved for now to the cap (after the cap is lowered). */
    fun trimSaved() { saved.trim(savedCapMb() * 1024L * 1024); _version.value++ }

    // ---- Topic pages (Plan I3 Task 7), wired as GrangerApp wires Android's TopicSource for online articles.

    /** The adult flags as the volunteered screens apply them (Related, Explore, Home, games). */
    val contentFilter = app.granger.core.library.ContentFilter(keepAdultOff)

    /** The verified catalog, once Swift has it: the topic records' entries come from it, and Get more lists it. */
    var catalog: Catalog? = null
        set(value) {
            field = value
            catalogSource.publish(value)
        }

    /** The catalog as Get more's shared model reads it (Android's CatalogRepository); Swift fetches and verifies it. */
    val catalogSource = IosCatalogSource(includeVectors = meaning.on)

    private val remoteRecords = app.granger.core.online.RemoteRecords(
        app.granger.core.online.UrlSessionFetch(userAgent = GrangerCoreEntry.userAgent(appVersion)),
        entryFor = { lang ->
            catalog?.packs.orEmpty().firstOrNull { it.records != null && app.granger.core.catalog.Languages.codes(it.language).firstOrNull() == lang }?.records
        },
        dirFolder = "$dir/records",
        saved = object : app.granger.core.online.SavedBlocks {
            override fun get(key: String) = saved.get(key)?.bytes
            override fun put(key: String, bytes: ByteArray) { saved.put(key, "RECORDS", bytes, "application/octet-stream"); trimSaved() }
            override fun remove(key: String) = saved.remove(key)
        },
        canFetch = gateOpen,
    )

    /** A picture of an online article cached as a file (Android's ArticleThumbnails.picture, without the resize). */
    fun picture(lang: String, url: String): String? {
        val name = sha1(url.encodeToByteArray()).hex()
        val path = kotlinx.io.files.Path(cacheDir, "pictures", name)
        if (kotlinx.io.files.SystemFileSystem.metadataOrNull(path)?.isRegularFile == true) return path.toString()
        val item = wikipedia(lang).read(OnlineWikipediaArchive.IMG + url.substringAfter("://")) ?: return null
        return runCatching {
            kotlinx.io.files.SystemFileSystem.createDirectories(kotlinx.io.files.Path(cacheDir, "pictures"))
            kotlinx.io.files.SystemFileSystem.sink(path).buffered().use { it.write(item.bytes) }
            path.toString()
        }.getOrNull()
    }

    private fun langOf(packId: String) = OnlineWikipediaArchive.languageOf(packId)

    val topics: app.granger.topic.TopicSource = app.granger.topic.TopicSource(
        header = { packId, path ->
            val lang = langOf(packId) ?: return@TopicSource packCard(packId, path, 3, TOPIC_LEAD_CHARS)?.let { (title, summary, picture) ->
                app.granger.topic.TopicHeader(app.granger.core.library.PageTitles.clean(title), app.granger.topic.TopicSource.blurb(summary), picture)
            }
            val s = wikipedia(lang).summary(path) ?: return@TopicSource null
            app.granger.topic.TopicHeader(
                app.granger.core.library.PageTitles.clean(s.title),
                app.granger.topic.TopicSource.blurb(app.granger.home.LeadLinks.summaryOf(s.extract, 3, TOPIC_LEAD_CHARS)),
                s.thumbnail?.let { picture(lang, it) },
            )
        },
        lead = { packId, path ->
            val lang = langOf(packId) ?: return@TopicSource packCard(packId, path, 2, app.granger.home.LeadLinks.MAX_SUMMARY)?.let { (title, summary, picture) ->
                app.granger.ebook.ArticleLead(app.granger.core.library.PageTitles.clean(title), summary, picture)
            }
            val s = wikipedia(lang).summary(path) ?: return@TopicSource null
            val thumb = if (contentFilter.noPicture(packId, path) || (s.qid?.let(contentFilter::noPicture) == true)) null else s.thumbnail?.let { picture(lang, it) }
            app.granger.ebook.ArticleLead(app.granger.core.library.PageTitles.clean(s.title), app.granger.home.LeadLinks.summaryOf(s.extract), thumb)
        },
        times = { times ?: TimeIndexes(emptyList()) },
        qids = { indexes ?: QidIndexes(emptyList()) },
        languageOf = { id -> languageOf(id) },
        packIds = {
            languages().associate { OnlineWikipediaArchive.packName(it) to OnlineWikipediaArchive.packName(it) } +
                packLibrary.packs.first().filter { it.name.isNotBlank() }.associate { it.name to it.id }
        },
        footer = if (IosFeatures.LINKED_CLASSICS) referenceLinks else null,
        related = { name, path, _ ->
            val lang = langOf(name)
            if (lang == null) app.granger.core.library.Related(emptyList(), emptyList()) else {
                val source = OnlineWikipediaArchive.packName(lang)
                val hits = client.related(lang, path.substringAfterLast('/'), app.granger.topic.TopicSource.SHOWN * 2)
                    // Related is volunteered: an article the adult-content filter hides isn't offered.
                    .filterNot { r -> r.qid?.let(contentFilter::hides) == true }
                    .mapIndexed { i, r -> app.granger.core.library.RelatedHit(app.granger.core.research.SourceKind.ARTICLE, source, r.key, 1f - i / 100f) }
                app.granger.core.library.Related(hits, emptyList())
            }
        },
        bookOf = { id -> libraryBook(id) },
        libraryLanguages = { languages().toSet() },
        // A broad topic's figures (Plan EX D5) from a pack's own pictures, cached as files (Plan I4 Task 8).
        figure = { packId, image -> if (langOf(packId) != null) null else packLibrary.archive(packId)?.let { archivePicture(it, image, whole = false) } },
        prefetch = { packId, paths -> langOf(packId)?.let { wikipedia(it).prefetch(paths) } },
        onlineQid = { packId, path -> langOf(packId)?.let { wikipedia(it).summary(path)?.qid } },
        records = { packId, lang, qid -> remoteRecords.record(lang, qid, packId)?.withoutHidden(contentFilter.isOn) },
    )

    // ---- Home (Plan I3 Task 8): Wander, the timeline and the games, wired as GrangerNavHost wires Android's.

    /** The online sources as pack rows, while they can be read (offline, Wander and the timeline walk only what opens). */
    private fun openSources(): List<app.granger.core.library.Pack> = if (gateOpen()) languages().map(OnlineSources::row) else emptyList()

    /** The time indexes a volunteered screen may use: none of an online source while the gate is shut. */
    suspend fun volunteeredTimes(): TimeIndexes {
        val t = times ?: return TimeIndexes(emptyList())
        return if (gateOpen()) t else t.without(languages().map(OnlineWikipediaArchive::packName).toSet())
    }

    /** One of an archive's pictures, cached as a file; a drawing or emblem ([whole]) is named so screens don't crop it. */
    fun archivePicture(archive: app.granger.core.zim.ZimArchive, imagePath: String, whole: Boolean): String? = runCatching {
        val name = sha1("${archive.uuid}/$imagePath".encodeToByteArray()).hex() + if (whole) app.granger.explore.ThumbnailNames.WHOLE_SUFFIX else ".jpg"
        val path = kotlinx.io.files.Path(cacheDir, "thumbs", name)
        if (kotlinx.io.files.SystemFileSystem.metadataOrNull(path)?.isRegularFile == true) return@runCatching path.toString()
        val item = archive.read(imagePath) ?: return@runCatching null
        kotlinx.io.files.SystemFileSystem.createDirectories(kotlinx.io.files.Path(cacheDir, "thumbs"))
        kotlinx.io.files.SystemFileSystem.sink(path).buffered().use { it.write(item.bytes) }
        path.toString()
    }.getOrNull()

    /** An article's plate picture by the picture rule (Plan EX P0), as Android's ArticleThumbnails.thumbnail. */
    fun thumbnail(archive: app.granger.core.zim.ZimArchive, articlePath: String, html: String): String? = runCatching {
        app.granger.home.PlateRule.ranked(html, articlePath).asSequence()
            .mapNotNull { (path, whole) -> archive.resolvePath(path)?.let { it to whole } }.distinctBy { it.first }
            .take(app.granger.home.PlateRule.MAX_TRIED)
            .firstNotNullOfOrNull { (path, whole) -> archivePicture(archive, path, whole) }
    }.getOrNull()

    /** An article's picture for a screen Granger fills by itself: the summary's online; none the adult flags leave out. */
    fun volunteeredPicture(packId: String, path: String): String? {
        if (contentFilter.noPicture(packId, path)) return null
        val lang = langOf(packId) ?: return null
        return wikipedia(lang).summary(path)?.thumbnail?.let { picture(lang, it) }
    }

    /** Title search in the online Wikipedias (Wander's start search). */
    private fun titles(query: String): List<app.granger.core.library.SearchHit> = languages().flatMap { lang ->
        runCatching { client.titles(lang, query, 10) }.getOrDefault(emptyList()).map {
            app.granger.core.library.SearchHit(OnlineWikipediaArchive.packName(lang), "Wikipedia", it.key, it.title)
        }
    }

    fun wander(): Owned<app.granger.home.WanderModel> = owned { scope ->
        app.granger.home.WanderModel(
            scope = scope,
            encyclopedias = { openSources() },
            archiveOf = { wikipedia(OnlineWikipediaArchive.languageOf(it.id) ?: "en") },
            thumbnail = ::thumbnail,
            titles = { titles(it) },
            hides = contentFilter::hides,
            noPicture = contentFilter::noPicture,
        )
    }

    /** The timeline, opened at [packId]/[path] when given (Show in time), else a random century's best known. */
    fun timeline(packId: String?, path: String?): Owned<app.granger.home.TimelineModel> = owned { scope ->
        app.granger.home.TimelineModel(
            scope = scope,
            indexes = { volunteeredTimes() },
            picture = { p, a -> volunteeredPicture(p, a) },
            startAt = if (packId != null && path != null) packId to path else null,
        )
    }

    /** Home's mixed games ([mixed]) or the Games screen's runs of one game. */
    fun games(mixed: Boolean, start: app.granger.home.GameKind?): Owned<app.granger.home.GameModel> = owned { scope ->
        app.granger.home.GameModel(
            scope = scope,
            indexes = { volunteeredTimes() },
            picture = { p, a -> volunteeredPicture(p, a) },
            store = gameStore,
            mixed = mixed,
            start = start,
        )
    }

    private val gameStore: app.granger.home.GameStore = DefaultsGameStore("games")

    // ---- Explore (Plan I3 Task 9), wired as GrangerNavHost wires Android's ExploreSources for Wikipedia online.

    /** The rooms' one-line descriptions: the bundled `rooms.json`, read by Swift. */
    var roomsJson: () -> String = { "{}" }
    private val roomDescriptions by lazy { app.granger.explore.RoomDescriptions { roomsJson() } }

    /** Wikipedia online's index set on its way, as Swift sees it (Explore says so while it comes). */
    val indexWait = MutableStateFlow(app.granger.online.IndexWait.NONE)
    fun setIndexComing(coming: Boolean) {
        indexWait.value = if (coming) app.granger.online.IndexWait.COMING else app.granger.online.IndexWait.NONE
    }

    val seen: app.granger.explore.SeenStore = DefaultsSeenStore("explore.seen")

    val exploreSources = app.granger.explore.ExploreSources(
        qids = { indexes ?: QidIndexes(emptyList()) },
        times = { times ?: TimeIndexes(emptyList()) },
        picture = { packId, path -> volunteeredPicture(packId, path) },
        packs = kotlinx.coroutines.flow.flow { emit(languages().map { OnlineSources.row(it) to "general" }) },
        isWikipedia = { it.name.startsWith("wikipedia_") },
        look = { packId, path ->
            val lang = langOf(packId)
            val s = lang?.let { wikipedia(it).summary(path) }
            if (s == null) null else app.granger.explore.ArticleLook(
                if (contentFilter.noPicture(packId, path)) null else s.thumbnail?.let { picture(lang, it) },
                app.granger.explore.firstSentence(s.extract),
            )
        },
        roomDescription = { key, language -> roomDescriptions.of(key, language) },
        seen = seen,
        onlineIndex = indexWait,
        // Only the library's languages, as Search and Android (Neal, 2026-12-23); read afresh each time it's asked.
        languages = kotlinx.coroutines.flow.flow { emit(languages().toSet()) },
        languageOf = { langOf(it) },
        // Book collections join subjects by the catalog's own `subjects` (Android's collections, the same rule).
        collections = kotlinx.coroutines.flow.combine(
            packLibrary.packs, bookshelf.books, catalogSource.state, downloads.records,
        ) { packs, books, state, records ->
            app.granger.explore.collectionsBySubject(
                app.granger.explore.collectionMembers(packs, books, state?.catalog, records), languages().toSet(),
            )
        }.flowOn(app.granger.screens.ioDispatcher),
    )

    /** Explore's landing model; [close] clears it. */
    fun explore(): OwnedViewModel<app.granger.explore.ExploreViewModel> =
        OwnedViewModel { app.granger.explore.ExploreViewModel(exploreSources, language = { languages().firstOrNull() ?: "en" }) }

    /** A subject's page ([facetId] null, [listing] false), a room ([facetId]), or a whole-subject listing. */
    fun subject(subjectId: String, facetId: String?, listing: Boolean): OwnedViewModel<app.granger.explore.SubjectViewModel>? {
        val subject = app.granger.explore.Subject.of(subjectId) ?: return null
        return OwnedViewModel {
            // The rooms' descriptions and the A–Z follow the app's language, as Android's (phoneLanguage, the default).
            val page = !listing && facetId == null
            app.granger.explore.SubjectViewModel(
                subject, exploreSources, facetId = facetId, listing = !page,
                // The page's "In your books": the Classics that hold a subject's article (Android's booksWithWorks).
                books = {
                    if (!page || !IosFeatures.LINKED_CLASSICS) emptyList()
                    else referenceLinks.booksWithWorks().map { (b, work) ->
                        app.granger.explore.ExploreBook(b.bookId, b.title, b.cover, work, bookshelf.book(b.bookId)?.language)
                    }
                },
            )
        }
    }

    /**
     * A subject's quiz (Plan EX Task 3): the same games, dealt only from the dated articles whose main subject it is; its
     * own count and best runs.
     */
    fun subjectGames(subjectId: String): Owned<app.granger.home.GameModel> = owned { scope ->
        var set: app.granger.core.library.SubjectSet? = null
        app.granger.home.GameModel(
            scope = scope,
            indexes = {
                val s = set ?: exploreSources.qids().subjectSet(subjectId).also { set = it }
                val open = volunteeredTimes().packIds
                val t = exploreSources.times()
                t.without(t.packIds - open).only { s.isMain(it) }
            },
            picture = { p, a -> volunteeredPicture(p, a) },
            store = DefaultsGameStore("games_$subjectId"),
            mixed = false,
        )
    }

    /** Where Wander starts in a subject, or in one of its rooms ([facetId]): one of its articles at random. */
    suspend fun wanderStart(subjectId: String, facetId: String?): app.granger.explore.ExploreArticle? {
        val q = exploreSources.qids()
        val pool = if (facetId != null) q.topInFacet("$subjectId.$facetId", WANDER_POOL) else q.topIn(subjectId, WANDER_POOL, mainOnly = true)
        return pool.filterNot { contentFilter.hides(it.packId, it.path) }.takeIf { it.isNotEmpty() }?.random()?.let { app.granger.explore.ExploreArticle(it.packId, it.path, app.granger.explore.titleOf(it.path)) }
    }

    /** Explore's broad topics and the quilt read through the topic source. */
    suspend fun around(packId: String, path: String, plates: List<String>): app.granger.topic.QuiltAround =
        topics.around(packId, path, plates.map { packId to it })

    // ---- Plan GX: pointing to what isn't kept (G19, G21, G22, G23). A block of its own, for an easy merge. ----

    /** The phone's region ("PE"), set by Swift from `Locale.current.region`, for the map offer (G21); blank for none. */
    var gxCountryCode: String = ""

    /** What's offered once and what Search's pointers dismissed (Android's `keep_offers` preferences). */
    private val gxDefaults get() = platform.Foundation.NSUserDefaults.standardUserDefaults

    /**
     * Plan GX: Wiktionary (G19), the region's map (G21) and WikiMed (G22), each offered once with its size, remembered
     * whichever way it's answered. Swift shows [KeepOffers.offer] as an alert and calls [KeepOffers.shelfOpened] and
     * [KeepOffers.outfittingOpened].
     */
    val keepOffers: app.granger.offers.KeepOffers by lazy {
        app.granger.offers.KeepOffers(
            prefs = object : app.granger.offers.KeepOfferPrefs {
                override fun answered(kind: app.granger.offers.KeepOfferKind) = gxDefaults.boolForKey("gx.offered.${kind.key}")
                override fun setAnswered(kind: app.granger.offers.KeepOfferKind) = gxDefaults.setBool(true, "gx.offered.${kind.key}")
            },
            catalog = catalogSource, installed = packLibrary.packs, downloads = downloads,
            languages = { languages() }, countryCode = { gxCountryCode },
            history = sessions.history,
            root = { downloadRoot }, wifiOnly = { wifiOnlyNow() }, scope = scope,
        )
    }

    /** Plan GX, G23: Search's pointers, the top online hit's subjects read from its topic record (Plan O6). */
    val packPointers: app.granger.search.PackPointerFinder by lazy {
        app.granger.search.PackPointerFinder(
            catalog = catalogSource, installed = packLibrary.packs, downloads = downloads, languages = { languages() },
            prefs = object : app.granger.search.PointerPrefs {
                @Suppress("UNCHECKED_CAST")
                override val dismissed: Set<String> get() = (gxDefaults.stringArrayForKey("gx.pointers.dismissed") as? List<String>).orEmpty().toSet()
                override fun dismiss(key: String) = gxDefaults.setObject((dismissed + key).toList(), "gx.pointers.dismissed")
            },
            root = { downloadRoot }, wifiOnly = { wifiOnlyNow() },
            topicSubjects = { hit ->
                val lang = app.granger.core.online.OnlineWikipediaArchive.languageOf(hit.packId)
                if (lang == null || !canFetchOnline()) emptyList() else kotlinx.coroutines.withContext(Dispatchers.Default) {
                    client.summaries(lang, listOf(hit.path))[hit.path]?.qid?.let { remoteRecords.record(lang, it, hit.packId)?.subjects }.orEmpty()
                }
            },
        )
    }

    /** G19: Define's choice with the online Wiktionary, while Granger can reach it, before the system dictionary. */
    suspend fun dictionaryChoiceOnline(systemDictionary: Boolean): app.granger.ebook.DictionaryChoice =
        app.granger.ebook.Dictionary.choose(packLibrary.packs.first(), systemDictionary, online = canFetchOnline())

    /** G19: [word]'s page on the online Wiktionary for a book in [bookLanguage]. */
    fun onlineDefineUrl(word: String, bookLanguage: String?): String =
        app.granger.ebook.Dictionary.onlineUrl(app.granger.ebook.Dictionary.normalise(word), bookLanguage, languages())

    /** G19: Wiktionary to offer in the online Define sheet; null once answered. */
    suspend fun dictionaryOffer(): app.granger.offers.KeepOffer? = keepOffers.dictionaryOffer()

    /** A pack's size as Swift shows it beside Keep. */
    fun gxBytes(bytes: Long): String = app.granger.screens.bytesText(bytes)

    private fun <T : Any> owned(make: (CoroutineScope) -> T): Owned<T> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        return Owned(make(scope), scope)
    }
}

/** A model with the scope it runs in: Swift closes it when its screen goes. */
class Owned<T : Any>(val model: T, private val scope: CoroutineScope) {
    fun close() = scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() ?: Unit
}

/** A view model kept in its own store, so Swift can clear it (its scope ends) when its screen goes. */
class OwnedViewModel<T : androidx.lifecycle.ViewModel>(make: () -> T) {
    private val store = androidx.lifecycle.ViewModelStore()
    val model: T = make().also { store.put("model", it) }
    fun close() = store.clear()
}

/** Where the reader has been in Explore, in NSUserDefaults as JSON (Android keeps it in a prefs file). */
/**
 * The catalog for the shared screens (Plan I4 Task 6). Swift downloads and verifies it (CryptoKit) and hands it over
 * through [publish]; [load] and [refresh] ask Swift for it through [fetch]. As a release build without Ask on Android
 * lists it: only evaluated models, and search vectors where search by meaning runs ([includeVectors]).
 */
class IosCatalogSource(
    /** Search vectors are listed (sizes, the review, the downloads) where search by meaning runs, as Android's. */
    private val includeVectors: Boolean = false,
) : app.granger.core.catalog.CatalogSource {
    private val _state = MutableStateFlow(app.granger.core.catalog.CatalogState())
    override val state: StateFlow<app.granger.core.catalog.CatalogState> get() = _state

    /** Swift's fetch (LibraryModel.loadCatalog), started on its own task; it calls [publish] when done. */
    var fetch: (refresh: Boolean) -> Unit = {}

    fun publish(catalog: Catalog?) {
        _state.value = if (catalog == null) _state.value.copy(refreshing = false)
        else app.granger.core.catalog.CatalogState(catalog.forBuild(includeUnevaluatedModels = false, includeVectors = includeVectors), app.granger.screens.nowMillis())
    }

    override suspend fun load() { if (_state.value.catalog == null) fetch(false) }

    override suspend fun refresh() {
        _state.value = _state.value.copy(refreshing = true)
        fetch(true)
    }
}

/** What's remembered about telling of updates (Android's SharedPreferences "updates"). */
class DefaultsUpdatePrefs : app.granger.updates.UpdatePrefs {
    private val d = platform.Foundation.NSUserDefaults.standardUserDefaults
    private fun set(key: String) = d.stringArrayForKey(key).orEmpty().mapTo(HashSet()) { it.toString() }
    override var tell: Boolean
        get() = d.objectForKey("updates.tell")?.let { d.boolForKey("updates.tell") } ?: true
        set(value) = d.setBool(value, "updates.tell")
    override var announced: Set<String>
        get() = set("updates.announced")
        set(value) = d.setObject(value.toList(), "updates.announced")
    override var announcedAt: Long
        get() = d.doubleForKey("updates.announcedAt").toLong()
        set(value) = d.setDouble(value.toDouble(), "updates.announcedAt")
    override var dismissed: Set<String>
        get() = set("updates.dismissed")
        set(value) = d.setObject(value.toList(), "updates.dismissed")
    override var offered: Boolean
        get() = d.boolForKey("updates.offered")
        set(value) = d.setBool(value, "updates.offered")
}

/** One of Your sources' sections: a knowledge area, Other, or Maps. */
data class SourceGroup(val id: String, val title: String, val rows: List<SourceRow>)

/** A pack in Your sources, with how many PDFs and EPUBs it holds (Files in this pack). */
data class SourceRow(val pack: app.granger.core.library.Pack, val files: Int, val map: Boolean)

/** Onboarding's marks in UserDefaults (Android's SharedPreferences "onboarding"). */
class DefaultsOnboardingPrefs : app.granger.onboarding.OnboardingPrefs {
    private val d = platform.Foundation.NSUserDefaults.standardUserDefaults
    override var done: Boolean
        get() = d.boolForKey("onboarding.done")
        set(value) = d.setBool(value, "onboarding.done")
    override var outfitGroup: String?
        get() = d.stringForKey("onboarding.outfitGroup")
        set(value) { if (value == null) d.removeObjectForKey("onboarding.outfitGroup") else d.setObject(value, "onboarding.outfitGroup") }
}

/** Library's side last chosen (Plan LB2 call 1), in UserDefaults. */
class DefaultsLibrarySidePrefs : app.granger.library.LibrarySidePrefs {
    private val d = platform.Foundation.NSUserDefaults.standardUserDefaults
    override var side: app.granger.library.LibrarySide?
        get() = d.stringForKey("library.side")?.let { s -> app.granger.library.LibrarySide.entries.firstOrNull { it.name == s } }
        set(value) { if (value == null) d.removeObjectForKey("library.side") else d.setObject(value.name, "library.side") }
}

/** Get more's settings in UserDefaults: Wi-Fi only (Settings' own key), the volume (one on the iPhone), ask before large. */
class DefaultsDownloadPrefs(prefix: String) : app.granger.sources.DownloadPrefs, app.granger.core.downloads.QueuePrefs by DefaultsQueuePrefs(prefix) {
    private val d = platform.Foundation.NSUserDefaults.standardUserDefaults
    private val askKey = "$prefix.askBeforeLarge"
    override var wifiOnly: Boolean
        get() = d.objectForKey("wifiOnly")?.let { d.boolForKey("wifiOnly") } ?: true
        set(value) = d.setBool(value, "wifiOnly")
    override var volumePath: String? = null
    override var askBeforeLarge: Boolean
        get() = d.objectForKey(askKey)?.let { d.boolForKey(askKey) } ?: true
        set(value) = d.setBool(value, askKey)
}

/** The queue's own settings (Pause all, where this round began) in UserDefaults, as Android's DownloadPrefs. */
class DefaultsQueuePrefs(private val prefix: String) : app.granger.core.downloads.QueuePrefs {
    private val d = platform.Foundation.NSUserDefaults.standardUserDefaults
    override var paused: Boolean
        get() = d.boolForKey("$prefix.paused")
        set(value) = d.setBool(value, "$prefix.paused")
    override var batchStartedAt: Long
        get() = d.doubleForKey("$prefix.batchStartedAt").toLong()
        set(value) = d.setDouble(value.toDouble(), "$prefix.batchStartedAt")
}

class DefaultsSeenStore(private val key: String) : app.granger.explore.SeenStore {
    private val d = platform.Foundation.NSUserDefaults.standardUserDefaults
    private val flow = MutableStateFlow(load())
    override val state: StateFlow<app.granger.explore.Seen> get() = flow

    private fun load(): app.granger.explore.Seen = runCatching {
        val o = kotlinx.serialization.json.Json.parseToJsonElement(d.stringForKey(key) ?: return app.granger.explore.Seen()) as kotlinx.serialization.json.JsonObject
        val on = (o["on"] as? kotlinx.serialization.json.JsonPrimitive)?.content != "false"
        val first = (o["first"] as? kotlinx.serialization.json.JsonObject).orEmpty().mapValues { (it.value as kotlinx.serialization.json.JsonPrimitive).content.toLong() }
        app.granger.explore.Seen(on, first)
    }.getOrDefault(app.granger.explore.Seen())

    private fun save(s: app.granger.explore.Seen) {
        flow.value = s
        val json = kotlinx.serialization.json.buildJsonObject {
            put("on", kotlinx.serialization.json.JsonPrimitive(s.on))
            put("first", kotlinx.serialization.json.buildJsonObject { s.first.forEach { (k, v) -> put(k, kotlinx.serialization.json.JsonPrimitive(v)) } })
        }
        d.setObject(json.toString(), key)
    }

    override fun mark(kind: app.granger.explore.SeenKind, id: String) {
        val s = flow.value
        if (s.on && !s.has(kind, id)) save(s.copy(first = s.first + (app.granger.explore.Seen.key(kind, id) to app.granger.screens.nowMillis())))
    }
    override fun setOn(on: Boolean) = save(flow.value.copy(on = on))
    override fun clear() = save(flow.value.copy(first = emptyMap()))
}

/** Rounds played, the level and best runs in NSUserDefaults (Android keeps them in its prefs). */
class DefaultsGameStore(private val prefix: String) : app.granger.home.GameStore {
    private val d = platform.Foundation.NSUserDefaults.standardUserDefaults
    override var played: Int
        get() = d.integerForKey("$prefix.played").toInt()
        set(v) = d.setInteger(v.toLong(), "$prefix.played")
    override var level: Int
        get() = d.integerForKey("$prefix.level").toInt()
        set(v) = d.setInteger(v.toLong(), "$prefix.level")
    override fun best(kind: app.granger.home.GameKind): Int = d.integerForKey("$prefix.best.${kind.name}").toInt()
    override fun setBest(kind: app.granger.home.GameKind, score: Int) = d.setInteger(score.toLong(), "$prefix.best.${kind.name}")
}

/** Topic pages, Explore and Home read through this (Plan I3 Tasks 7–9). */
private const val TOPIC_LEAD_CHARS = 420
/** Wander's start pool in a subject or room (Android's SubjectViewModel.WANDER_POOL). */
private const val WANDER_POOL = 300

/** The recent reads Ready offline counts at most (Android's READY_RECENT). */
private const val READY_RECENT = 60

/** How many of a room's best-known articles Keep this room takes (Android's ROOM_KEEP). */
private const val ROOM_KEEP = 60

/** A Wikipedia pack's language in its ZIM name (`wikipedia_en_top_maxi`), as Android's GrangerApp reads it. */
private val WIKIPEDIA_LANGUAGE = Regex("^wikipedia_([a-z]{2,3})_")

enum class Mark { ON_PHONE, ON_PHONE_SHORTER, SAVED, NONE }
enum class IndexKind { QID, TIME }

/** One file of the online index set: where to fetch it, its sha256 and size, and the name to keep it under. */
data class IndexFile(val kind: IndexKind, val source: String, val url: String, val sha256: String, val sizeBytes: Long, val fileName: String)

/** An index file on the phone, to open. */
/** An article by its source and path (for Ready offline's keeps: language and title). */
data class ArticleRef(val packId: String, val path: String)

/** A pack's PDF or EPUB opened: its [book], or why not ([problem], or [notListed] for an EPUB its pack doesn't list). */
data class PackDocumentResult(val book: app.granger.core.library.Book?, val problem: PackDocumentProblem?, val notListed: Boolean)

data class OpenIndex(val kind: IndexKind, val source: String, val path: String)

/** UserDefaults: the embedder has followed the first search vectors once (Android's `embedder-followed` file). */
private const val EMBEDDER_FOLLOWED = "embedder.followed"

/** A vector file's embedder or source sha256 when there is none to name (a test's file). */
private val NO_SHA = "0".repeat(64)

/** Best matches' media cards, at most (Android's `LibraryPassageFinder` default). */
private const val MEDIA_CARDS = 2

/** A book's language as two letters, as Android's `twoLetter`: `en` from `en`, `eng` or `en-GB`; `es` from `spa`. */
internal fun twoLetterLanguage(language: String): String? {
    val l = language.lowercase().substringBefore('-').substringBefore('_')
    return when {
        l.isBlank() -> null
        l.length == 2 -> l
        else -> app.granger.core.text.iso639Alpha2(l)?.takeIf { it.length == 2 } ?: mapOf("eng" to "en", "spa" to "es")[l]
    }
}
