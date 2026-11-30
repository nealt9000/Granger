package app.granger.core.research

/**
 * [word] as a whole word, ignoring case: no letter or number right before or after it. The same answers as
 * `Regex("(?<![\\p{L}\\p{N}])${Regex.escape(word)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)` on the JVM, where
 * Android's scores were tuned, but hand-written: on Kotlin/Native that regex's look-behind and Unicode classes ground
 * through a search's passages for hours on the iPhone's main thread (Plan I8 G4).
 *
 * The regex's rules, kept exactly: a word's character matches a text character when it equals the text character or
 * its fold (upper case, then lower); a word of one caseless character matches only itself; the boundaries are Unicode
 * letters (`\p{L}`) and numbers (`\p{N}`). Anything a character at a time can't settle (a word with a surrogate pair,
 * or a supplementary character right after a match) goes to that regex.
 */
class WholeWord(val word: String) {
    private val folded = CharArray(word.length) { fold(word[it]) }

    /** A one-character word with no case (a digit, "ß") matches only itself, as the regex's single character does. */
    private val exact = word.length == 1 && word[0].uppercaseChar().let { it == it.lowercaseChar() }

    private val regex by lazy { Regex("(?<![\\p{L}\\p{N}])${Regex.escape(word)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE) }
    private val byRegex = word.isEmpty() || word.any(Char::isSurrogate)

    /** Whether [text] holds the word; [foldedText] is [fold] of [text], when already made for several words. */
    fun containsMatchIn(text: String, foldedText: CharArray = fold(text)): Boolean {
        if (byRegex) return regex.containsMatchIn(text)
        val m = folded.size
        val last = text.length - m
        var i = 0
        while (i <= last) {
            if (matchesAt(text, foldedText, i) && !isWordChar(text, i - 1)) {
                val end = i + m
                if (end < text.length && text[end].isHighSurrogate() && end + 1 < text.length && text[end + 1].isLowSurrogate()) {
                    return regex.containsMatchIn(text)
                }
                if (!isWordChar(text, end)) return true
            }
            i++
        }
        return false
    }

    private fun matchesAt(text: String, foldedText: CharArray, at: Int): Boolean {
        if (exact) return text[at] == word[0]
        for (j in folded.indices) {
            val f = folded[j]
            if (f != text[at + j] && f != foldedText[at + j]) return false
        }
        return true
    }

    companion object {
        /** A character's fold, as the regex compares them: upper case, then lower. */
        fun fold(c: Char): Char = c.uppercaseChar().lowercaseChar()

        /** [text]'s characters, each folded: made once per text for all its words. */
        fun fold(text: String): CharArray = CharArray(text.length) { fold(text[it]) }

        /** A letter or number at [at] (`[\p{L}\p{N}]`); false off either end. */
        private fun isWordChar(text: String, at: Int): Boolean {
            if (at < 0 || at >= text.length) return false
            val c = text[at]
            return c.isLetter() || when (c.category) {
                CharCategory.DECIMAL_DIGIT_NUMBER, CharCategory.LETTER_NUMBER, CharCategory.OTHER_NUMBER -> true
                else -> false
            }
        }
    }
}
