package app.granger.library

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.granger.R

/** The tag on a collection row's menu button. */
fun collectionMenuTag(collectionId: String): String = "collectionMenu:$collectionId"

/**
 * The overflow at the end of a row for a collection the user made (GRA-242): Delete, then a confirmation. Also the
 * Music screen's top-bar menu. [name] is what a screen reader hears it belongs to.
 */
@Composable
internal fun CollectionRowMenu(collectionId: String, name: String, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    if (confirming) {
        ConfirmDialog(
            title = stringResource(R.string.library_delete_collection_title),
            message = stringResource(R.string.library_delete_own_collection_body),
            confirm = stringResource(R.string.common_delete),
            onConfirm = onDelete,
            onDismiss = { confirming = false },
        )
    }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag(collectionMenuTag(collectionId))) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.library_collection_options, name))
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.common_delete)) }, onClick = { open = false; confirming = true })
        }
    }
}
