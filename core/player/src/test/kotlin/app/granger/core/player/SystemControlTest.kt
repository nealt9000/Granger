package app.granger.core.player

import android.content.Intent
import android.os.Bundle
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.Clock
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionResult
import androidx.media3.test.utils.robolectric.RobolectricUtil.runMainLooperUntil
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Plan I8 G16–G17: the system's media control (notification shade, lock screen, Quick Settings) while a book plays.
 * Its bar spans the chapter playing, not the whole file, and it has a Back button that follows the Skip back setting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SystemControlTest {
    private val rig = PlayerTestRig()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessions = mutableListOf<MediaSession>()
    private val controllers = mutableListOf<MediaController>()

    @After fun tearDown() {
        scope.cancel()
        controllers.forEach { it.release() }
        sessions.forEach { it.release() }
        rig.prefs.edit().clear().commit()
        rig.close()
    }

    private fun session(engine: PlayerEngine): SessionPlayer {
        val player = SessionPlayer(engine.player, engine)
        sessions += MediaSession.Builder(rig.context, player).setCallback(LibraryCallback(engine, scope))
            .setId("system-${sessions.size}").build()
        return player
    }

    private fun controller(): MediaController {
        val future = MediaController.Builder(rig.context, sessions.last().token).buildAsync()
        rig.idle()
        return future.get().also { controllers += it }
    }

    /** [bookId] loaded and paused at [chapter]'s start plus [intoMs]. */
    private fun pausedIn(engine: PlayerEngine, bookId: String, chapter: Int, intoMs: Long) {
        engine.playAudiobook(bookId)
        rig.idle()
        run(engine.player).untilState(Player.STATE_READY)
        engine.playPause()
        rig.idle()
        engine.seekToChapter(chapter)
        engine.seekTo(intoMs)
        rig.idle()
    }

    // ---- G16: the bar spans the chapter ----

    @Test fun aBookWithChaptersReportsTheChapterNotTheFile() {
        val book = rig.chapterBook()                                      // chapters.mp3: three 1 s chapters
        val engine = rig.engine()
        val player = session(engine)
        pausedIn(engine, book.id, chapter = 1, intoMs = 500)

        assertThat(engine.player.currentPosition).isEqualTo(1_500L)      // ExoPlayer: the file
        assertThat(player.currentPosition).isEqualTo(500L)               // the session: the chapter
        assertThat(player.contentPosition).isEqualTo(500L)
        assertThat(player.duration).isEqualTo(1_000L)
        assertThat(player.contentDuration).isEqualTo(1_000L)
        assertThat(player.bufferedPosition).isIn(Range.closed(0L, 1_000L))
        assertThat(player.contentBufferedPosition).isIn(Range.closed(0L, 1_000L))
        assertThat(player.bufferedPercentage).isIn(Range.closed(0, 100))

        // What a connected controller (the notification, the system's player) sees.
        val controller = controller()
        assertThat(controller.duration).isEqualTo(1_000L)
        assertThat(controller.currentPosition).isEqualTo(500L)
    }

    @Test fun aSeekFromTheSystemControlLandsInTheChapterPlaying() {
        val book = rig.chapterBook()
        val engine = rig.engine()
        val player = session(engine)
        pausedIn(engine, book.id, chapter = 1, intoMs = 500)

        player.seekTo(300L)
        rig.idle()
        assertThat(engine.player.currentPosition).isEqualTo(1_300L)
        assertThat(player.currentPosition).isEqualTo(300L)

        player.seekTo(player.currentMediaItemIndex, 100L)
        rig.idle()
        assertThat(engine.player.currentPosition).isEqualTo(1_100L)

        // End to end, from a controller.
        val controller = controller()
        controller.seekTo(700L)
        rig.idle()
        assertThat(engine.player.currentPosition).isEqualTo(1_700L)
        assertThat(controller.currentPosition).isEqualTo(700L)
        assertThat(controller.duration).isEqualTo(1_000L)

        // In the last chapter, the same kind of seek is within that one.
        engine.seekToChapter(2)
        rig.idle()
        player.seekTo(200L)
        rig.idle()
        assertThat(engine.player.currentPosition).isEqualTo(2_200L)
    }

    @Test fun chapterLengthsFollowTheChapterPlaying() {
        val book = rig.markedBook("uneven", 400, 2_600)
        val engine = rig.engine()
        val player = session(engine)
        pausedIn(engine, book.id, chapter = 0, intoMs = 100)
        assertThat(player.duration).isEqualTo(400L)
        assertThat(player.currentPosition).isEqualTo(100L)

        engine.seekToChapter(1)
        rig.idle()
        assertThat(engine.player.currentPosition).isEqualTo(400L)
        assertThat(player.duration).isEqualTo(2_600L)
        assertThat(player.currentPosition).isEqualTo(0L)
    }

    @Test fun aBookWithoutChaptersKeepsTheWholeFile() {
        val book = rig.markedBook("whole", 3_000)                          // one file, one chapter
        val engine = rig.engine()
        val player = session(engine)
        pausedIn(engine, book.id, chapter = 0, intoMs = 1_200)

        assertThat(player.currentPosition).isEqualTo(1_200L)
        assertThat(player.duration).isEqualTo(engine.player.duration)
        player.seekTo(2_000L)
        rig.idle()
        assertThat(engine.player.currentPosition).isEqualTo(2_000L)
        assertThat(player.currentPosition).isEqualTo(2_000L)
    }

    @Test fun musicKeepsTheSongsOwnBar() {
        val song = rig.track("tune", rig.fixture("chapters.mp3"), 3_000)
        runBlocking { rig.db.mediaDao().upsertTracks(listOf(song)) }
        val engine = rig.engine()
        val player = session(engine)
        engine.playTracks(listOf(song.id), 0, false, PlaySource("songs", "Songs"))
        rig.idle()
        run(engine.player).untilState(Player.STATE_READY)
        engine.playPause(); rig.idle()
        player.seekTo(2_000L)
        rig.idle()
        assertThat(engine.player.currentPosition).isEqualTo(2_000L)
        assertThat(player.currentPosition).isEqualTo(2_000L)
        assertThat(player.duration).isEqualTo(engine.player.duration)
    }

    @Test fun crossingAChapterMarkTellsTheSessionToRedrawItsBar() {
        val book = rig.chapterBook()
        val engine = rig.engine()
        val player = session(engine)
        val announced = mutableListOf<Pair<Long, Long>>()                // (position, duration) as each is announced
        var metadataEvents = 0
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_INTERNAL) announced += newPosition.positionMs to player.duration
            }
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) { metadataEvents++ }
        })
        engine.playAudiobook(book.id)
        rig.idle()
        assertThat(announced).isNotEmpty()                                // the book's load: its first chapter
        announced.clear()
        val before = metadataEvents
        // Waits on the announcement, as PlayerEngineTest waits on the title: the engine sees the mark on its next tick.
        runMainLooperUntil({ announced.isNotEmpty() }, 30_000L, Clock.DEFAULT)
        assertThat((engine.ui.value.now as NowPlaying.Book).chapter.title).isEqualTo("Two")
        val (position, duration) = announced.first()
        assertThat(duration).isEqualTo(1_000L)
        assertThat(position).isIn(Range.closed(0L, 1_000L))
        assertThat(metadataEvents).isGreaterThan(before)
    }

    @Test fun aSeekIntoAnotherChapterReachesListenersInThatChapter() {
        val book = rig.chapterBook()
        val engine = rig.engine()
        val player = session(engine)
        pausedIn(engine, book.id, chapter = 0, intoMs = 100)
        val seen = mutableListOf<Long>()
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) seen += newPosition.positionMs
            }
        })
        engine.seekToChapter(2)
        engine.seekTo(600)
        rig.idle()
        assertThat(engine.player.currentPosition).isEqualTo(2_600L)
        assertThat(seen).isNotEmpty()
        assertThat(seen.all { it in 0L..1_000L }).isTrue()
        assertThat(seen.last()).isEqualTo(600L)
    }

    // ---- G17: Back on the system control ----

    @Test fun backIsOfferedWhileABookIsLoadedAndFollowsTheSetting() {
        val book = rig.chapterBook()
        val engine = rig.engine()
        val shown = mutableListOf<List<CommandButton>>()
        val button = SkipBackButton(engine, rig.prefs, { rig.context.getString(R.string.player_session_skip_back, it) }) { shown += it }
        assertThat(shown).isEmpty()                                       // nothing loaded: no button

        pausedIn(engine, book.id, chapter = 0, intoMs = 0)
        val back = shown.last().single()
        assertThat(back.displayName.toString()).isEqualTo("Back 30 seconds")   // 30 is only the default
        assertThat(back.icon).isEqualTo(CommandButton.ICON_SKIP_BACK_30)
        assertThat(back.sessionCommand).isEqualTo(SkipBackButton.COMMAND)

        rig.prefs.edit().putInt(PlayerSettingsKeys.SKIP_BACK_S, 10).commit()
        assertThat(shown.last().single().displayName.toString()).isEqualTo("Back 10 seconds")
        assertThat(shown.last().single().icon).isEqualTo(CommandButton.ICON_SKIP_BACK_10)
        rig.prefs.edit().putInt(PlayerSettingsKeys.SKIP_BACK_S, 45).commit()
        assertThat(shown.last().single().displayName.toString()).isEqualTo("Back 45 seconds")
        assertThat(shown.last().single().icon).isEqualTo(CommandButton.ICON_SKIP_BACK)

        engine.playTracks(rig.songs(), 0, false, PlaySource("songs", "Songs"))
        rig.idle()
        assertThat(shown.last()).isEmpty()                                // music: no Back
        button.stop()
    }

    @Test fun theBackCommandSkipsBackBySetting() {
        val book = rig.chapterBook()
        val engine = rig.engine()
        session(engine)
        pausedIn(engine, book.id, chapter = 2, intoMs = 500)
        assertThat(engine.player.currentPosition).isEqualTo(2_500L)
        rig.prefs.edit().putInt(PlayerSettingsKeys.SKIP_BACK_S, 1).commit()
        val controller = controller()
        assertThat(controller.isSessionCommandAvailable(SkipBackButton.COMMAND)).isTrue()

        val result = controller.sendCustomCommand(SkipBackButton.COMMAND, Bundle.EMPTY)
        rig.idle()
        assertThat(result.get().resultCode).isEqualTo(SessionResult.RESULT_SUCCESS)
        assertThat(engine.player.currentPosition).isEqualTo(1_500L)

        rig.prefs.edit().putInt(PlayerSettingsKeys.SKIP_BACK_S, 2).commit()
        controller.sendCustomCommand(SkipBackButton.COMMAND, Bundle.EMPTY)
        rig.idle()
        assertThat(engine.player.currentPosition).isEqualTo(0L)          // 1.5 s less 2 s: the book's start
    }

    // ---- G18: a tap on the control ----

    @Test fun aTapOpensTheAppsOwnIntent() {
        val own = Intent("app.granger.test.OPEN").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val deps = PlaybackService.Dependencies(rig.media, rig.playback, openApp = { own })
        assertThat(sessionActivityIntent(rig.context, deps)).isSameInstanceAs(own)
    }
}
