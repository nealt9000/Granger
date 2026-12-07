package app.granger.core.speech

/**
 * A readable thing: an article, a book, an answer. Sources are lazy; the player asks for more as the voice nears
 * the end of what it has. [key] is what the saved place and the rail know the source by (`pack:<id>/<path>`,
 * `book:<id>`, `text:<key>`).
 */
interface ReadSource {
    val key: String
    val title: String

    /**
     * Whether the player keeps this source once it's read: its place, Play again, the restore after a restart. False
     * for a spoken Ask reply, which belongs to its chat and ends there.
     */
    val remembered: Boolean get() = true

    /**
     * The text's language as a primary subtag ("es", "en"), from what the source already has (a pack's, a wiki's, a
     * book's metadata); null when it doesn't know, and then [TextLanguage.guess] tries its first sentences (Plan G24).
     * The player picks the voice from it ([VoiceForText]). Suspends because a book reads it from its file.
     */
    suspend fun language(): String? = null

    /** The section the address falls in (a chapter, a heading), for the notification; null when there is none. */
    suspend fun sectionTitle(at: ReadAddress): String? = null

    /** Up to [limit] utterances from [from] (inclusive), or from the start when null. Empty means the end. */
    suspend fun utterances(from: ReadAddress?, limit: Int): List<Utterance>

    /** Re-finds a saved address after the source was re-opened (articles by block id, then text); null when it is gone. */
    suspend fun locate(address: ReadAddress): ReadAddress? = address

    /**
     * The source's chapters in reading order (Plan U2): a book's contents, an article's sections. Empty for a source
     * without any (plain text), where the whole text is one.
     */
    suspend fun chapters(): List<ReadChapter> = emptyList()

    /** The first sentence of chapter [index] of [chapters]; null when it can't be found. */
    suspend fun chapterStart(index: Int): ReadAddress? = null

    /** The index in [chapters] of the chapter [at] falls in; null before the first one, or for a source without chapters. */
    suspend fun chapterAt(at: ReadAddress): Int? = null

    /** Reading order: below 0 when [a] comes before [b], 0 at the same sentence, above 0 after; null when it can't tell. */
    suspend fun compare(a: ReadAddress, b: ReadAddress): Int? = null
}

/** A chapter or a section as the Reader's Chapters sheet lists it; [depth] is its nesting in a book's contents. */
data class ReadChapter(val title: String, val depth: Int = 0)

/** What a source key names, for whoever has to reopen it (the reader, the player's restore, the rail). */
sealed interface ReadSourceKey {
    data class Article(val packId: String, val path: String) : ReadSourceKey
    data class Book(val bookId: String) : ReadSourceKey
    data class Text(val key: String) : ReadSourceKey

    companion object {
        fun article(packId: String, path: String) = "pack:$packId/$path"
        fun book(bookId: String) = "book:$bookId"

        fun parse(key: String): ReadSourceKey? = when {
            key.startsWith("pack:") -> {
                val slash = key.indexOf('/', 5)
                if (slash <= 5) null else Article(key.substring(5, slash), key.substring(slash + 1))
            }
            key.startsWith("book:") && key.length > 5 -> Book(key.substring(5))
            key.startsWith("text:") && key.length > 5 -> Text(key.substring(5))
            else -> null
        }
    }
}

/** Plain text as a source: Research answers (V2) and the spike's passages read through the player. */
class TextReadSource(
    override val key: String,
    override val title: String,
    text: String,
    override val remembered: Boolean = true,
    /** Plan G24: the text's language when the caller knows it (an Ask reply is in the app's); null to guess. */
    private val language: String? = null,
) : ReadSource {
    override suspend fun language(): String? = language

    private val all: List<Utterance> = Utterances.fromBlocks(
        text.split(Regex("\\n\\s*\\n")).mapIndexed { i, para -> Block(i.toString(), BlockKind.PARAGRAPH, para) }.filter { it.text.isNotBlank() },
    ) { blockId, n -> ReadAddress.Text(key, blockId.toInt(), n) }

    val size: Int get() = all.size

    override suspend fun utterances(from: ReadAddress?, limit: Int): List<Utterance> {
        val start = if (from == null) 0 else all.indexOfFirst { it.address == from }.takeIf { it >= 0 } ?: return emptyList()
        return all.subList(start, minOf(all.size, start + limit))
    }

    override suspend fun compare(a: ReadAddress, b: ReadAddress): Int? {
        val i = all.indexOfFirst { it.address == a }.takeIf { it >= 0 } ?: return null
        val j = all.indexOfFirst { it.address == b }.takeIf { it >= 0 } ?: return null
        return i.compareTo(j)
    }
}
