package app.granger.sources

import app.granger.UiText
import app.granger.core.catalog.BookEntry
import app.granger.core.catalog.CatalogItem
import app.granger.core.catalog.ModelEntry
import app.granger.core.catalog.ModelRole
import app.granger.core.catalog.PackEntry
import app.granger.core.catalog.VoiceEntry
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.isActive
import app.granger.core.library.Book
import app.granger.core.library.BookOrigin
import app.granger.core.library.Pack
import app.granger.core.library.PackStatus

sealed interface ItemStatus {
    data object NotInstalled : ItemStatus
    /** [lastError] is why the previous attempt stopped, when this is a retry. */
    data class Queued(val wifiOnly: Boolean, val lastError: String? = null) : ItemStatus
    data class Downloading(val fraction: Float) : ItemStatus
    /**
     * [reason] is the downloader's own, stored in downloads.db as English text (a stored error code is L2's); null when
     * it gave none, which reads "Download failed".
     */
    data class Failed(val reason: String?) : ItemStatus
    data object Installed : ItemStatus
    data object UpdateAvailable : ItemStatus

    /** A book or album with [done] of its [total] files in and none downloading (cancelled part-way): "Get the rest". */
    data class Partial(val done: Int, val total: Int) : ItemStatus

    /**
     * An archive.org audio item got from the other audio view: one item is one download, so it's on the [shelf]
     * (Music or Audiobooks) it was got for. It offers Open (there), never Get or Remove here. [ready] is false until its
     * first audio file is in: there is no album or book to open before that.
     */
    data class InLibrary(val shelf: LibraryShelf, val ready: Boolean = true) : ItemStatus

    /** A model this phone doesn't have the memory to run (spec "Device tiers"). */
    data object NeedsMoreMemory : ItemStatus
}

/** The two audio shelves an archive.org item can be in: [ItemStatus.InLibrary]. */
enum class LibraryShelf { MUSIC, AUDIOBOOKS }

/**
 * [item]'s status from its download [records] and the library's [packs]; [canRun] says whether this phone can run a
 * model of a role (Android: `DeviceTier.canRun`), else the model is [ItemStatus.NeedsMoreMemory]. [books] is the shelf:
 * a Granger book copied into `books/granger/` by hand has no download record, so its shelf entry answers (GRA-127).
 */
fun statusOf(
    item: CatalogItem,
    records: List<DownloadRecord>,
    packs: List<Pack>,
    canRun: (ModelRole) -> Boolean,
    books: List<Book> = emptyList(),
): ItemStatus {
    val versions = records.filter { it.itemId == item.id }
    versions.firstOrNull { it.isActive }?.let { active ->
        return when (active.state) {
            DownloadState.QUEUED -> ItemStatus.Queued(active.wifiOnly, active.error)
            DownloadState.RUNNING ->
                ItemStatus.Downloading(if (active.sizeBytes > 0) active.bytesDone.toFloat() / active.sizeBytes else 0f)
            else -> ItemStatus.Failed(active.error)
        }
    }
    if (versions.isEmpty() && item is BookEntry) {
        books.firstOrNull { it.isKept && it.sourceRef == item.id }?.let { book ->
            // The shelf keeps no checksum; a file of another size is another version.
            return if (book.sizeBytes == item.sizeBytes) ItemStatus.Installed else ItemStatus.UpdateAvailable
        }
    }
    val currentInstalled = when (item) {
        is PackEntry -> versions.any { it.hash == item.sha256 } ||
            packs.any { it.id == item.zimUuid && it.status != PackStatus.MISSING }
        is BookEntry, is ModelEntry, is VoiceEntry -> versions.any { it.hash == item.sha256 }
    }
    return when {
        currentInstalled -> ItemStatus.Installed
        versions.isNotEmpty() -> ItemStatus.UpdateAvailable
        item is ModelEntry && !canRun(item.role) -> ItemStatus.NeedsMoreMemory
        else -> ItemStatus.NotInstalled
    }
}

/** A readable Granger book on the shelf. One opened with Read now but not kept is there too, hidden, and doesn't count. */
private val Book.isKept: Boolean get() = origin == BookOrigin.GRANGER && status == PackStatus.OK && !hidden

/** The library pack an entry is installed as: its exact ZIM, or the file an older version was saved to. */
fun installedPackId(entry: PackEntry, records: List<DownloadRecord>, packs: List<Pack>): String? =
    packs.firstOrNull { it.id == entry.zimUuid }?.id
        ?: records.filter { it.itemId == entry.id && it.state == DownloadState.INSTALLED }
            .firstNotNullOfOrNull { record -> packs.firstOrNull { it.filePath == record.filePath }?.id }

/** A failed download's line: the downloader's own reason, else "Download failed". */
fun failedText(status: ItemStatus.Failed): UiText = status.reason?.let { UiText.Raw(it) } ?: UiText.Res("sources_download_failed")

/** Where an item got from the other audio view is: "In your Music", "In your Audiobooks". */
fun inLibraryText(status: ItemStatus.InLibrary): UiText = when (status.shelf) {
    LibraryShelf.MUSIC -> UiText.Res("sources_in_your_music")
    LibraryShelf.AUDIOBOOKS -> UiText.Res("sources_in_your_audiobooks")
}
