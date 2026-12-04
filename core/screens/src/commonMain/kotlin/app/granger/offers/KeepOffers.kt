package app.granger.offers

import app.granger.core.catalog.Catalog
import app.granger.core.catalog.CatalogSource
import app.granger.core.catalog.Languages
import app.granger.core.catalog.PackEntry
import app.granger.core.catalog.downloadBytes
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.Downloads
import app.granger.core.library.HistoryEntry
import app.granger.core.library.Pack
import app.granger.library.LibraryShelves
import app.granger.onboarding.OnboardingModel
import app.granger.sources.KiwixList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The packs Granger offers to keep once each (Plan GX): Wiktionary (G19), the region's map (G21), WikiMed (G22). */
enum class KeepOfferKind(val key: String) { DICTIONARY("dictionary"), MAP("map"), MEDICINE("medicine") }

/** Which offers have been answered, Keep or Not now: Android SharedPreferences `keep_offers`, iPhone UserDefaults. */
interface KeepOfferPrefs {
    fun answered(kind: KeepOfferKind): Boolean
    fun setAnswered(kind: KeepOfferKind)
}

/** An offer: [entry] (the flavour offered), named [title], [bytes] to download. */
data class KeepOffer(val kind: KeepOfferKind, val entry: PackEntry, val title: String, val bytes: Long)

/**
 * Makes each [KeepOfferKind] offer once (Plan GX), remembered whichever way it's answered. Never for a pack that's kept
 * or coming, nor before the catalog has loaded. G21 and G22 come through [offer] (a dialog over the screen); G19's sits
 * in the dictionary sheet ([dictionaryOffer]).
 *
 * The moments: the Maps & places shelf or Outfitting opening ([shelfOpened], [outfittingOpened]) for the map; the
 * Medicine shelf opening, or an article opened whose title reads as medical or whose pack is on the Medicine shelf
 * (from [history]), for WikiMed.
 */
class KeepOffers(
    private val prefs: KeepOfferPrefs,
    private val catalog: CatalogSource,
    private val installed: Flow<List<Pack>>,
    private val downloads: Downloads,
    /** The knowledge languages, main first. */
    private val languages: () -> List<String>,
    /** The phone's country ("PE"), for the map; blank for none. */
    private val countryCode: () -> String,
    history: Flow<List<HistoryEntry>>,
    /** Where a pack downloads to; null with no storage. */
    private val root: suspend () -> String?,
    private val wifiOnly: () -> Boolean,
    private val scope: CoroutineScope,
) {
    private val _offer = MutableStateFlow<KeepOffer?>(null)

    /** The dialog offer to show now (map or WikiMed); null while there's none. */
    val offer: StateFlow<KeepOffer?> = _offer.asStateFlow()

    init {
        scope.launch {
            // Only articles opened from now on count: what's in History already was read before this offer existed.
            var since: Long? = null
            history.collect { list ->
                val newest = list.maxOfOrNull { it.openedAt } ?: 0L
                val from = since
                since = maxOf(from ?: newest, newest)
                if (from == null || prefs.answered(KeepOfferKind.MEDICINE)) return@collect
                if (list.any { it.openedAt > from && isMedicalArticle(it) }) raise(KeepOfferKind.MEDICINE)
            }
        }
    }

    /** A shelf opened: Maps & places offers the map, Medicine WikiMed. */
    fun shelfOpened(shelfId: String) {
        when (shelfId) {
            LibraryShelves.MAPS -> scope.launch { raise(KeepOfferKind.MAP) }
            LibraryShelves.MEDICINE -> scope.launch { raise(KeepOfferKind.MEDICINE) }
        }
    }

    /** Outfitting opened: the map is offered. */
    fun outfittingOpened() {
        scope.launch { raise(KeepOfferKind.MAP) }
    }

    /** Wiktionary to keep, for the online dictionary sheet (G19); null once answered or when nothing fits. */
    suspend fun dictionaryOffer(): KeepOffer? = if (prefs.answered(KeepOfferKind.DICTIONARY)) null else find(KeepOfferKind.DICTIONARY)

    /** The answer: [keep] queues the pack. Either way the offer is never made again. */
    fun answer(offer: KeepOffer, keep: Boolean) {
        prefs.setAnswered(offer.kind)
        if (_offer.value?.kind == offer.kind) _offer.value = null
        if (!keep) return
        scope.launch {
            val r = root() ?: return@launch
            runCatching { downloads.enqueue(offer.entry, r, wifiOnly()) }
        }
    }

    private suspend fun raise(kind: KeepOfferKind) {
        if (prefs.answered(kind) || _offer.value != null) return
        find(kind)?.let { _offer.value = it }
    }

    private suspend fun find(kind: KeepOfferKind): KeepOffer? {
        val c = catalogNow(catalog) ?: return null
        val zims = installed.first().mapTo(HashSet()) { it.name }
        val records = downloads.records.first()
        val lang = languages().firstOrNull()?.let(Languages::normalise)?.ifEmpty { null } ?: app.granger.core.catalog.ENGLISH
        val entry = when (kind) {
            KeepOfferKind.DICTIONARY -> wiktionaryFor(c, lang, zims, records)
            KeepOfferKind.MAP -> mapFor(c, countryCode(), zims, records)
            KeepOfferKind.MEDICINE -> wikiMedFor(c, lang, zims, records)
        } ?: return null
        val title = if (kind == KeepOfferKind.MAP) entry.title else KiwixList.groupTitle(KiwixList.group(listOf(entry)).first())
        return KeepOffer(kind, entry, title, entry.downloadBytes)
    }

    private suspend fun isMedicalArticle(e: HistoryEntry): Boolean {
        if (looksMedical(e.title)) return true
        val c = catalog.state.value.catalog ?: return false
        val name = installed.first().firstOrNull { it.id == e.packId }?.name ?: return false
        return c.packs.any { it.zimName == name && LibraryShelves.shelfOf(it) == LibraryShelves.MEDICINE }
    }

    companion object {
        /** How long an offer or a pointer waits for the catalog to load (the iPhone loads it when asked). */
        const val CATALOG_WAIT_MS = 5_000L

        /** The catalog now, else asked for ([CatalogSource.load]) and waited for a moment; null when it doesn't come. */
        suspend fun catalogNow(source: CatalogSource): Catalog? = source.state.value.catalog ?: run {
            runCatching { source.load() }
            kotlinx.coroutines.withTimeoutOrNull(CATALOG_WAIT_MS) { source.state.first { it.catalog != null }.catalog }
        }

        /** An article title that reads as medical, by Search's lexicons (Plan SQ Decision 8). */
        fun looksMedical(title: String): Boolean = app.granger.core.research.Medical.looksMedical(title.replace('_', ' '))

        private fun held(id: String, records: List<DownloadRecord>) = records.any { it.itemId == id && it.state != DownloadState.FAILED }

        /** Whether any flavour of [entry]'s pack is kept ([zims]) or coming. */
        private fun here(c: Catalog, entry: PackEntry, zims: Set<String>, records: List<DownloadRecord>): Boolean =
            entry.zimName in zims || c.packs.any { it.zimName == entry.zimName && it.zimName.isNotBlank() && held(it.id, records) } || held(entry.id, records)

        /**
         * G19: the main language's Wiktionary (its featured flavour, else the smallest), else English's; null when any
         * Wiktionary is kept (Define uses it) or the one offered is coming.
         */
        fun wiktionaryFor(c: Catalog, lang: String, zims: Set<String>, records: List<DownloadRecord>): PackEntry? {
            if (zims.any { it.startsWith("wiktionary_") }) return null
            fun of(l: String) = c.packs.filter { it.id.startsWith("wiktionary_${l}_") && !it.sample }.let { list -> list.firstOrNull { it.featured } ?: list.minByOrNull { it.sizeBytes } }
            val entry = of(lang) ?: of(app.granger.core.catalog.ENGLISH) ?: return null
            return entry.takeUnless { here(c, it, zims, records) }
        }

        /** G21: the phone's country's map (onboarding's suggestion); null for an unknown country or one kept or coming. */
        fun mapFor(c: Catalog, countryCode: String, zims: Set<String>, records: List<DownloadRecord>): PackEntry? {
            val installedIds = c.packs.filter { it.zimName in zims }.mapTo(HashSet()) { it.id }
            val region = OnboardingModel.suggestedRegion(OnboardingModel.regions(c, installedIds), countryCode) ?: return null
            return region.pack.takeUnless { here(c, it, zims, records) }
        }

        /**
         * G22: WikiMed in [lang] (the Medicine shelf's Wikipedia subject), its featured no-pictures flavour (builder's call
         * 7), else the Kiwix list's default; else English's; null when one is kept or coming.
         */
        fun wikiMedFor(c: Catalog, lang: String, zims: Set<String>, records: List<DownloadRecord>): PackEntry? {
            fun of(l: String) = c.packs.filter {
                !it.sample && LibraryShelves.shelfOf(it) == LibraryShelves.MEDICINE && it.subjectOf == "wikipedia_$l"
            }.takeIf { it.isNotEmpty() }?.let { KiwixList.group(it).maxByOrNull { g -> g.flavours.size } }
                ?.let { g -> g.flavours.firstOrNull { it.flavour == "nopic" && it.featured } ?: g.default }
            val entry = of(lang) ?: of(app.granger.core.catalog.ENGLISH) ?: return null
            return entry.takeUnless { here(c, it, zims, records) }
        }
    }
}
