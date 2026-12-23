package app.granger.library

import app.granger.resolve
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.granger.R
import app.granger.formatBytes
import app.granger.online.Availability
import app.granger.online.Mark
import app.granger.theme.GroupLabel
import app.granger.theme.GroupedItem

/** Test tags on the online collection screen. */
internal object RemoteTags {
    const val KEEP_COLLECTION = "bk_keep_collection"
    const val FILTER = "bk_filter"
    fun row(key: String) = "bk_row_$key"
    const val MORE = "lb_big_more"
    const val BANNER = "lb_big_banner"
    const val MENU_KEEP_PACK = "lb_menu_keep_pack"
    fun section(name: String) = "lb_section_$name"
    fun keepAll(name: String) = "lb_keep_all_$name"
    fun keeping(name: String) = "lb_keeping_$name"
    const val KEPT = "lb_kept_from_pack"
    const val RETRY = "bk_retry"
}

/** A collection big enough to want a find field. */
private const val FILTER_FROM = 40

/**
 * A book pack's collection read online (Plan BK Task 4), in the Collection screen's look: the title, who made it and
 * how many are kept; "Keep the whole collection · 220 GB"; then its sections, each book a row with its mark. A tap opens
 * the book (read from the pack, saved for now); a long press offers Keep this book.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteCollectionScreen(
    viewModel: RemoteCollectionViewModel,
    onBack: () -> Unit,
    onOpenBook: (bookId: String, title: String) -> Unit,
    /** The installed pack's own collection screen, once the whole collection is on this phone. */
    onOpenInstalled: () -> Unit = {},
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var confirmPack by remember { mutableStateOf(false) }
    LaunchedEffect(viewModel) {
        viewModel.event.collect { e ->
            when (e) {
                is RemoteEvent.Open -> onOpenBook(e.bookId, e.title)
                is RemoteEvent.Say -> snackbar.showSnackbar(e.text.resolve(context))
                RemoteEvent.AskKeepPack -> confirmPack = true
                RemoteEvent.OpenInstalled -> onOpenInstalled()
            }
        }
    }
    var menu by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    // A very large pack's sections open one at a time (Plan LB call 10); a search opens them all.
    var opened by remember { mutableStateOf(emptySet<String>()) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(ui.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) }
                },
                actions = {
                    // The very large pack's … menu (G7): its own pages, Keep the whole pack with the free space, About.
                    if (ui.veryLarge) Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.testTag(RemoteTags.MORE)) {
                            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.common_more))
                        }
                        DropdownMenu(menu, { menu = false }) {
                            ui.previewUrl?.let { url ->
                                DropdownMenuItem(text = { Text(stringResource(R.string.lb_pack_pages)) }, onClick = { menu = false; openInBrowser(context, url) })
                            }
                            if (!ui.packHere && !ui.packQueued) {
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(stringResource(R.string.lb_keep_whole_pack_menu))
                                            Text(
                                                ui.freeBytes?.let { stringResource(R.string.lb_size_free, formatBytes(ui.packBytes), formatBytes(it)) } ?: formatBytes(ui.packBytes),
                                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    onClick = { menu = false; confirmPack = true },
                                    modifier = Modifier.testTag(RemoteTags.MENU_KEEP_PACK),
                                )
                            }
                            DropdownMenuItem(text = { Text(stringResource(R.string.lb_about_pack)) }, onClick = { menu = false; about = true })
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item(key = "head") { Head(ui, onOpenInstalled) { confirmPack = true } }
            ui.keeping?.let { k ->
                item(key = "keeping") {
                    Text(
                        stringResource(R.string.lb_section_progress, sectionLabel(k.name), k.done, k.total), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }
            if (ui.loading) {
                item(key = "loading") { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() } }
            }
            if (ui.noList) {
                item(key = "no-list") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.bk_no_list), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        // Plan LB3 round 3: offline, or the list didn't come; Keep the whole collection stays above.
                        TextButton(onClick = viewModel::retry, modifier = Modifier.testTag(RemoteTags.RETRY)) { Text(stringResource(R.string.common_retry)) }
                    }
                }
            }
            if (ui.total >= FILTER_FROM) {
                item(key = "filter") {
                    OutlinedTextField(
                        value = ui.filter, onValueChange = viewModel::setFilter, singleLine = true,
                        placeholder = { Text(stringResource(R.string.bk_filter)) },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(RemoteTags.FILTER),
                    )
                }
            }
            val folding = ui.veryLarge && ui.filter.isBlank() && ui.sections.count { it.name.isNotBlank() } > 1
            if (folding) item(key = "sections-head") { app.granger.explore.Eyebrow(stringResource(R.string.lb_sections), Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) }
            for (section in ui.sections) {
                val keep = ui.sectionKeeps[section.name]
                if (section.name.isNotBlank()) item(key = "label:${section.name}") {
                    if (ui.veryLarge) SectionHead(section, keep, open = !folding || section.name in opened,
                        progress = ui.keeping?.takeIf { it.name == section.name }, waiting = section.name in ui.queued,
                        onToggle = { if (folding) opened = if (section.name in opened) opened - section.name else opened + section.name },
                        onKeepAll = { viewModel.askKeepSection(section.name) })
                    else GroupLabel(sectionLabel(section.name))
                }
                if (folding && section.name.isNotBlank() && section.name !in opened) continue
                itemsIndexed(section.rows, key = { _, r -> "row:${r.key}" }) { i, row ->
                    GroupedItem(i, section.rows.size) {
                        BookLine(
                            row, enabled = ui.online || row.mark != null || row.textbook, onOpen = { viewModel.open(row) }, onKeep = { viewModel.keep(row) },
                            onOriginal = { viewModel.openOriginal(row) },
                            // Keep, two ways (Plan LB): the whole pack beside this book, with its size.
                            packBytes = ui.packBytes.takeIf { !ui.packHere && !ui.packQueued && it > 0 }, onKeepPack = { confirmPack = true },
                        )
                    }
                }
            }
            if (ui.veryLarge && ui.keptRows.isNotEmpty()) {
                item(key = "kept-head") { app.granger.explore.Eyebrow(stringResource(R.string.lb_kept_from_pack), Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).testTag(RemoteTags.KEPT)) }
                itemsIndexed(ui.keptRows, key = { _, r -> "kept:${r.key}" }) { _, row ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).combinedClickable(onClick = { viewModel.open(row) }).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(listOfNotNull(row.edition ?: row.title, formatBytes(if (row.edition != null && row.editionBytes > 0) row.editionBytes else row.bytes)).joinToString(" · "),
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(R.string.lb_kept), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            item(key = "foot") { Spacer(Modifier.height(24.dp)) }
        }
    }
    ui.opening?.let { o ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.bk_opening, o.title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (o.total > 0 && o.done > 0) LinearProgressIndicator(progress = { (o.done.toFloat() / o.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                    openingText(o)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = viewModel::cancel) { Text(stringResource(R.string.bk_cancel)) } },
        )
    }
    ui.bigAsk?.let { ask ->
        AlertDialog(
            onDismissRequest = { viewModel.answerBig(read = false, keep = false) },
            title = { Text(stringResource(R.string.bk_big_title, formatBytes(ask.bytes))) },
            text = { Text(stringResource(if (ask.overCap) R.string.bk_big_over_cap else R.string.bk_big_body)) },
            confirmButton = {
                Row {
                    TextButton(onClick = { viewModel.answerBig(read = false, keep = true) }) { Text(stringResource(R.string.bk_keep)) }
                    TextButton(onClick = { viewModel.answerBig(read = true, keep = false) }) { Text(stringResource(R.string.bk_read_now)) }
                }
            },
            dismissButton = { TextButton(onClick = { viewModel.answerBig(read = false, keep = false) }) { Text(stringResource(R.string.bk_cancel)) } },
        )
    }
    ui.sectionAsk?.let { ask ->
        AlertDialog(
            onDismissRequest = { viewModel.answerSection(false) },
            title = { Text(pluralStringResource(R.plurals.lb_section_ask_title, ask.count, ask.count, sectionLabel(ask.name))) },
            text = { Text(ask.bytes?.let { stringResource(R.string.lb_section_ask_size, formatBytes(it)) } ?: stringResource(R.string.lb_section_ask_no_size)) },
            confirmButton = { TextButton(onClick = { viewModel.answerSection(true) }) { Text(stringResource(R.string.lb_keep_all)) } },
            dismissButton = { TextButton(onClick = { viewModel.answerSection(false) }) { Text(stringResource(R.string.bk_cancel)) } },
        )
    }
    if (about) {
        AlertDialog(
            onDismissRequest = { about = false },
            title = { Text(ui.title) },
            text = { Text(listOf(ui.about, stringResource(R.string.lb_big_banner, formatBytes(ui.packBytes))).filter { it.isNotBlank() }.joinToString("\n\n")) },
            confirmButton = { TextButton(onClick = { about = false }) { Text(stringResource(R.string.common_ok)) } },
        )
    }
    if (confirmPack) {
        AlertDialog(
            onDismissRequest = { confirmPack = false },
            title = { Text(if (ui.veryLarge) stringResource(R.string.lb_big_ask_title) else stringResource(R.string.bk_keep_collection, formatBytes(ui.packBytes))) },
            // Over the very large line it says the phone's free space (call 5).
            text = {
                Text(
                    if (ui.veryLarge && ui.freeBytes != null) stringResource(R.string.lb_big_ask_body, ui.title, formatBytes(ui.packBytes), formatBytes(ui.freeBytes!!))
                    else ui.title,
                )
            },
            confirmButton = { TextButton(onClick = { confirmPack = false; viewModel.keepWholeCollection() }) { Text(stringResource(R.string.bk_keep)) } },
            dismissButton = { TextButton(onClick = { confirmPack = false }) { Text(stringResource(R.string.bk_cancel)) } },
        )
    }
}

/** How far the book being opened has got; until its first bytes come (finding a mirror, checking the file) its size alone, not "0 B of". */
@Composable
internal fun openingText(o: Opening): String? = when {
    o.done > 0 && o.total > 0 -> stringResource(R.string.bk_opening_progress, formatBytes(o.done), formatBytes(o.total))
    o.done > 0 -> formatBytes(o.done)
    o.total > 0 -> formatBytes(o.total)
    else -> null
}

@Composable
private fun Head(ui: RemoteCollectionUi, onOpenInstalled: () -> Unit, onKeepPack: () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val meta = listOfNotNull(
            ui.provider.takeIf { it.isNotBlank() }?.let { stringResource(R.string.library_from_kiwix_by, it) } ?: stringResource(R.string.library_from_kiwix),
            if (ui.total > 0) pluralStringResource(R.plurals.bk_books_kept, ui.kept, ui.kept, java.text.NumberFormat.getIntegerInstance().format(ui.total)) else null,
        ).joinToString(" · ")
        Text(meta, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!ui.online) Text(stringResource(R.string.bk_needs_internet), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (ui.veryLarge && !ui.packHere) {
            Text(
                stringResource(R.string.lb_big_banner, formatBytes(ui.packBytes)), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.tertiaryContainer).padding(12.dp).testTag(RemoteTags.BANNER),
            )
        }
        if (ui.packHere) {
            Text(stringResource(R.string.mark_on_phone), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = onOpenInstalled) { Text(stringResource(R.string.bk_open_collection)) }
        } else if (ui.packQueued) {
            Text(stringResource(R.string.bk_keep_collection_queued), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        } else if (ui.packBytes > 0 && (!ui.veryLarge || ui.noList)) {
            // Plan LB3 round 3: with no list there's nothing else to do here, so even a very large pack offers it (asking first).
            Button(onClick = onKeepPack, modifier = Modifier.testTag(RemoteTags.KEEP_COLLECTION)) {
                Text(stringResource(R.string.bk_keep_collection, formatBytes(ui.packBytes)))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookLine(
    row: RemoteBookRow, enabled: Boolean, onOpen: () -> Unit, onKeep: () -> Unit, onOriginal: () -> Unit,
    packBytes: Long? = null, onKeepPack: () -> Unit = {},
) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .combinedClickable(enabled = enabled && (row.readable || row.mark != null || row.editionId != null || row.textbook), onClick = onOpen, onLongClick = { menu = true })
                .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
                .testTag(RemoteTags.row(row.key)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(row.edition ?: row.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                // A reading edition says so, with its own size; the scan's maker and size are the original's.
                val meta = if (row.textbook) {
                    // Plan LB3 round 3: a textbook reads from the kept pack; before that, a tap offers to keep it.
                    listOfNotNull(
                        row.author.takeIf { it.isNotBlank() }, pluralStringResource(R.plurals.lb3_pages, row.pages, row.pages),
                        if (row.mark == null) stringResource(R.string.lb3_keep_to_read) else null,
                    ).joinToString(" · ")
                } else if (row.edition != null) {
                    listOfNotNull(stringResource(R.string.bk_reading_edition), row.editionBytes.takeIf { it > 0 }?.let(::formatBytes)).joinToString(" · ")
                } else {
                    listOfNotNull(row.author.takeIf { it.isNotBlank() }, formatBytes(row.bytes)).joinToString(" · ")
                }
                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Mark(row.mark)
        }
        DropdownMenu(menu, { menu = false }) {
            if (row.editionId != null) {
                DropdownMenuItem(text = { Text(stringResource(R.string.bk_original_scan)) }, onClick = { menu = false; onOriginal() }, enabled = enabled && row.readable)
            }
            if (row.mark is Availability.OnPhone) {
                DropdownMenuItem(text = { Text(stringResource(R.string.bk_kept)) }, onClick = { menu = false }, enabled = false)
            } else {
                DropdownMenuItem(text = { Text(stringResource(R.string.bk_keep_book)) }, onClick = { menu = false; onKeep() }, enabled = enabled)
            }
            packBytes?.let { bytes ->
                DropdownMenuItem(text = { Text(stringResource(R.string.lb_keep_whole_pack_size, formatBytes(bytes))) }, onClick = { menu = false; onKeepPack() })
            }
        }
    }
}

/**
 * A very large pack's section (Plan LB call 10): its name and "41 books · 1.2 GB" (the count alone when the pack lists
 * no sizes), Keep all, and, while sections fold, a tap opens or closes it.
 */
@Composable
private fun SectionHead(
    section: RemoteSection, keep: app.granger.library.SectionKeep?, open: Boolean, progress: app.granger.library.SectionProgress?, waiting: Boolean,
    onToggle: () -> Unit, onKeepAll: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).combinedClickable(onClick = onToggle).padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
            .testTag(RemoteTags.section(section.name)),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(sectionLabel(section.name), style = MaterialTheme.typography.bodyLarge)
            val n = section.rows.size
            val bytes = section.rows.map { if (it.edition != null && it.editionBytes > 0) it.editionBytes else it.bytes }
            Text(
                if (bytes.any { it <= 0 }) pluralStringResource(R.plurals.shelf_books, n, n)
                else pluralStringResource(R.plurals.lb_section_line, n, n, formatBytes(bytes.sum())),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Tester feedback 2026-12-14: the section being kept shows its own progress where Keep all was; one waiting says
        // so; the rest keep their Keep all, which queues behind it.
        when {
            progress != null -> Row(
                Modifier.testTag(RemoteTags.keeping(section.name)).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(
                    progress = { if (progress.total > 0) progress.done.toFloat() / progress.total else 0f },
                    modifier = Modifier.size(18.dp), strokeWidth = 2.dp,
                )
                Text(stringResource(R.string.lb_section_done_of, progress.done, progress.total), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            waiting -> Text(stringResource(R.string.lb_section_waiting), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(RemoteTags.keeping(section.name)))
            keep != null && keep.count > 0 -> androidx.compose.material3.OutlinedButton(onClick = onKeepAll, modifier = Modifier.testTag(RemoteTags.keepAll(section.name))) {
                Text(stringResource(R.string.lb_keep_all))
            }
            keep != null && section.rows.isNotEmpty() -> Text(stringResource(R.string.lb_kept), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Icon(
            if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = stringResource(if (open) R.string.library_collapse else R.string.library_expand),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
