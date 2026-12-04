package app.granger.offers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.granger.R
import app.granger.formatBytes

object KeepOfferTags {
    const val DIALOG = "gx_offer"
    const val KEEP = "gx_offer_keep"
    const val LATER = "gx_offer_later"
}

/**
 * Plan GX: the one-time offer of the region's map (G21) or WikiMed (G22), with its size. Keep queues it; Not now, or
 * leaving the dialog, is the answer too, and it's never asked again.
 */
@Composable
fun KeepOfferDialog(offers: KeepOffers) {
    val offer by offers.offer.collectAsState()
    val o = offer ?: return
    val map = o.kind == KeepOfferKind.MAP
    AlertDialog(
        modifier = Modifier.testTag(KeepOfferTags.DIALOG),
        onDismissRequest = { offers.answer(o, keep = false) },
        title = { Text(stringResource(if (map) R.string.gx_offer_map_title else R.string.gx_offer_medicine_title, o.title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (map) R.string.gx_offer_map_body else R.string.gx_offer_medicine_body))
                Text(stringResource(R.string.gx_offer_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            // A button like the article's Keep, not bare text (Neal, 2026-12-04).
            OutlinedButton(onClick = { offers.answer(o, keep = true) }, modifier = Modifier.testTag(KeepOfferTags.KEEP)) {
                Text(stringResource(R.string.gx_offer_keep, formatBytes(o.bytes)))
            }
        },
        dismissButton = {
            TextButton(onClick = { offers.answer(o, keep = false) }, modifier = Modifier.testTag(KeepOfferTags.LATER)) {
                Text(stringResource(R.string.lb_voice_offer_later))
            }
        },
    )
}
