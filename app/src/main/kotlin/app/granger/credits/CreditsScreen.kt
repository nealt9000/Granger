package app.granger.credits

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.granger.R
import app.granger.settings.SettingsHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** assets/licences.json, written by tools/ios/make_licences.py from the same list as the iPhone's. */
@Serializable
data class Notices(val libraries: List<Library> = emptyList(), val texts: Map<String, String> = emptyMap()) {
    @Serializable
    data class Library(
        val name: String,
        val licence: String,
        val url: String,
        val version: String = "",
        val note: String = "",
        val texts: List<String> = emptyList(),
    )

    companion object {
        fun read(context: Context): Notices =
            Json.decodeFromString(context.assets.open("licences.json").bufferedReader().use { it.readText() })
    }
}

object CreditsTags {
    const val LIST = "credits_list"
    const val SOFTWARE = "credits_software"
}

/**
 * Settings → About → Sources and licences (GRA-206): what's installed with where it came from and on what terms, then
 * the third-party software the app is built from, one tap deeper, with each library's licence text another tap on.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreditsScreen(groups: List<CreditGroup>, onBack: () -> Unit) {
    val context = LocalContext.current
    val notices by produceState(Notices()) { value = withContext(Dispatchers.IO) { Notices.read(context) } }
    var software by rememberSaveable { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val library = opened?.let { name -> notices.libraries.firstOrNull { it.name == name } }
    val back = {
        when {
            opened != null -> opened = null
            software -> software = false
            else -> onBack()
        }
    }
    BackHandler(enabled = software) { back() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(library?.name ?: stringResource(if (software) R.string.credits_software else R.string.credits_title)) },
                navigationIcon = {
                    IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) }
                },
            )
        },
    ) { padding ->
        val modifier = Modifier.padding(padding).fillMaxSize()
        when {
            library != null -> LibraryText(library, notices.texts, modifier)
            software -> LazyColumn(modifier) {
                items(notices.libraries, key = { it.name }) { lib ->
                    ListItem(
                        headlineContent = { Text(lib.name) },
                        supportingContent = { Text(listOf(lib.version, lib.licence).filter { it.isNotEmpty() }.joinToString(" · ")) },
                        modifier = Modifier.clickable { opened = lib.name },
                    )
                }
            }
            else -> Installed(groups, onSoftware = { software = true }, modifier)
        }
    }
}

@Composable
private fun Installed(groups: List<CreditGroup>, onSoftware: () -> Unit, modifier: Modifier) {
    LazyColumn(modifier.testTag(CreditsTags.LIST)) {
        if (groups.isEmpty()) item { Text(stringResource(R.string.credits_nothing), Modifier.padding(16.dp)) }
        groups.forEach { group ->
            item(key = group.section.name) { SettingsHeader(stringResource(group.section.title)) }
            items(group.items, key = { "${group.section}:${it.id}" }) { Item(it) }
        }
        item(key = "software") {
            HorizontalDivider()
            ListItem(
                headlineContent = { Text(stringResource(R.string.credits_software)) },
                supportingContent = { Text(stringResource(R.string.credits_software_summary)) },
                modifier = Modifier.clickable(onClick = onSoftware).testTag(CreditsTags.SOFTWARE),
            )
        }
    }
}

private val CreditSection.title: Int
    @StringRes get() = when (this) {
        CreditSection.PACKS -> R.string.credits_packs
        CreditSection.BOOKS -> R.string.credits_books
        CreditSection.MODELS -> R.string.credits_models
        CreditSection.VOICES -> R.string.credits_voices
    }

@Composable
private fun Item(item: CreditItem) {
    val uri = LocalUriHandler.current
    ListItem(
        headlineContent = { Text(item.title) },
        supportingContent = {
            Column {
                Text(item.source?.let { stringResource(R.string.credits_source, it) } ?: stringResource(R.string.credits_source_unknown))
                if (item.credit.isNotEmpty()) Text(item.credit)
                Text(
                    if (item.licence.isEmpty()) stringResource(R.string.sources_licence_not_stated)
                    else stringResource(R.string.credits_licence, item.licence),
                )
                item.licenceUrl?.let { url ->
                    TextButton(onClick = { runCatching { uri.openUri(url) } }) { Text(stringResource(R.string.credits_read_licence)) }
                }
            }
        },
    )
}

@Composable
private fun LibraryText(library: Notices.Library, texts: Map<String, String>, modifier: Modifier) {
    val uri = LocalUriHandler.current
    // One row a paragraph: the GPL alone is too long for a single Text.
    val paragraphs = remember(library, texts) { library.texts.mapNotNull { texts[it] }.flatMap { it.split("\n\n") } }
    SelectionContainer(modifier) {
        LazyColumn(Modifier.fillMaxWidth()) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(listOf(library.version, library.licence).filter { it.isNotEmpty() }.joinToString(" · "))
                    if (library.note.isNotEmpty()) Text(library.note, Modifier.padding(top = 8.dp))
                    TextButton(onClick = { runCatching { uri.openUri(library.url) } }) { Text(library.url) }
                }
            }
            items(paragraphs) {
                Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        }
    }
}
