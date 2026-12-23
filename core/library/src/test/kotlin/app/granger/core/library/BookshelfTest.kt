package app.granger.core.library

import app.granger.core.books.DrmKind
import app.granger.core.books.EpubInspector
import app.granger.core.books.Inspection
import app.granger.core.books.PdfFixtures
import app.granger.core.books.TextPdfFixtures
import app.granger.core.books.TestEpubs
import app.granger.core.books.inspect
import app.granger.core.research.SourceKind
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BookshelfTest {
    @get:Rule val tmp = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val dispatcher = StandardTestDispatcher()
    private val booksDir by lazy { tmp.newFolder("books") }
    private val grangerDir by lazy { File(booksDir, "granger").apply { mkdirs() } }
    private val importDir by lazy { File(booksDir, "imports") }
    private val coversDir by lazy { File(tmp.root, "covers") }
    private val src by lazy { tmp.newFolder("src") }
    private val shelf by lazy { RoomBookshelf(db, { listOf(booksDir) }, { importDir }, coversDir, dispatcher, { 1_000L }) }

    @After fun close() = db.close()

    @org.junit.Before fun pdfBox() = PdfFixtures.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())

    private val pngCover = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 9, 9)
    private val pdfShelf by lazy {
        RoomBookshelf(db, { listOf(booksDir) }, { importDir }, coversDir, dispatcher, { 1_000L }, pdfCovers = { _, _ -> pngCover })
    }

    @Test fun aGutenbergBookNotYetOpenedStaysListedThroughARefresh() = test {
        val unopened = book("43349", BookOrigin.GUTENBERG).copy(filePath = File(booksDir, "gutenberg/43349.epub").absolutePath)
        db.bookDao().upsert(unopened)
        shelf.refresh()
        assertThat(shelf.book(unopened.id)!!.status).isEqualTo(PackStatus.OK)
    }

    @Test fun removingAGutenbergBookDeletesOnlyItsCopy() = test {
        val file = TestEpubs.build(File(booksDir, "gutenberg").apply { mkdirs() }, name = "43349.epub")
        val cover = File(coversDir.apply { mkdirs() }, "c.png").apply { writeBytes(pngCover) }
        db.bookDao().upsert(
            book("43349", BookOrigin.GUTENBERG).copy(filePath = file.absolutePath, coverPath = cover.absolutePath, indexedAt = 5L),
        )
        assertThat(shelf.remove(BookIds.of(BookOrigin.GUTENBERG, "43349"))).isTrue()
        val row = shelf.book(BookIds.of(BookOrigin.GUTENBERG, "43349"))!!
        assertThat(file.exists()).isFalse()
        assertThat(cover.exists()).isFalse()
        assertThat(row.coverPath).isNull()
        assertThat(row.indexedAt).isNull()
    }

    @Test fun importsAPdf() = test {
        val source = PdfFixtures.text(src)
        val result = pdfShelf.import("water.pdf") { source.inputStream() }
        val book = pdfShelf.book((result as ImportResult.Imported).bookId)!!
        assertThat(book.format).isEqualTo(BookFormat.PDF)
        assertThat(book.title).isEqualTo(PdfFixtures.TITLE)
        assertThat(book.author).isEqualTo("A. Field")
        assertThat(book.filePath).endsWith("-The-Water-Book.pdf")
        assertThat(File(book.filePath).readBytes()).isEqualTo(source.readBytes())
        assertThat(File(book.coverPath!!).readBytes()).isEqualTo(pngCover)
        assertThat(book.coverPath).endsWith(".png")
        assertThat(book.searchable).isTrue()
        assertThat(pdfShelf.import("water.pdf") { source.inputStream() }).isEqualTo(ImportResult.AlreadyThere(book.id))
        assertThat(importFiles().filter { it.startsWith(".incoming-") }).isEmpty()
    }

    @Test fun importsAnOwnerPasswordPdf() = test {
        val source = PdfFixtures.encrypted(src)
        assertThat(pdfShelf.import("flags.pdf") { source.inputStream() }).isInstanceOf(ImportResult.Imported::class.java)
    }

    @Test fun refusesAPasswordLockedPdf() = test {
        val source = PdfFixtures.passwordLocked(src)
        val result = pdfShelf.import("locked.pdf") { source.inputStream() }
        assertThat(result).isEqualTo(ImportResult.Protected(DrmKind.PDF_ENCRYPTED))
        assertThat(importFiles()).isEmpty()
    }

    @Test fun refusesATruncatedPdf() = test {
        val source = PdfFixtures.truncated(src)
        assertThat(pdfShelf.import("broken.pdf") { source.inputStream() }).isInstanceOf(ImportResult.Damaged::class.java)
        assertThat(importFiles()).isEmpty()
        assertThat(pdfShelf.books.first()).isEmpty()
    }

    @Test fun addDownloadedRegistersAPdf() = test {
        val file = PdfFixtures.text(archiveDir, "steam_1908.pdf")
        val book = pdfShelf.addDownloaded(file, BookOrigin.ARCHIVE_ORG, "steam_1908#pdf",
            BookDetails("Steam Engines (PDF)", "A. Watt", "1908", emptyList(), "", ""))!!
        assertThat(book.id).isEqualTo("book:archive-org:steam_1908#pdf")
        assertThat(book.format).isEqualTo(BookFormat.PDF)
        assertThat(book.title).isEqualTo("Steam Engines (PDF)")
        // Removing it leaves a text download of the same item alone.
        val txt = File(archiveDir, "steam_1908.txt").apply { writeText("text") }
        assertThat(pdfShelf.remove(book.id)).isTrue()
        assertThat(file.exists()).isFalse()
        assertThat(txt.exists()).isTrue()
    }

    @Test fun refreshFindsAStrayPdfButNotPackDocuments() = test {
        importDir.mkdirs()
        val stray = PdfFixtures.text(importDir, "abc-water.pdf")
        PdfFixtures.text(File(booksDir, "packs/zim1"), "doc.pdf")
        pdfShelf.refresh()
        val books = pdfShelf.books.first()
        assertThat(books.map { it.filePath }).containsExactly(stray.absolutePath)
        assertThat(books.single().format).isEqualTo(BookFormat.PDF)
        assertThat(books.single().origin).isEqualTo(BookOrigin.IMPORT)
    }

    @Test fun packDocumentsAreHiddenBooksRemovedWithTheirPack() = test {
        val file = PdfFixtures.text(File(booksDir, "packs/zim1"), "doc.pdf")
        val book = pdfShelf.registerPackDocument("zim1", "docs/water.pdf", "Water treatment", file)!!
        assertThat(book.id).isEqualTo("book:pack:zim1/docs/water.pdf")
        assertThat(book.origin).isEqualTo(BookOrigin.PACK)
        assertThat(book.title).isEqualTo("Water treatment")
        assertThat(book.onShelf).isFalse()
        assertThat(pdfShelf.book(book.id)).isNotNull()

        val shelves = RoomShelves(db, StubLibrary(emptyList()), pdfShelf, RoomMediaLibrary(db))
        assertThat(shelves.shelves.first().flatMap { s -> s.collections.flatMap { it.books } }).isEmpty()

        val sessions = RoomReadingSessions(db)
        sessions.openTab(book.id, "", book.title)
        pdfShelf.savePosition(book.id, "{}", 0.5, "Page 2")
        pdfShelf.addMark(BookAnnotation(0, book.id, MarkKind.BOOKMARK, "{}", "p. 2", "", "", 1, 1))

        pdfShelf.removePackDocuments("zim1")
        assertThat(pdfShelf.book(book.id)).isNull()
        assertThat(file.exists()).isFalse()
        // Gone with its pack: no "Removed book" tab in the rail or Continue, no History row, place or bookmark.
        assertThat(sessions.railTabs(10).first()).isEmpty()
        assertThat(sessions.history.first()).isEmpty()
        assertThat(pdfShelf.position(book.id)).isNull()
        assertThat(pdfShelf.marks(book.id).first()).isEmpty()
    }

    @Test fun refreshForgetsWhatARemovedPackDocumentLeftBehind() = test {
        val sessions = RoomReadingSessions(db)
        val gone = BookIds.of(BookOrigin.PACK, "zim1/docs/old.pdf")
        sessions.openTab(gone, "", "Old")
        pdfShelf.savePosition(gone, "{}", 0.5, "Page 2")
        val kept = BookIds.of(BookOrigin.IMPORT, "removed")
        sessions.openTab(kept, "", "Removed import")

        pdfShelf.refresh()
        // The pack document's rows go; a removed book's tab stays, to say "Removed book".
        assertThat(sessions.railTabs(10).first().map { it.packId }).containsExactly(kept)
        assertThat(sessions.history.first().map { it.packId }).containsExactly(kept)
        assertThat(pdfShelf.position(gone)).isNull()
    }

    @Test fun aPackDocumentTitledByItsPathTakesThePdfsOwnTitle() = test {
        val named = PdfFixtures.text(File(booksDir, "packs/zim1"), "a.pdf")
        assertThat(pdfShelf.registerPackDocument("zim1", "site/docs/water.pdf", "site/docs/water.pdf", named)!!.title)
            .isEqualTo(PdfFixtures.TITLE)
        val untitled = PdfFixtures.imageOnly(File(booksDir, "packs/zim1"), "b.pdf")
        assertThat(pdfShelf.registerPackDocument("zim1", "site/docs/scan.pdf", "", untitled)!!.title).isEqualTo("scan")
    }

    @Test fun aPackDocumentsJunkTitleGivesWayToTheLinkThenTheFileName() = test {
        val junk = PdfFixtures.titled(File(booksDir, "packs/zim1"), "file://C:\\WINDOWS\\Desktop\\water.htm")
        assertThat(pdfShelf.registerPackDocument("zim1", "site/docs/root_cellar-plans.pdf", "site/docs/root_cellar-plans.pdf", junk, "Root cellar plans (PDF)")!!.title)
            .isEqualTo("Root cellar plans")
        assertThat(pdfShelf.registerPackDocument("zim1", "site/docs/root_cellar-plans.pdf", "", junk)!!.title)
            .isEqualTo("root cellar plans")
    }

    @Test fun aPackDocumentTakesThePacksListedTitleAndIsRenamedWhenRegisteredAgain() = test {
        val junk = PdfFixtures.titled(File(booksDir, "packs/zim1"), "file://C:\\WINDOWS\\Desktop\\x.htm")
        val path = "files/Food Preparation (2).pdf"
        val before = pdfShelf.registerPackDocument("zim1", path, path, junk, "Food Preparation (2)")!!
        assertThat(before.title).isEqualTo("Food Preparation (2)")
        // Opened again once the pack's list is read: the same book, under the list's title.
        val after = pdfShelf.registerPackDocument("zim1", path, path, junk, "Food Preparation (2)", "Camping Recipes")!!
        assertThat(after.id).isEqualTo(before.id)
        assertThat(pdfShelf.book(before.id)!!.title).isEqualTo("Camping Recipes")
    }

    /** Plan KB2 Task 2.4: a web pack's PDF is filed under the pack's ZIM name, so a new snapshot keeps its place. */
    @Test fun aPackDocumentKeepsItsPlaceAndMarksThroughANewSnapshot() = test {
        val name = "zimgit-water_en"
        db.packDao().upsert(webPack("u-old", name))
        val path = "files/water.pdf"
        val first = PdfFixtures.text(File(booksDir, "packs/u-old"), "doc.pdf")
        val book = pdfShelf.registerPackDocument("u-old", path, "Water", first)!!
        assertThat(book.id).isEqualTo("book:pack:$name/$path")
        assertThat(book.sourceRef).isEqualTo("$name/$path")
        pdfShelf.savePosition(book.id, "{}", 0.5, "Page 2")
        pdfShelf.addMark(BookAnnotation(0, book.id, MarkKind.BOOKMARK, "{}", "p. 2", "", "", 1, 1))
        val tab = db.sessionDao().insertTab(ReadingTab(0, book.id, "", "Water", 1L, onRail = true))

        // A new snapshot supersedes the old one (RoomLibrary.supersede: the new row is in, the old one gone).
        db.packDao().upsert(webPack("u-new", name))
        db.packDao().delete("u-old")
        pdfShelf.removePackDocuments("u-old", name)

        assertThat(pdfShelf.book(book.id)).isNotNull()
        assertThat(pdfShelf.position(book.id)!!.totalProgression).isEqualTo(0.5)
        assertThat(pdfShelf.marks(book.id).first()).hasSize(1)
        assertThat(db.sessionDao().tab(tab)!!.packId).isEqualTo(book.id)
        // Its copy is found again in the new snapshot...
        assertThat(pdfShelf.packDocumentSource(pdfShelf.book(book.id)!!)).isEqualTo("u-new" to path)
        // ...and opening it from the new snapshot's article hits the same row; the earlier copy goes.
        val second = PdfFixtures.text(File(booksDir, "packs/u-new"), "doc.pdf")
        val again = pdfShelf.registerPackDocument("u-new", path, "Water", second)!!
        assertThat(again.id).isEqualTo(book.id)
        assertThat(again.filePath).isEqualTo(second.absolutePath)
        assertThat(first.exists()).isFalse()
        assertThat(pdfShelf.position(book.id)!!.totalProgression).isEqualTo(0.5)
    }

    @Test fun aPackRemovedOutrightTakesItsDocumentsKeyedByName() = test {
        val name = "zimgit-water_en"
        db.packDao().upsert(webPack("u-old", name))
        val file = PdfFixtures.text(File(booksDir, "packs/u-old"), "doc.pdf")
        val book = pdfShelf.registerPackDocument("u-old", "files/water.pdf", "Water", file)!!
        pdfShelf.savePosition(book.id, "{}", 0.5, "Page 2")
        db.sessionDao().insertTab(ReadingTab(0, book.id, "", "Water", 1L, onRail = true))
        // Another pack's document stays.
        db.packDao().upsert(webPack("u-other", "other_en"))
        val other = pdfShelf.registerPackDocument("u-other", "files/water.pdf", "Water", PdfFixtures.text(File(booksDir, "packs/u-other"), "doc.pdf"))!!

        db.packDao().delete("u-old")
        pdfShelf.removePackDocuments("u-old", name)

        assertThat(pdfShelf.book(book.id)).isNull()
        assertThat(file.exists()).isFalse()
        assertThat(pdfShelf.position(book.id)).isNull()
        assertThat(db.sessionDao().observeHistory().first().map { it.packId }).doesNotContain(book.id)
        assertThat(RoomReadingSessions(db).railTabs(10).first().map { it.packId }).doesNotContain(book.id)
        assertThat(pdfShelf.book(other.id)).isNotNull()
        assertThat(pdfShelf.packDocumentSource(other)).isEqualTo("u-other" to "files/water.pdf")
    }

    @Test fun aPackDocumentKeyedByUuidIsFiledUnderItsPacksNameOnRefresh() = test {
        val path = "files/water.pdf"
        val file = PdfFixtures.text(File(booksDir, "packs/u-old"), "doc.pdf")
        // Read before Plan KB2: keyed by the pack's UUID (its pack isn't in the table yet, so the UUID is the key).
        val old = pdfShelf.registerPackDocument("u-old", path, "Water", file)!!
        assertThat(old.id).isEqualTo("book:pack:u-old/$path")
        pdfShelf.savePosition(old.id, "{}", 0.4, "Page 3")
        pdfShelf.addMark(BookAnnotation(0, old.id, MarkKind.HIGHLIGHT, "{}", "water", "", "", 1, 1))
        val sessions = db.sessionDao()
        val tab = sessions.insertTab(ReadingTab(0, old.id, "", "Water", 1L, onRail = true))
        sessions.upsertHistory(HistoryEntry(old.id, "", "Water", 1L))
        db.packDao().upsert(webPack("u-old", "zimgit-water_en"))

        pdfShelf.refresh()

        val id = "book:pack:zimgit-water_en/$path"
        val row = pdfShelf.book(id)!!
        assertThat(pdfShelf.book(old.id)).isNull()
        assertThat(row.sourceRef).isEqualTo("zimgit-water_en/$path")
        assertThat(row.filePath).isEqualTo(file.absolutePath)
        assertThat(file.exists()).isTrue()
        assertThat(pdfShelf.position(id)!!.totalProgression).isEqualTo(0.4)
        assertThat(pdfShelf.position(old.id)).isNull()
        assertThat(pdfShelf.marks(id).first().map { it.kind }).containsExactly(MarkKind.HIGHLIGHT)
        assertThat(sessions.tab(tab)!!.packId).isEqualTo(id)
        assertThat(sessions.observeHistory().first().map { it.packId }).containsExactly(id)
        // A later refresh leaves it be.
        pdfShelf.refresh()
        assertThat(pdfShelf.book(id)).isNotNull()
    }

    @Test fun aPackDocumentKeyedByUuidSurvivesASnapshotUpdateBeforeItsAdopted() = test {
        val path = "files/water.pdf"
        val file = PdfFixtures.text(File(booksDir, "packs/u-old"), "doc.pdf")
        val old = pdfShelf.registerPackDocument("u-old", path, "Water", file)!!
        pdfShelf.savePosition(old.id, "{}", 0.4, "Page 3")
        db.packDao().upsert(webPack("u-new", "zimgit-water_en"))

        pdfShelf.removePackDocuments("u-old", "zimgit-water_en")

        val id = "book:pack:zimgit-water_en/$path"
        assertThat(pdfShelf.book(old.id)).isNull()
        assertThat(pdfShelf.position(id)!!.totalProgression).isEqualTo(0.4)
        assertThat(pdfShelf.packDocumentSource(pdfShelf.book(id)!!)).isEqualTo("u-new" to path)
    }

    @Test fun openingAPackDocumentKeyedByUuidFilesItUnderTheName() = test {
        val path = "files/water.pdf"
        val file = PdfFixtures.text(File(booksDir, "packs/u-old"), "doc.pdf")
        val old = pdfShelf.registerPackDocument("u-old", path, "Water", file)!!
        pdfShelf.savePosition(old.id, "{}", 0.4, "Page 3")
        db.packDao().upsert(webPack("u-old", "zimgit-water_en"))

        val opened = pdfShelf.registerPackDocument("u-old", path, "Water", file)!!

        assertThat(opened.id).isEqualTo("book:pack:zimgit-water_en/$path")
        assertThat(pdfShelf.book(old.id)).isNull()
        assertThat(file.exists()).isTrue()
        assertThat(pdfShelf.position(opened.id)!!.totalProgression).isEqualTo(0.4)
    }

    private fun webPack(id: String, name: String) = Pack(
        id = id, filePath = "/packs/$id.zim", title = name, description = "", language = "eng", date = "2026-10-01",
        sizeBytes = 1_000L, hasFulltextIndex = true, status = PackStatus.OK, addedAt = 0L, name = name,
        scraper = "zimit 2.1",
    )

    private fun test(block: suspend TestScope.() -> Unit) = runTest(dispatcher) { block() }

    private fun sha256(file: File) =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    private fun importFiles() = importDir.listFiles().orEmpty().map { it.name }

    private fun mark(bookId: String) =
        BookAnnotation(0, bookId, MarkKind.HIGHLIGHT, "{\"href\":\"c1\"}", "It is a truth", "yellow", "", 1L, 1L)

    @Test fun aBookReadWithoutKeepingIsOffTheShelfUntilItsDownloadTakesOver() = test {
        // Plan O2 Task 8: registered hidden (opened from Saved for now), then the ordinary download re-registers it.
        val saved = TestEpubs.build(importDir.apply { mkdirs() }, "saved.epub", title = "Pride and Prejudice", authors = listOf("Jane Austen"))
        val book = shelf.addDownloaded(saved, BookOrigin.GRANGER, "pride")!!
        shelf.hide(listOf(book.id))
        assertThat(shelf.book(book.id)!!.hidden).isTrue()
        assertThat(shelf.book(book.id)!!.onShelf).isFalse()
        val kept = TestEpubs.build(grangerDir, "pride_2026-10-01.epub", title = "Pride and Prejudice", authors = listOf("Jane Austen"))
        val again = shelf.addDownloaded(kept, BookOrigin.GRANGER, "pride")!!
        assertThat(again.id).isEqualTo(book.id)
        assertThat(again.hidden).isFalse()
        assertThat(again.filePath).isEqualTo(kept.absolutePath)
    }

    @Test fun downloadedBookIsFiledUnderGrangerClassics() = test {
        val file = TestEpubs.build(grangerDir, "pride_2026-10-01.epub", title = "Pride and Prejudice",
            authors = listOf("Jane Austen"), cover = TestEpubs.CoverStyle.EPUB3_PROPERTY)
        val book = shelf.addDownloaded(file, BookOrigin.GRANGER, "pride")!!
        assertThat(book.id).isEqualTo(BookIds.of(BookOrigin.GRANGER, "pride"))
        assertThat(book.origin).isEqualTo(BookOrigin.GRANGER)
        assertThat(book.sourceRef).isEqualTo("pride")
        assertThat(book.title).isEqualTo("Pride and Prejudice")
        assertThat(book.author).isEqualTo("Jane Austen")
        assertThat(book.filePath).isEqualTo(file.absolutePath)
        assertThat(book.indexedAt).isNull()
        assertThat(File(book.coverPath!!).readBytes()).isEqualTo(TestEpubs.COVER_BYTES)
        assertThat(File(book.coverPath).parentFile).isEqualTo(coversDir)

        val shelves = RoomShelves(db, StubLibrary(emptyList()), shelf, RoomMediaLibrary(db))
        val row = shelves.shelves.first().single().collections.single()
        assertThat(row.collection.defaultKey).isEqualTo("granger-classics")
        assertThat(row.collection.name).isEqualTo("Granger Classics")
        assertThat(row.books.map { it.id }).containsExactly(book.id)
    }

    private val archiveDir by lazy { File(booksDir, "archive-org").apply { mkdirs() } }

    @Test fun archiveEpubIsFiledUnderArchiveOrgWithItsMetadata() = test {
        val file = TestEpubs.build(archiveDir, "steam_1908.epub", title = "Untitled scan")
        val book = shelf.addDownloaded(file, BookOrigin.ARCHIVE_ORG, "steam_1908",
            BookDetails("Steam Engines", "A. Watt", "1908", listOf("steam", "engines"), "A manual.", "eng"))!!
        assertThat(book.id).isEqualTo("book:archive-org:steam_1908")
        assertThat(book.title).isEqualTo("Steam Engines")
        assertThat(book.author).isEqualTo("A. Watt")
        assertThat(book.subjects).isEqualTo("steam; engines")
        assertThat(book.date).isEqualTo("1908")
        assertThat(book.description).isEqualTo("A manual.")
        assertThat(book.language).isEqualTo("eng")
    }

    @Test fun archiveTextIsConvertedBesideItAndRegistered() = test {
        val txt = File(archiveDir, "x.txt").apply { writeText("Chapter one.\n\nIt was a dark night.") }
        val book = shelf.addDownloaded(txt, BookOrigin.ARCHIVE_ORG, "x",
            BookDetails("Night Book", "", "", emptyList(), "", ""))!!
        assertThat(File(archiveDir, "x.epub").exists()).isTrue()
        assertThat(book.filePath).endsWith("x.epub")
        assertThat(book.title).isEqualTo("Night Book")
        assertThat(book.id).isEqualTo("book:archive-org:x")
    }

    /** Two readings of the same words: a scan's, cleaned of its line-end hyphens, and an uploader's own, left alone. */
    @Test fun onlyAScansTextIsCleaned() = test {
        val words = "He spoke with great deter-\nmination that day."
        fun chapter(file: File) = java.util.zip.ZipFile(file).use { zip ->
            zip.entries().asSequence().filter { it.name.endsWith(".xhtml") }.joinToString { zip.getInputStream(it).reader().readText() }
        }
        val scan = File(archiveDir, "scan.txt").apply { writeText(words) }
        shelf.addDownloaded(scan, BookOrigin.ARCHIVE_ORG, "scan", BookDetails("Scan", "", "", emptyList(), "", "", scanText = true))!!
        assertThat(chapter(File(archiveDir, "scan.epub"))).contains("determination")
        // The download itself is kept as it came.
        assertThat(scan.readText()).isEqualTo(words)

        val own = File(archiveDir, "own.txt").apply { writeText(words) }
        shelf.addDownloaded(own, BookOrigin.ARCHIVE_ORG, "own", BookDetails("Own", "", "", emptyList(), "", ""))!!
        assertThat(chapter(File(archiveDir, "own.epub"))).contains("deter-")
    }

    private fun comic(name: String): File {
        val bitmap = android.graphics.Bitmap.createBitmap(20, 30, android.graphics.Bitmap.Config.ARGB_8888)
        val jpeg = java.io.ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        return File(archiveDir, name).also { file ->
            java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
                for (page in listOf("01.jpg", "02.jpg")) {
                    zip.putNextEntry(java.util.zip.ZipEntry(page)); zip.write(jpeg); zip.closeEntry()
                }
            }
        }
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun anArchiveComicIsFiledAsAPdfOfItsPages() = test {
        val book = pdfShelf.addDownloaded(comic("dkr.cbr"), BookOrigin.ARCHIVE_ORG, "dkr",
            BookDetails("The Dark Knight Returns", "", "", emptyList(), "", ""))!!
        assertThat(book.format).isEqualTo(BookFormat.PDF)
        assertThat(book.filePath).endsWith("dkr.pdf")
        assertThat(book.title).isEqualTo("The Dark Knight Returns")

        // Removed, it takes its comic with it, so the next refresh doesn't file it again.
        assertThat(pdfShelf.remove(book.id)).isTrue()
        pdfShelf.refresh()
        assertThat(pdfShelf.book(book.id)).isNull()
        assertThat(File(archiveDir, "dkr.cbr").exists()).isFalse()
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun refreshConvertsAStrayArchiveComic() = test {
        comic("strip.cbz")
        pdfShelf.refresh()
        assertThat(File(archiveDir, "strip.pdf").exists()).isTrue()
        assertThat(pdfShelf.book("book:archive-org:strip")!!.format).isEqualTo(BookFormat.PDF)
    }

    // ---- PDFs made on a computer become ebooks (Plan IA) ----

    private fun prosePdf(dir: File, name: String, hidden: Boolean = false): File {
        val mono = com.tom_roush.pdfbox.pdmodel.font.PDType1Font.COURIER
        val pages = (1..4).map { p ->
            TextPdfFixtures.Page(
                (0 until 40).map { i ->
                    val text = "page $p line $i of a book set in plain words on a page of prose".padEnd(64, 'x').take(64)
                        .let { if (i % 8 == 7) it.dropLast(1) + "." else it }
                    TextPdfFixtures.Line(text, 72f + 14f * i, if (i % 8 == 0) 90f else 72f, 10f, mono, hidden = hidden)
                },
            )
        }
        return TextPdfFixtures.build(dir, name, pages, title = "A Book of Prose")
    }

    @Test fun anArchiveTextPdfArrivesAsAnEbookWithItsPdfKept() = test {
        val pdf = prosePdf(archiveDir, "prose.pdf")
        val book = pdfShelf.addDownloaded(pdf, BookOrigin.ARCHIVE_ORG, "prose", BookDetails("Prose", "A. Writer", "", emptyList(), "", "en"))!!
        assertThat(book.format).isEqualTo(BookFormat.EPUB)
        assertThat(book.filePath).endsWith("prose.pdf.epub")
        assertThat(book.title).isEqualTo("Prose")
        assertThat(pdf.exists()).isTrue()
        assertThat(pdfShelf.originalPagesBytes(book.id)).isEqualTo(pdf.length())

        val pages = pdfShelf.originalPages(book.id)!!
        assertThat(pages.id).isEqualTo(BookIds.pagesOf(book.id))
        assertThat(pages.format).isEqualTo(BookFormat.PDF)
        assertThat(pages.onShelf).isFalse()

        // A refresh files nothing new: the PDF is the ebook's pages, not a book of its own.
        pdfShelf.refresh()
        assertThat(pdfShelf.books.first().filter { it.onShelf }.map { it.id }).containsExactly(book.id)

        assertThat(pdfShelf.removeOriginalPages(book.id)).isTrue()
        assertThat(pdf.exists()).isFalse()
        assertThat(pdfShelf.book(pages.id)).isNull()
        assertThat(pdfShelf.originalPages(book.id)).isNull()
        assertThat(File(book.filePath).exists()).isTrue()
    }

    @Test fun removingAnEbookMadeFromAPdfRemovesItsPagesToo() = test {
        val pdf = prosePdf(archiveDir, "gone.pdf")
        val book = pdfShelf.addDownloaded(pdf, BookOrigin.ARCHIVE_ORG, "gone")!!
        pdfShelf.originalPages(book.id)
        assertThat(pdfShelf.remove(book.id)).isTrue()
        assertThat(pdf.exists()).isFalse()
        assertThat(pdfShelf.book(BookIds.pagesOf(book.id))).isNull()
        pdfShelf.refresh()
        assertThat(pdfShelf.book(book.id)).isNull()
    }

    @Test fun aScanAndAPdfAskedForAsAPdfStayPdfs() = test {
        val scan = prosePdf(archiveDir, "scan.pdf", hidden = true)
        assertThat(pdfShelf.addDownloaded(scan, BookOrigin.ARCHIVE_ORG, "scan")!!.format).isEqualTo(BookFormat.PDF)
        val copy = prosePdf(archiveDir, "text.pdf")
        assertThat(pdfShelf.addDownloaded(copy, BookOrigin.ARCHIVE_ORG, "text#pdf")!!.format).isEqualTo(BookFormat.PDF)
        assertThat(File(archiveDir, "text.pdf.epub").exists()).isFalse()
    }

    @Test fun readAsEbookTurnsAnImportedPdfIntoAnEbookAndGivesItsPlaceToItsPages() = test {
        val source = prosePdf(src, "mine.pdf")
        val id = (pdfShelf.import("mine.pdf") { source.inputStream() } as ImportResult.Imported).bookId
        pdfShelf.savePosition(id, "{\"href\":\"page/3\"}", 0.5, "Page 3")
        pdfShelf.addMark(BookAnnotation(0, id, MarkKind.BOOKMARK, "{}", "p. 3", "", "", 1, 1))

        val report = pdfShelf.readAsEbook(id)!!
        assertThat(report.passes).isTrue()
        val book = pdfShelf.book(id)!!
        assertThat(book.format).isEqualTo(BookFormat.EPUB)
        assertThat(book.filePath).endsWith(".pdf.epub")
        assertThat(pdfShelf.position(id)).isNull()
        val pages = BookIds.pagesOf(id)
        assertThat(pdfShelf.position(pages)!!.chapterTitle).isEqualTo("Page 3")
        assertThat(pdfShelf.marks(pages).first().single().text).isEqualTo("p. 3")
        assertThat(pdfShelf.book(pages)!!.onShelf).isFalse()
        // An ebook isn't made into one again.
        assertThat(pdfShelf.readAsEbook(id)).isNull()
    }

    /**
     * Plan KB2 Task 4.4: a pack document's PDF reads as an ebook too, and stays one: opened again from the same copy, from
     * a new snapshot's copy (made again, the old files gone, its pages' place and marks kept), and gone with its pack.
     */
    @Test fun aPackDocumentReadAsAnEbookStaysOneAcrossAPackUpdate() = test {
        val first = prosePdf(File(booksDir, "packs/zim1").apply { mkdirs() }, "doc.pdf")
        val doc = pdfShelf.registerPackDocument("zim1", "docs/water.pdf", "Water treatment", first)!!
        pdfShelf.savePosition(doc.id, "{\"href\":\"page/3\"}", 0.5, "Page 3")
        pdfShelf.addMark(BookAnnotation(0, doc.id, MarkKind.BOOKMARK, "{}", "p. 3", "", "", 1, 1))
        assertThat(pdfShelf.readAsEbook(doc.id)!!.passes).isTrue()
        val ebook = pdfShelf.book(doc.id)!!
        assertThat(ebook.format).isEqualTo(BookFormat.EPUB)
        assertThat(ebook.origin).isEqualTo(BookOrigin.PACK)
        assertThat(ebook.filePath).isEqualTo(first.absolutePath + ".epub")
        val pages = BookIds.pagesOf(doc.id)
        assertThat(pdfShelf.book(pages)!!.filePath).isEqualTo(first.absolutePath)
        assertThat(pdfShelf.marks(pages).first().single().text).isEqualTo("p. 3")

        // Opened again from the same copy: still the ebook.
        val again = pdfShelf.registerPackDocument("zim1", "docs/water.pdf", "Water treatment", first)!!
        assertThat(again.format).isEqualTo(BookFormat.EPUB)
        assertThat(again.filePath).isEqualTo(ebook.filePath)

        // A new snapshot's copy elsewhere: made an ebook again from it; the old copy and ebook go, the pages follow.
        val second = prosePdf(File(booksDir, "packs/zim2").apply { mkdirs() }, "doc.pdf")
        val moved = pdfShelf.registerPackDocument("zim1", "docs/water.pdf", "Water treatment", second)!!
        assertThat(moved.format).isEqualTo(BookFormat.EPUB)
        assertThat(moved.filePath).isEqualTo(second.absolutePath + ".epub")
        assertThat(moved.title).isEqualTo("Water treatment")
        assertThat(first.exists()).isFalse()
        assertThat(File(ebook.filePath).exists()).isFalse()
        assertThat(pdfShelf.book(pages)!!.filePath).isEqualTo(second.absolutePath)
        assertThat(pdfShelf.position(pages)!!.chapterTitle).isEqualTo("Page 3")
        assertThat(pdfShelf.marks(pages).first().single().text).isEqualTo("p. 3")

        // Gone with its pack, the PDF and its pages' row too.
        pdfShelf.removePackDocuments("zim1")
        assertThat(pdfShelf.book(doc.id)).isNull()
        assertThat(pdfShelf.book(pages)).isNull()
        assertThat(File(moved.filePath).exists()).isFalse()
        assertThat(second.exists()).isFalse()
    }

    @Test fun aPackDocumentWhoseEbookCantBeMadeAgainIsItsPdfWithItsMarks() = test {
        val first = prosePdf(File(booksDir, "packs/zim1").apply { mkdirs() }, "doc.pdf")
        val doc = pdfShelf.registerPackDocument("zim1", "docs/water.pdf", "Water treatment", first)!!
        pdfShelf.addMark(BookAnnotation(0, doc.id, MarkKind.BOOKMARK, "{}", "p. 3", "", "", 1, 1))
        assertThat(pdfShelf.readAsEbook(doc.id)!!.passes).isTrue()
        // The new snapshot's copy is a scan: no ebook comes of it.
        val scan = prosePdf(File(booksDir, "packs/zim2").apply { mkdirs() }, "doc.pdf", hidden = true)
        val back = pdfShelf.registerPackDocument("zim1", "docs/water.pdf", "Water treatment", scan)!!
        assertThat(back.format).isEqualTo(BookFormat.PDF)
        assertThat(back.filePath).isEqualTo(scan.absolutePath)
        assertThat(pdfShelf.book(BookIds.pagesOf(doc.id))).isNull()
        assertThat(pdfShelf.marks(doc.id).first().single().text).isEqualTo("p. 3")
        assertThat(first.exists()).isFalse()
    }

    @Test fun archiveTextOverTheLimitIsRefused() = test {
        val small = RoomBookshelf(db, { listOf(booksDir) }, { importDir }, coversDir, dispatcher, { 1_000L }, maxTextBytes = 10)
        val txt = File(archiveDir, "big.txt").apply { writeText("x".repeat(100)) }
        assertThat(small.addDownloaded(txt, BookOrigin.ARCHIVE_ORG, "big")).isNull()
        assertThat(File(archiveDir, "big.epub").exists()).isFalse()
    }

    @Test fun blankDetailFieldsKeepTheEpubsOwn() = test {
        val file = TestEpubs.build(archiveDir, "b.epub", title = "Own Title", authors = listOf("Own Author"))
        val book = shelf.addDownloaded(file, BookOrigin.ARCHIVE_ORG, "b",
            BookDetails("Better Title", "", "", emptyList(), "", ""))!!
        assertThat(book.title).isEqualTo("Better Title")
        assertThat(book.author).isEqualTo("Own Author")
        assertThat(book.date).isEqualTo("2020-01-02")
    }

    @Test fun refreshRegistersAStrayArchiveEpub() = test {
        TestEpubs.build(archiveDir, "a.b_c.epub", title = "Stray")
        File(archiveDir, "a.b_c.json").writeText("{}")
        File(archiveDir, ".incoming-1.epub").writeText("partial")
        shelf.refresh()
        val books = shelf.books.first()
        assertThat(books.map { it.id }).containsExactly("book:archive-org:a.b_c")
        assertThat(books.single().origin).isEqualTo(BookOrigin.ARCHIVE_ORG)
    }

    @Test fun refreshConvertsAStrayArchiveText() = test {
        File(archiveDir, "scan.txt").writeText("Hello there.\n\nSecond paragraph.")
        shelf.refresh()
        assertThat(File(archiveDir, "scan.epub").exists()).isTrue()
        val book = shelf.book("book:archive-org:scan")!!
        assertThat(book.status).isEqualTo(PackStatus.OK)
    }

    @Test fun removingAConvertedTextBookDeletesItsTextSoRefreshDoesNotBringItBack() = test {
        val txt = File(archiveDir, "gone.txt").apply { writeText("Hello there.\n\nSecond paragraph.") }
        val book = shelf.addDownloaded(txt, BookOrigin.ARCHIVE_ORG, "gone")!!
        assertThat(shelf.remove(book.id)).isTrue()
        shelf.refresh()
        assertThat(shelf.book(book.id)).isNull()
        assertThat(File(archiveDir, "gone.txt").exists()).isFalse()
        assertThat(File(archiveDir, "gone.epub").exists()).isFalse()
    }

    @Test fun addDownloadedRejectsAFileThatIsNotAnEpub() = test {
        val file = File(grangerDir, "junk_2026-10-01.epub").apply { writeText("junk") }
        assertThat(shelf.addDownloaded(file, BookOrigin.GRANGER, "junk")).isNull()
        assertThat(shelf.books.first()).isEmpty()
    }

    @Test fun redownloadKeepsPositionAndMarks() = test {
        val first = shelf.addDownloaded(TestEpubs.build(grangerDir, "pride_2026-10-01.epub"), BookOrigin.GRANGER, "pride")!!
        shelf.savePosition(first.id, "{\"p\":1}", 0.4, "Chapter 3")
        val markId = shelf.addMark(mark(first.id))
        assertThat(shelf.remove(first.id)).isTrue()

        val second = shelf.addDownloaded(
            TestEpubs.build(grangerDir, "pride_2026-11-01.epub", title = "Pride (revised)"), BookOrigin.GRANGER, "pride",
        )!!
        assertThat(second.id).isEqualTo(first.id)
        assertThat(second.title).isEqualTo("Pride (revised)")
        assertThat(shelf.position(second.id)!!.chapterTitle).isEqualTo("Chapter 3")
        assertThat(shelf.positions.first()[second.id]!!.totalProgression).isEqualTo(0.4)
        assertThat(shelf.marks(second.id).first().map { it.id }).containsExactly(markId)
    }

    @Test fun marksCanBeUpdatedAndDeleted() = test {
        val book = shelf.addDownloaded(TestEpubs.build(grangerDir, "a_2026-10-01.epub"), BookOrigin.GRANGER, "a")!!
        val id = shelf.addMark(mark(book.id))
        shelf.updateMark(mark(book.id).copy(id = id, note = "Lovely", color = "green"))
        assertThat(shelf.marks(book.id).first().single().note).isEqualTo("Lovely")
        shelf.deleteMark(id)
        assertThat(shelf.marks(book.id).first()).isEmpty()
    }

    @Test fun importEpubCopiesAndRegisters() = test {
        val source = TestEpubs.build(src, "My Novel (2nd ed).epub", title = "My Novel")
        val result = shelf.import("My Novel (2nd ed).epub") { source.inputStream() }
        val sha = sha256(source)
        assertThat(result).isEqualTo(ImportResult.Imported(BookIds.of(BookOrigin.IMPORT, sha)))

        val book = shelf.book((result as ImportResult.Imported).bookId)!!
        assertThat(book.origin).isEqualTo(BookOrigin.IMPORT)
        assertThat(book.sourceRef).isEqualTo(sha)
        assertThat(book.title).isEqualTo("My Novel")
        assertThat(File(book.filePath)).isEqualTo(File(importDir, "${sha.take(12)}-My-Novel-2nd-ed-.epub"))
        assertThat(File(book.filePath).readBytes()).isEqualTo(source.readBytes())
        assertThat(importFiles()).containsExactly(File(book.filePath).name)
        assertThat(source.exists()).isTrue()
    }

    @Test fun importTxtConvertsToEpub() = test {
        val source = File(src, "field notes.txt").apply { writeText("The first day.\n\nThe second day.") }
        val result = shelf.import("field notes.txt") { source.inputStream() }
        assertThat(result).isInstanceOf(ImportResult.Imported::class.java)

        val book = shelf.book((result as ImportResult.Imported).bookId)!!
        assertThat(book.sourceRef).isEqualTo(sha256(source))
        assertThat(book.title).isEqualTo("field notes")
        assertThat(File(book.filePath).name).isEqualTo("${sha256(source).take(12)}-field-notes.epub")
        assertThat(EpubInspector.inspect(File(book.filePath))).isInstanceOf(Inspection.Ok::class.java)
        assertThat(importFiles()).containsExactly(File(book.filePath).name)
    }

    @Test fun importMarkdownWithoutAKnownNameIsSniffedAsText() = test {
        val source = File(src, "README").apply { writeText("# Title\n\nSome words.") }
        val result = shelf.import("README") { source.inputStream() }
        val book = shelf.book((result as ImportResult.Imported).bookId)!!
        assertThat(book.title).isEqualTo("Title")              // the text names its own title (clean-up list)
        assertThat(File(book.filePath).name).endsWith("-README.epub")
    }

    @Test fun importSameFileTwiceIsAlreadyThere() = test {
        val source = TestEpubs.build(src, "twice.epub")
        val first = shelf.import("twice.epub") { source.inputStream() } as ImportResult.Imported
        val second = shelf.import("copy of twice.epub") { source.inputStream() }
        assertThat(second).isEqualTo(ImportResult.AlreadyThere(first.bookId))
        assertThat(importFiles()).hasSize(1)
        assertThat(shelf.books.first()).hasSize(1)
    }

    @Test fun importRejectsProtectedAndLeavesNoFile() = test {
        val source = TestEpubs.build(src, "locked.epub", drmFiles = mapOf("META-INF/license.lcpl" to "{}"))
        val result = shelf.import("locked.epub") { source.inputStream() }
        assertThat(result).isEqualTo(ImportResult.Protected(DrmKind.LCP))
        assertThat(importFiles()).isEmpty()
        assertThat(shelf.books.first()).isEmpty()
    }

    @Test fun importDamagedLeavesNoFile() = test {
        val zipLike = File(src, "broken.epub").apply { writeBytes("PK\u0003\u0004garbage".toByteArray()) }
        val result = shelf.import("broken.epub") { zipLike.inputStream() }
        assertThat(result).isInstanceOf(ImportResult.Damaged::class.java)

        val empty = File(src, "empty.epub").apply { writeBytes(ByteArray(0)) }
        assertThat(shelf.import("empty.epub") { empty.inputStream() }).isInstanceOf(ImportResult.Damaged::class.java)

        val binary = File(src, "scan.pdf").apply { writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46, 0, 1, 2, 0)) }
        assertThat(shelf.import("scan.pdf") { binary.inputStream() }).isInstanceOf(ImportResult.Damaged::class.java)

        assertThat(importFiles()).isEmpty()
        assertThat(shelf.books.first()).isEmpty()
    }

    @Test fun importThatThrowsLeavesNoFile() = test {
        val halfway = shelf.import("half.epub") {
            object : java.io.InputStream() {
                var sent = 0
                override fun read(): Int = if (sent++ < 10) 'P'.code else throw java.io.IOException("unplugged")
            }
        }
        assertThat(halfway).isEqualTo(ImportResult.Damaged("Couldn't read the file"))
        val unopenable = shelf.import("gone.epub") { throw java.io.FileNotFoundException("gone") }
        assertThat(unopenable).isEqualTo(ImportResult.Damaged("Couldn't read the file"))
        assertThat(importFiles()).isEmpty()
        assertThat(shelf.books.first()).isEmpty()
    }

    @Test fun importOverCapTextIsDamaged() = test {
        val small = RoomBookshelf(db, { listOf(booksDir) }, { importDir }, coversDir, dispatcher, { 1_000L }, maxTextBytes = 10)
        val source = File(src, "long.txt").apply { writeText("This text is longer than ten bytes.") }
        assertThat(small.import("long.txt") { source.inputStream() }).isEqualTo(ImportResult.Damaged("Too large"))
        assertThat(importFiles()).isEmpty()
        // EPUBs aren't held in memory whole, so the cap doesn't apply to them.
        val epub = TestEpubs.build(src, "book.epub")
        assertThat(small.import("book.epub") { epub.inputStream() }).isInstanceOf(ImportResult.Imported::class.java)
    }

    @Test fun aBrokenPdfIsDamagedWhateverItsName() = test {
        val pdf = File(src, "paper.epub").apply { writeText("%PDF-1.7\nplain looking text without zero bytes") }
        assertThat(shelf.import("paper.epub") { pdf.inputStream() }).isInstanceOf(ImportResult.Damaged::class.java)
        // Whatever it's called: the header decides, not the name.
        assertThat(shelf.import("paper.txt") { pdf.inputStream() }).isInstanceOf(ImportResult.Damaged::class.java)
        assertThat(shelf.import("paper") { pdf.inputStream() }).isInstanceOf(ImportResult.Damaged::class.java)
        assertThat(importFiles()).isEmpty()
        assertThat(shelf.books.first()).isEmpty()
    }

    @Test fun onlyTextOrExtensionlessNamesAreSniffedAsText() = test {
        val text = File(src, "story").apply { writeText("Once upon a time.\n\nThe end.") }
        for (name in listOf("story.epub", "story.html", "story.pdf", "story.docx")) {
            assertThat(shelf.import(name) { text.inputStream() }).isEqualTo(ImportResult.Unsupported)
        }
        assertThat(importFiles()).isEmpty()
        assertThat(shelf.import("story.text") { text.inputStream() }).isInstanceOf(ImportResult.Imported::class.java)
    }

    @Test fun booksIgnoresIndexedAtOnlyChanges() = test {
        val a = book("a")
        val emitted = kotlinx.coroutines.flow.flowOf(
            listOf(a),
            listOf(a.copy(indexedAt = 5L)),
            listOf(a.copy(indexedAt = 5L, title = "Renamed")),
        ).ignoringIndexedAt().toList()
        assertThat(emitted.map { it.single().title }).containsExactly("a", "Renamed").inOrder()
    }

    @Test fun aGutenbergBookBecomingIndexedIsAChange() = test {
        val g = book("1", BookOrigin.GUTENBERG)
        val emitted = kotlinx.coroutines.flow.flowOf(
            listOf(g),
            listOf(g.copy(indexedAt = 5L)),
            // Indexed again: still searchable in full, nothing to redraw.
            listOf(g.copy(indexedAt = 9L)),
        ).ignoringIndexedAt().toList()
        assertThat(emitted.map { it.single().indexedAt }).containsExactly(null, 5L).inOrder()
    }

    @Test fun textNameStartingWithPkIsConverted() = test {
        val source = File(src, "notes.txt").apply { writeText("PK wrote these notes.\n\nSecond paragraph.") }
        val result = shelf.import("notes.txt") { source.inputStream() }
        val book = shelf.book((result as ImportResult.Imported).bookId)!!
        assertThat(book.title).isEqualTo("notes")
        assertThat(EpubInspector.inspect(File(book.filePath))).isInstanceOf(Inspection.Ok::class.java)
        assertThat(importFiles()).containsExactly(File(book.filePath).name)
    }

    @Test fun reimportRestoresAMissingBook() = test {
        val source = TestEpubs.build(src, "again.epub")
        val first = shelf.import("again.epub") { source.inputStream() } as ImportResult.Imported
        File(shelf.book(first.bookId)!!.filePath).delete()
        shelf.refresh()
        assertThat(shelf.book(first.bookId)!!.status).isEqualTo(PackStatus.MISSING)

        assertThat(shelf.import("again.epub") { source.inputStream() }).isEqualTo(ImportResult.Imported(first.bookId))
        val book = shelf.book(first.bookId)!!
        assertThat(book.status).isEqualTo(PackStatus.OK)
        assertThat(File(book.filePath).exists()).isTrue()
        assertThat(importFiles()).containsExactly(File(book.filePath).name)
        // Present and OK: the next import is a no-op.
        assertThat(shelf.import("again.epub") { source.inputStream() }).isEqualTo(ImportResult.AlreadyThere(first.bookId))
    }

    @Test fun oddCoverExtensionsAreWrittenInsideCoversDir() = test {
        for ((ref, href) in listOf("slash" to "cover.j/pg", "long" to "cover.abcdefghij", "upper" to "cover.JPG")) {
            val file = TestEpubs.build(grangerDir, "${ref}_2026-01-01.epub", cover = TestEpubs.CoverStyle.EPUB3_PROPERTY, coverHref = href)
            val cover = File(shelf.addDownloaded(file, BookOrigin.GRANGER, ref)!!.coverPath!!)
            assertThat(cover.parentFile).isEqualTo(coversDir)
            assertThat(cover.readBytes()).isEqualTo(TestEpubs.COVER_BYTES)
        }
        assertThat(coversDir.listFiles()!!.map { it.extension }).containsExactly("img", "img", "jpg")
    }

    @Test fun refreshMarksMissingAndRegistersStrays() = test {
        val alpha = shelf.addDownloaded(TestEpubs.build(grangerDir, "alpha_2026-01-01.epub"), BookOrigin.GRANGER, "alpha")!!
        File(alpha.filePath).delete()
        TestEpubs.build(grangerDir, "beta_2026-01-01.epub", title = "Beta old")
        TestEpubs.build(grangerDir, "beta_2026-02-01.epub", title = "Beta new")
        File(grangerDir, "gamma_2026-01-01.epub").writeText("not a zip")
        TestEpubs.build(grangerDir, "war_and_peace_2026-01-01.epub", title = "War and Peace")
        File(grangerDir, ".incoming-123").writeText("partial")
        File(grangerDir, "notes.txt").writeText("not a book")
        importDir.mkdirs()
        val stray = TestEpubs.build(importDir, "0123456789ab-stray.epub", title = "Stray")

        shelf.refresh()

        assertThat(shelf.book(alpha.id)!!.status).isEqualTo(PackStatus.MISSING)
        val beta = shelf.book(BookIds.of(BookOrigin.GRANGER, "beta"))!!
        assertThat(beta.title).isEqualTo("Beta new")
        assertThat(beta.status).isEqualTo(PackStatus.OK)
        assertThat(shelf.book(BookIds.of(BookOrigin.GRANGER, "gamma"))!!.status).isEqualTo(PackStatus.CORRUPT)
        // A catalog id may hold underscores; only the last one starts the release date.
        assertThat(shelf.book(BookIds.of(BookOrigin.GRANGER, "war_and_peace"))!!.title).isEqualTo("War and Peace")
        val imported = shelf.book(BookIds.of(BookOrigin.IMPORT, sha256(stray)))!!
        assertThat(imported.title).isEqualTo("Stray")
        assertThat(imported.origin).isEqualTo(BookOrigin.IMPORT)
        assertThat(shelf.books.first()).hasSize(5)

        // The file comes back: the book is OK again and nothing is registered twice.
        TestEpubs.build(grangerDir, "alpha_2026-01-01.epub")
        shelf.refresh()
        assertThat(shelf.book(alpha.id)!!.status).isEqualTo(PackStatus.OK)
        assertThat(shelf.book(BookIds.of(BookOrigin.GRANGER, "beta"))!!.filePath).isEqualTo(beta.filePath)
        assertThat(shelf.books.first()).hasSize(5)
    }

    @Test fun removeDeletesFileButKeepsMarks() = test {
        val book = shelf.addDownloaded(
            TestEpubs.build(grangerDir, "x_2026-01-01.epub", cover = TestEpubs.CoverStyle.EPUB3_PROPERTY), BookOrigin.GRANGER, "x",
        )!!
        shelf.savePosition(book.id, "{}", 0.5, "One")
        shelf.addMark(mark(book.id))
        db.bookDao().insertChunk(BookChunk(0, book.id, "OEBPS/c001.xhtml", 0, 0.0))

        assertThat(shelf.remove(book.id)).isTrue()

        assertThat(File(book.filePath).exists()).isFalse()
        assertThat(File(book.coverPath!!).exists()).isFalse()
        assertThat(shelf.book(book.id)).isNull()
        assertThat(db.bookDao().chunkCount()).isEqualTo(0)
        assertThat(shelf.position(book.id)).isNotNull()
        assertThat(shelf.marks(book.id).first()).hasSize(1)
    }

    // ---- a book got before its item was a set becomes the set's part (GRA-174) ----

    private val setTitle = "The Dark Knight Returns · 01 (of 04)"

    private fun details(title: String) = BookDetails(title, "", "", emptyList(), "", "")

    private fun researchTurn() = ResearchTurn(0, 1, "Who?", TurnOutcome.ANSWERED, "Him.", false, false, false, "", 1L)

    private fun citation(turn: Long, bookId: String) = ResearchPassage(
        turn, 0, PassageRole.SHOWN, SourceKind.BOOK, bookId, "Title", "", "p1", null, 0.0, "", "text", "", "", "", "",
    )

    /** Gives [bookId] all that a reader leaves behind: a place, a highlight, a tab, history and a spoken place. */
    private suspend fun read(bookId: String, at: Long) {
        db.bookDao().upsertPosition(BookPosition(bookId, "{\"at\":$at}", 0.5, "Two", at))
        db.bookDao().insertMark(mark(bookId))
        db.sessionDao().insertTab(ReadingTab(0, bookId, "", "Tab", at, onRail = true))
        db.sessionDao().upsertHistory(HistoryEntry(bookId, "", "Read", at))
        db.playbackDao().upsertVoiceState(VoiceState("book:$bookId", "book:$bookId@{\"at\":$at}:3", 1.5f, "Spoken", null, "v", at))
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun aSinglePartBookBecomesItsSetsPartWithAllItsReading() = test {
        val old = pdfShelf.addDownloaded(comic("dkr.cbr"), BookOrigin.ARCHIVE_ORG, "dkr", details("The Dark Knight Returns"))!!
        read(old.id, 7)
        val chunk = db.bookDao().insertChunk(BookChunk(0, old.id, "p1", 0, 0.0))
        db.bookDao().setIndexed(old.id, 5)
        db.shelfDao().upsertPlacement(Placement(old.id, "c:archive-org", userSet = false))
        val turn = db.researchDao().insertTurn(researchTurn())
        db.researchDao().insertPassages(listOf(citation(turn, old.id)))

        assertThat(pdfShelf.foldIntoPart("dkr", "dkr~01", setTitle)).isTrue()

        val part = "book:archive-org:dkr~01"
        assertThat(pdfShelf.book(old.id)).isNull()
        assertThat(pdfShelf.book(part)).isEqualTo(old.copy(id = part, sourceRef = "dkr~01", title = setTitle, indexedAt = 5))
        assertThat(File(old.filePath).exists()).isTrue()
        assertThat(File(old.coverPath!!).exists()).isTrue()
        assertThat(pdfShelf.position(old.id)).isNull()
        assertThat(pdfShelf.position(part)!!.locatorJson).isEqualTo("{\"at\":7}")
        assertThat(pdfShelf.marks(part).first()).hasSize(1)
        assertThat(db.sessionDao().latestTab()!!.packId).isEqualTo(part)
        assertThat(db.sessionDao().hasHistory(part, "")).isTrue()
        assertThat(db.sessionDao().hasHistory(old.id, "")).isFalse()
        assertThat(db.playbackDao().voiceState("book:${old.id}")).isNull()
        assertThat(db.playbackDao().voiceState("book:$part")!!.address).isEqualTo("book:$part@{\"at\":7}:3")
        assertThat(db.bookDao().chunk(chunk)!!.bookId).isEqualTo(part)
        assertThat(db.researchDao().observePassages(1).first().map { it.sourceId }).containsExactly(part)
        // Filed by the app, it goes to its set's collection; the shelves file it when it has no placement.
        assertThat(db.shelfDao().placement(old.id)).isNull()
        assertThat(db.shelfDao().placement(part)).isNull()

        // A scan finds nothing new, and a second call has nothing left to do.
        pdfShelf.refresh()
        assertThat(pdfShelf.books.first().map { it.id }).containsExactly(part)
        assertThat(pdfShelf.foldIntoPart("dkr", "dkr~01", setTitle)).isTrue()

        // Removed, it takes its files, so it doesn't come back.
        assertThat(pdfShelf.remove(part)).isTrue()
        pdfShelf.refresh()
        assertThat(pdfShelf.books.first()).isEmpty()
        assertThat(archiveDir.list()!!.toList()).isEmpty()
    }

    @Test fun aFoldedBookStaysInTheCollectionItsReaderChose() = test {
        val old = shelf.addDownloaded(TestEpubs.build(archiveDir, "set.epub"), BookOrigin.ARCHIVE_ORG, "set")!!
        db.shelfDao().upsertPlacement(Placement(old.id, "mine", userSet = true))
        assertThat(shelf.foldIntoPart("set", "set~01", "Set · 1")).isTrue()
        assertThat(db.shelfDao().placement("book:archive-org:set~01")).isEqualTo(Placement("book:archive-org:set~01", "mine", userSet = true))
        assertThat(db.shelfDao().placement(old.id)).isNull()
    }

    @Test fun aFoldedPdfEbookKeepsItsPagesAndTheirPlace() = test {
        val pdf = prosePdf(archiveDir, "prose.pdf")
        val old = pdfShelf.addDownloaded(pdf, BookOrigin.ARCHIVE_ORG, "prose", details("Prose"))!!
        val oldPages = pdfShelf.originalPages(old.id)!!
        read(oldPages.id, 4)
        assertThat(pdfShelf.foldIntoPart("prose", "prose~01", "Prose · 1")).isTrue()
        val part = "book:archive-org:prose~01"
        val pages = pdfShelf.originalPages(part)!!
        assertThat(pages.id).isEqualTo(BookIds.pagesOf(part))
        assertThat(pages.sourceRef).isEqualTo("archive-org:prose~01")
        assertThat(pdfShelf.position(pages.id)!!.updatedAt).isEqualTo(4)
        assertThat(pdfShelf.marks(pages.id).first()).hasSize(1)
        assertThat(pdfShelf.book(oldPages.id)).isNull()
        pdfShelf.refresh()
        assertThat(pdfShelf.books.first().filter { it.onShelf }.map { it.id }).containsExactly(part)
    }

    @Test fun aFoldedPdfEbookWhosePagesWereNeverOpenedIsNotFiledTwice() = test {
        val pdf = prosePdf(archiveDir, "prose.pdf")
        pdfShelf.addDownloaded(pdf, BookOrigin.ARCHIVE_ORG, "prose", details("Prose"))!!
        assertThat(pdfShelf.foldIntoPart("prose", "prose~01", "Prose · 1")).isTrue()
        pdfShelf.refresh()
        assertThat(pdfShelf.books.first().filter { it.onShelf }.map { it.id }).containsExactly("book:archive-org:prose~01")
    }

    @Test fun aSecondCopyJoinsThePartAndTheLaterPlaceWins() = test {
        val old = shelf.addDownloaded(TestEpubs.build(archiveDir, "set.epub"), BookOrigin.ARCHIVE_ORG, "set")!!
        val part = shelf.addDownloaded(TestEpubs.build(archiveDir, "set~01.epub"), BookOrigin.ARCHIVE_ORG, "set~01")!!
        read(old.id, 9)
        read(part.id, 3)
        assertThat(shelf.foldIntoPart("set", "set~01", "Set · 1")).isTrue()
        assertThat(shelf.position(part.id)!!.updatedAt).isEqualTo(9)
        assertThat(db.playbackDao().voiceState("book:${part.id}")!!.updatedAt).isEqualTo(9)
        assertThat(shelf.marks(part.id).first()).hasSize(2)
        assertThat(shelf.books.first().map { it.id }).containsExactly(part.id)
        assertThat(archiveDir.list()!!.toList()).containsExactly("set~01.epub")
    }

    @Test fun anOlderPlaceNeverReplacesThePartsOwn() = test {
        val old = shelf.addDownloaded(TestEpubs.build(archiveDir, "set.epub"), BookOrigin.ARCHIVE_ORG, "set")!!
        val part = shelf.addDownloaded(TestEpubs.build(archiveDir, "set~01.epub"), BookOrigin.ARCHIVE_ORG, "set~01")!!
        read(old.id, 3)
        read(part.id, 9)
        assertThat(shelf.foldIntoPart("set", "set~01", "Set · 1")).isTrue()
        assertThat(shelf.position(part.id)!!.updatedAt).isEqualTo(9)
        assertThat(shelf.position(old.id)).isNull()
    }

    @Test fun aPdfsPlaceGoesToThePagesOfAPartReadAsAnEbook() = test {
        // The old copy was filed as a plain PDF, before Plan IA made ebooks of them.
        val old = book("prose", BookOrigin.ARCHIVE_ORG).copy(filePath = prosePdf(archiveDir, "prose.pdf").absolutePath, format = BookFormat.PDF)
        db.bookDao().upsert(old)
        val part = pdfShelf.addDownloaded(prosePdf(archiveDir, "prose~01.pdf"), BookOrigin.ARCHIVE_ORG, "prose~01", details("Prose · 1"))!!
        read(old.id, 9)
        assertThat(pdfShelf.foldIntoPart("prose", "prose~01", "Prose · 1")).isTrue()
        assertThat(pdfShelf.position(part.id)).isNull()
        assertThat(pdfShelf.position(BookIds.pagesOf(part.id))!!.updatedAt).isEqualTo(9)
        assertThat(pdfShelf.book(old.id)).isNull()
    }

    @Test fun nothingIsFoldedOntoAPartWhoseFileIsGone() = test {
        val file = TestEpubs.build(archiveDir, "set.epub")
        val old = shelf.addDownloaded(file, BookOrigin.ARCHIVE_ORG, "set")!!
        val gone = TestEpubs.build(archiveDir, "set~01.epub")
        shelf.addDownloaded(gone, BookOrigin.ARCHIVE_ORG, "set~01")!!
        gone.delete()
        read(old.id, 9)
        assertThat(shelf.foldIntoPart("set", "set~01", "Set · 1")).isFalse()
        assertThat(file.exists()).isTrue()
        assertThat(shelf.position(old.id)!!.updatedAt).isEqualTo(9)
        assertThat(shelf.foldIntoPart("none", "none~01", "None")).isFalse()
    }
}
