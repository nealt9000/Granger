package app.granger.study

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Chapters of one book of a work, "1.8" or "4.3-4.4"; chapter 0 is the preface. */
data class ChapterRef(val book: Int, val chapter: Int, val endChapter: Int = chapter) {
    val start: String get() = "$book.$chapter"
    val keys: List<String> get() = (chapter..endChapter).map { "$book.$it" }

    /** "Book 1, preface", "Book 4, chapters 3–4". */
    fun label(): String = "Book $book, " + when {
        chapter == 0 -> "preface"
        endChapter == chapter -> "chapter $chapter"
        else -> "chapters $chapter–$endChapter"
    }

    companion object {
        private val PATTERN = Regex("(\\d+)\\.(\\d+)(?:-\\1\\.(\\d+))?")

        fun parse(text: String): ChapterRef? {
            val (book, chapter, end) = PATTERN.matchEntire(text)?.destructured ?: return null
            val from = chapter.toInt()
            val to = end.toIntOrNull() ?: from
            return ChapterRef(book.toInt(), from, to).takeIf { to >= from }
        }
    }
}

/** Where each chapter is in one volume's EPUB (made by tools/studyplans/make.py). */
class ChapterTable(val edition: String, private val chapters: Map<String, BibleSpot>) {
    fun spot(ref: ChapterRef): BibleSpot? = chapters[ref.start]

    fun holds(ref: ChapterRef): Boolean = ref.keys.all { it in chapters }

    companion object {
        fun decode(text: String): ChapterTable {
            val root = Json.parseToJsonElement(text).jsonObject
            return ChapterTable(
                edition = root.getValue("edition").jsonPrimitive.content,
                chapters = root.getValue("chapters").jsonObject.mapValues { (_, v) ->
                    val a = v.jsonArray
                    BibleSpot(
                        a[0].jsonPrimitive.content, a[1].jsonPrimitive.content, a[2].jsonPrimitive.double,
                        a[3].jsonPrimitive.content, a[4].jsonPrimitive.content,
                    )
                },
            )
        }
    }
}
