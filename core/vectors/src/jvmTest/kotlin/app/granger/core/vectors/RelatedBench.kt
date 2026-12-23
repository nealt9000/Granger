package app.granger.core.vectors

import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

/**
 * What a topic page's Related reads (`RelatedFinder`), timed step by step over a folder of real `.gvec` files: the ten
 * articles of Plan LL2's spike, each with its key scan, then the articles' and the books' searches at once on four
 * threads. A plain `main`, so the same classes also run under ART (`d8`, then `dalvikvm` in an emulator).
 * With a second argument, writes every hit there (file, row, score bits), to compare two versions of the search.
 */
object RelatedBench {
    private val ARTICLES = listOf(
        "London", "Napoleon", "Photosynthesis", "Jane_Austen", "Don_Quixote", "Zaragoza", "Insulin", "Byzantine_Empire", "Jazz", "Volcano",
    )

    @JvmStatic fun main(args: Array<String>) {
        val passes = args.getOrNull(2)?.toInt() ?: 5
        var t = System.nanoTime()
        fun lap(): Double = System.nanoTime().let { now -> ((now - t) / 1e6).also { t = now } }
        val all = File(args[0]).listFiles { f -> f.name.endsWith(".gvec") }.orEmpty().sortedBy { it.name }.mapNotNull { VectorFile.open(it) }
        println("bench: opened ${all.size} files in %.0f ms".format(lap()))
        val spanish = { f: VectorFile -> "_es_" in f.file.name || f.file.name.startsWith("gc-es-") }
        val book = { f: VectorFile -> f.file.name.startsWith("gc-") }
        val pool = Executors.newFixedThreadPool(4)
        val out = StringBuilder()
        val totals = ArrayList<Double>()
        for (pass in 0 until passes) for (path in ARTICLES) {
            val es = path == "Zaragoza"
            val home = all.first { it.file.name.startsWith(if (es) "wikipedia_es_top" else "wikipedia_en_top") }
            val same = all.filter { spanish(it) == es }
            t = System.nanoTime()
            val start = t
            val rows = home.rowsOf(path)
            val keys = lap()
            val sum = FloatArray(home.header.dims)
            val row = ByteArray(sum.size)
            for (r in rows) { home.copyRow(r, row); for (i in sum.indices) sum[i] += row[i] * home.scale(r) }
            for (i in sum.indices) sum[i] /= rows.size
            t = System.nanoTime()
            val (articles, books) = runBlocking(Dispatchers.IO) {
                val b = async { VectorSearch.top(sum, same.filter(book), 64, pool, 1024) }
                val a = VectorSearch.top(sum, same.filterNot(book), 128, pool, 1024)
                a to b.await()
            }
            val search = lap()
            val total = (System.nanoTime() - start) / 1e6
            if (pass > 0) totals += total
            println("bench: pass $pass $path: total %.0f ms (keys %.0f, search %.0f)".format(total, keys, search))
            if (pass == 0) (articles + books).forEach { out.append("$path\t${it.file.file.name}\t${it.row}\t${it.score.toRawBits()}\n") }
        }
        totals.sort()
        if (totals.isNotEmpty()) println("bench: warm median %.0f ms, min %.0f, max %.0f over ${totals.size}".format(totals[totals.size / 2], totals.first(), totals.last()))
        args.getOrNull(1)?.let { File(it).writeText(out.toString()) }
        pool.shutdown()
    }
}
