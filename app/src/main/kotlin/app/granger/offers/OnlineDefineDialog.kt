package app.granger.offers

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.granger.R
import app.granger.formatBytes

object OnlineDefineTags {
    const val SHEET = "gx_define"
    const val CLOSE = "gx_define_close"
    const val OFFER = "gx_define_offer"
    const val KEEP = "gx_define_keep"
    const val LATER = "gx_define_later"
}

/** What the online Define shows (Plan GX, G19): [word]'s page at [url]. */
data class OnlineDefinition(val word: String, val url: String)

/**
 * Plan GX, G19: with no Wiktionary kept, Define shows the word's page on the online Wiktionary over the book. The first
 * time, it offers to keep Wiktionary, with its size; Keep or Not now is the one answer.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OnlineDefineDialog(definition: OnlineDefinition, offers: KeepOffers, onDismiss: () -> Unit) {
    val offer by produceState<KeepOffer?>(null, definition) { value = offers.dictionaryOffer() }
    var answered by remember(definition) { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize().testTag(OnlineDefineTags.SHEET), color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(definition.word, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.gx_define_online_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag(OnlineDefineTags.CLOSE)) { Text(stringResource(R.string.gx_define_close)) }
                }
                AndroidView(
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            webViewClient = WebViewClient()
                            loadUrl(definition.url)
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                val o = offer
                if (o != null && !answered) {
                    Column(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(16.dp).testTag(OnlineDefineTags.OFFER),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.gx_define_keep_line, o.title), color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { answered = true; offers.answer(o, keep = true) }, modifier = Modifier.testTag(OnlineDefineTags.KEEP)) {
                                Text(stringResource(R.string.gx_offer_keep, formatBytes(o.bytes)))
                            }
                            TextButton(onClick = { answered = true; offers.answer(o, keep = false) }, modifier = Modifier.testTag(OnlineDefineTags.LATER)) {
                                Text(stringResource(R.string.lb_voice_offer_later))
                            }
                        }
                    }
                }
            }
        }
    }
}
