package app.granger.library

import app.granger.MainDispatcherRule
import app.granger.core.catalog.PackEntry
import app.granger.core.library.Book
import app.granger.core.library.BookFormat
import app.granger.core.library.BookIds
import app.granger.core.library.BookOrigin
import app.granger.core.library.Loose
import app.granger.core.library.ManifestCollection
import app.granger.core.library.ManifestEdition
import app.granger.core.library.ManifestItem
import app.granger.core.library.PackStatus
import app.granger.online.Availability
import app.granger.online.RemoteCollection
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Plan BK Tasks 4–6: a book pack's collection read online, its marks, the big-book question and reading editions. */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteCollectionViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private val pack = PackEntry(
        id = "zimgit-knots_en", title = "A Library of Knots", category = "other", language = "eng", sizeBytes = 28_000_000,
        sha256 = "a".repeat(64), urls = listOf("https://download.kiwix.org/zim/other/zimgit-knots_en_2024-08.zim"),
        snapshotDate = "2024-08", license = "", hasFulltextIndex = false, zimUuid = "u", zimName = "zimgit-knots_en", content = "books",
    )

    private fun item(key: String, title: String, bytes: Long = 1_000_000, edition: ManifestEdition? = null, group: String = "") = ManifestItem(
        key = key, path = "files/$key", format = BookFormat.PDF, title = title, author = "Various", description = "", language = "",
        groupName = group, ord = 0, bytes = bytes, partOf = null, workKey = null, workTitle = null, partNo = null,
        zimOffset = 1234, sha256 = null, edition = edition,
    )

    private val rigging = ManifestEdition("https://x/re-rigging.epub", "b".repeat(64), 4_800_000, "Rigging Techniques", "re-rigging")
    private val items = listOf(
        item("Knots (2).pdf", "Take me fishing"),
        item("Knots (6).pdf", "Knots, Splices, Attachments and Ladders", edition = rigging),
        item("Knots (11).pdf", "Knots", bytes = 80L * 1024 * 1024),
    )
    private val remote by lazy {
        RemoteCollection(pack, tmp.newFile(), ManifestCollection("A Library of Knots", "books", "", emptyList(), origin = "nautilus"), items)
    }

    private val books = MutableStateFlow<List<Book>>(emptyList())
    private val reads = mutableListOf<String>()
    private val editionReads = mutableListOf<String>()
    private val keptBooks = mutableListOf<String>()
    private val keptEditions = mutableListOf<String>()

    private fun vm() = RemoteCollectionViewModel(
        load = { remote },
        books = books,
        read = { key, progress -> reads += key; progress(5, 10); remote.bookId(items.first { it.key == key }) },
        keepBook = { id -> keptBooks += id; true },
        keepPack = { true },
        packQueued = MutableStateFlow(false),
        capBytes = { 300L * 1024 * 1024 },
        online = { true },
        readEdition = { id -> editionReads += id; BookIds.of(BookOrigin.GRANGER, id) },
        keepEdition = { id -> keptEditions += id; true },
        io = main.dispatcher,
    )

    private fun book(id: String, origin: BookOrigin, loose: String?, hidden: Boolean) = Book(
        id = id, origin = origin, sourceRef = "", filePath = tmp.newFile().absolutePath, title = "", author = "", translator = "",
        date = "", language = "", subjects = "", description = "", coverPath = null, sizeBytes = 1, status = PackStatus.OK,
        indexedAt = null, addedAt = 1, format = BookFormat.PDF, hidden = hidden, loose = loose,
    )

    @Test fun aTapReadsTheBookFromThePackAndOpensIt() = runTest(main.dispatcher) {
        val vm = vm()
        val events = mutableListOf<RemoteEvent>()
        backgroundScope.launch { vm.event.collect { events += it } }
        backgroundScope.launch { vm.ui.collect {} }
        advanceUntilIdle()
        val ui = vm.ui.value
        assertThat(ui.total).isEqualTo(3)
        vm.open(ui.sections.single().rows.first())
        advanceUntilIdle()
        assertThat(reads).containsExactly("Knots (2).pdf")
        assertThat(events.single()).isEqualTo(RemoteEvent.Open("book:nautilus:zimgit-knots_en/Knots (2).pdf", "Take me fishing"))
    }

    @Test fun aBigBookAsksFirstAndKeepReadsThenKeeps() = runTest(main.dispatcher) {
        val vm = vm()
        backgroundScope.launch { vm.ui.collect {} }
        backgroundScope.launch { vm.event.collect {} }
        advanceUntilIdle()
        val big = vm.ui.value.sections.single().rows.first { it.key == "Knots (11).pdf" }
        vm.open(big)
        advanceUntilIdle()
        assertThat(vm.ui.value.bigAsk!!.bytes).isEqualTo(80L * 1024 * 1024)
        assertThat(reads).isEmpty()
        vm.answerBig(read = false, keep = true)
        advanceUntilIdle()
        assertThat(reads).containsExactly("Knots (11).pdf")
        assertThat(keptBooks).containsExactly("book:nautilus:zimgit-knots_en/Knots (11).pdf")
    }

    @Test fun aBookWithAReadingEditionOpensTheEditionAndOriginalScanTheFile() = runTest(main.dispatcher) {
        val vm = vm()
        val events = mutableListOf<RemoteEvent>()
        backgroundScope.launch { vm.event.collect { events += it } }
        backgroundScope.launch { vm.ui.collect {} }
        advanceUntilIdle()
        val row = vm.ui.value.sections.single().rows.first { it.key == "Knots (6).pdf" }
        assertThat(row.edition).isEqualTo("Rigging Techniques")
        assertThat(row.editionBytes).isEqualTo(4_800_000)
        vm.open(row)
        advanceUntilIdle()
        assertThat(editionReads).containsExactly("re-rigging")
        assertThat(reads).isEmpty()
        assertThat((events.last() as RemoteEvent.Open).bookId).isEqualTo("book:granger:re-rigging")
        vm.openOriginal(row)
        advanceUntilIdle()
        assertThat(reads).containsExactly("Knots (6).pdf")
        vm.keep(row)
        advanceUntilIdle()
        assertThat(keptEditions).containsExactly("re-rigging")
        assertThat(keptBooks).isEmpty()
    }

    @Test fun marksComeFromTheLibraryRowsEditionsByTheirGrangerBook() = runTest(main.dispatcher) {
        val vm = vm()
        backgroundScope.launch { vm.ui.collect {} }
        advanceUntilIdle()
        books.value = listOf(
            book("book:nautilus:zimgit-knots_en/Knots (2).pdf", BookOrigin.NAUTILUS, Loose.SAVED, hidden = true),
            book("book:nautilus:zimgit-knots_en/Knots (11).pdf", BookOrigin.NAUTILUS, Loose.KEPT, hidden = false),
            book("book:granger:re-rigging", BookOrigin.GRANGER, null, hidden = true),
        )
        advanceUntilIdle()
        val marks = vm.ui.value.sections.single().rows.associate { it.key to it.mark }
        assertThat(marks["Knots (2).pdf"]).isEqualTo(Availability.Saved)
        assertThat(marks["Knots (11).pdf"]).isEqualTo(Availability.OnPhone(full = true))
        assertThat(marks["Knots (6).pdf"]).isEqualTo(Availability.Saved)  // the edition, opened without keeping
        assertThat(vm.ui.value.kept).isEqualTo(1)
    }

    @Test fun noListSaysSo() = runTest(main.dispatcher) {
        val vm = RemoteCollectionViewModel(
            load = { null }, books = books, read = { _, _ -> null }, keepBook = { false }, keepPack = { false },
            packQueued = MutableStateFlow(false), capBytes = { 0 }, online = { false }, io = main.dispatcher,
        )
        backgroundScope.launch { vm.ui.collect {} }
        advanceUntilIdle()
        assertThat(vm.ui.value.noList).isTrue()
        assertThat(vm.ui.value.loading).isFalse()
    }

    // --- Plan LB: a very large pack (G7) and Keep all for a section (call 10) ---

    private val survivor = pack.copy(id = "survivorlibrary.com_en_all", title = "Survivor Library", zimName = "survivorlibrary.com_en_all", sizeBytes = 220_347_600_505, description = "How to survive")
    private val sections = listOf(
        item("m1", "Field surgery", bytes = 10_000_000, group = "Medicine"),
        item("m2", "Herbal remedies", bytes = 20_000_000, group = "Medicine"),
        item("s1", "The smithy", bytes = 0, group = "Blacksmithing"),
    )
    private val bigRemote by lazy {
        RemoteCollection(survivor, tmp.newFile(), ManifestCollection("Survivor Library", "books", "", listOf("Medicine", "Blacksmithing")), sections)
    }

    private fun bigVm(gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null) = RemoteCollectionViewModel(
        load = { bigRemote },
        books = books,
        read = { key, _ -> gate?.await(); reads += key; bigRemote.bookId(sections.first { it.key == key }) },
        keepBook = { id -> keptBooks += id; true },
        keepPack = { true },
        packQueued = MutableStateFlow(false),
        capBytes = { 300L * 1024 * 1024 },
        online = { true },
        io = main.dispatcher,
        freeBytes = { 41_000_000_000 },
    )

    @Test fun aVeryLargePackSaysSoAndOffersKeepAllPerSection() = runTest(main.dispatcher) {
        val vm = bigVm()
        backgroundScope.launch { vm.ui.collect {} }
        advanceUntilIdle()
        val ui = vm.ui.value
        assertThat(ui.veryLarge).isTrue()
        assertThat(ui.freeBytes).isEqualTo(41_000_000_000)
        assertThat(ui.previewUrl).isEqualTo("https://library.kiwix.org/content/zimgit-knots_en_2024-08/")
        assertThat(ui.sectionKeeps.getValue("Medicine").bytes).isEqualTo(30_000_000)
        assertThat(ui.sectionKeeps.getValue("Blacksmithing").bytes).isNull()
    }

    @Test fun keepAllAsksFirstThenKeepsEachBookOnItsOwn() = runTest(main.dispatcher) {
        val vm = bigVm()
        val events = mutableListOf<RemoteEvent>()
        backgroundScope.launch { vm.ui.collect {} }
        backgroundScope.launch { vm.event.collect { events += it } }
        advanceUntilIdle()
        vm.askKeepSection("Medicine")
        advanceUntilIdle()
        assertThat(vm.ui.value.sectionAsk!!.count).isEqualTo(2)
        assertThat(reads).isEmpty()
        vm.answerSection(keep = true)
        advanceUntilIdle()
        assertThat(reads).containsExactly("m1", "m2").inOrder()
        assertThat(keptBooks).containsExactly("book:kiwix:survivorlibrary.com_en_all/m1", "book:kiwix:survivorlibrary.com_en_all/m2").inOrder()
        assertThat(vm.ui.value.keeping).isNull()
        testScheduler.runCurrent() // the event collector is background work, which advanceUntilIdle leaves
        assertThat(events.map { (it as RemoteEvent.Say).text }).containsExactly(
            app.granger.UiText.Plural("lb_section_keeping", 2, 2), app.granger.UiText.Plural("lb_section_kept", 2, 2),
        ).inOrder()
    }

    /** Tester feedback 2026-12-14: a second section's Keep all queues behind the first instead of being greyed out. */
    @Test fun aSecondKeepAllQueuesBehindTheFirst() = runTest(main.dispatcher) {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val vm = bigVm(gate)
        val events = mutableListOf<RemoteEvent>()
        backgroundScope.launch { vm.ui.collect {} }
        backgroundScope.launch { vm.event.collect { events += it } }
        advanceUntilIdle()
        vm.askKeepSection("Medicine")
        vm.answerSection(keep = true)
        advanceUntilIdle()
        assertThat(vm.ui.value.keeping).isEqualTo(SectionProgress("Medicine", 0, 2))
        vm.askKeepSection("Medicine") // already being kept: no second question
        advanceUntilIdle()
        assertThat(vm.ui.value.sectionAsk).isNull()
        vm.askKeepSection("Blacksmithing")
        advanceUntilIdle()
        assertThat(vm.ui.value.sectionAsk!!.name).isEqualTo("Blacksmithing")
        vm.answerSection(keep = true)
        advanceUntilIdle()
        assertThat(vm.ui.value.queued).containsExactly("Blacksmithing")
        assertThat(reads).isEmpty()
        gate.complete(Unit)
        advanceUntilIdle()
        assertThat(reads).containsExactly("m1", "m2", "s1").inOrder()
        assertThat(vm.ui.value.keeping).isNull()
        assertThat(vm.ui.value.queued).isEmpty()
        testScheduler.runCurrent()
        assertThat(events.map { (it as RemoteEvent.Say).text }).containsExactly(
            app.granger.UiText.Plural("lb_section_keeping", 2, 2), app.granger.UiText.Plural("lb_section_queued", 1, 1),
            app.granger.UiText.Plural("lb_section_kept", 2, 2), app.granger.UiText.Plural("lb_section_kept", 1, 1),
        ).inOrder()
    }

    @Test fun noToKeepAllKeepsNothingAndASmallPackHasNoKeepAll() = runTest(main.dispatcher) {
        val vm = bigVm()
        backgroundScope.launch { vm.ui.collect {} }
        advanceUntilIdle()
        vm.askKeepSection("Blacksmithing")
        vm.answerSection(keep = false)
        advanceUntilIdle()
        assertThat(reads).isEmpty()
        val small = vm()
        backgroundScope.launch { small.ui.collect {} }
        advanceUntilIdle()
        assertThat(small.ui.value.veryLarge).isFalse()
        assertThat(small.ui.value.sectionKeeps).isEmpty()
    }

    /** Walkthrough 1: the parts one reading edition replaces (USDA's eight canning guides) are that one book, once. */
    @Test fun partsOfOneReadingEditionAreOneRow() = runTest(main.dispatcher) {
        val canning = ManifestEdition("https://x/re-canning.epub", "c".repeat(64), 4_272_237, "Complete Guide to Home Canning", "re-canning")
        val parts = (0..7).map { item("GUIDE0$it.pdf", "Part $it", edition = canning) } + item("Other.pdf", "Another book")
        val r = RemoteCollection(pack, tmp.newFile(), ManifestCollection("USDA", "books", "", emptyList(), origin = "nautilus"), parts)
        val vm = RemoteCollectionViewModel(
            load = { r }, books = books, read = { _, _ -> null }, keepBook = { true }, keepPack = { true },
            packQueued = MutableStateFlow(false), capBytes = { Long.MAX_VALUE }, online = { true }, io = main.dispatcher,
        )
        backgroundScope.launch { vm.ui.collect {} }
        advanceUntilIdle()
        val rows = vm.ui.value.sections.flatMap { it.rows }
        assertThat(rows.map { it.edition ?: it.title }).containsExactly("Complete Guide to Home Canning", "Another book").inOrder()
        assertThat(vm.ui.value.total).isEqualTo(2)
    }

    // ---- Plan LB3 round 3: a LibreTexts pack's collection before it's kept, and no dead end without a list.

    private val stats = pack.copy(id = "libretexts.org_en_stats", title = "Statistics LibreTexts", sizeBytes = 215_779_148, zimName = "libretexts.org_en_stats")

    private fun textbook(key: String, title: String, group: String, pages: Int) = ManifestItem(
        key = key, path = key, format = BookFormat.TEXTBOOK, title = title, author = "OpenStax", description = "", language = "",
        groupName = group, ord = 0, bytes = 0, partOf = null, workKey = null, workTitle = null, partNo = null,
        zimOffset = null, sha256 = null, edition = null, pageCount = pages,
    )

    private val textbooks = listOf(
        textbook("Bookshelves/Introductory_Statistics/Intro_1e", "Introductory Statistics 1e", "Introductory Statistics", 204),
        textbook("Courses/Lumen_Learning/Stats", "Concepts in Statistics", "Lumen Learning", 120),
        textbook("Courses/Cerritos/Stats", "Elementary Statistics", "Courses", 88),
    )
    private val statsRemote by lazy {
        RemoteCollection(stats, tmp.newFile(), ManifestCollection("Statistics LibreTexts", "books", "LibreTexts", listOf("Introductory Statistics", "Courses", "Lumen Learning")), textbooks)
    }

    private fun textbookVm(load: suspend () -> RemoteCollection?, queued: Boolean = false, here: Boolean = false) = RemoteCollectionViewModel(
        load = load, books = books, read = { key, _ -> reads += key; null }, keepBook = { true }, keepPack = { true },
        packQueued = MutableStateFlow(queued), capBytes = { 300L * 1024 * 1024 }, online = { true }, io = main.dispatcher,
        packHere = MutableStateFlow(here), entry = { stats },
    )

    /** The next thing the screen is told (events are a channel: read here rather than by a collector). */
    private suspend fun next(vm: RemoteCollectionViewModel) = kotlinx.coroutines.withTimeout(5_000) { vm.event.first() }

    @Test fun aTextbookPacksTextbooksListBySectionWithTheirPagesAndATapOffersToKeepThePack() = runTest(main.dispatcher) {
        val vm = textbookVm({ statsRemote })
        backgroundScope.launch { vm.ui.collect {} }
        advanceUntilIdle()
        val ui = vm.ui.value
        assertThat(ui.sections.map { it.name }).containsExactly("Introductory Statistics", "Courses", "Lumen Learning").inOrder()
        val intro = ui.sections.first().rows.single()
        assertThat(intro.textbook).isTrue()
        assertThat(intro.pages).isEqualTo(204)
        assertThat(ui.packBytes).isEqualTo(215_779_148)
        vm.open(intro)
        assertThat(next(vm)).isEqualTo(RemoteEvent.AskKeepPack)
        assertThat(reads).isEmpty()                                  // no online read that would fail
        vm.keep(intro)                                               // Keep this book on a textbook: the pack too
        assertThat(next(vm)).isEqualTo(RemoteEvent.AskKeepPack)
    }

    @Test fun aTextbookOnceThePackIsComingOrHereSaysSoOrOpensIt() = runTest(main.dispatcher) {
        val coming = textbookVm({ statsRemote }, queued = true)
        backgroundScope.launch { coming.ui.collect {} }
        advanceUntilIdle()
        coming.open(coming.ui.value.sections.first().rows.single())
        assertThat(next(coming)).isEqualTo(RemoteEvent.Say(app.granger.UiText.Res("bk_keep_collection_queued")))

        val here = textbookVm({ statsRemote }, here = true)
        backgroundScope.launch { here.ui.collect {} }
        advanceUntilIdle()
        here.open(here.ui.value.sections.first().rows.single())
        assertThat(next(here)).isEqualTo(RemoteEvent.OpenInstalled)
    }

    @Test fun withNoListTheScreenKeepsThePacksTitleAndSizeSoKeepStaysAndRetryLoadsIt() = runTest(main.dispatcher) {
        var list: RemoteCollection? = null
        val vm = textbookVm({ list })
        backgroundScope.launch { vm.ui.collect {} }
        advanceUntilIdle()
        val none = vm.ui.value
        assertThat(none.noList).isTrue()
        assertThat(none.loading).isFalse()
        assertThat(none.title).isEqualTo("Statistics LibreTexts")
        assertThat(none.packBytes).isEqualTo(215_779_148)   // Keep the whole collection · 216 MB
        assertThat(none.veryLarge).isFalse()
        list = statsRemote
        vm.retry()
        advanceUntilIdle()
        assertThat(vm.ui.value.noList).isFalse()
        assertThat(vm.ui.value.total).isEqualTo(3)
    }

    @Test fun aCollectionOpenedBeforeTheCatalogIsInWaitsForIt() = runTest {
        // The cause of round 3's dead end: opened straight onto the screen, the catalog wasn't in yet, so no pack, no list.
        val state = MutableStateFlow(app.granger.core.catalog.CatalogState())
        val source = object : app.granger.core.catalog.CatalogSource {
            override val state = state
            override suspend fun load() { launch { kotlinx.coroutines.delay(500); state.value = app.granger.core.catalog.CatalogState(app.granger.core.catalog.Catalog(1, "", packs = listOf(stats))) } }
            override suspend fun refresh() {}
        }
        assertThat(app.granger.online.catalogPack(source, stats.id)?.title).isEqualTo("Statistics LibreTexts")
        assertThat(app.granger.online.catalogPack(source, "not.there")).isNull()
    }
}
