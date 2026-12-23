package app.granger.core.research

/**
 * What a passage earns for holding the question's words side by side, as they were asked (GRA-204). Keywords are matched
 * one by one, so "burns first aid" ranked the poet Robert Burns, and an article on foreign aid, above "First aid": each
 * holds two of the three words somewhere, and only "First aid" holds two of them together.
 *
 * [MAX] is shared over the question's pairs of neighbouring content words (three letters or more, no stopwords), each
 * paid once when the pair stands together, with only spaces or hyphens between, in the passage's heading, text or title.
 *
 * Search's Best matches add it to [LexicalScore] for passages with no dense twin only: a cosine already reads phrases,
 * and paying the bonus on top of one cost articles on the tuning questions (hybrid @5 71 → 68 of 126; without, 71).
 * Offline on dev-base-1 with [Keywords.extract]'s keywords: hybrid @5 96 → 97, @10 112 → 113 of 148; keywords alone
 * @5 33 → 34. Ask doesn't use it.
 */
object PhraseBonus {
    const val MAX = 0.2

    /** The bonus of each passage for [question], 0 to [MAX]; [languages] as in [LexicalScore.scorer]. */
    fun scorer(question: String, languages: List<ResearchLanguage> = Keywords.ENGLISH): (Passage) -> Double {
        val foldVowels = ResearchLanguage.foldsVowels(languages)
        val pairs = Keywords.words(question).map { it.lowercase() }
            .zipWithNext()
            .filter { (a, b) -> counts(a, languages) && counts(b, languages) }
            .map { (a, b) -> if (foldVowels) ResearchLanguage.foldVowels(a) to ResearchLanguage.foldVowels(b) else a to b }
            .distinct()
        if (pairs.isEmpty()) return { 0.0 }
        // A space and a hyphen are the separators: the text's own runs of either are read as one space.
        val patterns = pairs.map { (a, b) -> WholeWord("$a $b") }
        return { passage ->
            val all = "${passage.sourceTitle}\n${passage.heading}\n${passage.text}"
            val text = oneSpaced(if (foldVowels) ResearchLanguage.foldVowels(all) else all)
            val folded = WholeWord.fold(text)
            MAX * patterns.count { it.containsMatchIn(text, folded) } / patterns.size
        }
    }

    private fun counts(word: String, languages: List<ResearchLanguage>) =
        word.length > 2 && !Keywords.isStopword(word, languages)

    /** [text] with each run of spaces and hyphens as one space; a line's end stays one, so a title doesn't run into its text. */
    private fun oneSpaced(text: String): String = buildString(text.length) {
        for (c in text) {
            when {
                c == '\n' -> append('\n')
                c == '-' || c == '\u2010' || c == '\u2011' || c.isWhitespace() -> if (isEmpty() || last() != ' ') append(' ')
                else -> append(c)
            }
        }
    }
}
