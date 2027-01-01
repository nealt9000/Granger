package app.granger.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.granger.R
import app.granger.core.library.Book
import app.granger.core.library.KeptArticle
import app.granger.explore.Eyebrow
import app.granger.explore.SpreadColors
import app.granger.explore.SpreadType
import app.granger.formatBytes
import app.granger.resolve

/** Test tags on Library's On this phone (Plan LB2). */
object OtpTags {
    const val LIST = "otp_list"
    const val SHELF_LIST = "otp_shelf_list"
    const val SIDES = "otp_sides"
    const val ON_PHONE = "otp_side_on_phone"
    const val GET_MORE = "otp_side_get_more"
    const val CONTINUE = "otp_continue"
    const val BY_SHELF = "otp_by_shelf"
    const val EVERYTHING = "otp_everything"
    const val MORE_ON_SHELF = "otp_more_on_shelf"
    const val NOTHING = "otp_nothing"
    fun tile(id: String) = "otp_tile_$id"
    fun files(id: String) = "otp_files_$id"
    fun item(key: String) = "otp_item_$key"
    fun pack(id: String) = "otp_pack_$id"
    fun collection(id: String) = "otp_collection_$id"
    fun kept(title: String) = "otp_kept_$title"
}

/** Library's two sides under its title (Plan LB2, board B): On this phone | Get more. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SideSwitch(side: LibrarySide, onSide: (LibrarySide) -> Unit) {
    val sides = listOf(LibrarySide.ON_PHONE to R.string.library_collection_on_this_phone, LibrarySide.GET_MORE to R.string.sources_get_more)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag(OtpTags.SIDES)) {
        sides.forEachIndexed { i, (s, words) ->
            SegmentedButton(
                selected = side == s, onClick = { onSide(s) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = sides.size),
                modifier = Modifier.testTag(if (s == LibrarySide.ON_PHONE) OtpTags.ON_PHONE else OtpTags.GET_MORE),
                label = { Text(stringResource(words), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

/** Get more's last line (Plan LB2): today's Get more screen, everything by kind. */
@Composable
internal fun EverythingByKind(onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 16.dp).clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp).testTag(OtpTags.EVERYTHING),
    ) {
        Text(stringResource(R.string.lb2_everything_by_kind) + " →", style = SpreadType.uiMedium.copy(fontSize = 16.sp), color = SpreadColors.accent)
        Text(stringResource(R.string.lb2_everything_by_kind_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** On this phone with nothing kept: where to start. */
@Composable
internal fun NothingHere(onGetMore: () -> Unit, onImport: (() -> Unit)?) {
    Column(Modifier.padding(16.dp).testTag(OtpTags.NOTHING), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.lb2_nothing_here), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.lb2_nothing_here_sub), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onGetMore) { Text(stringResource(R.string.sources_get_more) + " →") }
        if (onImport != null) TextButton(onClick = onImport) { Text(stringResource(R.string.library_import_own)) }
    }
}

/**
 * Continue (Plan LB2 call 4): books and pack pages together, most recent first; the first large, the next two small
 * beside it, the rest in a row, as Reading now was.
 */
@Composable
internal fun ContinueRow(items: List<ContinueItem>, onOpenBook: (Book) -> Unit, onOpenPage: (ContinueItem.Page) -> Unit) {
    if (items.isEmpty()) return
    val open: (ContinueItem) -> Unit = { when (it) { is ContinueItem.BookItem -> onOpenBook(it.book); is ContinueItem.Page -> onOpenPage(it) } }
    Column(Modifier.padding(horizontal = 16.dp).padding(top = 12.dp).testTag(OtpTags.CONTINUE), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Eyebrow(stringResource(R.string.home_continue), Modifier.semantics { heading() })
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Each card keyed by its item, so a slot never carries one item's state (its cover) to the next.
            key(items[0].key) { ContinueCard(items[0], Modifier.width(150.dp), large = true, open) }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (it in items.drop(1).take(2)) key(it.key) { ContinueCard(it, Modifier.width(92.dp), large = false, open) }
            }
        }
        if (items.size > 3) LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items.drop(3), key = { it.key }) { ContinueCard(it, Modifier.width(72.dp), large = false, open) }
        }
    }
}

@Composable
private fun ContinueCard(item: ContinueItem, modifier: Modifier, large: Boolean, open: (ContinueItem) -> Unit) {
    when (item) {
        is ContinueItem.BookItem -> {
            val percent = (item.progress * 100).toInt()
            val words = stringResource(R.string.shelf_read_percent, item.book.title, percent)
            Column(
                modifier.clickable { open(item) }.semantics(mergeDescendants = true) { contentDescription = words }.testTag(OtpTags.item(item.key)),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BookCover(item.book, Modifier.fillMaxWidth())
                LinearProgressIndicator(progress = { item.progress }, modifier = Modifier.fillMaxWidth().height(3.dp), color = SpreadColors.accent)
                if (large) {
                    Text(item.book.title, style = SpreadType.serif.copy(fontSize = 17.sp, lineHeight = 21.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (item.book.author.isNotBlank()) Text(item.book.author, style = SpreadType.ui, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
        is ContinueItem.Page -> {
            val words = stringResource(R.string.lb2_continue_page, item.title, item.packTitle)
            Column(
                modifier.clickable { open(item) }.semantics(mergeDescendants = true) { contentDescription = words }.testTag(OtpTags.item(item.key)),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // A page has no cover: a card in the shelf's paper with the pack's name over the page's title.
                Column(
                    Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(if (large) 12.dp else 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        item.packTitle.uppercase(), style = MaterialTheme.typography.labelSmall.copy(fontSize = if (large) 10.sp else 8.sp, letterSpacing = 0.6.sp),
                        color = SpreadColors.accent, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        item.title, style = SpreadType.serif.copy(fontSize = if (large) 18.sp else 11.sp, lineHeight = if (large) 22.sp else 13.sp),
                        maxLines = if (large) 6 else 4, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (large) {
                    Text(item.title, style = SpreadType.serif.copy(fontSize = 17.sp, lineHeight = 21.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(item.packTitle, style = SpreadType.ui, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}

/** By shelf (Plan LB2): a tile for each shelf where something's kept, in the shelves' order, total size beside the heading. */
@Composable
internal fun PhoneShelfTiles(phone: OnThisPhoneUi, onOpen: (shelfId: String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 16.dp).testTag(OtpTags.BY_SHELF), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Eyebrow(stringResource(R.string.lb2_by_shelf), Modifier.weight(1f).semantics { heading() })
            Text(formatBytes(phone.totalBytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        EqualTiles(columns = 2, spacing = 8.dp) {
            for (shelf in phone.shelves) {
                val def = shelf.shelf ?: continue
                PhoneShelfTile(def, shelf.line.resolve(), formatBytes(shelf.bytes)) { onOpen(def.id) }
            }
        }
    }
}

@Composable
private fun PhoneShelfTile(def: ShelfDef, line: String, sizeText: String, onClick: () -> Unit) {
    val tint = def.tint.color
    Column(
        Modifier.heightIn(min = 76.dp).clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .drawBehind { drawRect(tint, size = size.copy(height = 3.dp.toPx())) }
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 10.dp, top = 13.dp, bottom = 9.dp)
            .testTag(OtpTags.tile(def.id)),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(def.title.resolve(), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, lineHeight = 16.sp))
        Spacer(Modifier.weight(1f, fill = false))
        Text(line, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(sizeText, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A row on On this phone: a name, its line, a tap. */
@Composable
internal fun PhoneLine(title: String, line: String, tag: String, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp).testTag(tag),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium, fontSize = 14.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            trailing?.invoke()
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.surfaceVariant)
    }
}

/** "3 books · 12 MB". */
@Composable
internal fun phoneCountText(c: PhoneCollection): String =
    listOfNotNull(pluralStringResource(R.plurals.common_books, c.books, c.books), c.bytes.takeIf { it > 0 }?.let(::formatBytes)).joinToString(" · ")

/** "2.1 GB", and "Reading: Chapter 3" when a page in it is being read. */
@Composable
internal fun packLine(p: PhonePack): String =
    listOfNotNull(formatBytes(p.bytes), p.reading?.let { stringResource(R.string.lb2_reading, it.title) }).joinToString(" · ")

/** What a shelf on this phone can open (Plan LB2, board D). */
class PhoneShelfActions(
    val onBack: () -> Unit,
    val onOpenPack: (packId: String) -> Unit,
    val onOpenPage: (ContinueItem.Page) -> Unit,
    val onOpenCollection: (collectionId: String) -> Unit,
    val onOpenKept: (KeptArticle) -> Unit,
    /** That shelf's Get more screen. */
    val onMore: (shelfId: String) -> Unit,
)

/**
 * A shelf on this phone (Plan LB2, board D): its name and ink, what's here and its size, then its packs (with the page
 * being read), its books and collections, its kept articles, and "More on this shelf": the shelf's Get more screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneShelfScreen(viewModel: LibraryViewModel, shelfId: String, actions: PhoneShelfActions) {
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    PhoneShelfContent(ui, shelfId, actions)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneShelfContent(ui: LibraryUi?, shelfId: String, actions: PhoneShelfActions) {
    val def = LibraryShelves.of(shelfId) ?: LibraryShelves.ALL.last()
    val shelf = ui?.onPhone?.shelf(shelfId) ?: PhoneShelf(def)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.library_collection_on_this_phone), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) }
                },
            )
        },
    ) { padding ->
        if (ui == null) return@Scaffold
        LazyColumn(Modifier.padding(padding).fillMaxSize().testTag(OtpTags.SHELF_LIST)) {
            item(key = "head") {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                    Box(Modifier.width(40.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(def.tint.color))
                    Text(
                        def.title.resolve(), style = SpreadType.display.copy(fontSize = 26.sp, lineHeight = 30.sp),
                        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    )
                    Text(
                        listOf(shelf.line.resolve(), formatBytes(shelf.bytes)).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (shelf.packs.isNotEmpty()) {
                item(key = "packs-head") { Head(stringResource(R.string.lb_shelf_packs)) }
                items(shelf.packs, key = { "pack:${it.pack.id}" }) { p ->
                    PhoneLine(p.pack.title, packLine(p), tag = OtpTags.pack(p.pack.id)) {
                        val page = p.reading
                        if (page != null) actions.onOpenPage(page) else actions.onOpenPack(p.pack.id)
                    }
                }
            }
            if (shelf.collections.isNotEmpty()) {
                item(key = "books-head") { Head(stringResource(R.string.lb2_books_collections)) }
                items(shelf.collections, key = { "collection:${it.id}" }) { c ->
                    PhoneLine(ui.nameOf(c.row, c.row.collection.shownName().resolve()), phoneCountText(c), tag = OtpTags.collection(c.id)) { actions.onOpenCollection(c.id) }
                }
            }
            if (shelf.kept.isNotEmpty()) {
                item(key = "kept-head") { Head(stringResource(R.string.outfitting_kept_articles)) }
                items(shelf.kept, key = { "kept:${it.lang}:${it.title}" }) { a ->
                    PhoneLine(app.granger.core.online.WikimediaClient.titleOfKey(a.title), formatBytes(a.bytes), tag = OtpTags.kept(a.title)) { actions.onOpenKept(a) }
                }
            }
            item(key = "more") {
                Column(
                    Modifier.fillMaxWidth().padding(top = 16.dp).clickable { actions.onMore(def.id) }.padding(horizontal = 16.dp, vertical = 12.dp).testTag(OtpTags.MORE_ON_SHELF),
                ) {
                    Text(stringResource(R.string.lb2_more_on_shelf) + " →", style = SpreadType.uiMedium.copy(fontSize = 16.sp), color = SpreadColors.accent)
                    Text(stringResource(R.string.lb2_more_on_shelf_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item(key = "foot") { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun Head(text: String) {
    Eyebrow(text, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() })
}

/** Get more's "1 here" on a shelf tile (Plan LB2). */
@Composable
internal fun hereText(card: ShelfCard): String? =
    card.here.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.lb2_here, it, it) }
