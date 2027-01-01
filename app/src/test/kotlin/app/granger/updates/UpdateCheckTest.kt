package app.granger.updates

import app.granger.FakeCatalogSource
import app.granger.core.catalog.PackEntry
import app.granger.sources.PackUpdate
import app.granger.sources.PackUpdates
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The daily check (GRA-243): when the catalog is asked for, and when a notice is posted. */
class UpdateCheckTest {
    private fun update(id: String, sha: String = "1".repeat(64)) = PackUpdate(
        PackEntry(
            id = id, title = id, category = "wikipedia", language = "eng", sizeBytes = 10, sha256 = sha,
            urls = listOf("https://example.org/$id.zim"), snapshotDate = "2026-12-01", license = "CC-BY-SA", hasFulltextIndex = true,
            zimUuid = "u-$id", zimName = id,
        ),
        "/internal", 10, 5,
    )

    private val catalog = FakeCatalogSource()
    private val prefs = MemoryUpdatePrefs()
    private var online = true
    private var allowed = true
    private var waiting = listOf(update("a"))
    private var now = 1_000_000_000_000
    private val notices = mutableListOf<List<String>>()
    private var cleared = 0

    private suspend fun check() = UpdateCheck(
        { online }, catalog, { waiting }, prefs, { allowed }, { list -> notices += list.map { it.item.id } }, { cleared++ }, { now },
    ).run()

    @Test fun nothingIsAskedForWhenItMayNotBe() = runTest {
        online = false
        check()
        assertEquals(0, catalog.refreshes)
        assertEquals(emptyList<List<String>>(), notices)
    }

    @Test fun saysOnceAndNotAgainWithinAWeek() = runTest {
        check()
        check()
        waiting = waiting + update("b")
        now += PackUpdates.ANNOUNCE_EVERY_MILLIS - 1
        check()
        assertEquals(listOf(listOf("a")), notices)
        now += 1
        check()
        assertEquals(listOf(listOf("a"), listOf("a", "b")), notices)
        assertEquals(4, catalog.refreshes)
    }

    @Test fun switchedOffOrNotAllowedStaysQuietAndRemembersNothing() = runTest {
        prefs.tell = false
        check()
        prefs.tell = true
        allowed = false
        check()
        assertEquals(emptyList<List<String>>(), notices)
        assertEquals(0L, prefs.announcedAt)
    }

    @Test fun anOldNoticeGoesWhenNothingIsLeft() = runTest {
        waiting = emptyList()
        check()
        assertEquals(1, cleared)
    }
}
