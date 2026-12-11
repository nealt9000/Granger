package app.granger.core.catalog

/**
 * When the phone asks for a newer catalog by itself: on the first chance after the app starts, then again once the
 * catalog is [maxAgeMs] old (Android calls [due] on start and resume; the iPhone fetches on each launch). A chance is
 * one where the phone may fetch: online, Local only off and the privacy line seen. Before that nothing is asked, so a
 * phone that never goes online never tries. A failed try counts as a try: the next comes after [retryMs], not at every
 * resume.
 */
class CatalogRefresh(
    private val maxAgeMs: Long = 12 * HOUR,
    private val retryMs: Long = HOUR,
) {
    private var lastTry: Long? = null

    /** True when a refresh should start now; it is then counted as started. */
    fun due(now: Long, canFetch: Boolean, fetchedAt: Long?): Boolean {
        if (!canFetch) return false
        val tried = lastTry
        val wanted = when {
            tried == null -> true
            now - tried < retryMs -> false
            else -> fetchedAt == null || now - fetchedAt >= maxAgeMs
        }
        if (wanted) lastTry = now
        return wanted
    }

    private companion object {
        const val HOUR = 60 * 60 * 1000L
    }
}
