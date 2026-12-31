package app.granger.search

import app.granger.core.catalog.BookCardsEntry
import app.granger.core.research.ResearchLanguage
import app.granger.core.text.sha256
import app.granger.core.vectors.VectorFile
import app.granger.core.vectors.VectorSearch
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.coroutines.cancellation.CancellationException

/**
 * Whether a query asks for a book (GRA-226): only then are book cards searched. The words are the rule measured by
 * `tools/eval/book_cards.py`; change them there too.
 */
object BookCue {
    private val WORDS = Regex(
        """(?<![\p{L}\p{N}_])(?:books?|novels?|story|stories|tales?|poems?|plays?|libros?|novelas?|cuentos?|relatos?|poemas?|obras?\s+de\s+teatro)(?![\p{L}\p{N}_])""",
    )

    fun asks(query: String): Boolean = WORDS.containsMatchIn(ResearchLanguage.fold(query))
}

/**
 * The book cards on the phone (GRA-226): the two files the catalog names, kept in [dir], and the search over them. No
 * similarity threshold, no fiction weight, and their scores are never mixed with passage scores.
 *
 * The files are kept under their checksums, with `current` naming the pair in use, so a new pair replaces the old one
 * at once or not at all.
 */
class BookCards(
    private val dir: String,
    /** The bytes at a URL, null when they can't be had or are over the size given. */
    private val fetch: suspend (url: String, maxBytes: Long) -> ByteArray?,
    private val io: CoroutineDispatcher = Dispatchers.Default,
) {
    /** A card to show: the book's catalog id, the excerpt and the Wikipedia article it is from. */
    data class Card(val bookId: String, val excerpt: String, val url: String)

    private class Text(val qid: Long?, val language: String, val url: String, val excerpt: String)

    private class Loaded(val vectors: VectorFile, val books: Map<String, Text>, val sha256: String, val textSha256: String)

    private val updating = Mutex()
    /** Guards [loaded], so a file is never closed under a search. */
    private val lock = Mutex()
    private var loaded: Loaded? = null

    /**
     * Brings the files up to [entry], downloading only what changed. A failure keeps the pair already there; an [entry]
     * of null (the catalog names no cards) removes them. Never throws.
     */
    suspend fun update(entry: BookCardsEntry?) = updating.withLock {
        withContext(io) {
            try {
                if (entry == null) remove() else fetchPair(entry)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /** Whether there are cards built with the embedding model [embedder]. */
    suspend fun ready(embedder: String): Boolean = withContext(io) {
        lock.withLock { current()?.vectors?.header?.embedderSha256 == embedder }
    }

    /**
     * The [limit] books whose cards are nearest [vector], one per work. Of a work's editions among [available] books, an
     * [installed] one is shown, else one in the query's [languages].
     */
    suspend fun top(
        vector: FloatArray, embedder: String, available: Set<String>, installed: Set<String>, languages: List<String>, limit: Int = MAX,
    ): List<Card> = withContext(io) {
        lock.withLock {
            val cards = current() ?: return@withLock emptyList()
            val header = cards.vectors.header
            if (header.embedderSha256 != embedder || vector.size < header.dims) return@withLock emptyList()
            val hits = VectorSearch.top(vector, listOf(cards.vectors), header.count, io)
            val rank = { id: String -> cards.books.getValue(id).language.let { l -> languages.indexOf(l).takeIf { it >= 0 } ?: languages.size } }
            hits.map { cards.vectors.key(it.row).key }
                .filter { it in cards.books && (it in available || it in installed) }
                // Best first, and grouping keeps that order: each work stands where its best edition did.
                .groupBy { cards.books.getValue(it).qid?.let { q -> "Q$q" } ?: it }
                .values.take(limit)
                .map { editions -> editions.sortedWith(compareBy<String> { it !in installed }.thenBy(rank)).first() }
                .map { id -> cards.books.getValue(id).let { Card(id, it.excerpt, it.url) } }
        }
    }

    /** The pair in use, read from disk the first time; null when there is none or it doesn't check out. Under [lock]. */
    private fun current(): Loaded? {
        loaded?.let { return it }
        return try {
            val (sha, textSha) = pointer() ?: return null
            open(sha, textSha).also { loaded = it }
        } catch (_: Exception) {
            null
        }
    }

    private fun pointer(): Pair<String, String>? {
        val file = path(CURRENT)
        if (!SystemFileSystem.exists(file)) return null
        val lines = read(file).decodeToString().lines()
        return if (lines.size >= 2 && lines.take(2).all(SHA::matches)) lines[0] to lines[1] else null
    }

    private fun open(sha: String, textSha: String): Loaded? {
        verified(path("$sha.gvec"), sha) ?: return null
        val text = verified(path("$textSha.json"), textSha) ?: return null
        val books = parse(text) ?: return null
        val vectors = VectorFile.open(path("$sha.gvec").toString()) ?: return null
        if (vectors.header.sourceSha256 != textSha) {
            vectors.close()
            return null
        }
        return Loaded(vectors, books, sha, textSha)
    }

    private suspend fun fetchPair(entry: BookCardsEntry) {
        val have = lock.withLock { current() }
        if (have != null && have.sha256 == entry.sha256 && have.textSha256 == entry.textSha256) return
        SystemFileSystem.createDirectories(Path(dir))
        if (!keep(path("${entry.sha256}.gvec"), entry.url, entry.sha256, entry.sizeBytes)) return
        if (!keep(path("${entry.textSha256}.json"), entry.textUrl, entry.textSha256, entry.textSizeBytes)) return
        val next = open(entry.sha256, entry.textSha256) ?: return
        val header = next.vectors.header
        if (header.embedderSha256 != entry.embedder || header.count != entry.count) {
            next.vectors.close()
            return
        }
        lock.withLock {
            val old = loaded
            write(path(CURRENT), "${entry.sha256}\n${entry.textSha256}\n".encodeToByteArray())
            loaded = next
            old?.vectors?.close()
            deleteAllBut(setOf(CURRENT, "${next.sha256}.gvec", "${next.textSha256}.json"))
        }
    }

    /** Whether [file] now holds the bytes with checksum [sha]: already, or downloaded from [url]. */
    private suspend fun keep(file: Path, url: String, sha: String, size: Long): Boolean {
        if (verified(file, sha) != null) return true
        val bytes = fetch(url, size) ?: return false
        if (bytes.size.toLong() != size || hex(bytes) != sha) return false
        write(file, bytes)
        return true
    }

    private suspend fun remove() = lock.withLock {
        loaded?.vectors?.close()
        loaded = null
        deleteAllBut(emptySet())
    }

    /** [dir] is the cards' own: anything else in it is an older pair or a download cut short. */
    private fun deleteAllBut(names: Set<String>) {
        if (SystemFileSystem.exists(Path(dir))) SystemFileSystem.list(Path(dir)).filter { it.name !in names }.forEach(::delete)
    }

    private fun parse(bytes: ByteArray): Map<String, Text>? = try {
        val books = (Json.parseToJsonElement(bytes.decodeToString()) as JsonObject)["books"] as JsonObject
        books.entries.mapNotNull { (id, value) ->
            val book = value as? JsonObject ?: return@mapNotNull null
            fun text(key: String) = (book[key] as? JsonPrimitive)?.contentOrNull
            val url = text("url")?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            val excerpt = text("excerpt")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            id to Text(text("qid")?.toLongOrNull(), text("lang").orEmpty(), url, excerpt)
        }.toMap()
    } catch (_: Exception) {
        null
    }

    private fun path(name: String) = Path(dir, name)

    private fun verified(file: Path, sha: String): ByteArray? =
        if (!SystemFileSystem.exists(file)) null else read(file).takeIf { hex(it) == sha }

    private fun read(file: Path): ByteArray = SystemFileSystem.source(file).buffered().use { it.readByteArray() }

    private fun write(file: Path, bytes: ByteArray) {
        val part = Path("$file.part")
        SystemFileSystem.sink(part).buffered().use { it.write(bytes) }
        SystemFileSystem.atomicMove(part, file)
    }

    private fun delete(file: Path) = SystemFileSystem.delete(file, mustExist = false)

    private fun hex(bytes: ByteArray) = sha256(bytes).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    companion object {
        /** At most this many books are shown. */
        const val MAX = 3
        private const val CURRENT = "current"
        private val SHA = Regex("^[0-9a-f]{64}$")
    }
}
