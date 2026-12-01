package app.granger.readiness

import app.granger.core.catalog.Catalog
import app.granger.core.downloads.Companions
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.Integrity
import app.granger.core.downloads.ItemKind
import app.granger.core.downloads.isCompanion
import app.granger.core.library.Pack
import app.granger.core.library.PackStatus

/** A file's state in Outfitting's By source list, as Android's `CheckStatus`. */
enum class FileCheck { VERIFIED, SIZE_OK, INCOMPLETE, CORRUPTED, MISSING, DAMAGED, NOT_FROM_CATALOG }

/**
 * One row under a source in Outfitting's By source (Plan I8 G14, Android's `CheckRow`): a download with its search vectors
 * and other companions, a book or album's files together, or a pack added by hand.
 */
data class OutfittingFile(
    val key: String,
    val title: String,
    val snapshotDate: String,
    /** Its files' sizes together, companions included. */
    val sizeBytes: Long,
    val status: FileCheck,
    /** When every file was last checked in full; null when one hasn't been. */
    val verifiedAt: Long?,
    val canVerify: Boolean,
    val canRepair: Boolean,
    val source: Source,
)

/**
 * The files Outfitting lists by source, worked out as Android's `ReadinessViewModel` does (Plan H4): companions are part
 * of their item's row, a media group's files are one row, and a pack the ledger doesn't know is "added by hand". Shared
 * for the iPhone (Plan I8 G14); [quick] is the size check, [results] the full checks made this session by key ([keyOf]
 * of a file), [checking] the rows being checked now.
 */
object OutfittingFiles {
    const val GROUP = "group:"

    val REPAIRABLE = setOf(FileCheck.INCOMPLETE, FileCheck.CORRUPTED, FileCheck.DAMAGED, FileCheck.MISSING)
    private val WORST_FIRST = listOf(FileCheck.CORRUPTED, FileCheck.MISSING, FileCheck.INCOMPLETE, FileCheck.SIZE_OK)

    fun keyOf(record: DownloadRecord) = "${record.itemId}@${record.hash}"

    fun rows(
        records: List<DownloadRecord>,
        packs: List<Pack>,
        catalog: Catalog?,
        results: Map<String, Integrity> = emptyMap(),
        checking: Set<String> = emptySet(),
        quick: (DownloadRecord) -> Integrity = Integrity::quick,
    ): List<OutfittingFile> {
        val all = records.filter { it.state == DownloadState.INSTALLED }
        val (grouped, installed) = all.filter { !it.kind.isCompanion }.partition { it.kind == ItemKind.AUDIO && it.groupId != null }
        fun status(r: DownloadRecord): FileCheck {
            val live = quick(r)
            return if (live == Integrity.MISSING || live == Integrity.INCOMPLETE) live.check() else (results[keyOf(r)] ?: live).check()
        }
        val packByPath = packs.associateBy { it.filePath }
        val rows = installed.map { record ->
            val key = keyOf(record)
            val pack = packByPath[record.filePath]
            val live = quick(record)
            val own = when {
                live == Integrity.MISSING || live == Integrity.INCOMPLETE -> live.check()
                results[key] == Integrity.CORRUPTED -> FileCheck.CORRUPTED
                pack?.status == PackStatus.CORRUPT -> FileCheck.DAMAGED
                else -> (results[key] ?: live).check()
            }
            val vectors = companionsOf(record, all)
            val statuses = listOf(own) + vectors.map(::status)
            val worst = if (own == FileCheck.DAMAGED) own else WORST_FIRST.firstOrNull { it in statuses } ?: own
            val files = listOf(record) + vectors
            OutfittingFile(
                key = key, title = pack?.title ?: record.title, snapshotDate = record.snapshotDate,
                sizeBytes = files.sumOf { it.sizeBytes }, status = worst,
                verifiedAt = if (files.all { it.verifiedAt != null }) files.minOf { it.verifiedAt!! } else null,
                canVerify = worst != FileCheck.MISSING && key !in checking, canRepair = worst in REPAIRABLE,
                source = ReadinessModel.sourceOf(record),
            )
        }
        val media = grouped.groupBy { it.groupId!! }.map { (group, files) ->
            val key = GROUP + group
            val statuses = files.map(::status)
            val worst = WORST_FIRST.firstOrNull { it in statuses } ?: FileCheck.VERIFIED
            OutfittingFile(
                key = key, title = files.first().title, snapshotDate = "", sizeBytes = files.sumOf { it.sizeBytes }, status = worst,
                verifiedAt = if (files.all { it.verifiedAt != null }) files.minOf { it.verifiedAt!! } else null,
                canVerify = statuses.any { it != FileCheck.MISSING } && key !in checking, canRepair = worst in REPAIRABLE,
                source = ReadinessModel.sourceOf(files.first()),
            )
        }
        val recorded = all.mapTo(HashSet()) { it.filePath }
        val byHand = packs.filter { it.filePath !in recorded }.map { pack ->
            OutfittingFile(
                key = "pack:${pack.id}", title = pack.title, snapshotDate = pack.date, sizeBytes = pack.sizeBytes,
                status = when (pack.status) {
                    PackStatus.OK -> FileCheck.NOT_FROM_CATALOG
                    PackStatus.MISSING -> FileCheck.MISSING
                    PackStatus.CORRUPT -> FileCheck.DAMAGED
                },
                verifiedAt = null, canVerify = false, canRepair = false, source = ReadinessModel.sourceOf(pack, catalog),
            )
        }
        return rows + byHand + media
    }

    /** The installed files a row stands for: one with its companions, or every file of a media group. */
    fun filesOf(key: String, records: List<DownloadRecord>): List<DownloadRecord> {
        val installed = records.filter { it.state == DownloadState.INSTALLED }
        if (key.startsWith(GROUP)) return installed.filter { it.groupId == key.removePrefix(GROUP) }
        val record = installed.firstOrNull { keyOf(it) == key } ?: return emptyList()
        return listOf(record) + companionsOf(record, installed)
    }

    /**
     * What Download again fetches for a row: the whole file for a one-file row, else only the files that the size check or
     * this session's full check found wrong.
     */
    fun toRepair(key: String, records: List<DownloadRecord>, results: Map<String, Integrity>, quick: (DownloadRecord) -> Integrity = Integrity::quick): List<DownloadRecord> {
        val files = filesOf(key, records)
        if (files.size <= 1) return files
        return files.filter { r -> results[keyOf(r)] == Integrity.CORRUPTED || quick(r).let { it == Integrity.MISSING || it == Integrity.INCOMPLETE } }
    }

    private fun companionsOf(record: DownloadRecord, installed: List<DownloadRecord>): List<DownloadRecord> =
        if (record.kind != ItemKind.PACK && record.kind != ItemKind.BOOK) emptyList()
        else installed.filter { it.kind.isCompanion && Companions.parentOf(it.itemId) == record.itemId }

    private fun Integrity.check(): FileCheck = when (this) {
        Integrity.VERIFIED -> FileCheck.VERIFIED
        Integrity.SIZE_OK -> FileCheck.SIZE_OK
        Integrity.INCOMPLETE -> FileCheck.INCOMPLETE
        Integrity.CORRUPTED -> FileCheck.CORRUPTED
        Integrity.MISSING -> FileCheck.MISSING
    }
}
