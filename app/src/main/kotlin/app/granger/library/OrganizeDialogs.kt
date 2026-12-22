package app.granger.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.granger.R
import app.granger.resolve
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.granger.core.library.Shelf

/**
 * Move a pack (or book, album or audiobook) to a collection, to a new collection under a media type, or to a new media type.
 * [allowNewMediaType] false leaves the last choice out (an album stays in Music, an audiobook in Audiobooks).
 */
@Composable
fun MovePackDialog(
    shelves: List<Shelf>,
    currentCollectionId: String?,
    onMove: (collectionId: String) -> Unit,
    onMoveToNewCollection: (mediaTypeId: String, name: String) -> Unit,
    onMoveToNewMediaType: (mediaType: String, collection: String) -> Unit,
    onDismiss: () -> Unit,
    allowNewMediaType: Boolean = true,
) {
    var newIn by rememberSaveable { mutableStateOf<String?>(null) }
    var newMediaType by rememberSaveable { mutableStateOf(false) }
    val choices = moveChoices(shelves, currentCollectionId, allowNewMediaType)
    when {
        newIn != null -> NameDialog(
            title = stringResource(R.string.library_new_collection),
            label = stringResource(R.string.library_collection_name),
            confirm = stringResource(R.string.library_move),
            onConfirm = { onMoveToNewCollection(newIn!!, it); onDismiss() },
            onDismiss = { newIn = null },
        )
        newMediaType -> TwoNameDialog(
            title = stringResource(R.string.library_new_media_type),
            firstLabel = stringResource(R.string.library_media_type_name),
            secondLabel = stringResource(R.string.library_collection_name),
            onConfirm = { type, collection -> onMoveToNewMediaType(type, collection); onDismiss() },
            onDismiss = { newMediaType = false },
        )
        else -> ChoiceDialog(stringResource(R.string.library_move_to_collection), choices, onDismiss) { choice ->
            when (choice) {
                is MoveChoice.Existing -> { onMove(choice.id); onDismiss() }
                is MoveChoice.NewCollection -> newIn = choice.mediaTypeId
                MoveChoice.NewMediaType -> newMediaType = true
                is MoveChoice.Header, is MoveChoice.Folder -> Unit
            }
        }
    }
}

/** Move a whole collection under another media type, or a new one. */
@Composable
fun MoveCollectionDialog(
    shelves: List<Shelf>,
    currentMediaTypeId: String,
    onMove: (mediaTypeId: String) -> Unit,
    onMoveToNewMediaType: (name: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    if (creating) {
        NameDialog(
            title = stringResource(R.string.library_new_media_type),
            label = stringResource(R.string.library_media_type_name),
            confirm = stringResource(R.string.library_move),
            onConfirm = { onMoveToNewMediaType(it); onDismiss() },
            onDismiss = { creating = false },
        )
        return
    }
    val choices = shelves.filter { it.mediaType.id != currentMediaTypeId }
        .map { MoveChoice.Existing(it.mediaType.id, it.mediaType.shownName()) } + MoveChoice.NewMediaType
    ChoiceDialog(stringResource(R.string.library_move_collection), choices, onDismiss) { choice ->
        when (choice) {
            is MoveChoice.Existing -> { onMove(choice.id); onDismiss() }
            MoveChoice.NewMediaType -> creating = true
            else -> Unit
        }
    }
}

@Composable
private fun ChoiceDialog(title: String, choices: List<MoveChoice>, onDismiss: () -> Unit, onPick: (MoveChoice) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn {
                items(choices) { choice ->
                    when (choice) {
                        is MoveChoice.Header -> Text(
                            choice.name.resolve(),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable(enabled = false) {},
                        )
                        is MoveChoice.Folder -> ListItem(
                            headlineContent = { Text(choice.name.resolve(), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        )
                        is MoveChoice.Existing -> ListItem(
                            headlineContent = { Text(choice.name.resolve()) },
                            modifier = Modifier.clickable { onPick(choice) }.padding(start = if (choice.indented) 16.dp else 0.dp),
                        )
                        is MoveChoice.NewCollection -> ListItem(
                            headlineContent = { Text(stringResource(R.string.library_new_collection_choice)) },
                            modifier = Modifier.clickable { onPick(choice) },
                        )
                        MoveChoice.NewMediaType -> ListItem(
                            headlineContent = { Text(stringResource(R.string.library_new_media_type_choice)) },
                            modifier = Modifier.clickable { onPick(choice) },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** A single-field dialog; the confirm button stays disabled while the name is blank. */
@Composable
fun NameDialog(
    title: String,
    label: String,
    confirm: String,
    initial: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun TwoNameDialog(
    title: String,
    firstLabel: String,
    secondLabel: String,
    onConfirm: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var first by rememberSaveable { mutableStateOf("") }
    var second by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(first, { first = it }, label = { Text(firstLabel) }, singleLine = true)
                OutlinedTextField(second, { second = it }, label = { Text(secondLabel) }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(first, second) }, enabled = first.isNotBlank() && second.isNotBlank()) { Text(stringResource(R.string.library_move)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
fun ConfirmDialog(title: String, message: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
