package app.granger.core.research

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test

class BestMatchesTest {
    private fun passage(id: String, location: String, title: String, text: String, cosine: Double? = null) =
        Passage(SourceKind.ARTICLE, id, title, location = location, text = text, cosine = cosine, language = ResearchLanguage.EN)

    private val burnFirstAid = passage("wikimed", "Burn", "Burn",
        "Burns are common injuries. Cool the burn with running water for twenty minutes. Do not use ice.")
    private val burnMore = passage("wikimed", "Burn", "Burn", "A burn can be thermal, chemical or electrical.")
    private val scald = passage("wikimed", "Scald", "Scald", "A scald is a burn from hot liquid or steam.")

    @Test fun oneRowPerArticleBestPassageFirst() = runTest {
        val finder = PassageFinder { listOf(burnMore, burnFirstAid, scald) }
        val result = BestMatches(finder).find("how do I treat a burn")
        assertThat(result.keywords).isNotEmpty()
        assertThat(result.matches.map { it.passage.location }).containsNoDuplicates()
        assertThat(result.matches.map { it.passage.location }).contains("Burn")
        assertThat(result.byMeaning).isFalse()
    }

    @Test fun meaningHitsJoinTheKeywordOnes() = runTest {
        val dense = passage("wikem", "Thermal_burns", "Thermal burns", "Treat thermal burns by cooling them with water.", cosine = 0.86)
        val result = BestMatches(
            PassageFinder { listOf(scald) },
            dense = DenseFinder { listOf(dense) },
            embed = { FloatArray(4) },
        ).find("how do I treat a burn")
        assertThat(result.byMeaning).isTrue()
        assertThat(result.matches.first().passage.location).isEqualTo("Thermal_burns")
    }

    @Test fun onlyTheEmbeddedTextLosesTheOpening() = runTest {
        val embedded = mutableListOf<String>()
        val searched = mutableListOf<String>()
        val weighed = mutableListOf<String>()
        val dense = passage("gutenberg", "Flight", "Flight", "The boy flew out of the window and never grew up.", cosine = 0.80)
        val result = BestMatches(
            PassageFinder { terms -> searched += terms; emptyList() },
            dense = DenseFinder { listOf(dense) },
            embed = { embedded += it; FloatArray(4) },
            sourceWeight = { question, _, _ -> weighed += question; Ranking.NO_WEIGHT },
        ).find("book about boy never growing up")
        assertThat(embedded).containsExactly("boy never growing up")
        assertThat(searched).contains("book")
        assertThat(result.keywords).contains("book")
        assertThat(weighed.distinct()).containsExactly("book about boy never growing up")
    }

    @Test fun unsureMeaningHitsStillListWhenNoKeywordPassageMatches() = runTest {
        // Below Ask's gate (0.78) and with no keyword passage: Ask would decline; Search lists its guesses.
        val dense = passage("wikipedia", "Buoyancy", "Buoyancy", "An object floats when it displaces its own weight of water.", cosine = 0.76)
        val result = BestMatches(PassageFinder { emptyList() }, dense = DenseFinder { listOf(dense) }, embed = { FloatArray(4) })
            .find("how can a huge steel ship float")
        assertThat(result.matches.map { it.passage.location }).containsExactly("Buoyancy")
    }

    @Test fun meaningHitsBelowTheFloorStillListAlone() = runTest {
        val dense = passage("wikipedia", "Buoyancy", "Buoyancy", "An object floats when it displaces its own weight of water.", cosine = 0.60)
        val result = BestMatches(PassageFinder { emptyList() }, dense = DenseFinder { listOf(dense) }, embed = { FloatArray(4) })
            .find("how can a huge steel ship float")
        assertThat(result.matches.map { it.passage.location }).containsExactly("Buoyancy")
    }

    @Test fun oneArticleInTwoPacksOfAFamilyIsOneRow() = runTest {
        val top = passage("wp-top", "Capillary_action", "Capillary action", "Capillary action draws water up a narrow tube.", cosine = 0.80)
        val physics = top.copy(sourceId = "wp-physics")
        val other = passage("wp-top", "Refraction", "Refraction", "Light bends as it passes from water into air.", cosine = 0.79)
        val search = BestMatches(
            PassageFinder { emptyList() }, dense = DenseFinder { listOf(top, physics, other) }, embed = { FloatArray(4) },
            articleKey = { { p: Passage -> (if (p.sourceId.startsWith("wp-")) "wikipedia_en" else p.sourceId) to p.location } },
        )
        assertThat(search.find("why does a straw look bent in water").matches.map { it.passage.location })
            .containsExactly("Capillary_action", "Refraction").inOrder()
    }

    @Test fun aFailingEmbedderLeavesTheKeywordSide() = runTest {
        val result = BestMatches(
            PassageFinder { listOf(burnFirstAid) },
            dense = DenseFinder { error("no vectors") },
            embed = { FloatArray(4) },
        ).find("treat a burn")
        assertThat(result.byMeaning).isFalse()
        assertThat(result.matches.map { it.passage.location }).containsExactly("Burn")
    }

    /** GRA-204: two of the words apart (a poet's name, foreign aid) against two of them together. */
    @Test fun wordsAskedSideBySideBeatTheSameWordsApart() = runTest {
        val poet = passage("wp", "Edmund_Stone", "Edmund Stone", "Edmund Stone was a poet. His first book was printed in 1786.")
        val house = passage("wp", "Stone_wall", "Stone wall", "A dry stone wall is laid without mortar.")
        val result = BestMatches(PassageFinder { listOf(poet, house) }).find("dry stone first")
        assertThat(result.matches.map { it.passage.location }).containsExactly("Stone_wall", "Edmund_Stone").inOrder()
    }

    @Test fun aPassageWithItsOwnCosineGetsNoPhraseBonus() = runTest {
        // Same words, same keyword score: the nearer in meaning leads, though the other holds the phrase.
        val near = passage("wp", "A", "A", "The wall is dry and of stone.", cosine = 0.80)
        val phrase = passage("wp", "B", "B", "The wall is of dry stone.", cosine = 0.79)
        val result = BestMatches(
            PassageFinder { listOf(phrase.copy(cosine = null), near.copy(cosine = null)) },
            dense = DenseFinder { listOf(near, phrase) }, embed = { FloatArray(4) },
        ).find("dry stone wall")
        assertThat(result.matches.map { it.passage.location }).containsExactly("A", "B").inOrder()
    }

    @Test fun aQuotesPassageComesFirstInBothSteps() = runTest {
        val hamlet = Passage(SourceKind.BOOK, "book:hamlet", "Hamlet", location = "OEBPS/c002.xhtml",
            text = "The grave is dug. Alas, poor Yorick! I knew him, Horatio.", language = ResearchLanguage.EN)
        val working = passage("wp", "Working_poor", "Working poor", "The working poor are poor despite a job.", cosine = 0.81)
        val steps = BestMatches(
            PassageFinder { kotlinx.coroutines.delay(1_000); listOf(working) },
            dense = DenseFinder { listOf(working) }, embed = { FloatArray(4) },
            quoted = { q -> if (q == "Alas, poor Yorick, I knew him") listOf(hamlet) else emptyList() },
        ).stream("Alas, poor Yorick, I knew him").toList()
        assertThat(steps.map { m -> m.matches.map { it.passage.sourceTitle } }).containsExactly(
            listOf("Hamlet", "Working poor"), listOf("Hamlet", "Working poor"),
        ).inOrder()
        assertThat(hamlet.text.substring(steps.last().matches.first().sentence!!)).startsWith("Alas, poor Yorick")
    }

    @Test fun aQuoteOfSmallWordsStillFindsItsPassage() = runTest {
        val play = Passage(SourceKind.BOOK, "book:hamlet", "Hamlet", location = "OEBPS/c003.xhtml",
            text = "To be, or not to be, that is the question.", language = ResearchLanguage.EN)
        val result = BestMatches(PassageFinder { emptyList() }, quoted = { listOf(play) }).find("to be or not to be")
        assertThat(result.matches.map { it.passage.sourceTitle }).containsExactly("Hamlet")
    }

    @Test fun aThreeWordQuoteComesInAfterTheFirstTwoRows() = runTest {
        val book = Passage(SourceKind.BOOK, "book:physics", "Opticks", location = "OEBPS/c004.xhtml",
            text = "The speed of light is finite.", language = ResearchLanguage.EN)
        val articles = listOf("Speed_of_light", "Light", "Photon").mapIndexed { i, a ->
            passage("wp", a, a.replace('_', ' '), "$a: light travels at a finite speed.", cosine = 0.9 - i * 0.01)
        }
        val result = BestMatches(PassageFinder { emptyList() }, dense = DenseFinder { articles }, embed = { FloatArray(4) },
            quoted = { listOf(book) }).find("speed of light")
        assertThat(result.matches.map { it.passage.sourceTitle }).containsExactly("Speed of light", "Light", "Opticks", "Photon").inOrder()
    }

    private fun chapter(n: Int, cosine: Double?) = Passage(SourceKind.BOOK, "book:mill", "On Liberty", location = "OEBPS/c00$n.xhtml",
        text = "Chapter $n: silencing an opinion robs the human race.", cosine = cosine, language = ResearchLanguage.EN)

    private val seven = (1..7).map { passage("wp", "Article_$it", "Article $it", "An opinion on silencing, part $it.", cosine = 0.95 - it * 0.01) }

    /** Best matches over [seven] articles, with Mill named and [inBook] his book's best passage. */
    private fun naming(inBook: Passage?, dense: List<Passage> = seven, names: suspend (String) -> Set<String> = { setOf("book:mill") }): BestMatches =
        BestMatches(PassageFinder { kotlinx.coroutines.delay(1_000); emptyList() }, dense = object : DenseFinder {
            override suspend fun find(query: FloatArray) = dense
            override suspend fun findIn(query: FloatArray, bookIds: Set<String>) = inBook.takeIf { bookIds == setOf("book:mill") }
        }, embed = { FloatArray(4) }, named = names)

    @Test fun aNamedBooksBestChapterIsFifthInBothSteps() = runTest {
        val steps = naming(chapter(2, 0.8)).stream("what does mill say about silencing an opinion").toList()
        assertThat(steps).hasSize(2)
        for (step in steps) {
            assertThat(step.matches.map { it.passage.location })
                .containsExactly("Article_1", "Article_2", "Article_3", "Article_4", "OEBPS/c002.xhtml", "Article_5", "Article_6", "Article_7").inOrder()
            assertThat(step.matches[4].sentence).isNotNull()
        }
    }

    @Test fun aNamedBooksChapterAlreadyInTheFirstFiveStaysWhereItIs() = runTest {
        val query = "what does mill say about silencing an opinion"
        val dense = listOf(chapter(2, 0.97)) + seven
        val steps = naming(chapter(2, 0.97), dense).stream(query).toList()
        val without = naming(chapter(2, 0.97), dense, names = { emptySet() }).stream(query).toList()
        assertThat(steps.map { it.matches }).isEqualTo(without.map { it.matches })
        for (step in steps) assertThat(step.matches.take(4).count { it.passage.location == "OEBPS/c002.xhtml" }).isEqualTo(1)
    }

    @Test fun aNamedBooksChapterFurtherDownMovesUpOnce() = runTest {
        val result = naming(chapter(2, 0.8), dense = seven + chapter(2, 0.8)).find("what does mill say about silencing an opinion")
        assertThat(result.matches.map { it.passage.location }.indexOf("OEBPS/c002.xhtml")).isEqualTo(4)
        assertThat(result.matches.count { it.passage.location == "OEBPS/c002.xhtml" }).isEqualTo(1)
    }

    @Test fun aNamedBookThatIsNoNearMatchTakesNoPlace() = runTest {
        val query = "what does mill say about silencing an opinion"
        assertThat(naming(chapter(2, 0.7)).find(query).matches.map { it.passage.sourceTitle }).doesNotContain("On Liberty")
        assertThat(naming(chapter(2, 0.9), names = { emptySet() }).find(query).matches.map { it.passage.sourceTitle }).doesNotContain("On Liberty")
        // Failing to tell which books are named leaves the search as it was.
        assertThat(naming(chapter(2, 0.9), names = { error("no shelf") }).find(query).matches).hasSize(7)
    }

    @Test fun theHighlightIsTheSentenceWithMostQueryWords() {
        val range = BestMatches.sentence(burnFirstAid, listOf("cool", "burn", "water"), Keywords.ENGLISH)!!
        assertThat(burnFirstAid.text.substring(range)).startsWith("Cool the burn with running water")
    }

    @Test fun meaningHitsComeFirstWhileTheKeywordSearchRuns() = runTest {
        val dense = passage("wikem", "Thermal_burns", "Thermal burns", "Treat thermal burns by cooling them with water.", cosine = 0.86)
        val slowWords = PassageFinder { kotlinx.coroutines.delay(1_000); listOf(burnFirstAid) }
        val steps = BestMatches(slowWords, dense = DenseFinder { listOf(dense) }, embed = { FloatArray(4) })
            .stream("how do I treat a burn").toList()
        assertThat(steps).hasSize(2)
        assertThat(steps[0].final).isFalse()
        assertThat(steps[0].matches.map { it.passage.location }).containsExactly("Thermal_burns")
        assertThat(steps[1].final).isTrue()
        assertThat(steps[1].matches.map { it.passage.location }).contains("Burn")
    }

    @Test fun withoutMeaningThereIsOneStep() = runTest {
        val steps = BestMatches(PassageFinder { listOf(burnFirstAid) }).stream("treat a burn").toList()
        assertThat(steps.map { it.final }).containsExactly(true)
    }

    @Test fun aMatchQuotesItsSentenceElseThePassagesFirstSentence() {
        val text = "While the details may differ, the process begins with light. Then water is split. And so on"
        val p = Passage(SourceKind.ARTICLE, "top", "Photosynthesis", location = "Photosynthesis", text = text, cosine = 0.5, language = ResearchLanguage.EN)
        assertThat(BestMatches.Match(p, 61..80).quote()).isEqualTo("Then water is split.")
        assertThat(BestMatches.Match(p, null).quote()).isEqualTo("While the details may differ, the process begins with light.")
        assertThat(BestMatches.Match(p.copy(text = "No full stop here"), null).quote()).isEqualTo("No full stop here")
        assertThat(BestMatches.Match(p.copy(text = "  "), null).quote()).isNull()
    }

    /** Plan I8 G4: the ranking runs on its own dispatcher, never the collector's (Search collects on the main thread). */
    @Test fun theRankingRunsOffTheCallersThread() = runTest {
        val cpu = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "best-matches-cpu") }
        val dispatcher = cpu.asCoroutineDispatcher()
        val threads = java.util.Collections.synchronizedList(mutableListOf<String>())
        try {
            val dense = passage("wikem", "Thermal_burns", "Thermal burns", "Treat thermal burns by cooling them with water.", cosine = 0.86)
            val result = BestMatches(
                PassageFinder { listOf(scald, burnFirstAid) },
                dense = DenseFinder { listOf(dense) },
                embed = { FloatArray(4) },
                sourceWeight = { _, _, _ -> threads += Thread.currentThread().name.substringBefore(" @"); { 1.0 } },
                cpu = dispatcher,
            ).stream("how do I treat a burn").toList()
            assertThat(result.last().final).isTrue()
            assertThat(threads).isNotEmpty()
            assertThat(threads.toSet()).containsExactly("best-matches-cpu")
        } finally {
            dispatcher.close()
        }
    }
}
