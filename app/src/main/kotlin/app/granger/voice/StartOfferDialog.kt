package app.granger.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.granger.R
import app.granger.formatBytes

object StartOfferTags {
    const val VOICE = "lb_offer_voice"
    const val BOTH = "lb_offer_both"
    const val LATER = "lb_offer_later"
    const val PHONE_VOICE = "gx_offer_phone_voice"
    const val EMBEDDER = "gx_offer_embedder"
}

/**
 * Plan LB F4b: the one offer on the first read aloud without Granger's voice. The voice reads on meanwhile in the
 * phone's own; Not now keeps it, and Settings › Voice offers the Owl later.
 */
@Composable
fun StartOfferDialog(offers: StartOffers) {
    val offer by offers.offer.collectAsState()
    val o = offer ?: return
    if (o.phoneVoiceOnly) return PhoneVoiceNote(offers, o)
    AlertDialog(
        onDismissRequest = { offers.answer(voice = false, embedder = false) },
        title = { Text(stringResource(R.string.lb_voice_offer_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (o.embedder != null) R.string.lb_voice_offer_body_both else R.string.lb_voice_offer_body))
                Text(stringResource(R.string.lb_voice_offer_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { offers.answer(voice = true, embedder = false) }, modifier = Modifier.testTag(StartOfferTags.VOICE)) {
                    Text(stringResource(R.string.lb_voice_offer_get, formatBytes(o.voiceBytes)))
                }
                if (o.embedder != null) {
                    TextButton(onClick = { offers.answer(voice = true, embedder = true) }, modifier = Modifier.testTag(StartOfferTags.BOTH)) {
                        Text(stringResource(R.string.lb_voice_offer_both, formatBytes(o.bothBytes)))
                    }
                }
                TextButton(onClick = { offers.answer(voice = false, embedder = false) }, modifier = Modifier.testTag(StartOfferTags.LATER)) {
                    Text(stringResource(R.string.lb_voice_offer_later))
                }
            }
        },
    )
}

/**
 * Plan GX, G20: a start in a language Granger has no voice for (Spanish today) is told once, plainly, that the phone's
 * own voice reads aloud; search by meaning is offered with it where that runs.
 */
@Composable
private fun PhoneVoiceNote(offers: StartOffers, o: StartOffer) {
    val language = app.granger.sources.KiwixList.languageName(o.language)
    AlertDialog(
        modifier = Modifier.testTag(StartOfferTags.PHONE_VOICE),
        onDismissRequest = { offers.answer(voice = false, embedder = false) },
        title = { Text(stringResource(R.string.gx_voice_phone_title)) },
        text = { Text(stringResource(R.string.gx_voice_phone_body, language)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                o.embedder?.let { e ->
                    TextButton(onClick = { offers.answer(voice = false, embedder = true) }, modifier = Modifier.testTag(StartOfferTags.EMBEDDER)) {
                        Text(stringResource(R.string.gx_voice_phone_embedder, formatBytes(e.sizeBytes)))
                    }
                }
                TextButton(onClick = { offers.answer(voice = false, embedder = false) }, modifier = Modifier.testTag(StartOfferTags.LATER)) {
                    Text(stringResource(R.string.gx_ok))
                }
            }
        },
    )
}
