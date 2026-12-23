package app.granger.core.library

import app.granger.core.books.BookMeta
import app.granger.core.books.ComicToPdf
import app.granger.core.books.DrmKind
import app.granger.core.books.EpubInspector
import app.granger.core.books.Inspection
import app.granger.core.books.PdfInspector
import app.granger.core.books.PdfToEpub
import app.granger.core.books.ScanText
import app.granger.core.books.TextDecoding
import app.granger.core.books.TextToEpub
import app.granger.core.books.outputTo
import app.granger.core.text.hex
import app.granger.core.text.sha1
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.io.IOException
import kotlinx.io.Source
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** What happened to a file the user chose to import. */
sealed interface ImportResult {
    data class Imported(val bookId: String) : ImportResult
    data class AlreadyThere(val bookId: String) : ImportResult
    data class Protected(val kind: DrmKind) : ImportResult
    data object Unsupported : ImportResult
    data class Damaged(val reason: String) : ImportResult
    // The app says what each means (app.granger.library.importProblem), in the phone's language.
}

/** What a source knows about a book; its non-blank fields win over the EPUB's own metadata. */
data class BookDetails(
    val title: String,
    val author: String,
    val date: String,
    val subjects: List<String>,
    val description: String,
    val language: String,
    /** Its text was read off a scan by OCR, so converting it takes out page heads and line-end hyphens ([ScanText]). */
    val scanText: Boolean = false,
)

/**
 * The e-books on the device, where each reader left off, and its bookmarks and highlights. Shared by both phones since
 * Plan I5: files are paths; Android keeps its `File` and `InputStream` forms as extensions (`BookshelfFiles.kt`).
 */
interface Bookshelf {
    val books: Flow<List<Book>>
    val positions: Flow<Map<String, BookPosition>>
    suspend fun book(id: String): Book?

    /** Re-checks every book's file and registers EPUBs and PDFs found in the books folders that have no row. */
    suspend fun refresh()

    /**
     * Registers a finished download of [origin] with source reference [ref]; null if the file isn't a readable EPUB
     * or PDF.
     * A `.txt` file is converted to an EPUB beside it (null if it is over the size limit), and a comic (`.cbz`,
     * `.cbr`) to a PDF of its pages. Non-blank [details] fields win over the book's own metadata.
     */
    suspend fun addDownloaded(file: String, origin: BookOrigin, ref: String, details: BookDetails? = null): Book?

    /**
     * Copies a user's file into the library, converting TXT and Markdown to EPUB. A file whose book is already here
     * and readable is [ImportResult.AlreadyThere]; one whose book is missing or damaged is imported again. Failing to
     * read [open] gives [ImportResult.Damaged]; other exceptions propagate. No partial file is left behind either way.
     * The source is closed when read. (Android's `import` takes an `InputStream`, as before Plan I5.)
     */
    suspend fun importFrom(displayName: String, open: () -> Source): ImportResult

    /**
     * Deletes the file, cover and search text; the position and marks are kept. A pack book's row stays while its
     * pack lists it, hidden ([Book.hidden], Plan KB2 Task 4.3) until [unhide] or opening it brings it back, and its
     * rail tabs close. False if the file can't be deleted.
     */
    suspend fun remove(id: String): Boolean

    /** Puts removed pack books ([Book.hidden]) back on the shelves, still to be copied out when opened. */
    suspend fun unhide(ids: Collection<String>) {}

    /** Takes books off the shelf without removing them: a book opened without keeping (Plan O2 Task 8) reads but isn't listed. */
    suspend fun hide(ids: Collection<String>) {}

    /**
     * Plan BK: [file], a pack book read online from a pack that isn't installed, as row [id] of [origin] (the id the
     * pack would give it), its `sourceRef` [sourceRef] (`<pack name>/<entry path>`), filed with [place]'s collection
     * fields and in the pack's collection by name. [Loose.SAVED] rows are hidden (read, not kept); a row kept on its own
     * ([Loose.KEPT]) or the pack's own row with its copy is left as it is. Null if the file isn't a readable PDF/EPUB.
     */
    suspend fun addLoose(id: String, origin: BookOrigin, sourceRef: String, file: String, details: BookDetails, place: PackItem? = null): Book? = null

    /**
     * Plan BK: keeps the book [id], read online ([Loose.SAVED]), on its own: its file moves to [to], and it joins the
     * shelf ([Loose.KEPT], not hidden). Null when there's no such row, or the file can't be moved.
     */
    suspend fun keepLoose(id: String, to: String): Book? = null

    /**
     * Makes the archive.org book [ref], got before its item was a set, the set's part [partRef], titled [title]
     * (GRA-174): its place, bookmarks, highlights, tabs, history, spoken place and Research citations go with it, and
     * its file stays where it is. When the part is on the shelf too, the later place wins and this copy is deleted, so
     * the caller must know that both are the same file. True when [partRef] now stands for both, also when a call cut
     * short had already done it; false, changing nothing, when there's no such book or the two can't be joined.
     */
    suspend fun foldIntoPart(ref: String, partRef: String, title: String): Boolean = false

    /**
     * The PDF the ebook [bookId] was made from (Plan IA), as a hidden book to open ([BookOrigin.PAGES]); null when it
     * has none (it wasn't made from one, or its original pages were removed).
     */
    suspend fun originalPages(bookId: String): Book? = null

    /** The size of [bookId]'s original pages, or null when it has none. */
    suspend fun originalPagesBytes(bookId: String): Long? = null

    /** Deletes the PDF the ebook [bookId] was made from, keeping the ebook. False if it can't be deleted. */
    suspend fun removeOriginalPages(bookId: String): Boolean = false

    /**
     * Makes the PDF book [bookId] an ebook (Plan IA Decisions 6 and 9): the same book, now the EPUB, its PDF kept as its
     * original pages, which keep the PDF's place, bookmarks and highlights. Null when it isn't a PDF here; else the
     * conversion's report, the book unchanged unless it passes.
     */
    suspend fun readAsEbook(bookId: String): PdfToEpub.Report? = null

    /**
     * Registers [file], a PDF copied out of pack [zimId] at [path], as a pack document: a hidden book
     * ([BookOrigin.PACK]) so it keeps its place and shows on the rail. It is called by its [listedTitle] in the pack's
     * own list of documents ([NautilusDatabase]), the entry's [title], the PDF's own title, the [linkText] tapped in the
     * article or its file name, whichever first reads as a title ([PackDocumentTitle]). Registering it again renames
     * it. Null if the file isn't a readable PDF.
     *
     * Its row is keyed by the pack's ZIM name, `book:pack:<name>/<path>` (the UUID for a pack without one), so a new
     * snapshot of the pack finds the same row, with its place and marks (Plan KB2 Task 2.4).
     */
    suspend fun registerPackDocument(
        zimId: String, path: String, title: String, file: String, linkText: String = "", listedTitle: String = "",
    ): Book?

    /**
     * The pack [zimId] (named [zimName]) is going: its pack documents go too, with their files, covers, places, marks,
     * tabs and history, unless another installed pack has the same name (a new snapshot), which keeps them.
     */
    suspend fun removePackDocuments(zimId: String, zimName: String = "")

    /**
     * The installed pack id and entry path to copy the pack document [book] out of again; null when no installed pack
     * can give it. A row's `sourceRef` names its pack by ZIM name or, from before Plan KB2, by UUID.
     */
    suspend fun packDocumentSource(book: Book): Pair<String, String>? {
        if (book.origin != BookOrigin.PACK) return null
        val path = book.sourceRef.substringAfter('/', "").takeIf { it.isNotEmpty() } ?: return null
        return book.sourceRef.substringBefore('/') to path
    }

    suspend fun savePosition(bookId: String, locatorJson: String, totalProgression: Double, chapterTitle: String)
    suspend fun position(bookId: String): BookPosition?
    fun marks(bookId: String): Flow<List<BookAnnotation>>
    suspend fun addMark(mark: BookAnnotation): Long
    suspend fun updateMark(mark: BookAnnotation)
    suspend fun deleteMark(id: Long)
}

/**
 * The [Bookshelf] in the library database, on both phones (Plan I5 Task 1; was Android's RoomBookshelf, which now only
 * adapts its `File`s). Paths are absolute.
 *
 * @param bookDirs each volume's `books/` folder; downloads live in `granger/` and imports in `imports/` under it.
 * @param importDir where imports are copied (the internal volume's `books/imports`).
 * @param maxTextBytes the largest TXT or Markdown file imported; conversion holds the whole text in memory.
 */
open class BookshelfStore(
    private val db: LibraryDatabase,
    private val bookDirs: () -> List<String>,
    private val importDir: () -> String,
    private val coversDir: String,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = ::epochMillis,
    private val maxTextBytes: Long = 20L * 1024 * 1024,
    private val pdfCovers: PdfCovers = PdfCovers.NONE,
) : Bookshelf {
    private val dao = db.bookDao()

    override val books: Flow<List<Book>> = dao.observeAll().ignoringIndexedAt()

    override val positions: Flow<Map<String, BookPosition>> =
        dao.observePositions().map { list -> list.associateBy { it.bookId } }

    override suspend fun book(id: String): Book? = dao.get(id)

    override suspend fun addDownloaded(file: String, origin: BookOrigin, ref: String, details: BookDetails?): Book? =
        withContext(io) {
            val comic = ComicToPdf.isComicName(nameOf(file))
            val pdf = if (comic) convertComic(file) ?: return@withContext null else file
            if (isPdfName(nameOf(pdf))) {
                val meta = (PdfInspector.inspect(pdf) as? Inspection.Ok)?.meta ?: return@withContext null
                // An archive.org upload made on a computer is read as an ebook, its PDF kept as its pages (Plan IA); not a
                // comic's pages, and not the PDF got beside a text ("#pdf"), which was asked for as a PDF.
                if (origin == BookOrigin.ARCHIVE_ORG && !comic && '#' !in ref) {
                    ebookFrom(pdf, details?.title.orEmpty(), details?.author.orEmpty(), details?.language.orEmpty())?.let { (epub, epubMeta) ->
                        return@withContext register(BookIds.of(origin, ref), origin, ref, epub, epubMeta, details)
                    }
                }
                return@withContext register(BookIds.of(origin, ref), origin, ref, pdf, meta, details, BookFormat.PDF)
            }
            val epub = if (extensionOf(file).equals("txt", ignoreCase = true)) {
                convertText(file, details?.title?.takeIf { it.isNotBlank() }, details?.language, details?.scanText == true) ?: return@withContext null
            } else {
                file
            }
            val meta = (EpubInspector.inspect(epub) as? Inspection.Ok)?.meta
            if (meta == null) {
                if (epub != file) Disk.delete(epub)
                return@withContext null
            }
            register(BookIds.of(origin, ref), origin, ref, epub, meta, details)
        }

    /**
     * Converts the text file [txt] to `<name>.epub` beside it (via a `.incoming-` partial); null if it is too large
     * or can't be read or written. [scan]: the text is OCR's, cleaned first. Leaves the text file in place.
     */
    private fun convertText(txt: String, title: String?, language: String? = null, scan: Boolean = false): String? {
        val target = besides(txt, stemOf(txt) + ".epub")
        val partial = besides(txt, ".incoming-${randomId()}.epub")
        return try {
            if (Disk.length(txt) > maxTextBytes) return null
            val text = TextDecoding.decode(Disk.readBytes(txt)).let { if (scan) ScanText.clean(it) else it }
            outputTo(partial).use { TextToEpub.convert(text, title ?: stemOf(txt), false, it, language = language) }
            Disk.replace(partial, target)
            target
        } catch (_: IOException) {
            null
        } finally {
            Disk.delete(partial)
        }
    }

    /**
     * Converts [pdf] to `<name>.pdf.epub` beside it when it passes [PdfToEpub]'s gate; null (with the reason logged) when
     * it doesn't, or isn't born-digital. The PDF stays: it is the book's original pages.
     */
    private fun ebookFrom(pdf: String, title: String, author: String, language: String): Pair<String, BookMeta>? {
        val target = besides(pdf, nameOf(pdf) + ".epub")
        val report = try {
            PdfToEpub.convert(pdf, target, title, author, language)
        } catch (e: OutOfMemoryError) {
            logWarn("Making ${nameOf(pdf)} an ebook ran out of memory")
            Disk.delete(target)
            return null
        }
        logInfo("Ebook from ${nameOf(pdf)}: ${report.why} (${report.origin}, ${report.pages} pages, " +
            "${report.chapters} chapters from ${report.chapterSource}, kept ${(report.keptShare * 100).toInt()}%)")
        if (!report.passes) return null
        val meta = (EpubInspector.inspect(target) as? Inspection.Ok)?.meta
        if (meta == null) Disk.delete(target)
        return meta?.let { target to it }
    }

    /** The PDF [ebook] was made from: `x.pdf` for `x.pdf.epub`; null for an ebook that wasn't. */
    private fun pagesFile(ebook: String): String? = PdfEbooks.pagesOf(ebook)

    override suspend fun originalPages(bookId: String): Book? = withContext(io) {
        val book = dao.get(bookId) ?: return@withContext null
        val pdf = pagesFile(book.filePath)?.takeIf { Disk.isFile(it) } ?: return@withContext null
        val id = BookIds.pagesOf(bookId)
        dao.get(id)?.takeIf { sameFile(it.filePath, pdf) && it.status == PackStatus.OK }?.let { return@withContext it }
        val meta = (PdfInspector.inspect(pdf) as? Inspection.Ok)?.meta ?: return@withContext null
        register(id, BookOrigin.PAGES, bookId.removePrefix("book:"), pdf, meta,
            BookDetails(book.title, book.author, book.date, emptyList(), "", book.language), BookFormat.PDF)
    }

    override suspend fun originalPagesBytes(bookId: String): Long? = withContext(io) {
        val book = dao.get(bookId) ?: return@withContext null
        pagesFile(book.filePath)?.takeIf { Disk.isFile(it) }?.let { Disk.length(it) }
    }

    override suspend fun removeOriginalPages(bookId: String): Boolean = withContext(io) {
        val book = dao.get(bookId) ?: return@withContext false
        val pdf = pagesFile(book.filePath) ?: return@withContext false
        if (Disk.exists(pdf) && !Disk.delete(pdf)) return@withContext false
        dropPages(bookId)
        true
    }

    override suspend fun foldIntoPart(ref: String, partRef: String, title: String): Boolean = withContext(io) {
        val from = BookIds.of(BookOrigin.ARCHIVE_ORG, ref)
        val to = BookIds.of(BookOrigin.ARCHIVE_ORG, partRef)
        val old = dao.get(from)
        val part = dao.get(to)
        if (old == null) return@withContext part != null
        if (part != null) return@withContext joinPart(old, part)
        val shelves = db.shelfDao()
        db.inTransaction {
            dao.upsert(old.copy(id = to, sourceRef = partRef, title = title))
            dao.moveChunks(from, to)
            moveReading(from, to)
            val pages = BookIds.pagesOf(to)
            dao.get(BookIds.pagesOf(from))?.let {
                dao.upsert(it.copy(id = pages, sourceRef = to.removePrefix("book:"), title = title))
                dao.delete(it.id)
            }
            moveReading(BookIds.pagesOf(from), pages)
            // A collection the reader chose stays; one the app chose gives way to the set's own.
            shelves.placement(from)?.takeIf { it.userSet }?.let { shelves.upsertPlacement(it.copy(packKey = to)) }
            shelves.deletePlacement(from)
            dao.delete(from)
        }
        true
    }

    /** [old] is a second copy of [part]: its reading goes to [part], then it and its files go. */
    private suspend fun joinPart(old: Book, part: Book): Boolean {
        if (!Disk.isFile(part.filePath) || sameFile(old.filePath, part.filePath)) return false
        val oldPages = pagesFile(old.filePath) != null
        val partPages = pagesFile(part.filePath) != null
        // A place in a PDF is a page, so it belongs to the pages of a part read as an ebook; no other two kinds match.
        val to = when {
            old.format == part.format && oldPages == partPages -> part.id
            old.format == BookFormat.PDF && partPages -> BookIds.pagesOf(part.id)
            else -> return false
        }
        db.inTransaction {
            moveReading(old.id, to)
            if (oldPages) moveReading(BookIds.pagesOf(old.id), BookIds.pagesOf(part.id))
            db.shelfDao().deletePlacement(old.id)
        }
        return remove(old.id)
    }

    /**
     * Gives [to] everything a reader left in book [from]: its place, by eye and spoken, where the later one wins;
     * bookmarks and highlights; tabs and history; and Research's citations of it.
     */
    private suspend fun moveReading(from: String, to: String) {
        val place = dao.position(from)
        if (place != null && place.updatedAt >= (dao.position(to)?.updatedAt ?: Long.MIN_VALUE)) dao.movePosition(from, to)
        dao.deletePosition(from)
        dao.moveMarks(from, to)
        db.sessionDao().run {
            moveTabsToPack(from, to)
            moveHistoryToPack(from, to)
            deleteHistoryForPack(from)
        }
        db.researchDao().movePassages(from, to)
        // A spoken place is keyed "book:<book id>", and its address starts with that key.
        val voices = db.playbackDao()
        val (fromKey, toKey) = "book:$from" to "book:$to"
        val spoken = voices.voiceState(fromKey) ?: return
        if (spoken.updatedAt >= (voices.voiceState(toKey)?.updatedAt ?: Long.MIN_VALUE)) {
            voices.upsertVoiceState(spoken.copy(sourceKey = toKey, address = toKey + spoken.address.removePrefix(fromKey)))
        }
        voices.deleteVoiceState(fromKey)
    }

    /** Forgets [bookId]'s original pages' row, cover and, unless [keepMarks], place and marks. */
    private suspend fun dropPages(bookId: String, keepMarks: Boolean = false) {
        val id = BookIds.pagesOf(bookId)
        dao.get(id)?.coverPath?.let { Disk.delete(it) }
        db.inTransaction {
            dao.delete(id)
            dao.deleteChunks(id)
            if (!keepMarks) {
                dao.deletePosition(id)
                dao.deleteMarks(id)
            }
        }
    }

    override suspend fun readAsEbook(bookId: String): PdfToEpub.Report? = withContext(io) {
        val book = dao.get(bookId) ?: return@withContext null
        // A shelf book's PDF, or a pack document's (Plan KB2 Task 4.4): every text PDF can be read as an ebook.
        if (book.format != BookFormat.PDF || !(book.onShelf || book.origin == BookOrigin.PACK)) return@withContext null
        val pdf = book.filePath.takeIf { Disk.isFile(it) } ?: return@withContext null
        val target = PdfEbooks.ebookOf(pdf)
        val (report, made) = PdfEbooks.make(pdf, book.title, book.author, book.language)
        val meta = made ?: return@withContext report
        // The PDF's place, bookmarks and highlights are on its pages: they go with them.
        val pages = BookIds.pagesOf(bookId)
        db.inTransaction {
            dao.movePosition(bookId, pages)
            dao.moveMarks(bookId, pages)
            dao.deleteChunks(bookId)
        }
        register(bookId, book.origin, book.sourceRef, target, meta,
            BookDetails(book.title, book.author, book.date, book.subjects.split("; ").filter { it.isNotBlank() }, book.description, book.language))
        originalPages(bookId)
        report
    }

    /** Converts the comic [archive] to `<name>.pdf` beside it; null if it can't be read. Leaves the archive in place. */
    private fun convertComic(archive: String): String? {
        val target = besides(archive, stemOf(archive) + ".pdf")
        return target.takeIf { ComicToPdf.convert(archive, it) }
    }

    override suspend fun importFrom(displayName: String, open: () -> Source): ImportResult = withContext(io) {
        val dir = importDir().also { Disk.mkdirs(it) }
        val incoming = Disk.child(dir, ".incoming-${randomId()}")
        val converted = Disk.child(dir, "${nameOf(incoming)}.epub")
        try {
            val sha = try {
                open().use { input -> Disk.sink(incoming).use { out -> sha256(input, out) } }
            } catch (_: IOException) {
                return@withContext ImportResult.Damaged("Couldn't read the file")
            }
            val id = BookIds.of(BookOrigin.IMPORT, sha)
            val existing = dao.get(id)
            if (existing != null && existing.status == PackStatus.OK && Disk.exists(existing.filePath)) {
                return@withContext ImportResult.AlreadyThere(id)
            }
            if (Disk.length(incoming) == 0L) return@withContext ImportResult.Damaged("Empty file")

            val title = titleOf(displayName)
            val textName = isTextName(displayName)
            val head = Disk.readHead(incoming, SNIFF_BYTES)
            if (head.startsWith(PDF_MAGIC)) {
                val meta = when (val inspection = PdfInspector.inspect(incoming, title)) {
                    is Inspection.Ok -> inspection.meta
                    is Inspection.Protected -> return@withContext ImportResult.Protected(inspection.kind)
                    is Inspection.Invalid -> return@withContext ImportResult.Damaged(inspection.reason)
                }
                val target = Disk.child(dir, "${sha.take(12)}-${sanitise(meta.title)}.pdf")
                return@withContext place(incoming, target, id, sha, meta, BookFormat.PDF, existing)
            }
            val zip = head.startsWith(ZIP_MAGIC)
            // Not a zip: only a text name, or no extension at all, is worth reading as text (a .epub, .pdf, .html isn't).
            if (!zip && !textName && hasExtension(displayName)) return@withContext ImportResult.Unsupported

            var epub: String? = null
            var meta: BookMeta? = null
            if (zip) {
                when (val inspection = EpubInspector.inspect(incoming, title)) {
                    is Inspection.Ok -> { epub = incoming; meta = inspection.meta }
                    is Inspection.Protected -> return@withContext ImportResult.Protected(inspection.kind)
                    // A text file can happen to start with "PK"; only its name says so.
                    is Inspection.Invalid -> if (!textName) return@withContext ImportResult.Damaged(inspection.reason)
                }
            }
            if (epub == null || meta == null) {
                if (!zip && !textName && head.any { it == 0.toByte() }) return@withContext ImportResult.Unsupported
                if (Disk.length(incoming) > maxTextBytes) return@withContext ImportResult.Damaged("Too large")
                val markdown = displayName.lowercase().let { it.endsWith(".md") || it.endsWith(".markdown") }
                val text = TextDecoding.decode(Disk.readBytes(incoming))
                // The text's own title when it names one ("Title: Walden", "# Field notes"); else the file name.
                val textTitle = TextToEpub.titleOf(text, markdown) ?: title
                outputTo(converted).use { TextToEpub.convert(text, textTitle, markdown, it) }
                epub = converted
                meta = when (val inspection = EpubInspector.inspect(converted, textTitle)) {
                    is Inspection.Ok -> inspection.meta
                    is Inspection.Protected -> return@withContext ImportResult.Protected(inspection.kind)
                    is Inspection.Invalid -> return@withContext ImportResult.Damaged(inspection.reason)
                }
            }

            place(epub, Disk.child(dir, "${sha.take(12)}-${sanitise(title)}.epub"), id, sha, meta, BookFormat.EPUB, existing)
        } finally {
            Disk.delete(incoming)
            Disk.delete(converted)
        }
    }

    /** Moves an inspected import to [target] and registers it. */
    private suspend fun place(
        file: String, target: String, id: String, sha: String, meta: BookMeta, format: BookFormat, existing: Book?,
    ): ImportResult {
        Disk.replace(file, target)
        try {
            register(id, BookOrigin.IMPORT, sha, target, meta, format = format)
        } catch (e: Throwable) {
            Disk.delete(target)
            throw e
        }
        // A re-import replaces a damaged or misplaced copy; don't leave the old one as a stray.
        if (existing != null && existing.filePath != Disk.absolute(target)) Disk.delete(existing.filePath)
        return ImportResult.Imported(id)
    }

    override suspend fun refresh(): Unit = withContext(io) {
        adoptPackDocuments()
        forgetRemovedPackDocuments()
        val known = dao.getAll()
        for (book in known) {
            val status = when {
                // A pack book is copied out of its pack only when opened; its pack decides ([PackBooks.sync]).
                book.origin.isPackBook && !Disk.exists(book.filePath) -> book.status
                !Disk.exists(book.filePath) -> PackStatus.MISSING
                // A damaged file stays damaged until it inspects cleanly; a returning file is otherwise OK.
                book.status == PackStatus.CORRUPT && inspect(book.filePath) !is Inspection.Ok ->
                    PackStatus.CORRUPT
                else -> PackStatus.OK
            }
            if (status != book.status) dao.setStatus(book.id, status)
        }

        val knownPaths = known.map { Disk.absolute(it.filePath) }.toSet()
        val dirs = bookDirs()
        val grangerFiles = dirs.flatMap { strays(Disk.child(it, "granger"), knownPaths) }
        val importFiles = (dirs.map { Disk.child(it, "imports") } + importDir())
            .distinctBy { Disk.absolute(it) }
            .flatMap { strays(it, knownPaths) }
        val archiveDirs = dirs.map { Disk.child(it, "archive-org") }
        // A verified text or comic download whose conversion never happened (the process died) is converted now.
        for (dir in archiveDirs) {
            for (txt in Disk.list(dir)) {
                if (!Disk.isFile(txt) || nameOf(txt).startsWith(".incoming-")) continue
                val comic = ComicToPdf.isComicName(nameOf(txt))
                if (!comic && !extensionOf(txt).equals("txt", ignoreCase = true)) continue
                if (Disk.exists(Disk.child(dir, stemOf(txt) + if (comic) ".pdf" else ".epub"))) continue
                try {
                    if (comic) convertComic(txt) else convertText(txt, null)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logWarn("Converting ${nameOf(txt)} failed", e)
                }
            }
        }
        // A PDF beside its ebook is that book's original pages, whatever the book's ref (a set's part can keep the file
        // names from before it was one, GRA-174).
        val archiveFiles = archiveDirs.flatMap { strays(it, knownPaths) }.filterNot { file ->
            isPdfName(nameOf(file)) && PdfEbooks.ebookOf(file).let { Disk.absolute(it) in knownPaths && Disk.exists(it) }
        }
        val candidates =
            grangerFiles.map { Triple(BookOrigin.GRANGER, stemOf(it).substringBeforeLast('_'), it) } +
                archiveFiles.map { Triple(BookOrigin.ARCHIVE_ORG, nameOf(it).removeSuffix(EBOOK_FROM_PDF).let { n -> if (n == nameOf(it)) stemOf(it) else n }, it) } +
                importFiles.map { file -> Triple(BookOrigin.IMPORT, sha256Of(file), file) }

        for ((key, group) in candidates.groupBy { (origin, ref, _) -> origin to ref }) {
            val (origin, ref) = key
            val id = BookIds.of(origin, ref)
            val existing = dao.get(id)
            // Older snapshots of a download can be left behind: keep a row whose file is still there, else take the newest.
            if (existing != null && Disk.exists(existing.filePath)) continue
            // An ebook made from a PDF wins over the PDF beside it (its original pages).
            val file = (group.filter { nameOf(it.third).endsWith(EBOOK_FROM_PDF, ignoreCase = true) }.ifEmpty { group }).maxBy { nameOf(it.third) }.third
            when (val inspection = inspect(file)) {
                is Inspection.Ok -> register(id, origin, ref, file, inspection.meta, format = formatOf(file))
                else -> dao.upsert(
                    (existing ?: unreadable(id, origin, ref, file)).copy(
                        filePath = Disk.absolute(file), sizeBytes = Disk.length(file), status = PackStatus.CORRUPT,
                    ),
                )
            }
        }
    }

    override suspend fun remove(id: String): Boolean = withContext(io) {
        val book = dao.get(id) ?: return@withContext true
        val file = book.filePath
        if (Disk.exists(file) && !Disk.delete(file)) return@withContext false
        // An ebook made from a PDF takes its original pages with it; a pack book's pages keep their place and marks for
        // when it's copied out again, as its pack's removal leaves them (Plan KB2 Task 2.5).
        pagesFile(file)?.let { pdf ->
            if (Disk.exists(pdf) && !Disk.delete(pdf)) return@withContext false
            dropPages(id, keepMarks = book.origin.isPackBook)
        }
        // A converted text or comic book's source stays beside it; left alone, the next refresh() would convert it again.
        if (book.origin == BookOrigin.ARCHIVE_ORG && !nameOf(file).endsWith(EBOOK_FROM_PDF, ignoreCase = true)) {
            val sources = if (book.format == BookFormat.EPUB) listOf("txt") else listOf("cbz", "cbr")
            for (extension in sources) {
                val source = besides(file, stemOf(file) + ".$extension")
                if (Disk.exists(source) && !Disk.delete(source)) return@withContext false
            }
        }
        book.coverPath?.let { Disk.delete(it) }
        db.inTransaction {
            dao.deleteChunks(id)
            // A pack book stays listed while its pack is installed, hidden (Plan KB2 Task 4.3): only the copy and its
            // search text go, and its tabs, which would otherwise say "Removed book" on the rail.
            if (book.origin.isPackBook) {
                dao.upsert(book.copy(coverPath = null, indexedAt = null, hidden = true))
                db.sessionDao().deleteTabsForPack(id)
                db.sessionDao().deleteTabsForPack(BookIds.pagesOf(id))
            } else {
                dao.delete(id)
            }
        }
        true
    }

    override suspend fun hide(ids: Collection<String>): Unit = withContext(io) {
        db.inTransaction {
            for (id in ids) dao.get(id)?.takeIf { !it.hidden }?.let { dao.upsert(it.copy(hidden = true)) }
        }
    }

    override suspend fun addLoose(
        id: String, origin: BookOrigin, sourceRef: String, file: String, details: BookDetails, place: PackItem?,
    ): Book? = withContext(io) {
        dao.get(id)?.let { old ->
            // Kept on its own, or the installed pack's own copy: that's the book, not this read.
            if ((old.loose == Loose.KEPT || old.loose == null) && Disk.isFile(old.filePath)) return@withContext old
        }
        val format = formatOf(file).let { if (place != null) place.format else it }
        val meta = (if (format == BookFormat.PDF) PdfInspector.inspect(file) else EpubInspector.inspect(file)) as? Inspection.Ok
            ?: return@withContext null
        val book = register(id, origin, sourceRef, file, meta.meta, details, format)
        val packName = sourceRef.substringBefore('/')
        val row = book.copy(
            loose = Loose.SAVED, hidden = true, memberOf = packName,
            groupName = place?.groupName, ord = place?.ord, workKey = place?.workKey, workTitle = place?.workTitle,
            partNo = place?.partNo,
        )
        dao.upsert(row)
        row
    }

    override suspend fun keepLoose(id: String, to: String): Book? = withContext(io) {
        val book = dao.get(id) ?: return@withContext null
        if (book.loose == Loose.KEPT) return@withContext book
        val from = book.filePath
        if (!Disk.isFile(from)) return@withContext null
        Disk.parent(to)?.let { Disk.mkdirs(it) }
        val partial = besides(to, ".incoming-${nameOf(to)}")
        val moved = runCatching {
            Disk.copyOver(from, partial)
            Disk.renameTo(partial, to)
        }.getOrDefault(false)
        if (!moved) {
            Disk.delete(partial)
            return@withContext null
        }
        val kept = book.copy(filePath = Disk.absolute(to), sizeBytes = Disk.length(to), loose = Loose.KEPT, hidden = false)
        dao.upsert(kept)
        kept
    }

    override suspend fun unhide(ids: Collection<String>): Unit = withContext(io) {
        db.inTransaction {
            for (id in ids) dao.get(id)?.takeIf { it.hidden }?.let { dao.upsert(it.copy(hidden = false)) }
        }
    }

    override suspend fun registerPackDocument(
        zimId: String, path: String, title: String, file: String, linkText: String, listedTitle: String,
    ): Book? =
        withContext(io) {
            // zimit packs title a PDF entry with its path, and a PDF's own title is often its maker's junk
            // ("file://C:\WINDOWS\Desktop\…"): the pack's own list of documents first, then them, the link's words
            // and the file name, whichever reads as one.
            val meta = (PdfInspector.inspect(file, "") as? Inspection.Ok)?.meta ?: return@withContext null
            val key = packKey(zimId)
            val ref = "$key/$path"
            val id = BookIds.of(BookOrigin.PACK, ref)
            // Read before Plan KB2, under the pack's UUID: this row takes it over.
            if (key != zimId) dao.get(BookIds.of(BookOrigin.PACK, "$zimId/$path"))?.let { rekey(it, ref) }
            val before = dao.get(id)
            // Read as an ebook (Plan KB2 Task 4.4): it stays one, made again from this copy when the copy is new.
            // `pages`: the PDF its ebook was made from, when it is one.
            val pages = before?.takeIf { it.format == BookFormat.EPUB }?.let { PdfEbooks.pagesOf(it.filePath) }
            if (before != null && pages != null) packEbookAgain(before, ref, file)?.let { return@withContext it }
            val details = BookDetails(PackDocumentTitle.choose(title, meta.title, linkText, path, listedTitle), "", "", emptyList(), "", "")
            if (before != null && pages != null) {
                // It couldn't be made again: the PDF is the book once more, with the place and marks its pages had.
                val pagesId = BookIds.pagesOf(id)
                db.inTransaction {
                    if (dao.position(pagesId) != null) dao.movePosition(pagesId, id)
                    dao.moveMarks(pagesId, id)
                    dao.deleteChunks(id)
                }
                dropPages(id, keepMarks = true)
                pages.takeIf { !Disk.same(it, file) }?.let { Disk.delete(it) }
            }
            val book = register(id, BookOrigin.PACK, ref, file, meta, details, BookFormat.PDF)
            // Opened again from a new snapshot, it was copied out beside that pack: the earlier copy is stale.
            if (before != null && before.filePath != book.filePath) Disk.delete(before.filePath)
            book
        }

    /**
     * A pack document read as an ebook ([readAsEbook], Plan KB2 Task 4.4), copied out again as [pdf]: the same copy keeps
     * its ebook; a new one (a new snapshot, or storage cleared) is made an ebook again, the old copy and ebook deleted.
     * Its original pages' row follows the PDF, keeping their place and marks (same id). Null when the ebook can't be made.
     */
    private suspend fun packEbookAgain(before: Book, ref: String, pdf: String): Book? {
        val ebook = before.filePath
        val oldPdf = PdfEbooks.pagesOf(ebook)
        if (oldPdf != null && Disk.same(oldPdf, pdf) && Disk.isFile(ebook)) {
            val kept = before.copy(sourceRef = ref)
            if (kept != before) dao.upsert(kept)
            originalPages(before.id)
            return kept
        }
        val meta = try {
            PdfEbooks.make(pdf, before.title, before.author, before.language).second
        } catch (_: OutOfMemoryError) {
            Disk.delete(PdfEbooks.ebookOf(pdf))
            null
        } ?: return null
        val details = BookDetails(before.title, before.author, before.date, before.subjects.split("; ").filter { it.isNotBlank() }, before.description, before.language)
        val book = register(before.id, BookOrigin.PACK, ref, PdfEbooks.ebookOf(pdf), meta, details)
        if (!Disk.same(ebook, book.filePath)) {
            Disk.delete(ebook)
            oldPdf?.takeIf { !Disk.same(it, pdf) }?.let { Disk.delete(it) }
        }
        originalPages(before.id)
        return book
    }

    /** The key a pack document's row is filed under: its pack's ZIM name, or its UUID when it has none (or isn't here). */
    private suspend fun packKey(zimId: String): String = db.packDao().get(zimId)?.name?.takeIf { it.isNotBlank() } ?: zimId

    /**
     * Files the pack document [old] under [ref] (`<name>/<path>`): the row keyed by it takes [old]'s place, marks, tabs
     * and history (Plan KB Decision 5's hand-over); when there is none yet, [old] becomes it, copy and cover kept.
     */
    private suspend fun rekey(old: Book, ref: String) {
        val id = BookIds.of(BookOrigin.PACK, ref)
        if (id == old.id) return
        val existing = dao.get(id)
        db.inTransaction {
            if (existing == null) dao.upsert(old.copy(id = id, sourceRef = ref))
            handOverBook(db, old.id, id)
        }
        if (existing != null) {
            if (existing.filePath != old.filePath) Disk.delete(old.filePath)
            old.coverPath?.takeIf { it != existing.coverPath }?.let { Disk.delete(it) }
        }
    }

    /** Pack documents still keyed by an installed pack's UUID (read before Plan KB2) are filed under its name. */
    private suspend fun adoptPackDocuments() {
        for (book in dao.byOrigin(BookOrigin.PACK)) {
            val key = book.sourceRef.substringBefore('/')
            val name = packKey(key)
            if (name != key) rekey(book, "$name/${book.sourceRef.substringAfter('/', "")}")
        }
    }

    override suspend fun packDocumentSource(book: Book): Pair<String, String>? = withContext(io) {
        if (book.origin != BookOrigin.PACK) return@withContext null
        val key = book.sourceRef.substringBefore('/')
        val path = book.sourceRef.substringAfter('/', "").takeIf { it.isNotEmpty() } ?: return@withContext null
        val pack = db.packDao().getAll()
            .filter { it.status == PackStatus.OK && (it.id == key || it.name == key) }
            .maxByOrNull { if (it.id == key) Long.MAX_VALUE else it.addedAt } ?: return@withContext null
        pack.id to path
    }

    /**
     * A pack document can't come back without its pack, so unlike a removed book it leaves nothing behind: no tab on
     * the rail or card in Continue saying "Removed book", no History row, place, bookmarks or index text. A new snapshot
     * of the pack (another installed pack of the same [zimName]) keeps them, and rows still keyed by [zimId] are filed
     * under the name.
     */
    override suspend fun removePackDocuments(zimId: String, zimName: String): Unit = withContext(io) {
        val continues = zimName.isNotBlank() && db.packDao().getAll().any { it.id != zimId && it.name == zimName }
        val sessions = db.sessionDao()
        for (book in dao.byOrigin(BookOrigin.PACK)) {
            val key = book.sourceRef.substringBefore('/')
            if (key != zimId && (zimName.isBlank() || key != zimName)) continue
            if (continues) {
                if (key == zimId) rekey(book, "$zimName/${book.sourceRef.substringAfter('/', "")}")
                continue
            }
            Disk.delete(book.filePath)
            book.coverPath?.let { Disk.delete(it) }
            // Read as an ebook (Plan KB2 Task 4.4): its PDF, the original pages, goes too.
            PdfEbooks.pagesOf(book.filePath)?.let { Disk.delete(it) }
            dropPages(book.id)
            sessions.deleteTabsForPack(BookIds.pagesOf(book.id))
            db.inTransaction {
                sessions.deleteTabsForPack(book.id)
                sessions.deleteHistoryForPack(book.id)
                dao.deletePosition(book.id)
                dao.deleteMarks(book.id)
                dao.deleteChunks(book.id)
                dao.delete(book.id)
            }
        }
    }

    /**
     * What [removePackDocuments] leaves when it didn't run to the end (or ran before it cleared tabs and places): rows
     * for pack documents whose book is gone.
     */
    private suspend fun forgetRemovedPackDocuments() {
        val prefix = BookIds.of(BookOrigin.PACK, "")
        val sessions = db.sessionDao()
        db.inTransaction {
            sessions.deleteOrphanTabs(prefix)
            sessions.deleteOrphanHistory(prefix)
            dao.deleteOrphanPositions(prefix)
            dao.deleteOrphanMarks(prefix)
        }
    }

    override suspend fun savePosition(bookId: String, locatorJson: String, totalProgression: Double, chapterTitle: String) {
        dao.upsertPosition(BookPosition(bookId, locatorJson, totalProgression, chapterTitle, now()))
    }

    override suspend fun position(bookId: String): BookPosition? = dao.position(bookId)

    override fun marks(bookId: String): Flow<List<BookAnnotation>> = dao.observeMarks(bookId)

    override suspend fun addMark(mark: BookAnnotation): Long = dao.insertMark(mark)

    override suspend fun updateMark(mark: BookAnnotation) = dao.updateMark(mark)

    override suspend fun deleteMark(id: Long) = dao.deleteMarkById(id)

    /** Upserts the book with fresh metadata and cover; an existing row keeps its id and `addedAt`, and is re-indexed. */
    private suspend fun register(
        id: String, origin: BookOrigin, ref: String, file: String, meta: BookMeta, details: BookDetails? = null,
        format: BookFormat = BookFormat.EPUB,
    ): Book {
        val existing = dao.get(id)
        val book = Book(
            id = id,
            origin = origin,
            sourceRef = ref,
            filePath = Disk.absolute(file),
            title = details?.title.orElse(meta.title),
            author = details?.author.orElse(meta.authors.joinToString(", ")),
            translator = meta.translators.joinToString(", "),
            date = details?.date.orElse(meta.date),
            language = details?.language.orElse(meta.language),
            subjects = details?.subjects?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }?.joinToString("; ")
                ?: meta.subjects.joinToString("; "),
            description = details?.description.orElse(meta.description),
            coverPath = writeCover(id, if (format == BookFormat.PDF) pdfCover(file) else meta.cover,
                if (format == BookFormat.PDF) "png" else meta.coverExtension, existing?.coverPath),
            sizeBytes = Disk.length(file),
            status = PackStatus.OK,
            indexedAt = null,
            addedAt = existing?.addedAt ?: now(),
            format = format,
        )
        dao.upsert(book)
        return book
    }

    private fun pdfCover(file: String): ByteArray? = pdfCovers.firstPage(file, COVER_HEIGHT_PX)

    /** The inspector for [file]'s format, by its name. */
    private fun inspect(file: String): Inspection =
        if (isPdfName(nameOf(file))) PdfInspector.inspect(file) else EpubInspector.inspect(file)

    private fun formatOf(file: String) = if (isPdfName(nameOf(file))) BookFormat.PDF else BookFormat.EPUB

    /** `File(a) == File(b)`, as the shelf compared a row's file with one on disk before Plan I5. */
    private fun sameFile(a: String, b: String): Boolean = Disk.same(a, b)

    /** `File(file.parentFile, name)`. */
    private fun besides(file: String, name: String): String = Disk.parent(file)?.let { Disk.child(it, name) } ?: name

    /** [file]'s sha256 in hex, read to the end. */
    private fun sha256Of(file: String): String = Disk.source(file).use { sha256(it) }

    /** Writes the cover's raw bytes to `coversDir/<sha1 of id>.<ext>` and removes any older cover; null if none. */
    private fun writeCover(id: String, bytes: ByteArray?, coverExtension: String?, oldPath: String?): String? {
        val extension = coverExtension?.lowercase()?.takeIf { SAFE_EXTENSION.matches(it) } ?: "img"
        val target = bytes?.let { Disk.child(coversDir, "${sha1(id)}.$extension") }
        if (oldPath != null && oldPath != target?.let { Disk.absolute(it) }) Disk.delete(oldPath)
        if (target == null) return null
        return try {
            Disk.mkdirs(coversDir)
            Disk.writeBytes(target, bytes)
            Disk.absolute(target)
        } catch (_: IOException) {
            Disk.delete(target)
            null
        }
    }

    private fun unreadable(id: String, origin: BookOrigin, ref: String, file: String) = Book(
        id = id, origin = origin, sourceRef = ref, filePath = Disk.absolute(file), title = stemOf(file),
        author = "", translator = "", date = "", language = "", subjects = "", description = "", coverPath = null,
        sizeBytes = Disk.length(file), status = PackStatus.CORRUPT, indexedAt = null, addedAt = now(),
    )

    /** `.epub` and `.pdf` files in [dir] that no row points at; partial `.incoming-*` files are skipped. */
    private fun strays(dir: String, knownPaths: Set<String>): List<String> =
        Disk.list(dir).filter {
            Disk.isFile(it) && (nameOf(it).endsWith(".epub", ignoreCase = true) || isPdfName(nameOf(it))) &&
                !nameOf(it).startsWith(".incoming-") &&
                Disk.absolute(it) !in knownPaths
        }

    private companion object {
        const val SNIFF_BYTES = 4096
        val TEXT_EXTENSIONS = listOf(".txt", ".md", ".markdown", ".text")
        val ZIP_MAGIC = "PK".encodeToByteArray()
        val PDF_MAGIC = "%PDF".encodeToByteArray()
        val UNSAFE = Regex("[^A-Za-z0-9._-]+")
        val SAFE_EXTENSION = Regex("[a-z0-9]{1,5}")
        const val COVER_HEIGHT_PX = 600

        fun isPdfName(name: String) = name.endsWith(".pdf", ignoreCase = true)

        /** An ebook made from a PDF is named for it: `x.pdf.epub` beside `x.pdf` (Plan IA). */
        const val EBOOK_FROM_PDF = ".pdf.epub"

        fun String?.orElse(fallback: String) = this?.takeIf { it.isNotBlank() } ?: fallback

        fun isTextName(name: String) = TEXT_EXTENSIONS.any { name.lowercase().endsWith(it) }

        /** Whether the file name (not a folder in it) has an extension; a leading dot alone isn't one. */
        fun hasExtension(name: String) = name.substringAfterLast('/').trim().lastIndexOf('.') > 0

        fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

        /** The display name without its extension, or the whole name if that leaves nothing. */
        fun titleOf(displayName: String): String =
            displayName.substringAfterLast('/').substringBeforeLast('.').trim().ifEmpty { displayName.trim() }

        /** A filename-safe stem: runs of other characters become `-`, at most 60 characters, `book` if empty. */
        fun sanitise(title: String): String = title.replace(UNSAFE, "-").take(60).ifEmpty { "book" }

        fun sha1(text: String): String = sha1(text.encodeToByteArray()).hex()
    }
}

/**
 * Hands book [from]'s place (unless [to] has one), bookmarks, highlights, reading tabs and history to book [to], and
 * removes [from]'s row (Plan KB Decision 5, Plan KB2 Task 2.4). Its files are the caller's.
 */
suspend fun handOverBook(db: LibraryDatabase, from: String, to: String) {
    val dao = db.bookDao()
    val sessions = db.sessionDao()
    db.inTransaction {
        val position = dao.position(from)
        if (position != null && dao.position(to) == null) dao.upsertPosition(position.copy(bookId = to))
        dao.deletePosition(from)
        dao.moveMarks(from, to)
        sessions.moveTabsToPack(from, to)
        sessions.moveHistoryToPack(from, to)
        sessions.deleteHistoryForPack(from)
        dao.deleteChunks(from)
        dao.delete(from)
    }
}

/**
 * Drops an emission that differs from the last only in `indexedAt`: indexing a book touches its row, and nothing that
 * watches the list needs to redraw for that. A list emitted for any other change carries the current values. A
 * pack book (Gutenberg, nautilus) becoming indexed, or no longer, is a change: its shelf marks the books searchable in
 * full (Plan GB, Plan KB).
 */
fun Flow<List<Book>>.ignoringIndexedAt(): Flow<List<Book>> =
    distinctUntilChanged { old, new -> old.size == new.size && old.indices.all { sameButIndexedAt(old[it], new[it]) } }

private fun sameButIndexedAt(old: Book, new: Book): Boolean =
    old.copy(indexedAt = null) == new.copy(indexedAt = null) &&
        (!old.origin.isPackBook || (old.indexedAt == null) == (new.indexedAt == null))
