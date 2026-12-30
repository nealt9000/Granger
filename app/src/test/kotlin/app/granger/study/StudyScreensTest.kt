package app.granger.study

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.granger.screens.CivilDate
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
class StudyScreensTest {
    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = StudyActions(
        onOpen = { calls += "open:$it" }, onDone = { id, done -> calls += "done:$id:$done" },
        onStart = { calls += "start:$it" }, onPlan = { calls += "plan" }, onPlans = { calls += "plans" },
    )
    private val plan = StudyPlan(
        "p", 1, "devotion", title = "Plan", author = "A",
        units = (0 until 365).map { PlanUnit("u$it", passages = listOf(Passage("scripture", "family", "Gen.1"))) },
    )
    private val today = CivilDate(2026, 12, 28)
    private val have = BibleNeed(useId = "gc-world-english-bible", useBookId = "book:x", useTitle = "World English Bible")

    private fun ui(started: Boolean, bible: BibleNeed = have) =
        StudyUi(plan, today, if (started) PlanEngine.start(plan, today, false) else null, bible)

    @Test fun withNoPlanTheCardOffersOne() {
        compose.setContent { TodayCard(ui(started = false), actions) }
        compose.onNodeWithTag("today-choose").performClick()
        assertThat(calls).containsExactly("plans")
    }

    @Test fun theCardOpensAPassageAndMarksTheDay() {
        compose.setContent { TodayCard(ui(started = true), actions) }
        compose.onNodeWithTag("passage-Gen.1").performClick()
        compose.onNodeWithTag("today-done").performClick()
        assertThat(calls).containsExactly("open:Gen.1", "done:u361:true").inOrder()
    }

    @Test fun withNoBibleTheCardOffersToGetOne() {
        compose.setContent { TodayCard(ui(started = true, bible = BibleNeed(getId = "gc-world-english-bible", getBytes = 1_912_713)), actions) }
        compose.onNodeWithTag("study-get-button").assertIsDisplayed()
        compose.onNodeWithTag("passage-Gen.1").performClick()
        assertThat(calls).isEmpty()
    }

    @Test fun thePlanPageStartsThePlan() {
        compose.setContent { PlanScreen(ui(started = false), actions, onBack = {}) }
        compose.onNodeWithTag("plan-start").performScrollTo().performClick()
        compose.onNodeWithTag("plan-start-one").performScrollTo().performClick()
        assertThat(calls).containsExactly("start:false", "start:true").inOrder()
    }

    private val own = StudyPlan(
        "s", 1, "devotion", title = "Own", credit = "By us", schedule = StudyPlan.SEQUENCE, unit = StudyPlan.WEEK,
        units = listOf(
            PlanUnit("w1", title = "One", passages = listOf(Passage("scripture", bible = "Ps.121")), note = "Why.", care = listOf("Care."), questions = listOf("Who?")),
            PlanUnit("w2", title = "Two", passages = listOf(Passage("scripture", bible = "Ps.131"))),
        ),
    )

    private fun own(vararg done: String, started: Boolean = true): StudyUi {
        var progress = PlanEngine.start(own, today, false)
        for (id in done) progress = PlanEngine.mark(progress, id, today, true)
        return StudyUi(own, today, progress.takeIf { started }, have, kept = progress.takeIf { !started })
    }

    @Test fun aSequenceShowsTheNextUnitWithItsNotesAndUndoesTheLast() {
        compose.setContent { TodayCard(own("w1"), actions) }
        compose.onNodeWithTag("passage-Ps.131").assertIsDisplayed()
        compose.onNodeWithTag("today-undo").performClick()
        compose.onNodeWithTag("today-done").performClick()
        assertThat(calls).containsExactly("done:w1:false", "done:w2:true").inOrder()
    }

    @Test fun theSafetyLineIsOnTheCard() {
        compose.setContent { TodayCard(own(), actions) }
        compose.onNodeWithTag("unit-care").assertIsDisplayed()
    }

    @Test fun aSequencePageTakesUpKeptProgressOrStartsAgain() {
        compose.setContent { PlanScreen(own("w1", started = false), actions, onBack = {}) }
        compose.onNodeWithTag("plan-start").performScrollTo().performClick()
        compose.onNodeWithTag("plan-start-one").performScrollTo().performClick()
        compose.onNodeWithTag("unit-w1").performScrollTo().performClick()
        compose.onNodeWithTag("unit-care").performScrollTo().assertIsDisplayed()
        assertThat(calls).containsExactly("start:false", "start:true").inOrder()
    }

    @Test fun theListOpensAPlan() {
        compose.setContent { PlansScreen(listOf(plan, own), activeId = "p", onPick = { calls += it }, onBack = {}) }
        compose.onNodeWithTag("plan-row-s").performClick()
        assertThat(calls).containsExactly("s")
    }

    @Test fun theWidgetsCopyOfASequenceHasNoDates() {
        val snapshot = StudySnapshot.of(own("w1"))
        assertThat(snapshot.days.single().number).isEqualTo(2)
        assertThat(snapshot.finished).isFalse()
        assertThat(StudySnapshot.of(own("w1", "w2")).finished).isTrue()
    }

    @Test fun theWidgetsCopyCoversTheComingWeeks() {
        val snapshot = StudySnapshot.of(ui(started = true))
        assertThat(snapshot.days.first().epochDay).isEqualTo(today.epochDay)
        assertThat(snapshot.days.first().passages).containsExactly("Genesis 1")
        assertThat(snapshot.days.size).isAtLeast(StudySnapshot.DAYS - 1)
        assertThat(StudySnapshot.of(ui(started = false)).days).isEmpty()
    }
}
