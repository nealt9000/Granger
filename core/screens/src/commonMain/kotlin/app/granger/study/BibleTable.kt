package app.granger.study

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A place in one Bible's EPUB: the chapter file, its anchor if it has one, and the words there. */
data class BibleSpot(val file: String, val anchor: String, val progression: Double, val before: String, val highlight: String) {
    val href: String get() = if (anchor.isEmpty()) file else "$file#$anchor"
}

/** Where each chapter, and each verse a plan starts at, is in one Bible edition (made by tools/studyplans/make.py). */
class BibleTable(
    val edition: String,
    private val chapters: Map<String, List<BibleSpot>>,
    private val lastVerses: Map<String, List<Int>>,
    private val verses: Map<String, BibleSpot>,
) {
    fun spot(ref: BibleRef): BibleSpot? = ref.startKey?.let { verses[it] } ?: chapters[ref.book]?.getOrNull(ref.chapter - 1)

    /** Every verse [ref] names is in this edition. */
    fun holds(ref: BibleRef): Boolean {
        val last = lastVerses[ref.book] ?: return false
        val from = last.getOrNull(ref.chapter - 1) ?: return false
        val to = last.getOrNull(ref.endChapter - 1) ?: return false
        return (ref.verse ?: 1) in 1..from && (ref.endVerse ?: 1) in 1..to && ref.endChapter >= ref.chapter &&
            (ref.startKey == null || ref.startKey in verses)
    }

    companion object {
        fun decode(text: String): BibleTable {
            val root = Json.parseToJsonElement(text).jsonObject
            fun spot(a: JsonArray) = BibleSpot(
                a[0].jsonPrimitive.content, a[1].jsonPrimitive.content, a[2].jsonPrimitive.double,
                a[3].jsonPrimitive.content, a[4].jsonPrimitive.content,
            )
            val books = root.getValue("books").jsonObject
            return BibleTable(
                edition = root.getValue("edition").jsonPrimitive.content,
                chapters = books.mapValues { (_, v) -> v.jsonArray.map { spot(it.jsonArray) } },
                lastVerses = books.mapValues { (_, v) -> v.jsonArray.map { it.jsonArray[5].jsonPrimitive.int } },
                verses = root.getValue("verses").jsonObject.mapValues { (_, v) -> spot(v.jsonArray) },
            )
        }
    }
}
