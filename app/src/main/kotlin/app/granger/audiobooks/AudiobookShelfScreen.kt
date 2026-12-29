package app.granger.audiobooks

import app.granger.resolve
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.granger.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import app.granger.core.library.Audiobook
import app.granger.core.library.isChosenCover
import app.granger.library.ConfirmDialog
import app.granger.library.MovePackDialog
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.filled.Check
import app.granger.library.shelf.ShelfCoverSize
import app.granger.library.shelf.ShelfGrid
import app.granger.library.shelf.ShelfHeader
import app.granger.library.shelf.ShelfList
import app.granger.library.shelf.ShelfRow
import app.granger.library.shelf.ShelfView
import app.granger.theme.readout
import kotlin.math.roundToInt
import app.granger.library.SourceLink
import app.granger.music.EmptyMedia
import app.granger.shell.rememberRailCover
import app.granger.theme.MediaKind
import app.granger.theme.MediaTile


/** A book's author as shown: "Unknown author" when it has none. */
@Composable
internal fun authorOf(author: String): String = author.ifBlank { stringResource(R.string.audiobooks_unknown_author) }

/** A square cover, or the themed tile with [title] and headphones when there's none (Plan U3c Decision 6). */
@Composable
fun AudiobookCover(path: String?, title: String, modifier: Modifier = Modifier) {
    val cover = rememberRailCover(path, 180.dp)
    Box(modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        if (cover != null) {
            Image(cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            MediaTile(title, MediaKind.AUDIOBOOK)
        }
    }
}

/**
 * The audiobook shelf (Plan LV): a Continue row of the books part-way through, then every book as an A–Z list (or the
 * cover grid) by Title, Author or Recent. A missing book is dimmed in both views; a finished one is ticked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudiobookShelfScreen(
    vm: AudiobooksViewModel,
    onBook: (audiobookId: String) -> Unit,
    onBack: () -> Unit,
    /** An empty shelf's links: LibriVox and archive.org, and Settings → Music & audiobooks. Null: not offered. */
    onOpenSource: ((SourceLink) -> Unit)? = null,
    onMediaSettings: (() -> Unit)? = null,
) {
    val loaded by vm.shelf.collectAsStateWithLifecycle()
    val view by vm.view.collectAsStateWithLifecycle()
    // Collected up front so the move dialog knows the book's current collection when it opens.
    val targets by vm.moveTargets.collectAsStateWithLifecycle()
    var moving by remember { mutableStateOf<Audiobook?>(null) }
    // Saved: the app can be stopped while the photo picker is in front.
    var coverFor by rememberSaveable { mutableStateOf<String?>(null) }
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val id = coverFor
        coverFor = null
        if (uri != null && id != null) vm.replaceCover(id, uri.toString())
    }
    val menu = BookMenu(
        onMove = { moving = it },
        inOwnCollection = vm::inOwnCollection,
        onRemove = vm::removeFromCollection,
        onReplaceCover = {
            coverFor = it.id
            coverPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onOriginalCover = { vm.useOriginalCover(it.id) },
    )
    val snackbar = remember { SnackbarHostState() }
    val coverFailed by vm.coverFailed.collectAsStateWithLifecycle()
    val coverFailedText = stringResource(R.string.audiobooks_cover_failed)
    LaunchedEffect(coverFailed) {
        if (coverFailed) {
            snackbar.showSnackbar(coverFailedText)
            vm.coverFailureShown()
        }
    }
    val canDelete by vm.canDeleteCollection.collectAsStateWithLifecycle()
    var collectionMenu by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    if (deleting) {
        ConfirmDialog(
            title = stringResource(R.string.library_delete_collection_title),
            message = stringResource(R.string.audiobooks_delete_collection_body),
            confirm = stringResource(R.string.common_delete),
            onConfirm = { vm.deleteCollection(onBack) },
            onDismiss = { deleting = false },
        )
    }
    moving?.let { book ->
        MovePackDialog(
            shelves = targets,
            currentCollectionId = vm.collectionOf(book),
            onMove = { vm.moveAudiobook(book, it) },
            onMoveToNewCollection = { _, name -> vm.moveAudiobookToNewCollection(book, name) },
            onMoveToNewMediaType = { _, _ -> },
            onDismiss = { moving = null },
            allowNewMediaType = false,
        )
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(loaded?.title?.resolve().orEmpty()) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) } },
                actions = {
                    if (canDelete) Box {
                        IconButton(onClick = { collectionMenu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.common_more)) }
                        DropdownMenu(collectionMenu, { collectionMenu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.common_delete)) }, onClick = { collectionMenu = false; deleting = true })
                        }
                    }
                },
            )
        },
    ) { padding ->
        val ui = loaded ?: return@Scaffold
        if (ui.sections.isEmpty) {
            Box(Modifier.padding(padding)) {
                EmptyMedia(
                    stringResource(R.string.audiobooks_none_yet),
                    links = listOf(SourceLink.LIBRIVOX, SourceLink.ARCHIVE_ORG_SPOKEN),
                    onOpenSource = onOpenSource,
                    onMediaSettings = onMediaSettings,
                )
            }
            return@Scaffold
        }
        // The grid already pads its edges by 12 dp; the row lines up with the list's 16 either way.
        val continueRow: @Composable (inset: Dp) -> Unit = { inset -> ContinueRow(ui.continueRow, inset, menu, onBook) }
        val header: @Composable () -> Unit = {
            val sorts = AudiobookSort.entries.associateWith { it.label.resolve() }
            ShelfHeader(ui.sort, AudiobookSort.entries, { sorts.getValue(it) }, vm::setSort, view = view, onToggleView = vm::toggleView)
        }
        if (view == ShelfView.LIST) {
            ShelfList(
                ui.sections,
                Modifier.padding(padding).fillMaxSize(),
                contentType = "audiobook",
                header = {
                    if (ui.continueRow.isNotEmpty()) item(key = "continue", contentType = "continue") { continueRow(16.dp) }
                    item(key = "header", contentType = "header") { header() }
                },
            ) { item -> AudiobookRow(item, menu) { onBook(item.book.id) } }
        } else {
            ShelfGrid(
                ui.sections,
                cellMin = 150.dp,
                modifier = Modifier.padding(padding).fillMaxSize(),
                // 12 dp edges and gaps, so two 150 dp columns still fit beside the rail and the letter strip on a 411 dp phone.
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
                verticalSpacing = 20.dp,
                headerIndent = 4.dp,
                contentType = "audiobook",
                header = {
                    if (ui.continueRow.isNotEmpty()) item(key = "continue", span = { GridItemSpan(maxLineSpan) }, contentType = "continue") { continueRow(4.dp) }
                    item(key = "header", span = { GridItemSpan(maxLineSpan) }, contentType = "header") { header() }
                },
            ) { item -> ShelfCell(item, menu) { onBook(item.book.id) } }
        }
    }
}

/** What a book's long-press menu does, wherever the shelf shows the book. */
private class BookMenu(
    val onMove: (Audiobook) -> Unit,
    val inOwnCollection: (Audiobook) -> Boolean,
    val onRemove: (Audiobook) -> Unit,
    val onReplaceCover: (Audiobook) -> Unit,
    val onOriginalCover: (Audiobook) -> Unit,
)

/** A book's long-press menu. The way back to the original cover shows only once another was chosen. */
@Composable
private fun BookDropdown(book: Audiobook, menu: BookMenu, open: Boolean, onClose: () -> Unit) {
    DropdownMenu(open, onClose) {
        DropdownMenuItem(text = { Text(stringResource(R.string.library_move_to_collection)) }, onClick = { onClose(); menu.onMove(book) })
        if (menu.inOwnCollection(book)) {
            DropdownMenuItem(text = { Text(stringResource(R.string.audiobooks_remove_from_collection)) }, onClick = { onClose(); menu.onRemove(book) })
        }
        DropdownMenuItem(text = { Text(stringResource(R.string.audiobooks_replace_cover)) }, onClick = { onClose(); menu.onReplaceCover(book) })
        if (isChosenCover(book.coverPath)) {
            DropdownMenuItem(text = { Text(stringResource(R.string.audiobooks_original_cover)) }, onClick = { onClose(); menu.onOriginalCover(book) })
        }
    }
}

/** "Continue": the books part-way through, last played first (Plan LV Decision 7). */
@Composable
private fun ContinueRow(books: List<ShelfBook>, inset: Dp, menu: BookMenu, onBook: (String) -> Unit) {
    Column(Modifier.padding(top = 8.dp, bottom = 8.dp)) {
        Text(
            stringResource(R.string.audiobooks_continue),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = inset, bottom = 8.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(books, key = { it.book.id }) { item -> ShelfCell(item, menu, Modifier.width(120.dp)) { onBook(item.book.id) } }
        }
    }
}

/** A book in the list: its cover, title, author; how far through once started, a tick once finished. */
@Composable
private fun AudiobookRow(item: ShelfBook, menu: BookMenu, onClick: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ShelfRow(
            title = item.book.title,
            subtitle = authorOf(item.book.author),
            cover = { AudiobookCover(item.book.coverPath, item.book.title, Modifier.size(ShelfCoverSize)) },
            onClick = onClick,
            onLongClick = { open = true },
            dimmed = item.missing,
            detail = if (item.missing) {
                { Text(stringResource(R.string.audiobooks_missing), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
            } else {
                null
            },
            trailing = when {
                item.missing -> null
                item.listening == Listening.FINISHED -> {
                    {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.audiobooks_finished), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                item.listening == Listening.IN_PROGRESS -> {
                    {
                        Text(
                            stringResource(R.string.audiobooks_percent, (item.fraction * 100).roundToInt().coerceIn(1, 99)),
                            style = MaterialTheme.typography.labelMedium.readout, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> null
            },
        )
        BookDropdown(item.book, menu, open) { open = false }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfCell(item: ShelfBook, menu: BookMenu, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Column(Modifier.combinedClickable(onClick = onClick, onLongClick = { open = true }), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AudiobookCover(item.book.coverPath, item.book.title, Modifier.fillMaxWidth().alpha(if (item.missing) 0.4f else 1f))
            LinearProgressIndicator(progress = { item.fraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp))
            Text(item.book.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                authorOf(item.book.author), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val status = when {
                item.missing -> stringResource(R.string.audiobooks_missing)
                item.listening == Listening.FINISHED -> stringResource(R.string.audiobooks_finished)
                else -> null
            }
            if (status != null) {
                Text(
                    status, style = MaterialTheme.typography.labelSmall,
                    color = if (item.missing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
        }
        BookDropdown(item.book, menu, open) { open = false }
    }
}
