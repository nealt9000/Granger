package app.granger.library

import app.granger.UiText
import app.granger.core.catalog.BookEntry
import app.granger.core.catalog.Catalog
import app.granger.core.catalog.Languages
import app.granger.core.catalog.PackEntry
import app.granger.core.catalog.downloadBytes
import app.granger.screens.bytesText
import app.granger.sources.KiwixList
import kotlinx.coroutines.flow.first

/**
 * The colours a shelf tile's top edge takes (Plan LB design round): the Field kit's own inks, named here so both phones
 * map them to their theme's colours. Each phone keeps its hex values with its theme.
 */
enum class ShelfTint { RUST, BRASS, LEATHER, DUSK, GUNMETAL, ENAMEL, STONE, UMBER, BARK, PHOSPHOR }

/**
 * One of Library's shelves (Plan LB): the website's nine (granger-site `build.py` `SHELVES`), in its order, then Games &
 * hobbies (builder's call 1a). [id] is the catalog's `domain` for its packs; its words are string keys: its name, its
 * card line ("The clinic you carry.") and the shelf screen's lead. Written out whole so the words tools find them.
 */
data class ShelfDef(val id: String, val tint: ShelfTint, val titleKey: String, val cardKey: String, val blurbKey: String) {
    val title: UiText get() = UiText.Res(titleKey)
    val card: UiText get() = UiText.Res(cardKey)
    val blurb: UiText get() = UiText.Res(blurbKey)
}

/** A shelf on Library's top: how many packs it holds and how much they come to (or how many of Granger's books). */
data class ShelfCard(
    val shelf: ShelfDef, val packs: Int, val bytes: Long, val grangerBooks: Int = 0,
    /** How many things on this shelf are kept on the phone (Plan LB2: Get more's "1 here"). */
    val here: Int = 0,
) {
    /** "15 packs · 20 GB"; a shelf with Granger's own books counts them instead of the bytes ("82 packs · 622 books"). */
    val line: UiText get() = KiwixList.dotted(
        listOf(
            UiText.Plural("sources_packs", packs, packs),
            if (grangerBooks > 0) UiText.Plural("common_books", grangerBooks, grangerBooks) else UiText.Raw(bytesText(bytes)),
        ),
    )
}

/**
 * Library's shelves (Plan LB): which shelf a pack is on, what each holds, the very large line (builder's call 3), and
 * where Granger's reading editions go (call 4, G6). Pure: both phones draw their screens from it.
 */
object LibraryShelves {
    const val MEDICINE = "medicine"
    const val FOOD = "food"
    const val MAKING = "making"
    const val SCIENCE = "science"
    const val TECHNOLOGY = "technology"
    const val MAPS = "maps"
    const val REFERENCE = "reference"
    const val LITERATURE = "literature"
    const val THOUGHT = "thought"
    const val GAMES = "games"

    /** The shelves in the website's order, the same on both phones and in Spanish (call 2), Games & hobbies last. */
    val ALL: List<ShelfDef> = listOf(
        ShelfDef(MEDICINE, ShelfTint.RUST, "lb_shelf_medicine_title", "lb_shelf_medicine_card", "lb_shelf_medicine_blurb"),
        ShelfDef(FOOD, ShelfTint.BRASS, "lb_shelf_food_title", "lb_shelf_food_card", "lb_shelf_food_blurb"),
        ShelfDef(MAKING, ShelfTint.LEATHER, "lb_shelf_making_title", "lb_shelf_making_card", "lb_shelf_making_blurb"),
        ShelfDef(SCIENCE, ShelfTint.DUSK, "lb_shelf_science_title", "lb_shelf_science_card", "lb_shelf_science_blurb"),
        ShelfDef(TECHNOLOGY, ShelfTint.GUNMETAL, "lb_shelf_technology_title", "lb_shelf_technology_card", "lb_shelf_technology_blurb"),
        ShelfDef(MAPS, ShelfTint.ENAMEL, "lb_shelf_maps_title", "lb_shelf_maps_card", "lb_shelf_maps_blurb"),
        ShelfDef(REFERENCE, ShelfTint.STONE, "lb_shelf_reference_title", "lb_shelf_reference_card", "lb_shelf_reference_blurb"),
        ShelfDef(LITERATURE, ShelfTint.UMBER, "lb_shelf_literature_title", "lb_shelf_literature_card", "lb_shelf_literature_blurb"),
        ShelfDef(THOUGHT, ShelfTint.BARK, "lb_shelf_thought_title", "lb_shelf_thought_card", "lb_shelf_thought_blurb"),
        ShelfDef(GAMES, ShelfTint.PHOSPHOR, "lb_shelf_games_title", "lb_shelf_games_card", "lb_shelf_games_blurb"),
    )

    private val IDS = ALL.mapTo(HashSet()) { it.id }

    fun of(id: String): ShelfDef? = ALL.firstOrNull { it.id == id }

    /**
     * A pack over this leads with browsing and keeping single items; keeping it whole moves into the … menu with the
     * phone's free space (builder's call 3, G7): 20 GB. Survivor Library, Wikipedia Everything, Stack Overflow and the
     * big maps cross it; WikiMed and Top 50,000 don't.
     */
    const val VERY_LARGE_BYTES = 20_000_000_000L

    fun isVeryLarge(bytes: Long): Boolean = bytes > VERY_LARGE_BYTES

    /**
     * Under this a pack is one thing, never divided into its parts (Neal, walkthrough 1, 2026-12-02): about 100 MB. A
     * small book pack (USDA's canning guide, 20 MB in eight parts) shows and keeps whole, with its size, and doesn't
     * open as a list of its files; the parts of something bigger (Survivor Library's sections) stay browsable.
     */
    const val DIVIDE_BYTES = 100_000_000L

    /** Whether a pack of [bytes] is big enough to open as its parts rather than as one thing. */
    fun dividesIntoParts(bytes: Long): Boolean = bytes >= DIVIDE_BYTES

    /**
     * Whether catalog pack [pack]'s collection opens online as its books (Plan BK): it has a `.gbooks` list and is at
     * least [DIVIDE_BYTES]; under that it's one item to look through or keep whole.
     */
    fun browsesAsParts(pack: PackEntry?): Boolean =
        pack != null && dividesIntoParts(pack.sizeBytes) && pack.sidecars.any { it.kind == app.granger.core.catalog.SidecarEntry.GBOOKS }

    /**
     * [pack]'s shelf: its catalog `domain` when that names a shelf, else Games & hobbies. The catalog tags all but the
     * game and hobby wikis (call 9a gives those `domain: games`); before that catalog is live, an untagged pack still
     * lands on Games & hobbies.
     */
    fun shelfOf(pack: PackEntry): String = pack.domain.takeIf { it in IDS } ?: GAMES

    /** The catalog's code for a pack in many languages: it shows in every language's shelf. */
    private const val MULTILINGUAL = "mul"

    /** Whether [pack] shows for a library in [languages]: one of its languages is one of them, or it is in many. */
    fun inLanguages(pack: PackEntry, languages: List<String>): Boolean {
        val codes = Languages.codes(pack.language)
        return codes.isEmpty() || MULTILINGUAL in codes || codes.any { it in languages }
    }

    /**
     * Each shelf's card for a library in [languages] (main first): its packs grouped as the shelf lists them (a pack's
     * flavours are one, a set's slices are one), what they come to (each group at its largest), and, for Literature and
     * Religion, philosophy & history, Granger's own books there. Every shelf, even an empty one, in [ALL]'s order.
     */
    fun cards(catalog: Catalog?, languages: List<String>): List<ShelfCard> {
        val langs = languages.ifEmpty { listOf(app.granger.core.catalog.ENGLISH) }.map(Languages::normalise)
        val packs = catalog?.packs.orEmpty().filter { !it.sample && inLanguages(it, langs) }.groupBy(::shelfOf)
        // Granger's books with no domain are on Literature (Plan LB2 call 5).
        val books = catalog?.books.orEmpty().filter { b -> Languages.codes(b.language).any { it in langs } }
            .groupingBy { OnThisPhone.shelfOfEntry(it, catalog) }.eachCount()
        return ALL.map { def ->
            val groups = KiwixList.group(packs[def.id].orEmpty(), sets = true)
            ShelfCard(
                def, groups.size, groups.sumOf { g -> g.flavours.maxOf { it.sizeBytes } },
                grangerBooks = books[def.id] ?: 0,
            )
        }
    }

    /**
     * The shelf a reading edition (a catalog book that replaces pack books, Plan BK Task 6) goes on (call 4, G6): the
     * shelf of the pack whose books it replaces (rigging and Verrill replace Knots, under Making; canning and Old
     * Virginia replace Food Preparation, under Food). Null for a book that replaces nothing, or whose pack the catalog
     * doesn't list.
     */
    fun editionShelf(book: BookEntry, catalog: Catalog): String? {
        if (book.replaces.isEmpty()) return null
        val byZim = catalog.packs.filter { it.zimName.isNotBlank() }.associateBy { it.zimName }
        return book.replaces.asSequence().mapNotNull { byZim[it.substringBefore('/')] }.firstOrNull()?.let(::shelfOf)
    }

    /** The reading editions on shelf [shelfId], in catalog order. */
    fun editions(catalog: Catalog?, shelfId: String): List<BookEntry> {
        val c = catalog ?: return emptyList()
        return (c.books + c.setBooks).filter { it.replaces.isNotEmpty() && editionShelf(it, c) == shelfId }
    }

    /**
     * The pack "Keep the whole pack" offers beside Keep this article for an online Wikipedia article in [lang] (Plan
     * LB, Keep two ways): the Wikipedia set's slice Get more would offer first (its default, as the Kiwix list picks it),
     * else null when the catalog has no Wikipedia in that language.
     */
    fun wholePackForWikipedia(catalog: Catalog?, lang: String): PackEntry? {
        val setId = "wikipedia_${Languages.normalise(lang)}"
        val slices = catalog?.packs.orEmpty().filter { it.setId == setId && it.isSlice && !it.sample }
        if (slices.isEmpty()) return null
        return KiwixList.group(slices, sets = true).firstOrNull { it.setId == setId }?.default
    }

    /**
     * Keep, two ways for an online Wikipedia article in [lang] (Plan LB): [wholePackForWikipedia] as its offer, named
     * "Wikipedia: Best 50,000 articles" and sized as its download. An article read online isn't in the slices on the
     * phone ([installedZims]), so a smaller slice there (the starter's 100 articles) doesn't hide the offer (walkthrough
     * 1): it's the default when that's bigger than what's here, else the next slice up in the same pictures choice.
     * Null when there's none bigger than what's here, or when the one offered is coming ([coming]).
     */
    fun wholePackOffer(catalog: Catalog?, lang: String, installedZims: Set<String>, coming: (entryId: String) -> Boolean): WholePackOffer? {
        val c = catalog ?: return null
        val default = wholePackForWikipedia(c, lang) ?: return null
        val slices = c.packs.filter { it.setId == default.setId && it.isSlice && !it.sample }
        val here = slices.filter { it.zimName in installedZims }.maxOfOrNull { it.setRank } ?: 0
        val entry = if (default.setRank > here) default else {
            val rank = slices.filter { it.setRank > here }.minOfOrNull { it.setRank } ?: return null
            val next = slices.filter { it.setRank == rank }
            next.firstOrNull { KiwixList.picturesOf(it) == KiwixList.picturesOf(default) } ?: next.firstOrNull { it.featured } ?: next.minBy { it.sizeBytes }
        }
        if (coming(entry.id)) return null
        val label = KiwixList.label(entry)
        val title = if (label.isBlank()) entry.title else "${KiwixList.setTitle(entry.setId, listOf(entry))}: $label"
        return WholePackOffer(entry.id, title, entry.downloadBytes)
    }
}

/**
 * Keeping a whole section of a very large pack (builder's call 10): how many of its books aren't on the phone yet and
 * what they come to. [bytes] is null when any of them has no size (the manifest's `items.bytes` is 0 or missing): then
 * the screen says the count and asks first.
 */
data class SectionKeep(val name: String, val count: Int, val bytes: Long?, val keys: List<String>) {
    companion object {
        /** The section [name]'s offer from its [rows]: the ones not on this phone. */
        fun of(name: String, rows: List<RemoteBookRow>): SectionKeep {
            val todo = rows.filter { it.mark !is app.granger.online.Availability.OnPhone }
            val sizes = todo.map { if (it.editionId != null && it.editionBytes > 0) it.editionBytes else it.bytes }
            return SectionKeep(name, todo.size, if (sizes.any { it <= 0 }) null else sizes.sum(), todo.map { it.key })
        }
    }
}

/** Keep, two ways (Plan LB): the whole pack offered beside Keep this article, [id] its catalog entry. */
data class WholePackOffer(val id: String, val title: String, val sizeBytes: Long) {
    /** Over the very large line keeping it asks first, with the phone's free space (call 5). */
    val veryLarge: Boolean get() = LibraryShelves.isVeryLarge(sizeBytes)
}

/**
 * Keep, two ways (Plan LB) as both phones look it up for an online article's source [packId] (`wikipedia_en_online`):
 * the catalog (waited for up to [waitMillis] on a cold start, so an article opened straight after launch still gets
 * its offer: walkthrough 1), the ZIM names on the phone and the catalog ids coming. [log] hears why there's none.
 */
class WholePackLookup(
    private val catalog: kotlinx.coroutines.flow.StateFlow<app.granger.core.catalog.CatalogState>,
    private val installedZims: suspend () -> Set<String>,
    private val coming: suspend () -> Set<String>,
    private val log: (String) -> Unit = {},
    private val waitMillis: Long = 20_000L,
) {
    suspend fun of(packId: String): WholePackOffer? {
        val lang = app.granger.core.online.OnlineWikipediaArchive.languageOf(packId) ?: return null
        val current = catalog.value.catalog
            ?: kotlinx.coroutines.withTimeoutOrNull(waitMillis) { catalog.first { it.catalog != null }.catalog }
        val queued = coming()
        val offer = LibraryShelves.wholePackOffer(current, lang, installedZims()) { it in queued }
        if (offer == null) log("No whole pack beside Keep for $packId (catalog ${if (current == null) "not loaded" else "loaded"})")
        return offer
    }
}
