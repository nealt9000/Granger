package app.granger.sources

import app.granger.core.catalog.BookEntry
import app.granger.core.catalog.Catalog
import app.granger.core.catalog.PackEntry
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.ItemKind
import app.granger.core.downloads.QueuePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What has an update, what fits, and when to say so (GRA-243). */
class PackUpdatesTest {
    private val old = "0".repeat(64)
    private val new = "1".repeat(64)

    private fun entry(id: String, size: Long, sha: String = new) = PackEntry(
        id = id, title = id, category = "wikipedia", language = "eng", sizeBytes = size, sha256 = sha,
        urls = listOf("https://example.org/$id.zim"), snapshotDate = "2026-12-01", license = "CC-BY-SA", hasFulltextIndex = true,
        zimUuid = "u-$id", zimName = id,
    )

    private fun record(itemId: String, hash: String, size: Long, state: DownloadState = DownloadState.INSTALLED, root: String = "/internal") =
        DownloadRecord(
            itemId = itemId, hash = hash, kind = ItemKind.PACK, title = itemId, urls = emptyList(), sizeBytes = size,
            filePath = "$root/packs/${itemId}_$hash.zim", snapshotDate = "", wifiOnly = true, state = state, createdAt = 0, updatedAt = 0,
        )

    private fun catalog(vararg packs: PackEntry) = Catalog(formatVersion = 1, generatedAt = "2026-12-01T00:00:00Z", packs = packs.toList())

    private val roots = listOf("/internal", "/card")

    @Test fun onlyWhatIsOnThePhoneWithANewerVersionSmallestFirst() {
        val catalog = catalog(entry("big", 900), entry("small", 100), entry("current", 50), entry("never", 10), entry("coming", 20), entry("out", 30))
        val records = listOf(
            record("big", old, 800),
            record("small", old, 90, root = "/card"),
            record("current", new, 50),
            record("coming", old, 15), record("coming", new, 20, DownloadState.QUEUED),
            record("out", old, 25, root = "/gone"),
        )
        val updates = PackUpdates.of(catalog, records, emptyList(), emptyList(), roots)
        assertEquals(listOf("small", "big"), updates.map { it.item.id })
        assertEquals(listOf("/card", "/internal"), updates.map { it.volumeRoot })
        assertEquals(listOf(90L, 800L), updates.map { it.oldBytes })
        assertTrue(PackUpdates.of(null, records, emptyList(), emptyList(), roots).isEmpty())
    }

    @Test fun aBookCopiedInByHandGoesToTheChosenVolume() {
        val book = BookEntry(
            id = "b", title = "B", category = "fiction", language = "eng", sizeBytes = 100, sha256 = new,
            urls = listOf("https://example.org/b.epub"), releaseDate = "2026-12-01", license = "PD", collection = "c",
        )
        val catalog = Catalog(formatVersion = 1, generatedAt = "2026-12-01T00:00:00Z", books = listOf(book))
        assertTrue(PackUpdates.of(catalog, emptyList(), emptyList(), emptyList(), roots, "/card").isEmpty(), "not on the shelf")
        val update = PackUpdates.of(catalog, listOf(record("b", old, 90, root = "/card")), emptyList(), emptyList(), roots).single()
        assertEquals("/card", update.volumeRoot)
    }

    @Test fun spaceIsCheckedStepByStepAndWhatDoesNotFitIsSkipped() {
        val catalog = catalog(entry("a", 1_000), entry("b", 1_500), entry("huge", 10_000))
        val records = listOf(record("a", old, 900), record("b", old, 1_400), record("huge", old, 9_000))
        val updates = PackUpdates.of(catalog, records, emptyList(), emptyList(), listOf("/internal"))
        // Room for a (1,000) now; b (1,500) only once a's old 900 are gone. All at once (2,500) would not fit.
        val plan = PackUpdates.plan(updates, records) { QueuePolicy.RESERVE_BYTES + 1_600 }
        assertEquals(listOf("a", "b"), plan.fits.map { it.spec.itemId })
        val skipped = plan.skipped.single()
        assertEquals("huge", skipped.request.spec.itemId)
        // After a and b: 1,600 - 1,000 + 900 - 1,500 + 1,400 = 1,400 free for 10,000.
        assertEquals(8_600, skipped.neededBytes)
    }

    @Test fun whatIsAlreadyQueuedIsCountedFirst() {
        val catalog = catalog(entry("a", 1_000))
        val records = listOf(record("a", old, 900), record("other", new, 700, DownloadState.QUEUED))
        val updates = PackUpdates.of(catalog, records, emptyList(), emptyList(), listOf("/internal"))
        val plan = PackUpdates.plan(updates, records) { QueuePolicy.RESERVE_BYTES + 1_500 }
        assertTrue(plan.fits.isEmpty())
        assertEquals(200, plan.skipped.single().neededBytes)
    }

    @Test fun announcedAtMostWeeklyAndOnlyWhenSomethingIsNew() {
        val week = PackUpdates.ANNOUNCE_EVERY_MILLIS
        val one = PackUpdates.of(catalog(entry("a", 100)), listOf(record("a", old, 90)), emptyList(), emptyList(), roots)
        assertTrue(PackUpdates.shouldAnnounce(one, emptySet(), 0, 1_000), "the first time")
        assertFalse(PackUpdates.shouldAnnounce(emptyList(), emptySet(), 0, 1_000), "nothing to say")
        val said = one.map { it.key }.toSet()
        assertFalse(PackUpdates.shouldAnnounce(one, said, 1_000, 1_000 + 3 * week), "nothing new")
        val newer = PackUpdates.of(catalog(entry("a", 100, "2".repeat(64))), listOf(record("a", old, 90)), emptyList(), emptyList(), roots)
        assertFalse(PackUpdates.shouldAnnounce(newer, said, 1_000, 1_000 + week - 1), "new, but within the week")
        assertTrue(PackUpdates.shouldAnnounce(newer, said, 1_000, 1_000 + week))
        assertTrue(PackUpdates.shouldAnnounce(newer, said, 5_000, 1_000), "a clock set back doesn't silence it")
        assertFalse(PackUpdates.showCard(one, said), "closed on these")
        assertTrue(PackUpdates.showCard(newer, said), "something newer brings it back")
        assertFalse(PackUpdates.showCard(emptyList(), emptySet()))
    }
}
