package app.granger.core.vectors

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One search result: a row of [file], scored as the int8 dot product times both scales (≈ cosine). */
data class VectorHit(val file: VectorFile, val row: Int, val score: Float)

/**
 * Int8 search over vector files, as `tools/vectors/gvec.py`'s `int8_scores` computes it: brute force ([top]), or, with
 * [probes] (Plan SQ Task 2.2), only the lists of version 2 files whose centroids are nearest the query, across every
 * file at once, plus every version 1 file whole. Offline (`tools/vectors/ivf_spike.py`) 1,024 lists of 250 rows kept
 * 96% of brute force's top 24 reading 6% of the eval library's rows.
 *
 * Common to Android and iOS (Plan I1): tasks are coroutines on a [CoroutineDispatcher]; the JVM keeps the blocking
 * `ExecutorService` form (`VectorFiles.kt`).
 */
object VectorSearch {
    private const val BLOCK = 256 // rows copied out at a time: 64 KB at 256 dims, which stays in the cache
    private const val RANGE = 65536 // rows per task
    private const val LISTS_PER_TASK = 64

    /** The query truncated to [dims], renormalized and quantized: (int8 values, scale). */
    fun quantize(query: FloatArray, dims: Int): Pair<ByteArray, Float> {
        require(query.size >= dims) { "query has ${query.size} dims, files have $dims" }
        var norm = 0.0
        for (i in 0 until dims) norm += query[i] * query[i]
        val n = max(sqrt(norm), 1e-12).toFloat()
        var maxAbs = 0f
        for (i in 0 until dims) maxAbs = max(maxAbs, abs(query[i] / n))
        val scale = max(maxAbs, 1e-12f) / 127f
        return ByteArray(dims) { (query[it] / n / scale).roundToInt().coerceIn(-127, 127).toByte() } to scale
    }

    /**
     * The [k] best rows over [files] (all of one dims), best first. Each file is split into ranges run on [dispatcher].
     * With [probes], a version 2 file contributes only its lists among the [probes] nearest centroids over all files.
     */
    suspend fun top(query: FloatArray, files: List<VectorFile>, k: Int, dispatcher: CoroutineDispatcher, probes: Int? = null): List<VectorHit> {
        if (files.isEmpty() || k <= 0) return emptyList()
        val dims = files.first().header.dims
        require(files.all { it.header.dims == dims }) { "vector files differ in dims" }
        val (q, qScale) = quantize(query, dims)
        val ranges = if (probes == null || files.none { it.listCount > 0 }) {
            files.flatMap { f -> (0 until f.header.count step RANGE).map { from -> Triple(f, from, minOf(f.header.count, from + RANGE)) } }
        } else {
            nearestLists(files, q, qScale, probes) + files.filter { it.listCount == 0 }
                .flatMap { f -> (0 until f.header.count step RANGE).map { from -> Triple(f, from, minOf(f.header.count, from + RANGE)) } }
        }
        // A task per range of a file; the lists, being short, are batched a file's worth at a time.
        val tasks = ranges.groupBy { it.first }.flatMap { (f, rs) -> rs.chunked(LISTS_PER_TASK).map { f to it } }
        val parts = coroutineScope { tasks.map { (f, batch) -> async(dispatcher) { scan(f, batch, q, qScale, k) } }.awaitAll() }
        val best = TopK(k)
        for ((task, part) in parts.withIndex()) {
            for (i in 0 until part.size) if (best.wants(part.scores[i])) best.offer(part.scores[i], tag(task, part.rows[i]))
        }
        return best.sortedBest().map { (score, tag) -> VectorHit(tasks[high(tag)].first, low(tag), score) }
    }

    /** The row ranges of the [probes] lists, over every version 2 file, whose centroids score best against the query. */
    private fun nearestLists(files: List<VectorFile>, q: ByteArray, qScale: Float, probes: Int): List<Triple<VectorFile, Int, Int>> {
        val dims = q.size
        val best = TopK(probes)
        for ((at, f) in files.withIndex()) {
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
                if (best.wants(score)) best.offer(score, tag(at, list))
            }
        }
        return best.tags().map { t -> files[high(t)].let { f -> Triple(f, f.listStart(low(t)), f.listStart(low(t) + 1)) } }
            .filter { it.second < it.third }
    }

    /** Two ints in the one long a [TopK] item carries: which file or task, and the list or row in it. */
    private fun tag(high: Int, low: Int): Long = (high.toLong() shl 32) or low.toLong()
    private fun high(tag: Long): Int = (tag ushr 32).toInt()
    private fun low(tag: Long): Int = tag.toInt()

    /** Rows and their scores, as plain arrays: one Related passes over 150,000 of them between its tasks. */
    private class Rows(val rows: IntArray, val scores: FloatArray, val size: Int)

    /**
     * Each of [ranges]' own [k] best rows, one range after the other. One block serves them all: a block per range was a
     * megabyte each, over two thousand of them for one Related, and Android spent the search collecting them (GRA-061).
     */
    private fun scan(file: VectorFile, ranges: List<Triple<VectorFile, Int, Int>>, q: ByteArray, qScale: Float, k: Int): Rows {
        val dims = q.size
        val block = ByteArray(minOf(BLOCK, ranges.maxOf { it.third - it.second }) * dims)
        val room = ranges.sumOf { minOf(k, it.third - it.second) }
        val rows = IntArray(room)
        val scores = FloatArray(room)
        var size = 0
        val best = TopK(minOf(k, ranges.maxOf { it.third - it.second }))
        for ((_, from, until) in ranges) {
            best.clear()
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
                    if (best.wants(score)) best.offer(score, (row + r).toLong())
                }
                row += n
            }
            for (i in 0 until best.size) {
                rows[size] = best.tag(i).toInt()
                scores[size++] = best.score(i)
            }
        }
        return Rows(rows, scores, size)
    }
}

/**
 * Keeps the [k] highest scores, each with a tag saying what it belongs to: a binary min-heap in two plain arrays (common
 * code has no `PriorityQueue`), since a heap of objects cost more than the vector arithmetic it ranks (GRA-061).
 * Which of several equal scores stay, and their order, follows from the order of the offers, so callers offer in a fixed one.
 */
internal class TopK(private val k: Int) {
    private val scores = FloatArray(k)
    private val tags = LongArray(k)
    var size = 0
        private set

    fun wants(s: Float) = size < k || s > scores[0]

    fun offer(score: Float, tag: Long) {
        if (k <= 0) return
        if (size < k) {
            up(size++, score, tag)
        } else if (score > scores[0]) {
            down(score, tag)
        }
    }

    fun clear() { size = 0 }
    fun score(i: Int): Float = scores[i]
    fun tag(i: Int): Long = tags[i]
    fun tags(): List<Long> = tags.take(size)
    fun sortedBest(): List<Pair<Float, Long>> = List(size) { scores[it] to tags[it] }.sortedByDescending { it.first }

    /** Puts an item in at the free slot [at], or above it. */
    private fun up(at: Int, score: Float, tag: Long) {
        var i = at
        while (i > 0) {
            val p = (i - 1) / 2
            if (scores[p] <= score) break
            scores[i] = scores[p]; tags[i] = tags[p]
            i = p
        }
        scores[i] = score; tags[i] = tag
    }

    /** Puts an item in the lowest one's place, or below it. */
    private fun down(score: Float, tag: Long) {
        var i = 0
        while (true) {
            val l = 2 * i + 1
            val r = l + 1
            var m = i
            var least = score
            if (l < size && scores[l] < least) { m = l; least = scores[l] }
            if (r < size && scores[r] < least) m = r
            if (m == i) break
            scores[i] = scores[m]; tags[i] = tags[m]
            i = m
        }
        scores[i] = score; tags[i] = tag
    }
}
