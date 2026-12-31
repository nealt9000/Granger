package app.granger.study

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A study plan (GRA-209): a header, what it needs, and its units in order. Nothing here is devotion-only: [subject]
 * and [focus] say what it is, a requirement's [Requirement.kind] what it opens, and a passage's [Passage.target] is a
 * Bible reference today and may name a place in any book, article or recording.
 */
@Serializable
data class StudyPlan(
    val id: String,
    val version: Int,
    val subject: String,
    val focus: String = "",
    val title: String,
    val language: String = "en",
    val author: String = "",
    val source: String = "",
    val rights: String = "",
    val throughLine: String = "",
    /** Who wrote it, when, where and what they were answering: facts only, no judgement. */
    val context: String = "",
    /** Who is credited, as shown; blank shows [author]. */
    val credit: String = "",
    /**
     * [DATED]: a unit per calendar date of a 365-day year, in order from 1 January.
     * [SEQUENCE]: at your own pace; the next unit waits until this one is marked done.
     */
    val schedule: String = DATED,
    val requirements: List<Requirement> = emptyList(),
    val units: List<PlanUnit>,
) {
    val sequence: Boolean get() = schedule == SEQUENCE

    fun requirement(kind: String): Requirement? = requirements.firstOrNull { it.kind == kind }

    companion object {
        const val DATED = "date"
        const val SEQUENCE = "sequence"
        private val json = Json { ignoreUnknownKeys = true }
        fun decode(text: String): StudyPlan = json.decodeFromString(serializer(), text)
    }
}

/** Something a plan opens: any one of [accepts] (catalog item ids, best default first) fills it. */
@Serializable
data class Requirement(
    val id: String,
    val kind: String,
    val accepts: List<String>,
    val required: Boolean = true,
    /** The one the plan was written for; suggested when another is in use. */
    val recommended: String? = null,
    /** What a [BOOK] is called before it is on the phone. */
    val title: String = "",
) {
    companion object {
        const val BIBLE = "bible"
        /** A book read by chapter (GRA-219); passages name it by [id]. */
        const val BOOK = "book"
    }
}

@Serializable
data class PlanUnit(
    val id: String,
    val date: String = "",
    val section: String = "",
    val title: String = "",
    val passages: List<Passage>,
    /** What the unit is for, in a line or two. */
    val note: String = "",
    /** What to say plainly before reading: a hard verse, or a safety line. */
    val care: List<String> = emptyList(),
)

@Serializable
data class Passage(
    /** "scripture", "reading", "listening" or "practice". */
    val role: String,
    /** A heading within the day ("family", "secret"). */
    val group: String = "",
    /** For Scripture: an OSIS reference, "Ps.119.97-Ps.119.120". */
    val bible: String? = null,
    /** For a reading: chapters of [book], "1.8" or "4.3-4.4" ([ChapterRef]). */
    val target: String? = null,
    /** The [Requirement] a reading is in. */
    val book: String = "",
    /** What the row says, for a reading that is not named by its chapter ("Phaedo, 2 of 4"). */
    val label: String = "",
    /** For a reading that stops partway: its closing words. */
    val until: String = "",
)
