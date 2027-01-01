package app.granger.online

import app.granger.core.catalog.PackEntry
import app.granger.core.catalog.RoomCoverage
import app.granger.core.catalog.RoomHeld
import app.granger.core.library.KeptArticle
import app.granger.core.library.QidArticle
import app.granger.core.online.OnlineWikipediaArchive
import app.granger.explore.Subject
import app.granger.library.LibraryShelves
import kotlin.math.roundToInt

// Plan I4 Task 2: the offers both phones make (keep a room, get a pack, what it would take) and what Outfitting works
// on. The sheets and screens that show them stay per phone.

/** What keeping a room would take (Plan O2 Task 6): its online articles not yet kept, about how much, and a pack that covers it. */
data class RoomOffer(
    val articles: List<Pair<String, String>>, val estimateBytes: Long, val pack: PackOffer?,
    /** A room's packs and how much of it each holds (GRA-223); null for a whole subject, or without the catalog's figures. */
    val share: RoomShare? = null,
    /** When [articles] is empty: how many best-known articles there are, all on the phone already (GRA-241). */
    val onPhone: Int = 0,
)

/** A Kiwix pack whose subject covers the room, offered first (builder's call 6). */
data class PackOffer(val id: String, val title: String, val sizeBytes: Long)

/** The catalog packs an offer by subject may name: Keep this room's, and Ready offline's suggestions. */
object SubjectPacks {
    /**
     * [packs] on [subjectId] in the first of the library's [languages] (main first) that has any: never one in a language
     * the library isn't in (a pack in many counts), nor a sample.
     */
    fun on(packs: List<PackEntry>, subjectId: String, languages: List<String>): List<PackEntry> {
        val onSubject = packs.filter { !it.sample && Subject.ofDomain(it.domain)?.id == subjectId }
        return languages.firstNotNullOfOrNull { lang -> onSubject.filter { LibraryShelves.inLanguages(it, listOf(lang)) }.ifEmpty { null } }.orEmpty()
    }

    /** The smallest of [on] for each subject that has one, with its subject id. */
    fun smallestEach(packs: List<PackEntry>, languages: List<String>): List<Pair<PackOffer, String>> = Subject.entries.mapNotNull { subject ->
        on(packs, subject.id, languages).minByOrNull { it.sizeBytes }?.let { PackOffer(it.id, it.title, it.sizeBytes) to subject.id }
    }
}

/** A room's offer, worked out (pure, for tests). */
object RoomOffers {
    /**
     * About what keeping one article takes: its page, and its pictures under Save pictures. Measured on the Pixel
     * (2026-11-19, 27 kept articles): 1.9 MB a mean with pictures; the prepared page alone about a quarter of a megabyte.
     */
    const val EACH_WITH_PICTURES = 1_900_000L
    const val EACH_TEXT = 250_000L

    /**
     * The room's [ranked] articles as [build] takes them. A "mini" pack ([openings]: its id and language) has only an
     * article's opening, so one with no whole copy among [copies] counts as online, and is still to keep (GRA-241).
     */
    fun asKept(ranked: List<QidArticle>, copies: (Long) -> List<QidArticle>, openings: Map<String, String>): List<Pair<String, String>> =
        ranked.map { a ->
            val language = openings[a.packId]
            val whole = language == null ||
                copies(a.qid).any { it.packId !in openings && OnlineWikipediaArchive.languageOf(it.packId) == null }
            (if (whole) a.packId else OnlineWikipediaArchive.packName(language!!)) to a.path
        }

    /**
     * From the room's [ranked] articles (pack id, path), best known first: the online ones not yet kept, their estimated
     * size, and the packs. For a whole subject ([facetId] null) that is the smallest of [packs] on [subjectId] in the
     * library's [languages] ([SubjectPacks]); for a room, [RoomShare] from [coverage]. [installed] are the ZIM names on
     * the phone. Null when there's nothing to offer.
     */
    fun build(
        ranked: List<Pair<String, String>>, isKept: (String, String) -> Boolean, keepsPictures: Boolean,
        packs: List<PackEntry>, subjectId: String, languages: List<String>,
        facetId: String? = null, coverage: RoomCoverage? = null, installed: Set<String> = emptySet(),
    ): RoomOffer? {
        val online = ranked.mapNotNull { (packId, path) -> OnlineWikipediaArchive.languageOf(packId)?.let { it to path } }
            .filter { (l, t) -> !isKept(l, t) }.distinct()
        // A Wikipedia subject pack (WikiMed for health) covers a room best; else the smallest pack on the subject.
        val onSubject = if (facetId != null) emptyList() else SubjectPacks.on(packs.filter { it.zimName !in installed }, subjectId, languages)
        val share = if (facetId == null || coverage == null) null else RoomShare.of("$subjectId.$facetId", coverage, packs, installed, languages)
        val pack = (onSubject.filter { it.id.startsWith("wikipedia_") }.minByOrNull { it.sizeBytes } ?: onSubject.minByOrNull { it.sizeBytes })
            ?.let { PackOffer(it.id, it.title, it.sizeBytes) }
        if (online.isEmpty() && pack == null && share == null) return null
        val onPhone = if (online.isEmpty()) ranked.distinct().size else 0
        return RoomOffer(online, online.size * (if (keepsPictures) EACH_WITH_PICTURES else EACH_TEXT), pack, share, onPhone)
    }
}

/** A pack offered for a room, and about what percent of it the pack holds on its own; null when that isn't counted. */
data class RoomPack(val id: String, val title: String, val sizeBytes: Long, val percent: Int?, val mask: Long = 0L)

/**
 * A room's packs (GRA-223): the [subject] packs and the [general] ones, each the most first; the hand-picked [also] ones,
 * which have no percent; and what the phone's packs hold already.
 */
class RoomShare(
    val subject: List<RoomPack>,
    val general: List<RoomPack>,
    val also: List<RoomPack>,
    private val held: RoomHeld?,
    private val installedMask: Long,
) {
    /** About what percent of the room is on the phone. */
    val have: Int get() = percent(installedMask)

    /** No subject pack holds much of this room, so the general ones are listed first. */
    val generalFirst: Boolean get() = general.isNotEmpty() && (subject.firstOrNull()?.percent ?: 0) < MUCH

    /** About what percent of the room there'd be with [chosen] (pack ids) beside what's on the phone. */
    fun together(chosen: Set<String>): Int = percent((subject + general).filter { it.id in chosen }.fold(installedMask) { m, p -> m or p.mask })

    /** The size of the [chosen] packs. */
    fun sizeOf(chosen: Set<String>): Long = (subject + general + also).filter { it.id in chosen }.sumOf { it.sizeBytes }

    private fun percent(mask: Long): Int = held?.let { percentOf(it.share(mask)) } ?: 0

    companion object {
        private const val MUCH = 5

        /** Whole percents: something is never "0", and short of everything never "100". */
        private fun percentOf(share: Double): Int = when {
            share <= 0.0 -> 0
            share >= 1.0 -> 100
            else -> (share * 100).roundToInt().coerceIn(1, 99)
        }

        /**
         * [room]'s packs from [coverage], in the first of [languages] it counts: each pack as the catalog's flavour without
         * pictures, else with them, leaving out what's [installed] (ZIM names). Null when there's none to offer.
         */
        fun of(room: String, coverage: RoomCoverage, packs: List<PackEntry>, installed: Set<String>, languages: List<String>): RoomShare? {
            if (coverage.version != 1) return null
            val byName = packs.filter { !it.sample }.groupBy { it.zimName }
            val language = languages.firstOrNull { coverage.languages[it]?.rooms?.containsKey(room) == true }
            val counted = language?.let { coverage.languages.getValue(it) }
            val held = counted?.rooms?.get(room)
            var have = 0L
            val subject = ArrayList<RoomPack>()
            val general = ArrayList<RoomPack>()
            if (counted != null && held != null) counted.packs.forEachIndexed { i, name ->
                val bit = 1L shl i
                if (name in installed) { have = have or bit; return@forEachIndexed }
                val flavours = byName[name].orEmpty()
                val entry = listOf("nopic", "maxi", "").firstNotNullOfOrNull { f -> flavours.firstOrNull { it.flavour == f } } ?: return@forEachIndexed
                val percent = percentOf(held.share(bit))
                if (percent > 0) (if (name in counted.general) general else subject) += RoomPack(entry.id, entry.title, entry.sizeBytes, percent, bit)
            }
            val ids = coverage.also[room].orEmpty()
            val also = ids.mapNotNull { id -> packs.firstOrNull { it.id == id } }
                .filter { it.zimName !in installed && LibraryShelves.inLanguages(it, languages) }
                .map { RoomPack(it.id, it.title, it.sizeBytes, null) }
            if (subject.isEmpty() && general.isEmpty() && also.isEmpty()) return null
            val most = compareByDescending<RoomPack> { it.percent }.thenBy { it.sizeBytes }
            return RoomShare(subject.sortedWith(most), general.sortedWith(most), also, held, have)
        }
    }
}

data class KeepProgress(val done: Int, val total: Int, val running: Boolean)

/**
 * What it would take to have an article that can't open now (spec §7, Plan O3 Task 6; builder's call 5): keep it next time
 * online (about [keepBytes]), or get the [pack] that holds it.
 */
data class WouldTake(val packId: String, val path: String, val title: String, val keepBytes: Long, val pack: PackOffer?)

/** What Outfitting works on (Plan O4 Tasks 1–2). */
class OutfittingState(
    val ready: ReadyOfflineUi?,
    val kept: List<KeptArticle>,
    val savedBytes: Long,
    val savedCapBytes: Long,
    /** Kept articles with a newer version online (Plan O5 Task 4). */
    val updates: List<KeptArticle> = emptyList(),
)

class OutfittingActions(
    val onKeepTheRead: (List<Pair<String, String>>) -> Unit = {},
    val onGetPack: (String) -> Unit = {},
    val onOpenKept: (KeptArticle) -> Unit = {},
    val onRemoveKept: (KeptArticle) -> Unit = {},
    val onClearSaved: () -> Unit = {},
    val onUpdate: (List<KeptArticle>) -> Unit = {},
)

