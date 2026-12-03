package app.granger.library

import app.granger.UiText
import app.granger.core.catalog.BookEntry
import app.granger.core.catalog.BookSet
import app.granger.core.catalog.Catalog
import app.granger.core.catalog.PackEntry
import app.granger.core.library.BookFormat
import app.granger.online.Availability
import app.granger.topic.PlateTints
import app.granger.topic.QuiltPlate
import kotlin.test.Test
import kotlinx.coroutines.async
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Library's shelves (Plan LB Task 2): the shelf of a pack, the cards, the very large line, reading editions, section keep. */
class LibraryShelvesTest {
    private fun pack(
        id: String, domain: String = "", zimName: String = id, size: Long = 1_000_000, language: String = "eng",
        flavour: String = "", set: String = "", rank: Int = 0, featured: Boolean = false, sample: Boolean = false,
    ) = PackEntry(
        id = id, title = id, category = "Other", language = language, sizeBytes = size, sha256 = "0".repeat(64),
        urls = listOf("https://download.kiwix.org/zim/other/$id.zim"), snapshotDate = "2026-11-01", license = "CC-BY-SA",
        hasFulltextIndex = true, zimUuid = "u-$id", zimName = zimName, domain = domain, flavour = flavour, setId = set, setRank = rank,
        featured = featured, sample = sample,
    )

    private fun book(id: String, domain: String = "", language: String = "en", replaces: List<String> = emptyList(), collection: String = "granger-classics") =
        BookEntry(
            id = id, title = id, category = "Fiction", language = language, sizeBytes = 1000, sha256 = "0".repeat(64),
            urls = listOf("https://example.org/$id.epub"), releaseDate = "2026-11-01", license = "Public domain", collection = collection,
            domain = domain, replaces = replaces,
        )

    private fun catalog(packs: List<PackEntry>, books: List<BookEntry> = emptyList(), sets: List<BookSet> = emptyList()) =
        Catalog(formatVersion = 1, generatedAt = "2026-11-01T00:00:00Z", packs = packs, books = books, bookSets = sets)

    @Test fun theShelvesAreTheWebsitesNineThenGamesInOrder() {
        assertEquals(
            listOf("medicine", "food", "making", "science", "technology", "maps", "reference", "literature", "thought", "games"),
            LibraryShelves.ALL.map { it.id },
        )
        assertEquals("lb_shelf_food_card", LibraryShelves.of("food")!!.cardKey)
    }

    @Test fun aPackIsOnItsDomainsShelfAndAnUntaggedOneOnGames() {
        assertEquals("medicine", LibraryShelves.shelfOf(pack("wikimed", domain = "medicine")))
        assertEquals("games", LibraryShelves.shelfOf(pack("bulbapedia")), "no domain yet: Games & hobbies")
        assertEquals("games", LibraryShelves.shelfOf(pack("minecraft", domain = "games")))
        assertEquals("games", LibraryShelves.shelfOf(pack("odd", domain = "astrology")), "a domain that names no shelf")
    }

    @Test fun theVeryLargeLineIs20Gb() {
        assertFalse(LibraryShelves.isVeryLarge(20_000_000_000L))
        assertTrue(LibraryShelves.isVeryLarge(20_000_000_001L))
        assertTrue(LibraryShelves.isVeryLarge(220_347_600_505L), "Survivor Library")
    }

    @Test fun aCardCountsGroupsInTheLibrarysLanguagesAtTheirLargest() {
        val c = catalog(
            listOf(
                pack("wikimed_maxi", domain = "medicine", zimName = "wikimed", flavour = "maxi", size = 2_000_000_000),
                pack("wikimed_nopic", domain = "medicine", zimName = "wikimed", flavour = "nopic", size = 800_000_000),
                pack("mdwiki", domain = "medicine", size = 300_000_000),
                pack("medicina", domain = "medicine", language = "spa", size = 5_000_000),
                pack("sample", domain = "medicine", sample = true),
                pack("bulbapedia", size = 9_000_000),
            ),
            books = listOf(book("homer", domain = "literature"), book("cervantes", domain = "literature", language = "es"), book("kant", domain = "thought")),
        )
        val cards = LibraryShelves.cards(c, listOf("en")).associateBy { it.shelf.id }
        assertEquals(10, cards.size, "every shelf, even an empty one")
        assertEquals(2, cards.getValue("medicine").packs, "a pack's flavours are one; Spanish and the sample are left out")
        assertEquals(2_300_000_000L, cards.getValue("medicine").bytes)
        assertEquals(1, cards.getValue("games").packs)
        assertEquals(1, cards.getValue("literature").grangerBooks, "Granger's own books in the library's languages")
        assertEquals(UiText.Plural("common_books", 1, 1), (cards.getValue("literature").line as UiText.Res).args[1])

        val both = LibraryShelves.cards(c, listOf("en", "es")).associateBy { it.shelf.id }
        assertEquals(3, both.getValue("medicine").packs)
        assertEquals(2, both.getValue("literature").grangerBooks)
    }

    @Test fun aReadingEditionGoesOnTheShelfOfThePackItReplaces() {
        val knots = pack("zimgit-knots_en", domain = "making")
        val food = pack("zimgit-food-preparation_en", domain = "food")
        val rigging = book("re-rigging", replaces = listOf("zimgit-knots_en/Knots (6).pdf"), collection = "granger-reading-editions")
        val canning = book("re-canning", replaces = listOf("missing_en/x.pdf", "zimgit-food-preparation_en/Food Preparation (12).pdf"), collection = "granger-reading-editions")
        val orphan = book("re-orphan", replaces = listOf("nowhere_en/x.pdf"), collection = "granger-reading-editions")
        val set = BookSet(id = "granger-reading-editions", books = listOf(rigging, canning, orphan))
        val c = catalog(listOf(knots, food), books = listOf(book("homer", domain = "literature")), sets = listOf(set))
        assertEquals("making", LibraryShelves.editionShelf(rigging, c))
        assertEquals("food", LibraryShelves.editionShelf(canning, c), "the first replaced pack the catalog lists")
        assertNull(LibraryShelves.editionShelf(orphan, c))
        assertNull(LibraryShelves.editionShelf(book("homer"), c), "a book that replaces nothing")
        assertEquals(listOf("re-canning"), LibraryShelves.editions(c, "food").map { it.id })
        assertEquals(listOf("re-rigging"), LibraryShelves.editions(c, "making").map { it.id })
    }

    @Test fun theWholePackForAWikipediaArticleIsItsSetsDefaultSlice() {
        val c = catalog(
            listOf(
                pack("wp_top_maxi", zimName = "wikipedia_en_top", flavour = "maxi", set = "wikipedia_en", rank = 2, size = 7_000_000_000, featured = true),
                pack("wp_100_maxi", zimName = "wikipedia_en_100", flavour = "maxi", set = "wikipedia_en", rank = 1, size = 5_000_000),
                pack("wp_all_maxi", zimName = "wikipedia_en_all", flavour = "maxi", set = "wikipedia_en", rank = 3, size = 110_000_000_000),
            ),
        )
        assertEquals("wp_top_maxi", LibraryShelves.wholePackForWikipedia(c, "en")?.id, "the featured slice that fits")
        assertNull(LibraryShelves.wholePackForWikipedia(c, "es"))
        assertNull(LibraryShelves.wholePackForWikipedia(null, "en"))
    }

    private val wikipedia = catalog(
        listOf(
            pack("wp_top_maxi", zimName = "wikipedia_en_top", flavour = "maxi", set = "wikipedia_en", rank = 2, size = 7_000_000_000, featured = true),
            pack("wp_top_nopic", zimName = "wikipedia_en_top", flavour = "nopic", set = "wikipedia_en", rank = 2, size = 2_700_000_000, featured = true),
            pack("wp_100", zimName = "wikipedia_en_100", set = "wikipedia_en", rank = 1, size = 333_000_000, featured = true),
            pack("wp_1m_maxi", zimName = "wikipedia_en_top1m", flavour = "maxi", set = "wikipedia_en", rank = 3, size = 49_000_000_000),
            pack("wp_1m_nopic", zimName = "wikipedia_en_top1m", flavour = "nopic", set = "wikipedia_en", rank = 3, size = 17_000_000_000),
            pack("wp_all_maxi", zimName = "wikipedia_en_all", flavour = "maxi", set = "wikipedia_en", rank = 4, size = 127_000_000_000),
        ),
    )

    /** Walkthrough 1: the starter's 100 articles on the phone don't hide Keep the whole pack for an article read online. */
    @Test fun aSmallerSliceOnThePhoneStillOffersTheDefault() {
        val none = LibraryShelves.wholePackOffer(wikipedia, "en", emptySet()) { false }
        assertEquals("wp_top_maxi", none?.id)
        assertEquals(7_000_000_000L, none?.sizeBytes)
        assertEquals("wp_top_maxi", LibraryShelves.wholePackOffer(wikipedia, "en", setOf("wikipedia_en_100")) { false }?.id)
    }

    @Test fun theDefaultOnThePhoneOffersTheNextSliceUpInTheSamePictures() {
        assertEquals("wp_1m_maxi", LibraryShelves.wholePackOffer(wikipedia, "en", setOf("wikipedia_en_top")) { false }?.id)
        assertEquals("wp_all_maxi", LibraryShelves.wholePackOffer(wikipedia, "en", setOf("wikipedia_en_top1m")) { false }?.id)
        assertNull(LibraryShelves.wholePackOffer(wikipedia, "en", setOf("wikipedia_en_all")) { false }, "nothing bigger")
    }

    @Test fun theOfferComingAlreadyIsNotOfferedAgain() {
        assertNull(LibraryShelves.wholePackOffer(wikipedia, "en", emptySet()) { it == "wp_top_maxi" })
        assertNull(LibraryShelves.wholePackOffer(null, "en", emptySet()) { false })
        assertNull(LibraryShelves.wholePackOffer(wikipedia, "es", emptySet()) { false })
    }

    /** Walkthrough 1: an online article opened before the catalog has loaded still gets its whole-pack offer. */
    @Test fun theLookupWaitsForTheCatalogAndNamesTheArticlesSource() = kotlinx.coroutines.test.runTest {
        val state = kotlinx.coroutines.flow.MutableStateFlow(app.granger.core.catalog.CatalogState())
        val logged = mutableListOf<String>()
        val lookup = WholePackLookup(state, installedZims = { setOf("wikipedia_en_100") }, coming = { emptySet() }, log = { logged += it })
        val offer = async { lookup.of("wikipedia_en_online") }
        kotlinx.coroutines.yield()
        state.value = app.granger.core.catalog.CatalogState(wikipedia)
        assertEquals("wp_top_maxi", offer.await()?.id)
        assertNull(lookup.of("wikipedia_en_top_maxi"), "a pack's own article has nothing to offer")
        assertNull(WholePackLookup(state, { setOf("wikipedia_en_all") }, { emptySet() }, log = { logged += it }).of("wikipedia_en_online"))
        assertTrue(logged.single().contains("wikipedia_en_online"), "why there's none is logged")
    }

    /** Walkthrough 1: nothing under about 100 MB opens as its parts; the 100 MB line sits beside the 20 GB one. */
    @Test fun aPackUnder100MbIsOneItemNotItsParts() {
        assertEquals(100_000_000L, LibraryShelves.DIVIDE_BYTES)
        assertTrue(LibraryShelves.DIVIDE_BYTES < LibraryShelves.VERY_LARGE_BYTES)
        val gbooks = listOf(app.granger.core.catalog.SidecarEntry(kind = app.granger.core.catalog.SidecarEntry.GBOOKS, url = "https://x/p.gbooks", sha256 = "0".repeat(64), sizeBytes = 1))
        val canning = pack("usda-2015_en", domain = "food", size = 19_787_133).copy(sidecars = gbooks)
        val foodPrep = pack("zimgit-food-preparation_en", domain = "food", size = 97_822_565).copy(sidecars = gbooks)
        val postDisaster = pack("zimgit-post-disaster_en", domain = "food", size = 644_665_513).copy(sidecars = gbooks)
        val survivor = pack("survivorlibrary.com_en_all", domain = "food", size = 220_347_600_505).copy(sidecars = gbooks)
        assertFalse(LibraryShelves.browsesAsParts(canning), "USDA's canning guide, 20 MB in eight parts, is one item")
        assertFalse(LibraryShelves.browsesAsParts(foodPrep))
        assertTrue(LibraryShelves.browsesAsParts(postDisaster))
        assertTrue(LibraryShelves.browsesAsParts(survivor), "Survivor Library's sections stay")
        assertFalse(LibraryShelves.browsesAsParts(pack("big", size = 500_000_000)), "no book list, nothing to browse")
        assertFalse(LibraryShelves.browsesAsParts(null))
        assertFalse(LibraryShelves.dividesIntoParts(99_999_999))
        assertTrue(LibraryShelves.dividesIntoParts(100_000_000))
    }

    private fun row(key: String, bytes: Long, mark: Availability? = null, editionId: String? = null, editionBytes: Long = 0) = RemoteBookRow(
        key = key, bookId = "book:kiwix:p/$key", title = key, author = "", bytes = bytes, format = BookFormat.PDF, mark = mark,
        edition = editionId, editionId = editionId, editionBytes = editionBytes, readable = true,
    )

    @Test fun aSectionKeepCountsTheBooksNotHereAndTheirSize() {
        val keep = SectionKeep.of(
            "Medicine",
            listOf(row("a", 10), row("b", 20, mark = Availability.OnPhone(full = true)), row("c", 30, mark = Availability.Saved), row("d", 99, editionId = "re-d", editionBytes = 5)),
        )
        assertEquals(3, keep.count)
        assertEquals(45L, keep.bytes, "a reading edition counts at its own size; a kept book not at all")
        assertEquals(listOf("a", "c", "d"), keep.keys)
    }

    @Test fun aSectionWithoutSizesSaysOnlyItsCount() {
        val keep = SectionKeep.of("Blacksmithing", listOf(row("a", 10), row("b", 0)))
        assertEquals(2, keep.count)
        assertNull(keep.bytes, "a book with no size: count and ask first")
    }

    @Test fun aBarePlateTakesItsSubjectsColourOrOneSteadyForItsKey() {
        val room = QuiltPlate("health.x", "Anatomy", room = app.granger.core.library.Facet("health", "x", "Anatomy", "Anatomía"))
        assertEquals(ShelfTint.RUST, PlateTints.of(room))
        assertEquals(ShelfTint.UMBER, PlateTints.of(QuiltPlate("book", "Iliad", bookId = "book:granger:iliad")))
        val a = QuiltPlate("pack/A/Moon", "Moon", packId = "pack", path = "A/Moon")
        assertEquals(PlateTints.of(a), PlateTints.of(a.copy(title = "Luna")), "picked by key, steadily")
        val tints = (0 until 40).map { PlateTints.of(QuiltPlate("pack/A/T$it", "T$it")) }.toSet()
        assertTrue(tints.size > 3, "not one colour")
    }
}
