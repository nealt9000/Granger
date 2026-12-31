package app.granger.online

import app.granger.core.catalog.LanguageRooms
import app.granger.core.catalog.PackEntry
import app.granger.core.catalog.RoomCoverage
import app.granger.core.catalog.RoomHeld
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

    /** A room of 100 articles: history holds 3, the general pack 40 (2 of them history's), mythology is hand-picked. */
    private val coverage = RoomCoverage(
        version = 1,
        languages = mapOf(
            "en" to LanguageRooms(
                packs = listOf("wikipedia_en_history", "wikipedia_en_top1m"),
                general = listOf("wikipedia_en_top1m"),
                rooms = mapOf("religion.myths" to RoomHeld(total = 100, held = listOf(listOf(1L, 1L), listOf(2L, 38L), listOf(3L, 2L)))),
            ),
        ),
        also = mapOf("religion.myths" to listOf("mythology")),
    )
    private val roomPacks = listOf(
        flavoured("wikipedia_en_history", "maxi", 1900L), flavoured("wikipedia_en_history", "nopic", 700L),
        flavoured("wikipedia_en_top1m", "nopic", 22_000L), flavoured("wikipedia_en_top1m", "mini", 5_000L),
        pack("mythology", "Mythology Q&A", 31L, "thought"),
    )

    private fun flavoured(zim: String, flavour: String, size: Long) =
        pack("${zim}_$flavour", zim, size, "thought").copy(zimName = zim, flavour = flavour)

    private fun room(installed: Set<String> = emptySet(), languages: List<String> = listOf("en"), coverage: RoomCoverage? = this.coverage) =
        RoomOffers.build(emptyList(), { _, _ -> false }, true, roomPacks, "religion", languages, "myths", coverage, installed)

    @Test fun aRoomsPacksSayHowMuchOfItTheyHold() {
        val share = room()!!.share!!
        // No pictures, not the bigger flavour, and never mini.
        assertThat(share.subject.map { it.id to it.percent }).containsExactly("wikipedia_en_history_nopic" to 3)
        assertThat(share.general.map { it.id to it.percent }).containsExactly("wikipedia_en_top1m_nopic" to 40)
        assertThat(share.also.map { it.id to it.percent }).containsExactly("mythology" to null)
        assertThat(share.generalFirst).isTrue()
        assertThat(share.have).isEqualTo(0)
        val both = setOf("wikipedia_en_history_nopic", "wikipedia_en_top1m_nopic", "mythology")
        // What both hold counts once.
        assertThat(share.together(both)).isEqualTo(41)
        assertThat(share.sizeOf(both)).isEqualTo(22_731L)
    }

    @Test fun whatIsOnThePhoneCountsAndIsNotOffered() {
        val share = room(installed = setOf("wikipedia_en_top1m"))!!.share!!
        assertThat(share.have).isEqualTo(40)
        assertThat(share.general).isEmpty()
        assertThat(share.together(setOf("wikipedia_en_history_nopic"))).isEqualTo(41)
    }

    @Test fun aRoomWithoutTheCatalogsFiguresOffersNoPack() {
        assertThat(room(coverage = null)).isNull()
        assertThat(room(coverage = coverage.copy(version = 2))).isNull()
        // Nothing counted in Spanish, and the Q&A pack is in English.
        assertThat(room(languages = listOf("es"))).isNull()
    }

    @Test fun nothingToOfferIsNull() {
        assertThat(RoomOffers.build(listOf("wikipedia_en_top_maxi" to "Nile"), { _, _ -> false }, true, packs, "places", listOf("en"))).isNull()
    }
}
