package app.granger.settings

import app.granger.resolve
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.granger.R
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.granger.core.speech.Voice
import app.granger.core.speech.VoiceId
import app.granger.formatBytes

object VoiceSettingsTags {
    const val VOICE_ROW = "voice_row"
    const val GET = "voice_get"
    const val REMOVE = "voice_remove"
    const val SPEED = "voice_speed"
    const val MARK = "voice_mark"
    const val SPEAK_ANSWERS = "voice_speak_answers"
    const val MORE = "voice_more"
    /** Plan G24: the Spanish text row, its list, and the list's rows. */
    const val SPANISH = "voice_spanish"
    const val SPANISH_LIST = "voice_spanish_list"
    const val SPANISH_AUTOMATIC = "voice_spanish_automatic"
    const val SPANISH_ROW = "voice_spanish_row"
}

/**
 * Settings → Voice (Plan V1): the voice that reads aloud, the catalog's voices to get or remove (with their
 * licence), the speed, and whether the sentence being read is marked on the page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceSettingsScreen(viewModel: VoiceSettingsViewModel, onBack: () -> Unit) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var showMore by rememberSaveable { mutableStateOf(false) }
    var pickSpanish by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    LaunchedEffect(ui.notice) {
        val n = ui.notice ?: return@LaunchedEffect
        snackbar.showSnackbar(n.resolve(context))
        viewModel.dismissNotice()
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_voice)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item(key = "reads-with") { Heading(stringResource(R.string.settings_voice_reads_with)) }
            if (ui.voices.isEmpty()) {
                item(key = "none") {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.settings_voice_none)) },
                        supportingContent = { Text(stringResource(R.string.settings_voice_none_summary)) },
                    )
                }
            }
            // The Granger voices are listed, and the system voice that reads if it is one; every other system voice
            // (the engine lists dozens) stays behind one row until asked for (Plan U2 Decision 9).
            val (shown, more) = splitVoices(ui.voices, ui.chosen)
            val list = if (showMore) shown + more else shown
            items(list.size, key = { "voice-${list[it].id.encode()}" }) { i ->
                val voice = list[i]
                val chosen = (ui.chosen ?: ui.voices.first().id) == voice.id
                ListItem(
                    headlineContent = { Text(voice.title) },
                    supportingContent = { Text(stringResource(if (voice.id is VoiceId.Granger) R.string.settings_voice_granger else R.string.settings_voice_system, voice.language)) },
                    leadingContent = { RadioButton(selected = chosen, onClick = null) },
                    modifier = Modifier.selectable(selected = chosen, role = Role.RadioButton, onClick = { viewModel.choose(voice.id) }).testTag(VoiceSettingsTags.VOICE_ROW),
                )
            }
            if (more.isNotEmpty() && !showMore) {
                item(key = "more-voices") {
                    TextButton(onClick = { showMore = true }, modifier = Modifier.padding(horizontal = 4.dp).testTag(VoiceSettingsTags.MORE)) {
                        Text(stringResource(R.string.settings_voice_system_more, more.size))
                    }
                }
            }
            // Plan G24: the voice for Spanish text (English text keeps the choice above).
            item(key = "spanish") {
                val reads = ui.spanishReads
                ListItem(
                    headlineContent = { Text(stringResource(R.string.g24_spanish_text)) },
                    supportingContent = {
                        Text(
                            when {
                                reads == null -> stringResource(R.string.g24_spanish_none)
                                ui.spanishAutomatic -> stringResource(R.string.g24_spanish_automatic, reads.title)
                                else -> reads.title
                            },
                        )
                    },
                    modifier = Modifier.clickable(enabled = ui.spanishVoices.isNotEmpty(), role = Role.Button) { pickSpanish = true }
                        .testTag(VoiceSettingsTags.SPANISH),
                )
            }
            item(key = "catalog") { Heading(stringResource(R.string.settings_voice_catalog)) }
            if (ui.mayStop && ui.catalog.isNotEmpty()) item(key = "may-stop") {
                ListItem(supportingContent = { Text(stringResource(R.string.settings_voice_may_stop)) }, headlineContent = {})
            }
            if (ui.catalog.isEmpty()) item(key = "no-catalog") { ListItem(headlineContent = { Text(stringResource(R.string.settings_voice_catalog_empty)) }) }
            items(ui.catalog.size, key = { "catalog-${ui.catalog[it].entry.id}" }) { i ->
                val row = ui.catalog[i]
                val e = row.entry
                Column {
                    ListItem(
                        headlineContent = { Text(e.title) },
                        supportingContent = {
                            Column {
                                Text(stringResource(R.string.settings_voice_download_size, formatBytes(e.sizeBytes), e.license))
                                if (e.attribution.isNotBlank()) Text(e.attribution, style = MaterialTheme.typography.bodySmall)
                                row.error?.let { Text(stringResource(R.string.settings_voice_download_failed, it), color = MaterialTheme.colorScheme.error) }
                            }
                        },
                        trailingContent = {
                            when {
                                row.installed -> TextButton(onClick = { viewModel.remove(e) }, modifier = Modifier.testTag(VoiceSettingsTags.REMOVE)) { Text(stringResource(R.string.common_remove)) }
                                row.progress != null || row.queued -> TextButton(onClick = { viewModel.cancel(e) }) { Text(stringResource(R.string.common_cancel)) }
                                row.error != null -> TextButton(onClick = { viewModel.retry(e) }) { Text(stringResource(R.string.common_retry)) }
                                else -> TextButton(onClick = { viewModel.get(e) }, modifier = Modifier.testTag(VoiceSettingsTags.GET)) { Text(stringResource(R.string.common_get)) }
                            }
                        },
                    )
                    row.progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
                    HorizontalDivider()
                }
            }
            item(key = "speed") {
                Heading(stringResource(R.string.settings_voice_speed))
                var dragging by remember { mutableStateOf<Float?>(null) }
                val shown = dragging ?: ui.speed
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Slider(
                        value = shown,
                        onValueChange = { dragging = it },
                        onValueChangeFinished = { dragging?.let(viewModel::setSpeed); dragging = null },
                        valueRange = SharedVoicePrefs.MIN_SPEED..SharedVoicePrefs.MAX_SPEED,
                        steps = 12,
                        modifier = Modifier.weight(1f).testTag(VoiceSettingsTags.SPEED),
                    )
                    Text(stringResource(R.string.settings_voice_speed_value, shown), Modifier.padding(start = 12.dp, top = 12.dp))
                }
            }
            item(key = "mark") {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_voice_mark)) },
                    trailingContent = { Switch(checked = ui.markSentence, onCheckedChange = viewModel::setMarkSentence, modifier = Modifier.testTag(VoiceSettingsTags.MARK)) },
                )
            }
            if (app.granger.Features.RESEARCH) item(key = "speak-answers") {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_voice_speak_answers)) },
                    supportingContent = { Text(stringResource(R.string.settings_voice_speak_answers_summary)) },
                    trailingContent = { Switch(checked = ui.speakAnswers, onCheckedChange = viewModel::setSpeakAnswers, modifier = Modifier.testTag(VoiceSettingsTags.SPEAK_ANSWERS)) },
                )
            }
        }
    }
    if (pickSpanish) {
        SpanishVoiceDialog(ui, onPick = { viewModel.chooseSpanish(it); pickSpanish = false }, onDismiss = { pickSpanish = false })
    }
}

/** Plan G24: Automatic, then the phone's offline Spanish voices; a tap picks and closes. */
@Composable
private fun SpanishVoiceDialog(ui: VoiceSettingsUi, onPick: (VoiceId?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.g24_spanish_pick_title)) },
        text = {
            LazyColumn(Modifier.testTag(VoiceSettingsTags.SPANISH_LIST)) {
                item(key = "automatic") {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.g24_automatic)) },
                        supportingContent = { Text(stringResource(R.string.g24_automatic_summary)) },
                        leadingContent = { RadioButton(selected = ui.spanishAutomatic, onClick = null) },
                        modifier = Modifier.selectable(selected = ui.spanishAutomatic, role = Role.RadioButton) { onPick(null) }
                            .testTag(VoiceSettingsTags.SPANISH_AUTOMATIC),
                    )
                }
                items(ui.spanishVoices.size, key = { "es-${ui.spanishVoices[it].id.encode()}" }) { i ->
                    val voice = ui.spanishVoices[i]
                    val picked = !ui.spanishAutomatic && ui.spanishChosen == voice.id
                    ListItem(
                        headlineContent = { Text(voice.title) },
                        supportingContent = { Text(stringResource(R.string.settings_voice_system, voice.language)) },
                        leadingContent = { RadioButton(selected = picked, onClick = null) },
                        modifier = Modifier.selectable(selected = picked, role = Role.RadioButton) { onPick(voice.id) }
                            .testTag(VoiceSettingsTags.SPANISH_ROW),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 4.dp),
    )
}
