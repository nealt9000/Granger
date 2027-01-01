package app.granger.sources

import app.granger.core.catalog.Catalog
import app.granger.core.catalog.CatalogItem
import app.granger.core.catalog.PackEntry
import app.granger.core.catalog.downloadBytes
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.Files
import app.granger.core.downloads.Companions
import app.granger.core.downloads.UpdatePlan
import app.granger.core.downloads.UpdateRequest
import app.granger.core.downloads.downloadSpecOf
import app.granger.core.downloads.planUpdates
import app.granger.core.library.Book
import app.granger.core.library.Pack

/**
 * Something on the phone with a newer version in the catalog (GRA-243). [newBytes] is what the update downloads (the
 * file and what follows it); [oldBytes] is what it frees once it's in.
 */
data class PackUpdate(val item: CatalogItem, val volumeRoot: String, val newBytes: Long, val oldBytes: Long) {
    /** This version of this item: what was announced, and what the card was closed on. */
    val key: String get() = "${item.id}@${item.sha256}"

    fun request(): UpdateRequest = UpdateRequest(downloadSpecOf(item), volumeRoot, newBytes, oldBytes)
}

/** Which of what the user has can be updated, and when to say so. Shared by both phones. */
object PackUpdates {
    /** A notification at most this often, and only when something is new since the last one. */
    const val ANNOUNCE_EVERY_MILLIS = 7L * 24 * 60 * 60 * 1000

    /**
     * Every [ItemStatus.UpdateAvailable] item, from all sources, smallest first: never one the user doesn't have, never
     * one already queued. Each stays on the volume its old version is on; one whose volume isn't in [volumeRoots] (a
     * card that's out) is left off. [preferredRoot] takes a book copied in by hand from somewhere else.
     */
    fun of(
        catalog: Catalog?,
        records: List<DownloadRecord>,
        packs: List<Pack>,
        books: List<Book>,
        volumeRoots: List<String>,
        preferredRoot: String? = null,
    ): List<PackUpdate> {
        if (catalog == null || volumeRoots.isEmpty()) return emptyList()
        val roots = volumeRoots.map { it.trimEnd('/') }
        val fallback = preferredRoot?.trimEnd('/')?.takeIf { it in roots } ?: roots.first()
        fun rootOf(path: String) = roots.firstOrNull { path.startsWith(it + Files.SEP) }
        val byItem = records.groupBy { Companions.parentOf(it.itemId) ?: it.itemId }
        val bookRefs = books.mapNotNullTo(HashSet()) { it.sourceRef }
        return catalog.items.distinctBy { it.id }.mapNotNull { item ->
            // Only what has a record or is on the shelf can be out of date; the rest needn't be asked about.
            if (item.id !in byItem && item.id !in bookRefs) return@mapNotNull null
            if (statusOf(item, records, packs, { true }, books) != ItemStatus.UpdateAvailable) return@mapNotNull null
            val installed = byItem[item.id].orEmpty().filter { it.state == DownloadState.INSTALLED }
            val own = installed.filter { it.itemId == item.id }
            val root = if (own.isEmpty()) {
                books.firstOrNull { it.sourceRef == item.id }?.let { rootOf(it.filePath) } ?: fallback
            } else {
                rootOf(own.first().filePath) ?: return@mapNotNull null
            }
            PackUpdate(item, root, item.downloadBytes, installed.distinctBy { it.filePath }.sumOf { it.sizeBytes })
        }.sortedBy { it.newBytes }
    }

    /** What of [updates] fits now, and what doesn't: [freeBytes] per volume, less what [records] already has coming. */
    fun plan(updates: List<PackUpdate>, records: List<DownloadRecord>, freeBytes: (volumeRoot: String) -> Long): UpdatePlan =
        planUpdates(updates.map { it.request() }) { root ->
            freeBytes(root) - records
                .filter { it.state != DownloadState.INSTALLED && it.filePath.startsWith(root + Files.SEP) }
                .sumOf { it.sizeBytes - it.bytesDone }
        }

    /** Whether every one is a pack: "4 packs have updates", else "4 updates". */
    fun allPacks(updates: List<PackUpdate>): Boolean = updates.all { it.item is PackEntry }

    /** Whether to notify: something not in the last notice ([announced], sent at [announcedAt]), and a week since. */
    fun shouldAnnounce(updates: List<PackUpdate>, announced: Set<String>, announcedAt: Long, now: Long): Boolean {
        if (updates.all { it.key in announced }) return false
        // A clock set back counts as long enough, rather than silencing updates until it catches up.
        return announcedAt == 0L || now < announcedAt || now - announcedAt >= ANNOUNCE_EVERY_MILLIS
    }

    /** Whether Home's card shows: closed, it stays away until something newer arrives. */
    fun showCard(updates: List<PackUpdate>, dismissed: Set<String>): Boolean = updates.any { it.key !in dismissed }
}
