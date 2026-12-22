package app.granger.core.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import app.granger.core.library.MediaLibrary
import app.granger.core.library.PlaybackDao
import app.granger.core.speech.InstalledVoices
import app.granger.core.speech.ReadSource
import app.granger.core.speech.VoiceId
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The playback service: owns the one [ExoPlayer] and its [PlayerEngine], and publishes them as a
 * [MediaLibrarySession] (notification, lock screen, Bluetooth and headset buttons, and Android Auto, which browses
 * the app's [MediaBrowseTree]). A play press after the process died resumes through [LibraryCallback].
 *
 * Talking to the app: the app is in the same process, so [MediaControllerPlayerHub] binds through a MediaController
 * (which starts the service and keeps it alive) and then calls the running engine directly through [engine]. Outside
 * controllers (notification, Bluetooth, lock screen) reach the engine through [SessionPlayer], so their play, next
 * and skip go through the same rules (focus, auto-rewind, chapters).
 *
 * On creation (including a restart by the system) the engine restores the last active player, paused.
 */
class PlaybackService : MediaLibraryService() {
    /**
     * What the service needs from the app; installed by the hub before it connects. [artwork] turns a cover path into
     * the URI the session's items carry (the app's artwork provider, which Android Auto and the launcher can read).
     */
    data class Dependencies(
        val media: MediaLibrary,
        val playback: PlaybackDao,
        val artwork: (String) -> Uri = { Uri.fromFile(File(it)) },
        /** What Android Auto browses and plays; null serves an empty root. */
        val browse: MediaBrowseTree? = null,
        /** The voice (Plan V1): the installed voices, and how a saved source is reopened for a restore; null: no voice. */
        val voices: InstalledVoices? = null,
        /** Reopens a saved source by its key (and the title it was saved with) for a restore. */
        val readSources: (suspend (key: String, title: String) -> ReadSource?)? = null,
        val preferredVoice: () -> VoiceId? = { null },
        val voiceSpeed: () -> Float = { 1f },
        /** Plan G24: "Spanish voice" for the notification when the phone's Spanish voice reads; see [PlayerEngine]'s voiceWord. */
        val voiceWord: (language: String) -> String? = { null },
        /**
         * What a tap on the notification or the lock screen's player opens (G18): the app's own intent, which brings
         * its existing activity forward at the Player. Null: the package's launch intent.
         */
        val openApp: ((Context) -> Intent)? = null,
    )

    companion object {
        private const val TAG = "PlaybackService"

        @Volatile private var dependencies: Dependencies? = null
        private val current = MutableStateFlow<PlayerEngine?>(null)

        /** The running service's engine, or null while the service isn't running. */
        val engine: StateFlow<PlayerEngine?> = current

        fun install(dependencies: Dependencies) { this.dependencies = dependencies }
    }

    private var engine: PlayerEngine? = null
    private var session: MediaLibrarySession? = null
    private var headset: HeadsetAutoplay? = null
    private var backButton: SkipBackButton? = null
    private val callbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * In the app's language (Plan L2 Task 3). On API 33+ Android gives the service the per-app language itself; below
     * 33 the app puts the language chosen in its Settings on the application's resources, and the service follows them.
     */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(followAppLocales(base))
    }

    override fun onCreate() {
        super.onCreate()
        val deps = dependencies ?: run {
            // The app installs the dependencies in Application.onCreate (via the hub); without them there's no library.
            Log.w(TAG, "Started without dependencies; stopping")
            stopSelf()
            return
        }
        val replayGain = ReplayGainProcessor()
        val player = buildPlayer(this, replayGain)
        val prefs = getSharedPreferences(PlayerSettingsKeys.PREFS, MODE_PRIVATE)
        val e = PlayerEngine(
            player = player,
            media = deps.media,
            playback = deps.playback,
            prefs = prefs,
            focus = FocusPolicy(SystemFocusRequester(this)),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            effects = EffectsSession(this),
            replayGain = replayGain,
            artwork = deps.artwork,
            voices = deps.voices,
            readSources = deps.readSources,
            preferredVoice = deps.preferredVoice,
            defaultVoiceSpeed = deps.voiceSpeed,
            // Music under the voice (Plan V2) plays on a second player built like the first, with its own gain processor.
            musicUnderFactory = { ReplayGainProcessor().let { rg -> buildPlayer(this, rg) to rg } },
            readingTitle = { getString(R.string.player_reading_title, it) },
            voiceWord = deps.voiceWord,
        )
        engine = e
        val power = getSystemService(android.os.PowerManager::class.java)
        e.setScreenState { if (power?.isInteractive == true) "on" else "off" }
        val s = MediaLibrarySession.Builder(this, SessionPlayer(player, e), LibraryCallback(e, callbackScope, deps.browse, libraryChanges(deps.media)))
            .apply { sessionActivity(deps)?.let(::setSessionActivity) }
            .build()
        session = s
        backButton = SkipBackButton(e, prefs, { getString(R.string.player_session_skip_back, it) }, s::setMediaButtonPreferences)
        headset = HeadsetAutoplay(this, e::onHeadsetConnected).also { it.start() }
        e.restore()
        current.value = e
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        engine?.saveNow()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        current.value = null
        callbackScope.cancel()
        headset?.stop()
        backButton?.stop()
        engine?.release()          // saves first, then releases the player
        session?.release()
        engine = null
        session = null
        super.onDestroy()
    }

    private fun sessionActivity(deps: Dependencies): PendingIntent? =
        sessionActivityIntent(this, deps)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

}

/**
 * The session's callback: the browse tree (Android Auto), search, playing what a controller picks, and resumption.
 *
 * Browsing is [browse]'s; with none installed the root is empty. Lists are paged by the tree; search results are paged
 * here (the media index is in memory, so a page is a fresh search).
 *
 * A controller's items are routed by media id only, so a controller's URIs and artwork are never loaded:
 * - [onSetMediaItems]: the tree starts what the id names through the hub, then [PlayerEngine.loadedItems] answers, in
 *   turn after that call, with the engine's own items, index and position. Before answering, the callback tells the
 *   [SessionPlayer] to expect the session's hand-back of those items, which it drops (even if an engine command has
 *   replaced the playlist meanwhile), so the engine loads the player once. Nothing plays, or the engine doesn't
 *   answer within [PLAY_TIMEOUT_MS]: a failed future.
 * - [onAddMediaItems]: each id is appended through the tree ([MediaBrowseTree.add]; an audiobook plays instead) and
 *   the answer is no items, so the session adds nothing to the player itself. Nothing added: a failed future.
 *
 * Playback resumption: a play press (headset, Bluetooth, Auto) that finds the player empty, typically after the
 * process died, asks [onPlaybackResumption]; the engine restores the last active player paused from its saved state
 * and answers with its items and position. The session then hands those items back to [SessionPlayer.setMediaItems]
 * (dropped, as an expected hand-back: they're already loaded) and presses play, which goes through the engine. Nothing saved: a failed future.
 */
internal class LibraryCallback(
    private val engine: PlayerEngine,
    private val scope: CoroutineScope,
    private val browse: MediaBrowseTree? = null,
    /** The library changed; each folder a browser has opened is announced, so Android Auto's lists stay current. */
    private val changes: Flow<Unit> = emptyFlow(),
) : MediaLibrarySession.Callback {
    /** Folders a browser has opened. The session's calls, and the watch below, are on the main thread. */
    private val browsed = mutableSetOf<String>()
    private var watching = false

    /** Watches [changes] from the first browse on, so a phone that's never in a car never does the work. */
    private fun watchChanges(session: MediaLibrarySession) {
        if (watching) return
        watching = true
        scope.launch {
            try {
                changes.collect {
                    for (parentId in browsed.toList()) {
                        val count = browse?.children(parentId, 0, 0)?.size
                        if (count == null) browsed -= parentId else session.notifyChildrenChanged(parentId, count, null)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Auto's lists then refresh when it browses again, as they did before this watch.
                Log.w("PlaybackService", "Library watch for browsers ended", e)
            }
        }
    }

    /** Back (G17) is a custom command; trusted controllers (the notification, the system's player, the app) get it. */
    @androidx.annotation.OptIn(UnstableApi::class)
    override fun onConnectAsync(
        session: MediaSession, controller: MediaSession.ControllerInfo,
    ): ListenableFuture<MediaSession.ConnectionResult> {
        val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
        if (controller.isTrusted) {
            result.setAvailableSessionCommands(
                MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(SkipBackButton.COMMAND).build(),
            )
        }
        return Futures.immediateFuture(result.build())
    }

    override fun onCustomCommand(
        session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
    ): ListenableFuture<SessionResult> {
        if (customCommand.customAction != SkipBackButton.COMMAND.customAction) {
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
        engine.skipBack()                     // the Skip back setting's seconds, through the engine's rules
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    private val emptyRoot = MediaItem.Builder()
        .setMediaId("root")
        .setMediaMetadata(MediaMetadata.Builder().setIsBrowsable(true).setIsPlayable(false).build())
        .build()

    override fun onGetLibraryRoot(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> =
        Futures.immediateFuture(LibraryResult.ofItem(browse?.root() ?: emptyRoot, params))

    override fun onGetChildren(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int,
        pageSize: Int, params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val tree = browse ?: return Futures.immediateFuture(
            if (parentId == emptyRoot.mediaId) LibraryResult.ofItemList(ImmutableList.of(), params)
            else LibraryResult.ofError(SessionError.ERROR_BAD_VALUE),
        )
        browsed += parentId
        watchChanges(session)
        return future {
            tree.children(parentId, page, pageSize)?.let { LibraryResult.ofItemList(it, params) }
                ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }
    }

    override fun onGetItem(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        val tree = browse ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
        return future { tree.item(mediaId)?.let { LibraryResult.ofItem(it, null) } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE) }
    }

    override fun onSearch(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        val tree = browse ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED))
        return future {
            val count = tree.search(query).size
            session.notifySearchResultChanged(browser, query, count, params)
            LibraryResult.ofVoid(params)
        }
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val tree = browse ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED))
        return future { LibraryResult.ofItemList(pageOf(tree.search(query), page, pageSize), params) }
    }

    override fun onSetMediaItems(
        mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
        startIndex: Int, startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
        future { playRequested(mediaItems, startIndex).also { expectHandBack(mediaSession) } }

    override fun onAddMediaItems(
        mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> = future {
        val tree = browse ?: throw UnsupportedOperationException("No browse tree")
        // Each by id, in order: songs are appended through the hub (an audiobook or recent plays instead).
        var any = false
        for (item in mediaItems) if (tree.add(item.mediaId)) any = true
        if (!any) throw IllegalArgumentException("Nothing to add for ${mediaItems.map { it.mediaId }}")
        mutableListOf()                       // nothing for the session to add to the player itself
    }

    /** Plays the requested item through the tree and answers with what the engine loaded; throws if nothing played. */
    private suspend fun playRequested(items: List<MediaItem>, startIndex: Int): MediaSession.MediaItemsWithStartPosition {
        val tree = browse ?: throw UnsupportedOperationException("No browse tree")
        val item = items.getOrNull(startIndex) ?: items.firstOrNull() ?: throw IllegalArgumentException("No items")
        if (!tree.play(item.mediaId, item.requestMetadata.searchQuery)) throw IllegalArgumentException("Nothing plays for ${item.mediaId}")
        return withTimeoutOrNull(PLAY_TIMEOUT_MS) { engine.loadedItems() }
            ?: throw IllegalStateException("The engine loaded nothing for ${item.mediaId}")
    }

    override fun onPlaybackResumption(
        mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
        future { (engine.resumption() ?: throw UnsupportedOperationException("Nothing to resume")).also { expectHandBack(mediaSession) } }

    override fun onPlaybackResumption(
        mediaSession: MediaSession, controller: MediaSession.ControllerInfo,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = onPlaybackResumption(mediaSession, controller, true)

    /** The session hands the answer's items to its player next; the player drops them (see [SessionPlayer.expectHandBack]). */
    private fun expectHandBack(session: MediaSession) { (session.player as? SessionPlayer)?.expectHandBack() }

    /** [block] on [scope] as a future; an exception fails it, a cancellation cancels it. */
    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        scope.launch {
            try {
                future.set(block())
            } catch (e: CancellationException) {
                future.cancel(false)
                throw e
            } catch (e: Exception) {
                future.setException(e)
            }
        }
        return future
    }

    companion object {
        const val PLAY_TIMEOUT_MS = 5_000L

        /** [page] of [items] at [pageSize] a page; everything for a page size below 1. */
        fun <T> pageOf(items: List<T>, page: Int, pageSize: Int): List<T> =
            if (pageSize < 1) items else {
                val from = page.coerceAtLeast(0).toLong() * pageSize
                if (from >= items.size) emptyList() else items.drop(from.toInt()).take(pageSize)
            }
    }
}

/**
 * The session's view of the player: transport commands from outside controllers go through the engine's rules, and
 * what it reports is the engine's truth.
 *
 * - Next and previous are offered whenever a book with more than one chapter is loaded (a one-file book has no next
 *   item for ExoPlayer); they step chapters. The change is announced to the listeners the session gave, and anything
 *   ExoPlayer announces reaches them as these commands, not its own.
 * - A seek to another playlist item (Auto's queue) plays it through the engine, as a queue row tap does.
 * - A seek in a book, to any of its files, is the engine's too, so it counts as the user's move.
 * - In a book with chapters, positions, the duration and seeks are the chapter's (G16), and each new chapter is
 *   announced, so the notification's and lock screen's bar spans the chapter as the in-app player's does.
 * - The session's hand-back of [LibraryCallback]'s answers (a resumption's, a controller's request) is dropped
 *   ([expectHandBack]), and so are items that are already the engine's, except that another start index moves there:
 *   the engine is the only thing that loads the player.
 */
internal class SessionPlayer(player: ExoPlayer, private val engine: PlayerEngine) : ForwardingPlayer(player) {
    private val listeners = LinkedHashMap<Player.Listener, Player.Listener>()   // as given → as registered

    init {
        engine.onChapterStepsChanged = { announceCommands() }
        engine.onChapterChanged = { announceChapter() }
    }

    override fun play() = engine.play()
    override fun pause() = engine.pause()
    override fun setPlayWhenReady(playWhenReady: Boolean) = if (playWhenReady) engine.play() else engine.pause()
    override fun seekToNext() = engine.next()
    override fun seekToNextMediaItem() = engine.next()
    override fun seekToPrevious() = engine.previous()
    override fun seekToPreviousMediaItem() = engine.previous()
    override fun seekBack() = engine.skipBack()
    override fun seekForward() = engine.skipForward()

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        if (isMusic() && mediaItemIndex != currentMediaItemIndex) {
            engine.playMediaItem(mediaItemIndex, if (positionMs == C.TIME_UNSET) 0L else positionMs)
        } else if (isBook()) {
            seekBook(mediaItemIndex, positionMs)
        } else {
            super.seekTo(mediaItemIndex, positionMs)
        }
    }

    /**
     * A seek in a book, through the engine: within the chapter playing when it's the item on (that is what the session
     * reports, below), else [positionMs] into that file. It doesn't start a paused book.
     */
    @androidx.annotation.OptIn(UnstableApi::class)
    private fun seekBook(mediaItemIndex: Int, positionMs: Long) {
        val ms = if (positionMs == C.TIME_UNSET) 0L else positionMs
        if (mediaItemIndex == currentMediaItemIndex && engine.chapterSpan() != null) engine.seekTo(ms) else engine.seekToFile(mediaItemIndex, ms)
    }

    // A book with chapters (G16): what the session reports, and a seek it sends, are within the chapter playing, so the
    // notification's and lock screen's bar spans the chapter, not the whole file. The engine's seek lands in that
    // chapter (and counts as the user's move, as the in-app bar's does). Otherwise, the file as ExoPlayer has it.
    @androidx.annotation.OptIn(UnstableApi::class)
    override fun seekTo(positionMs: Long) { if (isBook()) seekBook(currentMediaItemIndex, positionMs) else super.seekTo(positionMs) }
    override fun getCurrentPosition(): Long = inChapter(super.getCurrentPosition())
    override fun getContentPosition(): Long = inChapter(super.getContentPosition())
    override fun getBufferedPosition(): Long = inChapter(super.getBufferedPosition())
    override fun getContentBufferedPosition(): Long = inChapter(super.getContentBufferedPosition())
    override fun getDuration(): Long = engine.chapterSpan()?.durationMs ?: super.getDuration()
    override fun getContentDuration(): Long = engine.chapterSpan()?.durationMs ?: super.getContentDuration()
    override fun getBufferedPercentage(): Int {
        val span = engine.chapterSpan() ?: return super.getBufferedPercentage()
        return (bufferedPosition * 100 / span.durationMs).toInt().coerceIn(0, 100)
    }

    /** [positionMs] into the current file as ms into the chapter playing; unchanged without one. */
    private fun inChapter(positionMs: Long): Long {
        val span = engine.chapterSpan() ?: return positionMs
        return (positionMs - span.startMs).coerceIn(0L, span.durationMs)
    }

    /** ExoPlayer's [position] (a seek's old or new place) as the session reports it: in its own chapter. */
    private fun inChapter(position: Player.PositionInfo): Player.PositionInfo {
        val span = engine.chapterSpan(position.mediaItemIndex, position.positionMs) ?: return position
        fun rel(ms: Long) = (ms - span.startMs).coerceIn(0L, span.durationMs)
        return Player.PositionInfo(
            position.windowUid, position.mediaItemIndex, position.mediaItem, position.periodUid, position.periodIndex,
            rel(position.positionMs), rel(position.contentPositionMs), position.adGroupIndex, position.adIndexInAdGroup,
        )
    }

    /**
     * Another chapter is playing (or a book was loaded): the session's listeners are told its bar changed, so the
     * notification and lock screen redraw it. The metadata event makes the session re-read the duration (it does so
     * on a metadata, item or timeline change only); the discontinuity re-reads the position. ExoPlayer itself says
     * nothing when playback crosses a chapter mark inside a file.
     */
    private fun announceChapter() {
        if (listeners.isEmpty()) return
        val now = positionInfo()
        val metadata = mediaMetadata
        listeners.keys.toList().forEach {
            it.onMediaMetadataChanged(metadata)
            it.onPositionDiscontinuity(now, now, Player.DISCONTINUITY_REASON_INTERNAL)
        }
    }

    private fun positionInfo(): Player.PositionInfo {
        val timeline = currentTimeline
        val index = currentMediaItemIndex
        var windowUid: Any? = null
        var periodUid: Any? = null
        var periodIndex = C.INDEX_UNSET
        if (!timeline.isEmpty && index in 0 until timeline.windowCount) {
            val window = timeline.getWindow(index, Timeline.Window())
            windowUid = window.uid
            periodIndex = currentPeriodIndex
            if (periodIndex in 0 until timeline.periodCount) periodUid = timeline.getPeriod(periodIndex, Timeline.Period(), true).uid
        }
        return Player.PositionInfo(
            windowUid, index, currentMediaItem, periodUid, periodIndex, currentPosition, contentPosition, C.INDEX_UNSET, C.INDEX_UNSET,
        )
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    override fun seekToDefaultPosition() {
        if (isBook()) seekBook(currentMediaItemIndex, C.TIME_UNSET) else super.seekToDefaultPosition()
    }
    override fun seekToDefaultPosition(mediaItemIndex: Int) = when {
        isMusic() -> engine.playMediaItem(mediaItemIndex, 0L)
        isBook() -> seekBook(mediaItemIndex, C.TIME_UNSET)
        else -> super.seekToDefaultPosition(mediaItemIndex)
    }

    private fun isMusic() = engine.ui.value.now is NowPlaying.Music
    private fun isBook() = engine.ui.value.now is NowPlaying.Book
    private fun isVoice() = engine.ui.value.now is NowPlaying.Voice

    override fun getAvailableCommands(): Player.Commands = withChapterSteps(super.getAvailableCommands())

    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

    /** Chapter (or paragraph) steps when the engine offers them; no seeking within the voice's carrier item. */
    private fun withChapterSteps(commands: Player.Commands): Player.Commands {
        var c = commands
        if (engine.chapterSteps) c = c.buildUpon().addAll(*CHAPTER_STEPS).build()
        if (isVoice()) c = c.buildUpon().removeAll(*VOICE_NO_SEEK).build()
        return c
    }

    override fun addListener(listener: Player.Listener) {
        val registered = CommandsListener(listener)
        listeners[listener] = registered
        super.addListener(registered)
    }

    override fun removeListener(listener: Player.Listener) {
        listeners.remove(listener)?.let { super.removeListener(it) }
    }

    private fun announceCommands() {
        val commands = availableCommands
        listeners.values.toList().forEach { it.onAvailableCommandsChanged(commands) }
    }

    /**
     * Passes every event on, except that ExoPlayer's available commands are replaced by the session's, and a
     * discontinuity's positions are given in their chapters (as [getCurrentPosition] is). Each method is
     * written out: Kotlin's `by` doesn't delegate a Java interface's default methods, and all of Player.Listener's are.
     */
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    private inner class CommandsListener(private val l: Player.Listener) : Player.Listener {
        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) =
            l.onAvailableCommandsChanged(withChapterSteps(availableCommands))
        override fun onEvents(player: Player, events: Player.Events) = l.onEvents(player, events)
        override fun onTimelineChanged(timeline: Timeline, reason: Int) = l.onTimelineChanged(timeline, reason)
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = l.onMediaItemTransition(mediaItem, reason)
        override fun onTracksChanged(tracks: Tracks) = l.onTracksChanged(tracks)
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = l.onMediaMetadataChanged(mediaMetadata)
        override fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) = l.onPlaylistMetadataChanged(mediaMetadata)
        override fun onIsLoadingChanged(isLoading: Boolean) = l.onIsLoadingChanged(isLoading)
        override fun onLoadingChanged(isLoading: Boolean) = l.onLoadingChanged(isLoading)
        override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) = l.onTrackSelectionParametersChanged(parameters)
        override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) = l.onPlayerStateChanged(playWhenReady, playbackState)
        override fun onPlaybackStateChanged(playbackState: Int) = l.onPlaybackStateChanged(playbackState)
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = l.onPlayWhenReadyChanged(playWhenReady, reason)
        override fun onPlaybackSuppressionReasonChanged(reason: Int) = l.onPlaybackSuppressionReasonChanged(reason)
        override fun onIsPlayingChanged(isPlaying: Boolean) = l.onIsPlayingChanged(isPlaying)
        override fun onRepeatModeChanged(repeatMode: Int) = l.onRepeatModeChanged(repeatMode)
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = l.onShuffleModeEnabledChanged(shuffleModeEnabled)
        override fun onPlayerError(error: PlaybackException) = l.onPlayerError(error)
        override fun onPlayerErrorChanged(error: PlaybackException?) = l.onPlayerErrorChanged(error)
        override fun onPositionDiscontinuity(reason: Int) = l.onPositionDiscontinuity(reason)
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) =
            l.onPositionDiscontinuity(inChapter(oldPosition), inChapter(newPosition), reason)
        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) = l.onPlaybackParametersChanged(playbackParameters)
        override fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) = l.onSeekBackIncrementChanged(seekBackIncrementMs)
        override fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) = l.onSeekForwardIncrementChanged(seekForwardIncrementMs)
        override fun onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs: Long) =
            l.onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs)
        override fun onAudioSessionIdChanged(audioSessionId: Int) = l.onAudioSessionIdChanged(audioSessionId)
        override fun onAudioAttributesChanged(audioAttributes: AudioAttributes) = l.onAudioAttributesChanged(audioAttributes)
        override fun onVolumeChanged(volume: Float) = l.onVolumeChanged(volume)
        override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) = l.onSkipSilenceEnabledChanged(skipSilenceEnabled)
        override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) = l.onDeviceInfoChanged(deviceInfo)
        override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) = l.onDeviceVolumeChanged(volume, muted)
        override fun onVideoSizeChanged(videoSize: VideoSize) = l.onVideoSizeChanged(videoSize)
        override fun onSurfaceSizeChanged(width: Int, height: Int) = l.onSurfaceSizeChanged(width, height)
        override fun onRenderedFirstFrame() = l.onRenderedFirstFrame()
        override fun onCues(cues: List<Cue>) = l.onCues(cues)
        override fun onCues(cueGroup: CueGroup) = l.onCues(cueGroup)
        override fun onMetadata(metadata: Metadata) = l.onMetadata(metadata)
    }

    /**
     * One hand-back is coming: [LibraryCallback] has answered a controller's request (or a resumption) with the
     * engine's items, and the session passes them to [setMediaItems] next. That call is dropped whatever the playlist
     * is by then (an engine command may have replaced it meanwhile), so it never loads into ExoPlayer. One-shot: used
     * by the next set, and a newer answer just sets it again. Main thread, as the session's calls are.
     */
    fun expectHandBack() { handBackExpected = true }
    private var handBackExpected = false

    /** A hand-back to drop: the one expected, or the engine's own items, or nothing at all. */
    private fun dropped(items: List<MediaItem>): Boolean {
        if (handBackExpected) {
            handBackExpected = false
            return true
        }
        return items.isEmpty() || isEngines(items)
    }

    override fun setMediaItems(mediaItems: List<MediaItem>) { if (!dropped(mediaItems)) super.setMediaItems(mediaItems) }
    override fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean) {
        if (!dropped(mediaItems)) super.setMediaItems(mediaItems, resetPosition)
    }
    @androidx.annotation.OptIn(UnstableApi::class)
    override fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) {
        val answered = handBackExpected
        if (!dropped(mediaItems)) return super.setMediaItems(mediaItems, startIndex, startPositionMs)
        // Not an answer's hand-back but the queue already on, sent again to start at another item: go there, no reload.
        if (!answered && startIndex in mediaItems.indices && startIndex != currentMediaItemIndex) seekTo(startIndex, startPositionMs)
    }
    override fun setMediaItem(mediaItem: MediaItem) { if (!dropped(listOf(mediaItem))) super.setMediaItem(mediaItem) }
    override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) {
        if (!dropped(listOf(mediaItem))) super.setMediaItem(mediaItem, resetPosition)
    }
    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) {
        if (!dropped(listOf(mediaItem))) super.setMediaItem(mediaItem, startPositionMs)
    }

    // A controller's add is appended by the engine ([LibraryCallback.onAddMediaItems] answers with no items): the
    // session's empty add, or the engine's own items, are nothing to do. The hand-back token is for sets only.
    override fun addMediaItems(mediaItems: List<MediaItem>) { if (!addDropped(mediaItems)) super.addMediaItems(mediaItems) }
    override fun addMediaItems(index: Int, mediaItems: List<MediaItem>) {
        if (!addDropped(mediaItems)) super.addMediaItems(index, mediaItems)
    }
    override fun addMediaItem(mediaItem: MediaItem) { if (!addDropped(listOf(mediaItem))) super.addMediaItem(mediaItem) }
    override fun addMediaItem(index: Int, mediaItem: MediaItem) {
        if (!addDropped(listOf(mediaItem))) super.addMediaItem(index, mediaItem)
    }

    private fun addDropped(items: List<MediaItem>) = items.isEmpty() || isEngines(items)

    private fun isEngines(items: List<MediaItem>): Boolean =
        items.isNotEmpty() && items.size == mediaItemCount && items.indices.all { items[it].mediaId == getMediaItemAt(it).mediaId }

    private companion object {
        val CHAPTER_STEPS = intArrayOf(
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        )
        val VOICE_NO_SEEK = intArrayOf(
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_MEDIA_ITEM, Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
        )
    }
}

/**
 * Back on the notification, lock screen and system player (G17): one button, "Back 30 seconds" with the Skip back
 * setting's seconds, offered while a book is loaded ([PlayerEngine.skipBackOffered]); it sends [COMMAND], which
 * [LibraryCallback] passes to [PlayerEngine.skipBack]. It sits in the overflow slot, so a book's previous and next
 * chapter keep their places beside play. The button follows the setting: a change re-labels it at once.
 */
internal class SkipBackButton(
    private val engine: PlayerEngine,
    private val prefs: SharedPreferences,
    private val label: (Int) -> String,
    private val apply: (List<CommandButton>) -> Unit,
) {
    private var shown: Int? = null           // the seconds on the button shown, or null for none
    private val settingChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PlayerSettingsKeys.SKIP_BACK_S) update()
    }

    init {
        engine.onSkipBackOfferedChanged = { update() }
        prefs.registerOnSharedPreferenceChangeListener(settingChanged)
        update()
    }

    fun stop() {
        engine.onSkipBackOfferedChanged = null
        prefs.unregisterOnSharedPreferenceChangeListener(settingChanged)
    }

    private fun update() {
        val seconds = if (engine.skipBackOffered) engine.skipBackSeconds else null
        if (seconds == shown) return
        shown = seconds
        apply(if (seconds == null) emptyList() else listOf(button(seconds, label(seconds))))
    }

    companion object {
        val COMMAND = SessionCommand("app.granger.player.SKIP_BACK", Bundle.EMPTY)

        @androidx.annotation.OptIn(UnstableApi::class)
        fun button(seconds: Int, label: String): CommandButton = CommandButton.Builder(icon(seconds))
            .setDisplayName(label)
            .setSessionCommand(COMMAND)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()

        /** Media3's back icon with the setting's number on it, when it has one; a plain back arrow otherwise. */
        @androidx.annotation.OptIn(UnstableApi::class)
        fun icon(seconds: Int): Int = when (seconds) {
            5 -> CommandButton.ICON_SKIP_BACK_5
            10 -> CommandButton.ICON_SKIP_BACK_10
            15 -> CommandButton.ICON_SKIP_BACK_15
            30 -> CommandButton.ICON_SKIP_BACK_30
            else -> CommandButton.ICON_SKIP_BACK
        }
    }
}

/**
 * The intent behind a tap on the session (G18). The package's launch intent alone (what this used to be) carries the
 * package as well as the component, so it isn't the same intent as the launcher's that started the task; with only
 * NEW_TASK, Android then starts a second MainActivity on top of the running one (standard launch mode) instead of
 * bringing the task forward. The app's own intent ([Dependencies.openApp]) says SINGLE_TOP and CLEAR_TOP.
 */
internal fun sessionActivityIntent(context: Context, deps: PlaybackService.Dependencies?): Intent? =
    deps?.openApp?.invoke(context) ?: context.packageManager.getLaunchIntentForPackage(context.packageName)

/** Once per burst of changes to the library (a scan writes many), never for what's already there at the start. */
@OptIn(FlowPreview::class)
internal fun libraryChanges(media: MediaLibrary): Flow<Unit> =
    combine(media.tracks, media.audiobooks) { _, _ -> }.drop(1).debounce(LIBRARY_CHANGE_SETTLE_MS)

private const val LIBRARY_CHANGE_SETTLE_MS = 2_000L

/** [base], or [base] in the application's locales when they differ (the app's own language below API 33). */
internal fun followAppLocales(base: Context): Context {
    val app = base.applicationContext ?: return base
    val locales = app.resources.configuration.locales
    if (locales == base.resources.configuration.locales) return base
    return base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocales(locales) })
}
