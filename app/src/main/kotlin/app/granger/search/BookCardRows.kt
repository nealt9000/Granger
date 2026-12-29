package app.granger.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.granger.R
import app.granger.formatBytes

object BookCardTags {
    const val ROW = "book_card"
    const val OPEN = "book_card_open"
    const val DOWNLOAD = "book_card_download"
    const val SOURCE = "book_card_source"
}

/**
 * GRA-226: "Books that match", under Best matches, for a query that asks for a book. Each row has the start of the
 * book's Wikipedia introduction, the link to the article (CC BY-SA), and Open, or Download when it isn't on the phone.
 */
fun LazyListScope.bookCards(cards: List<BookCard>, onOpen: (BookCard) -> Unit, onDownload: (BookCard) -> Unit) {
    if (cards.isEmpty()) return
    item(key = "books-match-header") { SectionHeader(stringResource(R.string.search_books_match)) }
    cards.forEach { card ->
        item(key = "card:${card.bookId}") {
            val context = LocalContext.current
            val onPhone = card.shelfId != null
            ListItem(
                modifier = (if (onPhone) Modifier.clickable { onOpen(card) } else Modifier).testTag(BookCardTags.ROW),
                leadingContent = { Icon(painterResource(R.drawable.ic_menu_book), contentDescription = null) },
                headlineContent = { Text(card.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    Column {
                        if (card.author.isNotBlank()) Text(card.author)
                        Text(card.excerpt, maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        val source = stringResource(R.string.search_from_wikipedia)
                        val about = stringResource(R.string.search_from_wikipedia_about, card.title)
                        TextButton(
                            onClick = { app.granger.library.openInBrowser(context, card.url) },
                            modifier = Modifier.testTag(BookCardTags.SOURCE).semantics { contentDescription = about },
                        ) { Text(source) }
                        when {
                            onPhone -> OutlinedButton(onClick = { onOpen(card) }, modifier = Modifier.testTag(BookCardTags.OPEN)) {
                                Text(stringResource(R.string.search_book_open))
                            }
                            card.coming -> Text(stringResource(R.string.common_downloading), style = MaterialTheme.typography.labelLarge)
                            else -> OutlinedButton(onClick = { onDownload(card) }, modifier = Modifier.testTag(BookCardTags.DOWNLOAD)) {
                                Text(stringResource(R.string.search_book_download, formatBytes(card.bytes)))
                            }
                        }
                    }
                },
            )
        }
    }
}
