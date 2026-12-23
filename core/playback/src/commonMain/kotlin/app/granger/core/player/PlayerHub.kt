package app.granger.core.player

import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.Flow
import app.granger.core.library.AudioBookmark
import app.granger.core.library.Audiobook
import app.granger.core.library.AudiobookChapter
import app.granger.core.library.Track
import app.granger.core.player.voice.VoiceProgress
import app.granger.core.speech.ReadAddress
import app.granger.core.speech.ReadChapter
import app.granger.core.speech.ReadSource
import app.granger.core.speech.VoiceId
import kotlinx.coroutines.flow.StateFlow

/** What a play started from; written to recent plays. [key] follows `RecentPlay.key` ("album:<albumKey>", "songs", …). */
data class PlaySource(val key: String, val title: String)

sealed interface NowPlaying {
    data object Idle : NowPlaying

    /**
     * [index] is the track's position in the queue as [PlayerHub.queue] lists it (play order). [repeat]: 0 off, 1 all,
     * 2 one. [source] is the [PlaySource.key] the queue was played from ("album:<albumKey>", …; empty when unknown).
     */
    data class Music(
        val track: Track, val index: Int, val queueSize: Int, val shuffle: Boolean, val repeat: Int, val source: String = "",
    ) : NowPlaying

    data class Book(val book: Audiobook, val chapter: AudiobookChapter, val chapterCount: Int, val speed: Float,
                    val skipSilence: Boolean, val volumeBoostMb: Int) : NowPlaying

    /**
     * The voice reading [title] (an article, a book, an answer; [sourceKey] names it as the saved place does), at
     * [sentence] of [paragraph], in [section] when the source has sections. [ended]: the source ran out; play reads it again.
     * [music] is the track playing under the voice (Plan V2), null when the voice is alone; [musicPlaying] whether it is heard.
     */
    data class Voice(
        val sourceKey: String, val title: String, val section: String?, val sentence: String, val paragraph: Int,
        val speed: Float, val voiceId: VoiceId, val ended: Boolean = false,
        val music: Music? = null, val musicPlaying: Boolean = false,
        /** The music under the voice's place within its track, for the Music tab. */
        val musicPositionMs: Long = 0L, val musicDurationMs: Long = 0L,
        /** Plan G24: the text's language when a voice other than the chosen one reads it for that language; else null. */
        val readsIn: String? = null,
    ) : NowPlaying
}

/**
 * The player as the UI shows it. For music [positionMs]/[durationMs] are within the track; for audiobooks they are
 * within the current chapter (the book-wide progress is the earlier chapters' durations plus [positionMs]); for the
 * voice [positionMs] is the time spent reading and [durationMs] is 0 (there is no bar).
 * [playing] is "wants to play" (true while buffering), which is what the play/pause button shows.
 */
data class PlayerUi(val now: NowPlaying, val playing: Boolean, val positionMs: Long, val durationMs: Long, val sleepRemainingMs: Long?) {
    companion object {
        val IDLE = PlayerUi(NowPlaying.Idle, playing = false, positionMs = 0L, durationMs = 0L, sleepRemainingMs = null)
    }
}

/** The media modes (spec §8): one ExoPlayer, one mode active at a time, each with its own saved state. The voice is a third mode, with the player's Reader tab. */
enum class PlayerMode { MUSIC, AUDIOBOOK }

/**
 * The saved music queue as it would resume: [queue] in play order (as [PlayerHub.queue] lists it), [index] the
 * current track's position in it, [positionMs] within that track. [repeat]: 0 off, 1 all, 2 one.
 */
data class SavedMusic(val queue: List<Track>, val index: Int, val positionMs: Long, val shuffle: Boolean, val repeat: Int) {
    val track: Track get() = queue[index]
}

/**
 * The last audiobook as it would resume: [chapter] and [inChapterMs] are where its saved state points ([state] is
 * null for a book that was loaded but never saved: its first chapter, at 0). [chapters] are in ordinal order.
 */
data class SavedBook(
    val book: Audiobook,
    val chapters: List<AudiobookChapter>,
    val chapter: AudiobookChapter,
    val inChapterMs: Long,
    val speed: Float,
    val skipSilence: Boolean,
    val volumeBoostMb: Int,
    val finished: Boolean,
)

/** The voice's source's chapters (Plan U2, Reader's Chapters sheet) and the one the voice is in (null before the first). */
data class VoiceChapters(val chapters: List<ReadChapter>, val current: Int?)

/** The last thing the voice read, at the sentence it stopped on. */
data class SavedVoice(val sourceKey: String, val title: String, val section: String?, val address: ReadAddress, val speed: Float, val voiceId: VoiceId?)

/**
 * Each mode's saved state, read from the db without loading anything into the player; it follows every save.
 * [music]/[book]/[voice] are null for a mode never used. [lastMode] is the tab last loaded (what a restore brings
 * back), null when the voice was last ([lastWasVoice]). [lastMedia] is the media mode last loaded, kept while the
 * voice reads (it names the player's media tab, Plan U2). [loaded] is false until the db has been read once.
 */
data class SavedModes(
    val music: SavedMusic?, val book: SavedBook?, val lastMode: PlayerMode?, val loaded: Boolean = true,
    val voice: SavedVoice? = null, val lastWasVoice: Boolean = false, val lastMedia: PlayerMode? = lastMode,
) {
    companion object {
        val UNKNOWN = SavedModes(null, null, null, loaded = false)
    }
}

/**
 * The one way the app talks to the player (spec §8). Calls are fire-and-forget and run in order; [ui] and [queue]
 * reflect them once applied.
 */
interface PlayerHub {
    val ui: StateFlow<PlayerUi>

    /** One-off lines for the user when the player had to give up on something ("Couldn't play …"). */
    val notices: Flow<String> get() = emptyFlow()

    /** The music queue in play order (empty while an audiobook is the active player). */
    val queue: StateFlow<List<Track>>

    /** Both modes' saved states, for showing the inactive one without loading it. The player stays their only writer. */
    val saved: StateFlow<SavedModes>

    /** The sentence the voice is on, null while nothing is read; the readers mark and follow from this. */
    val voiceProgress: StateFlow<VoiceProgress?>

    /**
     * Makes [mode] the active one and plays it. Already active: plays. Otherwise the active mode is saved first (as
     * any switch does), then [mode] is loaded from its saved state (music: the saved queue, track, position, shuffle
     * and repeat; audiobook: the last book at its saved position) and played. Nothing happens for a mode never used.
     */
    fun activate(mode: PlayerMode)

    fun playTracks(trackIds: List<String>, startIndex: Int, shuffle: Boolean, source: PlaySource)
    /**
     * Plays the audiobook from [at], else from its saved position. A book whose state is finished starts from its
     * first chapter instead; playing a book un-finishes it (its next save writes `finished = false`).
     */
    fun playAudiobook(id: String, at: AudioBookmark? = null)

    /**
     * Reads [source] aloud from [from] (its start when null) with [voice], else the preferred voice, else the first
     * one installed. Whatever was playing is saved and stopped first (the voice does not mix in V1). Nothing happens
     * when no voice can speak.
     */
    fun readAloud(source: ReadSource, from: ReadAddress? = null, voice: VoiceId? = null)

    /** Stops the voice and empties the player, saving its place. No-op when the voice isn't the active mode. */
    fun stopVoice()

    /**
     * Stops whatever plays (an album's Stop, Plan U2 Decision 8): its place is saved, as a switch saves it, and the
     * player empties. Listen's card and the media tab still offer the saved queue. No-op with nothing loaded.
     */
    fun stop()

    /** Voice only: by paragraph and by sentence. [jumpTo] moves the voice to an address of its source. */
    fun nextParagraph(); fun previousParagraph(); fun nextSentence(); fun previousSentence(); fun jumpTo(address: ReadAddress)

    /** The voice's chapters, read from its source; null while the voice isn't the mode. [jumpToChapter] goes to one's first sentence. */
    suspend fun voiceChapters(): VoiceChapters?
    fun jumpToChapter(index: Int)

    /**
     * Music under the voice (Plan V2). Starting the voice while music plays keeps the music at [setMixLevel]'s level
     * (0–1, remembered), and starting music while the voice reads puts it underneath; the transport drives the
     * voice, and the music has these of its own. No-ops without music under the voice. Shuffle, repeat and the queue
     * ([setShuffle] to [addToQueue]) work on the music wherever it plays.
     */
    fun setMixLevel(level: Float); fun playPauseMusic(); fun nextMusic(); fun previousMusic(); fun seekMusic(positionMs: Long)

    /** Switches the reading voice to [voice] (an installed one) at the current sentence; no-op when the voice isn't the mode. */
    fun setVoice(voice: VoiceId)

    /**
     * The book page has just written [finished] into [audiobookId]'s state. If that book is loaded, the player adopts
     * it (so its next save doesn't undo it) and saves; unfinished while at the end, it goes back to the first chapter.
     * Otherwise nothing happens: the row is the library's.
     */
    fun setFinished(audiobookId: String, finished: Boolean)

    /**
     * Their download is being removed: if the loaded book is [audiobookId], or the music queue holds any of
     * [trackIds], the player saves its place and empties, rather than sitting there unplayable.
     */
    fun unload(audiobookId: String, trackIds: Set<String>)
    fun playPause(); fun next(); fun previous()

    /** Audiobooks: ± the skip interval; the voice: a sentence back or forward; music: no-op. */
    fun skipBack(); fun skipForward()

    /** Music: within the track. Audiobooks: within the current chapter (as [PlayerUi.positionMs]). */
    fun seekTo(positionMs: Long); fun seekToChapter(ordinal: Int)

    /**
     * [setShuffle] and [cycleRepeat] change the saved queue's while no music is loaded, without loading or playing it.
     * [moveInQueue] and [removeFromQueue] take positions in [queue] (play order).
     */
    fun setShuffle(on: Boolean); fun cycleRepeat(); fun moveInQueue(from: Int, to: Int); fun removeFromQueue(i: Int)

    /** Plays the queue's [position] (play order, as the queue sheet lists it) from its start. Music only. */
    fun playQueueItem(position: Int)
    fun playNext(trackIds: List<String>); fun addToQueue(trackIds: List<String>)
    /** Audiobooks 0.5–3.0 through ExoPlayer; the voice 0.7–2.0 through its engine. */
    fun setSpeed(speed: Float)

    /**
     * The audiobook's own settings: the loaded one's, else the saved one's ([SavedModes.book]), changed without
     * loading or playing it. [setBookSpeed] is [setSpeed] for the book only: it never changes the voice's.
     */
    fun setBookSpeed(speed: Float); fun setSkipSilence(on: Boolean); fun setVolumeBoost(mb: Int)
    fun startSleepTimer(setting: SleepSetting); fun cancelSleepTimer()

    /** A bookmark at the audiobook's position, or the saved one's ([SavedModes.book]) with none loaded; its id, or -1 with neither. */
    suspend fun addBookmark(title: String): Long
}

/** The player's prefs (Android: the SharedPreferences file [PREFS]) shared by the player and the media settings screen. */
object PlayerSettingsKeys {
    const val PREFS = "player"

    /** A [ReplayGainMode] name; default AUTO. */
    const val REPLAYGAIN_MODE = "replaygain_mode"

    /** Seconds; default 30 each. */
    const val SKIP_BACK_S = "skip_back_s"
    const val SKIP_FORWARD_S = "skip_forward_s"

    /** Resume when a headset connects; default false (as in Auxio). */
    const val HEADSET_AUTOPLAY = "headset_autoplay"

    /** Folders left out of the phone's music scan (GRA-132): a string set of `StoragePlace`s ("primary:Music/Rock/"). */
    const val EXCLUDED_FOLDERS = "excluded_folders"

    /** Music under the voice, 0–1 (Plan V2); default [DEFAULT_MIX]. */
    const val MIX_LEVEL = "mix_level"
    const val DEFAULT_MIX = 0.3f

    // Kept by the engine, not settings: which player to restore and when it was paused (survive process death).
    // Public since Plan I6 (the saved-modes reader is shared; Android's engine writes them).
    const val LAST_MODE = "last_mode"
    /** The media mode last loaded ([LAST_MODE] without the voice): music or audiobook. */
    const val LAST_MEDIA = "last_media"
    const val LAST_AUDIOBOOK = "last_audiobook"
    const val LAST_VOICE = "last_voice"
    const val PAUSED_AT = "paused_at"
}
