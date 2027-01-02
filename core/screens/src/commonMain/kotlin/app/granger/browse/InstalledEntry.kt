package app.granger.browse

import app.granger.core.catalog.Catalog
import app.granger.core.catalog.PackEntry
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.ItemKind
import app.granger.core.library.Pack

/**
 * The catalog's entry for the installed [pack] (Plan U3b Decision 8's match): by its ZIM's UUID, else by the installed
 * download's file. Null with no catalog, or for a pack copied onto the phone.
 */
fun installedEntry(pack: Pack, catalog: Catalog?, records: List<DownloadRecord>): PackEntry? = catalog?.packs?.let { packs ->
    packs.firstOrNull { it.zimUuid == pack.id }
        ?: records.firstOrNull { it.state == DownloadState.INSTALLED && it.kind == ItemKind.PACK && it.filePath == pack.filePath }
            ?.let { record -> packs.firstOrNull { it.id == record.itemId } }
}
