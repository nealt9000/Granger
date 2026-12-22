package app.granger.music

import app.granger.R
import app.granger.core.library.Track
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MusicTabTest {
    @Test fun albumsArtistsSongsComeFirstAndAlbumsIsTheDefault() {
        assertThat(MusicTab.entries.map { it.title }).containsExactly(
            R.string.music_tab_albums, R.string.music_tab_artists, R.string.music_tab_songs,
            R.string.music_tab_genres, R.string.music_tab_playlists, R.string.music_tab_folders,
        ).inOrder()
        assertThat(MusicTab.DEFAULT).isEqualTo(MusicTab.ALBUMS)
    }

    // Plan LV Task 4: Songs, Albums and Artists A–Z with the letter strip.

    @Test fun eachShelfsSortsAndWhichOnesFileUnderLetters() {
        assertThat(SongSort.entries.filter { it.byName }).containsExactly(SongSort.TITLE, SongSort.ARTIST, SongSort.ALBUM).inOrder()
        assertThat(AlbumSort.entries.map { it.label }).containsExactly(app.granger.UiText.Res("music_sort_title"), app.granger.UiText.Res("music_sort_artist"), app.granger.UiText.Res("music_sort_year"), app.granger.UiText.Res("music_sort_original_year")).inOrder()
        assertThat(AlbumSort.entries.filter { it.byName }).containsExactly(AlbumSort.TITLE, AlbumSort.ARTIST).inOrder()
    }

    /** [n] songs: some with articles, digits or accents, over albums of ten and artists of fifty. */
    private fun library(n: Int): List<Track> = (0 until n).map { i ->
        val word = WORDS[i % WORDS.size]
        val title = when (i % 7) {
            0 -> "The $word ${i / WORDS.size}"
            1 -> "${i % 100} $word"
            2 -> "Émile's $word"
            else -> "$word ${i / WORDS.size}"
        }
        song("t$i", title = title, album = "A ${WORDS[(i / 10) % WORDS.size]} album ${i / 10}", albumArtists = "The ${WORDS[(i / 50) % WORDS.size]} Band ${i / 50}",
            genres = WORDS[i % 9], folder = "Music/${i / 100}/", trackNo = i % 10 + 1, date = "${1950 + i % 70}", addedAt = i.toLong())
    }

    @Test fun songsFileUnderTheirTitleArtistOrAlbumLetter() {
        val tracks = listOf(
            song("o", title = "The Odyssey", album = "Zen", albumArtists = "The Who"),
            song("n", title = "1984", album = "Abbey Road", albumArtists = "Beatles").copy(sortArtist = "Beatles, The"),
            song("e", title = "Émile", album = "An Evening", albumArtists = "ABBA"),
        ) + library(40)
        val byTitle = MusicCatalog.songSections(tracks, SongSort.TITLE)
        fun letter(sections: app.granger.library.shelf.ShelfSections<Track>, id: String) = sections.items.first { it.value.id == "track:phone:$id" }.letter
        assertThat(letter(byTitle, "o")).isEqualTo("O")
        assertThat(letter(byTitle, "n")).isEqualTo("#")
        assertThat(letter(byTitle, "e")).isEqualTo("E")
        assertThat(byTitle.letters.last()).isEqualTo("#")
        val byArtist = MusicCatalog.songSections(tracks, SongSort.ARTIST)
        assertThat(letter(byArtist, "o")).isEqualTo("W")
        assertThat(letter(byArtist, "n")).isEqualTo("B")
        val byAlbum = MusicCatalog.songSections(tracks, SongSort.ALBUM)
        assertThat(letter(byAlbum, "e")).isEqualTo("E")
        assertThat(letter(byAlbum, "o")).isEqualTo("Z")
        assertThat(MusicCatalog.songSections(tracks, SongSort.YEAR).lettered).isFalse()
        assertThat(MusicCatalog.songSections(tracks, SongSort.DATE_ADDED).lettered).isFalse()
    }

    @Test fun albumsSortByTitleArtistThenYearOrYear() {
        val tracks = listOf(
            song("a", album = "The Wall", albumArtists = "Pink Floyd", date = "1979"),
            song("b", album = "Animals", albumArtists = "Pink Floyd", date = "1977"),
            song("c", album = "Abbey Road", albumArtists = "The Beatles", date = "1969"),
            song("d", album = "1999", albumArtists = "Prince", date = "1982"),
            song("e", album = "Kind of Blue", albumArtists = "Miles Davis", date = "1959").copy(sortAlbumArtist = "Davis, Miles"),
        )
        fun titles(sort: AlbumSort) = MusicCatalog.albumSections(tracks, sort).items.map { it.value.title }
        assertThat(titles(AlbumSort.TITLE)).containsExactly("Abbey Road", "Animals", "Kind of Blue", "The Wall", "1999").inOrder()
        // Beatles (B), Davis (D), Pink Floyd by year, Prince.
        assertThat(titles(AlbumSort.ARTIST)).containsExactly("Abbey Road", "Kind of Blue", "Animals", "The Wall", "1999").inOrder()
        assertThat(titles(AlbumSort.YEAR)).containsExactly("Kind of Blue", "Abbey Road", "Animals", "The Wall", "1999").inOrder()
        // Android Auto lists albums by the same title key.
        assertThat(MusicCatalog.albumsByTitle(MusicCatalog.albums(tracks), tracks).map { it.title })
            .containsExactly("Abbey Road", "Animals", "Kind of Blue", "The Wall", "1999").inOrder()
    }

    @Test fun artistsGenresAndFoldersSkipALeadingArticle() {
        val tracks = listOf(
            song("1", albumArtists = "The Who", genres = "The Blues", folder = "The Kinks/"),
            song("2", albumArtists = "ABBA", genres = "Rock", folder = "ABBA/"),
            song("3", albumArtists = "Uriah Heep", genres = "Ambient", folder = "Zappa/"),
        )
        assertThat(MusicCatalog.artists(tracks).map { it.name }).containsExactly("ABBA", "Uriah Heep", "The Who").inOrder()
        assertThat(MusicCatalog.artistSections(tracks).items.map { it.letter }).containsExactly("A", "U", "W").inOrder()
        assertThat(MusicCatalog.genres(tracks).map { it.name }).containsExactly("Ambient", "The Blues", "Rock").inOrder()
        assertThat(MusicCatalog.folders(tracks).map { it.name }).containsExactly("ABBA", "The Kinks", "Zappa").inOrder()
    }

    // GRA-132: original dates, and sorts on every tab.

    @Test fun originalYearSortsReissuesByTheirFirstReleaseAndFallsBackToTheDate() {
        val tracks = listOf(
            song("a", album = "Dark Side", albumArtists = "Pink Floyd", date = "2011-09-26").copy(originalDate = "1973-03-01"),
            song("b", album = "Animals", albumArtists = "Pink Floyd", date = "1977"),
            song("c", album = "Undated", albumArtists = "Nobody"),
            song("d", album = "Pet Sounds", albumArtists = "The Beach Boys", date = "1966").copy(originalDate = "1966-05-16"),
            song("e", album = "Bare", albumArtists = "Someone").copy(originalDate = "1970"),
        )
        fun albums(sort: AlbumSort) = MusicCatalog.albumSections(tracks, sort).items.map { it.value.title }
        assertThat(albums(AlbumSort.ORIGINAL_YEAR)).containsExactly("Pet Sounds", "Bare", "Dark Side", "Animals", "Undated").inOrder()
        assertThat(albums(AlbumSort.YEAR)).containsExactly("Pet Sounds", "Animals", "Dark Side", "Bare", "Undated").inOrder()
        assertThat(MusicCatalog.sortSongs(tracks, SongSort.ORIGINAL_YEAR).map { it.album })
            .containsExactly("Pet Sounds", "Bare", "Dark Side", "Animals", "Undated").inOrder()
        assertThat(MusicCatalog.sortSongs(tracks, SongSort.YEAR).last { it.date.isNotEmpty() }.album).isEqualTo("Dark Side")

        val shown = MusicCatalog.albums(tracks).associate { it.title to MusicCatalog.shownYear(it) }
        assertThat(shown["Dark Side"]).isEqualTo(app.granger.UiText.Res("music_year_originally", "2011", "1973"))
        assertThat(shown["Animals"]).isEqualTo(app.granger.UiText.Raw("1977"))
        assertThat(shown["Pet Sounds"]).isEqualTo(app.granger.UiText.Raw("1966"))
        assertThat(shown["Bare"]).isEqualTo(app.granger.UiText.Raw("1970"))
        assertThat(shown["Undated"]).isNull()
    }

    @Test fun artistsGenresAndFoldersSortByCountThenName() {
        val tracks = listOf(
            song("1", album = "One", albumArtists = "Ann", genres = "Rock", folder = "A/"),
            song("2", album = "Two", albumArtists = "Ann", genres = "Jazz", folder = "B/"),
            song("3", album = "Three", albumArtists = "Bob", genres = "Jazz", folder = "C/"),
            song("4", album = "Three", albumArtists = "Bob", genres = "Ambient", folder = "C/"),
            song("5", album = "Three", albumArtists = "Bob", genres = "Jazz", folder = "C/"),
            song("6", album = "Four", albumArtists = "Al", genres = "Jazz", folder = "B/"),
        )
        fun artists(sort: ArtistSort) = MusicCatalog.artistSections(tracks, sort).items.map { it.value.name }
        assertThat(artists(ArtistSort.TITLE)).containsExactly("Al", "Ann", "Bob").inOrder()
        assertThat(artists(ArtistSort.ALBUMS)).containsExactly("Ann", "Al", "Bob").inOrder()
        assertThat(artists(ArtistSort.SONGS)).containsExactly("Bob", "Ann", "Al").inOrder()
        // Letter headers come with a long shelf, and only by name.
        val many = (1..40).map { song("m$it", album = "M$it", albumArtists = "Artist $it") }
        assertThat(MusicCatalog.artistSections(many, ArtistSort.TITLE).lettered).isTrue()
        assertThat(MusicCatalog.artistSections(many, ArtistSort.SONGS).lettered).isFalse()
        assertThat(MusicCatalog.genres(tracks, GroupSort.SONGS).map { it.name }).containsExactly("Jazz", "Ambient", "Rock").inOrder()
        assertThat(MusicCatalog.folders(tracks, GroupSort.SONGS).map { it.path }).containsExactly("C/", "B/", "A/").inOrder()
    }

    @Test fun playlistsSortByNameNewestOrLastChanged() {
        val lists = listOf(
            app.granger.core.library.Playlist(1, "A", createdAt = 10, updatedAt = 40),
            app.granger.core.library.Playlist(2, "B", createdAt = 30, updatedAt = 30),
            app.granger.core.library.Playlist(3, "C", createdAt = 20, updatedAt = 50),
        )
        fun ids(sort: PlaylistSort) = MusicCatalog.playlists(lists, sort).map { it.id }
        assertThat(ids(PlaylistSort.TITLE)).containsExactly(1L, 2L, 3L).inOrder()
        assertThat(ids(PlaylistSort.CREATED)).containsExactly(2L, 3L, 1L).inOrder()
        assertThat(ids(PlaylistSort.UPDATED)).containsExactly(3L, 1L, 2L).inOrder()
    }

    @Test fun fiveThousandSongsAreShelvedInUnder200Ms() {
        val tracks = library(5_000)
        fun build() {
            for (sort in SongSort.entries) MusicCatalog.songSections(tracks, sort)
            MusicCatalog.albumSections(tracks, AlbumSort.TITLE)
            MusicCatalog.artistSections(tracks)
        }
        val coldMs = timed { build() } // every sort once, cold; then warm, as a phone's second visit would be
        val songsMs = timed { MusicCatalog.songSections(tracks, SongSort.TITLE) }
        val allMs = timed { MusicCatalog.songSections(tracks, SongSort.TITLE); MusicCatalog.albumSections(tracks, AlbumSort.TITLE); MusicCatalog.artistSections(tracks) }
        println("5,000 tracks: every sort cold $coldMs ms; Songs by title $songsMs ms; Songs, Albums and Artists $allMs ms")
        val shelf = MusicCatalog.songSections(tracks, SongSort.TITLE)
        assertThat(shelf.items).hasSize(5_000)
        assertThat(shelf.letters.last()).isEqualTo("#")
        assertThat(songsMs).isLessThan(200L)
        assertThat(allMs).isLessThan(200L)
    }

    private fun timed(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }

    private companion object {
        val WORDS = listOf(
            "Apple", "Blue", "Crimson", "Dawn", "Echo", "Falcon", "Garden", "Harbour", "Iris", "Jasmine", "Kettle", "Lantern", "Meadow",
            "Night", "Ocean", "Pine", "Quarry", "River", "Stone", "Thunder", "Umber", "Valley", "Willow", "Xylo", "Yarrow", "Zephyr",
        )
    }
}
