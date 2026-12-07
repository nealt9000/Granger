package app.granger.voice

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.granger.R
import app.granger.core.speech.NoVoiceNotes

object NoVoiceNoteTags {
    const val NOTE = "g24_no_voice_note"
    const val GET = "g24_no_voice_get"
    const val OK = "g24_no_voice_ok"
}

/**
 * Plan G24, design 6: the first time a Spanish text is read and the phone has no Spanish voice, a note says the chosen
 * voice reads it and offers the phone's install-voice-data screen. Either button answers it for good. It waits while
 * the first-read offer ([StartOffers]) is up, so the two never stack.
 */
@Composable
fun NoVoiceNoteDialog(notes: NoVoiceNotes, offers: StartOffers) {
    val note by notes.note.collectAsState()
    val offer by offers.offer.collectAsState()
    val n = note ?: return
    if (offer != null) return
    val context = LocalContext.current
    AlertDialog(
        modifier = Modifier.testTag(NoVoiceNoteTags.NOTE),
        onDismissRequest = { notes.dismiss() },
        title = { Text(stringResource(R.string.g24_note_title)) },
        text = { Text(stringResource(R.string.g24_note_body, n.voiceTitle)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { notes.dismiss(); openVoiceInstall(context) }, modifier = Modifier.testTag(NoVoiceNoteTags.GET)) {
                    Text(stringResource(R.string.g24_note_get))
                }
                TextButton(onClick = { notes.dismiss() }, modifier = Modifier.testTag(NoVoiceNoteTags.OK)) {
                    Text(stringResource(R.string.gx_ok))
                }
            }
        },
    )
}

/** The phone's install-voice-data screen, else its text-to-speech settings; false when neither opens. */
fun openVoiceInstall(context: Context): Boolean {
    val intents = listOf(
        Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA),
        Intent(TTS_SETTINGS),
    )
    for (intent in intents) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
    return false
}

/** The system's text-to-speech settings (not in the SDK's constants). */
private const val TTS_SETTINGS = "com.android.settings.TTS_SETTINGS"
