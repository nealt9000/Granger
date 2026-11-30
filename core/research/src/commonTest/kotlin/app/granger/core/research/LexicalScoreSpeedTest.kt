package app.granger.core.research

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/**
 * Plan I8 G4: Best matches' lexical scoring over a search's pool, timed. On Kotlin/Native the whole-word regex
 * (look-behind and Unicode classes) took minutes over long passages and froze the iPhone; hand-written matching takes
 * milliseconds on both phones. The bound is loose, for slow test machines; the time is printed.
 */
class LexicalScoreSpeedTest {
    private val prose = "The keeper of the lighthouse climbed the iron stair each evening, trimmed the wick and wound the clockwork " +
        "that turned the great lens. Ships passing the headland in fog listened for the bell; sailors' wives in the town " +
        "below watched the beam sweep the water, and the children counted its flashes before sleep. Año tras año, la luz " +
        "guió a los pescadores de Bogotá y de más allá. "

    @Test fun aSearchPoolScoresQuickly() {
        val keywords = listOf("lighthouse keeper", "fog bell", "clockwork lens", "ships headland", "sailors wives", "fresnel")
        val passages = (0 until 40).map { i ->
            Passage(SourceKind.BOOK, "book$i", "Lights of the Coast $i", heading = "Chapter $i", text = prose.repeat(if (i % 4 == 0) 60 else 8))
        }
        val start = TimeSource.Monotonic.markNow()
        val english = LexicalScore.scorer(keywords)
        val spanish = LexicalScore.scorer(listOf("año luz", "pescadores bogota"), listOf(ResearchLanguage.ES))
        val total = passages.sumOf { english(it) + spanish(it) }
        val ms = start.elapsedNow().inWholeMilliseconds
        println("LexicalScoreSpeedTest: 40 passages (${passages.sumOf { it.text.length }} chars), two scorers: $ms ms")
        assertTrue(total > 0)
        assertTrue(ms < 5_000, "scoring took $ms ms")

        // The rest of Best matches' per-passage text work: the dense twin's key, the sentence to show.
        val rest = TimeSource.Monotonic.markNow()
        val keys = passages.map(Ranking::textKey).toSet()
        val sentences = passages.mapNotNull { BestMatches.sentence(it, keywords, Keywords.ENGLISH) }
        val restMs = rest.elapsedNow().inWholeMilliseconds
        println("LexicalScoreSpeedTest: text keys and sentences: $restMs ms")
        assertTrue(keys.isNotEmpty() && sentences.isNotEmpty())
        assertTrue(restMs < 5_000, "text keys and sentences took $restMs ms")
    }
}
