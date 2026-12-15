package app.granger.library

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.granger.R
import app.granger.explore.Eyebrow
import app.granger.explore.SpreadType
import app.granger.formatBytes
import app.granger.resolve
import app.granger.sources.CatalogScope
import app.granger.sources.ItemRow
import app.granger.sources.ItemStatus
import app.granger.sources.SizeCheckDialog
import app.granger.sources.SourceViewModel
import app.granger.theme.FieldKit
import app.granger.theme.MediaTile

/** Test tags on Library's shelves (Plan LB). */
object LbTags {
    const val TILES = "lb_tiles"
    fun tile(id: String) = "lb_tile_$id"
    fun pack(id: String) = "lb_pack_$id"
    fun edition(id: String) = "lb_edition_$id"
    const val SHOW_ALL = "lb_show_all"
    const val SHEET_KEEP = "lb_sheet_keep"
    const val SHEET_LOOK = "lb_sheet_look"
    const val SHEET_OPEN = "lb_sheet_open"
}

/** A shelf tint as the Field kit's colour (the same in Field and Night: a shelf's ink is an object, like a cover). */
val ShelfTint.color: Color
    get() = when (this) {
        ShelfTint.RUST -> Color(0xFF962E19)
        ShelfTint.BRASS -> FieldKit.Brass
        ShelfTint.LEATHER -> FieldKit.Leather
        ShelfTint.DUSK -> FieldKit.Dusk
        ShelfTint.GUNMETAL -> FieldKit.Gunmetal
        ShelfTint.ENAMEL -> FieldKit.Enamel
        ShelfTint.STONE -> Color(0xFF77706A)
        ShelfTint.UMBER -> Color(0xFF8A4F1C)
        ShelfTint.BARK -> Color(0xFF5A3A1C)
        ShelfTint.PHOSPHOR -> FieldKit.Phosphor
    }

/**
 * Library's shelves (Plan LB, the design round's Library's top): "Shelves" with how many packs they hold, then a tile
 * per shelf, two across, in the website's order: its name, its card line and its count, its ink along the top.
 */
@Composable
fun ShelfTiles(cards: List<ShelfCard>, onOpen: (shelfId: String) -> Unit, modifier: Modifier = Modifier) {
    if (cards.isEmpty()) return
    Column(modifier.padding(horizontal = 16.dp).testTag(LbTags.TILES), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Eyebrow(stringResource(R.string.lb_shelves), Modifier.weight(1f).semantics { heading() })
            val total = cards.sumOf { it.packs }
            Text(
                pluralStringResource(R.plurals.lb_shelves_total, total, java.text.NumberFormat.getIntegerInstance().format(total)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Walkthrough 1: every tile the height of the tallest, so a two-line name doesn't make one row taller than another.
        EqualTiles(columns = 2, spacing = 8.dp) {
            for (card in cards) ShelfTile(card, Modifier) { onOpen(card.shelf.id) }
        }
    }
}

/**
 * A grid of [columns] across whose cells all take the tallest cell's height (asked of each at its width), so tiles
 * stay one size whatever their words wrap to; a larger font grows them all together.
 */
@Composable
internal fun EqualTiles(columns: Int, spacing: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val width = constraints.maxWidth
        val cell = ((width - gap * (columns - 1)) / columns).coerceAtLeast(0)
        val height = measurables.maxOfOrNull { it.maxIntrinsicHeight(cell) } ?: 0
        val placeables = measurables.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(cell, height)) }
        val rows = (placeables.size + columns - 1) / columns
        val total = (rows * height + (rows - 1).coerceAtLeast(0) * gap)
        layout(width, total) {
            placeables.forEachIndexed { i, p -> p.placeRelative((i % columns) * (cell + gap), (i / columns) * (height + gap)) }
        }
    }
}

@Composable
private fun ShelfTile(card: ShelfCard, modifier: Modifier, onClick: () -> Unit) {
    val tint = card.shelf.tint.color
    Column(
        modifier.heightIn(min = 76.dp).clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .drawBehind { drawRect(tint, size = size.copy(height = 3.dp.toPx())) }
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 10.dp, top = 13.dp, bottom = 9.dp)
            .testTag(LbTags.tile(card.shelf.id)),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(card.shelf.title.resolve(), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, lineHeight = 16.sp))
        Text(card.shelf.card.resolve(), style = SpreadType.italic.copy(fontSize = 12.5.sp, lineHeight = 15.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f, fill = false))
        Text(card.line.resolve(), style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        // Plan LB2: what's kept here from this shelf.
        hereText(card)?.let { Text(it, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary) }
    }
}

/** What a shelf's screen can do beyond its own list (Plan LB). */
class ShelfActions(
    val onBack: () -> Unit,
    /** An installed pack, in its own screen. */
    val onOpenPack: (packId: String) -> Unit,
    /** A book pack's collection read online (Plan BK). */
    val onBrowse: (entryId: String) -> Unit,
    /** Whether [onBrowse] can open this pack (it has a book list online). */
    val canBrowse: (entryId: String) -> Boolean,
    val onOpenFamily: (family: String) -> Unit,
    val onOpenScope: (CatalogScope) -> Unit,
    /** A reading edition, read without keeping it; or, kept, opened. */
    val onReadEdition: (id: String, title: String) -> Unit,
    val onOpenBook: (bookId: String, title: String) -> Unit,
    /** A book set's screen (Plan LB2: sets on their subject's shelf). */
    val onOpenSet: (setId: String) -> Unit = {},
)

/**
 * A shelf (Plan LB, the design round's shelf): its name, card line and lead; Granger's own first (its reading editions,
 * with what a reading edition is, and Granger's books on it); then its packs, featured first, each with its line, its
 * size and whether it's kept. A pack opens to browse before anything is kept: its collection online when it's a book
 * pack, else a sheet to look through it online or keep it whole.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShelfScreen(viewModel: SourceViewModel, shelf: ShelfDef, actions: ShelfActions) {
    LifecycleResumeEffect(Unit) {
        viewModel.refreshVolumes()
        onPauseOrDispose {}
    }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(ui.notice) {
        val notice = ui.notice ?: return@LaunchedEffect
        snackbar.showSnackbar(notice.resolve(context))
        viewModel.dismissNotice()
    }
    var sheet by remember { mutableStateOf<String?>(null) }
    val rows = ui.sections.flatMap { it.rows }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.library_title), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item(key = "head") { ShelfHead(shelf) }
            if (ui.editions.isNotEmpty()) item(key = "editions") { Editions(ui.editions, actions) }
            if (ui.grangerOwn.isNotEmpty()) {
                item(key = "granger-head") { Eyebrow(stringResource(R.string.lb_granger_books), Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) }
                items(ui.grangerOwn, key = { "granger:${it.id}" }) { row ->
                    val kept = row.status.kept
                    PackLine(
                        row.title, row.meta?.resolve().orEmpty(), trailing = stringResource(if (kept) R.string.lb_kept else R.string.lb_open),
                        tag = LbTags.pack(row.id), look = if (kept) TrailingLook.Kept else TrailingLook.Quiet,
                    ) {
                        row.opensSet?.let(actions.onOpenSet) ?: row.opensScope?.let(actions.onOpenScope)
                    }
                }
            }
            if (ui.languageChip) {
                item(key = "languages") {
                    FilterChip(
                        selected = ui.allLanguages, onClick = { viewModel.setAllLanguages(!ui.allLanguages) },
                        label = { Text(stringResource(R.string.sources_all_languages)) }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }
            val section = ui.sections.firstOrNull { it.title == SourceViewModel.SHELF_PACKS }
            if (section != null) {
                item(key = "packs-head") {
                    Eyebrow(stringResource(R.string.lb_shelf_packs_count, section.total), Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp))
                }
                items(section.rows, key = { "pack:${it.id}" }) { row -> ShelfPackRow(row, actions) { sheet = row.id } }
                if (section.foldable || section.rows.size < section.total) {
                    item(key = "show-all") {
                        val folded = section.rows.size < section.total
                        TextButton(onClick = { viewModel.toggleSection(section.title) }, modifier = Modifier.padding(horizontal = 8.dp).testTag(LbTags.SHOW_ALL)) {
                            Text(
                                if (folded) pluralStringResource(R.plurals.sources_show_all_packs, section.total, section.total)
                                else stringResource(R.string.sources_show_fewer_packs),
                            )
                        }
                    }
                }
            } else if (!ui.loading && ui.editions.isEmpty() && ui.grangerOwn.isEmpty()) {
                item(key = "empty") {
                    Text(stringResource(R.string.lb_shelf_empty), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (ui.loading) item(key = "loading") { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() } }
            item(key = "foot") { Spacer(Modifier.height(24.dp)) }
        }
    }
    sheet?.let { id ->
        val row = rows.firstOrNull { it.id == id }
        if (row == null) sheet = null else PackSheet(row, actions, onKeep = { viewModel.get(row.id) }, onDismiss = { sheet = null })
    }
    ui.sizeCheck?.let { check ->
        SizeCheckDialog(check, onGet = { id -> viewModel.confirmGet(id) }, onDismiss = viewModel::dismissSizeCheck)
    }
}

@Composable
private fun ShelfHead(shelf: ShelfDef) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        Text(shelf.title.resolve(), style = SpreadType.display.copy(fontSize = 26.sp, lineHeight = 30.sp), modifier = Modifier.semantics { heading() })
        Text(shelf.card.resolve(), style = SpreadType.italic.copy(fontSize = 16.sp, lineHeight = 21.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        Text(
            shelf.blurb.resolve() + " " + stringResource(R.string.lb_shelf_how),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/** The shelf's reading editions, two across, with what a reading edition is under them (call 4, G6). */
@Composable
private fun Editions(editions: List<ItemRow>, actions: ShelfActions) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Eyebrow(stringResource(R.string.lb_reading_editions))
        for (pair in editions.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (e in pair) {
                    Row(
                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest)
                            .clickable { val book = e.bookId; if (book != null) actions.onOpenBook(book, e.title) else actions.onReadEdition(e.id, e.title) }
                            .padding(8.dp).testTag(LbTags.edition(e.id)),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.width(38.dp).height(54.dp).clip(RoundedCornerShape(3.dp))) { MediaTile(e.title, kind = null) }
                        Column(Modifier.weight(1f)) {
                            Text(e.title, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, lineHeight = 15.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                            e.meta?.let { Text(it.resolve(), style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Text(stringResource(R.string.lb_reading_edition_what), style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A row's line: "Plan ahead for disasters · 2.1 GB", "· very large" over the line; a family's own count. */
@Composable
private fun lineOf(row: ItemRow): String {
    if (row.opensFamily != null) return row.details.resolve()
    val size = row.sizeBytes.takeIf { it > 0 }?.let(::formatBytes)
    val big = if (LibraryShelves.isVeryLarge(row.sizeBytes)) stringResource(R.string.lb_very_large) else null
    return listOfNotNull(row.description.resolve().substringBefore('\n').takeIf { it.isNotBlank() }, size, big).joinToString(" · ")
}

private val ItemStatus.kept: Boolean get() = this == ItemStatus.Installed || this == ItemStatus.UpdateAvailable
private val ItemStatus.coming: Boolean get() = this is ItemStatus.Queued || this is ItemStatus.Downloading

@Composable
private fun ShelfPackRow(row: ItemRow, actions: ShelfActions, onSheet: () -> Unit) {
    val browse = row.packId == null && actions.canBrowse(row.id)
    // Neal 2026-12-15: whether a pack is on this phone reads at a glance down a long shelf. Kept is the one marked
    // (a check, the accent colour); what isn't here says so quietly: Online, or Browse when its book list can be looked
    // through (the tertiary colour still marks a very large one).
    val (trailing, look) = when {
        row.opensFamily != null -> stringResource(R.string.lb_open) to TrailingLook.Quiet
        row.status.kept || row.packId != null -> stringResource(R.string.lb_kept) to TrailingLook.Kept
        row.status.coming -> stringResource(R.string.lb_coming) to TrailingLook.Coming
        browse || LibraryShelves.isVeryLarge(row.sizeBytes) ->
            stringResource(R.string.lb_browse) to if (browse && LibraryShelves.isVeryLarge(row.sizeBytes)) TrailingLook.Accent else TrailingLook.Quiet
        else -> stringResource(R.string.lb_online) to TrailingLook.Quiet
    }
    PackLine(row.title, lineOf(row), trailing, tag = LbTags.pack(row.id), look = look) {
        val family = row.opensFamily
        val pack = row.packId
        when {
            family != null -> actions.onOpenFamily(family)
            pack != null -> actions.onOpenPack(pack)
            browse -> actions.onBrowse(row.id)
            else -> onSheet()
        }
    }
}

/** How a row's trailing word looks: Kept stands out, Coming in the accent colour, the rest quiet. */
private enum class TrailingLook { Kept, Coming, Accent, Quiet }

@Composable
private fun PackLine(title: String, line: String, trailing: String, tag: String, look: TrailingLook = TrailingLook.Quiet, onClick: () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp).testTag(tag),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium, fontSize = 14.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val color = when (look) {
                TrailingLook.Kept, TrailingLook.Coming -> MaterialTheme.colorScheme.primary
                TrailingLook.Accent -> MaterialTheme.colorScheme.tertiary
                TrailingLook.Quiet -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (look == TrailingLook.Kept) Icon(Icons.Filled.Check, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
                Text(trailing, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = color)
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.surfaceVariant)
    }
}

/**
 * A pack opened from a shelf without a collection to browse: what it is, a look through it online (Kiwix's own pages,
 * in the browser), and Keep the whole pack with its size; over 10 GB that asks first with the phone's free space.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PackSheet(row: ItemRow, actions: ShelfActions, onKeep: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(row.title, style = SpreadType.display.copy(fontSize = 24.sp, lineHeight = 28.sp))
            Text(row.details.resolve(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            row.description.resolve().takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (LibraryShelves.isVeryLarge(row.sizeBytes)) {
                Text(
                    stringResource(R.string.lb_big_banner, formatBytes(row.sizeBytes)), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.tertiaryContainer).padding(12.dp),
                )
            }
            row.previewUrl?.let { url ->
                OutlinedButton(onClick = { openInBrowser(context, url) }, modifier = Modifier.fillMaxWidth().testTag(LbTags.SHEET_LOOK)) {
                    Text(stringResource(R.string.lb_look_online))
                }
            }
            when {
                row.packId != null -> Button(onClick = { onDismiss(); actions.onOpenPack(row.packId!!) }, modifier = Modifier.fillMaxWidth().testTag(LbTags.SHEET_OPEN)) {
                    Text(stringResource(R.string.lb_open_pack))
                }
                row.status.coming -> Text(stringResource(R.string.lb_pack_coming), color = MaterialTheme.colorScheme.primary)
                else -> Button(onClick = { onDismiss(); onKeep() }, modifier = Modifier.fillMaxWidth().testTag(LbTags.SHEET_KEEP)) {
                    Text(stringResource(R.string.lb_keep_whole_pack_size, formatBytes(row.sizeBytes)))
                }
            }
        }
    }
}

/** Opens [url] in the phone's browser; with none, says so. */
fun openInBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        android.widget.Toast.makeText(context, context.getString(R.string.sources_no_browser), android.widget.Toast.LENGTH_LONG).show()
    }
}
