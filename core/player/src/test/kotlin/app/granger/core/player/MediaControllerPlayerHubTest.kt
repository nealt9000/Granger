package app.granger.core.player

import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** The app's hub over a service that comes and goes: calls wait for it, and what the app shows follows it. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaControllerPlayerHubTest {
    private val services = PlaybackServiceRig()
    private val rig = services.rig
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val source = PlaySource("songs", "Songs")

    @After fun tearDown() {
        scope.cancel()
        services.close()
    }

    private fun hub() = MediaControllerPlayerHub(rig.context, rig.media, rig.playback, scope).also { rig.idle() }
    private fun MediaControllerPlayerHub.queued() = queue.value.map { it.id }

    /** The app's own controllers on [service]'s session. */
    private fun controllers(service: ServiceController<PlaybackService>): List<MediaSession.ControllerInfo> {
        val field = PlaybackService::class.java.getDeclaredField("session").apply { isAccessible = true }
        return (field.get(service.get()) as MediaSession).connectedControllers.filter { it.packageName == rig.context.packageName }
    }

    private fun play(hub: MediaControllerPlayerHub, ids: List<String>) {
        hub.playTracks(ids, 0, false, source)
        services.until("the song") {
            hub.queued() == ids && PlaybackService.engine.value?.player?.playbackState == Player.STATE_READY
        }
    }

    @Test fun callsBeforeTheServiceRunsWaitAndGoInOrder() {
        val hub = hub()
        val (a, b, c, d) = services.songs("a", "b", "c", "d")
        hub.playTracks(listOf(a, b, c), 0, false, source)
        hub.removeFromQueue(2)
        hub.addToQueue(listOf(d))
        rig.idle()
        assertThat(hub.queued()).isEmpty()
        services.start()
        services.until("the waiting calls") { hub.queued() == listOf(a, b, d) }
    }

    @Test fun whatTheAppShowsFollowsTheServiceAcrossARestart() {
        val hub = hub()
        val ids = services.songs("a", "b")
        val first = services.start()
        play(hub, ids)
        services.until("the song shown") { hub.ui.value.now is NowPlaying.Music }

        services.destroy(first)
        rig.idle()
        assertThat(hub.ui.value).isEqualTo(PlayerUi.IDLE)
        assertThat(hub.queue.value).isEmpty()

        services.start()
        services.until("the restored queue") { hub.queued() == ids && hub.ui.value.now is NowPlaying.Music }
        assertThat(hub.ui.value.playing).isFalse()
    }

    @Test fun aServiceThatGoesAwayIsConnectedAgain() {
        PlaybackService.install(PlaybackService.Dependencies(rig.media, rig.playback))
        val first = services.start()                       // as after a media button: up before the hub connects
        hub()
        services.until("the connection") { controllers(first).isNotEmpty() }
        services.destroy(first)
        val second = services.start()
        services.until("the new connection") { controllers(second).isNotEmpty() }
    }

    /** With nothing running nothing plays, so these are dropped: held back, they would empty the restored player. */
    @Test fun stoppingWithNoServiceIsNotKeptForTheNextOne() {
        val hub = hub()
        val ids = services.songs("a", "b")
        val first = services.start()
        play(hub, ids)
        services.destroy(first)
        rig.idle()

        hub.stop()
        hub.stopVoice()
        hub.unload("", ids.toSet())
        services.start()
        services.until("the restored queue") { hub.queued() == ids }
        val turn = scope.async { PlaybackService.engine.value!!.loadedItems() }   // answers after every call before it
        services.until("the engine's turn") { turn.isCompleted }
        assertThat(hub.queued()).isEqualTo(ids)
    }

    @Test fun aBookmarkWaitsForTheService() {
        val hub = hub()
        val mark = scope.async { hub.addBookmark("Early") }
        rig.idle()
        assertThat(mark.isCompleted).isFalse()
        services.start()
        services.until("the answer") { mark.isCompleted }
        assertThat(mark.getCompleted()).isEqualTo(-1L)     // no book is loaded
    }

    @Test fun aBookmarkInTheLoadedBookIsSaved() {
        val hub = hub()
        val book = rig.chapterBook()
        services.start()
        hub.playAudiobook(book.id)
        services.until("the book") { PlaybackService.engine.value?.player?.playbackState == Player.STATE_READY }
        val mark = scope.async { hub.addBookmark("Here") }
        services.until("the bookmark") { mark.isCompleted }
        val saved = runBlocking { rig.playback.observeBookmarks(book.id).first() }
        assertThat(saved.map { it.id to it.title }).containsExactly(mark.getCompleted() to "Here")
    }
}
