package app.granger.library

import app.granger.invoke
import app.granger.resolve
import app.granger.theme.CountedIconButton
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.granger.Features
import app.granger.R
import app.granger.UiText
import app.granger.audiobooks.AUDIOBOOKS_TYPE_ID
import app.granger.core.library.CollectionRow
import app.granger.core.library.Filing
import app.granger.core.library.GutenbergNames
import app.granger.core.library.ManifestCollection
import app.granger.music.MUSIC_TYPE_ID
import app.granger.sources.GetMoreLink
import app.granger.explore.Eyebrow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics

/**
 * The books the phone holds, by kind (Plan U3b Decision 4; music and audiobooks are Listen's, U2; packs and maps are
 * Browse's, U3c); getting more is in Get more, what's coming in Downloads.
 */
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    /** Shown once as a snackbar, e.g. why the app didn't resume reading. */
    notice: UiText?,
    onOpenCollection: (collectionId: String) -> Unit,
    onSearch: () -> Unit,
    onReadiness: () -> Unit,
    /** What's coming or stopped in Downloads; the icon shows a badge while it isn't 0. */
    downloadsBadge: Int = 0,
    onDownloads: () -> Unit = {},
    /** Where sources live (Plan U3b Decision 2). */
    onGetMore: () -> Unit = {},
    /** A book source the empty Library links to. */
    onOpenSource: (GetMoreLink) -> Unit = {},
    /** Get books' Import your own asked for the file picker; [onImportAsked] says it has opened. */
    importAsked: Boolean = false,
    onImportAsked: () -> Unit = {},
    onOpenBook: (app.granger.core.library.Book) -> Unit = NO_BOOK,
    /** Plan LB: a shelf's Get more screen. */
    onOpenShelf: (shelfId: String) -> Unit = {},
    /** Plan LB2: a shelf on this phone. */
    onOpenPhoneShelf: (shelfId: String) -> Unit = {},
    /** Plan LB2: Continue's pack page, reopened where it was left. */
    onOpenPage: (ContinueItem.Page) -> Unit = {},
    /** Plan LB2: a pack in Your files. */
    onOpenPack: (packId: String) -> Unit = {},
    /** Search by meaning being prepared for an added book: said at the top of what's on the phone, as it can slow the app. */
    preparingMeaning: kotlinx.coroutines.flow.StateFlow<app.granger.core.library.BookVectorsProgress>? = null,
) {
    val preparing = preparingMeaning?.collectAsStateWithLifecycle()?.value ?: app.granger.core.library.BookVectorsProgress()
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = androidx.compose.ui.platform.LocalContext.current
    var noticeShown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(notice) {
        if (notice != null && !noticeShown) {
            noticeShown = true
            snackbar.showSnackbar(notice.resolve(context))
        }
    }
    val importNotice by viewModel.notice.collectAsStateWithLifecycle()
    LaunchedEffect(importNotice) {
        val text = importNotice ?: return@LaunchedEffect
        snackbar.showSnackbar(text.resolve(context))
        viewModel.dismissNotice()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.import(uris)
    }
    LaunchedEffect(importAsked) {
        if (!importAsked) return@LaunchedEffect
        onImportAsked()
        picker.launch(IMPORT_TYPES)
    }
    LibraryContent(
        ui, snackbar, onOpenCollection, onSearch, onReadiness,
        downloadsBadge, onDownloads, onGetMore, onImport = { picker.launch(IMPORT_TYPES) }, onOpenSource = onOpenSource,
        onOpenBook = onOpenBook, onOpenShelf = onOpenShelf, onSide = viewModel::setSide,
        onOpenPhoneShelf = onOpenPhoneShelf, onOpenPage = onOpenPage, onOpenPack = onOpenPack, preparing = preparing,
        onDeleteCollection = viewModel::deleteCollection,
    )
}

/**
 * The header (Search, Downloads with its badge, and Outfitting and Import books… in the overflow), then Library's two
 * sides (Plan LB2): On this phone (Continue, By shelf, Your files, Finished, other kinds, Outfitting's line) and Get more
 * (the shelves with what's here, and Everything by kind: [onGetMore]). Null [ui] is still loading.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryContent(
    ui: LibraryUi?,
    snackbar: SnackbarHostState,
    onOpenCollection: (collectionId: String) -> Unit,
    onSearch: () -> Unit,
    onReadiness: () -> Unit,
    downloadsBadge: Int,
    onDownloads: () -> Unit,
    onGetMore: () -> Unit,
    onImport: () -> Unit,
    onOpenSource: (GetMoreLink) -> Unit = {},
    /** Opens a book from the shelf (Plan O4); [NO_BOOK] keeps the old rows (tests, callers without a reader). */
    onOpenBook: (app.granger.core.library.Book) -> Unit = NO_BOOK,
    onOpenShelf: (shelfId: String) -> Unit = {},
    onSide: (LibrarySide) -> Unit = {},
    onOpenPhoneShelf: (shelfId: String) -> Unit = {},
    onOpenPage: (ContinueItem.Page) -> Unit = {},
    onOpenPack: (packId: String) -> Unit = {},
    preparing: app.granger.core.library.BookVectorsProgress = app.granger.core.library.BookVectorsProgress(),
    onDeleteCollection: (collectionId: String) -> Unit = {},
) {
    var menuOpen by remember { mutableStateOf(false) }
    // Kind row ids the user has collapsed; all start expanded.
    var collapsed by rememberSaveable { mutableStateOf(emptyList<String>()) }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                // One line: on a narrow phone the actions leave it short, and a word broken in two reads worse. It
                // shrinks a little rather than cut "Biblioteca" (Plan L2 Task 4).
                title = { app.granger.theme.FitText(stringResource(R.string.library_title), minSize = 16.sp) },
                actions = {
                    IconButton(onClick = onSearch) { Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.common_search)) }
                    CountedIconButton(downloadsBadge, onClick = onDownloads) {
                        Icon(painterResource(R.drawable.ic_download), contentDescription = stringResource(R.string.library_downloads))
                    }
                    // Readiness is in the overflow so the title fits at 360 dp (Plan U3b Decision 4).
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.common_more)) }
                        DropdownMenu(menuOpen, { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.library_readiness)) },
                                onClick = { menuOpen = false; onReadiness() },
                            )
                            if (Features.IMPORT) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.library_import_books)) },
                                    onClick = { menuOpen = false; onImport() },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        val loaded = ui ?: return@Scaffold
        LazyColumn(Modifier.padding(padding).fillMaxSize().testTag(OtpTags.LIST)) {
            item(key = "sides") { SideSwitch(loaded.side, onSide) }
            if (loaded.side == LibrarySide.GET_MORE) {
                // Plan LB2: the shelves to get more from, each saying what's here, then everything else by kind.
                if (loaded.shelves.isNotEmpty()) item(key = "shelves") { ShelfTiles(loaded.shelves, onOpenShelf, Modifier.padding(top = 12.dp)) }
                item(key = "everything") { EverythingByKind(onGetMore) }
                return@LazyColumn
            }
            val phone = loaded.onPhone
            if (preparing.title != null) item(key = "preparing-meaning") { PreparingMeaningLibraryRow(preparing) }
            if (phone.isEmpty && loaded.continuing.isEmpty() && loaded.kinds.none { it.id != BOOKS_KIND }) {
                item(key = "empty") { NothingHere(onGetMore = { onSide(LibrarySide.GET_MORE) }, onImport = onImport.takeIf { Features.IMPORT }) }
            }
            // On this phone (Plan LB2): Continue, the shelves where something's kept, Your files, Finished, other kinds.
            item(key = "continue") { ContinueRow(loaded.continuing, onOpenBook = { onOpenBook(it) }, onOpenPage = onOpenPage) }
            if (phone.shelves.isNotEmpty()) item(key = "by-shelf") { PhoneShelfTiles(phone, onOpenPhoneShelf, Modifier.padding(top = 18.dp)) }
            if (!phone.yourFiles.isEmpty) {
                item(key = "files-head") {
                    Eyebrow(stringResource(R.string.lb2_your_files), Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp).semantics { heading() })
                }
                items(phone.yourFiles.collections, key = { "files:${it.id}" }) { c ->
                    val name = loaded.nameOf(c.row, c.row.collection.shownName().resolve())
                    val line = if (c.books == 0 && c.row.packs.isNotEmpty()) rowCountText(c.row).resolve() else phoneCountText(c)
                    PhoneLine(
                        name, line, tag = OtpTags.files(c.id),
                        trailing = if (c.row.collection.userCreated) ({ CollectionRowMenu(c.id, name) { onDeleteCollection(c.id) } }) else null,
                    ) { onOpenCollection(c.id) }
                }
                items(phone.yourFiles.packs, key = { "files-pack:${it.pack.id}" }) { p ->
                    PhoneLine(p.pack.title, packLine(p), tag = OtpTags.files(p.pack.id)) { onOpenPack(p.pack.id) }
                }
            }
            item(key = "finished") { Finished(loaded.shelf.finished) { onOpenBook(it) } }
            // Collections that aren't books (Video, a kind the user made) stay as rows.
            for (kind in loaded.kinds) {
                if (kind.id == BOOKS_KIND) continue
                kindRows(kind, open = kind.id !in collapsed, onToggle = { open ->
                    collapsed = if (open) collapsed + kind.id else collapsed - kind.id
                }, onOpenCollection = onOpenCollection, manifests = loaded.manifests, providers = loaded.providers,
                    onDeleteCollection = onDeleteCollection)
            }
            if (!phone.isEmpty || loaded.kinds.isNotEmpty()) item(key = "footer") { ShelfFooter(onReadiness) }
        }
    }
}

/**
 * One kind's row (a tap collapses or expands it; [open] is whether it's expanded), then, while open, its collections
 * and a divider. Music opens its own tabs: "All music" first, then each collection scoped to its albums. Audiobooks
 * does the same with its shelf: "All audiobooks", then each collection scoped to its audiobooks. The Library and
 * Listen share it (Plan U2 Decision 4).
 */
internal fun LazyListScope.kindRows(
    kind: KindRow,
    open: Boolean,
    onToggle: (open: Boolean) -> Unit,
    onOpenCollection: (collectionId: String) -> Unit,
    /** A Music collection, or "All music" (null). */
    onOpenMusic: (collectionId: String?) -> Unit = {},
    /** An Audiobooks collection's shelf, or "All audiobooks" (null). */
    onOpenAudiobooks: (collectionId: String?) -> Unit = {},
    /** The Kiwix book packs' manifests by collection default key, for their rows' noun and provider (Plan KB2). */
    manifests: Map<String, ManifestCollection> = emptyMap(),
    /** The catalog's provider of each Kiwix book pack collection, by default key, when its manifest names none (Plan KB2). */
    providers: Map<String, String> = emptyMap(),
    /** Deletes a collection the user made, from its row's menu (GRA-242). */
    onDeleteCollection: (collectionId: String) -> Unit = {},
) {
    val id = kind.id
    item(key = "kind:$id") {
        ListItem(
            modifier = Modifier.clickable { onToggle(open) },
            headlineContent = { Text(kind.title.resolve(), style = MaterialTheme.typography.titleMedium) },
            trailingContent = {
                Icon(
                    if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = stringResource(if (open) R.string.library_collapse else R.string.library_expand),
                )
            },
        )
    }
    val music = kind.mediaTypeId == MUSIC_TYPE_ID
    val audiobooks = kind.mediaTypeId == AUDIOBOOKS_TYPE_ID
    if (open && (music || audiobooks)) {
        item(key = if (music) "all-music" else "all-audiobooks") {
            ListItem(
                modifier = Modifier.clickable { if (music) onOpenMusic(null) else onOpenAudiobooks(null) }.padding(start = 16.dp),
                headlineContent = { Text(stringResource(if (music) R.string.music_all else R.string.audiobooks_all)) },
                supportingContent = {
                    Text(countText(0, 0, kind.allCollections.sumOf { it.albums.size }, kind.allCollections.sumOf { it.audiobooks.size }).resolve())
                },
            )
        }
    }
    // A folder (Kiwix) is one row; it opens the folder screen, which lists its children.
    if (open) for (row in kind.collections) {
        item(key = "collection:${row.collection.id}") {
            ListItem(
                modifier = Modifier
                    .clickable {
                        when {
                            row.isFolder -> onOpenCollection(row.collection.id)
                            music -> onOpenMusic(row.collection.id)
                            audiobooks -> onOpenAudiobooks(row.collection.id)
                            else -> onOpenCollection(row.collection.id)
                        }
                    }
                    .padding(start = 16.dp),
                headlineContent = { Text(row.collection.shownName().resolve()) },
                trailingContent = if (row.collection.userCreated) {
                    {
                        val name = row.collection.shownName().resolve()
                        CollectionRowMenu(row.collection.id, name) { onDeleteCollection(row.collection.id) }
                    }
                } else {
                    null
                },
                supportingContent = {
                    Text(rowCountText(row, row.collection.defaultKey?.let(manifests::get), row.collection.defaultKey?.let(providers::get)).resolve())
                },
            )
        }
    }
    item(key = "divider:$id") { HorizontalDivider() }
}


/** The book sources an empty Library links to: Get more's own rows (Plan U3c Decision 2), Books by kind first (Plan KB2 Task 4.1). */
internal val BOOK_SOURCES = listOf(GetMoreLink.BOOKS, GetMoreLink.ARCHIVE_ORG_BOOKS)

private val IMPORT_TYPES = arrayOf(
    "application/epub+zip", "application/pdf", "text/plain", "text/markdown", "text/x-markdown", "application/octet-stream",
)

/**
 * What a collection row says it holds ("3 packs · 1 book"); a folder's is the total of its children. A Kiwix book
 * pack's collection takes its noun and provider from [manifest], its pack's manifest (Plan KB2 Task 4.2); null for any
 * other collection, or one whose manifest isn't read yet.
 */
internal fun rowCountText(row: CollectionRow, manifest: ManifestCollection? = null, catalogProvider: String? = null): UiText {
    val rows = row.withChildren
    val counts = countText(rows.sumOf { it.packs.size }, rows.sumOf { it.books.size }, rows.sumOf { it.albums.size }, rows.sumOf { it.audiobooks.size })
    // A book pack's collection is called by its subject or pack; the line under it says how many it holds and where they
    // come from (Plan GB Decision 2, Plan KB Decision 7, Plan KB2 Task 4.2). Whether they're searchable in full is the
    // collection header's to say, and only where they aren't (Task 4.5).
    val key = row.collection.defaultKey
    // A catalog book set's collection (Plan KB2 Task 3.2): "693 books · African Storybook Initiative".
    if (Filing.isBookSetCollection(key)) {
        val books = rows.sumOf { it.books.size }
        if (books == 0) return counts
        return GutenbergHeader(pack = null, books = books, searchable = 0, kind = HeaderKind.BOOK_SET,
            providerName = Filing.bookSetProvider(key), documents = false).provenance
    }
    if (!Filing.isBookPackCollection(key)) return counts
    // A work in parts counts once, as the header counts it.
    val books = rows.sumOf { r -> if (manifest != null) r.books.distinctBy { it.workKey ?: it.id }.size else r.books.size }
    val header = GutenbergHeader(pack = null, books = books, searchable = 0).let {
        // "17 documents · From Kiwix", "24 books · From Kiwix · Federation of American Scientists".
        if (Filing.isKiwixBooksCollection(key)) {
            it.copy(
                kind = HeaderKind.KIWIX_LIBRARY, documents = manifest?.documents ?: true,
                providerName = manifest?.provider?.takeIf(String::isNotBlank) ?: catalogProvider?.takeIf(String::isNotBlank),
            )
        } else {
            it
        }
    }
    return if (books > 0) header.provenance else header.provider
}

private val EMPTY = UiText.Raw("")

/** [parts] in a line, a dot between each. */
private fun dotted(parts: List<UiText>): UiText =
    parts.drop(1).fold(parts.firstOrNull() ?: EMPTY) { line, part -> UiText.Res(R.string.library_dotted, line, part) }

private fun countText(packs: Int, books: Int, albums: Int = 0, audiobooks: Int = 0): UiText = dotted(
    listOfNotNull(
        if (packs > 0) UiText.Plural(R.plurals.sources_packs, packs, packs) else null,
        if (books > 0) UiText.Plural(R.plurals.common_books, books, books) else null,
        if (albums > 0) UiText.Plural(R.plurals.common_albums, albums, albums) else null,
        if (audiobooks > 0) UiText.Plural(R.plurals.library_audiobooks, audiobooks, audiobooks) else null,
    ),
)

/** The file's display name from the document provider, falling back to the last part of its URI. */
fun displayNameOf(context: Context, uri: Uri): String {
    val queried = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }
    return queried?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty()
}

/** No reader to open a book in: the Library keeps its old rows (Plan O4). */
val NO_BOOK: (app.granger.core.library.Book) -> Unit = {}
