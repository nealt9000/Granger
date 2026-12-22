package app.granger.core.archive


/**
 * What an archive.org view lists. [noun] names it in copy; [base] is its clause: archive.org's curated collections.
 * [wideBase], for an audio kind, is what a search with the waiver accepted covers: all of archive.org's audio, community
 * uploads included, less podcasts, LibriVox (its own source) and the other audio kind's curated collections. Shelves
 * keep [base]: browsing all audio by downloads is mostly sermons and recitations (Pixel 6 walkthrough, 2026-10-19).
 */
enum class ArchiveKind(val noun: String, val base: String, val datedRecordings: Boolean, val wideBase: String = base) {
    TEXTS("texts", "mediatype:texts", datedRecordings = false),
    // archive.org dates spoken word by its text, so it has no usable recording date: nothing is searched before the waiver (Decisions).
    SPOKEN_WORD(
        "audiobooks", "mediatype:audio AND collection:audio_bookspoetry AND NOT collection:librivoxaudio", datedRecordings = false,
        wideBase = "mediatype:audio AND NOT collection:podcasts* AND NOT collection:librivoxaudio AND NOT collection:audio_music",
    ),
    MUSIC(
        "music", "mediatype:audio AND collection:audio_music", datedRecordings = true,
        wideBase = "mediatype:audio AND NOT collection:podcasts* AND NOT collection:librivoxaudio AND NOT collection:audio_bookspoetry" +
            " AND NOT collection:*audiobooks*",
    ),
}

/**
 * [titleKey] names the chip's words (Android: `title`, its string resource). [spanish] are the subject words a Spanish library adds to a `subject:` shelf
 * (Plan L3): archive.org's Spanish items carry Spanish subjects.
 */
enum class ArchiveShelf(val kind: ArchiveKind, val titleKey: String, val clause: String, val spanish: String = "") {
    MOST_DOWNLOADED(ArchiveKind.TEXTS, "archive_shelf_most_downloaded", ""),
    MANUALS(ArchiveKind.TEXTS, "archive_shelf_manuals", "collection:manuals"),
    SCIENCE(
        ArchiveKind.TEXTS, "archive_shelf_science", "subject:(science OR engineering OR mechanics OR chemistry OR physics)",
        spanish = "ciencia OR ciencias OR ingeniería OR mecánica OR química OR física",
    ),
    LITERATURE(
        ArchiveKind.TEXTS, "archive_shelf_literature", "subject:(fiction OR literature OR poetry OR drama)",
        spanish = "literatura OR novela OR cuentos OR poesía OR teatro",
    ),
    SPOKEN_MOST_DOWNLOADED(ArchiveKind.SPOKEN_WORD, "archive_shelf_most_downloaded", ""),
    SPOKEN_POETRY(ArchiveKind.SPOKEN_WORD, "archive_shelf_poetry", "subject:poetry", spanish = "poesía"),
    SPOKEN_DRAMA(ArchiveKind.SPOKEN_WORD, "archive_shelf_drama", "subject:(drama OR plays)", spanish = "teatro"),
    MUSIC_MOST_DOWNLOADED(ArchiveKind.MUSIC, "archive_shelf_most_downloaded", ""),
    MUSIC_78(ArchiveKind.MUSIC, "archive_shelf_78", "collection:78rpm"),
    MUSIC_CLASSICAL(ArchiveKind.MUSIC, "archive_shelf_classical", "subject:classical"),
    MUSIC_FOLK(ArchiveKind.MUSIC, "archive_shelf_folk", "subject:(folk OR \"field recordings\")"),
    ;

    /** The shelf's clause for a library in [languages] (Plan L3): with Spanish, its subject words join the English ones. */
    fun clause(languages: List<String>): String {
        if (spanish.isEmpty() || "es" !in languages) return clause
        val subjects = clause.removePrefix("subject:").removePrefix("(").removeSuffix(")")
        return "subject:($subjects OR $spanish)"
    }

    companion object {
        fun of(kind: ArchiveKind): List<ArchiveShelf> = entries.filter { it.kind == kind }
        fun first(kind: ArchiveKind): ArchiveShelf = of(kind).first()
    }
}

/** The order search results come in: [value] is archive.org's `sort[]`. With none sent, the order is arbitrary, not relevance. */
enum class ArchiveSort(val value: String) { DOWNLOADS("downloads desc"), RELEVANCE("_score desc") }

object ArchiveQuery {
    /**
     * Date only: published 1930 or earlier. Changed 2026-10-17 after the Pixel 6 walkthrough: uploader licence tags
     * are not trusted (modern books tagged public domain by their uploaders showed up in the filtered view).
     */
    const val PUBLIC_DOMAIN = "year:[* TO ${PublicDomain.LAST_BOOK_YEAR}]"

    private val identifier = Regex("[A-Za-z0-9._-]+")

    /** archive.org's `language` values per knowledge language: the MARC code and the English name both occur. */
    private val LANGUAGE_TERMS = linkedMapOf("en" to listOf("eng", "English"), "es" to listOf("spa", "Spanish"))

    /**
     * The `language:` clause for a library in [languages] (Plan L3), or null: an English-only library asks as before, with
     * no clause (many English items carry no language). With Spanish: `language:(spa OR Spanish)`, and with English too
     * `language:(eng OR English OR spa OR Spanish)`, in the library's order. Music has no language to ask by.
     */
    fun languageClause(languages: List<String>, kind: ArchiveKind = ArchiveKind.TEXTS): String? {
        if (kind == ArchiveKind.MUSIC || languages.none { it != "en" && it in LANGUAGE_TERMS }) return null
        val terms = languages.distinct().flatMap { LANGUAGE_TERMS[it].orEmpty() }
        return "language:(${terms.joinToString(" OR ")})"
    }

    /**
     * Texts keep Plan 7's date-only filter. An audio kind is filtered by the rolling recording range for this [year]; a
     * filtered audio kind without [ArchiveKind.datedRecordings] (spoken word) has nothing it may show, so it throws,
     * as does a [shelf] of another kind. [text] matches titles and creators only (matched against every field, items that
     * merely mention the words came up), each word in either one, so "origin of species darwin" finds Darwin's book.
     * An audio kind's unfiltered search covers [ArchiveKind.wideBase]. Ask for the results in [sortFor]'s order.
     */
    fun build(
        text: String,
        shelf: ArchiveShelf?,
        filtered: Boolean,
        kind: ArchiveKind = ArchiveKind.TEXTS,
        year: Int = currentYear(),
        /** The library's languages, main first (Plan L3): they add a `language:` clause and the shelves' Spanish words. */
        languages: List<String> = listOf("en"),
    ): String {
        require(shelf == null || shelf.kind == kind) { "Shelf ${shelf?.name} isn't a ${kind.noun} shelf" }
        require(!filtered || kind == ArchiveKind.TEXTS || kind.datedRecordings) {
            "archive.org ${kind.noun} have no recording date to filter by"
        }
        val words = titleOrCreator(text)
        return buildString {
            append(if (!filtered && words != null) kind.wideBase else kind.base)
            if (words != null) append(" AND (").append(words).append(')')
            if (shelf != null && shelf.clause.isNotEmpty()) append(" AND ").append(shelf.clause(languages))
            languageClause(languages, kind)?.let { append(" AND ").append(it) }
            if (filtered) append(" AND ").append(PublicDomain.clause(kind, year))
        }
    }

    fun isValidIdentifier(id: String): Boolean = identifier.matches(id) && !id.startsWith(".")

    /** A search for words comes in archive.org's relevance order; a shelf, or text with no word in it, by downloads. */
    fun sortFor(text: String): ArchiveSort = if (titleOrCreator(text) == null) ArchiveSort.DOWNLOADS else ArchiveSort.RELEVANCE

    /**
     * [text]'s words and quoted phrases, each asked of the title or the creator, or null when it has none. AND, OR, NOT
     * and a leading minus keep their meaning, with OR between groups of words: left bare, archive.org reads
     * `a AND b OR c` as something looser. All other query syntax is dropped: archive.org answers a stray `:`, `/`
     * or `&` with an error, and a parenthesis could close the group early. So are quotes that don't pair up.
     */
    private fun titleOrCreator(text: String): String? {
        // A word starting with a straight apostrophe ('tis) is an error too; the curly one finds the same items.
        var plain = text.replace(SYNTAX, " ").replace('\'', '\u2019')
        if (plain.count { it == '"' } % 2 != 0) plain = plain.replace('"', ' ')
        val groups = mutableListOf(mutableListOf<String>())
        var not = false
        for (token in TOKEN.findAll(plain).map { it.value }) {
            when {
                token == "AND" -> Unit
                token == "OR" -> { groups.add(mutableListOf()); not = false }
                token == "NOT" -> not = true
                token.any(Char::isLetterOrDigit) -> {
                    val word = token.trim('-')
                    val exclude = if (not || token.startsWith('-')) "NOT " else ""
                    groups.last().add("$exclude(title:($word) OR creator:($word))")
                    not = false
                }
            }
        }
        val asked = groups.filter { it.isNotEmpty() }
        return asked.joinToString(" OR ") { words ->
            words.joinToString(" AND ").let { if (asked.size > 1 && words.size > 1) "($it)" else it }
        }.ifEmpty { null }
    }

    /** Characters archive.org's query parser or its backend fails on, less the quote, the minus and the `*` wildcard. */
    private val SYNTAX = Regex("""[+&|!(){}\[\]^~?:;\\/<>=%`]""")
    private val TOKEN = Regex("-?\"[^\"]*\"|[^\\s\"]+")
}
