package app.granger.core.speech

import kotlinx.coroutines.withTimeoutOrNull

/**
 * A text's language for the voice (Plan G24): what the source says ([ReadSource.language]), else a guess from its first
 * sentences. Languages are primary subtags ("es", "en"); null means not known, and then the chosen voice reads.
 */
object TextLanguage {
    /** Spanish (Plan L0): the one other language Granger has, so the one the guess and Settings › Voice know. */
    const val SPANISH = "es"
    const val ENGLISH = "en"

    /** About this many words are looked at; the guess answers from the start of the text, never per sentence (call 1). */
    const val GUESS_WORDS = 60

    /**
     * [tag]'s primary subtag, lower-cased: "en-US" → "en", "es_419" → "es", and the two three-letter codes the guess
     * knows ("spa", "eng"); null for a blank tag. Sources normalise the rest themselves (core/catalog's `Languages`).
     */
    fun primary(tag: String?): String? {
        val p = tag?.trim()?.substringBefore('-')?.substringBefore('_')?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return when (p) {
            "spa" -> SPANISH
            "eng" -> ENGLISH
            else -> p
        }
    }

    /**
     * Spanish or English by their commonest short words, or null when neither clearly wins (call 3: only when the
     * source doesn't say). Words in both languages ("a", "no", "he", "son") aren't counted. One side wins with at least
     * [MIN_HITS] hits and twice the other's.
     */
    fun guess(text: String): String? {
        val words = WORD.findAll(text.lowercase()).take(GUESS_WORDS).map { it.value }.toList()
        val es = words.count { it in SPANISH_WORDS }
        val en = words.count { it in ENGLISH_WORDS }
        return when {
            es >= MIN_HITS && es >= 2 * en -> SPANISH
            en >= MIN_HITS && en >= 2 * es -> ENGLISH
            else -> null
        }
    }

    /**
     * [source]'s language: its own when it knows ([ReadSource.language]), else [guess] over its first sentences from
     * [from] (its start when null). A source still being written (an Ask reply) isn't waited for longer than
     * [waitMs]; then the answer is null.
     */
    suspend fun of(source: ReadSource, from: ReadAddress? = null, waitMs: Long = 500): String? {
        runCatching { source.language() }.getOrNull()?.let { primary(it) }?.let { return it }
        val text = withTimeoutOrNull(waitMs) {
            val list = runCatching { source.utterances(from, GUESS_UTTERANCES) }.getOrNull().orEmpty()
                .ifEmpty { if (from != null) runCatching { source.utterances(null, GUESS_UTTERANCES) }.getOrNull().orEmpty() else emptyList() }
            list.joinToString(" ") { it.text }
        } ?: return null
        return guess(text)
    }

    private const val MIN_HITS = 3
    private const val GUESS_UTTERANCES = 12
    private val WORD = Regex("[\\p{L}]+")

    private val SPANISH_WORDS = setOf(
        "el", "la", "los", "las", "del", "de", "que", "y", "en", "un", "una", "es", "por", "con", "para", "se", "su", "sus",
        "al", "lo", "como", "más", "pero", "le", "ya", "fue", "este", "esta", "ha", "sí", "porque", "entre", "cuando",
        "muy", "sobre", "también", "hay", "donde", "desde", "todo", "nos", "durante", "uno", "les",
    )
    private val ENGLISH_WORDS = setOf(
        "the", "of", "and", "to", "in", "is", "that", "for", "it", "as", "was", "with", "be", "by", "on", "not",
        "this", "are", "or", "his", "from", "at", "which", "but", "have", "an", "they", "you", "were", "her", "she",
        "there", "been", "its", "their", "has", "had", "would", "what", "when", "who", "will", "into", "than", "them",
    )
}
