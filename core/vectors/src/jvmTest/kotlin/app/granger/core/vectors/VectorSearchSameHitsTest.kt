package app.granger.core.vectors

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.random.Random
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * GRA-061 made the search faster and may not change a single hit: against the search as it was ([SearchBefore]), the
 * same rows with the same score bits in the same order. Order among equal scores counts: an article in two packs scores
 * the same in both, and which comes first decides the pack Related opens it from.
 */
class VectorSearchSameHitsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val pool = Executors.newFixedThreadPool(4)

    @After fun stop() = pool.shutdown()

    @Test fun everyHitAndItsPlaceAreAsBefore() {
        var ties = 0
        for (seed in 0 until 12) {
            val rng = Random(seed)
            // Few distinct vectors over many rows, so equal scores are everywhere: in a list, across lists and across files.
            val kinds = List(if (seed % 3 == 0) 40 else 2_000) { FloatArray(16) { rng.nextInt(-3, 4) + 0.5f } }
            fun rows(n: Int) = List(n) { kinds[rng.nextInt(kinds.size)] }
            val files = List(3) { open(TestGvec.writeLists(tmp.newFile(), List(rng.nextInt(1, 90)) { rows(rng.nextInt(1, 400)) }), rng) } +
                List(3) { open(TestGvec.write(tmp.newFile(), rows(rng.nextInt(1, 6_000))), rng) }
            for (k in listOf(1, 7, 64, 128, 1_000)) for (probes in listOf(null, 1, 20, 1024)) {
                val q = FloatArray(16) { rng.nextFloat() - 0.5f }
                val before = SearchBefore.top(q, files, k, probes)
                val now = VectorSearch.top(q, files, k, pool, probes)
                assertThat(now.map(::exact)).isEqualTo(before.map(::exact))
                ties += before.zipWithNext().count { (a, b) -> a.score == b.score }
            }
        }
        assertThat(ties).isGreaterThan(1_000) // or this proved nothing about ties
    }

    /** A range longer than a task's 65,536 rows, and fewer rows than were asked for. */
    @Test fun aLongFileAndAShortOneAreAsBefore() {
        val rng = Random(5)
        val some = List(500) { FloatArray(8) { rng.nextFloat() - 0.5f } }
        val long = open(TestGvec.write(tmp.newFile(), List(70_000) { some[rng.nextInt(some.size)] }), rng)
        val short = open(TestGvec.write(tmp.newFile(), some.take(3)), rng)
        for (files in listOf(listOf(long, short), listOf(short))) {
            val q = FloatArray(8) { rng.nextFloat() - 0.5f }
            assertThat(VectorSearch.top(q, files, 128, pool, 1024).map(::exact)).isEqualTo(SearchBefore.top(q, files, 128, 1024).map(::exact))
        }
    }

    private fun exact(hit: VectorHit) = Triple(hit.file.file.name, hit.row, hit.score.toRawBits())

    /** Opens [file] with a few rows' scales turned NaN or infinite, as empty chunks were written once. */
    private fun open(file: File, rng: Random): VectorFile {
        val header = VectorFile.open(file)!!.use { it.header }
        RandomAccessFile(file, "rw").use { raf ->
            repeat(header.count / 100) {
                raf.seek(128L + header.count.toLong() * header.dims + 4L * rng.nextInt(header.count))
                val scale = if (it % 2 == 0) Float.NaN else Float.POSITIVE_INFINITY
                raf.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(scale).array())
            }
        }
        return VectorFile.open(file)!!
    }
}

/** `VectorSearch.top` as it was before GRA-061, one task after the other. Not to be improved: it is the reference. */
private object SearchBefore {
    private const val BLOCK = 4096
    private const val RANGE = 65536
    private const val LISTS_PER_TASK = 64

    fun top(query: FloatArray, files: List<VectorFile>, k: Int, probes: Int?): List<VectorHit> {
        val dims = files.first().header.dims
        val (q, qScale) = VectorSearch.quantize(query, dims)
        val ranges = if (probes == null || files.none { it.listCount > 0 }) {
            files.flatMap { f -> (0 until f.header.count step RANGE).map { from -> Triple(f, from, minOf(f.header.count, from + RANGE)) } }
        } else {
            nearestLists(files, q, qScale, probes) + files.filter { it.listCount == 0 }
                .flatMap { f -> (0 until f.header.count step RANGE).map { from -> Triple(f, from, minOf(f.header.count, from + RANGE)) } }
        }
        val parts = ranges.groupBy { it.first }.flatMap { (f, rs) ->
            rs.chunked(LISTS_PER_TASK).map { batch -> batch.flatMap { (_, from, until) -> scan(f, from, until, q, qScale, k) } }
        }
        val best = OldTopK<VectorHit>(k) { it.score }
        for (part in parts) for (hit in part) best.offer(hit)
        return best.sortedBest()
    }

    private fun nearestLists(files: List<VectorFile>, q: ByteArray, qScale: Float, probes: Int): List<Triple<VectorFile, Int, Int>> {
        val dims = q.size
        val best = OldTopK<Pair<Float, Pair<VectorFile, Int>>>(probes) { it.first }
        for (f in files) {
            val n = f.listCount
            if (n == 0) continue
            val cents = ByteArray(n * dims)
            f.copyCentroids(cents)
            for (list in 0 until n) {
                var dot = 0
                val base = list * dims
                for (i in 0 until dims) dot += cents[base + i] * q[i]
                val score = dot * f.centroidScale(list) * qScale
                if (score.isNaN()) continue
                if (best.wants(score)) best.offer(score to (f to list))
            }
        }
        return best.items().map { (_, fl) -> Triple(fl.first, fl.first.listStart(fl.second), fl.first.listStart(fl.second + 1)) }
            .filter { it.second < it.third }
    }

    private fun scan(file: VectorFile, from: Int, until: Int, q: ByteArray, qScale: Float, k: Int): List<VectorHit> {
        val dims = q.size
        val block = ByteArray(BLOCK * dims)
        val best = OldTopK<VectorHit>(k) { it.score }
        var row = from
        while (row < until) {
            val n = minOf(BLOCK, until - row)
            file.copyRows(row, n, block)
            for (r in 0 until n) {
                var dot = 0
                val base = r * dims
                for (i in 0 until dims) dot += block[base + i] * q[i]
                val score = dot * file.scale(row + r) * qScale
                // An empty chunk's all-zero vector was written with a NaN scale (wikipedia_en_mathematics, 31 rows): a NaN
                // compares as the largest score and would hold a slot. Plan SQ found it; such rows are skipped.
                if (score.isNaN() || score.isInfinite()) continue
                if (best.wants(score)) best.offer(VectorHit(file, row + r, score))
            }
            row += n
        }
        return best.items()
    }
}

private class OldTopK<T>(private val k: Int, private val score: (T) -> Float) {
    private val heap = ArrayList<T>(k + 1)

    fun wants(s: Float) = heap.size < k || s > score(heap[0])

    fun offer(item: T) {
        if (k <= 0) return
        if (heap.size < k) {
            heap.add(item); up(heap.size - 1)
        } else if (score(item) > score(heap[0])) {
            heap[0] = item; down(0)
        }
    }

    fun items(): List<T> = heap.toList()
    fun sortedBest(): List<T> = heap.sortedByDescending(score)

    private fun up(i0: Int) {
        var i = i0
        while (i > 0) {
            val p = (i - 1) / 2
            if (score(heap[p]) <= score(heap[i])) return
            swap(i, p); i = p
        }
    }

    private fun down(i0: Int) {
        var i = i0
        while (true) {
            val l = 2 * i + 1
            val r = l + 1
            var m = i
            if (l < heap.size && score(heap[l]) < score(heap[m])) m = l
            if (r < heap.size && score(heap[r]) < score(heap[m])) m = r
            if (m == i) return
            swap(i, m); i = m
        }
    }

    private fun swap(a: Int, b: Int) { val t = heap[a]; heap[a] = heap[b]; heap[b] = t }
}
