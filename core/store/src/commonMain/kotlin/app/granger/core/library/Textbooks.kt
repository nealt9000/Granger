package app.granger.core.library

import app.granger.core.zim.ZimArchive
import app.granger.core.zim.ZimItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

// Plan LB3: LibreTexts packs as shelves of textbooks, on both phones. A textbook is a `.gbooks` item of format `pages`
// (tools/bookpacks/schema.md): a [Book] row of format [BookFormat.TEXTBOOK], `book:kiwix:<pack name>/<key>`, read in
// the article reader. Its pages open at the pack's own `index/page_<id>` paths, rendered by [TextbookHtml] from
// `content/page_content_<id>.json` instead of the stub that sends the reader into the pack's site; its contents open at
// `index/book_<first page id>`. Its place (current page, how far down, pages read) is its `book_positions` row
// ([TextbookPlace] as the locator), so Continue, Finished and the shelves treat it as any book: no migration.

/** One page of a textbook, in its reading order: [depth] 0 a chapter, 1 a section, 2 or more a subsection. */
data class TextbookPage(val ord: Int, val depth: Int, val pageId: String, val title: String, val path: String)

/** Every textbook's pages in one manifest, by item key, and where each page sits ([BookManifest.textbookIndex]). */
class TextbookIndex(val books: Map<String, List<TextbookPage>>) {
    /** Page id -> (the textbook's key, the page's place in it). A page in two books (none seen) goes with the first. */
    val byPageId: Map<String, Pair<String, Int>> by lazy {
        HashMap<String, Pair<String, Int>>().also { m ->
            for ((key, pages) in books) for ((i, p) in pages.withIndex()) if (p.pageId !in m) m[p.pageId] = key to i
        }
    }

    /** A page's path in the pack's tree -> its id, for links between pages. */
    val byPath: Map<String, String> by lazy {
        HashMap<String, String>().also { m -> for (pages in books.values) for (p in pages) m.getOrPut(p.path) { p.pageId } }
    }
}

/**
 * Where the reader is in a textbook: its current page, how far down it, and the pages read (reached the end, or left
 * by Next). Kept as the book's `locatorJson`.
 */
data class TextbookPlace(val pageId: String = "", val fraction: Float = 0f, val read: Set<String> = emptySet()) {
    fun toJson(): String = buildJsonObject {
        put("kind", KIND)
        put("page", pageId)
        put("fraction", fraction)
        putJsonArray("read") { read.sorted().forEach { add(JsonPrimitive(it)) } }
    }.toString()

    companion object {
        const val KIND = "textbook"

        /** A textbook's place from its locator; an empty place for anything else (or nothing). */
        fun parse(json: String?): TextbookPlace {
            if (json.isNullOrBlank()) return TextbookPlace()
            return runCatching {
                val o = Json.parseToJsonElement(json).jsonObject
                if ((o["kind"] as? JsonPrimitive)?.content != KIND) return TextbookPlace()
                TextbookPlace(
                    pageId = (o["page"] as? JsonPrimitive)?.content.orEmpty(),
                    fraction = (o["fraction"] as? JsonPrimitive)?.content?.toFloatOrNull() ?: 0f,
                    read = (o["read"] as? JsonArray)?.mapNotNullTo(HashSet()) { (it as? JsonPrimitive)?.content }.orEmpty(),
                )
            }.getOrDefault(TextbookPlace())
        }
    }
}

/** The reader paths of a textbook's pages and contents in its pack. */
object TextbookPaths {
    const val PAGE = "index/page_"
    const val CONTENTS = "index/book_"

    fun page(pageId: String): String = PAGE + pageId

    fun contents(firstPageId: String): String = CONTENTS + firstPageId

    /** The page's HTML in a mindtouch2zim pack. */
    fun contentJson(pageId: String): String = "content/page_content_$pageId.json"

    /** The page id of a page path (`index/page_14`, with or without a fragment); null for any other path. */
    fun pageIdOf(path: String): String? = idAfter(path, PAGE)

    /** The first page id of a contents path (`index/book_13`); null for any other path. */
    fun contentsIdOf(path: String): String? = idAfter(path, CONTENTS)

    private fun idAfter(path: String, prefix: String): String? {
        val p = path.removePrefix("/").substringBefore('#').substringBefore('?')
        if (!p.startsWith(prefix)) return null
        return p.substring(prefix.length).takeIf { id -> id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' || it == '_' } }
    }

    /** Whether [path] is one a textbook pack renders itself ([TextbookPages.item]). */
    fun isTextbookPath(path: String): Boolean = pageIdOf(path) != null || contentsIdOf(path) != null
}

/**
 * The words a textbook's pages carry, in the app's language. [continueAt] and [pagesRead] hold `{title}`, `{read}` and
 * `{total}` for the pieces (named, not printf's, so both phones' word tables carry them as they are).
 */
data class TextbookWords(
    val contents: String = "Contents",
    val previous: String = "Previous",
    val next: String = "Next",
    val start: String = "Start reading",
    /** "Continue · {title}", the section's title. */
    val continueAt: String = "Continue · {title}",
    /** "{read} of {total} pages read". */
    val pagesRead: String = "{read} of {total} pages read",
    /** Said for a read page's mark. */
    val read: String = "Already read",
    /** The link to the pack's own site. */
    val ownSite: String = "Open the pack's own site",
    /** The link in place of an embedded video, which can't play offline. */
    val video: String = "Watch the video online",
    /** Said on a page the pack holds nothing for (an unwritten page of an unfinished book). */
    val noText: String = "This page has no text in this pack.",
)

/**
 * One page in the reader's Contents for a textbook (Plan LB3 round 2, design 5): its title, depth (0 a chapter), whether
 * it's read, and whether it's the page open (or, on the book's own contents, the page the reader is at).
 */
data class TextbookContentsRow(
    val pageId: String,
    val path: String,
    val title: String,
    val depth: Int,
    val read: Boolean,
    val current: Boolean,
)

/**
 * A textbook's chapters and sections for the reader's Contents control on both phones (Plan LB3 round 2): the book's
 * whole reading order, not the open page's headings. A tap on a row opens [TextbookContentsRow.path] in the reader.
 */
data class TextbookContents(val bookId: String, val bookTitle: String, val pagesRead: Int, val rows: List<TextbookContentsRow>) {
    val total: Int get() = rows.size

    /** The row of the page open (or the place), or -1. */
    val currentIndex: Int get() = rows.indexOfFirst { it.current }

    companion object {
        /** [at]'s pages as Contents rows: [place]'s read pages ticked, [currentPageId] marked. */
        fun of(at: TextbookAt, bookTitle: String, place: TextbookPlace, currentPageId: String?): TextbookContents {
            val rows = at.pages.map { p ->
                TextbookContentsRow(p.pageId, TextbookPaths.page(p.pageId), p.title, p.depth, p.pageId in place.read, p.pageId == currentPageId)
            }
            return TextbookContents(at.bookId, bookTitle, rows.count { it.read }, rows)
        }
    }
}

/** The sections a LibreTexts pack's Courses go under (Plan LB3 round 2, tools/bookpacks/build.py): named by the app. */
object TextbookShelf {
    /** Course books from many institutions, after the subjects ("Cursos" in Spanish). */
    const val COURSES = "Courses"

    /** Lumen Learning's books, a section of their own (a name: the same in every language). */
    const val LUMEN = "Lumen Learning"
}

/** One textbook found for a page: its pack, its manifest, its key, its pages, and the page's place in them. */
data class TextbookAt(val pack: Pack, val manifest: String, val key: String, val pages: List<TextbookPage>, val index: Int) {
    val bookId: String get() = BookIds.of(BookOrigin.KIWIX, "${pack.name}/$key")
    val page: TextbookPage get() = pages[index]
}

/**
 * A textbook's place, kept as the reader moves through its pages (both phones: `ReadingSessions` calls [opened] for each
 * page shown, `PackLibrary.savePosition` calls [scrolled]). Nothing happens for a page that isn't in a textbook.
 */
class Textbooks(private val db: LibraryDatabase, private val now: () -> Long = ::epochMillis) {
    private val dao = db.bookDao()

    /** The textbook holding page [pageId] of pack [packId]; null when the pack has no textbooks or none holds it. */
    suspend fun locate(packId: String, pageId: String): TextbookAt? {
        val pack = db.packDao().get(packId)?.takeIf { it.status == PackStatus.OK } ?: return null
        return locateIn(pack, pageId)
    }

    /** The page [path] of pack [packId] was shown: it becomes the place, and the page before it, left by Next, is read. */
    suspend fun opened(packId: String, path: String) {
        val pageId = TextbookPaths.pageIdOf(path) ?: return
        val at = locate(packId, pageId) ?: return
        val old = TextbookPlace.parse(dao.position(at.bookId)?.locatorJson)
        if (old.pageId == pageId) return
        val previous = at.pages.getOrNull(at.index - 1)?.pageId
        val read = if (previous != null && old.pageId == previous) old.read + previous else old.read
        save(at, TextbookPlace(pageId, 0f, read))
    }

    /** The reader left page [path] [fraction] of the way down: how far down the place is, and the page read at its end. */
    suspend fun scrolled(packId: String, path: String, fraction: Float) {
        val pageId = TextbookPaths.pageIdOf(path) ?: return
        val at = locate(packId, pageId) ?: return
        val old = TextbookPlace.parse(dao.position(at.bookId)?.locatorJson)
        val f = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
        val read = if (f >= READ_AT) old.read + pageId else old.read
        // Leaving a page for the next one is saved as the next one opens, in either order: the place stays the page
        // last shown, and this one only keeps how far down it was when it's still that page.
        val place = if (old.pageId.isEmpty() || old.pageId == pageId) TextbookPlace(pageId, f, read) else old.copy(read = read)
        if (place != old) save(at, place)
    }

    /**
     * The reader's Contents for page or contents [path] of pack [packId] (Plan LB3 round 2): its textbook's chapters and
     * sections, read ones ticked, the open page marked (on the book's contents, the place); null for a path in no book.
     */
    suspend fun contents(packId: String, path: String): TextbookContents? {
        val pageId = TextbookPaths.pageIdOf(path)
        val at = locate(packId, pageId ?: TextbookPaths.contentsIdOf(path) ?: return null) ?: return null
        val place = place(at.bookId)
        val title = dao.get(at.bookId)?.title ?: at.key.substringAfterLast('/').replace('_', ' ')
        return TextbookContents.of(at, title, place, pageId ?: place.pageId.ifEmpty { null })
    }

    /** Book [bookId]'s place, when it's a textbook. */
    suspend fun place(bookId: String): TextbookPlace = TextbookPlace.parse(dao.position(bookId)?.locatorJson)

    /**
     * Where opening the textbook [bookId] goes: its pack and its contents page (Plan LB3 design 4); null when it isn't a
     * textbook or its pack isn't here.
     */
    suspend fun start(bookId: String): Pair<Pack, String>? {
        val book = dao.get(bookId)?.takeIf { it.format == BookFormat.TEXTBOOK } ?: return null
        val packName = PackBooks.packNameOf(book)
        val key = PackBooks.refOf(book).removePrefix("$packName/")
        for (pack in db.packDao().getAll()) {
            if (pack.name != packName || pack.status != PackStatus.OK) continue
            val manifest = pack.bookManifest?.takeIf { it != Pack.BOOK_FILES } ?: continue
            val first = BookManifest.pages(manifest, key)?.firstOrNull() ?: continue
            return pack to TextbookPaths.contents(first.pageId)
        }
        return null
    }

    private suspend fun save(at: TextbookAt, place: TextbookPlace) {
        val ids = at.pages.mapTo(HashSet()) { it.pageId }
        val read = place.read.filterTo(HashSet()) { it in ids }
        val total = at.pages.size
        val progress = when {
            total == 0 -> 0.0
            read.size >= total -> 1.0
            // Finished means every page read: a long book nearly done stays in Continue.
            else -> minOf(read.size.toDouble() / total, UNFINISHED_MAX)
        }
        dao.upsertPosition(BookPosition(at.bookId, place.copy(read = read).toJson(), progress, at.page.title, now()))
    }

    companion object {
        /** How far down a page counts as reaching its end. */
        const val READ_AT = 0.97f

        /** A textbook with a page unread stays below the shelves' Finished line (0.98). */
        const val UNFINISHED_MAX = 0.97

        /** The textbook holding [pageId] in [pack]'s manifest, if any. */
        fun locateIn(pack: Pack, pageId: String): TextbookAt? {
            val manifest = pack.bookManifest?.takeIf { it != Pack.BOOK_FILES } ?: return null
            val index = BookManifest.textbookIndex(manifest) ?: return null
            val (key, i) = index.byPageId[pageId] ?: return null
            val pages = index.books[key] ?: return null
            return TextbookAt(pack, manifest, key, pages, i)
        }
    }
}

/** What readers of a textbook's pages need: the page as the reader shows it, and the page after it (Plan LB3). */
interface TextbookSource {
    /** The page or contents at [path] made by the app, or null for the pack's own entry. Blocking. */
    fun item(packId: String, path: String): ZimItem?

    /** The path of the page after [path] in its textbook; null at the end, or for a page in none. Blocking. */
    fun nextPage(packId: String, path: String): String?
}

/**
 * The reader's own textbook pages (Plan LB3 design 5), for both phones' page sources: a pack page `index/page_<id>`
 * rendered from its clean HTML, and a textbook's contents `index/book_<id>`; null for any other path, or a pack without
 * textbooks, so the pack's own entry is served. Blocking (it reads the database and the pack): call it off the main
 * thread, as the page sources are.
 */
class TextbookPages(
    private val db: LibraryDatabase,
    private val archiveOf: (packId: String) -> ZimArchive?,
    /** The words in the app's language, read as each page is made. */
    var words: () -> TextbookWords = { TextbookWords() },
) : TextbookSource {
    override fun item(packId: String, path: String): ZimItem? {
        if (!TextbookPaths.isTextbookPath(path)) return null
        return runCatching { make(packId, path) }.getOrNull()
    }

    /**
     * The path of the page after [path] in its textbook, for the voice to carry on into (Plan LB3 design 7); null at the
     * end of the book, or for a page in none. Blocking.
     */
    override fun nextPage(packId: String, path: String): String? {
        val pageId = TextbookPaths.pageIdOf(path) ?: return null
        val pack = runCatching { kotlinx.coroutines.runBlocking { db.packDao().get(packId) } }.getOrNull() ?: return null
        val at = Textbooks.locateIn(pack, pageId) ?: return null
        return at.pages.getOrNull(at.index + 1)?.let { TextbookPaths.page(it.pageId) }
    }

    /**
     * The title of a textbook page or contents, as the page's own `<title>` says it ("Algebra · 1.1: Integers", "Algebra");
     * null for any other path. Blocking: for a screen's bar before the page has loaded.
     */
    fun titleOf(packId: String, path: String): String? = runCatching {
        if (!TextbookPaths.isTextbookPath(path)) return null
        val pack = kotlinx.coroutines.runBlocking { db.packDao().get(packId) } ?: return null
        val id = TextbookPaths.pageIdOf(path) ?: TextbookPaths.contentsIdOf(path) ?: return null
        val at = Textbooks.locateIn(pack, id) ?: return null
        val book = kotlinx.coroutines.runBlocking { db.bookDao().get(at.bookId) }?.title ?: return null
        if (TextbookPaths.contentsIdOf(path) != null) book else "$book · ${at.page.title}"
    }.getOrNull()

    private fun make(packId: String, path: String): ZimItem? {
        val pack = kotlinx.coroutines.runBlocking { db.packDao().get(packId) }?.takeIf { it.status == PackStatus.OK } ?: return null
        val manifest = pack.bookManifest?.takeIf { it != Pack.BOOK_FILES } ?: return null
        val index = BookManifest.textbookIndex(manifest)?.takeIf { it.books.isNotEmpty() } ?: return null
        val archive = archiveOf(packId) ?: return null
        TextbookPaths.contentsIdOf(path)?.let { first ->
            val at = Textbooks.locateIn(pack, first) ?: return null
            val book = kotlinx.coroutines.runBlocking { db.bookDao().get(at.bookId) }
            val place = TextbookPlace.parse(kotlinx.coroutines.runBlocking { db.bookDao().position(at.bookId) }?.locatorJson)
            val html = TextbookHtml.contents(at, book?.title ?: at.key.substringAfterLast('/'), book?.author.orEmpty(), place, words())
            return ZimItem(path, TextbookHtml.MIME, html.encodeToByteArray())
        }
        val pageId = TextbookPaths.pageIdOf(path) ?: return null
        val at = Textbooks.locateIn(pack, pageId)
        val bookTitle = at?.let { kotlinx.coroutines.runBlocking { db.bookDao().get(it.bookId) }?.title }
        val html = TextbookHtml.page(archive, pageId, at, bookTitle, index, words()) ?: return null
        return ZimItem(path, TextbookHtml.MIME, html.encodeToByteArray())
    }

    companion object {
        /**
         * The app's one, set by each phone as it starts, for readers of pages that don't go through its page source:
         * the voice ([app.granger.reader.ArticleReadSource]) reads a textbook page as the reader shows it.
         */
        @kotlin.concurrent.Volatile var shared: TextbookSource? = null
    }
}

/** The HTML of a textbook's pages and contents, in the reader's look (Granger's stylesheet, inlined by `ReaderPage`). */
object TextbookHtml {
    const val MIME = "text/html; charset=utf-8"
    private const val MATHJAX = "mathjax/es5/tex-chtml.js"

    /**
     * Page [pageId] of [archive] as a reader page: its title, its clean HTML (scripts out, pictures and links pointed into
     * the pack, links to the books' pages kept in the reader), MathJax from the pack when it has maths, and, in a
     * textbook ([at]), the book's line at the top and Previous and Next at the foot. Null when the pack lacks the page.
     */
    fun page(archive: ZimArchive, pageId: String, at: TextbookAt?, bookTitle: String?, index: TextbookIndex, words: TextbookWords): String? {
        val raw = archive.read(TextbookPaths.contentJson(pageId))?.bytes?.decodeToString() ?: return null
        val body = runCatching {
            (Json.parseToJsonElement(raw).jsonObject["htmlBody"] as? JsonPrimitive)?.content
        }.getOrNull() ?: return null
        val title = at?.page?.title ?: archive.entry(TextbookPaths.page(pageId))?.title?.takeIf { it.isNotBlank() } ?: ""
        val cleaned = rewriteLinks(withoutFrames(withoutScripts(body), words), index)
        val maths = hasMaths(cleaned) && archive.entry(MATHJAX) != null
        return buildString {
            // The tab, History and Continue take the page's title: in a textbook, "Algebra · 3.4: Solving Inequalities".
            head(if (at != null && !bookTitle.isNullOrBlank()) "$bookTitle · $title" else title, maths)
            append("<body class=\"granger-textbook\">")
            if (at != null) {
                // A nav, as the foot's is, so the voice skips it (ArticleText's noise).
                append("<nav class=\"g-book-top\"><a href=\"book_").append(at.pages.first().pageId).append("\">")
                append(escape(bookTitle ?: "")).append(" · ").append(escape(words.contents)).append("</a></nav>")
            }
            if (title.isNotEmpty()) append("<h1>").append(escape(title)).append("</h1>")
            append("<div class=\"g-page\">").append(cleaned)
            if (isBlank(cleaned)) append("<p class=\"g-empty\">").append(escape(words.noText)).append("</p>")
            append("</div>")
            if (at != null) nav(at, words)
            append("</body></html>")
        }
    }

    /**
     * Textbook [at]'s contents: its title and author, how much is read, Start reading or Continue at its place, and its
     * chapters with their sections, each read one marked.
     */
    fun contents(at: TextbookAt, bookTitle: String, author: String, place: TextbookPlace, words: TextbookWords): String = buildString {
        head(bookTitle, maths = false)
        append("<body class=\"granger-textbook g-contents\">")
        append("<h1>").append(escape(bookTitle)).append("</h1>")
        if (author.isNotBlank()) append("<p class=\"g-author\">").append(escape(author)).append("</p>")
        val ids = at.pages.mapTo(HashSet()) { it.pageId }
        val read = place.read.count { it in ids }
        append("<p class=\"g-progress\">").append(escape(words.pagesRead.replace("{read}", "$read").replace("{total}", "${at.pages.size}"))).append("</p>")
        val current = at.pages.firstOrNull { it.pageId == place.pageId }
        val target = current ?: at.pages.first()
        append("<p><a class=\"g-start\" href=\"page_").append(target.pageId).append("\">")
        append(escape(if (current != null) words.continueAt.replace("{title}", current.title) else words.start)).append("</a></p>")
        append("<ol class=\"g-toc\">")
        var depth = 0
        var open = false
        for (p in at.pages) {
            val d = p.depth.coerceIn(0, 3)
            if (open && d > depth) {
                repeat(d - depth) { append("<ol>") }
            } else if (open) {
                append("</li>")
                repeat(depth - d) { append("</ol></li>") }
            }
            val isRead = p.pageId in place.read
            append("<li class=\"").append(if (d == 0) "g-chapter" else "g-section").append(if (isRead) " g-read" else "")
            // The whole row is the link (a block), not only its words: a tap beside a short title opens it too.
            append(if (p.pageId == place.pageId) " g-here" else "").append("\"><a href=\"page_").append(p.pageId).append("\">")
            append(escape(p.title))
            if (isRead) append("<span class=\"g-mark\" role=\"img\" aria-label=\"").append(escape(words.read)).append("\"> ✓</span>")
            append("</a>")
            depth = d
            open = true
        }
        if (open) {
            append("</li>")
            repeat(depth) { append("</ol></li>") }
        }
        append("</ol>")
        append("<p class=\"g-site\"><a href=\"../index.html\">").append(escape(words.ownSite)).append("</a></p>")
        append("</body></html>")
    }

    private fun StringBuilder.head(title: String, maths: Boolean) {
        append("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\">")
        append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        append("<title>").append(escape(title)).append("</title>")
        // Replaced by Granger's stylesheet itself as the page is served (ReaderPage.inlineStylesheet).
        append("<link rel=\"stylesheet\" href=\"../../_granger/online.css\">")
        append("<style id=\"granger-textbook-css\">").append(CSS).append("</style>")
        if (maths) {
            append("<script>window.MathJax={tex:{inlineMath:[['\\\\(','\\\\)']],displayMath:[['\\\\[','\\\\]'],['$$','$$']],")
            append("macros:{PageIndex:['{#1}',1],Tiny:'',tiny:''}},options:{enableMenu:false},chtml:{scale:0.95}};</script>")
            append("<script src=\"../").append(MATHJAX).append("\" async></script>")
        }
        append("</head>")
    }

    private fun StringBuilder.nav(at: TextbookAt, words: TextbookWords) {
        val prev = at.pages.getOrNull(at.index - 1)
        val next = at.pages.getOrNull(at.index + 1)
        append("<nav class=\"g-book-nav\">")
        if (prev != null) {
            append("<a class=\"g-prev\" rel=\"prev\" href=\"page_").append(prev.pageId).append("\">‹ ").append(escape(words.previous))
            append("<small>").append(escape(prev.title)).append("</small></a>")
        } else {
            append("<span class=\"g-prev\"></span>")
        }
        if (next != null) {
            append("<a class=\"g-next\" rel=\"next\" href=\"page_").append(next.pageId).append("\">").append(escape(words.next)).append(" ›")
            append("<small>").append(escape(next.title)).append("</small></a>")
        } else {
            append("<a class=\"g-next\" href=\"book_").append(at.pages.first().pageId).append("\">").append(escape(words.contents)).append("</a>")
        }
        append("</nav>")
    }

    /** [body] without its `<script>` elements (a licensing page's link-builder, which would run against the site). */
    fun withoutScripts(body: String): String {
        var at = body.indexOf("<script", ignoreCase = true)
        if (at < 0) return body
        val out = StringBuilder(body.length)
        var from = 0
        while (at >= 0) {
            out.append(body, from, at)
            val end = body.indexOf("</script>", at, ignoreCase = true)
            if (end < 0) return out.toString()
            from = end + "</script>".length
            at = body.indexOf("<script", from, ignoreCase = true)
        }
        out.append(body, from, body.length)
        return out.toString()
    }

    private val SHOWN = listOf("img", "svg", "math", "video", "audio", "object", "embed")
    private val SPACES = listOf("&nbsp;", "&#160;", "&#xa0;")

    /**
     * Whether [body] would show nothing: no words (tags, comments and hard spaces aside) and no picture or other media.
     * LibreTexts' unwritten pages come as an empty `htmlBody` (K-12's "College Algebra", every section). One scan, no regex.
     */
    fun isBlank(body: String): Boolean {
        var i = 0
        while (i < body.length) {
            val c = body[i]
            if (c == '<') {
                val comment = body.startsWith("<!--", i)
                if (!comment && SHOWN.any { body.startsWith(it, i + 1, ignoreCase = true) }) return false
                val close = if (comment) "-->" else ">"
                val end = body.indexOf(close, i + 1)
                if (end < 0) return true
                i = end + close.length
                continue
            }
            if (!c.isWhitespace() && c != '\u00a0') {
                val space = SPACES.firstOrNull { body.startsWith(it, i, ignoreCase = true) } ?: return false
                i += space.length
                continue
            }
            i++
        }
        return true
    }

    /**
     * [body] without its `<iframe>` elements: an embedded video can't play offline, so one with an address becomes a
     * plain link to it ([TextbookWords.video]), and an empty one (mindtouch2zim leaves `<iframe style="display: none;">`
     * after the video's picture) goes. HTML has no self-closing iframe: everything after an unclosed `<iframe …>` or
     * `<iframe …/>` would be its hidden fallback, the foot's Previous and Next with it, so only the tag goes there.
     */
    fun withoutFrames(body: String, words: TextbookWords): String {
        var at = body.indexOf("<iframe", ignoreCase = true)
        if (at < 0) return body
        val out = StringBuilder(body.length)
        var from = 0
        while (at >= 0) {
            out.append(body, from, at)
            val tagEnd = body.indexOf('>', at)
            if (tagEnd < 0) return out.toString()
            val tag = body.substring(at, tagEnd + 1)
            val close = if (tag.endsWith("/>")) -1 else body.indexOf("</iframe", tagEnd, ignoreCase = true)
            from = if (close < 0) tagEnd + 1 else body.indexOf('>', close).let { if (it < 0) body.length else it + 1 }
            val src = attributeValue(tag, "src")
            if (src != null && (src.startsWith("https://") || src.startsWith("http://") || src.startsWith("//"))) {
                val href = if (src.startsWith("//")) "https:$src" else src
                out.append("<p class=\"g-video\"><a href=\"").append(href).append("\">▶ ").append(escape(words.video)).append("</a></p>")
            }
            at = body.indexOf("<iframe", from, ignoreCase = true)
        }
        out.append(body, from, body.length)
        return out.toString()
    }

    /** The value of attribute [name] in the start tag [tag], quoted either way; null when it has none. */
    private fun attributeValue(tag: String, name: String): String? {
        var i = 0
        while (true) {
            i = tag.indexOf(name, i, ignoreCase = true)
            if (i < 0) return null
            val before = tag.getOrNull(i - 1)
            var j = i + name.length
            while (j < tag.length && tag[j] == ' ') j++
            if (before != null && before.isWhitespace() && j < tag.length && tag[j] == '=') {
                j++
                while (j < tag.length && tag[j] == ' ') j++
                val q = tag.getOrNull(j) ?: return null
                return if (q == '"' || q == '\'') {
                    val end = tag.indexOf(q, j + 1)
                    if (end < 0) null else tag.substring(j + 1, end)
                } else {
                    tag.substring(j).takeWhile { !it.isWhitespace() && it != '>' && it != '/' }
                }
            }
            i += name.length
        }
    }

    /**
     * [body] with its pictures and files pointed into the pack (the page is served at `index/…`), and its links to other
     * pages of the site (`#/<path>`) kept in the reader: a page of a textbook here opens as `page_<id>`, any other in the
     * pack's own site. One scan, no regex.
     */
    fun rewriteLinks(body: String, index: TextbookIndex): String {
        val out = StringBuilder(body.length + 256)
        var i = 0
        while (i < body.length) {
            val q = body.indexOf('"', i)
            if (q < 0) {
                out.append(body, i, body.length)
                break
            }
            out.append(body, i, q + 1)
            val attr = attributeBefore(body, q)
            val end = body.indexOf('"', q + 1)
            if (end < 0 || (attr != "src" && attr != "href")) {
                i = q + 1
                continue
            }
            val value = body.substring(q + 1, end)
            out.append(
                when {
                    value.startsWith("content/") -> "../$value"
                    value.startsWith("./content/") -> "../" + value.removePrefix("./")
                    attr == "href" && value.startsWith("#/") -> pageLink(value.substring(2), index)
                    else -> value
                },
            )
            out.append('"')
            i = end + 1
        }
        return out.toString()
    }

    /** The attribute whose value opens with the quote at [q] (`src="` → "src"), lower-case; "" when there's none. */
    private fun attributeBefore(text: String, q: Int): String {
        if (q < 2 || text[q - 1] != '=') return ""
        var s = q - 2
        while (s >= 0 && (text[s].isLetterOrDigit() || text[s] == '-')) s--
        return text.substring(s + 1, q - 1).lowercase()
    }

    private fun pageLink(sitePath: String, index: TextbookIndex): String {
        val fragmentAt = sitePath.indexOf('#')
        val pathPart = if (fragmentAt >= 0) sitePath.substring(0, fragmentAt) else sitePath
        val fragment = if (fragmentAt >= 0) sitePath.substring(fragmentAt) else ""
        val id = index.byPath[percentDecode(pathPart)]
        return if (id != null) "page_$id$fragment" else "../index.html#/$sitePath"
    }

    fun percentDecode(s: String): String {
        if ('%' !in s) return s
        val bytes = ArrayList<Byte>(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length + 0 && i + 2 <= s.length - 1) {
                val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (v != null) {
                    bytes += v.toByte()
                    i += 3
                    continue
                }
            }
            c.toString().encodeToByteArray().forEach { bytes += it }
            i++
        }
        return bytes.toByteArray().decodeToString()
    }

    /** Whether [html] has TeX for MathJax (LibreTexts writes `\( … \)` inline and `\[ … \]` or `$$` for display). */
    fun hasMaths(html: String): Boolean = html.contains("\\(") || html.contains("\\[") || html.contains("$$")

    fun escape(text: String): String {
        if (text.none { it == '&' || it == '<' || it == '>' || it == '"' }) return text
        val out = StringBuilder(text.length + 16)
        for (c in text) when (c) {
            '&' -> out.append("&amp;")
            '<' -> out.append("&lt;")
            '>' -> out.append("&gt;")
            '"' -> out.append("&quot;")
            else -> out.append(c)
        }
        return out.toString()
    }

    /** The textbook pages' own look, over Granger's stylesheet. */
    private const val CSS = """
.g-book-top { display: block; font-size: .9em; margin: 14px 0 0; }
.g-book-top a { color: var(--g-ink2); }
.g-book-nav { display: flex; gap: 12px; margin: 2.5em 0 1.5em; padding-top: 1em; border-top: 1px solid var(--g-line);
  clear: both; position: relative; z-index: 1; background: var(--g-paper); }
.g-book-nav > * { flex: 1; min-width: 0; }
.g-book-nav a { display: block; padding: 10px 12px; border: 1px solid var(--g-line); border-radius: 8px; background: var(--g-rail); }
.g-book-nav a.g-next { text-align: right; }
.g-book-nav small { display: block; color: var(--g-ink2); font-size: .85em; margin-top: 2px; overflow: hidden; text-overflow: ellipsis; }
.g-author, .g-progress { color: var(--g-ink2); margin: .2em 0; }
a.g-start { display: inline-block; padding: 10px 18px; margin: .8em 0 .4em; border-radius: 8px; background: var(--g-link); color: var(--g-paper) !important; }
ol.g-toc, ol.g-toc ol { list-style: none; padding-left: 0; }
ol.g-toc ol { padding-left: 1.1em; }
ol.g-toc li { margin: 0; }
ol.g-toc li > a { display: block; padding: .5em 0; min-height: 1.4em; }
ol.g-toc li.g-chapter > a { font-family: serif; font-size: 1.1em; }
ol.g-toc li.g-here > a { font-weight: bold; }
.g-mark { color: var(--g-link); }
.g-site { margin-top: 2em; font-size: .9em; }
.g-empty { color: var(--g-ink2); font-style: italic; }
.g-page .mt-section > span:empty { display: none; }
.g-page figure { display: table; max-width: 100%; }
.g-page .mt-video-widget, .g-page .mt-video-widget > div { width: auto !important; max-width: 100%; height: auto !important;
  padding-bottom: 0 !important; position: static !important; }
.g-page .zim-removed-video img { display: block; max-width: 100%; height: auto; }
"""
}
