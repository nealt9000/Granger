package app.granger.study

/**
 * Checks a [BibleSpot] against the Bible actually installed. A person may hold an older edition whose chapters are in
 * other files (King James before 2026-12-26), and the reader goes to the last place read when an href isn't there.
 */
object BibleLocator {
    private val TAG = Regex("<[^>]*>")
    private const val CONTEXT = 30
    private val SPACE = Regex("[\\s\u00a0]+")

    private fun plain(html: String): String = html.substringAfter("<body", html).substringAfter('>')
        .replace(TAG, "").replace("&nbsp;", " ").replace("&#160;", " ").replace("&#xa0;", " ")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")

    /**
     * [spot] with the anchored heading's words to look for: the reader lands on text exactly, and on a bare anchor or
     * progression only roughly (a chapter heading ended up three quarters down the screen). Null without the anchor.
     */
    private fun headed(spot: BibleSpot, html: String): BibleSpot? {
        val id = html.indexOf("id=\"${spot.anchor}\"")
        if (id < 0) return null
        val start = html.indexOf('>', id) + 1
        val heading = plain("<body>" + html.substring(start, html.indexOf("</", start).coerceAtLeast(start)))
        val before = plain(html.substring(0, html.lastIndexOf('<', id)))
        return spot.copy(before = before.takeLast(CONTEXT), highlight = heading.take(CONTEXT * 2))
    }

    /** [spot] if [read] shows it is right, else where its words are among [files]; null if nowhere. */
    fun locate(spot: BibleSpot, files: List<String>, read: (String) -> String?): BibleSpot? {
        val words = spot.highlight.split(SPACE).filter { it.isNotEmpty() }
        val here = read(spot.file)
        if (words.isEmpty()) {
            if (here == null) return null
            if (spot.anchor.isEmpty()) return spot
            return headed(spot, here)
        }
        val pattern = Regex(words.joinToString("[\\s\u00a0]+") { Regex.escape(it) })
        if (here != null && (spot.anchor.isEmpty() || "id=\"${spot.anchor}\"" in here) && pattern.containsMatchIn(plain(here))) return spot
        // Nearest files first: a different edition moves a chapter by a file or two.
        val at = files.indexOf(spot.file).coerceAtLeast(0)
        for (i in files.indices.sortedBy { kotlin.math.abs(it - at) }) {
            val text = plain(read(files[i]) ?: continue)
            val found = pattern.find(text) ?: continue
            return BibleSpot(files[i], "", found.range.first.toDouble() / text.length, "", found.value)
        }
        return null
    }
}
