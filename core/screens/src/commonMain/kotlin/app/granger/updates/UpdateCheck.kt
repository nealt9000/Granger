package app.granger.updates

import app.granger.core.catalog.CatalogSource
import app.granger.screens.nowMillis
import app.granger.sources.PackUpdate
import app.granger.sources.PackUpdates

/** The daily look for newer versions: ask for the catalog, then say so if it's time to. */
class UpdateCheck(
    /** Online, and the privacy line accepted: otherwise nothing is asked for. */
    private val mayFetch: () -> Boolean,
    private val catalog: CatalogSource,
    private val available: suspend () -> List<PackUpdate>,
    private val prefs: UpdatePrefs,
    /** The phone lets Granger notify. */
    private val mayNotify: () -> Boolean,
    private val notify: (List<PackUpdate>) -> Unit,
    /** Takes away a notice that no longer holds. */
    private val clear: () -> Unit,
    private val clock: () -> Long = ::nowMillis,
) {
    suspend fun run() {
        if (!mayFetch()) return
        catalog.load()
        catalog.refresh()
        val updates = available()
        if (updates.isEmpty()) return clear()
        if (!prefs.tell || !mayNotify()) return
        val now = clock()
        if (!PackUpdates.shouldAnnounce(updates, prefs.announced, prefs.announcedAt, now)) return
        notify(updates)
        prefs.announced = updates.mapTo(HashSet()) { it.key }
        prefs.announcedAt = now
    }
}
