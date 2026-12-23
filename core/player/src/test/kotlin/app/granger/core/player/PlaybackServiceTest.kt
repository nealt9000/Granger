package app.granger.core.player

import androidx.media3.common.Player
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The service's own life: it publishes its engine while it runs, and what it saves on the way out comes back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackServiceTest {
    private val services = PlaybackServiceRig()
    private val rig = services.rig

    @After fun tearDown() = services.close()

    private fun install() = PlaybackService.install(PlaybackService.Dependencies(rig.media, rig.playback))
    private fun engine() = PlaybackService.engine.value!!
    private fun queued() = engine().queue.value.map { it.id }
    private fun savedMusic() = runBlocking { rig.playback.musicState() }

    /** Plays [ids] from the second song and pauses it 1.5 s in. */
    private fun pausedInTheSecond(ids: List<String>) {
        engine().playTracks(ids, 1, false, PlaySource("songs", "Songs"))
        services.until("the song") { engine().player.playbackState == Player.STATE_READY }
        if (engine().player.playWhenReady) engine().playPause()
        engine().seekTo(1_500)
        services.until("the seek") { !engine().player.playWhenReady && engine().player.currentPosition == 1_500L }
    }

    @Test fun withoutTheAppsLibraryItStopsItself() {
        PlaybackServiceRig.installed(null)
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        assertThat(shadowOf(service.get()).isStoppedBySelf).isTrue()
        assertThat(PlaybackService.engine.value).isNull()
        service.destroy()
    }

    @Test fun theEngineIsPublishedWhileItRuns() {
        install()
        val service = services.start()
        assertThat(PlaybackService.engine.value).isNotNull()
        services.destroy(service)
        assertThat(PlaybackService.engine.value).isNull()
    }

    @Test fun theQueueComesBackPausedInTheNextService() {
        install()
        val ids = services.songs("a", "b", "c")
        val first = services.start()
        pausedInTheSecond(ids)
        services.destroy(first)

        services.start()
        services.until("the saved queue") { queued() == ids && engine().player.playbackState == Player.STATE_READY }
        assertThat(engine().player.currentMediaItemIndex).isEqualTo(1)
        assertThat(engine().player.currentPosition).isEqualTo(1_500)
        assertThat(engine().player.playWhenReady).isFalse()
    }

    /** Swiping the app away may be followed by the process being killed, with no onDestroy. */
    @Test fun swipingTheAppAwaySavesThePlace() {
        install()
        val service = services.start()
        pausedInTheSecond(services.songs("a", "b"))
        // Whatever the pause and the seek saved is put back to the start, so only the swipe's own save counts.
        services.until("the seek's save") { savedMusic()?.positionMs == 1_500L }
        runBlocking { rig.playback.upsertMusicState(savedMusic()!!.copy(positionMs = 0)) }
        service.get().onTaskRemoved(null)
        assertThat(savedMusic()!!.positionMs).isEqualTo(1_500)
    }
}
