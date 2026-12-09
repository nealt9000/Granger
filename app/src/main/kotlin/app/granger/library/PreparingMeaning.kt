package app.granger.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.granger.R
import app.granger.core.library.BookVectorsProgress

object PreparingMeaningTags {
    const val READER = "preparing-meaning-reader"
    const val LIBRARY = "preparing-meaning-library"
}

/**
 * While search by meaning is being prepared for a book you added ([app.granger.core.library.BookVectors] embedding it
 * on the phone, on the model's GPU), the app can slow: pages turn slower, lists stutter. Said where it shows, so a
 * slow minute has a reason. Nothing when idle.
 */
@Composable
fun PreparingMeaningReaderLine(progress: BookVectorsProgress, modifier: Modifier = Modifier) {
    val title = progress.title ?: return
    Row(modifier.fillMaxWidth().padding(top = 2.dp).testTag(PreparingMeaningTags.READER), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Spinner(progress)
        Text(
            if (progress.total > 0) stringResource(R.string.meaning_preparing_reader_count, title, progress.done, progress.total)
            else stringResource(R.string.meaning_preparing_reader, title),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The Library's version: the book on one line, how far and that it may slow the app under it. */
@Composable
fun PreparingMeaningLibraryRow(progress: BookVectorsProgress, modifier: Modifier = Modifier) {
    val title = progress.title ?: return
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).testTag(PreparingMeaningTags.LIBRARY), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Spinner(progress)
        Column {
            Text(stringResource(R.string.meaning_preparing_title, title), style = MaterialTheme.typography.bodyMedium)
            val count = if (progress.total > 0) stringResource(R.string.meaning_preparing_count, progress.done, progress.total)
            else stringResource(R.string.meaning_preparing_slow)
            val more = if (progress.left > 0) " · " + pluralStringResource(R.plurals.meaning_preparing_more, progress.left, progress.left) else ""
            Text(count + more, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Spinner(progress: BookVectorsProgress) {
    val m = Modifier.size(14.dp)
    if (progress.total > 0) CircularProgressIndicator(progress = { progress.done.toFloat() / progress.total }, modifier = m, strokeWidth = 2.dp)
    else CircularProgressIndicator(modifier = m, strokeWidth = 2.dp)
}
