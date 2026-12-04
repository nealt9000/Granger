package app.granger.search

import app.granger.core.catalog.Catalog
import app.granger.core.catalog.PackEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Plan GX, G23: the packs that would answer a search that found little in what's kept. */
class PackPointersTest {
    private fun pack(
        id: String, title: String, domain: String, zimName: String = id, size: Long = 100_000_000, language: String = "en",
        flavour: String = "", featured: Boolean = false, family: String = "", subjectOf: String = "", set: String = "", rank: Int = 0,
        label: String = "",
    ) = PackEntry(
        id = id, title = title, category = "Other", language = language, sizeBytes = size, sha256 = "0".repeat(64),
        urls = listOf("https://download.kiwix.org/zim/other/${id}_2026-10.zim"), snapshotDate = "2026-11-01", license = "CC-BY-SA",
        hasFulltextIndex = true, zimUuid = "u-$id", zimName = zimName, domain = domain, flavour = flavour, featured = featured,
        family = family, subjectOf = subjectOf, setId = set, setRank = rank, setLabel = label,
    )

    private val wikimed = pack("wikipedia_en_medicine_nopic", "WikiMed (no pictures)", "medicine", "wikipedia_en_medicine", 1_047_708_415, flavour = "nopic", featured = true, family = "wikipedia", subjectOf = "wikipedia_en")
    private val voyage = pack("wikivoyage_en_all_nopic", "Wikivoyage: The whole world", "maps", "wikivoyage_en_all", 272_000_000, flavour = "nopic", featured = true, family = "wikivoyage")
    private val chemistry = pack("wikipedia_en_chemistry_maxi", "Chemistry (Wikipedia)", "science", "wikipedia_en_chemistry", 383_000_000, flavour = "maxi", featured = true, family = "wikipedia", subjectOf = "wikipedia_en")
    private val chemQa = pack("chemistry.stackexchange.com_en_all", "Chemistry Q&A", "science", size = 419_000_000, family = "stack_exchange")
    private val top = pack("wikipedia_en_top_nopic", "Wikipedia: Best 50,000 articles", "reference", "wikipedia_en_top", 2_745_000_000, flavour = "nopic", featured = true, family = "wikipedia", set = "wikipedia_en", rank = 2, label = "Best 50,000 articles")
    private val esTop = pack("wikipedia_es_top_nopic", "Wikipedia en español: Los 50.000 mejores artículos", "reference", "wikipedia_es_top", 1_209_000_000, "es", "nopic", true, "wikipedia", set = "wikipedia_es", rank = 2, label = "Los 50.000 mejores artículos")
    private val wikt = pack("wiktionary_en_all_nopic", "Wiktionary", "reference", "wiktionary_en_all", 9_156_000_000, flavour = "nopic", featured = true)
    private val peru = pack("maps_en_peru", "Peru", "maps", family = "maps")

    private val catalog = Catalog(formatVersion = 1, generatedAt = "2026-11-01T00:00:00Z", packs = listOf(wikimed, voyage, chemistry, chemQa, top, esTop, wikt, peru))

    private fun find(q: String, zims: Set<String> = emptySet(), coming: Set<String> = emptySet(), dismissed: Set<String> = emptySet(), subjects: List<String> = emptyList(), langs: List<String> = listOf("en")) =
        PackPointers.find(catalog, q, langs, zims, coming, dismissed, subjects)

    @Test fun littleIsFewerThanThreeKeptResults() {
        assertTrue(PackPointers.little(0))
        assertTrue(PackPointers.little(2))
        assertTrue(!PackPointers.little(3))
    }

    @Test fun aMedicalQueryNamesWikiMedFirstWithItsSize() {
        val found = find("asthma inhaler")
        assertEquals(wikimed.id, found.first().entry.id)
        assertEquals(PointerWhy.MEDICAL, found.first().why)
        assertEquals("WikiMed", found.first().title)
        assertEquals(1_047_708_415, found.first().bytes)
        assertEquals("https://library.kiwix.org/content/wikipedia_en_medicine_nopic_2026-10/", found.first().previewUrl)
    }

    @Test fun theTopHitsTopicRecordNamesItsShelfsLead() {
        val found = find("Machu Picchu", subjects = listOf("places", "history"))
        assertEquals(voyage.id, found.first().entry.id)
        assertEquals(PointerWhy.TOPIC, found.first().why)
    }

    @Test fun aWordOfAPacksNameNamesIt() {
        val found = find("chemistry of salt")
        assertEquals(listOf(chemistry.id, chemQa.id), found.filter { it.why == PointerWhy.WORDS }.map { it.entry.id }, "featured and a Wikipedia subject first")
    }

    @Test fun theLanguagesWikipediaComesLastWhenNoneOfItIsKept() {
        val found = find("battle of hastings")
        assertEquals(PointerWhy.WIKIPEDIA, found.last().why)
        assertEquals("Wikipedia: Best 50,000 articles", found.last().title)
        assertTrue(find("battle of hastings", zims = setOf("wikipedia_en_top")).none { it.why == PointerWhy.WIKIPEDIA })
    }

    @Test fun aClearlySpanishQueryNamesSpanishPacks() {
        val found = find("¿cuál es la capital de Perú?")
        assertEquals(esTop.id, found.single().entry.id)
    }

    @Test fun keptComingAndDismissedPacksAreNeverNamedAndMapsAreLeftToTheMapOffer() {
        assertTrue(find("asthma", zims = setOf("wikipedia_en_medicine")).none { it.entry.id == wikimed.id })
        assertTrue(find("asthma", coming = setOf(wikimed.id)).none { it.entry.id == wikimed.id })
        assertTrue(find("asthma", dismissed = setOf("wikipedia_en_medicine")).none { it.entry.id == wikimed.id })
        assertTrue(find("battle", dismissed = setOf("wikipedia_en")).none { it.why == PointerWhy.WIKIPEDIA }, "✕ on a set covers its slices")
        assertTrue(find("peru travel").none { it.entry.id == peru.id })
    }

    @Test fun atMostThreeAreNamed() {
        assertTrue(find("chemistry asthma travel dictionary").size <= PackPointers.MAX)
        assertTrue(find("").isEmpty())
    }
}
