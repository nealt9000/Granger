package app.granger.core.research

/**
 * GRA-226: a search that describes a work often opens by saying it is one ("a book about ...", "una novela sobre ...").
 * Those words say nothing about what the work is about and pull the query's vector away from the passages that do, so
 * [forMeaning] takes the opening off the text that is embedded. Only that text: keywords, titles, highlighting and the
 * fiction cue ([FictionWeight]) still read the words typed.
 */
object DescriptionQuery {
    /**
     * [query] without its opening, when it has one and at least [MIN_WORDS] keywords follow it; else [query] as it is.
     * Only an opening at the very start counts, so one inside quotation marks stays.
     */
    fun forMeaning(query: String, languages: List<ResearchLanguage> = ResearchLanguage.of(query)): String {
        val opening = OPENINGS.firstNotNullOfOrNull { it.find(query) } ?: return query
        val rest = query.substring(opening.range.last + 1)
        return if (Keywords.extract(rest, languages = languages).size >= MIN_WORDS) rest else query
    }

    /** Fewer words than this are too little to search by on their own ("book about whales"). */
    private const val MIN_WORDS = 2

    private const val KIND_EN = """(?:books?|novels?|story|stories|tales?|plays?|poems?)"""

    /** The longer names first: "obra de teatro sobre" is one opening, not "obra de" before "teatro". */
    private const val KIND_ES = """(?:obras?\s+de\s+teatro|cuentos?\s+de\s+hadas|libros?|novelas?|cuentos?|obras?)"""

    private val OPENINGS = listOf(
        """^\s*(?:(?:(?:i['’]?m|i\s+am)\s+)?looking\s+for\s+)?(?:(?:a|an|the)\s+)?$KIND_EN\s+about\s+""",
        // "de" only after "un" or "una": "el libro de la selva" is a title.
        """^\s*(?:(?:busco|estoy\s+buscando)\s+)?""" +
            """(?:(?:(?:un|una|el|la)\s+)?$KIND_ES\s+(?:sobre|acerca\s+de)|(?:un|una)\s+$KIND_ES\s+de(?!\s+(?:teatro|hadas)(?!\p{L})))\s+""",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }
}
