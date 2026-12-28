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
    /** [DATED]: a unit per calendar date of a 365-day year, in order from 1 January. */
    val schedule: String = DATED,
    val requirements: List<Requirement> = emptyList(),
    val units: List<PlanUnit>,
) {
    fun requirement(kind: String): Requirement? = requirements.firstOrNull { it.kind == kind }

    companion object {
        const val DATED = "date"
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
) {
    companion object {
        const val BIBLE = "bible"
    }
}

@Serializable
data class PlanUnit(val id: String, val date: String = "", val section: String = "", val title: String = "", val passages: List<Passage>)

@Serializable
data class Passage(
    /** "scripture", "reading", "listening" or "practice". */
    val role: String,
    /** A heading within the day ("family", "secret"). */
    val group: String = "",
    /** For Scripture: an OSIS reference, "Ps.119.97-Ps.119.120". */
    val bible: String? = null,
    val target: String? = null,
)
