package app.granger.core.library

import app.granger.core.research.Keywords
import app.granger.core.research.ResearchLanguage

/**
 * Which books a question names (GRA-090). A book is named by
 *  - every content word of its title, when there are two or more ("prisoner of zenda") or the one is rare ("dracula");
 *  - a rare word of its title ("jekyll", "gita" for the Bhagavad Gita);
 *  - its author's full name, or their last name when that is rare ("adam smith", "dickens"; not "smith").
 *
 * A word is rare when the other books hardly use it, so "nature" or "London" in a question names nothing by itself.
 * Public for its tests, which live in core:library.
 */
object BookNames {
    private class Names(val id: String, val title: List<String>, val authors: List<List<String>>) {
        val words = (title + authors.flatten()).toSet()
    }

    /**
     * @param generic title words that name no book ("complete", "works"), folded;
     * @param rare whether a word is rare in the books other than those given, whose title or author holds it.
     */
    suspend fun named(
        query: String, books: List<Book>, languages: List<ResearchLanguage>, generic: Set<String>,
        rare: suspend (word: String, except: Set<String>) -> Boolean,
    ): Set<String> {
        val asked = words(query)
        val wanted = asked.flatMap(Keywords::alternatives).toSet()
        val content = { w: String -> w.length >= MIN_LETTERS && w !in generic && !Keywords.isStopword(w, languages) }
        val shelf = books.map { b ->
            Names(b.id, words(mainTitle(b.title)).filter(content).distinct(), b.author.split(AUTHORS).map(::words).filter { it.isNotEmpty() })
        }
        val judged = HashMap<String, Boolean>()
        // Asked only for words both in the question and in a name, once each.
        suspend fun isRare(word: String): Boolean = judged[word]
            ?: rare(word, shelf.filter { word in it.words }.map { it.id }.toSet()).also { judged[word] = it }

        val out = LinkedHashSet<String>()
        for (book in shelf) {
            val hit = book.title.filter { it in wanted }
            val whole = hit.size >= 2 && hit.size == book.title.size
            if (whole || book.authors.any { it.size >= 2 && it.runsIn(asked) } || hit.any { isRare(it) } ||
                book.authors.any { a -> a.last().let { it in wanted && content(it) && it !in NO_AUTHOR && isRare(it) } }
            ) out += book.id
        }
        return out
    }

    /** A title without its bracketed notes, subtitle and volume: "Metamorphoses, Books VIII-XV" is "Metamorphoses". */
    private fun mainTitle(title: String): String =
        title.replace(BRACKETS, " ").let { t -> t.split(SUBTITLE, limit = 2).first().ifBlank { t } }

    private fun words(text: String): List<String> = Keywords.words(ResearchLanguage.fold(text).replace(POSSESSIVE, ""))

    private fun List<String>.runsIn(all: List<String>): Boolean = all.windowed(size).any { it == this }

    private const val MIN_LETTERS = 3
    private val BRACKETS = Regex("""\([^)]*\)|\[[^\]]*\]""")
    private val SUBTITLE = Regex("""[:;]|, (?:Volumes?|Books?|Parts?|or)\b""", RegexOption.IGNORE_CASE)
    private val AUTHORS = Regex("""[,;&]|\s(?:and|y)\s""")
    private val POSSESSIVE = Regex("""'s(?![\p{L}\p{N}])""")
    private val NO_AUTHOR = setOf("anonymous", "unknown", "various")
}
