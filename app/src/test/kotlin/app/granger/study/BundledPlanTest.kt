package app.granger.study

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The bundled plans and Bible tables (GRA-209, GRA-217): every passage of every plan, in all three Bibles. */
class BundledPlanTest {
    private val root = File("src/main/assets/studyplans")
    private val plan = StudyPlan.decode(File(root, "plans/${StudyRepository.PLAN}.json").readText())
    private val bibles = plan.requirement(Requirement.BIBLE)!!.accepts
    private fun table(id: String) = BibleTable.decode(File(root, "bibles/$id.json").readText())
    private val plans = StudyRepository.PLANS.map { StudyPlan.decode(File(root, "plans/$it.json").readText()) }
    private val references = plans.flatMap { p -> p.units.flatMap { unit -> unit.passages.mapNotNull { it.bible } } }

    @Test fun thePlanHasADayForEveryDateOfA365DayYear() {
        assertThat(plan.units).hasSize(365)
        assertThat(plan.units.map { it.id }.toSet()).hasSize(365)
        assertThat(plan.units.map { it.date }).isInOrder()
        assertThat(plan.units.first().date).isEqualTo("01-01")
        assertThat(plan.units.last().date).isEqualTo("12-31")
        // Four readings a day, some of them two or three short chapters; family and secret every day.
        assertThat(plan.units.all { unit -> unit.passages.map { it.group }.toSet() == setOf("family", "secret") }).isTrue()
        assertThat(plan.units.all { it.passages.size in 4..8 }).isTrue()
        assertThat(bibles).containsExactly("gc-world-english-bible", "gc-berean-standard-bible", "gc-king-james-bible")
    }

    /** No commentary of ours: a plan we arranged holds the author's words and references (GRA-219). */
    @Test fun cityOfGodCreditsItsAuthorAndAddsNoCommentary() {
        val p = plans.single { it.id == "granger-city-of-god" }
        assertThat(p.sequence).isTrue()
        assertThat(p.title).isEqualTo("The City of God")
        assertThat(p.author).isEqualTo("Augustine")
        assertThat(p.source).contains("Marcus Dods, George Wilson and J. J. Smith")
        assertThat(p.credit).isEqualTo("Materials Arranged by Granger")
        assertThat(p.context).contains("from 413 to 426")
        assertThat(p.throughLine).startsWith("“Accordingly, two cities have been formed by two loves")
        assertThat(p.units).hasSize(12)
        assertThat(p.units.all { it.title.isNotEmpty() && it.note.isEmpty() }).isTrue()
        assertThat(p.units.flatMap { it.care }).isEmpty()
        assertThat(p.requirement(Requirement.BIBLE)!!.accepts).isEqualTo(bibles)
        assertThat(p.requirement(Requirement.BIBLE)!!.recommended).isEqualTo("gc-world-english-bible")
    }

    /** Each reading of a book's chapters, with the catalog id of the volume it is in. */
    private val readings = plans.flatMap { p ->
        p.units.flatMap { it.passages }.filter { it.bible == null }.map { passage ->
            p.requirements.single { it.kind == Requirement.BOOK && it.id == passage.book }.accepts.single() to passage
        }
    }
    private fun chapters(id: String) = ChapterTable.decode(File(root, "books/$id.json").readText())

    @Test fun cityOfGodReadsItsTwoVolumesWithTheHardChapters() {
        val plan = plans.single { it.id == "granger-city-of-god" }
        assertThat(plan.requirements.filter { it.kind == Requirement.BOOK }.map { it.accepts.single() })
            .containsExactly("gc-city-of-god-volume-1", "gc-city-of-god-volume-2").inOrder()
        val read28 = readings.filter { it.first.startsWith("gc-city-of-god") }
        assertThat(read28).hasSize(28)
        for ((volume, passage) in read28) {
            val ref = ChapterRef.parse(passage.target!!)!!
            val table = chapters(volume)
            assertThat(table.edition).isEqualTo(volume)
            assertThat(table.holds(ref) to passage.target).isEqualTo(true to passage.target)
        }
        val read = read28.flatMap { ChapterRef.parse(it.second.target!!)!!.keys }.toSet()
        assertThat(read).containsAtLeast("19.14", "19.15", "19.16")
        assertThat(ChapterRef.parse("4.3-4.4")!!.label()).isEqualTo("Book 4, chapters 3–4")
        assertThat(ChapterRef.parse("1.0")!!.label()).isEqualTo("Book 1, preface")
        assertThat(ChapterRef.parse("4.4-4.3")).isNull()
    }

    @Test fun philosophyPlansReadWholeWorksWithNoBible() {
        val ids = listOf("granger-socrates", "granger-friendship", "granger-meditations")
        val three = ids.map { id -> plans.single { it.id == id } }
        assertThat(three.map { it.units.size }).containsExactly(8, 26, 12).inOrder()
        for (p in three) {
            assertThat(p.requirement(Requirement.BIBLE)).isNull()
            assertThat(p.credit).isEqualTo("Materials Arranged by Granger")
            assertThat(p.units.all { it.note.isEmpty() && it.care.isEmpty() }).isTrue()
            for (passage in p.units.flatMap { it.passages }) {
                val id = p.requirements.single { it.id == passage.book }.accepts.single()
                val table = chapters(id)
                assertThat(table.edition).isEqualTo(id)
                assertThat(table.spot(ChapterRef.parse(passage.target!!)!!)).isNotNull()
                assertThat(passage.label).isNotEmpty()
            }
        }
    }

    @Test fun everyPassageResolvesInEveryBible() {
        for (id in bibles) {
            val table = table(id)
            assertThat(table.edition).isEqualTo(id)
            for (text in references) {
                val ref = BibleRef.parse(text)
                assertThat(ref).isNotNull()
                assertThat(table.holds(ref!!) to "$id $text").isEqualTo(true to "$id $text")
                assertThat(table.spot(ref)).isNotNull()
            }
        }
    }

    /**
     * Against real Bible files, when `STUDY_EPUBS` names a folder of them (`<catalog id>.epub`): every passage's place
     * is in the book, at the table's own file. An older edition passes if each place is found elsewhere.
     */
    @Test fun everyPassageIsInTheRealBooks() {
        val folder = System.getenv("STUDY_EPUBS")
        assumeTrue(folder != null)
        for ((id, list) in readings.groupBy({ it.first }, { it.second })) {
            ZipFile(File(folder, "$id.epub")).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.filter { it.endsWith(".xhtml") }.sorted().toList()
                val read = { name: String -> zip.getEntry(name)?.let { e -> zip.getInputStream(e).bufferedReader().readText() } }
                for (passage in list) {
                    val spot = chapters(id).spot(ChapterRef.parse(passage.target!!)!!)!!
                    assertThat(BibleLocator.locate(spot, names, read)?.file to passage.target).isEqualTo(spot.file to passage.target)
                }
            }
        }
        for (id in bibles) {
            val table = table(id)
            ZipFile(File(folder, "$id.epub")).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.filter { it.endsWith(".xhtml") }.sorted().toList()
                val cache = HashMap<String, String?>()
                val read = { name: String -> cache.getOrPut(name) { zip.getEntry(name)?.let { e -> zip.getInputStream(e).bufferedReader().readText() } } }
                var moved = 0
                val lost = references.toSet().filter { text ->
                    val spot = table.spot(BibleRef.parse(text)!!)!!
                    val found = BibleLocator.locate(spot, names, read)
                    if (found != null && found.file != spot.file) moved++
                    found == null
                }
                println("$id: ${references.toSet().size} references, $moved found in another file, ${lost.size} not found ${lost.take(5)}")
                assertThat(lost).isEmpty()
            }
        }
    }
}
