package app.granger.core.library

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaLibraryTest {
    private val db = inMemoryDatabase()
    private var clock = 1_000L
    private val library = RoomMediaLibrary(db, now = { clock })
    private val playback = db.playbackDao()

    @After fun close() = db.close()

    private fun track(
        ref: String,
        origin: MediaOrigin = MediaOrigin.PHONE,
        audiobookId: String? = null,
        title: String = ref,
        durationMs: Long = 60_000L,
        addedAt: Long = clock,
    ) = Track(
        id = "track:${origin.name.lowercase()}:$ref", origin = origin, uri = "content://media/$ref", folder = "Music",
        title = title, album = "Album", albumKey = "album", albumArtists = "Artist", artists = "Artist", composers = "",
        genres = "", disc = 1, trackNo = 1, date = "", originalDate = "", releaseType = "", sortTitle = "",
        sortAlbum = "", sortArtist = "", sortAlbumArtist = "", durationMs = durationMs, rgTrackGain = null,
        rgTrackPeak = null, rgAlbumGain = null, rgAlbumPeak = null, coverPath = null, audiobookId = audiobookId,
        status = PackStatus.OK, addedAt = addedAt,
    )

    private fun audiobook(ref: String, origin: MediaOrigin = MediaOrigin.PHONE, title: String = ref) = Audiobook(
        id = "audiobook:${origin.name.lowercase()}:$ref", origin = origin, sourceRef = ref, title = title,
        author = "Author", narrator = "", description = "", coverPath = null, durationMs = 120_000L,
        status = PackStatus.OK, addedAt = clock,
    )

    /** An audiobook of [files], one chapter per file, plus its file tracks. */
    private fun book(ref: String, files: List<String>, origin: MediaOrigin = MediaOrigin.PHONE): Pair<ScannedAudiobook, List<Track>> {
        val book = audiobook(ref, origin)
        val tracks = files.map { track(it, origin, audiobookId = book.id) }
        return ScannedAudiobook(book, tracks.map { it.id }, tracks.map { it.id to ScannedChapter(it.title, 0L) }) to tracks
    }

    private suspend fun allTracks() = db.mediaDao().tracksOf(MediaOrigin.PHONE) + db.mediaDao().tracksOf(MediaOrigin.LIBRIVOX)
    private suspend fun statusOf(trackId: String) = library.track(trackId)!!.status

    @Test fun syncInsertsThenMarksAbsentRowsMissing() = runTest {
        val (scanned, files) = book("hobbit", listOf("h1", "h2"))
        library.sync(MediaOrigin.PHONE, ScanResult(listOf(track("a"), track("b")) + files, listOf(scanned)))
        assertThat(library.tracks.first().map { it.id }).containsExactly("track:phone:a", "track:phone:b")
        assertThat(library.audiobooks.first().single().status).isEqualTo(PackStatus.OK)
        assertThat(library.chapters(scanned.book.id).first().map { it.trackId }).containsExactly("track:phone:h1", "track:phone:h2").inOrder()

        library.sync(MediaOrigin.PHONE, ScanResult(listOf(track("a")), emptyList()))
        assertThat(statusOf("track:phone:a")).isEqualTo(PackStatus.OK)
        assertThat(statusOf("track:phone:b")).isEqualTo(PackStatus.MISSING)
        assertThat(statusOf("track:phone:h1")).isEqualTo(PackStatus.MISSING)
        assertThat(library.audiobook(scanned.book.id)!!.status).isEqualTo(PackStatus.MISSING)
        assertThat(allTracks()).hasSize(4)
        assertThat(library.chapters(scanned.book.id).first()).hasSize(2)
    }

    /** A source that couldn't be listed: its rows are unknown, so they stay exactly as they were. */
    @Test fun syncLeavesKeptRowsAsTheyAre() = runTest {
        val (scanned, files) = book("hobbit", listOf("h1", "h2"))
        library.sync(MediaOrigin.PHONE, ScanResult(listOf(track("a"), track("b")) + files, listOf(scanned)))
        val before = allTracks().associateBy { it.id }

        val keep = { uri: String -> uri == "content://media/b" || uri == "content://media/h1" }
        library.sync(MediaOrigin.PHONE, ScanResult(listOf(track("a"), track("c")), emptyList()), keep)
        assertThat(library.track("track:phone:b")).isEqualTo(before.getValue("track:phone:b"))
        assertThat(library.track("track:phone:h1")).isEqualTo(before.getValue("track:phone:h1"))
        assertThat(statusOf("track:phone:h2")).isEqualTo(PackStatus.MISSING)
        assertThat(statusOf("track:phone:c")).isEqualTo(PackStatus.OK)
        // The book has a kept file, so it isn't marked missing either.
        assertThat(library.audiobook(scanned.book.id)!!.status).isEqualTo(PackStatus.OK)
        assertThat(library.chapters(scanned.book.id).first()).hasSize(2)
    }

    @Test fun missingRowComingBackIsOkWithStateKept() = runTest {
        val (scanned, files) = book("hobbit", listOf("h1"))
        val full = ScanResult(listOf(track("a")) + files, listOf(scanned))
        library.sync(MediaOrigin.PHONE, full)
        val state = AudiobookState(scanned.book.id, "track:phone:h1", 42_000L, 1.25f, true, 300, false, 5L)
        playback.upsertAudiobookState(state)
        val markId = playback.insertBookmark(AudioBookmark(0, scanned.book.id, "track:phone:h1", 40_000L, "Riddles", "", 6L))
        val listId = playback.insertPlaylist(Playlist(0, "Mix", 7L, 7L))
        playback.insertEntries(listOf(PlaylistEntry(listId, 0, "track:phone:a")))

        library.sync(MediaOrigin.PHONE, ScanResult(emptyList(), emptyList()))
        assertThat(statusOf("track:phone:a")).isEqualTo(PackStatus.MISSING)
        assertThat(library.audiobook(scanned.book.id)!!.status).isEqualTo(PackStatus.MISSING)

        library.sync(MediaOrigin.PHONE, full)
        assertThat(statusOf("track:phone:a")).isEqualTo(PackStatus.OK)
        assertThat(statusOf("track:phone:h1")).isEqualTo(PackStatus.OK)
        assertThat(library.audiobook(scanned.book.id)!!.status).isEqualTo(PackStatus.OK)
        assertThat(playback.audiobookState(scanned.book.id)).isEqualTo(state)
        assertThat(playback.observeBookmarks(scanned.book.id).first().map { it.id }).containsExactly(markId)
        assertThat(playback.entries(listId).map { it.trackId }).containsExactly("track:phone:a")
    }

    @Test fun syncNeverTouchesOtherOrigins() = runTest {
        val (scanned, files) = book("odyssey", listOf("o1"), MediaOrigin.LIBRIVOX)
        library.sync(MediaOrigin.LIBRIVOX, ScanResult(listOf(track("x", MediaOrigin.LIBRIVOX)) + files, listOf(scanned)))
        library.sync(MediaOrigin.PHONE, ScanResult(listOf(track("a")), emptyList()))
        library.sync(MediaOrigin.PHONE, ScanResult(emptyList(), emptyList()))

        assertThat(statusOf("track:librivox:x")).isEqualTo(PackStatus.OK)
        assertThat(statusOf("track:librivox:o1")).isEqualTo(PackStatus.OK)
        assertThat(library.audiobook(scanned.book.id)!!.status).isEqualTo(PackStatus.OK)
        assertThat(library.chapters(scanned.book.id).first()).hasSize(1)
        assertThat(statusOf("track:phone:a")).isEqualTo(PackStatus.MISSING)
    }

    @Test fun emptySyncKeepsEverythingAsMissing() = runTest {
        val (scanned, files) = book("hobbit", listOf("h1", "h2"))
        library.sync(MediaOrigin.PHONE, ScanResult(listOf(track("a")) + files, listOf(scanned)))
        playback.upsertAudiobookState(AudiobookState(scanned.book.id, "track:phone:h2", 1_000L, 1f, false, 0, false, 5L))
        playback.insertBookmark(AudioBookmark(0, scanned.book.id, "track:phone:h1", 500L, "Start", "", 6L))

        library.sync(MediaOrigin.PHONE, ScanResult(emptyList(), emptyList()))

        assertThat(allTracks().map { it.status }).containsExactly(PackStatus.MISSING, PackStatus.MISSING, PackStatus.MISSING)
        assertThat(library.audiobooks.first().map { it.status }).containsExactly(PackStatus.MISSING)
        assertThat(library.chapters(scanned.book.id).first()).hasSize(2)
        assertThat(playback.audiobookState(scanned.book.id)!!.positionMs).isEqualTo(1_000L)
        assertThat(playback.observeBookmarks(scanned.book.id).first()).hasSize(1)
    }

    @Test fun tracksFlowExcludesAudiobookFiles() = runTest {
        val (scanned, files) = book("hobbit", listOf("h1"))
        library.sync(MediaOrigin.PHONE, ScanResult(listOf(track("b", title = "beta"), track("a", title = "Alpha")) + files, listOf(scanned)))
        assertThat(library.tracks.first().map { it.title }).containsExactly("Alpha", "beta").inOrder()
        assertThat(library.track("track:phone:h1")!!.audiobookId).isEqualTo(scanned.book.id)
    }

    @Test fun resyncUpdatesChangedRowsAndKeepsAddedAt() = runTest {
        library.sync(MediaOrigin.PHONE, ScanResult(listOf(track("a", title = "Old", addedAt = 1_000L)), emptyList()))
        clock = 9_000L
        library.sync(MediaOrigin.PHONE, ScanResult(listOf(track("a", title = "New", addedAt = 9_000L)), emptyList()))
        val a = library.track("track:phone:a")!!
        assertThat(a.title).isEqualTo("New")
        assertThat(a.addedAt).isEqualTo(1_000L)
    }

    @Test fun audiobookResyncReplacesChaptersAndKeepsState() = runTest {
        val book = audiobook("hobbit")
        val f1 = track("h1", audiobookId = book.id, durationMs = 100_000L)
        val f2 = track("h2", audiobookId = book.id, durationMs = 50_000L)
        library.sync(MediaOrigin.PHONE, ScanResult(listOf(f1, f2), listOf(ScannedAudiobook(book, listOf(f1.id, f2.id),
            listOf(f1.id to ScannedChapter("Part one", 0L), f2.id to ScannedChapter("Part two", 0L))))))
        val state = AudiobookState(book.id, f2.id, 20_000L, 1f, false, 0, false, 5L)
        playback.upsertAudiobookState(state)

        library.sync(MediaOrigin.PHONE, ScanResult(listOf(f1, f2), listOf(ScannedAudiobook(book.copy(title = "The Hobbit"), listOf(f1.id, f2.id),
            listOf(f1.id to ScannedChapter("Bag End", 0L), f1.id to ScannedChapter("Trolls", 40_000L), f2.id to ScannedChapter("Riddles", 0L))))))

        assertThat(library.chapters(book.id).first()).containsExactly(
            AudiobookChapter(book.id, 0, "Bag End", f1.id, 0L, 40_000L),
            AudiobookChapter(book.id, 1, "Trolls", f1.id, 40_000L, 60_000L),
            AudiobookChapter(book.id, 2, "Riddles", f2.id, 0L, 50_000L),
        ).inOrder()
        assertThat(library.audiobook(book.id)!!.title).isEqualTo("The Hobbit")
        assertThat(playback.audiobookState(book.id)).isEqualTo(state)
    }

    /** Remove on a download: its catalog rows go (no MISSING ghost), music and audiobook alike. */
    @Test fun forgetDeletesCatalogRowsOnly() = runTest {
        val (scanned, files) = book("odyssey", listOf("o1", "o2"), MediaOrigin.LIBRIVOX)
        val song = track("x", MediaOrigin.LIBRIVOX)
        library.sync(MediaOrigin.LIBRIVOX, ScanResult(listOf(song) + files, listOf(scanned)))
        assertThat(library.chapters(scanned.book.id).first()).hasSize(2)

        library.forget(listOf(song.id) + files.map { it.id }, listOf(scanned.book.id))

        assertThat(db.mediaDao().tracksOf(MediaOrigin.LIBRIVOX)).isEmpty()
        assertThat(db.mediaDao().audiobooksOf(MediaOrigin.LIBRIVOX)).isEmpty()
        assertThat(library.chapters(scanned.book.id).first()).isEmpty()
        assertThat(library.tracks.first()).isEmpty()
        assertThat(library.audiobooks.first()).isEmpty()
        // Forgetting what isn't there is a no-op.
        library.forget(listOf(song.id), listOf(scanned.book.id))
        library.forget(emptyList(), emptyList())
    }

    /** Remove, then get again: the same ids find their position, bookmarks and playlist entries waiting. */
    @Test fun forgetKeepsStatesBookmarksAndPlaylistEntries() = runTest {
        val (scanned, files) = book("odyssey", listOf("o1", "o2"), MediaOrigin.LIBRIVOX)
        val song = track("x", MediaOrigin.LIBRIVOX)
        val full = ScanResult(listOf(song) + files, listOf(scanned))
        library.sync(MediaOrigin.LIBRIVOX, full)
        val state = AudiobookState(scanned.book.id, files[1].id, 42_000L, 1.25f, true, 300, false, 5L)
        playback.upsertAudiobookState(state)
        val markId = playback.insertBookmark(AudioBookmark(0, scanned.book.id, files[0].id, 40_000L, "Sirens", "", 6L))
        val listId = playback.insertPlaylist(Playlist(0, "Mix", 7L, 7L))
        playback.insertEntries(listOf(PlaylistEntry(listId, 0, song.id)))

        library.forget(listOf(song.id) + files.map { it.id }, listOf(scanned.book.id))
        assertThat(library.track(song.id)).isNull()
        assertThat(library.audiobook(scanned.book.id)).isNull()
        assertThat(playback.audiobookState(scanned.book.id)).isEqualTo(state)
        assertThat(playback.observeBookmarks(scanned.book.id).first().map { it.id }).containsExactly(markId)
        assertThat(playback.entries(listId).map { it.trackId }).containsExactly(song.id)
        assertThat(playback.observePlaylistTracks(listId).first()).isEmpty()

        clock = 9_000L
        library.sync(MediaOrigin.LIBRIVOX, full)
        assertThat(statusOf(song.id)).isEqualTo(PackStatus.OK)
        assertThat(library.audiobook(scanned.book.id)!!.status).isEqualTo(PackStatus.OK)
        assertThat(library.chapters(scanned.book.id).first().map { it.trackId }).containsExactly(files[0].id, files[1].id).inOrder()
        assertThat(playback.audiobookState(scanned.book.id)).isEqualTo(state)
        assertThat(playback.observeBookmarks(scanned.book.id).first().map { it.id }).containsExactly(markId)
        assertThat(playback.observePlaylistTracks(listId).first().map { it.id }).containsExactly(song.id)
    }

    /** Forget is for removed downloads: phone rows (and other downloaded origins' rows) are never touched, even by id. */
    @Test fun forgetLeavesOtherOriginsAlone() = runTest {
        val (phoneBook, phoneFiles) = book("hobbit", listOf("h1"))
        library.sync(MediaOrigin.PHONE, ScanResult(listOf(track("a")) + phoneFiles, listOf(phoneBook)))
        val (lvBook, lvFiles) = book("odyssey", listOf("o1"), MediaOrigin.LIBRIVOX)
        library.sync(MediaOrigin.LIBRIVOX, ScanResult(lvFiles, listOf(lvBook)))
        val (iaBook, iaFiles) = book("iliad", listOf("i1"), MediaOrigin.ARCHIVE_ORG)
        val iaSong = track("s", MediaOrigin.ARCHIVE_ORG)
        library.sync(MediaOrigin.ARCHIVE_ORG, ScanResult(iaFiles + iaSong, listOf(iaBook)))

        library.forget(listOf("track:phone:a", "track:phone:h1", iaSong.id), listOf(phoneBook.book.id, iaBook.book.id))

        // Phone rows stay, chapters and all.
        assertThat(statusOf("track:phone:a")).isEqualTo(PackStatus.OK)
        assertThat(statusOf("track:phone:h1")).isEqualTo(PackStatus.OK)
        assertThat(library.audiobook(phoneBook.book.id)!!.status).isEqualTo(PackStatus.OK)
        assertThat(library.chapters(phoneBook.book.id).first()).hasSize(1)
        // LibriVox wasn't asked for.
        assertThat(library.audiobook(lvBook.book.id)).isNotNull()
        assertThat(library.chapters(lvBook.book.id).first()).hasSize(1)
        assertThat(library.track(lvFiles.single().id)).isNotNull()
        // Archive.org: only what was named. The book's own file track wasn't, so it stays.
        assertThat(library.track(iaSong.id)).isNull()
        assertThat(library.audiobook(iaBook.book.id)).isNull()
        assertThat(library.chapters(iaBook.book.id).first()).isEmpty()
        assertThat(library.track(iaFiles.single().id)).isNotNull()
    }

    /** A download's files going absent (an unmounted SD card) marks rows MISSING; only [MediaLibrary.forget] deletes. */
    @Test fun syncNeverDeletesForAnyOrigin() = runTest {
        for (origin in MediaOrigin.entries) {
            val (scanned, files) = book("b", listOf("f1"), origin)
            library.sync(origin, ScanResult(listOf(track("t", origin)) + files, listOf(scanned)))
            library.sync(origin, ScanResult(emptyList(), emptyList()))
            assertThat(db.mediaDao().tracksOf(origin).map { it.status }).containsExactly(PackStatus.MISSING, PackStatus.MISSING)
            assertThat(db.mediaDao().audiobooksOf(origin).map { it.status }).containsExactly(PackStatus.MISSING)
            assertThat(library.chapters(scanned.book.id).first()).hasSize(1)
        }
    }
    /** A downloaded album's note is written with its tracks, replaced or dropped by a re-sync, and deleted by forget. */
    @Test fun syncWritesAlbumNotesAndForgetDeletesThem() = runTest {
        val holst = listOf(track("h1", MediaOrigin.ARCHIVE_ORG), track("h2", MediaOrigin.ARCHIVE_ORG)).map { it.copy(albumKey = "|item|archive-org:holst") }
        val wall = track("w1", MediaOrigin.ARCHIVE_ORG).copy(albumKey = "|item|archive-org:wall")
        val holstNote = AlbumNote("|item|archive-org:holst", "LSO, 1922–24.")
        library.sync(MediaOrigin.ARCHIVE_ORG, ScanResult(holst + wall, emptyList(), listOf(holstNote, AlbumNote(wall.albumKey, "Pink Floyd."))))
        assertThat(library.albumNotes.first()).containsExactly(holstNote, AlbumNote(wall.albumKey, "Pink Floyd."))

        // Re-sync: Holst's note changes, the Wall's description is gone from its manifest.
        library.sync(MediaOrigin.ARCHIVE_ORG, ScanResult(holst + wall, emptyList(), listOf(holstNote.copy(description = "London, 1922–24."))))
        assertThat(library.albumNotes.first()).containsExactly(holstNote.copy(description = "London, 1922–24."))

        // An absent album keeps its note, as its MISSING rows stay.
        library.sync(MediaOrigin.ARCHIVE_ORG, ScanResult(listOf(wall), emptyList()))
        assertThat(library.albumNotes.first()).hasSize(1)
        // A phone sync never touches downloaded albums' notes.
        library.sync(MediaOrigin.PHONE, ScanResult(listOf(track("a")), emptyList()))
        assertThat(library.albumNotes.first()).hasSize(1)

        // Forgetting one of the album's tracks keeps the note; forgetting the last deletes it.
        library.forget(listOf(holst[0].id), emptyList())
        assertThat(library.albumNotes.first()).hasSize(1)
        library.forget(listOf(holst[1].id), emptyList())
        assertThat(library.albumNotes.first()).isEmpty()
    }

    /** GRA-135: a cover the user chose outlives rescans, and going back finds the files' own. */
    @Test fun aChosenCoverSurvivesARescanAndGivesWayToTheFilesOwn() = runTest {
        val (scanned, files) = book("hobbit", listOf("h1", "h2"))
        fun scan(cover: String) = ScanResult(
            listOf(files[0], files[1].copy(coverPath = cover)),
            listOf(scanned.copy(book = scanned.book.copy(coverPath = cover))),
        )
        val id = scanned.book.id
        library.sync(MediaOrigin.PHONE, scan("/files/media-covers/old.jpg"))
        val chosen = "/files/media-covers/chosen/x.jpg"
        library.setAudiobookCover(id, chosen)
        assertThat(library.audiobooks.first().single().coverPath).isEqualTo(chosen)

        library.sync(MediaOrigin.PHONE, scan("/files/media-covers/new.jpg"))
        assertThat(library.audiobook(id)!!.coverPath).isEqualTo(chosen)
        assertThat(library.coverPaths()).containsExactly(chosen, "/files/media-covers/new.jpg")

        // Gone and back: still the chosen one.
        library.sync(MediaOrigin.PHONE, ScanResult(emptyList(), emptyList()))
        library.sync(MediaOrigin.PHONE, scan("/files/media-covers/new.jpg"))
        assertThat(library.audiobook(id)!!.coverPath).isEqualTo(chosen)

        library.setAudiobookCover(id, null)
        assertThat(library.audiobook(id)!!.coverPath).isEqualTo("/files/media-covers/new.jpg")
        // An unchosen cover follows the files again.
        library.sync(MediaOrigin.PHONE, scan("/files/media-covers/newer.jpg"))
        assertThat(library.audiobook(id)!!.coverPath).isEqualTo("/files/media-covers/newer.jpg")
    }
}
