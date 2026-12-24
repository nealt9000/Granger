package app.granger.core.speech

/**
 * Cuts a long sentence into pieces a Piper voice can make one at a time. ONNX Runtime keeps working memory sized for
 * the longest text it has been handed, so one very long sentence costs hundreds of megabytes for as long as the voice
 * is open (GRA-022: about 1500 MiB peak on the Mac with 1,000-character sentences, 610 MiB with them cut at 200).
 *
 * It cuts what the engine is handed (after [SpokenWords], [SpokenText] and [Pronunciations]), never the utterance, so
 * the readers' highlight offsets are untouched: a sentence's pieces are still one utterance.
 */
object TextPieces {
    /** The most characters a piece holds. */
    const val MAX_CHARS = 200

    /** A comma nearer the start than this, or a cut leaving less than this behind, isn't taken. */
    const val MIN_CHARS = 40

    /** What a piece ends on, which says how long the voice rests before the next: see [PieceAudio]. */
    enum class Cut { CLAUSE, WORD, END }

    /** `text` is the input from [start] to [end]; only the whitespace between pieces is left out. */
    data class Piece(val text: String, val start: Int, val end: Int, val cut: Cut)

    /**
     * [text] in pieces of at most [max] characters: cut after a comma, semicolon, colon or dash where one falls in
     * reach, else between words. A comma inside a number ("1,000") is never a cut, nor is the space in "10 000" or "12 - 15".
     */
    fun split(text: String, max: Int = MAX_CHARS, min: Int = MIN_CHARS): List<Piece> {
        require(max > 0 && min in 0..max / 2)
        val out = ArrayList<Piece>()
        var start = skipSpaces(text, 0)
        var last = text.length
        while (last > start && text[last - 1].isWhitespace()) last--
        while (last - start > max) {
            // Not so far along that only a scrap is left over.
            val furthest = minOf(start + max, last - min)
            val clause = lastCut(furthest, start + min) { clauseEndsAt(text, it) }
            val word = clause ?: lastCut(furthest, start + min) { wordEndsAt(text, it) }
                ?: lastCut(start + max, start + 1) { wordEndsAt(text, it) }
            val end = word ?: hardCut(text, start, start + max)
            var e = end
            while (e > start && text[e - 1].isWhitespace()) e--
            out += Piece(text.substring(start, e), start, e, if (clause != null) Cut.CLAUSE else Cut.WORD)
            start = skipSpaces(text, end)
        }
        if (start < last) out += Piece(text.substring(start, last), start, last, Cut.END)
        return out
    }

    private inline fun lastCut(from: Int, downTo: Int, ends: (Int) -> Boolean): Int? {
        for (i in from downTo downTo) if (ends(i)) return i
        return null
    }

    private fun skipSpaces(s: String, from: Int): Int {
        var i = from
        while (i < s.length && s[i].isWhitespace()) i++
        return i
    }

    /** Whether a clause ends just before index [e]. */
    private fun clauseEndsAt(s: String, e: Int): Boolean {
        val spaceNext = s[e].isWhitespace()
        return when (s[e - 1]) {
            ',', ';', ':' -> spaceNext
            '，', '；', '：', '、', '。' -> true
            '—' -> !insideNumber(s, e)
            '–', '-' -> spaceNext && e >= 2 && s[e - 2].isWhitespace() && !insideNumber(s, e)
            else -> false
        }
    }

    /** Whether a word ends just before index [e] and the space there isn't inside "10 000" or "12 - 15". */
    private fun wordEndsAt(s: String, e: Int): Boolean {
        if (!s[e].isWhitespace() || s[e - 1].isWhitespace()) return false
        var next = skipSpaces(s, e)
        if (s[e - 1] in DASHES) return !insideNumber(s, e)
        if (!s[e - 1].isDigit()) return true
        if (s.getOrNull(next)?.let { it in DASHES } == true) next = skipSpaces(s, next + 1)
        return s.getOrNull(next)?.isDigit() != true
    }

    private const val DASHES = "-–—"

    /** Whether the nearest non-space characters around the mark ending at [e] are both digits. */
    private fun insideNumber(s: String, e: Int): Boolean {
        var before = e - 2
        while (before >= 0 && s[before].isWhitespace()) before--
        return s.getOrNull(before)?.isDigit() == true && s.getOrNull(skipSpaces(s, e))?.isDigit() == true
    }

    /** No space in reach (a web address, unspaced script): cut at [at], backing out of a number or a surrogate pair. */
    private fun hardCut(s: String, start: Int, at: Int): Int {
        var e = at
        while (e > start + 1 && s[e - 1].isPartOfNumber() && s[e].isPartOfNumber()) e--
        if (e == start + 1) e = at
        if (e > start + 1 && s[e - 1].isHighSurrogate()) e--
        return e
    }

    private fun Char.isPartOfNumber() = isDigit() || this == ',' || this == '.'
}
