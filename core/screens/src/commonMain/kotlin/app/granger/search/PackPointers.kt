package app.granger.search

import app.granger.core.catalog.Catalog
import app.granger.core.catalog.CatalogSource
import app.granger.core.catalog.Languages
import app.granger.core.catalog.PackEntry
import app.granger.core.catalog.downloadBytes
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.Downloads
import app.granger.core.library.Pack
import app.granger.core.library.SearchHit
import app.granger.core.research.ResearchLanguage
import app.granger.library.LibraryShelves
import app.granger.sources.KiwixList
import app.granger.sources.PackGroup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** Why a pack is pointed at (Plan GX, G23), for tests and the log. */
enum class PointerWhy { MEDICAL, TOPIC, WORDS, WIKIPEDIA }

/**
 * A pack that would answer the search (Plan GX, G23): [entry] (the flavour Keep queues), named [title], [bytes] to
 * download, looked through online at [previewUrl] (Kiwix's online library; null for a pack Kiwix doesn't host). [key]
 * is what ✕ remembers: the set, else the pack, so every flavour goes with it.
 */
data class PackPointer(val key: String, val entry: PackEntry, val title: String, val bytes: Long, val previewUrl: String?, val why: PointerWhy)

/** Where Search's pointers come from, and what their buttons do (Plan GX, G23). */
interface PackPointerSource {
    /** The packs that would answer [query]; [topOnline] is Wikipedia online's best title for it, when there is one. */
    suspend fun pointers(query: String, topOnline: SearchHit?): List<PackPointer>

    /** ✕: never point at this pack again. */
    fun dismiss(pointer: PackPointer)

    /** Keep: queue the pack. */
    suspend fun keep(pointer: PackPointer)
}

/** What ✕ has dismissed: Android SharedPreferences `keep_offers`, iPhone UserDefaults. */
interface PointerPrefs {
    val dismissed: Set<String>
    fun dismiss(key: String)
}

/**
 * The packs that would answer a search that found little in what's kept (Plan GX, G23; builder's calls 8 and 9). Pure.
 * Candidates are the catalog's packs that aren't kept, coming or dismissed, in the query's language: Spanish when the
 * query is clearly Spanish, else the main knowledge language (a pack in many languages counts). In order:
 * 1. a medical query: WikiMed;
 * 2. the subjects of the top online hit's topic record: WikiMed for health, Wikivoyage for places, Wiktionary for
 *    languages;
 * 3. a query word naming a subject or a shelf (in English or Spanish), or a word of a pack's own name ("chemistry");
 * 4. the language's Wikipedia (its default slice), when no slice of it is kept.
 */
object PackPointers {
    /** Fewer kept results than this is "little" (call 8). */
    const val LITTLE = 3

    /** At most this many packs are named. */
    const val MAX = 3

    /** Whether [keptResults] (titles, articles and books found in what's kept) is little enough to point. */
    fun little(keptResults: Int): Boolean = keptResults < LITTLE

    /** A subject or shelf's words, folded, in English and Spanish (Explore's subject names, the shelves' names). */
    private val SHELF_WORDS: Map<String, Set<String>> = mapOf(
        LibraryShelves.MEDICINE to setOf("medicine", "medical", "health", "disease", "symptom", "symptoms", "medicina", "salud", "enfermedad", "sintoma", "sintomas", "first aid", "primeros auxilios"),
        LibraryShelves.MAPS to setOf("travel", "places", "trip", "viaje", "viajes", "lugares", "turismo", "tourism"),
        LibraryShelves.FOOD to setOf("food", "farming", "cooking", "recipe", "recipes", "comida", "cocina", "receta", "recetas", "agricultura"),
        LibraryShelves.REFERENCE to setOf("dictionary", "definition", "meaning", "diccionario", "definicion", "significado"),
    )

    /** The pack a shelf or subject leads with: WikiMed, Wikivoyage, cooking's own, Wiktionary. */
    private fun lead(shelf: String, groups: List<PackGroup>): PackGroup? = when (shelf) {
        LibraryShelves.MEDICINE -> groups.firstOrNull { g -> g.flavours.any { it.domain == LibraryShelves.MEDICINE && it.subjectOf.startsWith("wikipedia_") } }
        LibraryShelves.MAPS -> groups.firstOrNull { g -> g.flavours.any { it.family == "wikivoyage" } }
        LibraryShelves.REFERENCE -> groups.firstOrNull { g -> g.flavours.any { it.id.startsWith("wiktionary_") } }
        else -> groups.filter { g -> g.featured && g.flavours.any { LibraryShelves.shelfOf(it) == shelf && it.family != "maps" } }.minByOrNull { it.default.sizeBytes }
    }

    /** A topic record's subject (Explore's ids) → the shelf whose lead answers it (call 9). */
    private val SUBJECT_SHELF = mapOf("health" to LibraryShelves.MEDICINE, "places" to LibraryShelves.MAPS, "languages" to LibraryShelves.REFERENCE, "food" to LibraryShelves.FOOD)

    /** Words too common to name a pack by. */
    private val COMMON = setOf("wikipedia", "what", "when", "where", "which", "como", "cual", "para", "with", "from", "about", "sobre", "best", "articles", "articulos", "everything", "todo", "guide", "guia", "pictures", "imagenes")

    fun find(
        catalog: Catalog, query: String, languages: List<String>, zims: Set<String>, coming: Set<String>, dismissed: Set<String>,
        topicSubjects: List<String> = emptyList(),
    ): List<PackPointer> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val main = languages.firstOrNull()?.let(Languages::normalise)?.ifEmpty { null } ?: app.granger.core.catalog.ENGLISH
        val lang = if (ResearchLanguage.of(q) == listOf(ResearchLanguage.ES)) "es" else main
        val packs = catalog.packs.filter { !it.sample && LibraryShelves.inLanguages(it, listOf(lang)) && it.family != "maps" }
        val groups = KiwixList.group(packs, sets = true).filter { g ->
            val key = keyOf(g)
            key !in dismissed && g.flavours.none { it.zimName in zims || it.id in coming }
        }
        val out = LinkedHashMap<String, PackPointer>()
        fun add(g: PackGroup?, why: PointerWhy) {
            if (g == null || out.size >= MAX) return
            val key = keyOf(g)
            if (key in out) return
            val entry = if (g.isSet) g.default else g.flavours.firstOrNull { it.flavour == "nopic" && it.featured } ?: g.default
            val label = if (g.isSet) KiwixList.label(entry) else ""
            val title = if (label.isBlank()) KiwixList.groupTitle(g) else "${KiwixList.groupTitle(g)}: $label"
            out[key] = PackPointer(key, entry, title, entry.downloadBytes, KiwixList.previewUrl(entry), why)
        }
        if (looksMedical(q)) add(lead(LibraryShelves.MEDICINE, groups), PointerWhy.MEDICAL)
        topicSubjects.mapNotNull { SUBJECT_SHELF[it] }.distinct().forEach { add(lead(it, groups), PointerWhy.TOPIC) }
        val words = words(q)
        SHELF_WORDS.forEach { (shelf, names) ->
            if (names.any { n -> if (' ' in n) n in fold(q) else n in words }) add(lead(shelf, groups), PointerWhy.WORDS)
        }
        val named = groups.filter { g -> words(KiwixList.groupTitle(g)).any { w -> w.length >= 4 && w !in COMMON && w in words } }
            .sortedWith(compareByDescending<PackGroup> { it.featured }.thenByDescending { g -> g.flavours.any { it.subjectOf.isNotBlank() } }.thenBy { it.default.sizeBytes })
        named.forEach { add(it, PointerWhy.WORDS) }
        val setId = "wikipedia_$lang"
        val wikipediaHere = catalog.packs.any { it.setId == setId && it.zimName in zims }
        if (!wikipediaHere) add(groups.firstOrNull { it.setId == setId }, PointerWhy.WIKIPEDIA)
        return out.values.toList()
    }

    /** What ✕ remembers for [g]: its set, else its ZIM name. */
    fun keyOf(g: PackGroup): String = g.setId ?: g.zimName

    private fun looksMedical(q: String) = SearchViewModel.looksMedical(q)

    private fun fold(text: String) = ResearchLanguage.fold(text)

    private val WORD = Regex("[\\p{L}\\p{N}]+")

    private fun words(text: String): Set<String> = WORD.findAll(fold(text)).map { it.value }.toSet()
}

/**
 * Search's pointers on both phones (Plan GX, G23): [PackPointers] over the catalog and what's kept or coming, the top
 * online hit's topic record subjects through [topicSubjects] (null, or none found, skips that step), ✕ in [prefs], Keep
 * through the one download queue.
 */
class PackPointerFinder(
    private val catalog: CatalogSource,
    private val installed: Flow<List<Pack>>,
    private val downloads: Downloads,
    private val languages: () -> List<String>,
    private val prefs: PointerPrefs,
    private val root: suspend () -> String?,
    private val wifiOnly: () -> Boolean,
    private val topicSubjects: (suspend (SearchHit) -> List<String>)? = null,
) : PackPointerSource {
    override suspend fun pointers(query: String, topOnline: SearchHit?): List<PackPointer> {
        val c = app.granger.offers.KeepOffers.catalogNow(catalog) ?: return emptyList()
        val zims = installed.first().mapTo(HashSet()) { it.name }
        val coming = downloads.records.first().filter { it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING }.mapTo(HashSet()) { it.itemId }
        val subjects = topOnline?.let { hit -> topicSubjects?.let { f -> runCatching { f(hit) }.getOrNull() } }.orEmpty()
        return PackPointers.find(c, query, languages(), zims, coming, prefs.dismissed, subjects)
    }

    override fun dismiss(pointer: PackPointer) = prefs.dismiss(pointer.key)

    override suspend fun keep(pointer: PackPointer) {
        val r = root() ?: return
        runCatching { downloads.enqueue(pointer.entry, r, wifiOnly()) }
    }
}
