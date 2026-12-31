package app.granger.core.catalog

import kotlinx.serialization.Serializable

/** How much of each room the Wikipedia packs hold (GRA-223), made by tools/rooms/coverage.py. */
@Serializable
data class RoomCoverage(
    val version: Int,
    /** By library language ("en"). */
    val languages: Map<String, LanguageRooms> = emptyMap(),
    /** Hand-picked packs on a room's subject that aren't Wikipedia, by room (`subject.lens`): no share is known. */
    val also: Map<String, List<String>> = emptyMap(),
)

/** One language's packs (ZIM names) and rooms; [general] are the [packs] not about one subject. */
@Serializable
data class LanguageRooms(
    val packs: List<String> = emptyList(),
    val general: List<String> = emptyList(),
    val rooms: Map<String, RoomHeld> = emptyMap(),
)

/**
 * A room's [total] articles, and how many of them each combination of packs holds: [held] is (mask, count) pairs, bit i
 * of a mask standing for `packs[i]`. Articles no listed pack holds are only in [total].
 */
@Serializable
data class RoomHeld(val total: Int, val held: List<List<Long>> = emptyList()) {
    /** About what share of the room the packs of [mask] hold together, from 0 to 1. */
    fun share(mask: Long): Double = if (total <= 0) 0.0 else held.sumOf { (m, n) -> if (m and mask != 0L) n else 0L }.toDouble() / total
}
