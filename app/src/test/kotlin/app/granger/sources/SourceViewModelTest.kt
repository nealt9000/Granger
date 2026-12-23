package app.granger.sources

import app.granger.resolve
import app.granger.DENSE_RETRIEVAL
import app.granger.FakeBookshelf
import app.granger.FakeCatalogSource
import app.granger.bookEntry
import app.granger.SHA_B
import app.granger.FakeDownloads
import app.granger.FakeLibrary
import app.granger.FakePrefs
import app.granger.FakeVolumes
import app.granger.MainDispatcherRule
import app.granger.catalogOf
import app.granger.asbSet
import app.granger.core.library.BookIds
import app.granger.core.library.BookOrigin
import app.granger.core.ai.DeviceTier
import app.granger.core.catalog.CatalogError
import app.granger.core.catalog.CatalogState
import app.granger.core.catalog.Copy
import app.granger.core.catalog.Domain
import app.granger.core.catalog.downloadBytes
import app.granger.core.catalog.Preset
import app.granger.core.catalog.Readiness
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.EnqueueResult
import app.granger.core.downloads.ItemKind
import app.granger.core.catalog.VectorsEntry
import app.granger.modelEntry
import app.granger.core.catalog.ModelRole
import app.granger.pack
import app.granger.packEntry
import app.granger.record
import app.granger.volume
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.granger.UiText
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SourceViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    /** The view model's words in English, as the screen shows them. */
    private fun UiText?.en(): String? = this?.resolve(context)

    private val med = packEntry("med", category = "Medical")
    private val top = packEntry("top", category = "Reference")
    private val voyage = packEntry("voyage", category = "Regional")
    private val e2b = modelEntry("e2b")
    private val catalog = FakeCatalogSource(
        catalogOf(
            packs = listOf(voyage, top, med),
            models = listOf(e2b),
            presets = listOf(Preset("starter", "Starter", listOf("e2b", "med", "top", "voyage"))),
        ),
    )
    private val downloads = FakeDownloads()
    private val library = FakeLibrary()
    private val bookshelf = FakeBookshelf()
    private val volumes = FakeVolumes(listOf(volume("/internal", "Internal storage"), volume("/sd", "SD card")))
    private val prefs = FakePrefs()

    private fun TestScope.viewModel(
        scope: CatalogScope = CatalogScope.GRANGER,
        tier: DeviceTier = DeviceTier.ASK,
    ): SourceViewModel {
        val vm = SourceViewModel(scope, catalog, downloads, library, bookshelf, volumes, prefs, tier, appScope = this, io = main.dispatcher)
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        return vm
    }

    @Test fun loadsTheCachedCatalogThenRefreshes() = runTest(main.dispatcher) {
        viewModel()
        assertThat(catalog.loads).isEqualTo(1)
        assertThat(catalog.refreshes).isEqualTo(1)
    }

    @Test fun categoriesInTheirOrder() = runTest(main.dispatcher) {
        val ui = viewModel().ui.value
        assertThat(ui.sections.map { it.title }).containsExactly("Medical", "Reference", "Regional").inOrder()
        assertThat(ui.sections.map { it.heading.en() }).containsExactly("Medical", "Reference", "Regional").inOrder()
        assertThat(ui.loading).isFalse()
        assertThat(ui.sections[0].rows.single().details.en()).isEqualTo("English · Updated October 2026 · CC BY-SA")
    }

    @Test fun aPackRowCarriesItsCatalogDescription() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = catalogOf(listOf(packEntry("top", description = "The best 50,000 articles"))))
        assertThat(viewModel().ui.value.sections.flatMap { it.rows }.single().description.en()).isEqualTo("The best 50,000 articles")
    }

    @Test fun nonCommercialPackShowsProvidedByKiwix() = runTest(main.dispatcher) {
        val ifixit = packEntry("ifixit", category = "How-to", license = "CC BY-NC-SA 3.0", nonCommercial = true)
        val vm = SourceViewModel(
            CatalogScope.GRANGER, FakeCatalogSource(catalogOf(packs = listOf(ifixit, med))), downloads, library, bookshelf,
            volumes, prefs, DeviceTier.ASK, appScope = this, io = main.dispatcher,
        )
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        val rows = vm.ui.value.sections.flatMap { it.rows }.associateBy { it.id }
        assertThat(rows.getValue("ifixit").details.en()).isEqualTo("English · Updated October 2026 · CC BY-NC-SA · provided by Kiwix")
        assertThat(rows.getValue("med").details.en()).isEqualTo("English · Updated October 2026 · CC BY-SA")
    }

    @Test fun modelsScopeListsTheModelsSection() = runTest(main.dispatcher) {
        val ui = viewModel(CatalogScope.MODELS).ui.value
        assertThat(ui.sections.map { it.title }).containsExactly("AI models")
    }

    @Test fun theEmbedderSaysWhetherResearchUsesIt() = runTest(main.dispatcher) {
        val vm = SourceViewModel(
            CatalogScope.MODELS, FakeCatalogSource(catalogOf(models = listOf(e2b, modelEntry("gemma-embed", ModelRole.EMBEDDER)))),
            downloads, library, bookshelf, volumes, prefs, DeviceTier.ASK, appScope = this, io = main.dispatcher,
        )
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        val rows = vm.ui.value.sections.flatMap { it.rows }.associateBy { it.id }
        assertThat(rows.getValue("gemma-embed").description.en()).isEqualTo(if (DENSE_RETRIEVAL) "Used by Search to find passages by meaning" else "Not used yet")
        assertThat(rows.getValue("e2b").description.en()).isEmpty()
    }

    @Test fun theLargeModelSaysItIsNotUsed() = runTest(main.dispatcher) {
        val vm = SourceViewModel(
            CatalogScope.MODELS, FakeCatalogSource(catalogOf(models = listOf(e2b, modelEntry("e4b", ModelRole.LARGE)))),
            downloads, library, bookshelf, volumes, prefs, DeviceTier.ASK, appScope = this, io = main.dispatcher,
        )
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        val rows = vm.ui.value.sections.flatMap { it.rows }.associateBy { it.id }
        assertThat(rows.getValue("e4b").description.en()).isEqualTo("Not used")
        assertThat(rows.getValue("e4b").status).isEqualTo(ItemStatus.NeedsMoreMemory)
        assertThat(rows.getValue("e2b").description.en()).isEmpty()
    }

    @Test fun onlyItemsInScopeAreListed() = runTest(main.dispatcher) {
        val kiwixPack = packEntry("wiki", category = "Reference", urls = listOf("https://download.kiwix.org/zim/wiki.zim"))
        catalog.mutable.value = CatalogState(catalog = catalogOf(listOf(med, kiwixPack), listOf(e2b)))
        fun ids(scope: CatalogScope) = viewModel(scope).ui.value.sections.flatMap { it.rows }.map { it.id }
        assertThat(ids(CatalogScope.GRANGER)).containsExactly("med")
        assertThat(ids(CatalogScope.KIWIX)).containsExactly("wiki")
        assertThat(ids(CatalogScope.MODELS)).containsExactly("e2b")
    }

    private fun gutenberg(lcc: String, subject: String, size: Long, featured: Boolean = false) = packEntry(
        "gutenberg_en_$lcc", category = "Literature & Drama", size = size,
        urls = listOf("https://download.kiwix.org/zim/gutenberg/gutenberg_en_${lcc}_2026-03.zim"), featured = featured,
        zimName = "gutenberg_en_$lcc",
    ).copy(title = "$subject · Project Gutenberg", family = "gutenberg")

    @Test fun projectGutenbergListsTheSubjectsAToZThenEverythingAndKiwixDoesnt() = runTest(main.dispatcher) {
        val music = gutenberg("lcc-m", "Music and books on music", 3_994_272_104)
        val philosophy = gutenberg("lcc-b", "Philosophy, psychology, religion", 6_365_165_314, featured = true)
        val fineArts = gutenberg("lcc-n", "Fine arts", 22_752_881_356)
        val english = gutenberg("all", "Every English book", 221_251_590_584)
        val every = packEntry(
            "gutenberg_mul_all", size = 253_055_616_960, urls = listOf("https://download.kiwix.org/zim/gutenberg/gutenberg_mul_all_2026-03.zim"),
            zimName = "gutenberg_mul_all",
        ).copy(title = "Every book, all languages · Project Gutenberg", family = "gutenberg")
        val wiki = kiwix("wiki", "Reference")
        catalog.mutable.value = CatalogState(catalog = catalogOf(listOf(every, wiki, music, english, philosophy, fineArts)))
        library.packList.value = listOf(pack("u-gutenberg_en_lcc-m").copy(name = "gutenberg_en_lcc-m"))

        val ui = viewModel(CatalogScope.GUTENBERG).ui.value
        assertThat(ui.sections.map { it.title }).containsExactly("Subjects", "Everything").inOrder()
        assertThat(ui.categories).isEmpty()
        assertThat(ui.presets).isEmpty()
        // A–Z by subject, each its subject alone on this screen, with its size and whether it's on the phone.
        val subjects = ui.sections[0].rows
        assertThat(subjects.map { it.title }).containsExactly("Fine arts", "Music and books on music", "Philosophy, psychology, religion").inOrder()
        assertThat(subjects.map { it.sizeBytes }).containsExactly(22_752_881_356, 3_994_272_104, 6_365_165_314).inOrder()
        assertThat(subjects[1].status).isEqualTo(ItemStatus.Installed)
        assertThat(subjects[1].packId).isEqualTo("u-gutenberg_en_lcc-m")
        assertThat(ui.sections[1].rows.map { it.title }).containsExactly("Every English book", "Every book, all languages").inOrder()

        // Kiwix's list no longer shows them, featured or not.
        assertThat(viewModel(CatalogScope.KIWIX).ui.value.sections.flatMap { it.rows }.map { it.id }).containsExactly("wiki")
    }

    private fun kiwix(id: String, category: String = "Q&A", featured: Boolean = false, zimName: String = "n-$id") =
        packEntry(id, category = category, urls = listOf("https://download.kiwix.org/zim/$id.zim"), featured = featured, zimName = zimName)

    @Test fun kiwixListsRecommendedFirstAndNeverTwice() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(listOf(kiwix("se1"), kiwix("med", "Medical", featured = true), kiwix("top", "Reference", featured = true))),
        )
        val sections = viewModel(CatalogScope.KIWIX).ui.value.sections
        assertThat(sections.map { it.title }).containsExactly("Recommended", "Q&A").inOrder()
        assertThat(sections[0].rows.map { it.id }).containsExactly("med", "top").inOrder()
        assertThat(sections.flatMap { it.rows }.map { it.id }).containsNoDuplicates()
    }

    @Test fun featuredPacksStayInTheirCategoryOffTheKiwixScreen() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = catalogOf(listOf(packEntry("med", featured = true))))
        assertThat(viewModel().ui.value.sections.map { it.title }).containsExactly("Medical")
    }

    @Test fun kiwixCategoriesFoldUntilShowAll() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = catalogOf((1..20).map { kiwix("se$it") } + kiwix("m1", "Maps")))
        val vm = viewModel(CatalogScope.KIWIX)
        val qa = vm.ui.value.sections.single { it.title == "Q&A" }
        assertThat(qa.rows).hasSize(SourceViewModel.FOLDED_ROWS)
        assertThat(qa.total).isEqualTo(20)
        assertThat(qa.foldable).isTrue()
        assertThat(vm.ui.value.sections.single { it.title == "Maps" }.foldable).isFalse()

        vm.toggleSection("Q&A")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.single { it.title == "Q&A" }.rows).hasSize(20)

        vm.toggleSection("Q&A")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.single { it.title == "Q&A" }.rows).hasSize(SourceViewModel.FOLDED_ROWS)
    }

    @Test fun aKiwixSearchUnfoldsAndMatchesTheZimName() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf((1..20).map { kiwix("se$it", zimName = "stackoverflow.com_en_all_$it") } + kiwix("other")),
        )
        val vm = viewModel(CatalogScope.KIWIX)
        vm.setQuery("stackoverflow")
        testScheduler.advanceUntilIdle()
        val sections = vm.ui.value.sections
        assertThat(sections.single().rows).hasSize(20)
        assertThat(sections.single().foldable).isFalse()
    }

    @Test fun aKiwixSearchFindsTheBookPacksGetBooksOffers() = runTest(main.dispatcher) {
        val military = kiwix("military", "Medical").copy(title = "Military Medicine", content = app.granger.core.catalog.CONTENT_BOOKS)
        catalog.mutable.value = CatalogState(catalog = catalogOf(listOf(kiwix("wiki", "Reference"), military)))
        val vm = viewModel(CatalogScope.KIWIX)
        // Browsing, the book pack stays under Get books.
        assertThat(vm.ui.value.sections.flatMap { it.rows }.map { it.id }).containsExactly("wiki")
        vm.setQuery("military medicine")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.flatMap { it.rows }.map { it.id }).containsExactly("military")
    }

    @Test fun grangerSectionsNeverFold() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = catalogOf((1..20).map { packEntry("p$it") }))
        val section = viewModel().ui.value.sections.single()
        assertThat(section.rows).hasSize(20)
        assertThat(section.foldable).isFalse()
    }

    @Test fun categoriesUseTheFamilyTableOrder() = runTest(main.dispatcher) {
        val categories = listOf("Other", "Maps", "Q&A", "Science & Math", "Zebra", "How-to", "Medical")
        catalog.mutable.value = CatalogState(catalog = catalogOf(categories.mapIndexed { i, c -> packEntry("p$i", category = c) }))
        assertThat(viewModel().ui.value.sections.map { it.title })
            .containsExactly("Medical", "Science & Math", "How-to", "Q&A", "Maps", "Other", "Zebra").inOrder()
    }

    private val kiwixCatalog = catalogOf(
        (1..20).map { kiwix("se$it", zimName = "se_$it") } +
            listOf(kiwix("m1", "Maps"), kiwix("m2", "Maps"), kiwix("med", "Medical", featured = true), kiwix("lone", "Medical")),
    )

    @Test fun kiwixChipsListTheCategoriesInOrder() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = kiwixCatalog)
        val ui = viewModel(CatalogScope.KIWIX).ui.value
        assertThat(ui.categories).containsExactly("Medical", "Q&A", "Maps").inOrder()
        assertThat(ui.category).isNull()
    }

    @Test fun aChipShowsOneCategoryWholeWithItsFeaturedPacks() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = kiwixCatalog)
        val vm = viewModel(CatalogScope.KIWIX)
        vm.setCategory("Q&A")
        testScheduler.advanceUntilIdle()
        val qa = vm.ui.value.sections.single()
        assertThat(qa.title).isEqualTo("Q&A")
        assertThat(qa.rows).hasSize(20)
        assertThat(qa.foldable).isFalse()

        vm.setCategory("Medical")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.single().rows.map { it.id }).containsExactly("med", "lone").inOrder()

        vm.setCategory(null)
        testScheduler.advanceUntilIdle()
        val sections = vm.ui.value.sections
        assertThat(sections.map { it.title }).containsExactly("Recommended", "Medical", "Q&A", "Maps").inOrder()
        assertThat(sections.single { it.title == "Q&A" }.rows).hasSize(SourceViewModel.FOLDED_ROWS)
    }

    @Test fun aQuerySearchesWithinTheChosenCategory() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = kiwixCatalog)
        val vm = viewModel(CatalogScope.KIWIX)
        vm.setCategory("Maps")
        vm.setQuery("se_1")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections).isEmpty()
        vm.setCategory("Q&A")
        testScheduler.advanceUntilIdle()
        // se_1 and se_10 … se_19.
        assertThat(vm.ui.value.sections.single().rows).hasSize(11)
    }

    @Test fun grangerHasNoChips() = runTest(main.dispatcher) {
        assertThat(viewModel().ui.value.categories).isEmpty()
    }

    @Test fun presetsOnlyOnGranger() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(books = listOf(bookEntry("emma")), presets = listOf(Preset("granger-classics", "Granger Classics", listOf("emma")))),
        )
        assertThat(viewModel(CatalogScope.GRANGER).ui.value.presets).hasSize(1)
        assertThat(viewModel(CatalogScope.KIWIX).ui.value.presets).isEmpty()
        assertThat(viewModel(CatalogScope.MODELS).ui.value.presets).isEmpty()
    }

    private fun SourceViewModel.rowIds() = ui.value.sections.flatMap { it.rows }.map { it.id }

    @Test fun browseShowsEverythingInScope() = runTest(main.dispatcher) {
        assertThat(viewModel().apply { setTab(SourceTab.BROWSE) }.rowIds()).containsExactly("med", "top", "voyage")
    }

    @Test fun installedTabShowsInstalledUpdatesAndActive() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("u-med"))
        downloads.list.value = listOf(
            record("top", DownloadState.RUNNING),
            record("voyage", DownloadState.INSTALLED, sha256 = SHA_B),
        )
        val vm = viewModel()
        vm.setTab(SourceTab.INSTALLED)
        testScheduler.advanceUntilIdle()
        // med is installed, top is downloading, voyage is installed from an older snapshot.
        assertThat(vm.rowIds()).containsExactly("med", "top", "voyage")
        library.packList.value = emptyList()
        downloads.list.value = emptyList()
        testScheduler.advanceUntilIdle()
        assertThat(vm.rowIds()).isEmpty()
    }

    @Test fun anInstalledPackRowOpensItsLibraryPack() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("u-med"))
        val rows = viewModel().ui.value.sections.flatMap { it.rows }.associateBy { it.id }
        // Open (Plan U3b Decision 3) needs the pack the entry is installed as; one not installed has none.
        assertThat(rows.getValue("med").status).isEqualTo(ItemStatus.Installed)
        assertThat(rows.getValue("med").packId).isEqualTo("u-med")
        assertThat(rows.getValue("top").packId).isNull()
    }

    @Test fun packRowsSayHowAskSearchesThem() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(
                packs = listOf(
                    packEntry("med").copy(vectors = VectorsEntry(url = "https://a.test/med.gvec")),
                    packEntry("top"),
                    packEntry("bare").copy(hasFulltextIndex = false),
                    packEntry("idx").copy(hasFulltextIndex = false),
                    packEntry("osm").copy(family = "maps", hasFulltextIndex = false),
                ),
                models = listOf(e2b),
            ),
        )
        // Vectors installed for a pack the catalog no longer lists them for still count.
        downloads.list.value = listOf(record("idx.vectors", DownloadState.INSTALLED, kind = ItemKind.VECTORS))
        val vm = viewModel()
        val rows = vm.ui.value.sections.flatMap { it.rows }.associateBy { it.id }
        assertThat(rows.getValue("med").ask).isEqualTo(AskReach.MEANING)
        assertThat(rows.getValue("top").ask).isEqualTo(AskReach.KEYWORDS)
        assertThat(rows.getValue("bare").ask).isEqualTo(AskReach.NONE)
        assertThat(rows.getValue("idx").ask).isEqualTo(AskReach.MEANING)
        assertThat(rows.getValue("osm").ask).isNull()
        assertThat(viewModel(CatalogScope.MODELS).ui.value.sections.flatMap { it.rows }.single().ask).isNull()
    }

    @Test fun onAPhoneWithoutAskPackRowsSayNothingAboutAsk() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = catalogOf(packs = listOf(packEntry("top"), packEntry("bare").copy(hasFulltextIndex = false))))
        val rows = viewModel(tier = DeviceTier.LIBRARY_ONLY).ui.value.sections.flatMap { it.rows }
        assertThat(rows.map { it.ask }).containsExactly(null, null)
    }

    @Test fun updatesTabShowsOnlyUpdates() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("u-med"))
        downloads.list.value = listOf(
            record("top", DownloadState.RUNNING),
            record("voyage", DownloadState.INSTALLED, sha256 = SHA_B),
        )
        val vm = viewModel()
        vm.setTab(SourceTab.UPDATES)
        testScheduler.advanceUntilIdle()
        assertThat(vm.rowIds()).containsExactly("voyage")
    }

    @Test fun theSearchFieldTextUpdatesSynchronously() = runTest(main.dispatcher) {
        val vm = viewModel()
        vm.setQuery("f"); vm.setQuery("fi")
        assertThat(vm.searchText.value).isEqualTo("fi")
    }

    @Test fun queryFiltersTitleAndDescription() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(listOf(med, packEntry("top", description = "First aid for the field"), voyage)),
        )
        val vm = viewModel()
        vm.setQuery("PACK MED")
        testScheduler.advanceUntilIdle()
        assertThat(vm.rowIds()).containsExactly("med")
        vm.setQuery("first AID")
        testScheduler.advanceUntilIdle()
        assertThat(vm.rowIds()).containsExactly("top")
        vm.setQuery("")
        testScheduler.advanceUntilIdle()
        assertThat(vm.rowIds()).hasSize(3)
    }

    @Test fun getUsesTheChoicesSettingsMadeAfterTheScreenWasBuilt() = runTest(main.dispatcher) {
        val vm = viewModel()
        prefs.volumePath = "/sd"
        prefs.wifiOnly = false
        vm.get("med")
        testScheduler.advanceUntilIdle()
        assertThat(downloads.enqueued.single()).isEqualTo("med" to File("/sd"))
        assertThat(vm.ui.value.selectedVolume).isEqualTo("/sd")
        assertThat(vm.ui.value.sections.first { it.title == "Medical" }.rows.single().status)
            .isEqualTo(ItemStatus.Queued(wifiOnly = false))
    }

    @Test fun aVolumeThatIsGoneFallsBackToTheFirst() = runTest(main.dispatcher) {
        prefs.volumePath = "/sd-that-was-removed"
        val vm = viewModel()
        assertThat(vm.ui.value.selectedVolume).isEqualTo("/internal")
        vm.get("med")
        testScheduler.advanceUntilIdle()
        assertThat(downloads.enqueued.single().second).isEqualTo(File("/internal"))
    }

    @Test fun noSpaceExplainsWhere() = runTest(main.dispatcher) {
        downloads.nextResult = EnqueueResult.NoSpace(2_000_000_000)
        val vm = viewModel()
        vm.get("med")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.notice.en()).contains("Not enough space on Internal storage")
        assertThat(vm.ui.value.notice.en()).contains("2.0 GB")
        vm.dismissNotice()
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.notice.en()).isNull()
    }

    @Test fun grangerListsBooksByCategory() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(
                packs = listOf(med),
                books = listOf(bookEntry("emma", "Novels"), bookEntry("hamlet", "Plays"), bookEntry("persuasion", "Novels")),
            ),
        )
        val ui = viewModel().ui.value
        assertThat(ui.sections.map { it.title }).containsExactly("Medical", "Novels", "Plays").inOrder()
        val novels = ui.sections.first { it.title == "Novels" }.rows
        assertThat(novels.map { it.id }).containsExactly("emma", "persuasion").inOrder()
        assertThat(novels.first().details.en()).isEqualTo("An Author · Public domain")
        assertThat(viewModel(CatalogScope.KIWIX).ui.value.sections.flatMap { it.rows }).isEmpty()
    }

    @Test fun grangerBookCategoriesFoldPastEight() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(books = (1..12).map { bookEntry("n$it", "Novels") } + listOf(bookEntry("hamlet", "Plays"))),
        )
        val vm = viewModel()
        val novels = vm.ui.value.sections.first { it.title == "Novels" }
        assertThat(novels.rows).hasSize(SourceViewModel.FOLDED_ROWS)
        assertThat(novels.total).isEqualTo(12)
        assertThat(novels.foldable).isTrue()
        assertThat(novels.noun).isEqualTo(SectionNoun.BOOKS)
        assertThat(vm.ui.value.sections.first { it.title == "Plays" }.foldable).isFalse()
        vm.toggleSection("Novels")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.first { it.title == "Novels" }.rows).hasSize(12)
        // A search shows every match unfolded.
        vm.toggleSection("Novels")
        vm.setQuery("Book n")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.first { it.title == "Novels" }.let { it.rows.size to it.foldable }).isEqualTo(12 to false)
    }

    @Test fun grangerSearchMatchesABooksAuthor() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(books = listOf(bookEntry("pan", author = "J. M. Barrie"), bookEntry("emma", author = "Jane Austen"))),
        )
        val vm = viewModel()
        vm.setQuery("barrie")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.flatMap { it.rows }.map { it.id }).containsExactly("pan")
    }

    @Test fun bookSearchIgnoresAccentsAndWordOrder() = runTest(main.dispatcher) {
        // Phones type without accents: "tranvia" finds "La novela en el tranvía" (the languages walkthrough, 2026-11-02).
        val tranvia = bookEntry("tranvia", author = "Benito Pérez Galdós").copy(title = "La novela en el tranvía", language = "spa")
        catalog.mutable.value = CatalogState(catalog = catalogOf(books = listOf(tranvia, bookEntry("pan", author = "J. M. Barrie"))))
        val vm = viewModel()
        fun ids() = vm.ui.value.sections.flatMap { it.rows }.map { it.id }
        for (query in listOf("tranvia", "TRANVÍA", "galdos novela", "pérez")) {
            vm.setQuery(query)
            testScheduler.advanceUntilIdle()
            assertWithMessage(query).that(ids()).containsExactly("tranvia")
        }
        vm.setQuery("tranvia barrie")
        testScheduler.advanceUntilIdle()
        assertThat(ids()).isEmpty()
    }

    @Test fun presetsCountByKindAndSayWhatsOnThePhone() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(
                books = listOf(bookEntry("emma"), bookEntry("hamlet"), bookEntry("pan")),
                presets = listOf(Preset("granger-classics", "Granger Classics", listOf("emma", "hamlet", "pan"))),
            ),
        )
        val classics = viewModel().ui.value.presets.single()
        assertThat(listOf(classics.packs, classics.books, classics.others)).containsExactly(0, 3, 0).inOrder()
        assertThat(PresetText.summary(classics).en()).isEqualTo("3 books · ${app.granger.formatBytes(1_500)}")
        assertThat(PresetText.status(classics).en()).isEqualTo("3 of 3 to get")

        val book = app.granger.core.downloads.ItemKind.BOOK
        downloads.list.value = listOf(record("emma", DownloadState.INSTALLED, kind = book), record("hamlet", DownloadState.RUNNING, kind = book))
        assertThat(PresetText.status(viewModel().ui.value.presets.single()).en()).isEqualTo("1 downloading · 1 of 3 to get")

        downloads.list.value = listOf("emma", "hamlet", "pan").map { record(it, DownloadState.INSTALLED, kind = book) }
        assertThat(PresetText.status(viewModel().ui.value.presets.single()).en()).isEqualTo("All on this phone")
    }

    @Test fun presetLinesReadAsPlanned() {
        val efficient = PresetRow("e", "Efficient start", 359, 0, 0, packs = 12, books = 347, totalBytes = 17_700_000_000)
        assertThat(PresetText.summary(efficient).en()).startsWith("12 packs and 347 books · ")
        assertThat(PresetText.summary(efficient.copy(packs = 1, books = 0)).en()).startsWith("1 pack · ")
        assertThat(PresetText.summary(efficient.copy(others = 2)).en()).startsWith("12 packs, 347 books and 2 models · ")
        assertThat(PresetText.status(efficient.copy(downloading = 359)).en()).isEqualTo("359 downloading")
        assertThat(PresetText.status(efficient.copy(onPhone = 359)).en()).isEqualTo("All on this phone")
        // Older versions on the phone are updates, not books still to get.
        assertThat(PresetText.status(efficient.copy(updates = 359)).en()).isEqualTo("359 to update")
        assertThat(PresetText.status(efficient.copy(onPhone = 300, updates = 50)).en()).isEqualTo("9 of 359 to get · 50 to update")
    }

    @Test fun classicsPresetComesFirst() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(
                books = listOf(bookEntry("emma"), bookEntry("hamlet")),
                presets = listOf(
                    Preset("tragedies", "Tragedies", listOf("hamlet")),
                    Preset("granger-classics", "Granger Classics", listOf("emma", "hamlet")),
                ),
            ),
        )
        assertThat(viewModel().ui.value.presets.map { it.id }).containsExactly("granger-classics", "tragedies").inOrder()
    }

    /**
     * Classics volumes (spec 2026-11-21): on Granger's screen each volume sits right under its collection, named by its
     * own part ("Drama", in the app language), with its own Get all; under Books only the collection shows.
     */
    @Test fun volumesSitUnderTheirCollectionOnGrangersScreenOnly() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(
                books = listOf(bookEntry("hamlet", category = "Drama"), bookEntry("alice", category = "Children's classics")),
                presets = listOf(
                    Preset("granger-classics", "Granger Classics: all books", listOf("hamlet", "alice")),
                    Preset("granger-classics-drama", "Granger Classics: Drama", listOf("hamlet"), setOf = "granger-classics",
                        i18n = mapOf("es" to Copy(title = "Granger Classics: Teatro"))),
                    Preset("granger-classics-children", "Granger Classics: Children's classics", listOf("alice"), setOf = "granger-classics"),
                ),
            ),
        )
        val granger = viewModel(CatalogScope.GRANGER).ui.value.presets
        assertThat(granger.map { it.id }).containsExactly("granger-classics", "granger-classics-drama", "granger-classics-children").inOrder()
        assertThat(granger.map { it.title }).containsExactly("Granger Classics: all books", "Drama", "Children's classics").inOrder()
        assertThat(granger.map { it.setOf }).containsExactly("", "granger-classics", "granger-classics").inOrder()
        assertThat(granger[1].itemCount).isEqualTo(1)
        assertThat(viewModel(CatalogScope.BOOKS).ui.value.presets.map { it.id }).containsExactly("granger-classics")
    }

    /** Spec 5.3's follow-ons: a volume's row knows which section holds its books, and doesn't point at one that isn't listed. */
    @Test fun aVolumeKnowsWhereItsBooksAre() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(
                // A pack category can share a volume's name; the volume's books are the second "Drama".
                packs = listOf(packEntry("plays", category = "Drama")),
                books = listOf(bookEntry("hamlet", category = "Drama"), bookEntry("alice", category = "Children's classics")),
                presets = listOf(
                    Preset("granger-classics", "Granger Classics: all books", listOf("hamlet", "alice")),
                    Preset("granger-classics-children", "Granger Classics: Children's classics", listOf("alice"), setOf = "granger-classics"),
                    Preset("granger-classics-drama", "Granger Classics: Drama", listOf("hamlet"), setOf = "granger-classics",
                        i18n = mapOf("es" to Copy(title = "Granger Classics: Teatro"))),
                ),
            ),
        )
        val vm = viewModel(CatalogScope.GRANGER)
        fun booksOf(id: String) = vm.ui.value.let { ui -> ui.sections.getOrNull(ui.presets.single { it.id == id }.booksAt)?.rows?.map { it.id } }
        assertThat(vm.ui.value.sections.map { it.title }).containsExactly("Drama", "Drama", "Children's classics").inOrder()
        assertThat(booksOf("granger-classics-drama")).containsExactly("hamlet")
        assertThat(booksOf("granger-classics-children")).containsExactly("alice")
        assertThat(booksOf("granger-classics")).isNull()
        // A search leaves only the matching sections: the other volume has nowhere to go.
        vm.setQuery("hamlet")
        testScheduler.advanceUntilIdle()
        assertThat(booksOf("granger-classics-drama")).containsExactly("hamlet")
        assertThat(booksOf("granger-classics-children")).isNull()
    }

    /** Every volume of the published catalog, in both languages, leads to its own books. */
    @Test fun everyPublishedVolumeLeadsToItsBooks() = runTest(main.dispatcher) {
        val published = publishedCatalog()
        catalog.mutable.value = CatalogState(catalog = published)
        val vm = viewModel(CatalogScope.GRANGER)
        vm.setAllLanguages(true)
        testScheduler.advanceUntilIdle()
        val ui = vm.ui.value
        val volumes = ui.presets.filter { it.setOf.isNotEmpty() }
        assertThat(volumes).hasSize(18)
        for (volume in volumes) {
            val section = ui.sections.getOrNull(volume.booksAt)
            assertWithMessage(volume.id).that(section?.total).isEqualTo(volume.books)
            assertWithMessage(volume.id).that(published.presets.single { it.id == volume.id }.items).containsAtLeastElementsIn(section!!.rows.map { it.id })
        }
    }

    @Test fun nestVolumesKeepsAVolumeWhoseCollectionIsMissing() {
        val all = Preset("granger-classics", "All", listOf("a", "b"))
        val drama = Preset("granger-classics-drama", "Drama", listOf("a"), setOf = "granger-classics")
        val orphan = Preset("clasicos-granger-teatro", "Teatro", listOf("c"), setOf = "clasicos-granger")
        val other = Preset("tragedies", "Tragedies", listOf("a"))
        assertThat(SourceViewModel.nestVolumes(listOf(drama, all, other, orphan), withVolumes = true)).containsExactly(all, drama, other, orphan).inOrder()
        assertThat(SourceViewModel.nestVolumes(listOf(drama, all, other, orphan), withVolumes = false)).containsExactly(all, other, orphan).inOrder()
    }

    /**
     * Neal (Plan GB walkthrough): "Kiwix wikis are still showing in get more books". Under Books, Granger Classics lists
     * Granger's books and only sets of books (Starter, Efficient and Comprehensive bring the wikis), and Project
     * Gutenberg lists only Gutenberg packs.
     */
    @Test fun underBooksOnlyGrangerBooksAndGutenbergPacksAreOffered() = runTest(main.dispatcher) {
        val wiki = kiwix("wikipedia_en_medicine_nopic", "Medical", featured = true, zimName = "wikipedia_en_medicine")
        val cooking = kiwix("based.cooking_en_all", "How-to", zimName = "based.cooking_en_all")
        val music = gutenberg("lcc-m", "Music and books on music", 3_994_272_104)
        val byName = packEntry("gutenberg_fr_all", urls = listOf("https://download.kiwix.org/zim/gutenberg/gutenberg_fr_all.zim"), zimName = "gutenberg_fr_all")
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(
                packs = listOf(wiki, cooking, music, byName),
                models = listOf(e2b),
                books = listOf(bookEntry("emma"), bookEntry("hamlet")),
                presets = listOf(
                    Preset("starter", "Starter", listOf("e2b", wiki.id, "emma")),
                    Preset("efficient", "Efficient start", listOf(wiki.id, cooking.id, "emma", "hamlet")),
                    Preset("granger-classics", "Granger Classics: all books", listOf("emma", "hamlet")),
                ),
            ),
        )
        val classics = viewModel(CatalogScope.GRANGER).ui.value
        assertThat(classics.sections.flatMap { it.rows }.map { it.id }).containsExactly("emma", "hamlet")
        assertThat(classics.presets.map { it.id }).containsExactly("granger-classics")
        val gutenberg = viewModel(CatalogScope.GUTENBERG).ui.value
        assertThat(gutenberg.sections.flatMap { it.rows }.map { it.id }).containsExactly(music.id, byName.id)
        assertThat(gutenberg.presets).isEmpty()
    }

    @Test fun installedTabIncludesBooks() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = catalogOf(books = listOf(bookEntry("emma"), bookEntry("hamlet"))))
        downloads.list.value = listOf(record("emma", DownloadState.INSTALLED, kind = app.granger.core.downloads.ItemKind.BOOK))
        val vm = viewModel()
        vm.setTab(SourceTab.INSTALLED)
        testScheduler.advanceUntilIdle()
        assertThat(vm.rowIds()).containsExactly("emma")
        // Plan KB2 Task 4.3: an installed book opens, as an installed pack does.
        val emma = vm.ui.value.sections.flatMap { it.rows }.single()
        assertThat(emma.bookId).isEqualTo("book:granger:emma")
        assertThat(emma.opens).isTrue()
        vm.setTab(SourceTab.BROWSE)
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.flatMap { it.rows }.single { it.id == "hamlet" }.bookId).isNull()
    }

    @Test fun presetSkipsInstalledAndActiveItems() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("u-med"))
        downloads.list.value = listOf(record("top", DownloadState.RUNNING))
        val vm = viewModel()
        vm.getPreset("starter")
        testScheduler.advanceUntilIdle()
        // While Ask rests (Plan SQ) a preset leaves Ask's model out.
        if (app.granger.Features.RESEARCH) {
            assertThat(downloads.enqueued.map { it.first }).containsExactly("e2b", "voyage").inOrder()
            assertThat(vm.ui.value.notice.en()).isEqualTo("Queued 2 downloads.")
        } else {
            assertThat(downloads.enqueued.map { it.first }).containsExactly("voyage")
        }
    }

    @Test fun presetWithNothingLeftSaysSo() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("u-med"), pack("u-top"), pack("u-voyage"))
        downloads.list.value = listOf(record("e2b", DownloadState.INSTALLED, sha256 = e2b.sha256))
        val vm = viewModel()
        vm.getPreset("starter")
        testScheduler.advanceUntilIdle()
        assertThat(downloads.enqueued).isEmpty()
        assertThat(vm.ui.value.notice.en()).contains("already")
    }

    @Test fun presetStopsAtTheFirstSpaceProblem() = runTest(main.dispatcher) {
        downloads.nextResult = EnqueueResult.NoSpace(500)
        val vm = viewModel()
        vm.getPreset("starter")
        testScheduler.advanceUntilIdle()
        assertThat(downloads.enqueued).hasSize(1)
        assertThat(vm.ui.value.notice.en()).contains("Not enough space")
    }

    @Test fun removeDeletesThePackThenItsRecords() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("u-med"))
        val vm = viewModel()
        vm.remove("med")
        testScheduler.advanceUntilIdle()
        assertThat(library.removed).containsExactly("u-med")
        assertThat(downloads.calls).contains("remove:med")
    }

    @Test fun aClassicPutOnTheShelfByHandIsInstalledAndCanBeRemoved() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(
                books = listOf(bookEntry("emma"), bookEntry("hamlet")),
                presets = listOf(Preset("granger-classics", "Granger Classics", listOf("emma", "hamlet"))),
            ),
        )
        val vm = viewModel()
        fun status(id: String) = vm.ui.value.sections.flatMap { it.rows }.first { it.id == id }.status
        assertThat(status("emma")).isEqualTo(ItemStatus.NotInstalled)

        val id = BookIds.of(BookOrigin.GRANGER, "emma")
        bookshelf.bookList.value = listOf(app.granger.book(id).copy(sourceRef = "emma", sizeBytes = 500))
        testScheduler.advanceUntilIdle()
        assertThat(status("emma")).isEqualTo(ItemStatus.Installed)
        vm.getPreset("granger-classics")
        testScheduler.advanceUntilIdle()
        assertThat(downloads.enqueued.map { it.first }).containsExactly("hamlet")

        vm.remove("emma")
        testScheduler.advanceUntilIdle()
        assertThat(bookshelf.removed).containsExactly(id)
        assertThat(status("emma")).isEqualTo(ItemStatus.NotInstalled)
    }

    @Test fun removingAModelOnlyTouchesDownloads() = runTest(main.dispatcher) {
        val vm = viewModel(CatalogScope.MODELS)
        vm.remove("e2b")
        testScheduler.advanceUntilIdle()
        assertThat(library.removed).isEmpty()
        assertThat(downloads.calls).contains("remove:e2b")
    }

    @Test fun cancelAndRetryPassThrough() = runTest(main.dispatcher) {
        val vm = viewModel()
        vm.cancel("med")
        vm.retry("top")
        testScheduler.advanceUntilIdle()
        assertThat(downloads.calls).containsAtLeast("cancel:med", "retry:top")
    }

    @Test fun firstRunOfflineExplains() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = null, error = CatalogError.NETWORK)
        val ui = viewModel().ui.value
        assertThat(ui.loading).isFalse()
        assertThat(ui.catalogProblem.en()).contains("Connect to the internet")
        assertThat(ui.sections).isEmpty()
    }

    @Test fun aRejectedCatalogUpdateIsExplainedButTheOldOneShows() = runTest(main.dispatcher) {
        catalog.mutable.value = catalog.mutable.value.copy(error = CatalogError.BAD_SIGNATURE)
        val ui = viewModel().ui.value
        assertThat(ui.catalogProblem.en()).contains("security check")
        assertThat(ui.sections).isNotEmpty()
    }

    @Test fun volumeMeterCountsWhatIsStillToDownload() = runTest(main.dispatcher) {
        downloads.list.value = listOf(record("med", DownloadState.RUNNING, filePath = "/sd/packs/med.zim", sizeBytes = 1_000, bytesDone = 400))
        val ui = viewModel().ui.value
        assertThat(ui.volumes.first { it.path == "/sd" }.queuedBytes).isEqualTo(600)
        assertThat(ui.volumes.first { it.path == "/internal" }.queuedBytes).isEqualTo(0)
    }

    @Test fun weakPhonesCannotGetModels() = runTest(main.dispatcher) {
        val models = viewModel(CatalogScope.MODELS, DeviceTier.LIBRARY_ONLY).ui.value
        // Where Ask can't run, its model isn't listed at all (Plan SQ): there is nothing to get.
        assertThat(models.sections.flatMap { it.rows }).isEmpty()
    }

    /** Plan SQ Task 0.2: while Ask rests, its model shows only where installed, saying it can go, and is never offered. */
    @Test fun whileAskRestsItsModelShowsOnlyWhereInstalled() = runTest(main.dispatcher) {
        fun rows(): Map<String, ItemRow> {
            val vm = SourceViewModel(
                CatalogScope.MODELS, FakeCatalogSource(catalogOf(models = listOf(e2b, modelEntry("gemma-embed", ModelRole.EMBEDDER)))),
                downloads, library, bookshelf, volumes, prefs, DeviceTier.ASK, appScope = this, io = main.dispatcher, askOn = false,
            )
            backgroundScope.launch { vm.ui.collect {} }
            testScheduler.advanceUntilIdle()
            return vm.ui.value.sections.flatMap { it.rows }.associateBy { it.id }
        }
        assertThat(rows().keys).containsExactly("gemma-embed")
        // Search by meaning uses the embedder whether Ask runs or not (Plan SQ Phase 6).
        assertThat(rows().getValue("gemma-embed").description.en()).isEqualTo("Used by Search to find passages by meaning")
        downloads.list.value = listOf(record("e2b", DownloadState.INSTALLED, sha256 = e2b.sha256, kind = app.granger.core.downloads.ItemKind.MODEL))
        val held = rows()
        assertThat(held.getValue("e2b").status).isEqualTo(ItemStatus.Installed)
        assertThat(held.getValue("e2b").description.en()).isEqualTo("Ask is resting for now. You can remove this model to free its space.")
    }

    // --- Plan H1: the Kiwix list filtered to a readiness domain ---

    private val domainCatalog = catalogOf(
        listOf(
            kiwix("med", "Medical", featured = true).copy(domain = "medicine", family = "wikipedia"),
            kiwix("medline", "Medical").copy(domain = "medicine", family = "medlineplus.gov"),
            kiwix("cdc", "Medical").copy(domain = "medicine", family = "cdc"),
            kiwix("top", "Reference", featured = true).copy(domain = "reference", family = "wikipedia"),
            kiwix("se1").copy(domain = "technology", family = "stack_exchange"),
        ),
    ).copy(
        readiness = Readiness(
            listOf(
                Domain("medicine", "Medicine & first aid", essential = listOf("med"), comprehensive = listOf("med", "medline")),
                Domain("reference", "General reference", essential = listOf("top"), comprehensive = listOf("top")),
            ),
        ),
    )

    private fun TestScope.domainViewModel(domain: String?): SourceViewModel {
        val vm = SourceViewModel(
            CatalogScope.KIWIX, catalog, downloads, library, bookshelf, volumes, prefs, DeviceTier.ASK,
            appScope = this, io = main.dispatcher, domain = domain,
        )
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        return vm
    }

    @Test fun aDomainFiltersTheKiwixListAndHidesTheCategoryChips() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = domainCatalog)
        val ui = domainViewModel("medicine").ui.value
        assertThat(ui.domainTitle).isEqualTo("Medicine & first aid")
        assertThat(ui.categories).isEmpty()
        assertThat(ui.sections.flatMap { it.rows }.map { it.id }).containsExactly("med", "medline", "cdc")
        // Short list: nothing folds.
        assertThat(ui.sections.none { it.foldable }).isTrue()
    }

    @Test fun recommendedInADomainIsItsTierItemsUninstalledFirst() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = domainCatalog)
        library.packList.value = listOf(pack("u-med"))
        val sections = domainViewModel("medicine").ui.value.sections
        assertThat(sections.map { it.title }).containsExactly("Recommended", "Medical").inOrder()
        // medline (not installed) before med (installed); the non-tier pack is in its category.
        assertThat(sections[0].rows.map { it.id }).containsExactly("medline", "med").inOrder()
        assertThat(sections[1].rows.map { it.id }).containsExactly("cdc")
    }

    @Test fun clearingTheDomainBringsTheChipsBack() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = domainCatalog)
        val vm = domainViewModel("medicine")
        vm.clearDomain()
        testScheduler.advanceUntilIdle()
        val ui = vm.ui.value
        assertThat(ui.domainTitle).isNull()
        assertThat(ui.categories).containsExactly("Medical", "Reference", "Q&A").inOrder()
        // Both featured packs sit under Recommended again, so Reference has no section of its own.
        assertThat(ui.sections.map { it.title }).containsExactly("Recommended", "Medical", "Q&A").inOrder()
        assertThat(ui.sections[0].rows.map { it.id }).containsExactly("med", "top").inOrder()
    }

    @Test fun anUnknownDomainShowsEverything() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = domainCatalog)
        val ui = domainViewModel("astrology").ui.value
        assertThat(ui.domainTitle).isNull()
        assertThat(ui.sections.flatMap { it.rows }).hasSize(5)
        assertThat(ui.categories).isNotEmpty()
    }

    // --- Plan LB: Library's shelf, one list of its packs ---

    private fun TestScope.shelfViewModel(shelf: String, languages: List<String> = listOf("en")): SourceViewModel {
        val vm = SourceViewModel(
            CatalogScope.KIWIX, catalog, downloads, library, bookshelf, volumes, prefs, DeviceTier.ASK,
            appScope = this, io = main.dispatcher, shelf = shelf, knowledge = kotlinx.coroutines.flow.flowOf(languages),
        )
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        return vm
    }

    @Test fun aShelfListsItsPacksInOneListTierFirstThenFeaturedThenAToZ() = runTest(main.dispatcher) {
        val zz = kiwix("zz", "Medical").copy(domain = "medicine", title = "Zz")
        val aa = kiwix("aa", "Medical").copy(domain = "medicine", title = "Aa")
        val star = kiwix("star", "Medical", featured = true).copy(domain = "medicine", title = "Star")
        catalog.mutable.value = CatalogState(catalog = domainCatalog.copy(packs = domainCatalog.packs + zz + aa + star))
        val ui = shelfViewModel("medicine").ui.value
        assertThat(ui.categories).isEmpty()
        assertThat(ui.sections.map { it.title }).containsExactly(SourceViewModel.SHELF_PACKS)
        // The tier (med, medline), the featured (star), then A–Z (aa, cdc, zz).
        assertThat(ui.sections.single().rows.map { it.id }).containsExactly("med", "medline", "star", "aa", "cdc", "zz").inOrder()
    }

    /** Walkthrough 1: Spanish added as a knowledge language puts the Spanish packs on the shelf; as the main one, first. */
    @Test fun aShelfFollowsTheKnowledgeLanguagesMainFirst() = runTest(main.dispatcher) {
        val en = kiwix("ref_en", "Reference").copy(domain = "reference", title = "Aa reference", language = "eng")
        val es = kiwix("ref_es", "Reference").copy(domain = "reference", title = "Zz referencia", language = "spa")
        catalog.mutable.value = CatalogState(catalog = catalogOf(listOf(en, es)))
        assertThat(shelfViewModel("reference").ui.value.sections.single().rows.map { it.id }).containsExactly("ref_en")
        assertThat(shelfViewModel("reference", listOf("en", "es")).ui.value.sections.single().rows.map { it.id }).containsExactly("ref_en", "ref_es").inOrder()
        assertThat(shelfViewModel("reference", listOf("es", "en")).ui.value.sections.single().rows.map { it.id }).containsExactly("ref_es", "ref_en").inOrder()
    }

    /** Neal 2026-12-15: Granger's own books on a shelf say how many are on this phone, and are Kept once all are. */
    @Test fun grangersBooksOnAShelfSayWhatsOnThisPhone() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = catalogOf(books = listOf(bookEntry("emma"), bookEntry("hamlet"))))
        val book = app.granger.core.downloads.ItemKind.BOOK
        fun row() = shelfViewModel("literature").ui.value.grangerOwn.single()
        assertThat(row().status).isEqualTo(ItemStatus.NotInstalled)
        assertThat(row().meta!!.en()).isEqualTo("2 books")
        downloads.list.value = listOf(record("emma", DownloadState.INSTALLED, kind = book))
        assertThat(row().status).isEqualTo(ItemStatus.NotInstalled)
        assertThat(row().meta!!.en()).isEqualTo("2 books · 1 on this phone")
        downloads.list.value = listOf("emma", "hamlet").map { record(it, DownloadState.INSTALLED, kind = book) }
        assertThat(row().status).isEqualTo(ItemStatus.Installed)
    }

    @Test fun anUntaggedPackIsOnGamesAndAGamesShelfNeedsNoReadinessDomain() = runTest(main.dispatcher) {
        val bulba = kiwix("bulbapedia", "Games & Hobbies")
        catalog.mutable.value = CatalogState(catalog = domainCatalog.copy(packs = domainCatalog.packs + bulba))
        val ui = shelfViewModel("games").ui.value
        assertThat(ui.sections.flatMap { it.rows }.map { it.id }).containsExactly("bulbapedia")
    }

    @Test fun aLongShelfFoldsUntilShowAll() = runTest(main.dispatcher) {
        val many = (1..12).map { kiwix("t$it", "Programming").copy(domain = "technology", title = "T%02d".format(it)) }
        catalog.mutable.value = CatalogState(catalog = catalogOf(many))
        val vm = shelfViewModel("technology")
        val folded = vm.ui.value.sections.single()
        assertThat(folded.foldable).isTrue()
        assertThat(folded.total).isEqualTo(12)
        assertThat(folded.rows).hasSize(SourceViewModel.FOLDED_ROWS)
        vm.toggleSection(SourceViewModel.SHELF_PACKS)
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.single().rows).hasSize(12)
    }

    // --- Plan KB: Kiwix libraries under Books; essentials still counted ---

    private fun library(id: String, title: String, size: Long) =
        kiwix(id, "Other", zimName = id).copy(title = title, sizeBytes = size, content = "books", family = id.substringBefore('_'))

    private val water = library("zimgit-water_en", "Water", 20_000_000)
    private val prep = library("zimgit-food-preparation_en", "Food for Preppers", 90_000_000)
    private val knots = library("zimgit-knots_en", "Knots", 60_000_000)

    @Test fun theKiwixListHasNoBookPacksAndKiwixLibrariesListsThemAToZ() = runTest(main.dispatcher) {
        val cooking = kiwix("based.cooking_en_all", "How-to", zimName = "based.cooking_en_all")
        val music = gutenberg("lcc-m", "Music and books on music", 3_994_272_104).copy(content = "books")
        catalog.mutable.value = CatalogState(catalog = catalogOf(listOf(cooking, water, prep, knots, music)))
        library.packList.value = listOf(pack("u-water").copy(name = "zimgit-water_en"))

        val kiwixUi = viewModel(CatalogScope.KIWIX).ui.value
        assertThat(kiwixUi.sections.flatMap { it.rows }.map { it.id }).containsExactly(cooking.id)
        assertThat(kiwixUi.categories).containsExactly("How-to")

        val libraries = viewModel(CatalogScope.KIWIX_BOOKS).ui.value
        assertThat(libraries.sections.map { it.title }).containsExactly(SourceViewModel.LIBRARIES)
        val rows = libraries.sections.single().rows
        assertThat(rows.map { it.title }).containsExactly("Food for Preppers", "Knots", "Water").inOrder()
        assertThat(rows.map { it.sizeBytes }).containsExactly(90_000_000L, 60_000_000L, 20_000_000L).inOrder()
        assertThat(libraries.presets).isEmpty()
        assertThat(libraries.categories).isEmpty()
        // Gutenberg keeps its own screen.
        assertThat(viewModel(CatalogScope.GUTENBERG).ui.value.sections.flatMap { it.rows }.map { it.id }).containsExactly(music.id)
    }

    /**
     * Plan KB2 Task 4.2: Remove says what goes with the file. A web pack's bookmarks and places go; a book's, and a book
     * pack's books', are kept; a nautilus pack's are documents; a model or a voice is just its file.
     */
    @Test fun removeSaysWhatGoesWithTheFile() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(listOf(kiwix("med", "Medical"), water, kiwix("rm", "Medical")), books = listOf(bookEntry("emma"))),
        )
        library.packList.value = listOf(
            pack("u-med"),
            pack("u-zimgit-water_en").copy(name = "zimgit-water_en", scraper = "nautiluszim 1.1.1"),
        )
        val vm = viewModel(CatalogScope.KIWIX)
        assertThat(vm.removeKind("med")).isEqualTo(RemoveKind.WEB_PACK)
        assertThat(vm.removeKind(water.id)).isEqualTo(RemoveKind.DOCUMENT_PACK)
        assertThat(vm.removeKind("emma")).isEqualTo(RemoveKind.BOOK)
        assertThat(vm.removeKind("nothing")).isEqualTo(RemoveKind.FILE)
        assertThat(RemoveKind.BOOK_PACK.body).isEqualTo(app.granger.R.string.sources_remove_book_pack_body)
    }

    @Test fun foodsDomainViewStillListsWaterAndFoodForPreppers() = runTest(main.dispatcher) {
        val cooking = kiwix("based.cooking_en_all", "How-to", zimName = "based.cooking_en_all").copy(domain = "food")
        val cat = catalogOf(listOf(cooking, water.copy(domain = "food"), prep.copy(domain = "food"), knots.copy(domain = "making"))).copy(
            readiness = Readiness(
                listOf(Domain("food", "Food, water & survival", essential = listOf(cooking.id, water.id, prep.id), comprehensive = listOf(cooking.id, water.id, prep.id))),
            ),
        )
        catalog.mutable.value = CatalogState(catalog = cat)
        val ui = domainViewModel("food").ui.value
        assertThat(ui.domainTitle).isEqualTo("Food, water & survival")
        assertThat(ui.sections.first().title).isEqualTo(SourceViewModel.RECOMMENDED)
        assertThat(ui.sections.flatMap { it.rows }.map { it.id }).containsExactly(cooking.id, water.id, prep.id)
    }

    @Test fun aQueryInADomainSearchesTheDomainOnly() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = domainCatalog)
        val vm = domainViewModel("medicine")
        vm.setQuery("Pack")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.flatMap { it.rows }.map { it.id }).containsExactly("med", "medline", "cdc")
    }

    // --- Plan KB: one row per pack, in plain words, with a size check ---

    private fun wiki(flavour: String, size: Long, featured: Boolean = false, title: String = "WikiMed") =
        kiwix("wikipedia_en_medicine_$flavour", "Medical", featured = featured, zimName = "wikipedia_en_medicine")
            .copy(title = title, sizeBytes = size, flavour = flavour, snapshotDate = "2026-03-05")

    private val medFlavours = listOf(
        wiki("nopic", 1_050_000_000, featured = true, title = "WikiMed (no pictures)"),
        wiki("maxi", 1_860_000_000, featured = true),
        wiki("mini", 170_000_000, title = "WikiMed Medical Encyclopedia"),
    )

    @Test fun threeWikipediaFlavoursAreOneRowWithAChoice() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = catalogOf(medFlavours + kiwix("other", "Medical")))
        val vm = viewModel(CatalogScope.KIWIX)
        val rows = vm.ui.value.sections.flatMap { it.rows }
        val med = rows.single { it.title == "WikiMed" }
        assertThat(rows).hasSize(2)
        assertThat(med.flavours.map { it.label.en() }).containsExactly("With pictures", "No pictures", "Mini (intro paragraphs only)").inOrder()
        assertThat(med.flavours.map { it.sizeBytes }).containsExactly(1_860_000_000L, 1_050_000_000L, 170_000_000L).inOrder()
        // Both featured flavours fit, so the larger is chosen.
        assertThat(med.id).isEqualTo("wikipedia_en_medicine_maxi")
        assertThat(med.flavours.single { it.chosen }.label.en()).isEqualTo("With pictures")
        assertThat(med.details.en()).isEqualTo("English · Updated March 2026 · CC BY-SA")
        assertThat(med.license).isEqualTo("CC BY-SA 4.0")
    }

    @Test fun getTakesTheChosenFlavour() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = catalogOf(medFlavours))
        val vm = viewModel(CatalogScope.KIWIX)
        vm.chooseFlavour("wikipedia_en_medicine_mini")
        testScheduler.advanceUntilIdle()
        val med = vm.ui.value.sections.flatMap { it.rows }.single()
        assertThat(med.id).isEqualTo("wikipedia_en_medicine_mini")
        assertThat(med.sizeBytes).isEqualTo(170_000_000L)
        vm.get(med.id)
        testScheduler.advanceUntilIdle()
        assertThat(downloads.enqueued.map { it.first }).containsExactly("wikipedia_en_medicine_mini")
    }

    @Test fun anInstalledFlavourSaysSoAndAnotherOneIsASwitch() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = catalogOf(medFlavours))
        library.packList.value = listOf(pack("u-wikipedia_en_medicine_nopic").copy(name = "wikipedia_en_medicine"))
        val vm = viewModel(CatalogScope.KIWIX)
        val installed = vm.ui.value.sections.flatMap { it.rows }.single()
        assertThat(installed.id).isEqualTo("wikipedia_en_medicine_nopic")
        assertThat(installed.flavours.single { it.installed }.label.en()).isEqualTo("No pictures")
        assertThat(installed.switches).isFalse()
        assertThat(installed.status).isEqualTo(ItemStatus.Installed)
        // The radio starts on the flavour on the phone (Plan KB walkthrough 2), though With pictures is the default.
        assertThat(installed.flavours.single { it.chosen }.id).isEqualTo("wikipedia_en_medicine_nopic")
        vm.chooseFlavour("wikipedia_en_medicine_maxi")
        testScheduler.advanceUntilIdle()
        val other = vm.ui.value.sections.flatMap { it.rows }.single()
        assertThat(other.id).isEqualTo("wikipedia_en_medicine_maxi")
        assertThat(other.flavours.single { it.installed }.label.en()).isEqualTo("No pictures")
        assertThat(other.switches).isTrue()
        assertThat(other.packId).isEqualTo("u-wikipedia_en_medicine_nopic")
        // The choice on the phone is marked on its own radio row; the chosen one is another.
        assertThat(other.flavours.filter { it.installed }.map { it.id }).containsExactly("wikipedia_en_medicine_nopic")
        assertThat(other.flavours.filter { it.chosen }.map { it.id }).containsExactly("wikipedia_en_medicine_maxi")
    }

    @Test fun languagesDatesAndLicencesAreInPlainWords() {
        assertThat(KiwixList.languages("eng").en()).isEqualTo("English")
        assertThat(KiwixList.languages("eng,rus").en()).isEqualTo("English, Russian")
        assertThat(KiwixList.languages("eng,zho").en()).isEqualTo("English, Chinese")
        assertThat(KiwixList.languages("eng,fra,deu,nld,spa").en()).isEqualTo("English, French, German and 2 more")
        assertThat(KiwixList.updated("2026-03-05").en()).isEqualTo("Updated March 2026")
        assertThat(KiwixList.updated("")).isNull()
        assertThat(KiwixList.licence("CC BY-SA 4.0").en()).isEqualTo("CC BY-SA")
        assertThat(KiwixList.licence("CC BY-NC-SA 2.5").en()).isEqualTo("CC BY-NC-SA")
        assertThat(KiwixList.licence("Open licenses, per project (MIT, Apache, BSD, CC)").en()).isEqualTo("Open licences")
        assertThat(KiwixList.licence("Mixed open licenses (mostly CC BY-NC-SA 4.0)").en()).isEqualTo("Open licences")
        assertThat(KiwixList.licence("Not stated by the source").en()).isEqualTo("Licence not stated")
        assertThat(KiwixList.licence("Public domain (US) / Project Gutenberg License").en()).isEqualTo("Public domain")
        assertThat(KiwixList.licence("ODbL 1.0").en()).isEqualTo("ODbL")
    }

    @Test fun aGetOverTenGbAsksWithTheFreeSpaceAndASmallerFlavour() = runTest(main.dispatcher) {
        val maxi = wiki("maxi", 110_000_000_000).copy(id = "wikipedia_en_all_maxi", zimName = "wikipedia_en_all", title = "Wikipedia")
        val nopic = wiki("nopic", 48_000_000_000).copy(id = "wikipedia_en_all_nopic", zimName = "wikipedia_en_all", title = "Wikipedia (no pictures)")
        val survivor = kiwix("survivorlibrary.com_en_all", "How-to", zimName = "survivorlibrary.com_en_all")
            .copy(title = "Survivor Library", sizeBytes = 220_000_000_000)
        catalog.mutable.value = CatalogState(catalog = catalogOf(listOf(maxi, nopic, survivor)))
        val vm = viewModel(CatalogScope.KIWIX)
        vm.get(survivor.id)
        testScheduler.advanceUntilIdle()
        val check = vm.ui.value.sizeCheck!!
        assertThat(check.title).isEqualTo("Survivor Library")
        assertThat(check.sizeBytes).isEqualTo(220_000_000_000L)
        assertThat(check.volumeLabel).isEqualTo("Internal storage")
        assertThat(check.freeBytes).isEqualTo(volumes.list().first().freeBytes)
        assertThat(check.smaller).isNull()
        assertThat(downloads.enqueued).isEmpty()
        vm.dismissSizeCheck()

        vm.get(maxi.id)
        testScheduler.advanceUntilIdle()
        val wikipedia = vm.ui.value.sizeCheck!!
        assertThat(wikipedia.title).isEqualTo("Wikipedia")
        assertThat(wikipedia.smaller!!.id).isEqualTo(nopic.id)
        assertThat(wikipedia.smaller!!.label.en()).isEqualTo("No pictures")
        vm.confirmGet(wikipedia.smaller!!.id)
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sizeCheck).isNull()
        assertThat(downloads.enqueued.map { it.first }).containsExactly(nopic.id)
    }

    // --- Plan KB: folded families and better search ---

    private fun devdocs(name: String, title: String) =
        kiwix("devdocs_en_$name", "Programming", zimName = "devdocs_en_$name").copy(title = title, family = "devdocs")
    private fun site(name: String) =
        kiwix("$name.stackexchange.com_en_all", "Q&A", zimName = "$name.stackexchange.com_en_all")
            .copy(title = "${name.replaceFirstChar { it.uppercase() }} Stack Exchange", family = "stack_exchange")
    private fun map(region: String) =
        kiwix("maps_en_$region", "Maps", zimName = "maps_en_$region").copy(title = "Map of ${region.replaceFirstChar { it.uppercase() }}", family = "maps")

    private val familyCatalog = catalogOf(
        listOf(
            devdocs("python", "Python Docs"), devdocs("rust", "Rust Docs"), devdocs("go", "Go Docs"), devdocs("bash", "Bash Docs"),
            kiwix("freecodecamp_en_javascript", "Programming", zimName = "freecodecamp_en_javascript").copy(title = "freeCodeCamp JavaScript", family = "freecodecamp"),
            site("cooking"), site("diy"), site("gardening"),
            map("france"), map("spain"), map("chile"),
            kiwix("wikipedia_en_medicine_maxi", "Medical", zimName = "wikipedia_en_medicine").copy(title = "WikiMed", description = "The largest medical encyclopedia, from Wikipedia", family = "wikipedia"),
            kiwix("mdwiki_en_all", "Medical", zimName = "mdwiki_en_all").copy(title = "MDWiki", description = "Medicine articles from WikiProjectMed", family = "mdwiki"),
            kiwix("encyclopedie_fr_all", "Reference", zimName = "encyclopedie_fr_all").copy(title = "Encyclopédie de Diderot", language = "fra", family = "encyclopedie"),
            kiwix("medline", "Medical", zimName = "medlineplus.gov_en_all").copy(title = "MedlinePlus", family = "medlineplus.gov"),
        ),
    )

    private fun TestScope.familyViewModel(family: String?): SourceViewModel {
        val vm = SourceViewModel(
            CatalogScope.KIWIX, catalog, downloads, library, bookshelf, volumes, prefs, DeviceTier.ASK,
            appScope = this, io = main.dispatcher, family = family,
        )
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        return vm
    }

    @Test fun theBigFamiliesFoldToOneRowEachAndMapsLeaveTheList() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = familyCatalog)
        val ui = familyViewModel(null).ui.value
        val programming = ui.sections.single { it.title == "Programming" }
        assertThat(programming.rows.map { it.title }).containsExactly("Developer docs", "freeCodeCamp JavaScript").inOrder()
        assertThat(programming.rows.first().details.en()).isEqualTo("4 packs")
        assertThat(programming.rows.first().opensFamily).isEqualTo("devdocs")
        val qa = ui.sections.single { it.title == "Q&A" }.rows.single()
        assertThat(qa.title to qa.details.en()).isEqualTo("Q&A sites" to "3 packs")
        // Maps are one row, "Maps · 3 regions".
        val maps = ui.sections.single { it.title == "Maps" }.rows.single()
        assertThat(KiwixList.foldedText(KiwixList.folded("maps")!!, 3).en()).isEqualTo("Maps · 3 regions")
        assertThat(maps.title to maps.details.en()).isEqualTo("Maps" to "3 regions")
        assertThat(ui.sections.flatMap { it.rows }.map { it.id }.filter { it.startsWith("maps_") }).isEmpty()
    }

    @Test fun aFoldedFamilyOpensItsOwnListAToZWithItsOwnSearch() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = familyCatalog)
        val vm = familyViewModel("devdocs")
        val ui = vm.ui.value
        assertThat(ui.familyTitle.en()).isEqualTo("Developer docs")
        assertThat(ui.categories).isEmpty()
        assertThat(ui.sections.single().rows.map { it.title }).containsExactly("Bash Docs", "Go Docs", "Python Docs", "Rust Docs").inOrder()
        vm.setQuery("rust")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.single().rows.map { it.title }).containsExactly("Rust Docs")
        val maps = familyViewModel("maps").ui.value
        assertThat(maps.familyTitle.en()).isEqualTo("Maps")
        assertThat(maps.sections.single().rows.map { it.title }).containsExactly("Map of Chile", "Map of France", "Map of Spain").inOrder()
    }

    @Test fun pythonFindsPythonDocsFromTheTopList() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = familyCatalog)
        val vm = familyViewModel(null)
        vm.setQuery("python")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.flatMap { it.rows }.map { it.title }).containsExactly("Python Docs")
        // A search looks inside the folded families: no family rows while searching.
        vm.setQuery("docs")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.flatMap { it.rows }.map { it.title }).containsExactly("Bash Docs", "Go Docs", "Python Docs", "Rust Docs")
        assertThat(vm.ui.value.sections.flatMap { it.rows }.none { it.opensFamily != null }).isTrue()
    }

    @Test fun twoWordsMatchInEitherOrderAndTitleHitsRankFirst() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = familyCatalog)
        val vm = familyViewModel(null)
        for (query in listOf("medicine wiki", "wiki medicine", "  WIKI   Medicine ")) {
            vm.setQuery(query)
            testScheduler.advanceUntilIdle()
            // WikiMed: "wiki" in its title, "medicine" in its ZIM name. MDWiki: both in its title and description.
            assertThat(vm.ui.value.sections.flatMap { it.rows }.map { it.title }).containsExactly("WikiMed", "MDWiki")
        }
        vm.setQuery("med")
        testScheduler.advanceUntilIdle()
        // Every Medical pack has "med" somewhere; those with it in the title come first.
        val medical = vm.ui.value.sections.single { it.title == "Medical" }.rows.map { it.title }
        assertThat(medical).containsExactly("WikiMed", "MedlinePlus", "MDWiki").inOrder()
        vm.setQuery("cooking stack")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.flatMap { it.rows }.map { it.title }).containsExactly("Cooking Stack Exchange")
        // Category and language names count too.
        vm.setQuery("french reference")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.flatMap { it.rows }.map { it.title }).containsExactly("Encyclopédie de Diderot")
    }

    @Test fun accentsFoldEitherWay() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = familyCatalog)
        val vm = familyViewModel(null)
        for (query in listOf("Encyclopédie", "encyclopedie", "ENCYCLOPEDIE diderot")) {
            vm.setQuery(query)
            testScheduler.advanceUntilIdle()
            assertThat(vm.ui.value.sections.flatMap { it.rows }.map { it.title }).containsExactly("Encyclopédie de Diderot")
        }
    }

    /** Preview (Neal, 2026-11-02): every Kiwix pack in the published catalog has its page on Kiwix's online library. */
    @Test fun everyKiwixPackHasAPreviewOnKiwixsLibrary() {
        val packs = publishedCatalog().packs
        val med = packs.single { it.id == "wikipedia_en_medicine_nopic" }
        val file = med.urls.first().substringAfterLast('/').removeSuffix(".zim")
        assertThat(KiwixList.previewUrl(med)).isEqualTo("https://library.kiwix.org/content/$file/")
        val kiwix = packs.filter { p -> p.urls.any { it.startsWith("https://download.kiwix.org/zim/") } }
        assertThat(kiwix).isNotEmpty()
        assertThat(kiwix.filter { KiwixList.previewUrl(it) == null }).isEmpty()
    }

    /** The catalog in catalog/, as the phone gets it once it is published. */
    private fun publishedCatalog(): app.granger.core.catalog.Catalog {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "catalog/catalog.json").isFile) dir = dir.parentFile
        val root = dir ?: error("catalog/catalog.json not found")
        val key = java.util.Base64.getDecoder().decode(File(root, "catalog/public-key.txt").readText().trim())
        val parsed = app.granger.core.catalog.CatalogParser.parse(
            File(root, "catalog/catalog.json").readBytes(), File(root, "catalog/catalog.json.sig").readBytes(), key,
        )
        return (parsed as app.granger.core.catalog.ParseResult.Ok).catalog
    }

    /**
     * Plan KB walkthrough: Kiwix libraries is the nine nautilus packs and nothing else, no Recommended and no folded
     * family, and Project Gutenberg only Gutenberg, over the whole published catalog; Kiwix keeps neither.
     */
    @Test fun eachBookScreenListsOnlyItsOwnPacksFromThePublishedCatalog() = runTest(main.dispatcher) {
        val published = publishedCatalog()
        catalog.mutable.value = CatalogState(catalog = published)
        val nautilus = published.packs.filter { it.isBookPack && !isGutenberg(it) }.map { it.id }
        // 9 nautilus packs, Plan KB2's 5 manifest packs (content blank, a gbooks sidecar) and Plan LB3's 13 LibreTexts.
        assertThat(nautilus).hasSize(27)
        assertThat(nautilus.filter { it.startsWith("libretexts.org_") }).hasSize(13)
        assertThat(nautilus.filter { it.startsWith("prunelle_") }).hasSize(3)
        // Plan BK: every one of them carries a gbooks list now, the nautilus packs too (to read their books online).
        assertThat(published.packs.filter { id -> id.id in nautilus && id.sidecars.any { it.kind == "gbooks" } }.map { it.id })
            .containsExactlyElementsIn(nautilus)
        assertThat(published.packs.filter { it.content.isBlank() && it.sidecars.any { s -> s.kind == "gbooks" } }.map { it.zimName }
            .filterNot { it.startsWith("libretexts.org_") }).containsExactly(
            "irp.fas.org_en_military-medicine", "smbc-comics.com_en_all", "jeffe.cs.illinois.edu_en_all",
            "milneopentextbooks.org_en_all", "survivorlibrary.com_en_all",
        )

        val libraries = viewModel(CatalogScope.KIWIX_BOOKS).ui.value
        assertThat(libraries.sections.map { it.title }).containsExactly(SourceViewModel.LIBRARIES)
        val rows = libraries.sections.flatMap { it.rows }
        assertThat(rows.map { it.id }).containsExactlyElementsIn(nautilus)
        assertThat(rows.none { it.opensFamily != null }).isTrue()
        assertThat(libraries.categories).isEmpty()

        val gutenberg = viewModel(CatalogScope.GUTENBERG).ui.value.sections.flatMap { it.rows }
        // With the knowledge language English (the default), the English, multilingual and untagged ones (Plan L3).
        assertThat(gutenberg.map { it.id }).containsExactlyElementsIn(published.packs.filter { isGutenberg(it) && inEnglish(it.language) }.map { it.id })

        val kiwix = viewModel(CatalogScope.KIWIX).ui.value.sections.flatMap { it.rows }.map { it.id }
        assertThat(kiwix).containsNoneIn(nautilus + gutenberg.map { it.id })
    }

    /**
     * Plan KB2 Task 4.1: the Library's + is Books by kind over the published catalog: Literature (Granger Classics' set,
     * Project Gutenberg folded to one row, SMBC), Children's books, Manuals & references, Learning; each Kiwix book pack
     * its own row, its meta line its size and "From Kiwix · <provider>".
     */
    @Test fun theBooksScreenShelvesEveryBookSourceByKind() = runTest(main.dispatcher) {
        val published = publishedCatalog()
        catalog.mutable.value = CatalogState(catalog = published)
        val ui = viewModel(CatalogScope.BOOKS).ui.value
        assertThat(ui.sections.map { it.title }).containsExactly("literature", "children", "manuals", "learning").inOrder()
        assertThat(ui.sections.map { it.heading.en() })
            .containsExactly("Literature", "Children's books", "Manuals & references", "Learning").inOrder()
        // Granger Classics' set leads Literature (the screen puts the presets there); Clásicos waits for All languages.
        assertThat(ui.presets.map { BookShelves.presetName(it) }).containsExactly("Granger Classics")
        // Its volumes are on Granger's screen, so the row says how many there are (volumes spec 5.3).
        assertThat(BookShelves.presetMeta(ui.presets.single()).en()).startsWith("437 books · 10 volumes · ")
        assertThat(PresetText.summary(viewModel(CatalogScope.GRANGER).ui.value.presets.first()).en()).doesNotContain("volume")
        val literature = ui.sections.first().rows
        val gutenberg = literature.first()
        assertThat(gutenberg.title).isEqualTo("Project Gutenberg")
        assertThat(gutenberg.opensScope).isEqualTo(CatalogScope.GUTENBERG)
        assertThat(gutenberg.meta.en()).isEqualTo("39 subjects · From Kiwix")
        assertThat(literature.drop(1).map { it.id }).containsExactly("smbc-comics.com_en_all")
        // No Gutenberg pack is its own row anywhere.
        assertThat(ui.sections.flatMap { it.rows }.map { it.id }.filter { it.startsWith("gutenberg_") }).isEmpty()
        val manuals = ui.sections.single { it.title == "manuals" }.rows
        val military = manuals.single { it.id == "irp.fas.org_en_military-medicine" }
        assertThat(military.meta.en()).endsWith(" · From Kiwix · Federation of American Scientists")
        assertThat(manuals.single { it.id == "zimgit-knots_en" }.meta.en()).endsWith(" · From Kiwix")
        // The published catalog's African Storybook set (English; Kiswahili is behind All languages) leads, then Prunelle.
        val children = ui.sections.single { it.title == "children" }.rows
        assertThat(children.first().title).isEqualTo("African Storybook · English")
        assertThat(children.first().meta.en()).endsWith(" · African Storybook Initiative")
        assertThat(children.drop(1).map { it.meta.en()!!.substringAfter(" · ") }.distinct()).containsExactly("From Kiwix · Prunelle")
        // Plan LB3: the 13 LibreTexts packs carry textbook lists, so they're book packs on Learning, "From Kiwix · LibreTexts".
        val learning = ui.sections.single { it.title == "learning" }.rows
        assertThat(learning.map { it.title }.filterNot { it.endsWith(" LibreTexts") })
            .containsExactly("Algorithms", "Milne Open Textbooks").inOrder()
        assertThat(learning.filter { it.title.endsWith(" LibreTexts") }).hasSize(13)
        assertThat(learning.filter { it.title.endsWith(" LibreTexts") }.map { it.meta.en()!!.substringAfter(" · ") }.distinct())
            .containsExactly("From Kiwix · LibreTexts")
        // Searching: one section of matches from every book source, Granger's books first.
        val vm = viewModel(CatalogScope.BOOKS)
        vm.setQuery("hamlet")
        testScheduler.advanceUntilIdle()
        val hamlet = vm.ui.value.sections.single()
        assertThat(hamlet.title).isEqualTo(SourceViewModel.BOOK_RESULTS)
        assertThat(hamlet.rows.first().title).contains("Hamlet")
        vm.setQuery("military medicine")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.single().rows.map { it.id }).contains("irp.fas.org_en_military-medicine")
        vm.setQuery("music")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.single().rows.map { it.id }).contains("gutenberg_en_lcc-m")
    }

    // --- Plan KB2 Task 3.2: African Storybook, sets in their own catalog array ---

    private fun asbCatalog(vararg sets: app.granger.core.catalog.BookSet) = catalogOf(
        books = listOf(bookEntry("gc-emma")),
        presets = listOf(Preset("granger-classics", "Granger Classics: all books", listOf("gc-emma"))),
    ).copy(bookSets = sets.toList())

    @Test fun aBookSetIsOneRowOnItsShelfAndStaysOffGrangersScreen() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = asbCatalog(asbSet(), asbSet("sw", "Kiswahili")))
        val ui = viewModel(CatalogScope.BOOKS).ui.value
        val children = ui.sections.single { it.title == "children" }.rows
        // Kiswahili waits for All languages, as any book in another language does.
        assertThat(children.map { it.id }).containsExactly("set:african-storybook-en")
        val row = children.single()
        assertThat(row.title).isEqualTo("African Storybook · English")
        assertThat(row.opensSet).isEqualTo("african-storybook-en")
        assertThat(row.meta.en()).isEqualTo("3 books · 6.0 MB · African Storybook Initiative")
        assertThat(ui.languageChip).isTrue()
        // The set's presets aren't Granger's: Literature's sets are Granger Classics alone.
        assertThat(ui.presets.map { it.id }).containsExactly("granger-classics")
        // Granger's own screen lists only Granger's books.
        val granger = viewModel(CatalogScope.GRANGER).ui.value
        assertThat(granger.sections.flatMap { it.rows }.map { it.id }).containsExactly("gc-emma")
        assertThat(granger.presets.map { it.id }).containsExactly("granger-classics")
        assertThat(scopeOf(asbSet().books.first())).isEqualTo(CatalogScope.BOOK_SET)
        // All languages brings Kiswahili's row; a search finds the sets' books.
        val vm = viewModel(CatalogScope.BOOKS)
        vm.setAllLanguages(true)
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.single { it.title == "children" }.rows.map { it.title })
            .containsExactly("African Storybook · English", "African Storybook · Kiswahili").inOrder()
        vm.setQuery("hyena")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.sections.single().rows.map { it.title }).containsExactly("Goat and the hyena", "Goat and the hyena")
    }

    @Test fun aBookSetsScreenOffersItsLevelsAndGetsThem() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = asbCatalog(asbSet()))
        val set = asbSet()
        val (a, b, c) = set.books
        downloads.list.value = listOf(record(a.id, DownloadState.INSTALLED, kind = ItemKind.BOOK, filePath = "/internal/books/granger/${a.id}_2026-11-16.epub"))
        val vm = SourceViewModel(
            CatalogScope.BOOK_SET, catalog, downloads, library, bookshelf, volumes, prefs, DeviceTier.ASK, appScope = this,
            io = main.dispatcher, bookSet = set.id,
        )
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        val ui = vm.ui.value
        assertThat(ui.screenTitle.en()).isEqualTo("African Storybook · English")
        assertThat(ui.presets.map { it.id }).containsExactly(set.id, "${set.id}-level-1", "${set.id}-level-2").inOrder()
        assertThat(ui.presets.first().books).isEqualTo(3)
        assertThat(ui.presets.first().onPhone).isEqualTo(1)
        assertThat(ui.sections.map { it.heading.en() }).containsExactly("Level 1", "Level 2").inOrder()
        assertThat(ui.sections.first().rows.map { it.id }).containsExactly(a.id, c.id).inOrder()
        assertThat(ui.sections.first().noun).isEqualTo(SectionNoun.BOOKS)
        // An installed set book opens as a Granger book, as the Classics do.
        assertThat(ui.sections.first().rows.first().bookId).isEqualTo(BookIds.of(BookOrigin.GRANGER, a.id))
        vm.getPreset("${set.id}-level-1")
        testScheduler.advanceUntilIdle()
        assertThat(downloads.enqueued.map { it.first }).containsExactly(c.id)
        vm.get(b.id)
        testScheduler.advanceUntilIdle()
        assertThat(downloads.enqueued.map { it.first }).containsExactly(c.id, b.id).inOrder()
        // Remove takes its shelf row, as a Classic's.
        vm.remove(a.id)
        testScheduler.advanceUntilIdle()
        assertThat(downloads.calls).contains("remove:${a.id}")
    }

    /** Plan KB2 Task 4.1: installed rows show where they stand: a Gutenberg pack on the phone, a Granger book updated. */
    @Test fun theBooksScreenSaysWhatsOnThePhone() = runTest(main.dispatcher) {
        val published = publishedCatalog()
        catalog.mutable.value = CatalogState(catalog = published)
        val music = published.packs.single { it.zimName == "gutenberg_en_lcc-m" }
        val military = published.packs.single { it.zimName == "irp.fas.org_en_military-medicine" }
        library.packList.value = listOf(pack(music.zimUuid).copy(name = music.zimName), pack(military.zimUuid).copy(name = military.zimName))
        val ui = viewModel(CatalogScope.BOOKS).ui.value
        assertThat(ui.sections.first().rows.first().meta.en()).isEqualTo("39 subjects · From Kiwix · 1 on this phone")
        val row = ui.sections.single { it.title == "manuals" }.rows.single { it.id == military.id }
        assertThat(row.status).isEqualTo(ItemStatus.Installed)
        assertThat(row.packId).isEqualTo(military.zimUuid)
        assertThat(row.opens).isTrue()
    }

    @Test fun aPresetRowSaysWhatsLeftOnlyOnceSomeIsHere() {
        val fresh = PresetRow("granger-classics", "Granger Classics: all books", 437, 437, 1_000_000, books = 437, totalBytes = 1_000_000)
        assertThat(BookShelves.presetName(fresh)).isEqualTo("Granger Classics")
        assertThat(BookShelves.presetMeta(fresh).en()).isEqualTo("437 books · 1.0 MB")
        assertThat(BookShelves.presetMeta(fresh.copy(volumes = 1)).en()).isEqualTo("437 books · 1 volume · 1.0 MB")
        assertThat(BookShelves.presetMeta(fresh.copy(onPhone = 430, updates = 3, remainingCount = 7)).en())
            .isEqualTo("437 books · 1.0 MB · 4 of 437 to get · 3 to update")
    }

    /**
     * Plan KB walkthrough 2 (every choice read "Standard"): over the published catalog, and over it without the
     * `flavour` field (main's catalog), each grouped pack's choices are told apart, each by what it is.
     */
    @Test fun everyGroupedPacksChoicesSayWhatDiffersInThePublishedCatalog() {
        val published = publishedCatalog()
        val meaningful = setOf("With pictures", "No pictures", "Mini (intro paragraphs only)")
        for (packs in listOf(published.packs, published.packs.map { it.copy(flavour = "") })) {
            val groups = KiwixList.group(packs).filter { it.flavours.size > 1 }
            assertThat(groups.size).isAtLeast(40)
            for (group in groups) {
                val labels = KiwixList.flavourLabels(group).mapValues { it.value.en() }
                assertWithMessage(group.zimName).that(labels.values.toSet()).hasSize(group.flavours.size)
                assertWithMessage(group.zimName).that(meaningful).containsAtLeastElementsIn(labels.values)
                assertWithMessage(group.zimName).that(group.flavours.map { it.zimName }.distinct()).containsExactly(group.zimName)
            }
            // Wikipedia: best articles is its three flavours, and only them (not the top 1m).
            val top = groups.single { it.zimName == "wikipedia_en_top" }
            assertThat(top.flavours.map { KiwixList.flavourLabels(top).getValue(it.id).en() })
                .containsExactly("With pictures", "No pictures", "Mini (intro paragraphs only)").inOrder()
        }
        // MDWiki's unflavoured ZIM is a pack of its own beside its flavour with pictures.
        val mdwiki = KiwixList.group(published.packs).filter { g -> g.flavours.any { it.zimName == "mdwiki_en_all" } }
        assertThat(mdwiki.map { g -> g.flavours.map { it.id } }).containsExactly(listOf("mdwiki_en_all"), listOf("mdwiki_en_all_maxi"))
        for (group in KiwixList.group(published.packs).filter { it.flavours.size > 1 }) {
            println("flavour group ${group.zimName}: " + group.flavours.joinToString { "${it.id}=${KiwixList.flavourLabels(group).getValue(it.id)}" })
        }
    }

    /** Two flavours alike but for their date are told apart by it; alike but for language, by that. */
    @Test fun flavoursAlikeAreToldApartByWhatDiffers() {
        fun entry(id: String, flavour: String, date: String, language: String = "eng") =
            app.granger.packEntry(id, zimName = "x_en_all").copy(flavour = flavour, snapshotDate = date, language = language)
        val byDate = KiwixList.group(listOf(entry("a", "maxi", "2026-03-05"), entry("b", "maxi", "2025-11-01"), entry("c", "nopic", "2026-03-05"))).single()
        assertThat(KiwixList.flavourLabels(byDate).mapValues { it.value.en() }).containsExactly(
            "a", "With pictures · Updated March 2026", "b", "With pictures · Updated November 2025", "c", "No pictures",
        )
        val byLanguage = KiwixList.group(listOf(entry("a", "mini", "2026-03-05"), entry("b", "mini", "2026-03-05", "fra"))).single()
        assertThat(KiwixList.flavourLabels(byLanguage).values.map { it.en() }).containsExactly("Mini (intro paragraphs only) · English", "Mini (intro paragraphs only) · French")
    }

    // --- Plan WF: Wikipedia as one family ---

    private fun TestScope.kiwixViewModel(family: String? = null): SourceViewModel {
        val vm = SourceViewModel(
            CatalogScope.KIWIX, catalog, downloads, library, bookshelf, volumes, prefs, DeviceTier.ASK, appScope = this,
            io = main.dispatcher, family = family,
        )
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        return vm
    }

    private fun installed(vararg ids: String): List<app.granger.core.library.Pack> {
        val packs = publishedCatalog().packs.associateBy { it.id }
        return ids.map { id -> packs.getValue(id).let { pack(it.zimUuid).copy(name = it.zimName) } }
    }

    private fun SourceViewModel.rows() = ui.value.sections.flatMap { it.rows }
    private fun SourceViewModel.wikipedia() = rows().single { it.title == "Wikipedia" }
    private fun SourceViewModel.wikiMed() = rows().first { it.title == "WikiMed" }

    @Test fun theKiwixListShowsOneWikipediaRowWithFourSlicesAndOneWikivoyageRow() = runTest(main.dispatcher) {
        val published = publishedCatalog()
        catalog.mutable.value = CatalogState(catalog = published)
        val vm = kiwixViewModel()
        val rows = vm.rows()
        val wikipedia = vm.wikipedia()
        assertThat(wikipedia.description.en()).isEqualTo("The free encyclopedia, from 100 essential articles to all of it.")
        assertThat(wikipedia.slices.map { it.label }).containsExactly(
            "100 essential articles", "Best 50,000 articles", "Top 1 million articles", "Everything",
        ).inOrder()
        assertThat(wikipedia.pictures.map { it.label.en() }).containsExactly("With pictures", "No pictures", "Mini (intro paragraphs only)").inOrder()
        assertThat(vm.ui.value.sections.first { wikipedia in it.rows }.title).isEqualTo(SourceViewModel.RECOMMENDED)
        val voyage = rows.single { it.title == "Wikivoyage" }
        assertThat(voyage.slices.map { it.label }).containsExactly("Europe", "The whole world").inOrder()
        // No slice has a row of its own, nor the sample; of the subjects only WikiMed keeps one.
        val slices = published.packs.filter { it.isSlice }.mapTo(HashSet()) { it.id }
        assertThat(rows.filter { it.id in slices }.map { it.title }).containsExactly("Wikipedia", "Wikivoyage")
        assertThat(rows.map { it.title }).doesNotContain("Wikipedia sample: Ray Charles (2 MB)")
        val subjects = published.packs.filter { it.isSubject }.mapTo(HashSet()) { it.id }
        assertThat(rows.filter { it.id in subjects }.map { it.title }.distinct()).containsExactly("WikiMed")
        assertThat(wikipedia.subjects).isEqualTo("subjects:wikipedia_en:wikipedia_en_top")
        // A search still finds a subject, with what it adds.
        vm.setQuery("chemistry")
        testScheduler.advanceUntilIdle()
        assertThat(vm.rows().first { it.title == "Chemistry (Wikipedia)" }.adds.en()).startsWith("Adds about")
    }

    @Test fun theDefaultIsBest50000WithPictures() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = publishedCatalog())
        val wikipedia = kiwixViewModel().wikipedia()
        assertThat(wikipedia.id).isEqualTo("wikipedia_en_top_maxi")
        assertThat(wikipedia.slices.single { it.chosen }.label).isEqualTo("Best 50,000 articles")
        assertThat(wikipedia.pictures.single { it.chosen }.label.en()).isEqualTo("With pictures")
        assertThat(wikipedia.status).isEqualTo(ItemStatus.NotInstalled)
    }

    @Test fun sizesFollowThePicturesChoice() = runTest(main.dispatcher) {
        val published = publishedCatalog()
        catalog.mutable.value = CatalogState(catalog = published)
        val vm = kiwixViewModel()
        fun size(id: String) = published.packs.single { it.id == id }.downloadBytes   // the file, its vectors and its time index
        assertThat(vm.wikipedia().slices.map { it.sizeBytes }).containsExactly(
            size("wikipedia_en_100"), size("wikipedia_en_top_maxi"), size("wikipedia_en_top1m_maxi"), size("wikipedia_en_all_maxi"),
        ).inOrder()
        vm.choosePictures("wikipedia_en", "nopic")
        testScheduler.advanceUntilIdle()
        val nopic = vm.wikipedia()
        assertThat(nopic.id).isEqualTo("wikipedia_en_top_nopic")
        assertThat(nopic.slices.map { it.sizeBytes }).containsExactly(
            size("wikipedia_en_100"), size("wikipedia_en_top_nopic"), size("wikipedia_en_top1m_nopic"), size("wikipedia_en_all_nopic"),
        ).inOrder()
        // The 100 comes one way only, and says so.
        assertThat(nopic.slices.first().note.en()).isEqualTo("With pictures only")
        vm.chooseSlice("wikipedia_en", "wikipedia_en_100")
        testScheduler.advanceUntilIdle()
        val hundred = vm.wikipedia()
        assertThat(hundred.id).isEqualTo("wikipedia_en_100")
        assertThat(hundred.pictures.filter { it.enabled }.map { it.flavour }).containsExactly("maxi")
        assertThat(hundred.pictures.single { it.flavour == "mini" }.reason.en()).isEqualTo("Not offered for 100 essential articles")
        vm.chooseSlice("wikipedia_en", "wikipedia_en_top1m")
        vm.choosePictures("wikipedia_en", "mini")
        testScheduler.advanceUntilIdle()
        assertThat(vm.wikipedia().id).isEqualTo("wikipedia_en_top1m_mini")
        assertThat(vm.wikipedia().sizeBytes).isEqualTo(size("wikipedia_en_top1m_mini"))
        assertThat(KiwixList.adds(published.packs.first { it.isSubject }, published.packs.single { it.id == "wikipedia_en_100" }, 4, "Wikipedia", false))
            .isNotNull()
    }

    @Test fun getFetchesTheChosenSliceAndPictures() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = publishedCatalog())
        val vm = kiwixViewModel()
        vm.chooseSlice("wikipedia_en", "wikipedia_en_100")
        testScheduler.advanceUntilIdle()
        vm.get(vm.wikipedia().id)
        testScheduler.advanceUntilIdle()
        assertThat(downloads.enqueued.map { it.first }).containsExactly("wikipedia_en_100")
    }

    @Test fun aSubjectSaysWhatItAddsToTheChosenSliceThenTheInstalledOne() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = publishedCatalog())
        val vm = kiwixViewModel()
        assertThat(vm.wikiMed().adds.en()).isEqualTo("Adds about 69,600 articles to Best 50,000 (95% new)")
        vm.chooseSlice("wikipedia_en", "wikipedia_en_top1m")
        testScheduler.advanceUntilIdle()
        assertThat(vm.wikiMed().adds.en()).isEqualTo("Adds about 47,800 articles to Top 1 million (66% new)")
        // Once a slice is on the phone, that is the one compared against, whatever is chosen.
        library.packList.value = installed("wikipedia_en_top_nopic")
        testScheduler.advanceUntilIdle()
        assertThat(vm.wikiMed().adds.en()).isEqualTo("Adds about 69,600 articles to your Best 50,000 (95% new)")
        assertThat(vm.wikiMed().covered).isFalse()
    }

    @Test fun withEverythingInstalledASubjectIsAlreadyInside() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = publishedCatalog())
        library.packList.value = installed("wikipedia_en_all_nopic")
        val vm = kiwixViewModel()
        assertThat(vm.wikiMed().adds.en()).isEqualTo("Already inside your Wikipedia")
        assertThat(vm.wikiMed().covered).isTrue()
        val wikipedia = vm.wikipedia()
        assertThat(wikipedia.slices.single { it.chosen }.label).isEqualTo("Everything")
        assertThat(wikipedia.status).isEqualTo(ItemStatus.Installed)
    }

    @Test fun addASubjectListsTheSubjectsAToZWithWhatEachAdds() = runTest(main.dispatcher) {
        val published = publishedCatalog()
        catalog.mutable.value = CatalogState(catalog = published)
        val vm = kiwixViewModel(family = "subjects:wikipedia_en:wikipedia_en_top1m")
        val ui = vm.ui.value
        assertThat(ui.familyTitle.en()).isEqualTo("Wikipedia subjects")
        val rows = ui.sections.single().rows
        val expected = published.packs.filter { it.isSubject && !it.sample && inEnglish(it.language) }.map { it.zimName }.distinct()
        assertThat(rows).hasSize(expected.size)
        assertThat(rows.map { it.title }).isInOrder(compareBy<String> { app.granger.core.library.ShelfKey.of(it) })
        assertThat(rows.all { it.adds.en()?.contains("to Top 1 million") == true }).isTrue()
        assertThat(rows.map { it.title }).containsAtLeast("Astronomy", "Chemistry", "WikiMed")
        assertThat(rows.none { it.title.contains("Wikipedia") }).isTrue()
        assertThat(rows.single { it.title == "WikiMed" }.adds.en()).isEqualTo("Adds about 47,800 articles to Top 1 million (66% new)")
    }

    @Test fun addsCountsAreRoundedSensibly() {
        assertThat(KiwixList.roundCount(69_619)).isEqualTo(69_600L)
        assertThat(KiwixList.roundCount(306_432)).isEqualTo(306_000L)
        assertThat(KiwixList.roundCount(1_911)).isEqualTo(1_900L)
        assertThat(KiwixList.roundCount(592)).isEqualTo(590L)
        assertThat(KiwixList.roundCount(7)).isEqualTo(7L)
    }

    @Test fun aSliceInsideABiggerOneOnThePhoneSaysSo() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = publishedCatalog())
        library.packList.value = installed("wikipedia_en_top1m_nopic")
        val vm = kiwixViewModel()
        val wikipedia = vm.wikipedia()
        assertThat(wikipedia.slices.single { it.chosen }.label).isEqualTo("Top 1 million articles")
        assertThat(wikipedia.slices.map { it.inside.en() }).containsExactly(
            "Inside your Top 1 million", "Inside your Top 1 million", null, null,
        ).inOrder()
        vm.chooseSlice("wikipedia_en", "wikipedia_en_top")
        testScheduler.advanceUntilIdle()
        val top = vm.wikipedia()
        assertThat(top.insideOf.en()).isEqualTo("Inside your Top 1 million")
        assertThat(top.packId).isEqualTo(publishedCatalog().packs.single { it.id == "wikipedia_en_top1m_nopic" }.zimUuid)
    }

    @Test fun anotherPicturesChoiceOfTheSliceOnThePhoneIsASwitch() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = publishedCatalog())
        library.packList.value = installed("wikipedia_en_top_nopic")
        val vm = kiwixViewModel()
        assertThat(vm.wikipedia().id).isEqualTo("wikipedia_en_top_nopic")
        assertThat(vm.wikipedia().switches).isFalse()
        vm.choosePictures("wikipedia_en", "maxi")
        testScheduler.advanceUntilIdle()
        val switch = vm.wikipedia()
        assertThat(switch.switches).isTrue()
        assertThat(switch.switchFrom!!.label.en()).isEqualTo("Best 50,000 articles, No pictures")
        assertThat(switch.switchTo!!.label.en()).isEqualTo("Best 50,000 articles, With pictures")
        // A bigger slice is a Get, not a Switch: the smaller one is offered for removal once it's in (Decision 5).
        vm.chooseSlice("wikipedia_en", "wikipedia_en_top1m")
        testScheduler.advanceUntilIdle()
        assertThat(vm.wikipedia().switches).isFalse()
        assertThat(vm.wikipedia().status).isEqualTo(ItemStatus.NotInstalled)
    }

    @Test fun theReferenceDomainShowsTheWikipediaRow() = runTest(main.dispatcher) {
        catalog.mutable.value = CatalogState(catalog = publishedCatalog())
        val vm = SourceViewModel(
            CatalogScope.KIWIX, catalog, downloads, library, bookshelf, volumes, prefs, DeviceTier.ASK, appScope = this,
            io = main.dispatcher, domain = "reference",
        )
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        val recommended = vm.ui.value.sections.first()
        assertThat(recommended.title).isEqualTo(SourceViewModel.RECOMMENDED)
        assertThat(recommended.rows.map { it.title }).contains("Wikipedia")
        assertThat(vm.rows().count { it.title == "Wikipedia" }).isEqualTo(1)
    }

    /** Plan WF Decision 5: a preset holding two slices of one set queues only the bigger; one already inside isn't queued. */
    @Test fun aPresetQueuesOnlyTheBiggestSliceOfASet() = runTest(main.dispatcher) {
        val best = kiwix("wikipedia_en_top_maxi", "Reference", zimName = "wikipedia_en_top")
            .copy(setId = "wikipedia_en", setRank = 2, setLabel = "Best 50,000 articles")
        val million = kiwix("wikipedia_en_top1m_nopic", "Reference", zimName = "wikipedia_en_top1m")
            .copy(setId = "wikipedia_en", setRank = 3, setLabel = "Top 1 million articles")
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(listOf(best, million), presets = listOf(Preset("comprehensive", "Comprehensive", listOf(best.id, million.id)))),
        )
        val vm = viewModel(CatalogScope.KIWIX)
        vm.getPreset("comprehensive")
        testScheduler.advanceUntilIdle()
        assertThat(downloads.enqueued.map { it.first }).containsExactly(million.id)
    }

    /** Whether an English-language library lists an entry in [language]: English, multilingual or untagged (Plan L3). */
    private fun inEnglish(language: String) = app.granger.core.catalog.Languages.codes(language)
        .let { it.isEmpty() || "mul" in it || app.granger.core.catalog.ENGLISH in it }
}
