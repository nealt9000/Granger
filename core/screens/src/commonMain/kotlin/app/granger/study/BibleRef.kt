package app.granger.study

/** An OSIS reference: a chapter ("Gen.1"), or verses of one ("Exod.12.1-Exod.12.21"). */
data class BibleRef(val book: String, val chapter: Int, val verse: Int?, val endChapter: Int, val endVerse: Int?) {
    /** The first verse, as the Bible tables key it; null for a whole chapter or one that starts at verse 1. */
    val startKey: String? get() = verse?.takeIf { it > 1 }?.let { "$book.$chapter.$it" }

    /** "Psalm 119:97–120". Book names are English, as the Bibles they open are. */
    fun label(): String {
        val name = if (book == "Ps") "Psalm" else NAMES[book] ?: book
        val start = if (verse == null) "$name $chapter" else "$name $chapter:$verse"
        return when {
            endChapter != chapter -> "$start–$endChapter" + (endVerse?.let { ":$it" } ?: "")
            endVerse != null && endVerse != verse -> "$start–$endVerse"
            else -> start
        }
    }

    companion object {
        private val PART = Regex("""^([1-3]?[A-Za-z]+)\.(\d+)(?:\.(\d+))?$""")

        /** null when [text] isn't a reference. */
        fun parse(text: String): BibleRef? {
            val parts = text.split('-')
            if (parts.size > 2) return null
            val a = PART.matchEntire(parts[0]) ?: return null
            val b = PART.matchEntire(parts.last()) ?: return null
            if (a.groupValues[1] != b.groupValues[1]) return null
            return BibleRef(
                a.groupValues[1], a.groupValues[2].toInt(), a.groupValues[3].toIntOrNull(),
                b.groupValues[2].toInt(), b.groupValues[3].toIntOrNull(),
            )
        }

        private val NAMES: Map<String, String> = listOf(
            "Gen:Genesis", "Exod:Exodus", "Lev:Leviticus", "Num:Numbers", "Deut:Deuteronomy", "Josh:Joshua", "Judg:Judges",
            "Ruth:Ruth", "1Sam:1 Samuel", "2Sam:2 Samuel", "1Kgs:1 Kings", "2Kgs:2 Kings", "1Chr:1 Chronicles",
            "2Chr:2 Chronicles", "Ezra:Ezra", "Neh:Nehemiah", "Esth:Esther", "Job:Job", "Ps:Psalms", "Prov:Proverbs",
            "Eccl:Ecclesiastes", "Song:Song of Songs", "Isa:Isaiah", "Jer:Jeremiah", "Lam:Lamentations", "Ezek:Ezekiel",
            "Dan:Daniel", "Hos:Hosea", "Joel:Joel", "Amos:Amos", "Obad:Obadiah", "Jonah:Jonah", "Mic:Micah", "Nah:Nahum",
            "Hab:Habakkuk", "Zeph:Zephaniah", "Hag:Haggai", "Zech:Zechariah", "Mal:Malachi", "Matt:Matthew", "Mark:Mark",
            "Luke:Luke", "John:John", "Acts:Acts", "Rom:Romans", "1Cor:1 Corinthians", "2Cor:2 Corinthians",
            "Gal:Galatians", "Eph:Ephesians", "Phil:Philippians", "Col:Colossians", "1Thess:1 Thessalonians",
            "2Thess:2 Thessalonians", "1Tim:1 Timothy", "2Tim:2 Timothy", "Titus:Titus", "Phlm:Philemon",
            "Heb:Hebrews", "Jas:James", "1Pet:1 Peter", "2Pet:2 Peter", "1John:1 John", "2John:2 John", "3John:3 John",
            "Jude:Jude", "Rev:Revelation",
        ).associate { it.substringBefore(':') to it.substringAfter(':') }
    }
}
