package app.granger.core.catalog

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CatalogRefreshTest {
    private val hour = 60 * 60 * 1000L

    @Test
    fun theFirstChanceAfterStartAsks() {
        assertTrue(CatalogRefresh().due(now = 100 * hour, canFetch = true, fetchedAt = 99 * hour))
    }

    @Test
    fun nothingIsAskedWhileThePhoneMayNotFetch() {
        val r = CatalogRefresh()
        assertFalse(r.due(now = 0, canFetch = false, fetchedAt = null))
        // Local only off later: that's the first chance.
        assertTrue(r.due(now = hour, canFetch = true, fetchedAt = null))
    }

    @Test
    fun aFreshCatalogIsNotAskedForAgain() {
        val r = CatalogRefresh()
        assertTrue(r.due(now = 0, canFetch = true, fetchedAt = 0))
        assertFalse(r.due(now = 2 * hour, canFetch = true, fetchedAt = 0))
        assertFalse(r.due(now = 11 * hour, canFetch = true, fetchedAt = 0))
        assertTrue(r.due(now = 12 * hour, canFetch = true, fetchedAt = 0))
    }

    @Test
    fun aFailedTryWaitsAnHourNotEveryResume() {
        val r = CatalogRefresh()
        assertTrue(r.due(now = 50 * hour, canFetch = true, fetchedAt = 0))
        // The fetch failed: fetchedAt is still old.
        assertFalse(r.due(now = 50 * hour + 1, canFetch = true, fetchedAt = 0))
        assertFalse(r.due(now = 50 * hour + hour - 1, canFetch = true, fetchedAt = 0))
        assertTrue(r.due(now = 51 * hour, canFetch = true, fetchedAt = 0))
    }
}
