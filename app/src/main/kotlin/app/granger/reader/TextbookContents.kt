package app.granger.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.granger.R
import app.granger.core.library.TextbookContents
import app.granger.core.library.TextbookContentsRow
import app.granger.ebook.SidePanelInsets

/**
 * The reader's Contents on a textbook's page (Plan LB3 round 2, design 5): the book's chapters and sections in the side
 * sheet the wiki's Contents uses, a ✓ on the ones read and the page open marked, scrolled to it. A tap opens that page
 * in the reader ([onOpen]). The page's own headings aren't listed: a textbook's pages are its sections, and the book is
 * what the reader finds their way by. [book] is null while it's read.
 */
@Composable
fun TextbookContentsPanel(book: TextbookContents?, onOpen: (TextbookContentsRow) -> Unit, onDismiss: () -> Unit) {
    Box(Modifier.fillMaxSize().testTag(TEXTBOOK_CONTENTS)) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.5f)).clickable(onClick = onDismiss))
        Surface(
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                .width(320.dp + SidePanelInsets.asPaddingValues().calculateEndPadding(LocalLayoutDirection.current)),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.windowInsetsPadding(SidePanelInsets)) {
                Text(stringResource(R.string.reader_contents_title), Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                if (book == null) return@Column
                Text(book.bookTitle, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(R.string.lb3_pages_read).replace("{read}", "${book.pagesRead}").replace("{total}", "${book.total}"),
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val list = rememberLazyListState(initialFirstVisibleItemIndex = (book.currentIndex - 2).coerceAtLeast(0))
                val read = stringResource(R.string.lb3_read)
                val here = stringResource(R.string.lb3_current_page)
                LazyColumn(state = list, contentPadding = PaddingValues(bottom = 8.dp)) {
                    itemsIndexed(book.rows, key = { _, row -> row.pageId }) { _, row ->
                        val state = listOfNotNull(here.takeIf { row.current }, read.takeIf { row.read }).joinToString(", ")
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (row.current) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                                .clickable { onOpen(row) }
                                .padding(start = 16.dp + 14.dp * row.depth.coerceAtMost(3), end = 16.dp, top = 10.dp, bottom = 10.dp)
                                .semantics(mergeDescendants = true) {
                                    selected = row.current
                                    if (state.isNotEmpty()) stateDescription = state
                                }
                                .testTag(TEXTBOOK_ROW + row.pageId),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                row.title,
                                Modifier.weight(1f),
                                style = if (row.depth == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                                fontWeight = if (row.current) FontWeight.Bold else null,
                            )
                            if (row.read) Text("✓", Modifier.padding(start = 8.dp).semantics { contentDescription = read }, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

internal const val TEXTBOOK_CONTENTS = "textbook_contents"
internal const val TEXTBOOK_ROW = "textbook_row_"
