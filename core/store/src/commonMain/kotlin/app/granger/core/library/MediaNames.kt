package app.granger.core.library

/**
 * The artist and genre name rules: how a track's `"; "`-joined tags become names, so the music screens, the media
 * index and Android Auto agree.
 */
object MediaNames {
    /** A placeholder like [Albums.UNKNOWN_ARTIST]: the app shows it through its own string. */
    const val UNKNOWN_GENRE = "Unknown genre"
    private const val JOIN = "; "

    /** "; "-joined tag values, trimmed, blanks dropped. */
    fun split(joined: String): List<String> = joined.split(JOIN).map { it.trim() }.filter { it.isNotEmpty() }

    /** A track's album artists; with none tagged, its track artists stand in (Auxio). */
    fun albumArtistsOf(t: Track): List<String> =
        split(t.albumArtists).ifEmpty { split(t.artists) }.ifEmpty { listOf(Albums.UNKNOWN_ARTIST) }

    /** A track's own artists; with none tagged, its album artists stand in. */
    fun trackArtistsOf(t: Track): List<String> =
        split(t.artists).ifEmpty { split(t.albumArtists) }.ifEmpty { listOf(Albums.UNKNOWN_ARTIST) }

    /**
     * Each of [names]' own part of the artist sort tag [sortTag], by position. One name takes the whole tag. Several
     * take one part each, only when the tag has exactly as many parts as there are names; otherwise it can't be told
     * whose part is whose (or it's one combined string), and every name gets null.
     */
    fun sortTagsOf(names: List<String>, sortTag: String): List<String?> {
        val parts = if (names.size == 1) listOf(sortTag.trim()).filter { it.isNotEmpty() } else split(sortTag)
        return if (parts.size == names.size) parts else names.map { null }
    }

    fun genresOf(t: Track): List<String> = split(t.genres).ifEmpty { listOf(UNKNOWN_GENRE) }

    /** Artists are matched without regard to case or surrounding space. */
    fun nameKey(name: String): String = name.trim().lowercase()

    /** Albums as [Albums.summaries] builds them, with the track artists named where no album artist is tagged. */
    fun albums(tracks: List<Track>): List<AlbumSummary> {
        val byKey = tracks.groupBy { it.albumKey }
        return Albums.summaries(tracks).map { a ->
            if (a.albumArtist != Albums.UNKNOWN_ARTIST) a
            else a.copy(albumArtist = byKey[a.key].orEmpty().flatMap(::albumArtistsOf).distinctBy(::nameKey).joinToString(JOIN))
        }
    }
}
