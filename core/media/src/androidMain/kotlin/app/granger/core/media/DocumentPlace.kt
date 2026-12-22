package app.granger.core.media

import android.net.Uri
import android.provider.DocumentsContract

private const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"

/** The [StoragePlace] of a folder the system picker returned; null for a whole volume, or a folder not on the phone's storage. */
fun pickedPlace(treeUri: String): String? {
    val uri = Uri.parse(treeUri)
    val id = try {
        DocumentsContract.getTreeDocumentId(uri)
    } catch (e: IllegalArgumentException) {
        return null
    }
    return documentPlace(uri, id)?.takeIf { StoragePlace.path(it).isNotEmpty() }
}

/** The [StoragePlace] of the folder [documentId] in [treeUri]'s provider; null when that isn't the phone's own storage. */
internal fun documentPlace(treeUri: Uri, documentId: String): String? {
    if (treeUri.authority != EXTERNAL_STORAGE || ':' !in documentId) return null
    val volume = documentId.substringBefore(':')
    val path = documentId.substringAfter(':')
    // The picker's "Documents" shortcut has a root of its own over the main storage's Documents folder.
    return if (volume == "home") StoragePlace.of("primary", "Documents/$path") else StoragePlace.of(volume, path)
}
