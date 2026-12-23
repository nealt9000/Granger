package app.granger.core.player

import app.granger.core.library.AudioBookmark
import app.granger.core.library.AudiobookState
import app.granger.core.library.MediaLibrary
import app.granger.core.library.MusicState
import app.granger.core.library.PlaybackDao
import app.granger.core.library.RecentPlay
import app.granger.core.library.Track
import kotlin.random.Random
import kotlinx.coroutines.flow.first

/**
 * Changes to a mode's saved state while it isn't the one loaded (GRA-140): the inactive media tab's shuffle, repeat,
 * speed, skip silence, boost and bookmark. Nothing is loaded and nothing starts or stops; [SavedModesReader] shows the
 * change, and activating the mode plays with it. The players call this from their command queue, so an edit can't
 * cross a switch.
 *
 * Edits keep `updatedAt`: it says when the mode was last played (the last book, the auto-rewind), not last changed.
 */
class SavedStateEditor(
    private val media: MediaLibrary,
    private val playback: PlaybackDao,
    private val prefs: PlayerPrefs,
    private val random: Random,
    private val now: () -> Long,
) {
    suspend fun setShuffle(on: Boolean) = editMusic { it.setShuffle(on) }
    suspend fun cycleRepeat() = editMusic { it.repeat = (it.repeat + 1) % 3 }
    suspend fun setSpeed(speed: Float) = editBook { it.copy(speed = speed) }
    suspend fun setSkipSilence(on: Boolean) = editBook { it.copy(skipSilence = on) }
    suspend fun setVolumeBoost(mb: Int) = editBook { it.copy(volumeBoostMb = mb.coerceAtLeast(0)) }

    /** A bookmark at the saved audiobook position; its id, or -1 with no saved book. */
    suspend fun addBookmark(title: String): Long {
        val s = lastBook() ?: return -1L
        return playback.insertBookmark(AudioBookmark(0L, s.audiobookId, s.trackId, s.positionMs, title, "", now()))
    }

    private suspend fun editMusic(edit: (MusicQueue) -> Unit) {
        val state = playback.musicState() ?: return
        val q = restoreQueue(state, random) { media.track(it) }?.queue ?: return
        edit(q)
        playback.upsertMusicState(q.toState(state.positionMs, state.sourceKey, state.updatedAt))
    }

    private suspend fun editBook(edit: (AudiobookState) -> AudiobookState) {
        playback.upsertAudiobookState(edit(lastBook() ?: return))
    }

    /** The saved book's row, at a place the book still has: its first chapter with no row yet, or when the row's file has gone. */
    private suspend fun lastBook(): AudiobookState? {
        val states = playback.observeAudiobookStates().first()
        val id = lastAudiobookId(prefs, states, media) ?: return null
        val chapters = media.chapters(id).first().sortedBy { it.ordinal }
        val start = chapters.firstOrNull() ?: return null
        val row = states.firstOrNull { it.audiobookId == id }
            ?: return AudiobookState(id, start.trackId, start.startMs, 1f, false, 0, false, now())
        return if (chapters.any { it.trackId == row.trackId }) row else row.copy(trackId = start.trackId, positionMs = start.startMs)
    }
}

/**
 * The Recent row for the saved queue [state] being played again, on [track]. The state keeps what it was started from
 * by key only, so the title comes from the row that play wrote; once history was cleared, from what the key names (an
 * album's from [track]). Null when neither gives a title (all songs, a deleted playlist): no row rather than a nameless one.
 */
suspend fun resumedPlay(playback: PlaybackDao, state: MusicState, track: Track, now: Long): RecentPlay? {
    val key = state.sourceKey.ifEmpty { return null }
    val title = playback.recentPlay(key)?.title ?: run {
        val list = key.substringBefore('\u001F')      // without the collection it was played in
        val name = list.substringAfter(':', "")
        when (list.substringBefore(':')) {
            "album" -> track.album
            "artist", "genre" -> name
            "playlist" -> name.toLongOrNull()?.let { playback.playlist(it) }?.name.orEmpty()
            "folder" -> name.trimEnd('/').substringAfterLast('/')
            else -> ""
        }.ifEmpty { return null }
    }
    return RecentPlay(key, title, now)
}
