package app.granger.ebook

import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * Where a file's anchors fall among its elements, all from one parse. Opening Readium's iterator at an anchor parses the
 * whole file and names every element in it, so asking it once per contents entry made the first Listen in a one-file
 * book take a minute (GRA-173: 65 s for 60 chapters in 1.2 MB, on a Mac).
 */
internal object AnchorStarts {
    /**
     * For each of [ids], the index in [selectors] of the first element at or after the anchored one. [selectors] are the
     * file's readable elements in order, each by the CSS selector Readium gave it, which is jsoup's own
     * ([Element.cssSelector]), so the same element is found by the same name here. An id the file doesn't have is its
     * top, 0, as it is for Readium; one with nothing readable after it is left out.
     *
     * Project Gutenberg's own anchors are mostly inline (`<h2><a id="chap01"></a>CHAPTER I</h2>`). Readium takes only a
     * block to start at and answers those with the file's top; here one is the paragraph or heading it's in.
     */
    fun of(html: String, ids: Collection<String>, selectors: List<String?>): Map<String, Int> {
        if (selectors.isEmpty()) return emptyMap()
        val indexOf = HashMap<String, Int>()
        selectors.forEachIndexed { i, selector -> if (selector != null) indexOf.getOrPut(selector) { i } }
        val body = Jsoup.parse(html).body()
        val all = body.allElements
        val anchors = HashMap<String, Int>()
        all.forEachIndexed { i, e -> if (e.id().isNotEmpty()) anchors.getOrPut(e.id()) { i } }
        val out = HashMap<String, Int>()
        for (id in ids) {
            val at = anchors[id]
            if (at == null) { out[id] = 0; continue }
            val from = all[at].holder()?.let { holder -> (at downTo 0).first { all[it] === holder } } ?: at
            val start = (from until all.size).firstOrNull { all[it].isBlock && indexOf[all[it].cssSelector()] != null } ?: continue
            // The block's own words can come after a block inside it (`<div><p>…</p>words</div>`): the earliest counts.
            out[id] = all[start].select("*").filter { it.isBlock }.mapNotNull { indexOf[it.cssSelector()] }.min()
        }
        return out
    }

    /** The paragraph or heading an inline anchor is in; null for a block, or an anchor standing between blocks. */
    private fun Element.holder(): Element? {
        if (isBlock) return null
        val block = parents().firstOrNull { it.isBlock } ?: return null
        return block.takeIf { b -> b.select("*").none { it !== b && it.isBlock } }
    }
}
