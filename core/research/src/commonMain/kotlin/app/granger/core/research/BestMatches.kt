package app.granger.core.research

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.TimeSource

/**
 * Search's Best matches (Plan SQ Phase 4): the articles and book chapters that best answer a query, each with the passage
 * that matched and the sentence in it to show. Ask's retrieval with no model at all: the query's plain keywords
 * ([Keywords.extract]) through the per-word keyword search, the query's vector through the dense search (without an opening
 * like "a book about", [DescriptionQuery]), both at once,
 * merged by [Ranking.hybrid] (fiction weighted by [sourceWeight]), one row per article or chapter. Offline, Ask's
 * recorded retrieval ranked this way put the answer's article in the top 5 for 68% of the dev questions
 * (`tools/eval/ask_articles.py`); keywords alone, 25%.
 *
 * Ask's gate (decline when no dense hit or keyword passage is confident enough) is off: a search lists its best guesses;
 * it doesn't refuse.
 */
class BestMatches(
    private val finder: PassageFinder,
    /** The dense search and the query embedder; null (or either failing) leaves the keyword side alone. */
    private val dense: DenseFinder? = null,
    private val embed: (suspend (String) -> FloatArray?)? = null,
    private val config: RankingConfig = RankingConfig(),
    private val sourceWeight: SourceWeight? = null,
    /**
     * Which article a passage is, for one row per article: the app's maps a pack to its family ("wikipedia_en"), so one
     * article in Wikipedia and Wikipedia Physics is one row (Plan SQ: "Capillary action" took two of the first five).
     * Asked once per search.
     */
    private val articleKey: suspend () -> (Passage) -> Any = { { p: Passage -> p.sourceId to p.location } },
    /**
     * Plan SQ Step 4: the passages holding the query as a quote (the app's: book chunks with its words as a phrase), put
     * first in both steps. Ranked on keywords and meaning, a remembered line lost to articles sharing one word ("Alas,
     * poor Yorick" gave "Working poor"): 20% of quotes had their book in the first five, against 95% in Books.
     */
    private val quoted: (suspend (String) -> List<Passage>)? = null,
    /**
     * GRA-090: the ids of the books the query names by title or author ("what does mill say about ..."). Those books are
     * also searched on their own, by meaning, and their best chapter gets a place in the first [NAMED_WITHIN] rows of
     * both steps. Over the whole library the right book often led with the wrong chapter, or sat below articles about it.
     */
    private val named: (suspend (String) -> Set<String>)? = null,
    /**
     * Where the ranking and the sentence picking run: never the caller's (Plan I8 G4: Search collects on the main
     * thread, and ranking a pool there froze the iPhone and held Android's main thread too).
     */
    private val cpu: CoroutineDispatcher = Dispatchers.Default,
) {
    /** One row: an article or chapter, its best passage, and the [sentence] of it (character range) to highlight. */
    data class Match(val passage: Passage, val sentence: IntRange?) {
        /**
         * What the row quotes and the reader marks when it's opened: the [sentence], else the passage's first sentence (a
         * match deep in an article with no sentence picked opened at its section and skipped the topic page, Plan LL2).
         * Null for a passage with no text.
         */
        fun quote(): String? {
            sentence?.let { r -> passage.text.substring(r).trim().takeIf { it.isNotEmpty() }?.let { return it } }
            val text = passage.text.trim()
            if (text.isEmpty()) return null
            val end = SENTENCE_END.find(text)?.range?.first?.plus(1) ?: text.length
            return text.take(minOf(end, QUOTE_MAX)).trim()
        }

        private companion object {
            val SENTENCE_END = Regex("""[.!?](?=\s)""")
            const val QUOTE_MAX = 300
        }
    }

    /** [embedMs], [denseMs] (the dense search after the embedding) and [keywordMs] as measured; 0 when not run. */
    data class Result(
        val matches: List<Match>,
        val keywords: List<String>,
        val byMeaning: Boolean,
        val embedMs: Long = 0,
        val denseMs: Long = 0,
        val keywordMs: Long = 0,
        /** The hybrid (or keyword-only) ranking; false for the dense-only first step of [stream]. */
        val final: Boolean = false,
    )

    /**
     * Loads the embedder ahead of the first query (Plan SQ, the Pixel 6: the first query's embedding took 2.6 s against
     * ~0.12 s after). Does nothing without one; never throws.
     */
    suspend fun warm() {
        try {
            embed?.invoke("warm")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** The final ranking ([stream]'s last result). */
    suspend fun find(query: String, limit: Int = LIMIT): Result = stream(query, limit).last()

    /**
     * Best matches in up to two steps (Plan SQ, the Pixel 6: the dense search answers in ~1.7 s, the keyword search in
     * ~3.5 s): first the dense hits alone, ranked by cosine (offline that is 66% article @5 against the hybrid's 68%),
     * then, once the keyword search lands, the hybrid ranking. Without dense hits there is one result, the keyword one.
     */
    fun stream(query: String, limit: Int = LIMIT): Flow<Result> = channelFlow {
        val languages = ResearchLanguage.of(query)
        val keywords = Keywords.extract(query, languages = languages)
        val inLanguage = { p: Passage -> p.language == null || p.language in languages }
        val quote = async { quotes(query).filter(inLanguage) }
        // The quote's sentence: every word of the query counts, small ones too ("To be, or not to be").
        val quoteMatch = { p: Passage -> Match(p, sentence(p, listOf(query), languages, stopwords = false)) }
        if (keywords.isEmpty()) {
            val pinned = quote.await()
            send(Result(withContext(cpu) { pinned.take(limit).map(quoteMatch) }, keywords, false, final = true))
            return@channelFlow
        }
        val article = articleKey()
        val keywordDone = CompletableDeferred<Unit>()
        val names = async { namedBooks(query) }
        val meaning = async {
            byMeaning(query) { names.await() }?.let { Meaning(it.hits.filter(inLanguage), it.inBook?.takeIf(inLanguage)) }?.also { (hits, inBook) ->
                // Shown while the keyword search runs; skipped when the keywords already finished.
                if (!keywordDone.isCompleted) {
                    val pinned = quote.await()
                    val rows = withContext(cpu) {
                        val weight = sourceWeight?.of(query, keywords, hits) ?: Ranking.NO_WEIGHT
                        val ranked = byCosine(hits, weight, limit, article)
                        val all = withQuotes(query, pinned.map(quoteMatch), ranked.map { Match(it, sentence(it, keywords, languages)) })
                        withNamed(all.distinctBy { article(it.passage) }, inBook?.let { Match(it, sentence(it, keywords, languages)) }, article)
                    }
                    send(Result(rows.take(limit), keywords, byMeaning = true, embedMs = lastEmbedMs, denseMs = lastDenseMs))
                }
            }
        }
        val keywordStart = TimeSource.Monotonic.markNow()
        val words = finder.find(Keywords.searchTerms(keywords), languages).filter(inLanguage)
        val keywordMs = keywordStart.elapsedNow().inWholeMilliseconds
        keywordDone.complete(Unit)
        val found = meaning.await()
        val hits = found?.hits
        val topical = keywords.filterNot(YearFacts::cueOnly).ifEmpty { keywords }
        // No gate: Ask's declines an unsure question, but a search lists its best guesses (Plan SQ: gated, "how can a huge
        // steel ship float" lost its dense hits to an empty keyword list).
        val wide = config.copy(preselect = POOL, small = POOL, large = POOL, keywordCosine = KEYWORD_COSINE, denseGate = 0.0, lexicalGate = 0.0)
        val pinned = quote.await()
        val rows = withContext(cpu) {
            val weight = sourceWeight?.of(query, keywords, words + hits.orEmpty()) ?: Ranking.NO_WEIGHT
            val phrase = PhraseBonus.scorer(query, languages)
            // A passage the dense search found too has its cosine, which reads phrases already.
            val twins = hits.orEmpty().mapTo(HashSet()) { Ranking.textKey(it) }
            val bonus = { p: Passage -> phrase(p).let { if (it > 0 && Ranking.textKey(p) in twins) 0.0 else it } }
            val chosen = Ranking.preselect(words, topical, wide, weight, languages, bonus)
            val merged = hits?.let { Ranking.hybrid(chosen, it, topical, wide, weight, languages, bonus) }.orEmpty()
            // With dense hits all below the floor and no keyword passage, the first step's ranking stands.
            val ranked = merged.ifEmpty { Ranking.byLexical(chosen, topical, wide, limit = POOL, weight = weight, languages = languages, bonus = bonus) }
                .ifEmpty { hits?.let { byCosine(it, weight, POOL, article) }.orEmpty() }
            val all = withQuotes(query, pinned.map(quoteMatch), ranked.map { Match(it, sentence(it, topical, languages)) })
            withNamed(all.distinctBy { article(it.passage) }, found?.inBook?.let { Match(it, sentence(it, topical, languages)) }, article)
        }
        send(
            Result(
                rows.take(limit), keywords, byMeaning = hits != null,
                embedMs = lastEmbedMs, denseMs = lastDenseMs, keywordMs = keywordMs, final = true,
            ),
        )
    }

    /** Dense hits by weighted cosine, one per article or chapter: the first step's ranking. */
    private fun byCosine(hits: List<Passage>, weight: (Passage) -> Double, limit: Int, article: (Passage) -> Any): List<Passage> =
        hits.filter { it.cosine != null }.sortedByDescending { it.cosine!! * weight(it) }.distinctBy(article).take(limit)

    /**
     * [quotes] first, or, for a query under [QUOTE_FIRST_WORDS] words, after the first [SHORT_QUOTE_AT] [ranked] rows: a
     * three-word phrase in a book is as often a topic as a quote ("speed of light", "life of napoleon"), and its article
     * should lead.
     */
    private fun withQuotes(query: String, quotes: List<Match>, ranked: List<Match>): List<Match> =
        if (Keywords.words(query).size >= QUOTE_FIRST_WORDS) quotes + ranked
        else ranked.take(SHORT_QUOTE_AT) + quotes + ranked.drop(SHORT_QUOTE_AT)

    /**
     * [rows] (one per article or chapter) with [inBook], the named books' best chapter, among the first [NAMED_WITHIN]:
     * where it is when it's already there, else last of them, so it never moves the rows that lead.
     */
    private fun withNamed(rows: List<Match>, inBook: Match?, article: (Passage) -> Any): List<Match> {
        val chapter = article((inBook ?: return rows).passage)
        if (rows.take(NAMED_WITHIN).any { article(it.passage) == chapter }) return rows
        val others = rows.filterNot { article(it.passage) == chapter }
        return others.take(NAMED_WITHIN - 1) + inBook + others.drop(NAMED_WITHIN - 1)
    }

    /** [named]'s books for [query]; none without it or when it fails. */
    private suspend fun namedBooks(query: String): Set<String> =
        try {
            named?.invoke(query).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptySet()
        }

    /** [quoted]'s passages for [query]; empty without it or when it fails. */
    private suspend fun quotes(query: String): List<Passage> =
        try {
            quoted?.invoke(query).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }

    @kotlin.concurrent.Volatile private var lastEmbedMs = 0L
    @kotlin.concurrent.Volatile private var lastDenseMs = 0L

    /** The dense [hits], and [inBook], the best passage of the books the query names when it's near enough. */
    private data class Meaning(val hits: List<Passage>, val inBook: Passage?)

    private suspend fun byMeaning(query: String, names: suspend () -> Set<String>): Meaning? {
        lastEmbedMs = 0
        lastDenseMs = 0
        val finder = dense ?: return null
        val embedder = embed ?: return null
        return try {
            val start = TimeSource.Monotonic.markNow()
            val vector = embedder(DescriptionQuery.forMeaning(query))
            val embedded = TimeSource.Monotonic.markNow()
            lastEmbedMs = (embedded - start).inWholeMilliseconds
            if (vector == null) return null
            coroutineScope {
                val inBook = async { inNamed(finder, vector, names()) }
                val hits = finder.find(vector)
                lastDenseMs = embedded.elapsedNow().inWholeMilliseconds
                if (hits.isEmpty()) null.also { inBook.cancel() } else Meaning(hits, inBook.await())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** The best passage within [books], null when there are none, it isn't near enough ([NAMED_COSINE]), or it fails. */
    private suspend fun inNamed(finder: DenseFinder, vector: FloatArray, books: Set<String>): Passage? =
        try {
            if (books.isEmpty()) null else finder.findIn(vector, books)?.takeIf { (it.cosine ?: 0.0) >= NAMED_COSINE }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    companion object {
        const val LIMIT = 10
        /** How many of the first rows a named book's best chapter is kept within. */
        const val NAMED_WITHIN = 5
        /**
         * The least cosine for a named book's best chapter to take a place. On the dev questions a book named by chance
         * ("a gondolier licence in venice") or asked about from outside ("how tall was charles dickens") stayed under it.
         */
        const val NAMED_COSINE = 0.74
        /** How many passages are ranked before one row per article is kept (merge.py's deep pool). */
        const val POOL = 40
        /** [RankingConfig.keywordCosine] for Best matches. */
        const val KEYWORD_COSINE = 0.66
        /** The fewest words for a quote to lead Best matches; a shorter one comes in at [SHORT_QUOTE_AT]. */
        const val QUOTE_FIRST_WORDS = 4
        const val SHORT_QUOTE_AT = 2

        /**
         * The sentence of [passage] sharing the most of [keywords]' words (folded, stopwords left out unless [stopwords] is
         * false), the earlier on a tie; null when none shares any.
         */
        fun sentence(passage: Passage, keywords: List<String>, languages: List<ResearchLanguage>, stopwords: Boolean = true): IntRange? {
            val wanted = keywords.flatMap(Keywords::variants).flatMap(Keywords::words)
                .map { ResearchLanguage.fold(it) }.filterNot { stopwords && Keywords.isStopword(it, languages) }.toSet()
            if (wanted.isEmpty()) return null
            val ranges = CitedQuote.sentences(passage.text, languages.first())
            return ranges.map { r -> r to Keywords.words(passage.text.substring(r)).count { ResearchLanguage.fold(it) in wanted } }
                .filter { it.second > 0 }
                .maxWithOrNull(compareBy<Pair<IntRange, Int>> { it.second }.thenByDescending { it.first.first })
                ?.first
        }
    }
}
