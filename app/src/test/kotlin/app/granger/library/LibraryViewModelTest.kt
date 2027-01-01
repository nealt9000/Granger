package app.granger.library

import app.granger.resolve
import android.net.Uri
import app.granger.FakeBookshelf
import app.granger.FakeLibrary
import app.granger.core.library.Bookshelf
import app.granger.core.library.ImportResult
import app.granger.FakeShelves
import app.granger.MainDispatcherRule
import app.granger.book
import app.granger.pack
import app.granger.player.audiobook
import app.granger.core.library.AlbumSummary
import app.granger.core.library.CollectionRow
import app.granger.core.library.MediaType
import app.granger.core.library.PackStatus
import app.granger.core.library.Shelf
import app.granger.core.library.ShelfCollection
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.InputStream
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.launch
import kotlinx.io.Source

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val library = FakeLibrary()
    private val shelves = FakeShelves()

    private class ImportingShelf : Bookshelf by FakeBookshelf() {
        override suspend fun importFrom(displayName: String, open: () -> Source): ImportResult =
            if (displayName == "bad.epub") ImportResult.Unsupported else ImportResult.Imported(displayName)
    }

    private fun TestScope.vm() =
        LibraryViewModel(shelves, library, ImportRunner(ImportingShelf(), { java.io.ByteArrayInputStream(ByteArray(1)) }, nameOf = { it.lastPathSegment.orEmpty() }), appScope = this, io = main.dispatcher)

    private fun shelf(type: String, vararg collections: Pair<String, Int>) = Shelf(
        MediaType(type.lowercase(), type, builtIn = true, sortOrder = 0),
        collections.map { (name, count) ->
            CollectionRow(
                ShelfCollection("c:$name", name, type.lowercase(), userCreated = false, defaultKey = name),
                List(count) { pack("$name-$it") },
            )
        },
    )

    @Test fun refreshRescansTheLibrary() = runTest(main.dispatcher) {
        val vm = vm()
        vm.refresh()
        vm.refresh()
        testScheduler.advanceUntilIdle()
        assertThat(library.refreshes).isEqualTo(2)
    }

    /** Plan U3c Decision 2: the Library is books; the Kiwix folder, pack collections and Maps are Browse's. */
    @Test fun theLibraryIsBooksWithNoReferenceOrMaps() = runTest(main.dispatcher) {
        val folder = CollectionRow(
            ShelfCollection("c:kiwix", "Kiwix", "literature", userCreated = false, defaultKey = "kiwix"), emptyList(),
            children = shelf("Literature", "Wikipedia" to 3).collections,
        )
        val classics = bookRow("Granger Classics", 2)
        val mine = bookRow("My books", 1)
        val granger = shelf("Literature", "Granger packs" to 1).collections.single()
        shelves.shelfList.value = listOf(
            shelf("Music", "Phone" to 1),
            shelf("Literature").copy(collections = listOf(classics, granger, folder, mine)),
            shelf("Maps", "OpenStreetMap" to 1),
            shelf("Audiobooks", "LibriVox" to 1),
        )
        val ui = vm().ui.filterNotNull().first()
        // Music and Audiobooks are Listen's (Plan U2 Decision 4); packs and maps, Browse's.
        assertThat(ui.kinds.map { it.title.resolve(ApplicationProvider.getApplicationContext()) }).containsExactly("Books")
        assertThat(ui.kinds.single().collections.map { it.collection.name }).containsExactly("Granger Classics", "My books").inOrder()
        assertThat(ui.kinds.single().id).isEqualTo(BOOKS_KIND)
        assertThat(ui.kinds.single().mediaTypeId).isEqualTo("literature")
        assertThat(ui.emptyLibrary).isFalse()
    }

    @Test fun packsAloneLeaveTheLibraryEmpty() = runTest(main.dispatcher) {
        val folder = CollectionRow(
            ShelfCollection("c:kiwix", "Kiwix", "literature", userCreated = false, defaultKey = "kiwix"), emptyList(),
            children = shelf("Literature", "Wikipedia" to 3, "DevDocs" to 2).collections,
        )
        shelves.shelfList.value = listOf(shelf("Literature").copy(collections = listOf(folder)), shelf("Maps", "OpenStreetMap" to 1))
        val ui = vm().ui.filterNotNull().first()
        assertThat(ui.kinds).isEmpty()
        assertThat(ui.emptyLibrary).isTrue()
    }

    /** A collection the user made with a pack and a book in it stays: its book is the Library's, its pack Browse's too. */
    @Test fun aCollectionHoldingBooksAndPacksStays() {
        val both = CollectionRow(
            ShelfCollection("c:mine", "Field kit", "literature", userCreated = true, defaultKey = null), listOf(pack("w")),
            books = listOf(book("b")),
        )
        val packsOnly = CollectionRow(ShelfCollection("c:ref", "Reference", "literature", userCreated = false, defaultKey = "ref"), listOf(pack("m")))
        val kinds = libraryKinds(listOf(shelf("Literature").copy(collections = listOf(both, packsOnly))))
        assertThat(kinds.single().collections.map { it.collection.name }).containsExactly("Field kit")
        assertThat(rowCountText(kinds.single().collections.single()).resolve(ApplicationProvider.getApplicationContext())).isEqualTo("1 pack · 1 book")
    }

    /** GRA-242: a collection the user made keeps its row when emptied or holding only packs, or it can't be deleted. */
    @Test fun theUsersEmptiedCollectionsKeepTheirRows() {
        fun own(type: String, name: String, packs: List<app.granger.core.library.Pack> = emptyList()) =
            CollectionRow(ShelfCollection("c:$name", name, type, userCreated = true, defaultKey = null), packs)
        fun of(type: String, row: CollectionRow) = Shelf(MediaType(type, type, builtIn = true, sortOrder = 0), listOf(row))
        val books = libraryKinds(listOf(shelf("Literature").copy(collections = listOf(own("literature", "Emptied"), own("literature", "Packs", listOf(pack("m")))))))
        assertThat(books.single().collections.map { it.collection.name }).containsExactly("Emptied", "Packs")
        val listen = listenKinds(listOf(of("music", own("music", "Road trip")), of("audiobooks", own("audiobooks", "Bedtime"))))
        assertThat(listen.map { it.collections.single().collection.name }).containsExactly("Road trip", "Bedtime").inOrder()
        val phone = OnThisPhone.of(null, emptyList(), books.single().allCollections, emptyList())
        assertThat(phone.yourFiles.collections.map { it.row.collection.name }).containsExactly("Emptied", "Packs")
    }

    @Test fun aGutenbergCollectionSitsBesideTheClassics() {
        val gutenberg = CollectionRow(
            ShelfCollection("c:gutenberg-m", "Music and books on music", "literature", userCreated = false, defaultKey = "gutenberg-m"),
            emptyList(), books = List(3) { book("g$it") },
        )
        val kinds = libraryKinds(listOf(shelf("Literature").copy(collections = listOf(bookRow("Granger Classics", 2), gutenberg))))
        assertThat(kinds.single().collections.map { it.collection.name }).containsExactly("Granger Classics", "Music and books on music").inOrder()
        assertThat(rowCountText(kinds.single().collections[1]).resolve(ApplicationProvider.getApplicationContext())).isEqualTo("3 books · From Kiwix · Project Gutenberg")
    }

    /** Plan KB2 Task 4.5: searchable in full is the default and the Library's row doesn't say how many are. */
    @Test fun aGutenbergRowLeavesSearchableToTheHeader() {
        fun gutenberg(id: Int, indexed: Boolean) = book("g$id").copy(
            id = "book:gutenberg:$id", origin = app.granger.core.library.BookOrigin.GUTENBERG, indexedAt = if (indexed) 5L else null,
        )
        fun row(vararg books: app.granger.core.library.Book) = CollectionRow(
            ShelfCollection("c:gutenberg-m", "Music and books on music", "literature", userCreated = false, defaultKey = "gutenberg-m"),
            emptyList(), books = books.toList(),
        )
        assertThat(rowCountText(row(gutenberg(1, true), gutenberg(2, false), gutenberg(3, false))).resolve(ApplicationProvider.getApplicationContext()))
            .isEqualTo("3 books · From Kiwix · Project Gutenberg")
        assertThat(rowCountText(row(gutenberg(1, false))).resolve(ApplicationProvider.getApplicationContext())).isEqualTo("1 book · From Kiwix · Project Gutenberg")
    }

    /**
     * Plan KB2 Task 4.2: a manifest pack's row counts in its manifest's noun (not "documents"), a work once, and says it
     * comes from Kiwix and who made it; the Library reads each Kiwix book pack's manifest for it.
     */
    @Test fun aManifestPacksRowCountsInItsNounAndNamesItsProvider() = runTest(main.dispatcher) {
        val key = "kiwixbooks-military-medicine_en"
        fun kiwix(id: String, work: String? = null) = book("book:kiwix:military-medicine_en/$id").copy(
            origin = app.granger.core.library.BookOrigin.KIWIX, sourceRef = "military-medicine_en/$id.pdf", workKey = work, ord = 0,
        )
        val row = CollectionRow(
            ShelfCollection("c:$key", "Military Medicine", "literature", userCreated = false, defaultKey = key), emptyList(),
            books = listOf(kiwix("a"), kiwix("hc1", "hc"), kiwix("hc2", "hc"), kiwix("b")),
        )
        val manifest = app.granger.core.library.ManifestCollection("Military Medicine", "books", "Federation of American Scientists", emptyList())
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertThat(rowCountText(row, manifest).resolve(context)).isEqualTo("3 books · From Kiwix · Federation of American Scientists")
        // Before its manifest is read, a Kiwix collection counts documents and names no one.
        assertThat(rowCountText(row).resolve(context)).isEqualTo("4 documents · From Kiwix")

        val mm = pack("u-mm").copy(name = "military-medicine_en", bookManifest = "/sidecars/mm.gbooks")
        library.packList.value = listOf(mm, pack("u-wiki").copy(name = "wikipedia_en_all"))
        shelves.shelfList.value = listOf(shelf("Literature").copy(collections = listOf(row)))
        val vm = LibraryViewModel(
            shelves, library, ImportRunner(ImportingShelf(), { java.io.ByteArrayInputStream(ByteArray(1)) }, nameOf = { "" }), appScope = this,
            manifestOf = { if (it.id == "u-mm") manifest else null }, io = main.dispatcher,
        )
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value!!.manifests).containsExactly(key, manifest)
    }

    @Test fun anotherMediaTypeWithBooksComesAfterBooks() {
        val video = Shelf(MediaType("video", "Video", builtIn = false, sortOrder = 5), listOf(bookRow("Lectures", 1)))
        val kinds = libraryKinds(listOf(video, shelf("Literature").copy(collections = listOf(bookRow("Classics", 1))), shelf("Maps", "OpenStreetMap" to 1)))
        assertThat(kinds.map { it.title.resolve(ApplicationProvider.getApplicationContext()) }).containsExactly("Books", "Video").inOrder()
        // A type holding only packs (Neal's "Reference") is Browse's.
        assertThat(libraryKinds(listOf(shelf("Reference", "Medicine" to 2)))).isEmpty()
    }

    private fun bookRow(name: String, count: Int) = CollectionRow(
        ShelfCollection("c:$name", name, "literature", userCreated = false, defaultKey = name), emptyList(),
        books = List(count) { book("$name-$it") },
    )

    @Test fun theKiwixFolderCountsItsChildren() {
        val folder = CollectionRow(
            ShelfCollection("c:kiwix", "Kiwix", "literature", userCreated = false, defaultKey = "kiwix"), emptyList(),
            children = shelf("Literature", "Wikipedia" to 3, "DevDocs" to 2).collections,
        )
        assertThat(folder.isFolder).isTrue()
        assertThat(rowCountText(folder).resolve(ApplicationProvider.getApplicationContext())).isEqualTo("5 packs")
        assertThat(rowCountText(bookRow("Granger Classics", 1)).resolve(ApplicationProvider.getApplicationContext())).isEqualTo("1 book")
    }

    @Test fun noAudioKindsAndMusicAloneLeavesTheLibraryEmpty() = runTest(main.dispatcher) {
        shelves.shelfList.value = listOf(shelf("Music", "Phone" to 1), shelf("Audiobooks", "LibriVox" to 1))
        val ui = vm().ui.filterNotNull().first()
        assertThat(ui.kinds).isEmpty()
        assertThat(ui.emptyLibrary).isTrue()
        val video = Shelf(MediaType("video", "Video", builtIn = false, sortOrder = 5), listOf(bookRow("Lectures", 1)))
        assertThat(libraryKinds(listOf(shelf("Music", "Phone" to 1), video)).map { it.id }).containsExactly("video")
    }

    /** An audio shelf: each Music collection holds an album, each Audiobooks one an audiobook, with [status]. */
    private fun audio(type: String, vararg names: String, status: PackStatus = PackStatus.OK) = Shelf(
        MediaType(type.lowercase(), type, builtIn = true, sortOrder = 0),
        names.map { name ->
            val collection = ShelfCollection("c:$name", name, type.lowercase(), userCreated = false, defaultKey = name)
            if (type == "Music") CollectionRow(collection, emptyList(), albums = listOf(AlbumSummary(name, name, "Artist", "", "", 1, 0L, null, status)))
            else CollectionRow(collection, emptyList(), audiobooks = listOf(audiobook(name).copy(status = status)))
        },
    )

    @Test fun listenHasMusicThenAudiobooksEachOnlyWithSomething() {
        val shelves = listOf(audio("Audiobooks", "LibriVox"), shelf("Literature", "Wikipedia" to 1), audio("Music", "Phone", "Archive.org"))
        assertThat(listenKinds(shelves).map { it.title.resolve(ApplicationProvider.getApplicationContext()) }).containsExactly("Music", "Audiobooks").inOrder()
        assertThat(listenKinds(shelves).map { it.mediaTypeId }).containsExactly("music", "audiobooks").inOrder()
        assertThat(listenKinds(listOf(audio("Audiobooks", "LibriVox"), audio("Music"))).map { it.id }).containsExactly("audiobooks")
        assertThat(listenKinds(listOf(shelf("Literature", "Wikipedia" to 1)))).isEmpty()
        // Plan U2 Decision 7: only an audiobook that plays makes the shelf.
        assertThat(listenKinds(listOf(audio("Audiobooks", "LibriVox", status = PackStatus.MISSING), audio("Music", "Phone"))).map { it.id })
            .containsExactly("music")
    }

    @Test fun emptyLibraryIsFlagged() = runTest(main.dispatcher) {
        val ui = vm().ui.filterNotNull().first()
        assertThat(ui.emptyLibrary).isTrue()
        assertThat(ui.kinds).isEmpty()
    }

    @Test fun importSummaryIsShown() = runTest(main.dispatcher) {
        val vm = vm()
        vm.import(listOf("a.epub", "bad.epub", "b.epub").map { Uri.parse("content://docs/$it") })
        testScheduler.advanceUntilIdle()
        assertThat(vm.notice.value?.resolve(ApplicationProvider.getApplicationContext())).isEqualTo("Imported 2 books. bad.epub isn't an EPUB, PDF, TXT or Markdown file.")
        vm.dismissNotice()
        assertThat(vm.notice.value).isNull()
    }

    /** Plan LB2 call 1: the side last chosen, else On this phone when anything is here, else Get more. */
    @Test fun theSideIsTheLastChosenElseOnThisPhoneWhenAnythingIsHere() = runTest(main.dispatcher) {
        val prefs = MemoryLibrarySidePrefs()
        fun vmWith() = LibraryViewModel(shelves, library, ImportRunner(ImportingShelf(), { java.io.ByteArrayInputStream(ByteArray(1)) }, nameOf = { it.lastPathSegment.orEmpty() }), appScope = this, sidePrefs = prefs, io = main.dispatcher)
        assertThat(vmWith().ui.filterNotNull().first().side).isEqualTo(LibrarySide.GET_MORE)
        library.packList.value = listOf(pack("u-wikimed", "WikiMed"))
        val vm = vmWith()
        assertThat(vm.ui.filterNotNull().first { it.onPhone.yourFiles.packs.isNotEmpty() }.side).isEqualTo(LibrarySide.ON_PHONE)
        vm.setSide(LibrarySide.GET_MORE)
        assertThat(prefs.side).isEqualTo(LibrarySide.GET_MORE)
        assertThat(vm.ui.filterNotNull().first { it.side == LibrarySide.GET_MORE }.onPhone.isEmpty).isFalse()
    }

    /** Plan LB2 call 4: a pack page read counts toward Continue, and not the pack's main page. */
    @Test fun continueHoldsAPackPageButNotItsMainPage() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("lt", "LibreTexts"))
        library.archives["lt"] = app.granger.FakeZimArchive(uuid = "lt", mainPath = "index")
        val history = kotlinx.coroutines.flow.MutableStateFlow(
            listOf(app.granger.core.library.HistoryEntry("lt", "index", "LibreTexts", 20), app.granger.core.library.HistoryEntry("lt", "Chapter_3", "Chapter 3", 10)),
        )
        val vm = LibraryViewModel(shelves, library, ImportRunner(ImportingShelf(), { java.io.ByteArrayInputStream(ByteArray(1)) }, nameOf = { it.lastPathSegment.orEmpty() }), appScope = this, history = history, io = main.dispatcher)
        val ui = vm.ui.filterNotNull().first { it.continuing.isNotEmpty() && it.onPhone.yourFiles.packs.firstOrNull()?.reading != null }
        assertThat(ui.continuing.map { it.key }).containsExactly("page:lt")
        assertThat((ui.continuing.single() as ContinueItem.Page).title).isEqualTo("Chapter 3")
        assertThat(ui.onPhone.yourFiles.packs.single().reading?.path).isEqualTo("Chapter_3")
    }
}
