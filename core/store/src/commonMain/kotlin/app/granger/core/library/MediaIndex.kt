package app.granger.core.library

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * An artist found by [MediaIndex.search], an album artist or a track artist (as the Music tab's Artists lists them):
 * [albumCount] of the present albums their page lists, their own and those they appear on, and one of the covers.
 */
data class ArtistHit(val name: String, val albumCount: Int, val coverPath: String?)

/** [MediaIndex.search]'s groups, each best first. */
data class MediaResults(
    val artists: List<ArtistHit> = emptyList(),
    val albums: List<AlbumSummary> = emptyList(),
    val songs: List<Track> = emptyList(),
    val audiobooks: List<Audiobook> = emptyList(),
) {
    val isEmpty: Boolean get() = artists.isEmpty() && albums.isEmpty() && songs.isEmpty() && audiobooks.isEmpty()
}

/** An album or audiobook with the text Research and Auto need about it. */
data class MediaWork(
    val id: String,                 // "album:<albumKey>" or the audiobook id
    val isAlbum: Boolean,
    val title: String,
    val creator: String,            // album artist or author
    val composers: List<String>, val narrators: List<String>, val genres: List<String>,
    val year: String,
    val partTitles: List<String>,   // songs in album order, or chapters
    val description: String,
    val origin: MediaOrigin,
    val coverPath: String?,
    val partIds: List<String> = emptyList(), // beside partTitles: the track ids, or "chapter:<ordinal>" for an audiobook
)

/**
 * An in-memory index over the present media rows (MISSING ones are left out), rebuilt on [compute] whenever the rows
 * change. Shared by Search, Research and Android Auto's search. A call made after a change has reached the index waits
 * for its rebuild, so it never answers from the rows before it.
 *
 * Matching: text is folded and split into words ([MediaText]). Every query word must equal a word of the item, except
 * the last, which may be a prefix of one ("the plan" finds *The Planets*). Score: per query word, the best-weighted
 * field it matched (title 3; album, artist, album artist, composer, author, narrator 2; track or chapter titles and
 * genres 1; description 0.5), plus 2 when the query's words, in order, appear among the title's words (punctuation aside). Ties by title, then id.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaIndex(media: MediaLibrary, scope: CoroutineScope, private val compute: CoroutineDispatcher = Dispatchers.Default) {
    /** The library changes seen so far; set as each arrives, before its build. */
    @Volatile private var arrived = 0L

    /** The last snapshot built, and the change ([arrived]) it holds; null until the first. */
    private val built = MutableStateFlow<Built?>(null)

    init {
        scope.launch(compute) {
            combine(media.tracks, media.audiobooks, media.allChapters, media.albumNotes) { tracks, books, chapters, notes ->
                Inputs(tracks, books, chapters, notes, change = ++arrived)
            }
                .mapLatest { inputs ->
                    // A build that fails keeps the last snapshot (or an empty one). Each build is published, even one
                    // overtaken by the next change, so steady changes never hold a waiting caller for long.
                    val snapshot = try {
                        build(inputs)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        warn(e)
                        built.value?.snapshot ?: EMPTY
                    }
                    built.value = Built(snapshot, inputs.change)
                }
                .catch { e ->
                    // The library flow failed: no more builds, so callers get the last snapshot and never hang.
                    warn(e)
                    built.value = Built(built.value?.snapshot ?: EMPTY, Long.MAX_VALUE)
                }
                .collect()
        }
    }

    /** A snapshot holding every change that had arrived when this was called. */
    private suspend fun current(): Snapshot {
        val wanted = arrived
        return built.first { it != null && it.change >= wanted }!!.snapshot
    }

    suspend fun search(query: String, artists: Int = 3, albums: Int = 5, songs: Int = 8, audiobooks: Int = 5): MediaResults {
        val words = MediaText.words(query)
        if (words.isEmpty()) return MediaResults()
        val phrase = words.joinToString(" ")
        val s = current()
        // Scanning every document is the caller's cost otherwise, and Search calls from the main thread.
        return withContext(compute) { MediaResults(
            artists = rank(s.artists, words, prefixLast = true, phrase, artists),
            albums = rank(s.albums, words, prefixLast = true, phrase, albums),
            songs = rank(s.songs, words, prefixLast = true, phrase, songs),
            audiobooks = rank(s.audiobooks, words, prefixLast = true, phrase, audiobooks),
        ) }
    }

    /** Albums and audiobooks whose text holds every word of [words] as whole words (Research's gate), best first. */
    suspend fun works(words: List<String>, limit: Int): List<MediaWork> {
        val folded = words.flatMap(MediaText::words)
        if (folded.isEmpty() || limit <= 0) return emptyList()
        val s = current()
        val phrase = folded.joinToString(" ")
        return withContext(compute) { rank(s.works, folded, prefixLast = false, phrase, limit) }
    }

    /** The present album ("album:<albumKey>") or audiobook (its id) with this id; null when it's gone or MISSING. */
    suspend fun work(id: String): MediaWork? = current().workById[id]

    /** Chapter [ordinal] of a present audiobook, for playing a cited chapter from its start. */
    suspend fun chapter(audiobookId: String, ordinal: Int): AudiobookChapter? =
        current().chapters[audiobookId]?.firstOrNull { it.ordinal == ordinal }?.takeIf { audiobookId in current().workById }

    /** The album holding track [trackId], for a song's address that doesn't name its album. */
    suspend fun workWithPart(trackId: String): MediaWork? = current().works.firstOrNull { trackId in it.value.partIds }?.value

    private class Inputs(val tracks: List<Track>, val books: List<Audiobook>, val chapters: List<AudiobookChapter>, val notes: List<AlbumNote>, val change: Long)

    private class Built(val snapshot: Snapshot, val change: Long)

    /** A field's words, stored once, folded. */
    private class Field(val words: Set<String>, val weight: Double) {
        fun matches(word: String, prefix: Boolean) = word in words || (prefix && words.any { it.startsWith(word) })
    }

    private class Doc<T>(val id: String, val title: String, val fields: List<Field>, val value: T) {
        val titleWords = MediaText.words(title).joinToString(" ")
        val sortTitle = title.lowercase()
    }

    private class Snapshot(
        val artists: List<Doc<ArtistHit>>,
        val albums: List<Doc<AlbumSummary>>,
        val songs: List<Doc<Track>>,
        val audiobooks: List<Doc<Audiobook>>,
        val works: List<Doc<MediaWork>>,
        val workById: Map<String, MediaWork>,
        val chapters: Map<String, List<AudiobookChapter>> = emptyMap(),
    )

    private fun <T> rank(docs: List<Doc<T>>, words: List<String>, prefixLast: Boolean, phrase: String, limit: Int): List<T> {
        if (limit <= 0) return emptyList()
        return docs.mapNotNull { doc -> score(doc, words, prefixLast, phrase)?.let { doc to it } }
            .sortedWith(compareByDescending<Pair<Doc<T>, Double>> { it.second }.thenBy { it.first.sortTitle }.thenBy { it.first.id })
            .take(limit)
            .map { it.first.value }
    }

    private fun score(doc: Doc<*>, words: List<String>, prefixLast: Boolean, phrase: String): Double? {
        var total = 0.0
        for ((i, word) in words.withIndex()) {
            val prefix = prefixLast && i == words.lastIndex
            var best = 0.0
            for (f in doc.fields) if (f.weight > best && f.matches(word, prefix)) best = f.weight
            if (best == 0.0) return null
            total += best
        }
        if (phrase.isNotEmpty() && phrase in doc.titleWords) total += PHRASE
        return total
    }

    private fun build(inputs: Inputs): Snapshot {
        val music = inputs.tracks.filter { it.audiobookId == null }
        val present = Albums.present(music)
        val byAlbum = present.groupBy { it.albumKey }.mapValues { Albums.ordered(it.value) }
        val notes = inputs.notes.associate { it.albumKey to it.description }

        val songs = present.map { t ->
            Doc(t.id, t.title, listOf(
                field(TITLE, t.title),
                field(NAME, listOf(Albums.title(t)) + MediaNames.trackArtistsOf(t) + MediaNames.albumArtistsOf(t) + MediaNames.split(t.composers)),
                field(PART, MediaNames.split(t.genres)),
            ), t)
        }

        val albums = mutableListOf<Doc<AlbumSummary>>()
        val works = mutableListOf<Doc<MediaWork>>()
        for (a in MediaNames.albums(music)) {
            val tracks = byAlbum[a.key].orEmpty()
            if (tracks.isEmpty()) continue
            val composers = tracks.flatMap { MediaNames.split(it.composers) }.distinctBy(MediaNames::nameKey)
            val genres = tracks.flatMap { MediaNames.split(it.genres) }.distinctBy(MediaNames::nameKey)
            val description = notes[a.key].orEmpty()
            val fields = listOf(
                field(TITLE, a.title),
                field(NAME, tracks.flatMap { MediaNames.albumArtistsOf(it) + MediaNames.trackArtistsOf(it) } + composers),
                field(PART, tracks.map { it.title } + genres),
                field(ABOUT, description),
            )
            val id = "$ALBUM${a.key}"
            albums += Doc(id, a.title, fields, a)
            works += Doc(id, a.title, fields, MediaWork(
                id = id, isAlbum = true, title = a.title, creator = a.albumArtist, composers = composers, narrators = emptyList(),
                genres = genres, year = a.year, partTitles = tracks.map { it.title }, description = description,
                origin = tracks.first().origin, coverPath = a.coverPath, partIds = tracks.map { it.id },
            ))
        }

        class Artist(val name: String, val weight: Double) { val albums = HashSet<String>(); var cover: String? = null }
        val artists = LinkedHashMap<String, Artist>()
        fun credit(name: String, t: Track, weight: Double) {
            if (name == Albums.UNKNOWN_ARTIST) return
            val artist = artists.getOrPut(MediaNames.nameKey(name)) { Artist(name, weight) }
            artist.albums += t.albumKey
            if (artist.cover == null) artist.cover = t.coverPath
        }
        // Album artists first: their name's spelling and own cover win, and on an equal match they rank above artists
        // who only appear on others' albums.
        for (tracks in byAlbum.values) for (t in tracks) for (name in MediaNames.albumArtistsOf(t)) credit(name, t, TITLE)
        for (tracks in byAlbum.values) for (t in tracks) for (name in MediaNames.trackArtistsOf(t)) credit(name, t, NAME)
        val artistDocs = artists.map { (key, a) ->
            Doc("$ARTIST$key", a.name, listOf(field(a.weight, a.name)), ArtistHit(a.name, a.albums.size, a.cover))
        }

        val chapters = inputs.chapters.groupBy { it.audiobookId }
        val books = mutableListOf<Doc<Audiobook>>()
        for (b in inputs.books) {
            // Missing or damaged: not searched, cited or opened, as the player won't play it (AudiobooksViewModel.playableBook).
            if (b.status != PackStatus.OK) continue
            val sorted = chapters[b.id].orEmpty().sortedBy { it.ordinal }
            val parts = sorted.map { it.title }
            val fields = listOf(
                field(TITLE, b.title),
                field(NAME, MediaNames.split(b.author) + MediaNames.split(b.narrator)),
                field(PART, parts),
                field(ABOUT, b.description),
            )
            books += Doc(b.id, b.title, fields, b)
            works += Doc(b.id, b.title, fields, MediaWork(
                id = b.id, isAlbum = false, title = b.title, creator = b.author, composers = emptyList(),
                narrators = MediaNames.split(b.narrator), genres = emptyList(), year = "", partTitles = parts,
                description = b.description, origin = b.origin, coverPath = b.coverPath,
                partIds = sorted.map { "$CHAPTER${it.ordinal}" },
            ))
        }

        return Snapshot(artistDocs, albums, songs, books, works, works.associate { it.id to it.value }, chapters)
    }

    private companion object {
        const val ALBUM = "album:"
        const val CHAPTER = "chapter:"
        const val ARTIST = "artist:"
        const val TITLE = 3.0
        const val NAME = 2.0
        const val PART = 1.0
        const val ABOUT = 0.5
        const val PHRASE = 2.0
        val EMPTY = Snapshot(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyMap())

        fun warn(e: Throwable) {
            logWarn("Media index build failed", e)
        }
        fun field(weight: Double, text: String) = Field(MediaText.words(text).toSet(), weight)
        fun field(weight: Double, texts: List<String>) = Field(texts.flatMapTo(HashSet()) { MediaText.words(it) }, weight)
    }
}
