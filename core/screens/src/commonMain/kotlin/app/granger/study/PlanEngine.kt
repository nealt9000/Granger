package app.granger.study

import app.granger.screens.CivilDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where one person is in one plan. Kept by plan id, so a new version of the plan leaves it alone. */
@Serializable
data class PlanProgress(
    val planVersion: Int,
    /** The epoch day the plan was started. */
    val started: Long,
    /** Days before this epoch day are never shown as missed (the start, or the last shift). */
    val since: Long,
    /** How many days the plan runs behind the calendar; 0 reads today's date. */
    val shift: Int = 0,
    /** Unit id to the epoch day it was marked done. */
    val done: Map<String, Long> = emptyMap(),
)

/** All progress on this device. [active] is the plan Home shows; stopping a plan keeps its progress. */
@Serializable
data class StudyProgress(val active: String? = null, val plans: Map<String, PlanProgress> = emptyMap()) {
    val current: PlanProgress? get() = active?.let { plans[it] }

    fun encode(): String = json.encodeToString(serializer(), this)

    fun with(id: String, progress: PlanProgress): StudyProgress = copy(plans = plans + (id to progress))

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun decode(text: String?): StudyProgress =
            text?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: StudyProgress()
    }
}

/** A unit as it falls on a date; for a plan at your own pace, the unit that is next. */
data class PlanDay(val date: CivilDate, val index: Int, val unit: PlanUnit, val done: Boolean)

/**
 * The schedules' arithmetic. Dated: a year is 365 units, and 29 February is a day to catch up, with no reading.
 * A sequence has no dates: the first unit not marked done is next, and nothing is ever missed.
 */
object PlanEngine {
    private const val YEAR = 365
    private val MONTHS = intArrayOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)

    /** 0 for 1 January to 364 for 31 December; null for 29 February. */
    fun yearDay(date: CivilDate): Int? =
        if (date.month == 2 && date.day == 29) null else MONTHS.take(date.month - 1).sum() + date.day - 1

    /** The unit on [date], or null on 29 February; for a sequence the next one, or null when all are done. */
    fun day(plan: StudyPlan, progress: PlanProgress, date: CivilDate): PlanDay? {
        if (plan.sequence) {
            val next = plan.units.indexOfFirst { it.id !in progress.done }
            return if (next < 0) null else PlanDay(date, next, plan.units[next], done = false)
        }
        val today = yearDay(date) ?: return null
        if (plan.units.isEmpty()) return null
        val index = (today - progress.shift).mod(minOf(YEAR, plan.units.size))
        val unit = plan.units[index]
        // A mark from last year's round doesn't count for this one.
        val done = progress.done[unit.id]?.let { it > date.epochDay - 300 } == true
        return PlanDay(date, index, unit, done)
    }

    /** Days before [today] not marked done, oldest first. */
    fun missed(plan: StudyPlan, progress: PlanProgress, today: CivilDate): List<PlanDay> {
        if (plan.sequence) return emptyList()
        val from = maxOf(progress.since, today.epochDay - YEAR + 1)
        return (from until today.epochDay).mapNotNull { day(plan, progress, CivilDate.ofEpochDay(it)) }.filter { !it.done }
    }

    /** Today's date from today, or the plan's first day. */
    fun start(plan: StudyPlan, today: CivilDate, fromDayOne: Boolean): PlanProgress {
        val shift = if (fromDayOne && !plan.sequence) yearDay(today) ?: yearDay(today.plusDays(1))!! else 0
        return PlanProgress(plan.version, today.epochDay, today.epochDay, shift)
    }

    /** The latest unit marked done, the later in the plan when two share a day: what Undo takes back. */
    fun lastDone(plan: StudyPlan, progress: PlanProgress): PlanUnit? =
        plan.units.filter { it.id in progress.done }.sortedBy { progress.done.getValue(it.id) }.lastOrNull()

    fun mark(progress: PlanProgress, unitId: String, today: CivilDate, done: Boolean): PlanProgress =
        progress.copy(done = if (done) progress.done + (unitId to today.epochDay) else progress.done - unitId)

    /** Moves the plan so the oldest missed day is today's, and nothing is missed. */
    fun shiftToToday(plan: StudyPlan, progress: PlanProgress, today: CivilDate): PlanProgress {
        val first = missed(plan, progress, today).firstOrNull() ?: return progress
        val now = yearDay(today) ?: return progress
        return progress.copy(shift = (now - first.index).mod(minOf(YEAR, plan.units.size)), since = today.epochDay)
    }
}

/** Which Bible opens a plan's passages. */
data class BibleChoice(
    /** The installed one to open, or null when none is. */
    val use: String?,
    /** The one to offer to get when none is installed. */
    val get: String?,
    /** The plan's own Bible, when another is in use. */
    val suggest: String?,
) {
    companion object {
        fun of(requirement: Requirement, installed: Set<String>): BibleChoice {
            val recommended = requirement.recommended
            val use = recommended?.takeIf { it in installed } ?: requirement.accepts.firstOrNull { it in installed }
            return BibleChoice(
                use = use,
                get = if (use == null) recommended ?: requirement.accepts.firstOrNull() else null,
                suggest = recommended?.takeIf { use != null && it != use },
            )
        }
    }
}
