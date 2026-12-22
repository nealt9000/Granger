package app.granger.core.player

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.Looper
import androidx.media3.session.MediaLibraryService
import androidx.test.core.app.ApplicationProvider
import app.granger.core.library.Track
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController

/**
 * The real [PlaybackService] under Robolectric, over [PlayerTestRig]'s library. Its player is the real one, so songs
 * are real files, and what it does on other threads is waited for with [until].
 */
internal class PlaybackServiceRig {
    val rig = PlayerTestRig()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val running = mutableListOf<ServiceController<PlaybackService>>()

    init { bindsReach(null) }

    /** What a bind to the service gets: null while none runs, which a controller takes as a failed connect. */
    private fun bindsReach(binder: IBinder?) =
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, PlaybackService::class.java), binder)

    /** Creates the service, as a bind does, and makes it the one that later binds reach. */
    fun start(): ServiceController<PlaybackService> {
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        running += service
        bindsReach(service.get().onBind(Intent(MediaLibraryService.SERVICE_INTERFACE)))
        return service
    }

    fun destroy(service: ServiceController<PlaybackService>) {
        running -= service
        bindsReach(null)
        service.destroy()
    }

    /** Two or more 3 s songs that are real files. */
    fun songs(vararg refs: String): List<String> {
        val tracks: List<Track> = refs.map { rig.track(it, rig.fixture("chapters.mp3"), 3_000) }
        runBlocking { rig.db.mediaDao().upsertTracks(tracks) }
        return tracks.map { it.id }
    }

    /** Runs the main thread, its delayed work included, until [condition]; fails after 10 s. */
    fun until(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out waiting for $what" }
            shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    /** Destroys what still runs, and forgets the installed dependencies: both outlive a test in the companion. */
    fun close() {
        running.toList().forEach(::destroy)
        installed(null)
        app.getSharedPreferences(PlayerSettingsKeys.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        rig.close()
    }

    companion object {
        fun installed(dependencies: PlaybackService.Dependencies?) {
            PlaybackService::class.java.getDeclaredField("dependencies").apply { isAccessible = true }.set(null, dependencies)
        }
    }
}
