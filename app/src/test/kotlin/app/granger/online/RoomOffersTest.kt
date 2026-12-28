package app.granger.online

import app.granger.core.catalog.PackEntry
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Plan O2 Task 6: what "Keep this room" offers. */
class RoomOffersTest {
    private val ranked = listOf("wikipedia_en_online" to "Nile", "wikipedia_en_top_maxi" to "Amazon_River", "wikipedia_en_online" to "Danube")
    private val packs = listOf(
        pack("nhs_medicines", "NHS Medicines A to Z", 15_000_000L, "medicine"),
        pack("wikipedia_en_medicine_maxi", "WikiMed", 2_000_000_000L, "medicine"),
        pack("wikipedia_en_medicine_mini", "WikiMed (small)", 400_000_000L, "medicine"),
        pack("cooking", "Cooking", 90_000_000L, "food"),
    )

    /** As the catalog has them (GRA-221): the Spanish history pack is the smaller. */
    private val histories = listOf(
        pack("wikipedia_es_history_nopic", "Historia por Wikipedia", 196_000_000L, "thought", "es"),
        pack("wikipedia_en_history_nopic", "History by Wikipedia", 771_000_000L, "thought"),
    )

    private fun pack(id: String, title: String, size: Long, domain: String, language: String = "en", sample: Boolean = false) = PackEntry(
        id = id, title = title, category = "", language = language, sizeBytes = size, sha256 = "", urls = emptyList(),
        snapshotDate = "", license = "", hasFulltextIndex = true, zimUuid = id, zimName = id, domain = domain, sample = sample,
    )

    private fun offered(packs: List<PackEntry>, subject: String, vararg languages: String) =
        RoomOffers.build(emptyList(), { _, _ -> false }, true, packs, subject, languages.toList())?.pack?.id

    @Test fun thePackIsInTheLibrarysLanguage() {
        assertThat(offered(histories, "religion", "en")).isEqualTo("wikipedia_en_history_nopic")
        assertThat(offered(histories, "religion", "es")).isEqualTo("wikipedia_es_history_nopic")
        // Both ticked: the main one's, though the other is smaller.
        assertThat(offered(histories, "religion", "en", "es")).isEqualTo("wikipedia_en_history_nopic")
        assertThat(offered(histories, "religion", "es", "en")).isEqualTo("wikipedia_es_history_nopic")
        // None in the main language: the next one's. None in any: no pack.
        assertThat(offered(histories.take(1), "religion", "en", "es")).isEqualTo("wikipedia_es_history_nopic")
        assertThat(offered(histories.take(1), "religion", "en")).isNull()
        // A pack in many languages is in each; a sample is never offered.
        assertThat(offered(listOf(pack("ifixit", "iFixit", 1L, "making", "en,es")), "technology", "es")).isEqualTo("ifixit")
        assertThat(offered(listOf(pack("wikipedia_en_ray-charles_maxi", "Sample", 1L, "literature", sample = true)), "literature", "en")).isNull()
    }

    @Test fun readyOfflinesSubjectPacksAreInTheLibrarysLanguage() {
        assertThat(SubjectPacks.smallestEach(histories, listOf("en")).map { it.first.id to it.second }).containsExactly("wikipedia_en_history_nopic" to "religion")
        assertThat(SubjectPacks.smallestEach(histories, listOf("es")).map { it.first.id to it.second }).containsExactly("wikipedia_es_history_nopic" to "religion")
    }

    @Test fun onlineArticlesNotYetKeptWithTheirSize() {
        val o = RoomOffers.build(ranked, isKept = { _, t -> t == "Danube" }, keepsPictures = true, packs = emptyList(), subjectId = "places", languages = listOf("en"))!!
        // The pack's article is on the phone already; Danube is kept.
        assertThat(o.articles).containsExactly("en" to "Nile")
        assertThat(o.estimateBytes).isEqualTo(RoomOffers.EACH_WITH_PICTURES)
        assertThat(o.pack).isNull()
        assertThat(RoomOffers.build(ranked, { _, _ -> false }, keepsPictures = false, emptyList(), "places", listOf("en"))!!.estimateBytes).isEqualTo(2 * RoomOffers.EACH_TEXT)
    }

    @Test fun aWikipediaSubjectPackIsOfferedFirstTheSmallestOfThem() {
        val o = RoomOffers.build(emptyList(), { _, _ -> false }, true, packs, "health", listOf("en"))!!
        // Not the smallest pack on the subject (NHS medicines): WikiMed covers a room.
        assertThat(o.pack).isEqualTo(PackOffer("wikipedia_en_medicine_mini", "WikiMed (small)", 400_000_000L))
        assertThat(RoomOffers.build(emptyList(), { _, _ -> false }, true, packs, "food", listOf("en"))!!.pack!!.id).isEqualTo("cooking")
        assertThat(o.articles).isEmpty()
    }

    @Test fun nothingToOfferIsNull() {
        assertThat(RoomOffers.build(listOf("wikipedia_en_top_maxi" to "Nile"), { _, _ -> false }, true, packs, "places", listOf("en"))).isNull()
    }
}
