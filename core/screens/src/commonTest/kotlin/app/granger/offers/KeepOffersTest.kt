package app.granger.offers

import app.granger.core.catalog.Catalog
import app.granger.core.catalog.CatalogItem
import app.granger.core.catalog.CatalogSource
import app.granger.core.catalog.CatalogState
import app.granger.core.catalog.Onboarding
import app.granger.core.catalog.PackEntry
import app.granger.core.downloads.DownloadLive
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadSpec
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.Downloads
import app.granger.core.downloads.EnqueueResult
import app.granger.core.library.HistoryEntry
import app.granger.core.library.Pack
import app.granger.core.library.PackStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Plan GX: Wiktionary (G19), the region's map (G21) and WikiMed (G22), each offered once with its size. */
@OptIn(ExperimentalCoroutinesApi::class)
class KeepOffersTest {
    private fun pack(
        id: String, title: String = id, domain: String = "", zimName: String = id, size: Long = 1_000_000, language: String = "en",
        flavour: String = "", featured: Boolean = false, family: String = "", subjectOf: String = "",
    ) = PackEntry(
        id = id, title = title, category = "Other", language = language, sizeBytes = size, sha256 = "0".repeat(64),
        urls = listOf("https://download.kiwix.org/zim/other/$id.zim"), snapshotDate = "2026-11-01", license = "CC-BY-SA",
        hasFulltextIndex = true, zimUuid = "u-$id", zimName = zimName, domain = domain, flavour = flavour, featured = featured,
        family = family, subjectOf = subjectOf,
    )

    private val wikimedNopic = pack("wikipedia_en_medicine_nopic", "WikiMed (no pictures)", "medicine", "wikipedia_en_medicine", 1_047_708_415, flavour = "nopic", featured = true, family = "wikipedia", subjectOf = "wikipedia_en")
    private val wikimedMaxi = pack("wikipedia_en_medicine_maxi", "WikiMed", "medicine", "wikipedia_en_medicine", 1_864_000_000, flavour = "maxi", featured = true, family = "wikipedia", subjectOf = "wikipedia_en")
    private val wikimedEs = pack("wikipedia_es_medicine_nopic", "WikiMed en español", "medicine", "wikipedia_es_medicine", 171_000_000, "es", "nopic", true, "wikipedia", "wikipedia_es")
    private val nhs = pack("nhs.uk_en_medicines", "NHS medicines", "medicine", size = 15_000_000)
    private val wiktEn = pack("wiktionary_en_all_nopic", "Wiktionary", "reference", "wiktionary_en_all", 9_156_000_000, flavour = "nopic", featured = true)
    private val wiktEnSimple = pack("wiktionary_en-simple_all_nopic", "Simple Wiktionary", "reference", "wiktionary_en-simple_all", 31_000_000, flavour = "nopic")
    private val wiktEs = pack("wiktionary_es_all_nopic", "Wikcionario", "reference", "wiktionary_es_all", 655_000_000, "es", "nopic", true)
    private val peru = pack("maps_en_peru", "Peru", "maps", size = 543_000_000, family = "maps")
    private val usa = pack("maps_en_united-states-of-america", "United States of America", "maps", size = 16_601_000_000, family = "maps")
    private val southAmerica = pack("maps_en_south-america", "South America", "maps", size = 5_461_000_000, family = "maps")

    private val catalog = Catalog(
        formatVersion = 1, generatedAt = "2026-11-01T00:00:00Z",
        packs = listOf(wikimedNopic, wikimedMaxi, wikimedEs, nhs, wiktEn, wiktEnSimple, wiktEs, peru, usa, southAmerica),
        onboarding = Onboarding(larger = listOf(southAmerica.id)),
    )

    private fun installed(entry: PackEntry) = Pack(
        id = "uuid-${entry.id}", filePath = "/p/${entry.id}.zim", title = entry.title, description = "", language = entry.language, date = "2026-11-01",
        sizeBytes = entry.sizeBytes, hasFulltextIndex = true, status = PackStatus.OK, addedAt = 0, name = entry.zimName,
    )

    private fun record(id: String, state: DownloadState) = DownloadRecord(
        itemId = id, hash = "0".repeat(64), kind = app.granger.core.downloads.ItemKind.PACK, title = id, urls = listOf("https://example.org/$id"),
        sizeBytes = 1, filePath = "/v/$id", snapshotDate = "", wifiOnly = false, state = state, createdAt = 0, updatedAt = 0,
    )

    // --- The picks ---

    @Test fun wikiMedIsTheMainLanguagesNoPicturesFlavour() {
        assertEquals(wikimedNopic.id, KeepOffers.wikiMedFor(catalog, "en", emptySet(), emptyList())?.id)
        assertEquals(wikimedEs.id, KeepOffers.wikiMedFor(catalog, "es", emptySet(), emptyList())?.id)
        assertEquals(wikimedNopic.id, KeepOffers.wikiMedFor(catalog, "sw", emptySet(), emptyList())?.id, "no WikiMed in Swahili: English's")
    }

    @Test fun wikiMedIsntOfferedWhenAnyFlavourIsKeptOrComing() {
        assertNull(KeepOffers.wikiMedFor(catalog, "en", setOf("wikipedia_en_medicine"), emptyList()))
        assertNull(KeepOffers.wikiMedFor(catalog, "en", emptySet(), listOf(record(wikimedMaxi.id, DownloadState.QUEUED))))
        assertNotNull(KeepOffers.wikiMedFor(catalog, "en", emptySet(), listOf(record(wikimedNopic.id, DownloadState.FAILED))), "a failed try is offered again")
    }

    @Test fun theWiktionaryOfferedIsTheMainLanguagesFeaturedOne() {
        assertEquals(wiktEn.id, KeepOffers.wiktionaryFor(catalog, "en", emptySet(), emptyList())?.id)
        assertEquals(wiktEs.id, KeepOffers.wiktionaryFor(catalog, "es", emptySet(), emptyList())?.id)
        assertNull(KeepOffers.wiktionaryFor(catalog, "en", setOf("wiktionary_es_all"), emptyList()), "any Wiktionary kept: Define uses it")
    }

    @Test fun theMapIsThePhonesCountrys() {
        assertEquals(peru.id, KeepOffers.mapFor(catalog, "PE", emptySet(), emptyList())?.id)
        assertEquals(usa.id, KeepOffers.mapFor(catalog, "US", emptySet(), emptyList())?.id, "titled differently: the alias")
        assertNull(KeepOffers.mapFor(catalog, "", emptySet(), emptyList()))
        assertNull(KeepOffers.mapFor(catalog, "FR", emptySet(), emptyList()), "no pack for France in this catalog")
        assertNull(KeepOffers.mapFor(catalog, "PE", setOf(peru.zimName), emptyList()))
    }

    // --- The engine ---

    private class Prefs : KeepOfferPrefs {
        val done = HashSet<KeepOfferKind>()
        override fun answered(kind: KeepOfferKind) = kind in done
        override fun setAnswered(kind: KeepOfferKind) { done += kind }
    }

    private class FakeCatalog(c: Catalog?) : CatalogSource {
        override val state: StateFlow<CatalogState> = MutableStateFlow(CatalogState(catalog = c))
        override suspend fun load() = Unit
        override suspend fun refresh() = Unit
    }

    private class FakeDownloads : Downloads {
        val queued = ArrayList<String>()
        override val records = MutableStateFlow<List<DownloadRecord>>(emptyList())
        override val paused: StateFlow<Boolean> = MutableStateFlow(false)
        override val live: Flow<DownloadLive> = emptyFlow()
        override suspend fun enqueue(item: CatalogItem, volumeRoot: String, wifiOnly: Boolean): EnqueueResult { queued += item.id; return EnqueueResult.Queued }
        override suspend fun enqueue(spec: DownloadSpec, volumeRoot: String, wifiOnly: Boolean) = EnqueueResult.Queued
        override suspend fun enqueueGroup(groupId: String, specs: List<DownloadSpec>, volumeRoot: String, wifiOnly: Boolean, next: Boolean) = EnqueueResult.Queued
        override suspend fun retry(itemId: String) = Unit
        override suspend fun cancel(itemId: String) = Unit
        override suspend fun remove(itemId: String) = Unit
        override suspend fun removeVersion(itemId: String, hash: String) = Unit
        override suspend fun repair(itemId: String) = Unit
        override suspend fun recordCheck(itemId: String, hash: String, verified: Boolean) = Unit
        override suspend fun setWifiOnly(wifiOnly: Boolean) = Unit
        override suspend fun recover() = Unit
        override suspend fun pause() = Unit
        override suspend fun resume() = Unit
        override suspend fun downloadNext(itemId: String) = Unit
        override suspend fun cancelGroup(groupId: String) = Unit
        override suspend fun removeGroup(groupId: String) = Unit
        override suspend fun retryGroup(groupId: String) = Unit
    }

    private class Rig(scope: TestScope, catalog: Catalog?, packs: List<Pack> = emptyList(), lang: String = "en", country: String = "PE") {
        val prefs = Prefs()
        val downloads = FakeDownloads()
        val history = MutableStateFlow(listOf(HistoryEntry("old", "Cancer", "Cancer", 100)))
        val installedPacks = MutableStateFlow(packs)
        val offers = KeepOffers(
            prefs, FakeCatalog(catalog), installedPacks, downloads, { listOf(lang) }, { country }, history,
            root = { "/root" }, wifiOnly = { false }, scope = scope.backgroundScope,
        )
    }

    @Test fun theMapsShelfOffersTheMapOnceAndKeepQueuesIt() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, catalog)
        rig.offers.shelfOpened("maps")
        val offer = assertNotNull(rig.offers.offer.value)
        assertEquals(KeepOfferKind.MAP, offer.kind)
        assertEquals("Peru", offer.title)
        assertEquals(543_000_000, offer.bytes)
        rig.offers.answer(offer, keep = true)
        assertNull(rig.offers.offer.value)
        assertEquals(listOf(peru.id), rig.downloads.queued)
        rig.offers.outfittingOpened()
        assertNull(rig.offers.offer.value, "answered: never again")
    }

    @Test fun notNowIsRememberedToo() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, catalog)
        rig.offers.outfittingOpened()
        rig.offers.answer(assertNotNull(rig.offers.offer.value), keep = false)
        assertTrue(KeepOfferKind.MAP in rig.prefs.done)
        assertTrue(rig.downloads.queued.isEmpty())
        rig.offers.shelfOpened("maps")
        assertNull(rig.offers.offer.value)
    }

    @Test fun theMedicineShelfOffersWikiMed() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, catalog)
        rig.offers.shelfOpened("medicine")
        val offer = assertNotNull(rig.offers.offer.value)
        assertEquals(KeepOfferKind.MEDICINE, offer.kind)
        assertEquals("WikiMed", offer.title)
        assertEquals(wikimedNopic.id, offer.entry.id)
    }

    @Test fun theFirstMedicalArticleOffersWikiMedButNotWhatHistoryAlreadyHeld() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, catalog)
        assertNull(rig.offers.offer.value, "Cancer was read before: it doesn't count")
        rig.history.value = listOf(HistoryEntry("wikipedia_en_online", "Paris", "Paris", 200)) + rig.history.value
        assertNull(rig.offers.offer.value, "not medical")
        rig.history.value = listOf(HistoryEntry("wikipedia_en_online", "Asthma", "Asthma", 300)) + rig.history.value
        assertEquals(KeepOfferKind.MEDICINE, rig.offers.offer.value?.kind)
    }

    @Test fun anArticleFromAMedicinePackCountsWhateverItsTitle() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, catalog, packs = listOf(installed(nhs)))
        rig.history.value = listOf(HistoryEntry("uuid-${nhs.id}", "Paracetamol", "Paracetamol", 300)) + rig.history.value
        assertEquals(KeepOfferKind.MEDICINE, rig.offers.offer.value?.kind)
    }

    @Test fun nothingIsOfferedBeforeTheCatalogLoadsOrForWhatsKept() = runTest(UnconfinedTestDispatcher()) {
        assertNull(Rig(this, null).also { it.offers.shelfOpened("maps") }.offers.offer.value)
        val kept = Rig(this, catalog, packs = listOf(installed(peru)))
        kept.offers.shelfOpened("maps")
        assertNull(kept.offers.offer.value)
        kept.offers.shelfOpened("science")
        assertNull(kept.offers.offer.value, "other shelves offer nothing")
    }

    @Test fun theDictionaryOfferIsWiktionaryUntilAnswered() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, catalog, lang = "es")
        val offer = assertNotNull(rig.offers.dictionaryOffer())
        assertEquals(wiktEs.id, offer.entry.id)
        assertEquals(655_000_000, offer.bytes)
        assertNull(rig.offers.offer.value, "the dictionary's offer sits in its sheet, not the dialog")
        rig.offers.answer(offer, keep = false)
        assertNull(rig.offers.dictionaryOffer())
    }
}
