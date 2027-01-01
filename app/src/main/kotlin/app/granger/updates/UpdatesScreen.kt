package app.granger.updates

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.granger.R
import app.granger.formatBytes
import app.granger.home.UpdatesCard

/** What's newer than what the phone has: each with its download size, Update all, and what doesn't fit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdatesScreen(viewModel: UpdatesViewModel, onBack: () -> Unit, onOpenDownloads: () -> Unit) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { UpdateNotifications(context).cancel() }
    ui.confirm?.let { updates ->
        AlertDialog(
            onDismissRequest = viewModel::declined,
            title = { Text(stringResource(R.string.updates_mobile_title)) },
            text = { Text(stringResource(R.string.updates_mobile_text, formatBytes(updates.sumOf { it.newBytes }))) },
            confirmButton = { TextButton(onClick = viewModel::confirmed) { Text(stringResource(R.string.updates_mobile_yes)) } },
            dismissButton = { TextButton(onClick = viewModel::declined) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.updates_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize().testTag("updates-list")) {
            if (ui.rows.isNotEmpty()) item(key = "all") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    val fitting = ui.fitting
                    // Nothing fits: the rows say how much room each needs, so there's no button to offer.
                    if (fitting.isNotEmpty()) {
                        Button(onClick = viewModel::updateAll, modifier = Modifier.testTag("updates-all")) {
                            Text(stringResource(R.string.updates_all_size, formatBytes(fitting.sumOf { it.newBytes })))
                        }
                    }
                    Text(
                        stringResource(if (ui.wifiOnly) R.string.updates_wifi_note else R.string.updates_keep_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            items(ui.rows, key = { "new-${it.update.key}" }) { row ->
                ListItem(
                    headlineContent = { Text(row.update.item.title) },
                    supportingContent = {
                        val short = row.moreNeeded
                        if (short == null) Text(formatBytes(row.update.newBytes))
                        else Text(
                            stringResource(R.string.updates_needs, formatBytes(row.update.newBytes), formatBytes(short)),
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                    trailingContent = {
                        FilledTonalButton(onClick = { viewModel.update(row) }, enabled = row.moreNeeded == null) {
                            Text(stringResource(R.string.updates_one))
                        }
                    },
                )
            }
            items(ui.updating, key = { "now-${it.itemId}" }) { row ->
                ListItem(
                    headlineContent = { Text(row.title) },
                    supportingContent = {
                        if (row.failed) Text(stringResource(R.string.updates_stopped), color = MaterialTheme.colorScheme.error)
                        else Column {
                            Text(stringResource(if (ui.waiting) R.string.downloads_reason_wifi else R.string.updates_updating))
                            LinearProgressIndicator(progress = { row.fraction }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                    },
                    trailingContent = if (row.failed) {
                        { TextButton(onClick = { viewModel.retry(row) }) { Text(stringResource(R.string.common_retry)) } }
                    } else {
                        null
                    },
                    modifier = Modifier.clickable(onClick = onOpenDownloads),
                )
            }
            if (ui.loaded && ui.rows.isEmpty() && ui.updating.isEmpty()) item(key = "none") {
                Text(stringResource(R.string.updates_none), modifier = Modifier.padding(16.dp))
            }
        }
    }
}

/** Home's card: how many and how big, a tap for the screen, a close until something newer. */
@Composable
fun UpdatesCardView(card: UpdatesCard, onOpen: () -> Unit, onDismiss: () -> Unit, onOffered: () -> Unit) {
    val context = LocalContext.current
    // Looked at again after the permission dialog answers.
    var answered by remember { mutableStateOf(0) }
    val allowed = remember(answered) { UpdateNotifications(context).allowed() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        answered++
        onOffered()
    }
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).testTag("updates-card")) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(
                    pluralStringResource(if (card.allPacks) R.plurals.updates_packs else R.plurals.updates_items, card.count, card.count),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.updates_card_sub, formatBytes(card.bytes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.common_close)) }
        }
        // Offered once, on a phone where Granger can't notify yet: no dialog comes up unasked.
        if (card.offerNotices && !allowed && Build.VERSION.SDK_INT >= 33) {
            TextButton(onClick = { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }, modifier = Modifier.padding(start = 4.dp)) {
                Text(stringResource(R.string.updates_offer))
            }
        }
    }
}

/** Settings' switch. Turning it on asks for the permission if the phone hasn't given it. */
@Composable
fun UpdatesSettingRow(prefs: UpdatePrefs) {
    var on by remember { mutableStateOf(prefs.tell) }
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    ListItem(
        headlineContent = { Text(stringResource(R.string.updates_setting)) },
        supportingContent = { Text(stringResource(R.string.updates_setting_summary)) },
        trailingContent = {
            Switch(
                checked = on,
                onCheckedChange = { want ->
                    on = want
                    prefs.tell = want
                    if (!want) UpdateNotifications(context).cancel()
                    else if (Build.VERSION.SDK_INT >= 33 && !UpdateNotifications(context).allowed()) {
                        ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                modifier = Modifier.testTag("settings-updates"),
            )
        },
    )
}
