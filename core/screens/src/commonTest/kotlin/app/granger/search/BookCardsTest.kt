package app.granger.search

import app.granger.core.catalog.BookCardsEntry
import app.granger.core.text.sha256
import app.granger.core.vectors.ChunkKey
import app.granger.core.vectors.VectorFile
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.readByteArray
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** GRA-226: the book cards' files and the search over them. */
class BookCardsTest {
    private val model = "a".repeat(64)
    private val dir = Path(SystemTemporaryDirectory, "cards-${Random.nextLong()}").toString()
    private val served = HashMap<String, ByteArray>()
    private var fetches = 0
    private fun cards(at: String = dir) = BookCards(at, fetch = { url, max -> fetches++; served[url]?.takeIf { it.size <= max } })

    private class Book(val id: String, val vector: List<Float>, val qid: Int? = null, val lang: String = "en")

    private fun hex(bytes: ByteArray) = sha256(bytes).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /** Serves a cards pair for [books] and returns the catalog entry naming it. */
    private fun publish(vararg books: Book, embedder: String = model): BookCardsEntry {
        val text = books.joinToString(",", """{"books":{""", "}}") {
            """"${it.id}":{"qid":${it.qid},"lang":"${it.lang}","url":"https://w/${it.id}","excerpt":"About ${it.id}."}"""
        }.encodeToByteArray()
        val build = Path(SystemTemporaryDirectory, "build-${Random.nextLong()}")
        VectorFile.write(
            build.toString(), books.map { it.vector.toFloatArray() }, 2, books.map { "0".repeat(16) }, books.map { ChunkKey(it.id, 0) },
            chunkerVersion = 1, embedderSha256 = embedder, sourceSha256 = hex(text),
        )
        val vectors = SystemFileSystem.source(build).buffered().use { it.readByteArray() }
        SystemFileSystem.delete(build)
        served["https://c/v"] = vectors
        served["https://c/t"] = text
        return BookCardsEntry(1, "https://c/v", hex(vectors), vectors.size.toLong(), "https://c/t", hex(text), text.size.toLong(), books.size, embedder)
    }

    private val query = floatArrayOf(1f, 0f)
    private val pan = Book("pan", listOf(1f, 0f))
    private val alice = Book("alice", listOf(0.6f, 0.8f))

    private suspend fun BookCards.ids(available: Set<String> = setOf("pan", "alice"), installed: Set<String> = emptySet(), langs: List<String> = listOf("en"), embedder: String = model) =
        top(query, embedder, available, installed, langs).map { it.bookId }

    @Test fun onlyAQueryThatAsksForABookIsACue() {
        listOf(
            "book about a boy who never grows up", "Novels about whales", "a ghost STORY", "fairy tales", "love poem", "plays about kings",
            "novela sobre un caballero", "Libros de piratas", "un cuento de hadas", "relatos de terror", "poemas", "una obra  de teatro", "obras de teatro",
        ).forEach { assertTrue(BookCue.asks(it), it) }
        listOf("boy who never grows up", "bookkeeping basics", "history of whaling", "famous players", "talent", "Peter Pan", "facebook", "")
            .forEach { assertFalse(BookCue.asks(it), it) }
    }

    @Test fun noCardsFileFindsNothing() = runTest {
        val cards = cards()
        assertFalse(cards.ready(model))
        assertEquals(emptyList(), cards.ids())
        cards.update(null)
        assertEquals(0, fetches)
    }

    @Test fun theNearestBooksAreFoundAndKeptAcrossRestarts() = runTest {
        val entry = publish(alice, pan)
        cards().update(entry)
        val again = cards()
        assertEquals(listOf("pan", "alice"), again.ids())
        assertEquals("About pan.", again.top(query, model, setOf("pan"), emptySet(), listOf("en")).single().excerpt)
        again.update(entry)
        assertEquals(2, fetches)
    }

    @Test fun aCorruptFileIsNotUsedAndIsFetchedAgain() = runTest {
        val entry = publish(pan)
        cards().update(entry)
        val file = Path(dir, "${entry.sha256}.gvec")
        SystemFileSystem.sink(file).buffered().use { it.write(byteArrayOf(1, 2, 3)) }
        val cards = cards()
        assertEquals(emptyList(), cards.ids())
        cards.update(entry)
        assertEquals(listOf("pan"), cards.ids())
    }

    @Test fun aFailedOrWrongDownloadKeepsTheOldPair() = runTest {
        val cards = cards()
        cards.update(publish(pan))
        val next = publish(alice)
        served["https://c/t"] = "not what was signed".encodeToByteArray()
        cards.update(next)
        assertEquals(listOf("pan"), cards.ids())
        served.clear()
        cards.update(next)
        assertEquals(listOf("pan"), cards.ids())
    }

    @Test fun aNewPairReplacesTheOldAndNoEntryRemovesIt() = runTest {
        val cards = cards()
        cards.update(publish(pan))
        cards.update(publish(alice))
        assertEquals(listOf("alice"), cards.ids())
        assertEquals(3, SystemFileSystem.list(Path(dir)).size)
        cards.update(null)
        assertEquals(emptyList(), cards.ids())
        assertEquals(emptyList(), SystemFileSystem.list(Path(dir)).toList())
    }

    @Test fun cardsFromAnotherEmbedderAreNotSearched() = runTest {
        val cards = cards()
        cards.update(publish(pan))
        assertFalse(cards.ready("b".repeat(64)))
        assertEquals(emptyList(), cards.ids(embedder = "b".repeat(64)))
    }

    @Test fun aBookMissingFromTheCatalogIsSkippedUnlessInstalled() = runTest {
        val cards = cards()
        cards.update(publish(pan, alice))
        assertEquals(listOf("alice"), cards.ids(available = setOf("alice")))
        assertEquals(listOf("pan", "alice"), cards.ids(available = setOf("alice"), installed = setOf("pan")))
    }

    @Test fun oneRowAWorkAndThreeAtMost() = runTest {
        val cards = cards()
        cards.update(
            publish(
                Book("en", listOf(1f, 0f), qid = 1), Book("es", listOf(0.9f, 0.1f), qid = 1, lang = "es"),
                Book("b", listOf(0.8f, 0.6f)), Book("c", listOf(0.6f, 0.8f)), Book("d", listOf(0f, 1f)),
            ),
        )
        val all = setOf("en", "es", "b", "c", "d")
        assertEquals(listOf("en", "b", "c"), cards.ids(all))
        assertEquals(listOf("es", "b", "c"), cards.ids(all, langs = listOf("es", "en")))
        assertEquals(listOf("es", "b", "c"), cards.ids(all, installed = setOf("es")))
    }
}
