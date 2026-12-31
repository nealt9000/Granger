package app.granger.search

import app.granger.core.catalog.BookCardsEntry
import app.granger.core.catalog.BookEntry
import app.granger.core.catalog.Catalog
import app.granger.core.catalog.CatalogItem
import app.granger.core.catalog.CatalogSource
import app.granger.core.catalog.CatalogState
import app.granger.core.downloads.DownloadLive
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadSpec
import app.granger.core.downloads.Downloads
import app.granger.core.downloads.EnqueueResult
import app.granger.core.text.sha256
import app.granger.core.vectors.ChunkKey
import app.granger.core.vectors.VectorFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.readByteArray
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** GRA-226: what Search is given for a query, with nothing installed, and what Download queues. */
class BookCardFinderTest {
    private val model = "a".repeat(64)
    private val book = BookEntry(
        id = "pan", title = "Peter Pan", author = "J. M. Barrie", category = "Fiction", language = "en", sizeBytes = 500,
        sha256 = "0".repeat(64), urls = listOf("https://x/pan.epub"), releaseDate = "2026-01-01", license = "PD", collection = "c",
    )
    private val embedded = ArrayList<String>()
    private val queued = ArrayList<String>()

    private val downloads = object : Downloads {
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

    private val catalog = object : CatalogSource {
        override val state: StateFlow<CatalogState> = MutableStateFlow(CatalogState(catalog = Catalog(1, "2026-11-01T00:00:00Z", books = listOf(book))))
        override suspend fun load() = Unit
        override suspend fun refresh() = Unit
    }

    private fun hex(bytes: ByteArray) = sha256(bytes).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    private suspend fun finder(): BookCardFinder {
        val text = """{"books":{"pan":{"qid":null,"lang":"en","url":"https://w/pan","excerpt":"A boy who never grows up."}}}""".encodeToByteArray()
        val build = Path(SystemTemporaryDirectory, "build-${Random.nextLong()}")
        VectorFile.write(build.toString(), listOf(floatArrayOf(1f, 0f)), 2, listOf("0".repeat(16)), listOf(ChunkKey("pan", 0)), 1, model, hex(text))
        val vectors = SystemFileSystem.source(build).buffered().use { it.readByteArray() }
        SystemFileSystem.delete(build)
        val cards = BookCards(Path(SystemTemporaryDirectory, "cards-${Random.nextLong()}").toString(), fetch = { url, _ -> if (url.endsWith("v")) vectors else text })
        cards.update(BookCardsEntry(1, "https://c/v", hex(vectors), vectors.size.toLong(), "https://c/t", hex(text), text.size.toLong(), 1, model))
        return BookCardFinder(
            cards, catalog, flowOf(emptyList()), downloads, embed = { embedded += it; floatArrayOf(1f, 0f) },
            embedder = { model }, root = { "/root" }, wifiOnly = { false },
        )
    }

    @Test fun withNothingInstalledACueQueryFindsTheCatalogsBookAndDownloadQueuesIt() = runTest {
        val finder = finder()
        val card = finder.cards("book about a boy who never grows up").single()
        assertEquals(BookCard("pan", "Peter Pan", "J. M. Barrie", "A boy who never grows up.", "https://w/pan", bytes = 500), card)
        assertTrue(finder.keep(card))
        assertEquals(listOf("pan"), queued)
    }

    @Test fun aQueryWithoutACueIsNotEvenEmbedded() = runTest {
        assertEquals(emptyList(), finder().cards("boy who never grows up"))
        assertEquals(emptyList(), embedded)
    }

    @Test fun bestMatchesAndTheCardsShareOneEmbeddingButARepeatIsEmbeddedAgain() = runTest {
        var runs = 0
        val shared = SharedEmbedding { runs++; floatArrayOf(1f) }
        shared.of("q", SharedEmbedding.Asker.CARDS)
        shared.of("q", SharedEmbedding.Asker.BEST)
        assertEquals(1, runs)
        shared.of("q", SharedEmbedding.Asker.BEST)
        shared.of("q", SharedEmbedding.Asker.BEST)
        assertEquals(3, runs)
    }
}
