package app.granger.core.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeMediaSource
import androidx.media3.test.utils.FakeTimeline
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.RobolectricUtil.runMainLooperUntil
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.granger.core.library.AudioBookmark
import app.granger.core.library.Audiobook
import app.granger.core.library.AudiobookChapter
import app.granger.core.library.AudiobookState
import app.granger.core.library.LibraryDatabase
import app.granger.core.library.MediaLibrary
import app.granger.core.library.MediaOrigin
import app.granger.core.library.PackStatus
import app.granger.core.library.PlaybackDao
import app.granger.core.library.RoomMediaLibrary
import app.granger.core.library.Track
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The engine on a TestExoPlayer: FakeClock time, fake renderers (Robolectric has no codecs), and either the real
 * fixtures from testdata/audio (`file://`, read by the real extractors) or long synthetic files (`fake://<ms>/<name>`,
 * a FakeMediaSource) where a test needs more than the fixtures' 2.5–3 s.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayerEngineTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    // Direct executors: every DAO call completes on the calling (main) thread, so a save is in the db at once.
    private val db = Room.inMemoryDatabaseBuilder(context, LibraryDatabase::class.java)
        .allowMainThreadQueries()
        .setQueryExecutor { it.run() }
        .setTransactionExecutor { it.run() }
        .build()
    private val media = RoomMediaLibrary(db)
    private val playback = db.playbackDao()
    private val prefs = context.getSharedPreferences("player-test", Context.MODE_PRIVATE)
    private val clock = FakeClock(1_000_000_000L, true)
    private val focus = FakeFocusRequester()
    private val engines = mutableListOf<PlayerEngine>()

    @After fun tearDown() {
        engines.forEach { it.release(save = false) }
        db.close()
    }

    // ---- fixtures and helpers ----

    private fun fixture(name: String): String =
        Uri.fromFile(File(javaClass.classLoader!!.getResource(name)!!.toURI())).toString()

    private fun track(ref: String, uri: String, durationMs: Long, audiobookId: String? = null, album: String = "Album") = Track(
        id = "track:phone:$ref", origin = MediaOrigin.PHONE, uri = uri, folder = "Music", title = ref, album = album,
        albumKey = "artist|${album.lowercase()}", albumArtists = "Artist", artists = "Artist", composers = "", genres = "",
        disc = 1, trackNo = 1, date = "", originalDate = "", releaseType = "", sortTitle = "", sortAlbum = "",
        sortArtist = "", sortAlbumArtist = "", durationMs = durationMs, rgTrackGain = null, rgTrackPeak = null,
        rgAlbumGain = null, rgAlbumPeak = null, coverPath = null, audiobookId = audiobookId, status = PackStatus.OK,
        addedAt = 0L,
    )

    /** Five real fixture files as music tracks; returns their ids in order. */
    private fun musicFixtures(): List<String> {
        val tracks = listOf(
            track("g1", fixture("gapless-1.mp3"), 2_500),
            track("g2", fixture("gapless-2.mp3"), 2_500),
            track("tagged", fixture("tagged.mp3"), 2_500),
            track("untagged", fixture("untagged.mp3"), 2_500),
            track("chapters", fixture("chapters.mp3"), 3_000),
        )
        runBlocking { db.mediaDao().upsertTracks(tracks) }
        return tracks.map { it.id }
    }

    /** A book of synthetic files, one chapter per file. */
    private fun fakeBook(ref: String, vararg fileMs: Long): Audiobook {
        val id = "audiobook:phone:$ref"
        val files = fileMs.mapIndexed { i, ms -> track("$ref-$i", "fake://$ms/$ref-$i", ms, audiobookId = id) }
        val chapters = files.mapIndexed { i, t -> AudiobookChapter(id, i, "Chapter ${i + 1}", t.id, 0L, t.durationMs) }
        return saveBook(id, ref, files, chapters)
    }

    /** chapters.mp3 as a one-file book with its three 1 s chapters. */
    private fun chapterBook(): Audiobook {
        val id = "audiobook:phone:chapters"
        val file = track("chapters-file", fixture("chapters.mp3"), 3_000, audiobookId = id)
        val chapters = listOf("One", "Two", "Three").mapIndexed { i, title ->
            AudiobookChapter(id, i, title, file.id, i * 1_000L, 1_000L)
        }
        return saveBook(id, "chapters", listOf(file), chapters)
    }

    private fun saveBook(id: String, title: String, files: List<Track>, chapters: List<AudiobookChapter>): Audiobook {
        val book = Audiobook(id, MediaOrigin.PHONE, title, title, "Author", "", "", null, files.sumOf { it.durationMs }, PackStatus.OK, 0L)
        runBlocking {
            db.mediaDao().upsertTracks(files)
            db.mediaDao().upsertAudiobooks(listOf(book))
            db.mediaDao().insertChapters(chapters)
        }
        return book
    }

    private fun newEngine(
        replayGain: ReplayGainProcessor? = null,
        requester: FocusRequester = focus,
        clock: FakeClock = this.clock,
        media: MediaLibrary = this.media,
        playback: PlaybackDao = this.playback,
        artwork: (String) -> Uri = { Uri.fromFile(File(it)) },
    ): PlayerEngine {
        val player = TestExoPlayerBuilder(context).setClock(clock).setMediaSourceFactory(TestSources(context)).build()
        return PlayerEngine(
            player = player, media = media, playback = playback, prefs = prefs, focus = FocusPolicy(requester),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), writer = Dispatchers.Unconfined,
            random = Random(7), replayGain = replayGain, artwork = artwork,
        ).also { engines += it }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * Where each later load starts, as (file, position), read as the playlist is set. For a book that plays: its position
     * after idle() isn't its start, as the auto-advancing clock can move on meanwhile.
     */
    private fun loadPositions(engine: PlayerEngine): List<Pair<Int, Long>> {
        val starts = mutableListOf<Pair<Int, Long>>()
        engine.player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED && !timeline.isEmpty) {
                    starts += engine.player.currentMediaItemIndex to engine.player.currentPosition
                }
            }
        })
        return starts
    }

    /**
     * A position read on the app thread can trail the playback thread by one 10 ms work step (ExoPlayer's estimate at
     * the moment of a pause or stop), so saved positions are compared within that.
     */
    private fun assertNear(actual: Long, expected: Long) =
        assertThat(actual).isIn(com.google.common.collect.Range.closed(expected - 20, expected + 20))

    private fun bookState(id: String) = runBlocking { playback.audiobookState(id) }

    private val ExoPlayer.mediaIds get() = (0 until mediaItemCount).map { getMediaItemAt(it).mediaId }

    /** The item ids in the order ExoPlayer will play them (its shuffle order when shuffle is on). */
    private val ExoPlayer.playedIds: List<String>
        get() {
            val t = currentTimeline
            val out = mutableListOf<String>()
            var i = t.getFirstWindowIndex(shuffleModeEnabled)
            while (i != C.INDEX_UNSET) {
                out += getMediaItemAt(i).mediaId
                i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, shuffleModeEnabled)
            }
            return out
        }

    // ---- the plan's tests ----

    @Test fun audiobookPositionSavedOnPauseAndEveryFiveSeconds() {
        val book = fakeBook("long", 60_000)
        val saves = mutableListOf<AudiobookState>()
        val engine = newEngine(playback = object : PlaybackDao by playback {
            override suspend fun upsertAudiobookState(state: AudiobookState) {
                saves += state
                playback.upsertAudiobookState(state)
            }
        })
        engine.playAudiobook(book.id)

        // Every save is recorded as it happens, and nothing stops the playback thread on the way. untilPosition() would:
        // it holds the thread between reading its position and publishing it, and the auto-advancing clock can jump
        // seconds ahead while the thread wakes. A save on time in that gap gets the old position (6,990 at 10 s).
        runMainLooperUntil { saves.size >= 3 }
        val (start, first, second) = saves
        assertNear(start.positionMs, 0)
        assertNear(first.positionMs, 5_000)
        assertNear(second.positionMs, 10_000)
        assertThat(first.updatedAt - start.updatedAt).isEqualTo(5_000L)
        assertThat(second.updatedAt - first.updatedAt).isEqualTo(5_000L)

        val ticked = saves.size
        engine.playPause()
        idle()
        assertThat(engine.player.playWhenReady).isFalse()
        assertThat(saves.size).isGreaterThan(ticked)
        assertThat(bookState(book.id)!!.positionMs).isEqualTo(engine.player.currentPosition)
    }

    @Test fun restoresAudiobookAfterServiceRecreated() {
        val book = fakeBook("hobbit", 30_000, 30_000)
        val first = newEngine()
        first.playAudiobook(book.id)
        idle()
        run(first.player).untilPosition(1, 8_000)
        first.release(save = false)                  // killed: no pause, no stop save
        val saved = bookState(book.id)!!
        assertThat(saved.trackId).isEqualTo("track:phone:hobbit-1")
        assertThat(8_000L - saved.positionMs).isAtMost(5_000L)

        val second = newEngine()
        second.restore()
        idle()
        run(second.player).untilState(Player.STATE_READY)
        val now = second.ui.value.now as NowPlaying.Book
        assertThat(now.book.id).isEqualTo(book.id)
        assertThat(now.chapter.ordinal).isEqualTo(1)
        assertThat(second.player.playWhenReady).isFalse()
        assertThat(second.player.currentMediaItemIndex).isEqualTo(1)
        assertThat(second.player.currentPosition).isEqualTo(saved.positionMs)

        clock.advanceTime(120_000)                  // two minutes away: auto-rewind 3 s on resume
        // The seek the rewind makes, not the position after idle(): the auto-advancing clock plays on for as long as
        // the machine takes to idle (2.3 s on a CI runner, 2026-12-20).
        val seeks = mutableListOf<Long>()
        second.player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) seeks += new.positionMs
            }
        })
        second.playPause()
        idle()
        assertThat(second.player.playWhenReady).isTrue()
        assertThat(seeks).containsExactly(saved.positionMs - 3_000)
        assertThat(second.player.currentPosition).isAtLeast(saved.positionMs - 3_000)
    }

    @Test fun switchingToMusicAndBackLosesNoAudiobookPosition() {
        val ids = musicFixtures()
        val book = fakeBook("dune", 60_000)
        val engine = newEngine()
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(0, 12_345)

        engine.playTracks(ids, 0, false, PlaySource("album:x", "X"))
        idle()
        assertNear(bookState(book.id)!!.positionMs, 12_345L)
        assertThat(engine.ui.value.now).isInstanceOf(NowPlaying.Music::class.java)
        run(engine.player).untilPosition(1, 500)

        engine.playAudiobook(book.id)
        idle()
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(0)
        assertThat(engine.player.currentPosition).isEqualTo(bookState(book.id)!!.positionMs)   // away under 10 s: no rewind
        assertThat(runBlocking { playback.musicState() }!!.index).isEqualTo(1)
    }

    @Test fun transientFocusLossPausesAndResumesWithRewind() {
        val book = fakeBook("call", 60_000)
        val engine = newEngine()
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(0, 20_000)

        focus.change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertThat(engine.player.playWhenReady).isFalse()
        val paused = bookState(book.id)!!.positionMs
        assertNear(paused, 20_000L)

        clock.advanceTime(60_000)
        focus.change(AudioManager.AUDIOFOCUS_GAIN)
        assertThat(engine.player.playWhenReady).isTrue()
        assertThat(engine.player.currentPosition).isEqualTo(paused - 3_000)
    }

    // ---- focus through the real SystemFocusRequester (only AudioManager is Robolectric's) ----

    private val audio get() = shadowOf(context.getSystemService(AudioManager::class.java))

    /** A focus change as AudioManager delivers it: to the listener of our last request, posted on the main looper. */
    private fun systemFocusChange(engine: PlayerEngine, change: Int) {
        val listener = audio.lastAudioFocusRequest.listener
        Handler(Looper.getMainLooper()).post { listener.onAudioFocusChange(change) }
        run(engine.player).untilPendingCommandsAreFullyHandled()
    }

    /** The walkthrough's phone call: -2 as it rang, then 1 about 5 s later; the notification and Bluetooth path too. */
    @Test fun phoneCallThroughTheSystemFocusPathResumes() {
        val book = fakeBook("ring", 60_000)
        val engine = newEngine(requester = SystemFocusRequester(context))
        val session = MediaSession.Builder(context, SessionPlayer(engine.player, engine)).build()
        try {
            engine.playAudiobook(book.id)
            idle()
            run(engine.player).untilPosition(0, 20_000)

            systemFocusChange(engine, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertThat(engine.player.playWhenReady).isFalse()
            val paused = engine.player.currentPosition
            clock.advanceTime(5_000)

            systemFocusChange(engine, AudioManager.AUDIOFOCUS_GAIN)
            assertThat(engine.player.playWhenReady).isTrue()
            assertThat(engine.player.currentPosition).isAtLeast(paused - 20)   // paused under 10 s: no rewind
        } finally {
            session.release()
        }
    }

    /** Pause pressed (notification, lock screen, Bluetooth) during a call: the end of the call doesn't play. */
    @Test fun userPauseDuringATransientLossCancelsTheResume() {
        val book = fakeBook("hush", 60_000)
        val engine = newEngine(requester = SystemFocusRequester(context))
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(0, 5_000)

        systemFocusChange(engine, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        SessionPlayer(engine.player, engine).pause()
        idle()
        systemFocusChange(engine, AudioManager.AUDIOFOCUS_GAIN)
        assertThat(engine.player.playWhenReady).isFalse()
    }

    /**
     * Play pressed while a call holds focus: the system answers DELAYED (we accept a delayed gain), it stays paused,
     * and the end of the call (GAIN on that request) plays. Before, the refused request had replaced the one the GAIN
     * would have come to, so nothing resumed.
     */
    @Test fun playDuringACallPlaysWhenTheCallEnds() {
        val book = fakeBook("hold", 60_000)
        val engine = newEngine(requester = SystemFocusRequester(context))
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(0, 5_000)

        systemFocusChange(engine, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_DELAYED)
        engine.playPause()
        idle()
        assertThat(audio.lastAudioFocusRequest.audioFocusRequest.acceptsDelayedFocusGain()).isTrue()
        assertThat(engine.player.playWhenReady).isFalse()

        systemFocusChange(engine, AudioManager.AUDIOFOCUS_GAIN)
        assertThat(engine.player.playWhenReady).isTrue()
    }

    /** A notification talks over us (-3, then 1): the volume drops, then comes back, and playback never stops. */
    @Test fun duckThroughTheSystemFocusPathRestoresTheVolume() {
        val ids = musicFixtures()
        val engine = newEngine(requester = SystemFocusRequester(context))
        engine.playTracks(ids, 0, false, PlaySource("songs", "Songs"))
        idle()
        run(engine.player).untilPosition(0, 500)

        systemFocusChange(engine, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertThat(engine.player.volume).isLessThan(1f)
        assertThat(engine.player.playWhenReady).isTrue()
        systemFocusChange(engine, AudioManager.AUDIOFOCUS_GAIN)
        assertThat(engine.player.volume).isEqualTo(1f)
        assertThat(engine.player.playWhenReady).isTrue()
    }

    /** Play pressed during a call asks the system again; refused, it stays paused instead of playing over the call. */
    @Test fun playDuringATransientLossAsksForFocusAgain() {
        val book = fakeBook("midcall", 60_000)
        val engine = newEngine()
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(0, 5_000)

        focus.change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertThat(engine.player.playWhenReady).isFalse()
        val before = focus.requests
        focus.grant = false                          // the call is still on
        engine.playPause()
        idle()
        assertThat(focus.requests).isEqualTo(before + 1)
        assertThat(engine.player.playWhenReady).isFalse()

        focus.grant = true                           // the call ended (or the other app let go)
        engine.playPause()
        assertThat(focus.requests).isEqualTo(before + 2)
        assertThat(engine.player.playWhenReady).isTrue()
    }

    // ---- GRA-136: focus follows the mode ----

    private val focusContentType get() = audio.lastAudioFocusRequest.audioFocusRequest.audioAttributes.contentType

    /** Music, an audiobook, music again, all without losing focus: the system is told speech or music each time. */
    @Test fun switchingModeAsksForFocusWithTheNewContentType() {
        val ids = musicFixtures()
        val book = fakeBook("switch", 60_000)
        val engine = newEngine(requester = SystemFocusRequester(context))
        engine.playTracks(ids, 0, false, PlaySource("songs", "Songs"))
        idle()
        run(engine.player).untilPosition(0, 500)
        assertThat(focusContentType).isEqualTo(AudioAttributes.CONTENT_TYPE_MUSIC)

        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(0, 1_000)
        assertThat(focusContentType).isEqualTo(AudioAttributes.CONTENT_TYPE_SPEECH)
        assertThat(engine.player.playWhenReady).isTrue()

        engine.activate(PlayerMode.MUSIC)
        idle()
        assertThat(focusContentType).isEqualTo(AudioAttributes.CONTENT_TYPE_MUSIC)
        assertThat(engine.player.playWhenReady).isTrue()

        // The new request is the live one: a call still pauses, and its end resumes.
        systemFocusChange(engine, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertThat(engine.player.playWhenReady).isFalse()
        systemFocusChange(engine, AudioManager.AUDIOFOCUS_GAIN)
        assertThat(engine.player.playWhenReady).isTrue()
    }

    /** Pause and play, or another song, in the same mode keeps the focus we hold: no needless request. */
    @Test fun sameModeKeepsTheFocusItHolds() {
        val ids = musicFixtures()
        val engine = newEngine()
        engine.playTracks(ids, 0, false, PlaySource("songs", "Songs"))
        idle()
        run(engine.player).untilPosition(0, 500)
        engine.playPause()
        idle()
        engine.playPause()
        idle()
        engine.playTracks(ids, 1, false, PlaySource("songs", "Songs"))
        idle()
        assertThat(focus.requests).isEqualTo(1)
    }

    /** Switched while a prompt ducks us: the new request ends the duck (the old one's GAIN never comes), so the volume is full. */
    @Test fun switchingModeWhileDuckedRestoresTheVolume() {
        val ids = musicFixtures()
        val book = fakeBook("ducked", 60_000)
        val engine = newEngine(requester = SystemFocusRequester(context))
        engine.playTracks(ids, 0, false, PlaySource("songs", "Songs"))
        idle()
        run(engine.player).untilPosition(0, 500)
        systemFocusChange(engine, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertThat(engine.player.volume).isLessThan(1f)

        engine.playAudiobook(book.id)
        idle()
        assertThat(engine.player.playWhenReady).isTrue()
        assertThat(engine.player.volume).isEqualTo(1f)
    }

    /** A change already on its way to the replaced request when the mode switched isn't about the new one. */
    @Test fun aLateChangeForTheReplacedRequestIsIgnored() {
        val ids = musicFixtures()
        val book = fakeBook("late", 60_000)
        val engine = newEngine(requester = SystemFocusRequester(context))
        engine.playTracks(ids, 0, false, PlaySource("songs", "Songs"))
        idle()
        run(engine.player).untilPosition(0, 500)
        val replaced = audio.lastAudioFocusRequest.listener

        engine.playAudiobook(book.id)
        idle()
        replaced.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        idle()
        assertThat(engine.player.playWhenReady).isTrue()
    }

    @Test fun permanentFocusLossStaysPaused() {
        val book = fakeBook("other", 60_000)
        val engine = newEngine()
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(0, 5_000)

        focus.change(AudioManager.AUDIOFOCUS_LOSS)
        assertThat(engine.player.playWhenReady).isFalse()
        assertThat(focus.held).isFalse()
        focus.change(AudioManager.AUDIOFOCUS_GAIN)
        idle()
        assertThat(engine.player.playWhenReady).isFalse()
        assertNear(bookState(book.id)!!.positionMs, 5_000L)
    }

    @Test fun queueIsOnePlaylist() {
        val ids = musicFixtures()
        val engine = newEngine()
        engine.playTracks(ids, 2, false, PlaySource("songs", "Songs"))
        idle()
        assertThat(engine.player.mediaItemCount).isEqualTo(ids.size)
        assertThat(engine.player.mediaIds).isEqualTo(ids)
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(2)
        assertThat(engine.queue.value.map { it.id }).isEqualTo(ids)

        run(engine.player).untilStartOfMediaItem(3)   // advances inside the one playlist
        idle()
        assertThat(engine.player.mediaItemCount).isEqualTo(ids.size)
        assertThat((engine.ui.value.now as NowPlaying.Music).track.id).isEqualTo(ids[3])
    }

    @Test fun sleepTimerPausesAtEndOfChapter() {
        val book = chapterBook()
        val engine = newEngine()
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilState(Player.STATE_READY)
        engine.startSleepTimer(SleepSetting.EndOfChapter)
        idle()
        assertThat(engine.ui.value.sleepRemainingMs).isNotNull()

        run(engine.player).untilPlayWhenReadyIs(false)
        assertThat(engine.player.currentPosition).isIn(com.google.common.collect.Range.closed(1_000L, 1_300L))
        assertThat(engine.player.volume).isEqualTo(1f)
        assertThat(engine.ui.value.sleepRemainingMs).isNull()
        assertThat(bookState(book.id)!!.positionMs).isEqualTo(engine.player.currentPosition)
    }

    @Test fun recentPlayWrittenOnStart() {
        val ids = musicFixtures()
        val book = fakeBook("recent", 10_000)
        val engine = newEngine()
        engine.playTracks(ids, 0, false, PlaySource("album:artist|album", "Album"))
        idle()
        engine.playAudiobook(book.id)
        idle()
        val plays = runBlocking { playback.observeRecentPlays(10).first() }
        assertThat(plays.map { it.key to it.title }).containsExactly(book.id to "recent", "album:artist|album" to "Album")
        plays.forEach { assertThat(it.playedAt).isIn(com.google.common.collect.Range.closed(1_000_000_000L, clock.currentTimeMillis())) }
    }

    // ---- pins for this design ----

    /** A save that comes before the restored seek has landed writes nothing, so it can't put 0 over the real position. */
    @Test fun noSaveBeforeTheRestoreSeekCompletes() {
        val book = fakeBook("guard", 60_000)
        val first = newEngine()
        first.playAudiobook(book.id)
        idle()
        run(first.player).untilPosition(0, 9_000)
        first.playPause()
        idle()
        first.release(save = false)
        val saved = bookState(book.id)!!
        assertNear(saved.positionMs, 9_000L)

        clock.advanceTime(5_000)
        val second = newEngine()
        second.restore()
        second.release(save = true)                 // destroyed before the restore is ready: STOP must not write
        idle()
        assertThat(bookState(book.id)).isEqualTo(saved)
    }

    @Test fun nextUnderRepeatOneAdvancesButAutoAdvanceRepeats() {
        val ids = musicFixtures()
        val engine = newEngine()
        engine.playTracks(ids, 0, false, PlaySource("songs", "Songs"))
        idle()
        engine.cycleRepeat(); engine.cycleRepeat()   // off → all → one
        idle()
        assertThat((engine.ui.value.now as NowPlaying.Music).repeat).isEqualTo(2)
        assertThat(engine.player.repeatMode).isEqualTo(Player.REPEAT_MODE_ONE)

        engine.next()
        idle()
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(1)

        run(engine.player).untilPositionDiscontinuityWithReason(Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(1)
    }

    @Test fun exoPlayerShuffleOrderMatchesTheQueue() {
        val ids = musicFixtures()
        val engine = newEngine()
        engine.playTracks(ids, 3, true, PlaySource("songs", "Songs"))
        idle()
        assertThat(engine.player.shuffleModeEnabled).isTrue()
        assertThat(engine.player.mediaIds).isEqualTo(ids)      // items stay in original order
        assertThat(engine.player.playedIds).isEqualTo(engine.queue.value.map { it.id })
        assertThat(engine.player.playedIds.first()).isEqualTo(ids[3])

        engine.setShuffle(false)
        idle()
        assertThat(engine.player.playedIds).isEqualTo(ids)
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(3)
    }

    @Test fun queueEditsDoNotRebuildThePlaylist() {
        val ids = musicFixtures()
        val extra = listOf(track("x", fixture("tagged.flac"), 2_500), track("y", fixture("tagged.ogg"), 2_500))
        runBlocking { db.mediaDao().upsertTracks(extra) }
        val engine = newEngine()
        engine.playTracks(ids, 0, true, PlaySource("songs", "Songs"))
        idle()
        run(engine.player).untilPosition(0, 1_000)
        // Paused for the edits: idling the looper while the run helper holds the playback thread would let the fake
        // clock race ahead and trip ExoPlayer's stuck-player check.
        engine.playPause(); idle()
        val current = engine.player.currentMediaItem!!.mediaId
        val position = engine.player.currentPosition
        val transitions = mutableListOf<Int>()
        engine.player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { transitions += reason }
        })

        engine.moveInQueue(1, 3); idle()
        engine.removeFromQueue(2); idle()
        engine.playNext(listOf(extra[0].id)); idle()
        engine.addToQueue(listOf(extra[1].id)); idle()

        assertThat(transitions).isEmpty()
        assertThat(engine.player.currentMediaItem!!.mediaId).isEqualTo(current)
        assertThat(engine.player.currentPosition).isEqualTo(position)
        assertThat(engine.player.playedIds).isEqualTo(engine.queue.value.map { it.id })
        assertThat(engine.queue.value.map { it.id }[1]).isEqualTo(extra[0].id)
        assertThat(engine.queue.value.last().id).isEqualTo(extra[1].id)
        val saved = runBlocking { playback.musicState() }!!
        assertThat(MusicQueue.fromState(saved, Random(1)).playOrder.map { saved.queue.split("\n")[it] })
            .isEqualTo(engine.queue.value.map { it.id })
    }

    @Test fun bookmarkAndChapterSeekUseTheChapterMap() {
        val book = chapterBook()
        val engine = newEngine()
        // Paused as soon as it's loaded, so the positions below hold still: playing, the auto-advancing clock can move on
        // while idle() waits (it did on a slow CI runner, 2026-12-21).
        engine.playAudiobook(book.id)
        engine.playPause()
        run(engine.player).untilState(Player.STATE_READY)
        assertThat(engine.player.playWhenReady).isFalse()
        engine.seekToChapter(2)
        idle()
        assertThat(engine.player.currentPosition).isEqualTo(2_000L)
        assertThat((engine.ui.value.now as NowPlaying.Book).chapter.title).isEqualTo("Three")
        assertThat(engine.ui.value.positionMs).isEqualTo(0L)       // chapter-relative
        assertThat(engine.address()).isEqualTo("${book.id}@2/0")

        val id = runBlocking { engine.addBookmark("Here") }
        val mark = runBlocking { playback.observeBookmarks(book.id).first() }.single()
        assertThat(mark.id).isEqualTo(id)
        assertThat(mark.positionMs).isEqualTo(2_000L)

        engine.seekToChapter(0)
        idle()
        val starts = loadPositions(engine)                      // this one plays
        engine.playAudiobook(book.id, AudioBookmark(mark.id, book.id, mark.trackId, 2_000L, "Here", "", 0L))
        idle()
        assertThat(starts).containsExactly(0 to 2_000L)
        assertThat(engine.player.playWhenReady).isTrue()
    }

    // ---- finished books (Task 11) ----

    @Test fun playOnABookThatJustEndedStartsItOver() {
        val book = fakeBook("ending", 20_000, 20_000)
        val engine = newEngine()
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilState(Player.STATE_ENDED)
        engine.playPause()                                    // the mini-player's play, without leaving the book
        shadowOf(Looper.getMainLooper()).runOneTask()
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(0)
        assertThat(engine.player.currentPosition).isLessThan(1_000L)
        assertThat(engine.player.playWhenReady).isTrue()
    }

    @Test fun finishedBookResumesFromTheStartAndIsUnfinishedOncePlaying() {
        val book = fakeBook("done", 30_000, 30_000)
        runBlocking {
            playback.upsertAudiobookState(AudiobookState(book.id, "track:phone:done-1", 30_000L, 1.5f, false, 0, finished = true, updatedAt = 5L))
        }
        val engine = newEngine()
        val starts = loadPositions(engine)
        engine.playAudiobook(book.id)
        engine.playPause()                                    // saves, and stops the clock playing the book to its end
        run(engine.player).untilState(Player.STATE_READY)
        idle()
        assertThat(starts).containsExactly(0 to 0L)
        val saved = bookState(book.id)!!
        assertThat(saved.finished).isFalse()
        assertThat(saved.trackId).isEqualTo("track:phone:done-0")
        assertThat(saved.speed).isEqualTo(1.5f)                  // its own settings are kept
    }

    @Test fun finishedMarkOnTheLoadedBookSurvivesItsNextSave() {
        val book = fakeBook("marked", 3_000, 3_000)
        val engine = newEngine()
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(0, 1_000)

        // The book page writes the row, then tells the hub; the engine's next save keeps the mark.
        runBlocking { playback.upsertAudiobookState(bookState(book.id)!!.copy(finished = true)) }
        // No idle() while it plays: idling the looper then would let the fake clock race ahead and trip ExoPlayer's
        // stuck-player check (a playback error, which pauses the engine).
        engine.setFinished(book.id, true)
        engine.playPause()
        idle()
        assertThat(engine.player.playWhenReady).isFalse()
        assertThat(bookState(book.id)!!.finished).isTrue()

        // Played to the end it's finished; marked unfinished there, the loaded book goes back to its start.
        engine.setFinished(book.id, false)
        engine.playPause()
        run(engine.player).untilState(Player.STATE_ENDED)
        idle()
        assertThat(bookState(book.id)!!.finished).isTrue()
        engine.setFinished(book.id, false)
        idle()
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(0)
        assertThat(engine.player.currentPosition).isEqualTo(0L)
        val saved = bookState(book.id)!!
        assertThat(saved.finished).isFalse()
        assertThat(saved.trackId).isEqualTo("track:phone:marked-0")

        // Another book's mark leaves the loaded one alone.
        engine.setFinished("audiobook:phone:other", true)
        idle()
        assertThat(bookState(book.id)!!.finished).isFalse()
    }

    @Test fun unloadEmptiesThePlayerOnlyForWhatsLoaded() {
        val ids = musicFixtures()
        val book = fakeBook("removed", 3_000, 3_000)
        val engine = newEngine()
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(0, 1_000)
        engine.player.pause()
        idle()

        engine.unload("audiobook:phone:other", emptySet())                // another book: left alone
        idle()
        assertThat(engine.ui.value.now).isInstanceOf(NowPlaying.Book::class.java)

        engine.unload(book.id, emptySet())
        idle()
        assertThat(engine.ui.value).isEqualTo(PlayerUi.IDLE)
        assertThat(engine.player.mediaItemCount).isEqualTo(0)
        assertThat(bookState(book.id)!!.positionMs).isAtLeast(900L)     // its place was saved first

        engine.playTracks(ids, 0, false, PlaySource("songs", "Songs"))
        idle()
        engine.unload("audiobook:phone:none", setOf("track:phone:not-queued"))
        idle()
        assertThat(engine.ui.value.now).isInstanceOf(NowPlaying.Music::class.java)
        engine.unload("audiobook:phone:none", setOf(ids[1]))           // a queued song's album was removed
        idle()
        // Only that song leaves the queue; the rest keeps playing (clean-up list: it used to empty the player).
        assertThat(engine.ui.value.now).isInstanceOf(NowPlaying.Music::class.java)
        assertThat(engine.queue.value.map { it.id }).isEqualTo(ids - ids[1])
        assertThat(engine.player.currentMediaItem!!.mediaId).isEqualTo(ids[0])
        engine.unload("audiobook:phone:none", ids.toSet())             // the whole queue removed: the player empties
        idle()
        assertThat(engine.ui.value).isEqualTo(PlayerUi.IDLE)
    }

    @Test fun tappingTheSongAlreadyOnCarriesOn() {
        // Long synthetic songs, so playback can't run past the end while the test looks.
        val tracks = listOf(track("long-a", "fake://60000/long-a", 60_000), track("long-b", "fake://60000/long-b", 60_000))
        runBlocking { db.mediaDao().upsertTracks(tracks) }
        val ids = tracks.map { it.id }
        val engine = newEngine()
        engine.playTracks(ids, 0, false, PlaySource("songs", "Songs"))
        idle()
        run(engine.player).untilPosition(0, 5_000)
        engine.pause()
        idle()
        val at = engine.player.currentPosition
        engine.playQueueItem(0)
        // Only the engine's own step: a full idle would let the test clock play on through the song.
        shadowOf(Looper.getMainLooper()).runOneTask()
        assertThat(engine.player.currentMediaItem!!.mediaId).isEqualTo(ids[0])
        assertThat(engine.player.currentPosition).isAtLeast(at)          // not back to the top (clean-up list)
        assertThat(engine.player.playWhenReady).isTrue()
    }

    /**
     * Plan U2 Decision 8: the music names the queue's source (the album page's Play/Stop reads it), and Stop saves the
     * place and empties the player (not a pause).
     */
    @Test fun musicNamesItsSourceAndStopEmptiesThePlayer() {
        val ids = musicFixtures()
        val engine = newEngine()
        engine.stop()                                                   // nothing loaded: nothing happens
        idle()
        assertThat(engine.ui.value).isEqualTo(PlayerUi.IDLE)

        engine.playTracks(ids, 0, false, PlaySource("album:artist|album", "Album"))
        idle()
        assertThat((engine.ui.value.now as NowPlaying.Music).source).isEqualTo("album:artist|album")
        engine.next()
        idle()
        assertThat((engine.ui.value.now as NowPlaying.Music).source).isEqualTo("album:artist|album")
        run(engine.player).untilPosition(1, 700)

        engine.stop()
        idle()
        assertThat(engine.ui.value).isEqualTo(PlayerUi.IDLE)
        assertThat(engine.player.mediaItemCount).isEqualTo(0)
        val saved = runBlocking { playback.musicState() }!!
        assertThat(saved.index).isEqualTo(1)
        assertThat(saved.positionMs).isAtLeast(600L)                  // its place was saved first
        assertThat(saved.sourceKey).isEqualTo("album:artist|album")
    }

    /** Restored (not played), a finished book stays finished through its next saves; playing it un-finishes it. */
    @Test fun restoredFinishedBookStaysFinishedUntilPlayed() {
        val ids = musicFixtures()
        val book = fakeBook("restored-done", 30_000, 30_000)
        runBlocking {
            playback.upsertAudiobookState(AudiobookState(book.id, "track:phone:restored-done-1", 30_000L, 1f, false, 0, finished = true, updatedAt = 5L))
        }
        prefs.edit().putString(PlayerSettingsKeys.LAST_MODE, "audiobook").putString(PlayerSettingsKeys.LAST_AUDIOBOOK, book.id).commit()

        val first = newEngine()
        first.restore()
        idle()
        run(first.player).untilState(Player.STATE_READY)
        idle()
        first.saveNow()                                  // swiped away
        assertThat(bookState(book.id)!!.finished).isTrue()

        // Music started from the restored book: the STOP save keeps the mark.
        first.playTracks(ids, 0, false, PlaySource("songs", "Songs"))
        idle()
        assertThat(bookState(book.id)!!.finished).isTrue()
        first.release(save = false)

        // Restored again and played: no longer finished.
        prefs.edit().putString(PlayerSettingsKeys.LAST_MODE, "audiobook").commit()
        // Its own clock: a FakeClock shared with a released player can stop auto-advancing (its last message went to a
        // dead playback thread), which left this one buffering for ever now and then.
        val second = newEngine(clock = FakeClock(clock.currentTimeMillis(), true))
        second.restore()
        idle()
        run(second.player).untilState(Player.STATE_READY)
        idle()
        second.playPause()
        run(second.player).untilPosition(0, 1_000)
        second.playPause()
        idle()
        val saved = bookState(book.id)!!
        assertThat(saved.finished).isFalse()
        assertThat(saved.trackId).isEqualTo("track:phone:restored-done-0")
    }

    /**
     * A saved position whose file the book no longer has (its id changed) can't be restored; the book plays from the
     * start, but the old row is kept until the user picks a place (seek, chapter or bookmark).
     */
    @Test fun unresolvedSavedTrackIsNotOverwrittenUntilTheUserPicksAPlace() {
        val book = fakeBook("lost", 30_000, 30_000)
        val old = AudiobookState(book.id, "track:phone:gone", 12_000L, 1f, false, 0, finished = false, updatedAt = 5L)
        runBlocking { playback.upsertAudiobookState(old) }

        val first = newEngine()
        val notices = noticesOf(first)
        first.playAudiobook(book.id)
        idle()
        assertThat(notices.single()).startsWith("Couldn't find your place in this book")
        run(first.player).untilPosition(0, 7_000)      // past a tick save
        first.playPause()
        idle()
        assertThat(first.player.playWhenReady).isFalse()
        assertThat(bookState(book.id)).isEqualTo(old)
        first.release(save = true)
        assertThat(bookState(book.id)).isEqualTo(old)

        // Restored: still the fallback start, still nothing written.
        val second = newEngine()
        second.restore()
        idle()
        run(second.player).untilState(Player.STATE_READY)
        idle()
        second.saveNow()
        assertThat(bookState(book.id)).isEqualTo(old)

        // The user picks a chapter: from now on the engine saves as usual.
        second.seekToChapter(1)
        idle()
        val saved = bookState(book.id)!!
        assertThat(saved.trackId).isEqualTo("track:phone:lost-1")
        assertThat(saved.positionMs).isEqualTo(0L)
    }

    // ---- playback errors ----

    private fun missing(ref: String, audiobookId: String? = null) =
        track(ref, Uri.fromFile(File("/nonexistent/$ref.mp3")).toString(), 2_500, audiobookId = audiobookId)

    private fun countErrors(engine: PlayerEngine): () -> Int {
        var errors = 0
        engine.player.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { errors++ }
        })
        return { errors }
    }

    /** Repeat all over songs that all fail: it tries each once, then stops on one, paused, instead of spinning. */
    @Test fun queueWhereEverySongFailsStopsInsteadOfLooping() {
        val tracks = (1..3).map { missing("missing$it") }
        runBlocking { db.mediaDao().upsertTracks(tracks) }
        val engine = newEngine()
        val errors = countErrors(engine)
        val notices = noticesOf(engine)
        engine.playTracks(tracks.map { it.id }, 0, false, PlaySource("songs", "Songs"))
        engine.cycleRepeat()                             // off → all
        runMainLooperUntil { !engine.player.playWhenReady || errors() > 10 }
        idle()
        assertThat(engine.player.repeatMode).isEqualTo(Player.REPEAT_MODE_ALL)
        assertThat(errors()).isEqualTo(3)
        assertThat(engine.player.playWhenReady).isFalse()
        assertThat(engine.ui.value.playing).isFalse()
        // And it says why it stopped (clean-up list: it used to stop without a word).
        assertThat(notices.single()).startsWith("Couldn't play any of these songs")
    }

    /** Lines the engine has for the user, as the app's toast would show them. */
    private fun noticesOf(engine: PlayerEngine): List<String> {
        val seen = mutableListOf<String>()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { engine.notices.collect { seen += it } }
        return seen
    }

    /** One broken song in a repeating queue is skipped every time round: a song that plays resets the count. */
    @Test fun brokenSongInARepeatingQueueIsSkippedEveryTime() {
        val ids = musicFixtures().take(2)
        val broken = missing("broken")
        runBlocking { db.mediaDao().upsertTracks(listOf(broken)) }
        val engine = newEngine()
        val errors = countErrors(engine)
        engine.playTracks(listOf(ids[0], broken.id, ids[1]), 0, false, PlaySource("songs", "Songs"))
        engine.cycleRepeat()
        runMainLooperUntil { errors() >= 4 || !engine.player.playWhenReady }
        assertThat(errors()).isEqualTo(4)
        assertThat(engine.player.playWhenReady).isTrue()
    }

    /** A book whose file fails stays where it is, paused (so play tries again), not "playing" in silence. */
    @Test fun failingBookPauses() {
        val id = "audiobook:phone:broken"
        val file = missing("broken-book", audiobookId = id)
        val book = saveBook(id, "broken", listOf(file), listOf(AudiobookChapter(id, 0, "One", file.id, 0L, 2_500L)))
        val engine = newEngine()
        val errors = countErrors(engine)
        val notices = noticesOf(engine)
        engine.playAudiobook(book.id)
        runMainLooperUntil { errors() >= 1 }
        idle()
        assertThat(notices.single()).startsWith("Couldn't play this chapter")
        assertThat(engine.player.playWhenReady).isFalse()
        assertThat(engine.ui.value.playing).isFalse()
        assertThat(bookState(book.id)).isNull()          // nothing confirmed, nothing saved
    }

    // ---- the Player's tabs: activating a mode from its saved state ----

    @Test fun activatingMusicRestoresTheSavedQueueAfterSavingTheAudiobook() {
        val ids = musicFixtures()
        val book = fakeBook("saga", 60_000)
        val engine = newEngine()
        engine.playTracks(ids, 1, true, PlaySource("songs", "Songs"))
        idle()
        engine.cycleRepeat()                        // off → all
        idle()
        run(engine.player).untilPosition(1, 1_200)
        engine.playPause(); idle()
        val queue = engine.queue.value.map { it.id }
        val position = engine.player.currentPosition

        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(0, 9_000)

        // The inactive music, read from its saved state without loading it.
        idle()
        val music = engine.saved.value.music!!
        assertThat(music.queue.map { it.id }).isEqualTo(queue)
        assertThat(music.track.id).isEqualTo(ids[1])
        assertThat(music.positionMs).isEqualTo(position)
        assertThat(music.shuffle).isTrue()
        assertThat(music.repeat).isEqualTo(1)
        assertThat(engine.saved.value.lastMode).isEqualTo(PlayerMode.AUDIOBOOK)

        engine.activate(PlayerMode.MUSIC)
        idle()
        assertNear(bookState(book.id)!!.positionMs, 9_000L)    // saved (STOP) before the switch
        val now = engine.ui.value.now as NowPlaying.Music
        assertThat(now.track.id).isEqualTo(ids[1])
        assertThat(now.shuffle).isTrue()
        assertThat(now.repeat).isEqualTo(1)
        assertThat(engine.queue.value.map { it.id }).isEqualTo(queue)
        assertThat(engine.player.playedIds).isEqualTo(queue)
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(1)
        assertThat(engine.player.currentPosition).isEqualTo(position)
        assertThat(engine.player.repeatMode).isEqualTo(Player.REPEAT_MODE_ALL)
        assertThat(engine.player.playWhenReady).isTrue()

        // And the audiobook is now the saved one, where it was left.
        val saved = engine.saved.value
        assertThat(saved.lastMode).isEqualTo(PlayerMode.MUSIC)
        assertThat(saved.book!!.book.id).isEqualTo(book.id)
        assertNear(saved.book!!.inChapterMs, 9_000L)
    }

    @Test fun activatingTheAudiobookResumesTheLastBookAndLeavesTheMusicSaved() {
        val ids = musicFixtures()
        val book = fakeBook("odyssey", 30_000, 30_000)
        val engine = newEngine()
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(1, 4_000)
        engine.playTracks(ids, 2, false, PlaySource("songs", "Songs"))
        idle()
        run(engine.player).untilPosition(2, 500)
        engine.playPause(); idle()
        val musicIndex = engine.player.currentMediaItemIndex
        val savedBook = bookState(book.id)!!
        assertThat(savedBook.trackId).isEqualTo("track:phone:odyssey-1")
        engine.saved                                // read lazily: the first read starts it
        idle()
        assertThat(engine.saved.value.book!!.chapter.ordinal).isEqualTo(1)

        engine.activate(PlayerMode.AUDIOBOOK)
        idle()
        val now = engine.ui.value.now as NowPlaying.Book
        assertThat(now.book.id).isEqualTo(book.id)
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(1)
        // From the saved spot, less the auto-rewind for the time it was paused.
        assertThat(engine.player.currentPosition)
            .isIn(com.google.common.collect.Range.closed(savedBook.positionMs - 3_000, savedBook.positionMs))
        assertThat(engine.player.playWhenReady).isTrue()
        assertThat(runBlocking { playback.musicState() }!!.index).isEqualTo(musicIndex)

        // Already active: activating just plays.
        engine.playPause(); idle()
        engine.activate(PlayerMode.AUDIOBOOK); idle()
        assertThat(engine.player.playWhenReady).isTrue()
        assertThat((engine.ui.value.now as NowPlaying.Book).book.id).isEqualTo(book.id)
    }

    // ---- the inactive media tab (GRA-140) ----

    private fun recentKeys() = runBlocking { playback.observeRecentPlays(10).first() }.map { it.key }

    @Test fun startingTheSavedMusicMovesItsRecentRowUp() {
        val ids = musicFixtures()
        val book = fakeBook("recent", 60_000)
        val engine = newEngine()
        engine.playTracks(ids, 0, false, PlaySource("album:artist|album", "Album"))
        idle()
        run(engine.player).untilPosition(0, 500)
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(0, 2_000)
        assertThat(recentKeys().first()).isNotEqualTo("album:artist|album")
        val before = runBlocking { playback.recentPlay("album:artist|album") }!!

        engine.activate(PlayerMode.MUSIC)
        idle()
        val after = runBlocking { playback.recentPlay("album:artist|album") }!!
        assertThat(recentKeys().first()).isEqualTo("album:artist|album")
        assertThat(after.playedAt).isGreaterThan(before.playedAt)
        assertThat(after.title).isEqualTo("Album")
    }

    @Test fun startingTheSavedMusicAfterHistoryWasClearedWritesItsRecentRowAgain() {
        val ids = musicFixtures()
        val book = fakeBook("cleared", 60_000)
        val engine = newEngine()
        engine.playTracks(ids, 0, false, PlaySource("album:artist|album", "Album"))
        idle()
        run(engine.player).untilPosition(0, 500)
        engine.playAudiobook(book.id)
        idle()
        runBlocking { playback.deleteRecentPlays() }

        engine.activate(PlayerMode.MUSIC)
        idle()
        assertThat(runBlocking { playback.recentPlay("album:artist|album") }?.title).isEqualTo("Album")
    }

    @Test fun shuffleAndRepeatChangeTheSavedMusicWithoutPlayingIt() {
        val ids = musicFixtures()
        val book = fakeBook("under", 60_000)
        val engine = newEngine()
        engine.playTracks(ids, 1, false, PlaySource("songs", "Songs"))
        idle()
        run(engine.player).untilPosition(1, 500)
        engine.playAudiobook(book.id)
        idle()
        engine.saved
        idle()
        assertThat(engine.saved.value.music!!.shuffle).isFalse()

        engine.setShuffle(true)
        engine.cycleRepeat()
        idle()
        val music = engine.saved.value.music!!
        assertThat(music.shuffle).isTrue()
        assertThat(music.repeat).isEqualTo(1)
        assertThat(music.track.id).isEqualTo(ids[1])
        assertThat(music.queue.map { it.id }).containsExactlyElementsIn(ids)
        // The book is still the one loaded, and still plays.
        assertThat((engine.ui.value.now as NowPlaying.Book).book.id).isEqualTo(book.id)
        assertThat(engine.player.playWhenReady).isTrue()

        engine.activate(PlayerMode.MUSIC)
        idle()
        val now = engine.ui.value.now as NowPlaying.Music
        assertThat(now.shuffle).isTrue()
        assertThat(now.repeat).isEqualTo(1)
        assertThat(now.track.id).isEqualTo(ids[1])
        assertThat(engine.queue.value.map { it.id }).isEqualTo(music.queue.map { it.id })
    }

    @Test fun theSavedBooksSettingsAndBookmarkChangeWithoutPlayingIt() {
        val ids = musicFixtures()
        val book = fakeBook("quiet", 30_000, 30_000)
        val engine = newEngine()
        engine.playAudiobook(book.id)
        idle()
        run(engine.player).untilPosition(1, 4_000)
        engine.playTracks(ids, 0, false, PlaySource("songs", "Songs"))
        idle()
        engine.playPause(); idle()
        val before = bookState(book.id)!!
        engine.saved
        idle()

        engine.setBookSpeed(1.5f)
        engine.setSkipSilence(true)
        engine.setVolumeBoost(600)
        idle()
        val mark = runBlocking { engine.addBookmark("Here") }
        idle()
        assertThat(bookState(book.id)).isEqualTo(before.copy(speed = 1.5f, skipSilence = true, volumeBoostMb = 600))
        val saved = engine.saved.value.book!!
        assertThat(saved.speed).isEqualTo(1.5f)
        assertThat(saved.skipSilence).isTrue()
        assertThat(saved.volumeBoostMb).isEqualTo(600)
        val marks = runBlocking { playback.observeBookmarks(book.id).first() }
        assertThat(marks.map { it.id }).containsExactly(mark)
        assertThat(marks[0].trackId).isEqualTo(before.trackId)
        assertThat(marks[0].positionMs).isEqualTo(before.positionMs)
        // The music is still the one loaded, still paused.
        assertThat(engine.ui.value.now).isInstanceOf(NowPlaying.Music::class.java)
        assertThat(engine.player.playWhenReady).isFalse()

        engine.activate(PlayerMode.AUDIOBOOK)
        idle()
        val now = engine.ui.value.now as NowPlaying.Book
        assertThat(now.speed).isEqualTo(1.5f)
        assertThat(now.skipSilence).isTrue()
        assertThat(now.volumeBoostMb).isEqualTo(600)
        assertThat(engine.player.playbackParameters.speed).isEqualTo(1.5f)
    }

    @Test fun aSavedBooksChaptersAreReadOnceAndFollowTheLibrary() {
        val book = fakeBook("live", 60_000)
        var reads = 0
        val counting = object : MediaLibrary by media {
            override fun chapters(audiobookId: String): Flow<List<AudiobookChapter>> = media.chapters(audiobookId).onEach { reads++ }
        }
        val state = AudiobookState(book.id, "track:phone:live-0", 5_000L, 1f, false, 0, false, 1L)
        runBlocking { playback.upsertAudiobookState(state) }
        val engine = newEngine(media = counting)
        engine.saved
        idle()
        assertThat(engine.saved.value.book!!.inChapterMs).isEqualTo(5_000L)
        val first = reads

        // Its place saved again and again, as while it plays: no chapters read.
        for (i in 1..3) {
            runBlocking { playback.upsertAudiobookState(state.copy(positionMs = 5_000L + i * 1_000L, updatedAt = 1L + i)) }
            idle()
        }
        assertThat(engine.saved.value.book!!.inChapterMs).isEqualTo(8_000L)
        assertThat(reads).isEqualTo(first)

        // A rescan finds more chapters: shown at once, with no state change.
        runBlocking { db.mediaDao().insertChapters(listOf(AudiobookChapter(book.id, 1, "Coda", "track:phone:live-0", 50_000L, 10_000L))) }
        idle()
        assertThat(engine.saved.value.book!!.chapters.map { it.title }).containsExactly("Chapter 1", "Coda").inOrder()
    }

    @Test fun activatingAModeNeverUsedDoesNothing() {
        musicFixtures()
        val engine = newEngine()
        engine.saved
        engine.activate(PlayerMode.MUSIC)
        engine.activate(PlayerMode.AUDIOBOOK)
        idle()
        assertThat(engine.ui.value).isEqualTo(PlayerUi.IDLE)
        assertThat(engine.saved.value).isEqualTo(SavedModes(null, null, null))
    }

    @Test fun replayGainModeChangeAppliesToThePlayingQueue() {
        val ids = musicFixtures()
        runBlocking { db.mediaDao().upsertTracks(listOf(media.track(ids[0])!!.copy(rgTrackGain = -6.0206f, rgTrackPeak = null))) }
        val rg = ReplayGainProcessor()
        val engine = newEngine(rg)
        engine.playTracks(ids, 0, false, PlaySource("songs", "Songs"))
        idle()
        assertThat(rg.gainOf(ids[0])).isWithin(0.01f).of(0.5f)

        prefs.edit().putString(PlayerSettingsKeys.REPLAYGAIN_MODE, ReplayGainMode.OFF.name).commit()
        idle()
        assertThat(rg.gainOf(ids[0])).isEqualTo(1f)

        prefs.edit().putString(PlayerSettingsKeys.REPLAYGAIN_MODE, ReplayGainMode.TRACK.name).commit()
        idle()
        assertThat(rg.gainOf(ids[0])).isWithin(0.01f).of(0.5f)
    }

    // ---- the session tells the truth (M3 Task 6) ----

    /**
     * The chapter's title replaces the item's metadata in place, mid-file and while playing: the item isn't
     * re-prepared (no state change but the file's own end, no discontinuity, the position runs on), so no gap. The
     * chapter check runs on the engine's 1 s tick, so the boundary is early (0.5 s) in the 3 s file.
     *
     * The test listens from the start and lets the file play out, never stopping at a position on the way:
     * TestPlayerRunHelper's untilPosition() blocks the playback thread, and until that thread is awake again each engine
     * tick moves the fake clock a whole second. On a slow CI runner the title never came that way (3 tries of 3,
     * 2026-12-21).
     */
    @Test fun chapterChangeUpdatesTheTitleWithoutRepreparing() {
        val id = "audiobook:phone:mid"
        val file = track("mid-file", fixture("chapters.mp3"), 3_000, audiobookId = id)
        val book = saveBook(id, "Mid", listOf(file), listOf(
            AudiobookChapter(id, 0, "Opening", file.id, 0L, 500L),
            AudiobookChapter(id, 1, "Middle", file.id, 500L, 2_500L),
        ))
        val engine = newEngine()
        val titles = mutableListOf<String>()
        val discontinuities = mutableListOf<Int>()
        val statesAfterMiddle = mutableListOf<Int>()
        var atMiddle: Pair<Int, Long>? = null                // (state, position) as the title changes
        engine.player.addListener(object : Player.Listener {
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                titles += mediaMetadata.title.toString()
                if (titles.last() == "Middle") atMiddle = engine.player.playbackState to engine.player.currentPosition
            }
            override fun onPlaybackStateChanged(playbackState: Int) { if (atMiddle != null) statesAfterMiddle += playbackState }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                discontinuities += reason
            }
        })
        engine.playAudiobook(book.id)
        run(engine.player).untilState(Player.STATE_ENDED)

        assertThat(titles).containsExactly("Opening", "Middle").inOrder()
        val (state, position) = atMiddle!!
        assertThat(state).isEqualTo(Player.STATE_READY)
        assertThat(position).isIn(com.google.common.collect.Range.closedOpen(500L, 3_000L))
        assertThat(statesAfterMiddle).containsExactly(Player.STATE_ENDED)   // never left READY before the end: not re-prepared
        assertThat(discontinuities).isEmpty()                                // the position ran on
        assertThat(engine.player.mediaMetadata.title.toString()).isEqualTo("Middle")
        assertThat(engine.player.currentMediaItem!!.mediaMetadata.title.toString()).isEqualTo("Middle")
        assertThat(engine.player.mediaItemCount).isEqualTo(1)
    }

    @Test fun bookItemsCarryAuthorAndBookAsArtistAndAlbum() {
        val book = fakeBook("tales", 10_000, 10_000)
        val engine = newEngine()
        engine.playAudiobook(book.id)
        idle()
        val items = (0 until engine.player.mediaItemCount).map { engine.player.getMediaItemAt(it).mediaMetadata }
        assertThat(items.map { it.title.toString() }).containsExactly("Chapter 1", "Chapter 2").inOrder()
        items.forEach {
            assertThat(it.artist.toString()).isEqualTo("Author")
            assertThat(it.albumTitle.toString()).isEqualTo("tales")
        }
    }

    @Test fun playQueueItemPlaysThatPositionInPlayOrder() {
        val ids = musicFixtures()
        val engine = newEngine()
        engine.playTracks(ids, 3, true, PlaySource("songs", "Songs"))
        idle()
        engine.playPause(); idle()
        val queue = engine.queue.value.map { it.id }
        assertThat(queue[2]).isNotEqualTo(ids[2])           // shuffled: play order isn't item order

        engine.playQueueItem(2)
        idle()
        assertThat(engine.player.currentMediaItem!!.mediaId).isEqualTo(queue[2])
        assertThat(engine.player.currentPosition).isEqualTo(0L)
        assertThat(engine.player.playWhenReady).isTrue()
        assertThat((engine.ui.value.now as NowPlaying.Music).index).isEqualTo(2)
        assertThat(engine.queue.value.map { it.id }).isEqualTo(queue)   // the queue itself is unchanged
    }

    @Test fun resumptionRestoresTheSavedBookWithoutSavingFirst() {
        val book = fakeBook("resume", 60_000, 60_000)
        val first = newEngine()
        first.playAudiobook(book.id)
        idle()
        run(first.player).untilPosition(1, 50_000)
        first.playPause()
        idle()
        first.release(save = false)                  // the process dies
        val saved = bookState(book.id)!!
        assertNear(saved.positionMs, 50_000L)

        clock.advanceTime(60_000)
        val second = newEngine()
        var result: MediaSession.MediaItemsWithStartPosition? = null
        CoroutineScope(Dispatchers.Main.immediate).launch { result = second.resumption() }
        idle()
        val r = result!!
        assertThat(r.mediaItems.map { it.mediaId }).containsExactly("track:phone:resume-0", "track:phone:resume-1").inOrder()
        assertThat(r.startIndex).isEqualTo(1)
        assertThat(r.startPositionMs).isEqualTo(saved.positionMs)
        assertThat(bookState(book.id)).isEqualTo(saved)              // nothing written before the seek lands
        assertThat(second.player.playWhenReady).isFalse()

        run(second.player).untilState(Player.STATE_READY)
        idle()
        assertThat(second.player.currentPosition).isEqualTo(saved.positionMs)
        assertThat(bookState(book.id)).isEqualTo(saved)              // a restore leaves the saved row as it was
    }

    @Test fun resumptionWithNothingSavedIsNull() {
        val engine = newEngine()
        var done = false
        var result: MediaSession.MediaItemsWithStartPosition? = null
        CoroutineScope(Dispatchers.Main.immediate).launch { result = engine.resumption(); done = true }
        idle()
        assertThat(done).isTrue()
        assertThat(result).isNull()
        assertThat(engine.ui.value).isEqualTo(PlayerUi.IDLE)
    }

    /** Items carry the artwork the service was given (the provider's content:// URI), not a file:// path. */
    @Test fun itemsUseTheGivenArtworkUri() {
        val cover = "/data/covers/abc.jpg"
        val song = track("covered", fixture("gapless-1.mp3"), 2_500).copy(coverPath = cover)
        runBlocking { db.mediaDao().upsertTracks(listOf(song)) }
        val engine = newEngine(artwork = { Uri.parse("content://app.granger.artwork/" + it.length) })
        engine.playTracks(listOf(song.id), 0, false, PlaySource("songs", "Songs"))
        idle()
        assertThat(engine.player.currentMediaItem!!.mediaMetadata.artworkUri)
            .isEqualTo(Uri.parse("content://app.granger.artwork/${cover.length}"))
    }
}

/** Long synthetic files for `fake://<ms>/<name>`; everything else goes to the real extractors. */
internal class TestSources(context: Context) : MediaSource.Factory {
    private val real = DefaultMediaSourceFactory(context)
    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = apply { real.setDrmSessionManagerProvider(provider) }
    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = apply { real.setLoadErrorHandlingPolicy(policy) }
    override fun getSupportedTypes(): IntArray = real.supportedTypes
    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val uri = mediaItem.localConfiguration!!.uri
        if (uri.scheme != "fake") return real.createMediaSource(mediaItem)
        val window = FakeTimeline.TimelineWindowDefinition.Builder()
            .setDurationUs(uri.host!!.toLong() * 1_000)
            .setWindowPositionInFirstPeriodUs(0)
            .setMediaItem(mediaItem)
            .build()
        return FakeMediaSource(FakeTimeline(window), AUDIO)
    }


    companion object {
        val AUDIO: Format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setChannelCount(2).setSampleRate(44_100).build()
    }
}

/** Grants focus (unless [grant] is false, as the system does during a call) and lets the test deliver focus changes. */
class FakeFocusRequester : FocusRequester {
    var held = false
        private set
    var grant = true
    var requests = 0
        private set

    /** What the last request was for: speech (true) or music. */
    var speech: Boolean? = null
        private set
    private var onChange: ((Int) -> Unit)? = null

    override fun request(speech: Boolean, onChange: (Int) -> Unit): FocusRequester.Result {
        requests++
        this.speech = speech
        this.onChange = onChange
        held = grant
        return if (grant) FocusRequester.Result.GRANTED else FocusRequester.Result.FAILED
    }

    override fun abandon() {
        held = false
        onChange = null
    }

    fun change(focusChange: Int) {
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS) held = false
        onChange?.invoke(focusChange)
    }
}
