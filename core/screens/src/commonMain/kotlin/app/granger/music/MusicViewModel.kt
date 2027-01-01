package app.granger.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.granger.UiText
import app.granger.core.library.AlbumSummary
import app.granger.core.library.Albums
import app.granger.core.library.CollectionRow
import app.granger.core.library.MediaLibrary
import app.granger.core.library.MediaNames
import app.granger.core.library.PackStatus
import app.granger.core.library.Playlist
import app.granger.core.library.PlaylistItem
import app.granger.core.library.Playlists
import app.granger.core.library.Shelf
import app.granger.core.library.Shelves
import app.granger.core.library.Track
import app.granger.core.player.NowPlaying
import app.granger.core.player.PlaySource
import app.granger.core.player.PlayerHub
import app.granger.core.player.PlayerUi
import app.granger.core.downloads.DownloadRecord
import app.granger.core.library.ShelfKey
import app.granger.library.shelf.ShelfChoices
import app.granger.library.shelf.ShelfKind
import app.granger.library.shelf.ShelfSections
import app.granger.library.shelf.ShelfView
import app.granger.library.shelf.sortNamed
import app.granger.library.shelf.sortedByShelfKey
import app.granger.library.shelf.toggled
import app.granger.library.shownName
import app.granger.media.MediaDownloads
import app.granger.sources.ItemStatus
import app.granger.core.library.ConcurrentCache
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// Shared since Plan I6 Task 2: Music's tabs and pages on both phones. Android's screens draw them as before.

const val UNKNOWN_GENRE = MediaNames.UNKNOWN_GENRE

/** How the Songs tab is ordered; [byName] sorts file under letters (Plan LV Decision 4). */
enum class SongSort(val label: UiText.Res, val byName: Boolean) {
    TITLE(UiText.Res("music_sort_title"), true), ARTIST(UiText.Res("music_sort_artist"), true), ALBUM(UiText.Res("music_sort_album"), true),
    YEAR(UiText.Res("music_sort_year"), false), ORIGINAL_YEAR(UiText.Res("music_sort_original_year"), false),
    DATE_ADDED(UiText.Res("music_sort_date_added"), false),
}

/** How the Albums tab is ordered (Plan LV Decision 5): by title, by artist then year then title, by year, or by original year. */
enum class AlbumSort(val label: UiText.Res, val byName: Boolean) {
    TITLE(UiText.Res("music_sort_title"), true), ARTIST(UiText.Res("music_sort_artist"), true), YEAR(UiText.Res("music_sort_year"), false),
    ORIGINAL_YEAR(UiText.Res("music_sort_original_year"), false),
}

/** How the Artists tab is ordered (GRA-132): by name, or those with the most albums or songs first. */
enum class ArtistSort(val label: UiText.Res, val byName: Boolean) {
    TITLE(UiText.Res("music_sort_name"), true), ALBUMS(UiText.Res("music_sort_most_albums"), false), SONGS(UiText.Res("music_sort_most_songs"), false),
}

/** How the Genres and Folders tabs are ordered (GRA-132): by name, or those with the most songs first. */
enum class GroupSort(val label: UiText.Res) { TITLE(UiText.Res("music_sort_name")), SONGS(UiText.Res("music_sort_most_songs")) }

/** How the Playlists tab is ordered (GRA-132): by name, or newest or last changed first. */
enum class PlaylistSort(val label: UiText.Res) {
    TITLE(UiText.Res("music_sort_name")), CREATED(UiText.Res("music_sort_newest")), UPDATED(UiText.Res("music_sort_last_changed")),
}

/** How an artist page groups albums, in display order (Auxio). Untyped albums are [ALBUMS]. */
enum class ReleaseGroup(val label: UiText.Res) {
    ALBUMS(UiText.Res("music_release_albums")), EPS(UiText.Res("music_release_eps")), SINGLES(UiText.Res("music_release_singles")),
    COMPILATIONS(UiText.Res("music_release_compilations")), LIVE(UiText.Res("music_release_live")),
    SOUNDTRACKS(UiText.Res("music_release_soundtracks")), OTHERS(UiText.Res("music_release_others")),
}

/** [shelfKey] is the [ShelfKey] the Artists tab sorts and files [name] by (its sort tag when tagged). */
data class ArtistSummary(val name: String, val albumCount: Int, val songCount: Int, val shelfKey: String = ShelfKey.of(name))
data class GenreSummary(val name: String, val songCount: Int)

/** [path] is the track's stored folder (e.g. "Music/Rock/"); [name] is it without the trailing slash. */
data class FolderSummary(val path: String, val name: String, val songCount: Int)

data class AlbumSection(val group: ReleaseGroup, val albums: List<AlbumSummary>)

/**
 * A downloaded album (archive.org) has its [download] state, its files in ([filesDone]) of [filesTotal], and
 * [onRemoveDownload]; a phone album has neither (null).
 */
data class AlbumPage(
    val album: AlbumSummary,
    val tracks: List<Track>,
    val download: ItemStatus? = null,
    val filesDone: Int = 0,
    val filesTotal: Int = 0,
    val onRemoveDownload: (() -> Unit)? = null,
)

/** [sections]: albums they're an album artist of, by release type; [appearsOn]: albums they're only a track artist on. */
data class ArtistPage(val name: String, val sections: List<AlbumSection>, val appearsOn: List<AlbumSummary>, val songs: List<Track>)
data class GenrePage(val name: String, val albums: List<AlbumSummary>, val songs: List<Track>)
data class FolderPage(val path: String, val name: String, val songs: List<Track>)
/** [items] carry their entry ordinals, which [MusicViewModel.moveInPlaylist] and [MusicViewModel.removeFromPlaylist] take. */
data class PlaylistPage(val playlist: Playlist, val items: List<PlaylistItem>) {
    val tracks: List<Track> get() = items.map { it.track }
}

/**
 * One Music page's tabs. Songs, Albums and Artists come as shelves ([songSections], [albumSections],
 * [artistSections]): A–Z under letters when long and sorted by name (Plan LV); [songs], [albums] and [artists] are
 * them in the order shown.
 */
data class MusicUi(
    /** "All music", or the collection's name. */
    val title: UiText,
    val sort: SongSort,
    val songSections: ShelfSections<Track>,
    val albumSort: AlbumSort,
    val albumSections: ShelfSections<AlbumSummary>,
    val artistSections: ShelfSections<ArtistSummary>,
    val genres: List<GenreSummary>,
    val folders: List<FolderSummary>,
    /** Always every playlist: playlists aren't scoped to a collection. */
    val playlists: List<Playlist>,
    val artistSort: ArtistSort = ArtistSort.TITLE,
    val genreSort: GroupSort = GroupSort.TITLE,
    val folderSort: GroupSort = GroupSort.TITLE,
    val playlistSort: PlaylistSort = PlaylistSort.TITLE,
) {
    val songs: List<Track> get() = songSections.items.map { it.value }
    val albums: List<AlbumSummary> get() = albumSections.items.map { it.value }
    val artists: List<ArtistSummary> get() = artistSections.items.map { it.value }
}

/**
 * The music the player holds, as the album page marks it (Plan U2 Decision 8): [trackId] is the current track, [source]
 * the [PlaySource.key] its queue was played from, [playing] whether it's heard; [underVoice] when it plays under the voice.
 */
data class MusicNow(val trackId: String, val source: String, val playing: Boolean, val underVoice: Boolean = false) {
    /** [album]'s queue is playing: its Play becomes Stop. Not under the voice, where Stop would end the reading too. */
    fun playingAlbum(album: AlbumSummary): Boolean = !underVoice && playing && source == MusicSources.album(album).key

    /** [album]'s queue is loaded but paused: its Play resumes it rather than starting over. */
    fun pausedAlbum(album: AlbumSummary): Boolean = !underVoice && !playing && source == MusicSources.album(album).key

    companion object {
        /** Null when no music is loaded. */
        fun of(ui: PlayerUi): MusicNow? = when (val now = ui.now) {
            is NowPlaying.Music -> MusicNow(now.track.id, now.source, ui.playing)
            is NowPlaying.Voice -> now.music?.let { MusicNow(it.track.id, it.source, now.musicPlaying, underVoice = true) }
            else -> null
        }
    }
}

/** `RecentPlay` keys and titles for what a play started from. */
object MusicSources {
    const val ALBUM = "album:"
    const val PLAYLIST = "playlist:"
    const val ARTIST = "artist:"
    const val GENRE = "genre:"
    const val FOLDER = "folder:"
    const val SONGS = "songs"

    fun album(a: AlbumSummary) = PlaySource("$ALBUM${a.key}", a.title)
    fun playlist(p: Playlist) = PlaySource("$PLAYLIST${p.id}", p.name)
    fun artist(name: String) = PlaySource("$ARTIST$name", name)
    fun genre(name: String) = PlaySource("$GENRE$name", name)
    fun folder(f: FolderPage) = PlaySource("$FOLDER${f.path}", f.name)
    fun songs(title: String) = PlaySource(SONGS, title)

    /** Follows a list's key when it was played inside a collection, before the collection's id; no tag, name or path holds it. */
    private const val IN_COLLECTION = "\u001Fcollection:"

    /**
     * [source] as played inside [collectionId] (null: outside any), so its Recent row replays that collection's songs
     * only. An album sits whole in one collection and a playlist spans them, so their keys stay as they are.
     */
    fun inCollection(source: PlaySource, collectionId: String?): PlaySource =
        if (collectionId == null || source.key.startsWith(ALBUM) || source.key.startsWith(PLAYLIST)) source
        else source.copy(key = "${source.key}$IN_COLLECTION$collectionId")

    /** The collection [key]'s list was played inside; null for all music. */
    fun collectionId(key: String): String? = key.substringAfterLast(IN_COLLECTION, "").ifEmpty { null }

    /** [key] without its collection: "songs", "artist:<name>", … */
    fun listKey(key: String): String = key.substringBeforeLast(IN_COLLECTION)

    /**
     * What a `RecentPlay` row is called: its stored title, except an untagged album's, which follows [Albums.title]
     * (rows saved before untagged albums were named after their folder say "Unknown album").
     */
    fun title(key: String, stored: String): String =
        key.takeIf { it.startsWith(ALBUM) }?.let { Albums.untaggedTitle(it.removePrefix(ALBUM)) } ?: stored

    /** A playlist key's id; null for any other key. */
    fun playlistId(key: String): Long? = key.takeIf { it.startsWith(PLAYLIST) }?.removePrefix(PLAYLIST)?.toLongOrNull()
}

/** Pure browsing logic over music tracks (any status; [MusicViewModel] browses present ones, playlists any). */
object MusicCatalog {
    private const val JOIN = "; "

    /** Artists are matched without regard to case or surrounding space. */
    fun nameKey(name: String): String = MediaNames.nameKey(name)

    /** A track's album artists; with none tagged, its track artists stand in (Auxio). */
    fun albumArtistsOf(t: Track): List<String> = MediaNames.albumArtistsOf(t)

    /** A track's own artists; with none tagged, its album artists stand in. */
    fun trackArtistsOf(t: Track): List<String> = MediaNames.trackArtistsOf(t)

    fun genresOf(t: Track): List<String> = MediaNames.genresOf(t)

    private fun sortName(sort: String, name: String) = sort.ifBlank { name }.lowercase()

    /** Albums as [Albums.summaries] builds them, with the track artists named where no album artist is tagged. */
    fun albums(tracks: List<Track>): List<AlbumSummary> = MediaNames.albums(tracks)

    /** A song's [ShelfKey] by title: its sort tag, else its title (or file name when untitled). */
    fun titleKey(t: Track): String = ShelfKey.of(trackTitle(t), t.sortTitle)
    private fun artistKey(t: Track): String = ShelfKey.of(trackArtistsOf(t).joinToString(JOIN), t.sortArtist)
    private fun albumTitleKey(t: Track): String = ShelfKey.of(Albums.title(t), t.sortAlbum)

    /**
     * [tracks] in [sort]'s order. Title, Artist and Album go A–Z by [ShelfKey] (articles skipped, "#" last), an
     * artist's or an album's songs in album order; Year and Original year oldest first (a song with no original
     * date goes by its date), Date added newest first.
     */
    fun sortSongs(tracks: List<Track>, sort: SongSort): List<Track> {
        val byTitle = compareBy<Track>({ sortName(it.sortTitle, it.title) }, { it.id })
        val inAlbum = compareBy<Track>({ it.disc ?: 1 }, { it.trackNo ?: Int.MAX_VALUE }).then(byTitle)
        return when (sort) {
            SongSort.TITLE -> tracks.sortedByShelfKey(::titleKey, byTitle)
            SongSort.ARTIST -> {
                val album = tracks.associate { it.id to albumTitleKey(it) }
                tracks.sortedByShelfKey(::artistKey, compareBy<Track>({ album[it.id] }, { it.albumKey }).then(inAlbum))
            }
            SongSort.ALBUM -> tracks.sortedByShelfKey(::albumTitleKey, compareBy<Track> { it.albumKey }.then(inAlbum))
            SongSort.YEAR, SongSort.ORIGINAL_YEAR -> {
                val album = tracks.associate { it.id to albumTitleKey(it) }
                val date: (Track) -> String = if (sort == SongSort.YEAR) { t -> t.date.trim() } else { t -> t.originalDate.trim().ifEmpty { t.date.trim() } }
                tracks.sortedWith(compareBy<Track>({ date(it).ifEmpty { "\uFFFF" } }, { album[it.id] }, { it.albumKey }).then(inAlbum))
            }
            SongSort.DATE_ADDED -> tracks.sortedWith(compareByDescending<Track> { it.addedAt }.then(byTitle))
        }
    }

    /** The Songs tab: [tracks] sorted by [sort], under the letters of the sort's key when it has them. */
    fun songSections(tracks: List<Track>, sort: SongSort): ShelfSections<Track> {
        val letterKey: (Track) -> String = when (sort) {
            SongSort.ARTIST -> ::artistKey
            SongSort.ALBUM -> ::albumTitleKey
            else -> ::titleKey
        }
        return ShelfSections.of(sortSongs(tracks, sort), sort.byName, key = { it.id }) { ShelfKey.letter(letterKey(it)) }
    }

    /** [albums] (built from [tracks]) A–Z by title, the album's sort tag where it has one. Android Auto lists them so too. */
    fun albumsByTitle(albums: List<AlbumSummary>, tracks: List<Track>): List<AlbumSummary> {
        val keys = albumTitleKeys(albums, tracks)
        return albums.sortedByShelfKey({ keys.getValue(it.key) }, compareBy { it.key })
    }

    private fun albumTitleKeys(albums: List<AlbumSummary>, tracks: List<Track>): Map<String, String> {
        val tags = HashMap<String, String>()
        for (t in tracks) if (t.sortAlbum.isNotBlank()) tags.getOrPut(t.albumKey) { t.sortAlbum }
        return albums.associate { it.key to ShelfKey.of(it.title, tags[it.key]) }
    }

    /**
     * The Albums tab: [tracks]' albums by [sort]. Title A–Z; Artist A–Z by album artist (its sort tag where tagged),
     * then year, then title; Year and Original year (the album's year where no original is tagged) oldest first (undated
     * last), then title. Title and Artist file under letters.
     */
    fun albumSections(tracks: List<Track>, sort: AlbumSort): ShelfSections<AlbumSummary> {
        val albums = albums(tracks)
        val titleKeys = albumTitleKeys(albums, tracks)
        val title = compareBy<AlbumSummary>({ titleKeys[it.key] }, { it.key })
        return when (sort) {
            AlbumSort.TITLE -> ShelfSections.of(albums.sortedByShelfKey({ titleKeys.getValue(it.key) }, compareBy { it.key }), true, key = { it.key }) {
                ShelfKey.letter(titleKeys.getValue(it.key))
            }
            AlbumSort.ARTIST -> {
                val tags = HashMap<String, String>()
                for (t in tracks) if (t.sortAlbumArtist.isNotBlank()) tags.getOrPut(t.albumKey) { t.sortAlbumArtist }
                val artistKeys = albums.associate { it.key to ShelfKey.of(it.albumArtist, tags[it.key]) }
                val sorted = albums.sortedByShelfKey({ artistKeys.getValue(it.key) }, compareBy<AlbumSummary> { it.year.ifEmpty { "\uFFFF" } }.then(title))
                ShelfSections.of(sorted, true, key = { it.key }) { ShelfKey.letter(artistKeys.getValue(it.key)) }
            }
            AlbumSort.YEAR -> ShelfSections.of(albums.sortedWith(compareBy<AlbumSummary> { it.year.ifEmpty { "\uFFFF" } }.then(title)), false, key = { it.key }) { "" }
            AlbumSort.ORIGINAL_YEAR -> ShelfSections.of(
                albums.sortedWith(compareBy<AlbumSummary> { it.originalYear.ifEmpty { it.year }.ifEmpty { "\uFFFF" } }.then(title)), false, key = { it.key },
            ) { "" }
        }
    }

    /** [album]'s year as shown: "1973", or "2011 (originally 1973)" for a reissue tagged with both; null when undated. */
    fun shownYear(album: AlbumSummary): UiText? = when {
        album.year.isEmpty() -> album.originalYear.ifEmpty { null }?.let { UiText.Raw(it) }
        album.originalYear.isEmpty() || album.originalYear == album.year -> UiText.Raw(album.year)
        else -> UiText.Res("music_year_originally", album.year, album.originalYear)
    }

    /**
     * Every album artist and track artist, merged by name. An artist's sort tag is the first from a track naming them
     * alone, else the first of their own parts of a multi-artist track's tag ([MediaNames.sortTagsOf]).
     */
    fun artists(tracks: List<Track>): List<ArtistSummary> {
        class Acc(val name: String) { val albums = HashSet<String>(); var songs = 0; var sort: String? = null; var sharedSort: String? = null }
        val all = LinkedHashMap<String, Acc>()
        fun acc(name: String) = all.getOrPut(nameKey(name)) { Acc(name) }
        fun takeSort(names: List<String>, sortTag: String) = names.zip(MediaNames.sortTagsOf(names, sortTag)).forEach { (name, tag) ->
            val a = acc(name)
            if (names.size == 1) a.sort = a.sort ?: tag else a.sharedSort = a.sharedSort ?: tag
        }
        for (t in tracks) {
            val albumArtists = albumArtistsOf(t)
            albumArtists.forEach { acc(it).albums += t.albumKey }
            takeSort(albumArtists, t.sortAlbumArtist)
            val trackArtists = trackArtistsOf(t)
            trackArtists.forEach { acc(it).songs++ }
            takeSort(trackArtists, t.sortArtist)
        }
        return all.values.map { ArtistSummary(it.name, it.albums.size, it.songs, ShelfKey.of(it.name, it.sort ?: it.sharedSort)) }
            .sortedByShelfKey({ it.shelfKey }, compareBy { it.name })
    }

    /** The Artists tab: A–Z by name (its sort tag where tagged), or by a count, most first, then by name. */
    fun artistSections(tracks: List<Track>, sort: ArtistSort = ArtistSort.TITLE): ShelfSections<ArtistSummary> {
        // Stable sorts: equal counts stay A–Z.
        val sorted = artists(tracks).let { byName ->
            when (sort) {
                ArtistSort.TITLE -> byName
                ArtistSort.ALBUMS -> byName.sortedByDescending { it.albumCount }
                ArtistSort.SONGS -> byName.sortedByDescending { it.songCount }
            }
        }
        return ShelfSections.of(sorted, sort.byName, key = { it.name }) { ShelfKey.letter(it.shelfKey) }
    }

    fun releaseGroup(releaseType: String): ReleaseGroup {
        val tokens = releaseType.lowercase().split(';', '/', ',', '+').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return when {
            tokens.isEmpty() -> ReleaseGroup.ALBUMS
            "compilation" in tokens -> ReleaseGroup.COMPILATIONS
            "soundtrack" in tokens -> ReleaseGroup.SOUNDTRACKS
            "live" in tokens -> ReleaseGroup.LIVE
            tokens.any { it in OTHER_SECONDARY } -> ReleaseGroup.OTHERS
            "ep" in tokens -> ReleaseGroup.EPS
            "single" in tokens -> ReleaseGroup.SINGLES
            "album" in tokens -> ReleaseGroup.ALBUMS
            else -> ReleaseGroup.OTHERS
        }
    }

    private val OTHER_SECONDARY = setOf("remix", "mixtape", "mixtape/street", "dj-mix", "demo", "spokenword", "interview", "audiobook", "audio drama", "broadcast", "other")

    /** Null when no track names [name] as an album or track artist. */
    fun artistPage(name: String, tracks: List<Track>): ArtistPage? {
        val key = nameKey(name)
        val shown = tracks.asSequence().flatMap { albumArtistsOf(it) + trackArtistsOf(it) }.firstOrNull { nameKey(it) == key } ?: return null
        val byAlbum = tracks.groupBy { it.albumKey }
        val own = ArrayList<AlbumSummary>()
        val appears = ArrayList<AlbumSummary>()
        val albums = albums(tracks)
        for (a in albums) {
            val group = byAlbum[a.key].orEmpty()
            when {
                group.any { t -> albumArtistsOf(t).any { nameKey(it) == key } } -> own += a
                group.any { t -> trackArtistsOf(t).any { nameKey(it) == key } } -> appears += a
            }
        }
        val sections = own.groupBy { releaseGroup(it.releaseType) }.entries.sortedBy { it.key.ordinal }.map { (g, list) -> AlbumSection(g, list) }
        val order = albums.withIndex().associate { it.value.key to it.index }
        val songs = tracks.filter { t -> trackArtistsOf(t).any { nameKey(it) == key } }
            .groupBy { it.albumKey }.entries.sortedBy { order[it.key] ?: Int.MAX_VALUE }
            .flatMap { Albums.ordered(it.value) }
        return ArtistPage(shown, sections, appears, songs)
    }

    /** A–Z, or most songs first, then A–Z. */
    fun genres(tracks: List<Track>, sort: GroupSort = GroupSort.TITLE): List<GenreSummary> {
        val counts = LinkedHashMap<String, Pair<String, Int>>()
        for (t in tracks) for (g in genresOf(t)) {
            val k = nameKey(g)
            counts[k] = (counts[k]?.first ?: g) to ((counts[k]?.second ?: 0) + 1)
        }
        return counts.values.map { GenreSummary(it.first, it.second) }.sortedByShelfKey({ ShelfKey.of(it.name) }, compareBy { it.name })
            .let { byName -> if (sort == GroupSort.SONGS) byName.sortedByDescending { it.songCount } else byName }
    }

    fun genrePage(name: String, tracks: List<Track>): GenrePage {
        val key = nameKey(name)
        val inGenre = tracks.filter { t -> genresOf(t).any { nameKey(it) == key } }
        return GenrePage(name, albums(inGenre), sortSongs(inGenre, SongSort.TITLE))
    }

    fun folderName(path: String) = path.trimEnd('/').ifEmpty { path }

    /** A–Z, or most songs first, then A–Z. */
    fun folders(tracks: List<Track>, sort: GroupSort = GroupSort.TITLE): List<FolderSummary> =
        tracks.groupBy { it.folder }.map { (path, group) -> FolderSummary(path, folderName(path), group.size) }
            .sortedByShelfKey({ ShelfKey.of(it.name) }, compareBy { it.path })
            .let { byName -> if (sort == GroupSort.SONGS) byName.sortedByDescending { it.songCount } else byName }

    /** [playlists], which come A–Z ([Playlists.all]), in [sort]'s order. */
    fun playlists(playlists: List<Playlist>, sort: PlaylistSort): List<Playlist> = when (sort) {
        PlaylistSort.TITLE -> playlists
        PlaylistSort.CREATED -> playlists.sortedByDescending { it.createdAt }
        PlaylistSort.UPDATED -> playlists.sortedByDescending { it.updatedAt }
    }

    fun folderPage(path: String, tracks: List<Track>): FolderPage {
        val inFolder = tracks.filter { it.folder == path }
        return FolderPage(path, folderName(path), sortSongs(inFolder, SongSort.ALBUM))
    }

    /** [key]'s album in album order, as the album page lists it; empty when no track has that album key. */
    fun albumTracks(key: String, tracks: List<Track>): List<Track> = Albums.ordered(tracks.filter { it.albumKey == key })

    /**
     * The list a music `RecentPlay` key ([MusicSources]) played, rebuilt from [tracks] as its screen builds it; null
     * when the key isn't a music list or its source is gone. "songs" is every one of [tracks] by title (the Songs tab's
     * default order; the key doesn't record a sort). For a key played inside a collection, [tracks] must already be
     * that collection's ([collectionTracks]). Playlists need their entries: see [MusicSources.playlistId].
     */
    fun sourceTracks(key: String, tracks: List<Track>): List<Track>? {
        val list = MusicSources.listKey(key)
        return when {
            list == MusicSources.SONGS -> sortSongs(tracks, SongSort.TITLE)
            list.startsWith(MusicSources.ALBUM) -> albumTracks(list.removePrefix(MusicSources.ALBUM), tracks)
            list.startsWith(MusicSources.ARTIST) -> artistPage(list.removePrefix(MusicSources.ARTIST), tracks)?.songs
            list.startsWith(MusicSources.GENRE) -> genrePage(list.removePrefix(MusicSources.GENRE), tracks).songs
            list.startsWith(MusicSources.FOLDER) -> folderPage(list.removePrefix(MusicSources.FOLDER), tracks).songs
            else -> null
        }?.takeIf { it.isNotEmpty() }
    }

    /** [tracks] on the albums placed in [row]; none when the collection is gone (null). */
    fun collectionTracks(row: CollectionRow?, tracks: List<Track>): List<Track> {
        val keys = row?.albums.orEmpty().mapTo(HashSet()) { it.key }
        return tracks.filter { it.albumKey in keys }
    }

    /**
     * What to hand the player: only playable (OK) tracks, with the tapped track's index among them. Null when nothing
     * can play, or the tapped track itself is MISSING. [tapped] null starts at the first playable track.
     */
    fun playable(tracks: List<Track>, tapped: Int?): Pair<List<String>, Int>? {
        if (tapped != null && tracks.getOrNull(tapped)?.status != PackStatus.OK) return null
        val ids = tracks.filter { it.status == PackStatus.OK }.map { it.id }
        if (ids.isEmpty()) return null
        val start = if (tapped == null) 0 else tracks.take(tapped).count { it.status == PackStatus.OK }
        return ids to start
    }
}

/**
 * Music browsing: the Auxio-style tabs for [collectionId]'s albums, or for all music when it's null. A
 * collection's songs, albums, artists, genres and folders are those of the albums placed in it ([Shelves.collection]'s
 * `albums`), and so are an artist, genre or folder page's opened from it; what's played there is recorded with the
 * collection ([MusicSources.inCollection]). Playlists are global, and an album page is built with null: an album sits
 * whole in one collection, and moving it to another from its page mustn't empty that page.
 *
 * Browsing shows present tracks only ([Albums.present]): a MISSING track is in no tab or page, and an album, artist,
 * genre or folder with nothing else goes with it. Playlists keep their MISSING songs, dimmed, so the user sees what's
 * gone; nothing is deleted, and a track that returns is back everywhere.
 */
class MusicViewModel(
    val collectionId: String?,
    media: MediaLibrary,
    private val shelves: Shelves,
    private val playlists: Playlists,
    private val hub: PlayerHub,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
    /** The downloads ledger: a downloaded album's progress. */
    downloads: Flow<List<DownloadRecord>> = flowOf(emptyList()),
    /** Removes a downloaded album's files by its group (`MediaDownloader.remove`, run in the app scope). */
    private val remover: (groupId: String) -> Unit = {},
    /** Every tab's remembered sort and the Albums view (Plan LV). */
    private val viewPrefs: ShelfChoices = ShelfChoices(),
    /** Whether the download queue is at work (`Downloads.working`): a group between two files is still downloading. */
    working: Flow<Boolean> = flowOf(true),
) : ViewModel() {
    /** Groups' file counts from their manifests, read once (on [compute]). */
    private val fileCounts = ConcurrentCache<String, Int>()

    /** The media groups' records, and whether the queue is at work. */
    private val mediaRecords: Flow<Pair<List<DownloadRecord>, Boolean>> = combine(
        downloads.map { all -> all.filter { it.groupId?.startsWith(MediaDownloads.PREFIX) == true } }.distinctUntilChanged(), working, ::Pair,
    )

    private data class Sorts(
        val songs: SongSort, val albums: AlbumSort, val artists: ArtistSort, val genres: GroupSort, val folders: GroupSort,
        val playlists: PlaylistSort = PlaylistSort.TITLE,
    )

    private val sorts: Flow<Sorts> = combine(
        viewPrefs.sort(ShelfKind.SONGS), viewPrefs.sort(ShelfKind.ALBUMS), viewPrefs.sort(ShelfKind.ARTISTS),
        viewPrefs.sort(ShelfKind.GENRES), viewPrefs.sort(ShelfKind.FOLDERS),
    ) { songs, albums, artists, genres, folders ->
        Sorts(
            sortNamed(songs, SongSort.TITLE), sortNamed(albums, AlbumSort.TITLE), sortNamed(artists, ArtistSort.TITLE),
            sortNamed(genres, GroupSort.TITLE), sortNamed(folders, GroupSort.TITLE),
        )
    }.combine(viewPrefs.sort(ShelfKind.PLAYLISTS)) { s, lists -> s.copy(playlists = sortNamed(lists, PlaylistSort.TITLE)) }

    /** The Albums tab's view: List (the default) or the cover grid. */
    val albumView: StateFlow<ShelfView> = viewPrefs.view(ShelfKind.ALBUMS)

    private data class Scope(val title: UiText, val tracks: List<Track>)

    private val present: Flow<List<Track>> = media.tracks.map(Albums::present)

    private val scope: Flow<Scope> =
        if (collectionId == null) {
            present.map { Scope(UiText.Res("music_all"), it) }
        } else {
            combine(present, shelves.collection(collectionId)) { tracks, row ->
                Scope(row?.collection?.shownName() ?: UiText.Raw(""), MusicCatalog.collectionTracks(row, tracks))
            }
        }.distinctUntilChanged()

    private val tracks: Flow<List<Track>> = scope.map { it.tracks }.distinctUntilChanged()

    /** Null until loaded. */
    val ui: StateFlow<MusicUi?> = combine(scope, playlists.all, sorts) { s, lists, order ->
        MusicUi(
            title = s.title,
            sort = order.songs,
            songSections = MusicCatalog.songSections(s.tracks, order.songs),
            albumSort = order.albums,
            albumSections = MusicCatalog.albumSections(s.tracks, order.albums),
            artistSections = MusicCatalog.artistSections(s.tracks, order.artists),
            genres = MusicCatalog.genres(s.tracks, order.genres),
            folders = MusicCatalog.folders(s.tracks, order.folders),
            playlists = MusicCatalog.playlists(lists, order.playlists),
            artistSort = order.artists,
            genreSort = order.genres,
            folderSort = order.folders,
            playlistSort = order.playlists,
        )
    }.flowOn(compute).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The Music shelf only: an album moves between Music collections. */
    /** Only a collection the user made can be deleted (GRA-242). */
    val canDeleteCollection: StateFlow<Boolean> =
        (if (collectionId == null) flowOf(false) else shelves.collection(collectionId).map { it?.collection?.userCreated == true })
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Its albums go back to their usual collections; no file is touched. [onDeleted] leaves the screen. */
    fun deleteCollection(onDeleted: () -> Unit) {
        val id = collectionId ?: return
        viewModelScope.launch {
            shelves.deleteCollection(id)
            onDeleted()
        }
    }

    val moveTargets: StateFlow<List<Shelf>> = shelves.shelves
        .map { all -> all.filter { it.mediaType.id == MUSIC_TYPE_ID } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** What the player holds, for the album page's playing mark and its Play/Stop; the position's ticks don't change it. */
    val musicNow: StateFlow<MusicNow?> = hub.ui.map(MusicNow::of).distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MusicNow.of(hub.ui.value))

    /** Every playlist, for "Add to playlist". */
    val allPlaylists: StateFlow<List<Playlist>> =
        playlists.all.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setSort(order: SongSort) = viewPrefs.setSort(ShelfKind.SONGS, order.name)

    fun setAlbumSort(order: AlbumSort) = viewPrefs.setSort(ShelfKind.ALBUMS, order.name)

    fun setArtistSort(order: ArtistSort) = viewPrefs.setSort(ShelfKind.ARTISTS, order.name)

    fun setGenreSort(order: GroupSort) = viewPrefs.setSort(ShelfKind.GENRES, order.name)

    fun setFolderSort(order: GroupSort) = viewPrefs.setSort(ShelfKind.FOLDERS, order.name)

    fun setPlaylistSort(order: PlaylistSort) = viewPrefs.setSort(ShelfKind.PLAYLISTS, order.name)

    fun toggleAlbumView() = viewPrefs.setView(ShelfKind.ALBUMS, albumView.value.toggled())

    fun album(key: String): Flow<AlbumPage?> = combine(tracks, mediaRecords) { all, (records, atWork) ->
        val tracksOf = MusicCatalog.albumTracks(key, all)
        val album = MusicCatalog.albums(tracksOf).firstOrNull() ?: return@combine null
        val group = MediaDownloads.groupOfAlbum(album.key)
        val download = group?.let { g ->
            val count = fileCounts[g] ?: MediaDownloads.manifestFileCount(g, records)?.also { fileCounts[g] = it }
            MediaDownloads.progress(g, records, count, atWork)
        }
        AlbumPage(
            album, tracksOf,
            download = download?.status,
            filesDone = download?.done ?: 0,
            filesTotal = download?.total ?: 0,
            onRemoveDownload = group?.let { g -> { fileCounts.remove(g); remover(g) } },
        )
    }.flowOn(compute)

    /** Null when no song names them; inside a collection an empty page instead, as their last album there may move out. */
    fun artist(name: String): Flow<ArtistPage?> = tracks.map { all ->
        MusicCatalog.artistPage(name, all) ?: collectionId?.let { ArtistPage(name, emptyList(), emptyList(), emptyList()) }
    }.flowOn(compute)
    fun genre(name: String): Flow<GenrePage> = tracks.map { MusicCatalog.genrePage(name, it) }.flowOn(compute)
    fun folder(path: String): Flow<FolderPage> = tracks.map { MusicCatalog.folderPage(path, it) }.flowOn(compute)

    /** Null once the playlist is deleted. */
    fun playlist(id: Long): Flow<PlaylistPage?> = combine(playlists.all, playlists.items(id)) { lists, items ->
        lists.firstOrNull { it.id == id }?.let { PlaylistPage(it, items) }
    }

    /** Plays [tracks] from [tapped] (null: the first playable one), leaving MISSING tracks out of the queue. */
    fun play(tracks: List<Track>, tapped: Int?, source: PlaySource, shuffle: Boolean = false) {
        val (ids, start) = MusicCatalog.playable(tracks, tapped) ?: return
        hub.playTracks(ids, start, shuffle, MusicSources.inCollection(source, collectionId))
    }

    /** The album's Stop: the player stops (not a pause) and empties, its place saved. */
    fun stop() = hub.stop()

    /** The paused album's Play: carries on where it paused. */
    fun resume() = hub.playPause()

    fun playNext(tracks: List<Track>) {
        playableIds(tracks).takeIf { it.isNotEmpty() }?.let(hub::playNext)
    }

    fun addToQueue(tracks: List<Track>) {
        playableIds(tracks).takeIf { it.isNotEmpty() }?.let(hub::addToQueue)
    }

    private fun playableIds(tracks: List<Track>) = tracks.filter { it.status == PackStatus.OK }.map { it.id }

    /** [album]'s tracks in album order, from the current catalog. */
    private suspend fun albumTracks(album: AlbumSummary): List<Track> = MusicCatalog.albumTracks(album.key, tracks.first())

    fun playAlbum(album: AlbumSummary, shuffle: Boolean = false) {
        viewModelScope.launch { play(albumTracks(album), null, MusicSources.album(album), shuffle) }
    }

    fun playNextAlbum(album: AlbumSummary) { viewModelScope.launch { playNext(albumTracks(album)) } }
    fun queueAlbum(album: AlbumSummary) { viewModelScope.launch { addToQueue(albumTracks(album)) } }

    fun addAlbumToPlaylist(playlistId: Long, album: AlbumSummary) {
        viewModelScope.launch { playlists.add(playlistId, albumTracks(album).map { it.id }) }
    }

    fun createPlaylistFromAlbum(name: String, album: AlbumSummary) {
        if (name.isBlank()) return
        viewModelScope.launch { playlists.create(name.trim(), albumTracks(album).map { it.id }) }
    }

    fun createPlaylist(name: String, tracks: List<Track> = emptyList()) {
        if (name.isBlank()) return
        viewModelScope.launch { playlists.create(name.trim(), tracks.map { it.id }) }
    }

    fun addToPlaylist(playlistId: Long, tracks: List<Track>) {
        viewModelScope.launch { playlists.add(playlistId, tracks.map { it.id }) }
    }

    fun renamePlaylist(id: Long, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch { playlists.rename(id, name.trim()) }
    }

    fun deletePlaylist(id: Long) { viewModelScope.launch { playlists.delete(id) } }
    /** [from], [to] and [ordinal] are entry ordinals ([PlaylistItem.ordinal]), not row positions. */
    fun moveInPlaylist(id: Long, from: Int, to: Int) { viewModelScope.launch { playlists.move(id, from, to) } }
    fun removeFromPlaylist(id: Long, ordinal: Int) { viewModelScope.launch { playlists.remove(id, ordinal) } }

    /** The Music collection [album] is placed in, if the shelves have loaded. */
    fun collectionOf(album: AlbumSummary): String? =
        moveTargets.value.flatMap { it.collections }.firstOrNull { row -> row.albums.any { it.key == album.key } }?.collection?.id

    fun moveAlbum(album: AlbumSummary, toCollectionId: String) {
        viewModelScope.launch { shelves.moveAlbum(album, toCollectionId) }
    }

    fun moveAlbumToNewCollection(album: AlbumSummary, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch { shelves.moveAlbum(album, shelves.createCollection(name.trim(), MUSIC_TYPE_ID)) }
    }
}

/** A song's title as shown: its file name when it has none. */
fun trackTitle(t: Track) = t.title.ifBlank { t.uri.substringAfterLast('/') }
