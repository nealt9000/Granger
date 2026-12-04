package app.granger.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.granger.R
import app.granger.formatBytes

object PackPointerTags {
    const val SECTION = "gx_pointers"
    const val ROW = "gx_pointer"
    const val READ = "gx_pointer_read"
    const val KEEP = "gx_pointer_keep"
    const val DISMISS = "gx_pointer_dismiss"
}

/**
 * Plan GX, G23: under the results, the packs that would answer a search that found little in what's kept: each with its
 * size, Read online (Kiwix's online library, as a shelf's Look online), Keep, and ✕ (never named again).
 */
fun LazyListScope.packPointers(pointers: List<PackPointer>, onKeep: (PackPointer) -> Unit, onDismiss: (PackPointer) -> Unit) {
    if (pointers.isEmpty()) return
    item(key = "gx-pointers") {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).testTag(PackPointerTags.SECTION)) {
            Text(
                stringResource(R.string.gx_pointers_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.gx_pointers_line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    pointers.forEach { p ->
        item(key = "gx-pointer:${p.key}") {
            val context = LocalContext.current
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag(PackPointerTags.ROW)) {
                Column(Modifier.padding(start = 16.dp, bottom = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(top = 12.dp)) {
                            Text(p.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(formatBytes(p.bytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { onDismiss(p) }, modifier = Modifier.testTag(PackPointerTags.DISMISS)) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.gx_pointer_dismiss, p.title))
                        }
                    }
                    Row(Modifier.padding(top = 8.dp, end = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        p.previewUrl?.let { url ->
                            OutlinedButton(onClick = { app.granger.library.openInBrowser(context, url) }, modifier = Modifier.testTag(PackPointerTags.READ)) {
                                Text(stringResource(R.string.gx_pointer_read_online))
                            }
                        }
                        Button(onClick = { onKeep(p) }, modifier = Modifier.testTag(PackPointerTags.KEEP)) {
                            Text(stringResource(R.string.gx_offer_keep, formatBytes(p.bytes)))
                        }
                    }
                }
            }
        }
    }
}
