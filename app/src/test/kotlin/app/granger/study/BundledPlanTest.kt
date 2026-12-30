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
    private val references = plans.flatMap { p -> p.units.flatMap { unit -> unit.passages.map { it.bible!! } } }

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

    @Test fun grangersOwnPlansHaveTheirNotesAndQuestions() {
        val own = plans.drop(1)
        assertThat(own.map { it.id to it.units.size }).containsExactly(
            "granger-marriage" to 7, "granger-women" to 8, "granger-parenting" to 8, "granger-men" to 6,
        ).inOrder()
        assertThat(own.sumOf { p -> p.units.sumOf { it.passages.size } }).isEqualTo(111)
        for (p in own) {
            assertThat(p.id).isEqualTo(File(root, "plans/${p.id}.json").nameWithoutExtension)
            assertThat(p.sequence).isTrue()
            assertThat(p.credit).isNotEmpty()
            assertThat(p.throughLine).isNotEmpty()
            assertThat(p.requirement(Requirement.BIBLE)!!.accepts).isEqualTo(bibles)
            assertThat(p.requirement(Requirement.BIBLE)!!.recommended).isEqualTo("gc-world-english-bible")
            assertThat(p.units.map { it.id }.toSet()).hasSize(p.units.size)
            assertThat(p.units.all { it.title.isNotEmpty() && it.note.isNotEmpty() && it.questions.isNotEmpty() }).isTrue()
        }
        // The safety line goes with both sessions about forgiving and enduring.
        val marriage = own.first()
        for (i in listOf(4, 6)) assertThat(marriage.units[i].care.joinToString()).contains("get safe and tell someone")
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
