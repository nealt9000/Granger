package app.granger.study

import app.granger.screens.CivilDate
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlanEngineTest {
    private val plan = StudyPlan(
        "p", 1, "devotion", title = "Plan",
        units = (0 until 365).map { PlanUnit("u$it", passages = listOf(Passage("scripture", bible = "Gen.1"))) },
    )
    private val dec28 = CivilDate(2026, 12, 28)

    @Test fun aDatedPlanReadsTodaysDate() {
        val p = PlanEngine.start(plan, dec28, fromDayOne = false)
        assertThat(PlanEngine.day(plan, p, dec28)!!.index).isEqualTo(361)
        assertThat(PlanEngine.day(plan, p, CivilDate(2027, 1, 1))!!.index).isEqualTo(0)
        assertThat(PlanEngine.day(plan, p, CivilDate(2028, 3, 1))!!.index).isEqualTo(59)
        assertThat(PlanEngine.day(plan, p, CivilDate(2028, 2, 29))).isNull()
    }

    @Test fun fromDayOneStartsAtTheFirstUnit() {
        val p = PlanEngine.start(plan, dec28, fromDayOne = true)
        assertThat(PlanEngine.day(plan, p, dec28)!!.index).isEqualTo(0)
        assertThat(PlanEngine.day(plan, p, dec28.plusDays(5))!!.index).isEqualTo(5)
        // Started on 29 February: day 1 is 1 March.
        val leap = PlanEngine.start(plan, CivilDate(2028, 2, 29), fromDayOne = true)
        assertThat(PlanEngine.day(plan, leap, CivilDate(2028, 3, 1))!!.index).isEqualTo(0)
    }

    @Test fun missedDaysWaitAndShiftingBringsTheOldestToToday() {
        var p = PlanEngine.start(plan, dec28, fromDayOne = true)
        p = PlanEngine.mark(p, "u0", dec28, done = true)
        val later = dec28.plusDays(3)
        assertThat(PlanEngine.missed(plan, p, later).map { it.index }).containsExactly(1, 2).inOrder()
        val shifted = PlanEngine.shiftToToday(plan, p, later)
        assertThat(PlanEngine.day(plan, shifted, later)!!.index).isEqualTo(1)
        assertThat(PlanEngine.missed(plan, shifted, later)).isEmpty()
    }

    @Test fun aDoneMarkDoesNotCountNextYearAndProgressSurvivesSaving() {
        var p = PlanEngine.start(plan, dec28, fromDayOne = false)
        p = PlanEngine.mark(p, "u361", dec28, done = true)
        assertThat(PlanEngine.day(plan, p, dec28)!!.done).isTrue()
        assertThat(PlanEngine.day(plan, p, CivilDate(2027, 12, 28))!!.done).isFalse()
        val all = StudyProgress("p", mapOf("p" to p))
        assertThat(StudyProgress.decode(all.encode())).isEqualTo(all)
        assertThat(StudyProgress.decode("junk")).isEqualTo(StudyProgress())
    }

    @Test fun aSequenceWaitsForDoneAndMissesNothing() {
        val sequence = StudyPlan(
            "s", 1, "devotion", title = "S", schedule = StudyPlan.SEQUENCE,
            units = (1..3).map { PlanUnit("s$it", passages = listOf(Passage("scripture", bible = "Ps.121"))) },
        )
        var p = PlanEngine.start(sequence, dec28, fromDayOne = true)
        val later = dec28.plusDays(400)
        assertThat(PlanEngine.day(sequence, p, later)!!.index).isEqualTo(0)
        assertThat(PlanEngine.missed(sequence, p, later)).isEmpty()
        p = PlanEngine.mark(p, "s1", dec28, done = true)
        assertThat(PlanEngine.day(sequence, p, later)!!.index).isEqualTo(1)
        p = PlanEngine.mark(PlanEngine.mark(p, "s3", dec28, true), "s2", later, true)
        assertThat(PlanEngine.day(sequence, p, later)).isNull()
        assertThat(PlanEngine.lastDone(sequence, p)!!.id).isEqualTo("s2")
    }

    @Test fun anyAcceptedBibleServesAndTheRecommendedOneIsSuggested() {
        val r = Requirement("bible", "bible", listOf("web", "bsb", "kjv"))
        assertThat(BibleChoice.of(r, emptySet())).isEqualTo(BibleChoice(null, "web", null))
        assertThat(BibleChoice.of(r, setOf("kjv"))).isEqualTo(BibleChoice("kjv", null, null))
        assertThat(BibleChoice.of(r.copy(recommended = "kjv"), setOf("web"))).isEqualTo(BibleChoice("web", null, "kjv"))
        assertThat(BibleChoice.of(r.copy(recommended = "kjv"), emptySet())).isEqualTo(BibleChoice(null, "kjv", null))
    }

    @Test fun referencesAreReadAndNamed() {
        assertThat(BibleRef.parse("Gen.1")!!.label()).isEqualTo("Genesis 1")
        assertThat(BibleRef.parse("Ps.119.97-Ps.119.120")!!.label()).isEqualTo("Psalm 119:97–120")
        assertThat(BibleRef.parse("Ps.119.97-Ps.119.120")!!.startKey).isEqualTo("Ps.119.97")
        assertThat(BibleRef.parse("Exod.12.1-Exod.12.21")!!.startKey).isNull()
        assertThat(BibleRef.parse("nonsense")).isNull()
    }

    @Test fun aSpotIsFoundInAnOlderCopyWhoseChaptersAreInOtherFiles() {
        val files = mapOf(
            "OEBPS/c002.xhtml" to "<html><body><p>\n30:1 And when Rachel\nsaw.</p></body></html>",
            "OEBPS/c003.xhtml" to "<html><body><p>40:1 And it came.</p></body></html>",
        )
        val spot = BibleSpot("OEBPS/c003.xhtml", "", 0.5, "", "30:1 And when Rachel saw")
        val found = BibleLocator.locate(spot, files.keys.toList(), files::get)!!
        assertThat(found.file).isEqualTo("OEBPS/c002.xhtml")
        assertThat(found.highlight).isEqualTo("30:1 And when Rachel\nsaw")
        assertThat(BibleLocator.locate(spot.copy(highlight = "99:9 Nothing"), files.keys.toList(), files::get)).isNull()
    }

    @Test fun aChaptersHeadingIsTheTextToLandOn() {
        val html = "<html><body><p>in his place.</p><h3 id=\"c33\">Chapter 33</h3><p>Manasseh</p></body></html>"
        val spot = BibleSpot("a.xhtml", "c33", 0.5, "", "")
        val found = BibleLocator.locate(spot, listOf("a.xhtml")) { html }!!
        assertThat(found.highlight).isEqualTo("Chapter 33")
        assertThat(found.before).isEqualTo("in his place.")
        assertThat(found.anchor).isEqualTo("c33")
        assertThat(BibleLocator.locate(spot.copy(anchor = "c34"), listOf("a.xhtml")) { html }).isNull()
    }
}
