package app.granger.core.library

import app.granger.core.zim.ZimArchive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

/**
 * One book in a Gutenberg pack's list: its title, author and Gutenberg id (`22636`). [key] is papers2zim's own name
 * for it, which its record `books/{key}.json` is under; blank in a gutenberg2zim pack.
 */
data class GutenbergListing(val title: String, val author: String, val gutenbergId: String, val key: String = "")

/**
 * A Gutenberg pack's list of books, in either of the layouts Kiwix has made them in (shared by both phones, Plan I4b
 * Task 8):
 * - gutenberg2zim 3 (inspected 2026-10-30): `full_by_title.js`, `var json_data = [[title, author, "110", id, "LCC"], …];`
 * - papers2zim 1 (Kiwix's packs from 2026-11, inspected 2026-12-18): the list in pages of 500,
 *   `books-pages/title/0.json`, `1.json`…, `{"books": [{"id": key, "title", "author": {"displayName"}, "coverPath":
 *   "covers/{id}_cover_image.webp"}, …]}`, and each book's record at `books/{key}.json`, whose `formats` give its files.
 * Either way a book's EPUB is `{title}.{id}.epub`, its page `{title}.{id}`.
 */
object GutenbergList {
    const val PATH = "full_by_title.js"

    /** papers2zim's list pages: `0.json`, `1.json`… */
    const val PAGES = "books-pages/title/"

    /** papers2zim's book records: `{key}.json`. */
    const val RECORDS = "books/"

    /** [archive]'s books in its own order, from whichever list it has; null when it has neither. */
    fun listings(archive: ZimArchive): List<GutenbergListing>? {
        archive.read(PATH)?.bytes?.let { return parse(it.decodeToString()) }
        val out = ArrayList<GutenbergListing>()
        var page = 0
        while (page < MAX_PAGES) {
            val bytes = archive.read("$PAGES$page.json")?.bytes ?: break
            out += parsePage(bytes.decodeToString()) { key -> recordEpub(archive, key)?.let(GutenbergPaths::idOfEpub) }
            page++
        }
        return out.takeIf { page > 0 }
    }

    /**
     * The books of one papers2zim list page. A book's id is in its cover's path; one with no cover asks [idOf] (its
     * record) by its key. A row with no title, key or id is skipped, and a malformed page lists nothing.
     */
    fun parsePage(json: String, idOf: (key: String) -> String? = { null }): List<GutenbergListing> {
        val rows = try {
            (LENIENT.parseToJsonElement(json) as? JsonObject)?.get("books") as? JsonArray
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        return rows.mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            val title = row.text("title").trim()
            val key = row.text("id").trim()
            if (title.isEmpty() || key.isEmpty()) return@mapNotNull null
            val id = COVER_ID.find(row.text("coverPath"))?.groupValues?.get(1) ?: idOf(key)?.takeIf { it.all(Char::isDigit) }
                ?: return@mapNotNull null
            GutenbergListing(title, (row["author"] as? JsonObject)?.text("displayName").orEmpty().trim(), id, key)
        }
    }

    /** The EPUB path a papers2zim book's record at `books/{key}.json` gives, or null. */
    fun recordEpub(archive: ZimArchive, key: String): String? {
        val bytes = archive.read("$RECORDS$key.json")?.bytes ?: return null
        val formats = try {
            (LENIENT.parseToJsonElement(bytes.decodeToString()) as? JsonObject)?.get("formats") as? JsonArray
        } catch (_: Exception) {
            null
        } ?: return null
        return formats.firstNotNullOfOrNull { f ->
            (f as? JsonObject)?.takeIf { it.text("format") == "epub" && it.text("available") != "false" }?.text("path")
                ?.takeIf { it.isNotEmpty() }
        }
    }

    /** The books of [js], in its order; a malformed row is skipped, and a malformed file lists nothing. */
    fun parse(js: String): List<GutenbergListing> {
        val start = js.indexOf('[')
        val end = js.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val rows = try {
            LENIENT.parseToJsonElement(js.substring(start, end + 1)).jsonArray
        } catch (_: Exception) {
            return emptyList()
        }
        val out = ArrayList<GutenbergListing>(rows.size)
        for (element in rows) {
            val row = element as? JsonArray ?: continue
            val title = row.text(0).trim()
            val id = row.text(3).trim().removeSuffix(".0")
            if (title.isEmpty() || id.isEmpty() || !id.all(Char::isDigit)) continue
            out += GutenbergListing(title, row.text(1).trim(), id)
        }
        return out
    }

    /**
     * Where [listing]'s EPUB is in [archive]: `{title}.{id}.epub`, built from the listed title exactly (titles hold `:`,
     * `'`, `(`). If that misses (the scraper changed the title for its file name), the title suggestions are asked for
     * the book's own page, `{title}.{id}` or `{title}_cover.{id}`, and its EPUB is the page's path plus `.epub`. Null
     * when the pack has no EPUB for it. A papers2zim book's record names its EPUB; it's read when the title misses
     * (papers2zim cuts a long title short in its file names).
     */
    fun epubPath(archive: ZimArchive, listing: GutenbergListing): String? {
        val id = listing.gutenbergId
        val direct = "${listing.title}.$id.epub"
        if (isEpub(archive, direct)) return direct
        if (listing.key.isNotEmpty()) {
            recordEpub(archive, listing.key)?.takeIf { GutenbergPaths.idOfEpub(it) == id && isEpub(archive, it) }?.let { return it }
        }
        val suffix = ".$id"
        return archive.suggest(listing.title, SUGGESTIONS).asSequence()
            .map { it.path }
            .filter { it.endsWith(suffix) }
            .map { it.removeSuffix(suffix).removeSuffix("_cover") + "$suffix.epub" }
            .firstOrNull { isEpub(archive, it) }
    }

    /** The pack's cover image for book [gutenbergId], by the names the scraper gives them; null when it has none. */
    fun coverPath(archive: ZimArchive, gutenbergId: String): String? =
        COVER_NAMES.asSequence().map { it.replace("{id}", gutenbergId) }.firstNotNullOfOrNull { archive.resolvePath(it) }

    /** See [GutenbergPaths.idOfPage]. */
    fun idOfPage(path: String): String? = GutenbergPaths.idOfPage(path)

    /** See [GutenbergPaths.idOfEpub]. */
    fun idOfEpub(path: String): String? = GutenbergPaths.idOfEpub(path)

    private fun isEpub(archive: ZimArchive, path: String): Boolean =
        archive.entry(path)?.mimeType?.substringBefore(';')?.trim() == EPUB_MIME

    /** Element [i] of a row as text (a number as written), "" when it's missing, null or not a value (org.json's `optString`). */
    private fun JsonArray.text(i: Int): String =
        (getOrNull(i) as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content.orEmpty()

    private fun JsonObject.text(key: String): String =
        (get(key) as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content.orEmpty()

    /** The Gutenberg id in a papers2zim cover's path, `covers/13510_cover_image.webp`. */
    private val COVER_ID = Regex("""^covers/(\d+)_""")

    /** More pages than the biggest pack has (every language, 78,000 books, is 157). */
    private const val MAX_PAGES = 2_000

    private val LENIENT = Json { isLenient = true }

    const val EPUB_MIME = "application/epub+zip"
    private const val SUGGESTIONS = 20

    /**
     * Seen in the packs: `{id}_cover.jpg`, `{id}_{id}-cover.png`, `{id}_new-cover.jpg` (gutenberg2zim), the rest their
     * siblings; papers2zim's `covers/{id}_cover_image.webp`.
     */
    private val COVER_NAMES = listOf(
        "{id}_cover.jpg", "{id}_{id}-cover.png", "{id}_new-cover.jpg",
        "{id}_cover.png", "{id}_{id}-cover.jpg", "{id}_new-cover.png",
        "covers/{id}_cover_image.webp",
    )
}
