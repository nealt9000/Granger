package app.granger.core.player

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import app.granger.core.library.Audiobook
import app.granger.core.library.AudiobookState
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What outside controllers (notification, lock screen, Bluetooth, Auto) see of the player, and where their commands go. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionPlayerTest {
    private val rig = PlayerTestRig()
    private val sessions = mutableListOf<MediaSession>()
    private val controllers = mutableListOf<MediaController>()

    @After fun tearDown() {
        controllers.forEach { it.release() }
        sessions.forEach { it.release() }
        rig.close()
    }

    /** A controller connected to the session, as the notification or Auto would be. */
    private fun controller(): MediaController {
        val future = MediaController.Builder(rig.context, sessions.last().token).buildAsync()
        rig.idle()
        return future.get().also { controllers += it }
    }

    private fun session(engine: PlayerEngine): SessionPlayer {
        val player = SessionPlayer(engine.player, engine)
        sessions += MediaSession.Builder(rig.context, player).setId("test-${sessions.size}").build()
        return player
    }

    @Test fun singleFileBookOffersNextAndPrevious() {
        val book = rig.chapterBook()
        val engine = rig.engine()
        val player = session(engine)
        assertThat(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)).isFalse()

        engine.playAudiobook(book.id)
        rig.idle()
        run(engine.player).untilState(Player.STATE_READY)
        assertThat(engine.player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)).isFalse()   // one file: ExoPlayer has no next
        listOf(
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        ).forEach {
            assertThat(player.isCommandAvailable(it)).isTrue()
            assertThat(player.availableCommands.contains(it)).isTrue()
        }

        player.seekToNext()
        rig.idle()
        assertThat(engine.player.currentPosition).isEqualTo(1_000L)
        assertThat((engine.ui.value.now as NowPlaying.Book).chapter.title).isEqualTo("Two")
        assertThat(player.mediaMetadata.title.toString()).isEqualTo("Two")
    }

    @Test fun availableCommandsChangeIsAnnounced() {
        val book = rig.chapterBook()
        val engine = rig.engine()
        val player = session(engine)
        val announced = mutableListOf<Player.Commands>()
        val states = mutableListOf<Int>()
        var eventCount = 0
        player.addListener(object : Player.Listener {
            override fun onAvailableCommandsChanged(availableCommands: Player.Commands) { announced += availableCommands }
            override fun onPlaybackStateChanged(playbackState: Int) { states += playbackState }
            override fun onEvents(player: Player, events: Player.Events) { eventCount++ }
        })

        engine.playAudiobook(book.id)
        rig.idle()
        run(engine.player).untilState(Player.STATE_READY)
        rig.idle()
        // Once the book is loaded, everything announced (ExoPlayer's own changes too) is the session's commands.
        val sinceBook = announced.dropWhile { !it.contains(Player.COMMAND_SEEK_TO_NEXT) }
        assertThat(sinceBook).isNotEmpty()
        assertThat(sinceBook.all { it.contains(Player.COMMAND_SEEK_TO_NEXT) }).isTrue()
        // Every other event still reaches the listener.
        assertThat(states).contains(Player.STATE_READY)
        assertThat(eventCount).isGreaterThan(0)

        engine.playTracks(rig.songs().take(1), 0, false, PlaySource("songs", "Songs"))
        rig.idle()
        assertThat(announced.last().contains(Player.COMMAND_SEEK_TO_NEXT)).isFalse()   // one song: nothing next
    }

    /** End to end: what a connected controller (the notification, Auto) sees and sends. */
    @Test fun aControllerSeesTheChapterAndCanStepIt() {
        val book = rig.chapterBook()
        val engine = rig.engine()
        session(engine)
        val controller = controller()
        assertThat(controller.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)).isFalse()

        engine.playAudiobook(book.id)
        rig.idle()
        run(engine.player).untilState(Player.STATE_READY)
        engine.playPause()
        rig.idle()
        assertThat(controller.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)).isTrue()
        assertThat(controller.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS)).isTrue()
        assertThat(controller.mediaMetadata.title.toString()).isEqualTo("One")
        assertThat(controller.mediaMetadata.artist.toString()).isEqualTo("Author")

        controller.seekToNext()
        rig.idle()
        assertThat(engine.player.currentPosition).isEqualTo(1_000L)
        assertThat(controller.mediaMetadata.title.toString()).isEqualTo("Two")
    }

    @Test fun seekToIndexRoutesToTheQueue() {
        val ids = rig.songs()
        val engine = rig.engine()
        val player = session(engine)
        engine.playTracks(ids, 0, true, PlaySource("songs", "Songs"))
        rig.idle()
        engine.playPause(); rig.idle()
        val queue = engine.queue.value.map { it.id }

        player.seekTo(3, 0L)
        rig.idle()
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(3)
        assertThat(engine.player.playWhenReady).isTrue()
        assertThat((engine.ui.value.now as NowPlaying.Music).index).isEqualTo(queue.indexOf(ids[3]))

        player.seekToDefaultPosition(1)
        rig.idle()
        assertThat(engine.player.currentMediaItem!!.mediaId).isEqualTo(ids[1])
        assertThat((engine.ui.value.now as NowPlaying.Music).index).isEqualTo(queue.indexOf(ids[1]))
    }

    /** A saved place whose file is gone is kept until the user picks one; a controller's seek is such a pick. */
    @Test fun aBookSeekToAnotherItemCountsAsTheUsersMove() {
        val seeks = listOf<Pair<Long, (SessionPlayer) -> Unit>>(
            4_000L to { it.seekTo(1, 4_000L) },
            0L to { it.seekTo(1, C.TIME_UNSET) },
            0L to { it.seekToDefaultPosition(1) },
        )
        seeks.forEachIndexed { i, (expected, seek) ->
            val book = rig.fakeBook("lost$i", 30_000, 30_000)
            val old = AudiobookState(book.id, "track:phone:gone", 12_000L, 1f, false, 0, finished = false, updatedAt = 5L)
            runBlocking { rig.playback.upsertAudiobookState(old) }
            val engine = pausedOn(book)
            val player = session(engine)
            assertThat(rig.savedPlace(book)).isEqualTo(old.trackId to old.positionMs)

            seek(player)
            rig.idle()
            assertThat(engine.player.currentMediaItemIndex).isEqualTo(1)
            assertThat(engine.player.playWhenReady).isFalse()          // a seek in a book doesn't start it
            assertThat(rig.savedPlace(book)).isEqualTo("track:phone:lost$i-1" to expected)
        }
    }

    @Test fun aBookSeekToAnotherItemMovesTheEndOfChapterTimer() {
        val book = rig.fakeBook("sleep", 30_000, 60_000)
        val engine = pausedOn(book)
        val player = session(engine)
        engine.startSleepTimer(SleepSetting.EndOfChapter)
        rig.idle()

        player.seekTo(1, 10_000L)
        rig.idle()
        assertThat(engine.ui.value.sleepRemainingMs).isEqualTo(50_000L)      // the end of the chapter sought to
    }

    /** What the session reports is within the chapter, so its item's default position is the chapter's start. */
    @Test fun aBooksDefaultPositionIsTheStartOfTheChapterPlaying() {
        val engine = pausedOn(rig.chapterBook())
        val player = session(engine)
        val seeks = listOf<(SessionPlayer) -> Unit>(
            { it.seekToDefaultPosition() }, { it.seekToDefaultPosition(0) }, { it.seekTo(0, C.TIME_UNSET) },
        )
        for (seek in seeks) {
            engine.seekToChapter(1)
            engine.seekTo(400L)
            rig.idle()
            assertThat(engine.player.currentPosition).isEqualTo(1_400L)
            seek(player)
            rig.idle()
            assertThat(engine.player.currentPosition).isEqualTo(1_000L)
        }
    }

    @Test fun aBookSeekToAnItemItDoesntHaveChangesNothing() {
        val engine = pausedOn(rig.fakeBook("short", 30_000, 30_000))
        val player = session(engine)
        player.seekTo(1, 4_000L)
        player.seekTo(5, 1_000L)
        rig.idle()
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(1)
        assertThat(engine.player.currentPosition).isEqualTo(4_000L)
    }

    /** The same queue sent again with another start moves there, through the engine, without loading it again. */
    @Test fun theSameQueueSentAgainWithAnotherStartMovesToIt() {
        val ids = rig.songs()
        val engine = rig.engine()
        val player = session(engine)
        engine.playTracks(ids, 1, false, PlaySource("songs", "Songs"))
        rig.idle()
        run(engine.player).untilState(Player.STATE_READY)
        engine.playPause(); rig.idle()
        val items = (0 until engine.player.mediaItemCount).map { engine.player.getMediaItemAt(it) }
        var loads = 0
        engine.player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) loads++
            }
        })

        player.setMediaItems(items, 3, 5_000L)
        rig.idle()
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(3)
        assertThat(engine.player.currentPosition).isAtLeast(5_000L)
        assertThat((engine.ui.value.now as NowPlaying.Music).track.id).isEqualTo(ids[3])
        assertThat(loads).isEqualTo(0)

        // The start it is already on, or none given, is a hand-back: nothing moves.
        engine.playPause(); rig.idle()
        val position = engine.player.currentPosition
        player.setMediaItems(items, 3, 0L)
        player.setMediaItems(items, C.INDEX_UNSET, C.TIME_UNSET)
        rig.idle()
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(3)
        assertThat(engine.player.currentPosition).isEqualTo(position)

        // An answer's hand-back is dropped even when the player has moved on since.
        player.expectHandBack()
        player.setMediaItems(items, 1, 0L)
        rig.idle()
        assertThat(engine.player.currentMediaItemIndex).isEqualTo(3)
    }

    private fun pausedOn(book: Audiobook): PlayerEngine {
        val engine = rig.engine()
        engine.playAudiobook(book.id)
        engine.pause()
        rig.idle()
        run(engine.player).untilState(Player.STATE_READY)
        rig.idle()
        return engine
    }

    private fun PlayerTestRig.savedPlace(book: Audiobook): Pair<String, Long>? =
        runBlocking { playback.audiobookState(book.id) }?.let { it.trackId to it.positionMs }

    @Test fun theEnginesOwnItemsHandedBackAreNotReloaded() {
        val book = rig.chapterBook()
        val engine = rig.engine()
        val player = session(engine)
        engine.playAudiobook(book.id)
        rig.idle()
        run(engine.player).untilPosition(0, 1_500)
        engine.playPause(); rig.idle()
        val position = engine.player.currentPosition
        val items = (0 until engine.player.mediaItemCount).map { engine.player.getMediaItemAt(it) }

        player.setMediaItems(items, 0, 0L)              // as the session does with a resumption's items
        player.setMediaItems(items, true)
        rig.idle()
        assertThat(engine.player.currentPosition).isEqualTo(position)
        assertThat(engine.player.playbackState).isEqualTo(Player.STATE_READY)
    }
}
