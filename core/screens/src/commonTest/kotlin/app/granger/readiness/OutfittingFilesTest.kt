package app.granger.readiness

import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.Integrity
import app.granger.core.downloads.ItemKind
import app.granger.core.library.Pack
import app.granger.core.library.PackStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Plan I8 G14: Outfitting's By source rows on the iPhone, as Android's ReadinessViewModel makes them. */
class OutfittingFilesTest {
    private fun record(id: String, kind: ItemKind, size: Long, url: String, group: String? = null, verifiedAt: Long? = null) = DownloadRecord(
        itemId = id, hash = "h-$id", kind = kind, title = "Title $id", urls = listOf(url), sizeBytes = size, filePath = "/files/$id",
        snapshotDate = "2026-11-01", groupId = group, wifiOnly = false, state = DownloadState.INSTALLED, verifiedAt = verifiedAt,
        createdAt = 0, updatedAt = 0,
    )

    private val pack = record("knots", ItemKind.PACK, 15_000_000, "https://download.kiwix.org/zim/knots.zim")
    private val vectors = record("knots.vectors", ItemKind.VECTORS, 2_000_000, "https://granger.example/knots.gvec")
    private val chapter1 = record("alice-1", ItemKind.AUDIO, 30_000_000, "https://archive.org/download/alice/1.mp3", group = "media:archive:alice")
    private val chapter2 = record("alice-2", ItemKind.AUDIO, 40_000_000, "https://archive.org/download/alice/2.mp3", group = "media:archive:alice")
    private val onDisk = Pack(
        id = "u-knots", filePath = "/files/knots", title = "Knots", description = "", language = "eng", date = "2026-11-01",
        sizeBytes = 15_000_000, hasFulltextIndex = true, status = PackStatus.OK, addedAt = 0, name = "knots",
    )
    private val byHand = onDisk.copy(id = "u-mine", filePath = "/files/mine.zim", title = "Mine", sizeBytes = 5_000)

    @Test fun aDownloadIsOneRowWithItsVectorsAndAMediaItemIsOne() {
        val rows = OutfittingFiles.rows(listOf(pack, vectors, chapter1, chapter2), listOf(onDisk, byHand), null) { Integrity.SIZE_OK }
        val knots = rows.single { it.key == OutfittingFiles.keyOf(pack) }
        assertEquals("Knots", knots.title)
        assertEquals(17_000_000, knots.sizeBytes, "the pack and its vectors")
        assertEquals(Source.KIWIX, knots.source)
        assertEquals(FileCheck.SIZE_OK, knots.status)
        assertTrue(knots.canVerify)
        assertFalse(knots.canRepair)
        val alice = rows.single { it.key == OutfittingFiles.GROUP + "media:archive:alice" }
        assertEquals(70_000_000, alice.sizeBytes)
        assertEquals(Source.ARCHIVE_ORG, alice.source)
        val mine = rows.single { it.key == "pack:u-mine" }
        assertEquals(FileCheck.NOT_FROM_CATALOG, mine.status)
        assertFalse(mine.canVerify || mine.canRepair)
        assertEquals(3, rows.size, "no row of its own for the vectors")
    }

    @Test fun theWorstFileDecidesAndDownloadAgainFetchesOnlyWhatIsWrong() {
        val missingVectors: (DownloadRecord) -> Integrity = { if (it.kind == ItemKind.VECTORS || it == chapter2) Integrity.MISSING else Integrity.SIZE_OK }
        val rows = OutfittingFiles.rows(listOf(pack, vectors, chapter1, chapter2), listOf(onDisk), null, quick = missingVectors)
        val knots = rows.single { it.key == OutfittingFiles.keyOf(pack) }
        assertEquals(FileCheck.MISSING, knots.status)
        assertTrue(knots.canRepair)
        val all = listOf(pack, vectors, chapter1, chapter2)
        assertEquals(listOf(vectors), OutfittingFiles.toRepair(knots.key, all, emptyMap(), missingVectors))
        assertEquals(listOf(chapter2), OutfittingFiles.toRepair(OutfittingFiles.GROUP + "media:archive:alice", all, emptyMap(), missingVectors))
        // A full check that found the pack corrupted, and a row being checked can't be checked again.
        val checked = OutfittingFiles.rows(all, listOf(onDisk), null, mapOf(OutfittingFiles.keyOf(pack) to Integrity.CORRUPTED), setOf(knots.key)) { Integrity.SIZE_OK }
        val corrupted = checked.single { it.key == knots.key }
        assertEquals(FileCheck.CORRUPTED, corrupted.status)
        assertFalse(corrupted.canVerify)
        assertTrue(corrupted.canRepair)
    }
}
