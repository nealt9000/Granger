package app.granger.player

import app.granger.core.library.Playlist
import app.granger.core.library.Playlists
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.MutableSharedFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.granger.UiText
import app.granger.core.library.AudioBookmark
import app.granger.core.library.AudiobookChapter
import app.granger.core.library.Track
import app.granger.core.player.NowPlaying
import app.granger.core.player.PlayerHub
import app.granger.core.player.PlayerNotices
import app.granger.core.player.PlayerMode
import app.granger.core.player.PlayerUi
import app.granger.core.player.SavedBook
import app.granger.core.player.SavedModes
import app.granger.core.player.SavedMusic
import app.granger.core.player.SleepSetting
import app.granger.core.player.VoiceChapters
import app.granger.core.player.voice.VoiceProgress
import app.granger.core.speech.VoiceId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import app.granger.screens.logWarn

// Shared since Plan I6 Task 2: the mini-player's and the full player's model, on both phones. Android's screens draw it
// as before; the iPhone's draw it in I6b.

/** Where the listener is in the whole book: the earlier chapters' durations plus the position in this one. */
data class BookProgress(val positionMs: Long, val durationMs: Long)

/**
 * The book-wide position for [chapter] at [inChapterMs]. [chapters] are the book's chapters (any order); with none
 * known yet, the chapter itself is all there is. [bookDurationMs] is the fallback total when chapters carry no
 * durations.
 */
fun bookProgress(chapters: List<AudiobookChapter>, chapter: AudiobookChapter, inChapterMs: Long, bookDurationMs: Long): BookProgress {
    val known = chapters.ifEmpty { listOf(chapter) }
    val before = known.filter { it.ordinal < chapter.ordinal }.sumOf { it.durationMs }
    val total = known.sumOf { it.durationMs }.takeIf { it > 0 } ?: bookDurationMs
    val position = before + inChapterMs.coerceAtLeast(0L)
    return BookProgress(if (total > 0) position.coerceAtMost(total) else position, total)
}

/**
 * The chapter a saved position ([trackId], [positionMs] into that file) falls in, and the ms into it, by the
 * player's own rule (core:player's `ChapterMap.chapterAt`/`inChapter`, internal there): files in the order the
 * chapters first name them; the last chapter starting at or before the position, counting every chapter of earlier
 * files; a file the book doesn't hold counts as its first file at 0. Null with no chapters.
 */
fun chapterAt(chapters: List<AudiobookChapter>, trackId: String, positionMs: Long): Pair<AudiobookChapter, Long>? {
    val ordered = chapters.sortedBy { it.ordinal }.ifEmpty { return null }
    val files = ordered.map { it.trackId }.distinct()
    val file = files.indexOf(trackId)
    var found = ordered.first()
    for (c in ordered) {
        val f = files.indexOf(c.trackId)
        if (f < file || (f == file && c.startMs <= positionMs)) found = c else if (f > file) break
    }
    val inChapter = if (found.trackId == trackId) (positionMs - found.startMs).coerceAtLeast(0L) else 0L
    return found to inChapter
}

/** Book-wide progress for a saved position, through [bookProgress] so the shelf and the player agree. A [finished] book is complete. */
fun bookProgressAt(
    chapters: List<AudiobookChapter>,
    trackId: String,
    positionMs: Long,
    bookDurationMs: Long,
    finished: Boolean = false,
): BookProgress {
    val at = chapterAt(chapters, trackId, positionMs)
    val progress = if (at == null) BookProgress(0L, bookDurationMs) else bookProgress(chapters, at.first, at.second, bookDurationMs)
    return if (finished) progress.copy(positionMs = progress.durationMs) else progress
}

/** The media mode [now] is; null when idle, and for the voice, whose tab is Reader. */
fun modeOf(now: NowPlaying): PlayerMode? = when (now) {
    is NowPlaying.Music -> PlayerMode.MUSIC
    is NowPlaying.Book -> PlayerMode.AUDIOBOOK
    is NowPlaying.Voice, NowPlaying.Idle -> null
}

/**
 * The full player's two tabs (Plan U2 Decision 4): Reader, the voice's player, and the media tab, which is Music or
 * Audiobook ([mediaMode]). Switching between music and audiobooks happens on Listen's shelves, not with a third tab.
 */
enum class ListenTab { READER, MEDIA }

/**
 * What the media tab holds: the live media mode (music under the voice counts), else the last one played, else Music.
 * Without an audiobook on the phone ([audiobooks] false) the last one played being an audiobook doesn't count: the tab
 * is never Audiobook then (Plan U2 Decision 7).
 */
fun mediaMode(now: NowPlaying, saved: SavedModes, audiobooks: Boolean = true): PlayerMode =
    modeOf(now) ?: (now as? NowPlaying.Voice)?.music?.let { PlayerMode.MUSIC }
        ?: saved.lastMedia?.takeIf { it != PlayerMode.AUDIOBOOK || audiobooks } ?: PlayerMode.MUSIC

/**
 * The player's tab: the one picked, else what's live (the voice: Reader; music or an audiobook: the media tab), else
 * the one last used, else the media tab (titled Music, with its shelf link).
 */
fun listenTab(picked: ListenTab?, now: NowPlaying, saved: SavedModes): ListenTab = picked ?: when (now) {
    is NowPlaying.Voice -> ListenTab.READER
    is NowPlaying.Music, is NowPlaying.Book -> ListenTab.MEDIA
    NowPlaying.Idle -> if (saved.lastWasVoice) ListenTab.READER else ListenTab.MEDIA
}

/** The saved queue as the music player shows it: paused at its saved track and position. */
fun SavedMusic.toUi(): PlayerUi = PlayerUi(
    NowPlaying.Music(track, index, queue.size, shuffle, repeat),
    playing = false, positionMs = positionMs, durationMs = track.durationMs, sleepRemainingMs = null,
)

/** The last audiobook as the audiobook player shows it: paused at its saved chapter and position. */
fun SavedBook.toUi(): PlayerUi = PlayerUi(
    NowPlaying.Book(book, chapter, chapters.size, speed, skipSilence, volumeBoostMb),
    playing = false, positionMs = inChapterMs, durationMs = chapter.durationMs, sleepRemainingMs = null,
)

/** The saved book's progress, as the shelf shows it (a finished book is complete). */
fun SavedBook.progress(): BookProgress = bookProgress(chapters, chapter, inChapterMs, book.durationMs)
    .let { if (finished) it.copy(positionMs = it.durationMs) else it }

/**
 * The mini-player and the full player's tabs. Everything goes through [hub]; [chapters] and [bookmarks] read the
 * library for the loaded audiobook, and [skipBackSeconds]/[skipForwardSeconds] are the audiobook skip settings (for
 * the buttons' labels). [audiobooks] is whether the phone holds an audiobook ([AudioShelves][app.granger.core.library.AudioShelves]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModel(
    private val hub: PlayerHub,
    private val chapters: (audiobookId: String) -> Flow<List<AudiobookChapter>> = { flowOf(emptyList()) },
    private val bookmarks: (audiobookId: String) -> Flow<List<AudioBookmark>> = { flowOf(emptyList()) },
    private val deleteBookmark: suspend (AudioBookmark) -> Unit = {},
    private val skipBackSeconds: () -> Int = { DEFAULT_SKIP_S },
    private val skipForwardSeconds: () -> Int = { DEFAULT_SKIP_S },
    audiobooks: Flow<Boolean> = flowOf(true),
    /** Keeps the voice picked in Reader as the user's choice (Settings' voice), so the next read uses it too. */
    private val chooseVoice: (VoiceId) -> Unit = {},
    /** Keeps the speed picked in Reader as the user's (Settings' speed), so the next read starts at it too. */
    private val chooseVoiceSpeed: (Float) -> Unit = {},
    /** Which side the one-item views show while the voice has music under it; the app's one. */
    private val focus: PlayerFocus = PlayerFocus(),
    /** The user's playlists, for Add to playlist from the full player; null leaves the button out. */
    private val playlists: Playlists? = null,
) : ViewModel() {
    val ui: StateFlow<PlayerUi> = hub.ui

    /** Whether the full player offers Add to playlist. */
    val canAddToPlaylist: Boolean get() = playlists != null

    /** Every playlist, by name, for the Add to playlist sheet. */
    val allPlaylists: StateFlow<List<Playlist>> = (playlists?.all ?: flowOf(emptyList()))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Adds the song that's on to [playlistId] (clean-up list: the full player had no Add to playlist). */
    fun addNowPlayingToPlaylist(playlistId: Long) {
        val track = musicNow()?.track ?: return
        val lists = playlists ?: return
        viewModelScope.launch {
            lists.add(playlistId, listOf(track.id))
            val name = allPlaylists.value.firstOrNull { it.id == playlistId }?.name
            ownNotices.tryEmit(if (name != null) UiText.Res("player_added_to", name) else UiText.Res("player_added_to_playlist"))
        }
    }

    /** Makes a playlist named [name] holding the song that's on. */
    fun newPlaylistWithNowPlaying(name: String) {
        val track = musicNow()?.track ?: return
        val lists = playlists ?: return
        if (name.isBlank()) return
        viewModelScope.launch {
            lists.create(name.trim(), listOf(track.id))
            ownNotices.tryEmit(UiText.Res("player_added_to", name.trim()))
        }
    }

    /** Adds [track], a song in the queue, to [playlistId]. */
    fun addQueuedToPlaylist(playlistId: Long, track: Track) {
        val lists = playlists ?: return
        viewModelScope.launch {
            lists.add(playlistId, listOf(track.id))
            val name = allPlaylists.value.firstOrNull { it.id == playlistId }?.name
            ownNotices.tryEmit(if (name != null) UiText.Res("player_added_to", name) else UiText.Res("player_added_to_playlist"))
        }
    }

    /** Makes a playlist named [name] holding [track], a song in the queue. */
    fun createPlaylistWithQueued(name: String, track: Track) {
        val lists = playlists ?: return
        if (name.isBlank()) return
        viewModelScope.launch {
            lists.create(name.trim(), listOf(track.id))
            ownNotices.tryEmit(UiText.Res("player_added_to", name.trim()))
        }
    }

    /** What the mini-player shows: the voice, or the music under it ([PlayerFocus]). */
    val mini: StateFlow<PlayerUi> = combine(hub.ui, focus.prefersMusic, PlayerUi::oneSide)
        .stateIn(viewModelScope, SharingStarted.Eagerly, hub.ui.value.oneSide(focus.prefersMusic.value))
    val queue: StateFlow<List<Track>> = hub.queue

    /** The phone holds an audiobook; true until the shelves first load, so a saved Audiobook tab doesn't flicker. */
    val hasAudiobooks: StateFlow<Boolean> = audiobooks.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Every mode's saved state: the media tab, when its mode isn't live, and Reader's Resume show one. */
    val saved: StateFlow<SavedModes> = hub.saved

    private val _pickedTab = MutableStateFlow<ListenTab?>(null)

    /** The tab the user picked in the player, or null for the default ([listenTab]). Picking one plays nothing. */
    val pickedTab: StateFlow<ListenTab?> = _pickedTab

    fun selectTab(tab: ListenTab) { _pickedTab.value = tab }

    /**
     * The player opens on what's live (or the tab last used): every way in calls this first. With music under the voice
     * it opens on the side the mini-player shows, and stays there while the two play and pause.
     */
    fun resetTab() {
        val now = hub.ui.value
        _pickedTab.value = when {
            now.musicUnder() == null -> null
            now.showsMusicUnder(focus.prefersMusic.value) -> ListenTab.MEDIA
            else -> ListenTab.READER
        }
    }

    /** The full player is showing [tab]: the mini-player shows that side when the player closes ([PlayerFocus]). */
    fun shownTab(tab: ListenTab) = focus.shown(tab, hub.ui.value)

    /** The tab shown now. */
    fun tab(): ListenTab = listenTab(_pickedTab.value, hub.ui.value.now, hub.saved.value)

    /** The media tab's mode now: Music or Audiobook. */
    fun mediaMode(): PlayerMode = mediaMode(hub.ui.value.now, hub.saved.value, hasAudiobooks.value)

    /**
     * A control pressed on the inactive tab: [mode] becomes the active one, loaded from its saved state and playing
     * (the active mode is saved first), then [then] does what was pressed (a seek, next, a chapter…). The hub runs
     * them in that order. Only direct controls belong in [then]: the switch hasn't happened yet when it runs here.
     */
    fun activate(mode: PlayerMode, then: PlayerViewModel.() -> Unit = {}) {
        hub.activate(mode)
        then()
    }

    private val bookId: Flow<String?> = hub.ui.map { (it.now as? NowPlaying.Book)?.book?.id }.distinctUntilChanged()

    /** The loaded audiobook's chapters in ordinal order; empty for music. */
    val bookChapters: StateFlow<List<AudiobookChapter>> = bookId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else chapters(id).map { list -> list.sortedBy { it.ordinal } } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The loaded audiobook's bookmarks; empty for music. */
    val bookBookmarks: StateFlow<List<AudioBookmark>> = bookId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else bookmarks(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Book-wide progress while an audiobook is loaded, else null. */
    val progress: StateFlow<BookProgress?> = combine(hub.ui, bookChapters) { ui, list ->
        (ui.now as? NowPlaying.Book)?.let { bookProgress(list, it.chapter, ui.positionMs, it.book.durationMs) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The audiobook skip-back interval, read fresh each time (Settings can change it). */
    fun skipBackS(): Int = skipBackSeconds().takeIf { it > 0 } ?: DEFAULT_SKIP_S
    fun skipForwardS(): Int = skipForwardSeconds().takeIf { it > 0 } ?: DEFAULT_SKIP_S

    fun playPause() = hub.playPause()

    /** The mini-player's play/pause: the side it shows ([mini]). */
    fun miniPlayPause() = focus.playPause(hub)

    /** The mini-player's one secondary button: next track for music, skip back for audiobooks, back a sentence for the voice. */
    fun secondary() = if (focus.drivesMusic(hub.ui.value)) hub.nextMusic() else when (hub.ui.value.now) {
        is NowPlaying.Music -> hub.next()
        is NowPlaying.Book -> hub.skipBack()
        is NowPlaying.Voice -> hub.previousSentence()
        NowPlaying.Idle -> Unit
    }

    /** The sentence the voice is on (null while nothing is read); the readers mark and follow from this. */
    val voiceProgress: StateFlow<VoiceProgress?> = hub.voiceProgress

    /** The voice loaded now, for the mini-player's Open (which goes to its page, not the Player). */
    fun voiceNow(): NowPlaying.Voice? = hub.ui.value.now as? NowPlaying.Voice

    fun stopVoice() = hub.stopVoice()
    fun nextParagraph() = hub.nextParagraph()
    fun previousParagraph() = hub.previousParagraph()
    fun previousSentence() = hub.previousSentence()
    fun nextSentence() = hub.nextSentence()
    suspend fun voiceChapters(): VoiceChapters? = hub.voiceChapters()
    fun jumpToChapter(index: Int) = hub.jumpToChapter(index)

    // Music under the voice and Reader (Plan V2, U2).
    fun setMixLevel(level: Float) = hub.setMixLevel(level)
    fun playPauseMusic() = hub.playPauseMusic()
    fun nextMusic() = hub.nextMusic()
    /** Reads on in [id] now, and keeps it as the voice for every read after this one until another is picked. */
    fun setVoice(id: VoiceId) {
        chooseVoice(id)
        hub.setVoice(id)
    }

    /** Music is playing under the voice: the Music tab shows it and its controls drive it, not the voice. */
    fun musicUnderVoice(): NowPlaying.Voice? = (hub.ui.value.now as? NowPlaying.Voice)?.takeIf { it.music != null }

    /** The music the Music tab shows live: the mode's, or the one under the voice. */
    private fun musicNow(): NowPlaying.Music? = hub.ui.value.now as? NowPlaying.Music ?: musicUnderVoice()?.music

    /** The Music tab's transport: the music under the voice when there is some (the mini-player's transport stays the voice's), else the player's. */
    fun musicPlayPause() = if (musicUnderVoice() != null) hub.playPauseMusic() else hub.playPause()
    fun musicNext() = if (musicUnderVoice() != null) hub.nextMusic() else hub.next()
    fun musicPrevious() = if (musicUnderVoice() != null) hub.previousMusic() else hub.previous()
    fun musicSeekTo(positionMs: Long) = if (musicUnderVoice() != null) hub.seekMusic(positionMs) else hub.seekTo(positionMs)

    fun next() = hub.next()
    fun previous() = hub.previous()
    fun skipBack() = hub.skipBack()
    fun skipForward() = hub.skipForward()
    fun seekTo(positionMs: Long) = hub.seekTo(positionMs)
    fun seekToChapter(ordinal: Int) = hub.seekToChapter(ordinal)

    /** The chapter before or after the current one; nothing past either end. */
    fun previousChapter() = stepChapter(-1)
    fun nextChapter() = stepChapter(+1)

    private fun stepChapter(by: Int) {
        val book = hub.ui.value.now as? NowPlaying.Book ?: return
        val list = bookChapters.value
        val i = list.indexOfFirst { it.ordinal == book.chapter.ordinal }
        if (i < 0) {
            // Chapters not read yet: ordinals are 0-based and the engine clamps out-of-range ones.
            hub.seekToChapter(book.chapter.ordinal + by)
            return
        }
        list.getOrNull(i + by)?.let { hub.seekToChapter(it.ordinal) }
    }

    fun toggleShuffle() {
        val music = musicNow() ?: return
        hub.setShuffle(!music.shuffle)
    }

    fun cycleRepeat() = hub.cycleRepeat()

    /** Play-order positions, as [queue] lists them. */
    fun moveInQueue(from: Int, to: Int) { if (from != to) hub.moveInQueue(from, to) }
    fun removeFromQueue(i: Int) = hub.removeFromQueue(i)
    /** A tap on a queue row: plays that song (its play-order position). */
    fun playQueueItem(position: Int) = hub.playQueueItem(position)

    fun setSpeed(speed: Float) = hub.setSpeed(speed)

    /** The voice's speed, kept as the user's for every read after this one. */
    fun setVoiceSpeed(speed: Float) {
        chooseVoiceSpeed(speed)
        hub.setSpeed(speed)
    }
    fun setSkipSilence(on: Boolean) = hub.setSkipSilence(on)
    fun setVolumeBoost(on: Boolean) = hub.setVolumeBoost(if (on) VOLUME_BOOST_MB else 0)
    fun startSleepTimer(setting: SleepSetting) = hub.startSleepTimer(setting)
    fun cancelSleepTimer() = hub.cancelSleepTimer()

    private val ownNotices = MutableSharedFlow<UiText>(extraBufferCapacity = 4)

    /**
     * Short lines for the app to show once: this screen's ("Bookmarked: Chapter 3 · 12:04") and the player's when it
     * gives up on something ("Couldn't play any of these songs …"). Shown by the nav host, wherever the user is.
     */
    val notices: Flow<UiText> = merge(ownNotices, hub.notices.map(::playerNotice))

    /**
     * A bookmark here, titled with the chapter and the time in it; [resolve] turns that title into text to save, and
     * [notices] says whether it was kept.
     */
    fun addBookmark(resolve: (UiText) -> String) {
        val ui = hub.ui.value
        val book = ui.now as? NowPlaying.Book ?: return
        val title = resolve(UiText.Res("player_bookmark_title", chapterName(book), formatTime(ui.positionMs)))
        viewModelScope.launch {
            val id = try {
                hub.addBookmark(title)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logWarn("Couldn't add bookmark", e)
                -1L
            }
            ownNotices.tryEmit(if (id > 0) UiText.Res("player_bookmarked", title) else UiText.Res("player_bookmark_failed"))
        }
    }

    fun playBookmark(bookmark: AudioBookmark) = hub.playAudiobook(bookmark.audiobookId, bookmark)

    fun removeBookmark(bookmark: AudioBookmark) {
        viewModelScope.launch {
            try {
                deleteBookmark(bookmark)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logWarn("Couldn't delete bookmark ${bookmark.id}", e)
            }
        }
    }

    companion object {
        const val DEFAULT_SKIP_S = 30

        /** The volume boost toggle's gain: +6 dB. */
        const val VOLUME_BOOST_MB = 600

        /** Speeds the speed sheet offers: 0.5× to 3.0× in 0.1 steps. */
        val SPEEDS: List<Float> = (5..30).map { it / 10f }

        /** The sleep timer's choices in minutes (plus end of chapter). */
        val SLEEP_MINUTES = listOf(5, 10, 15, 30, 45, 60)

        /** The voice's speeds (Plan V2): 0.7× to 2.0× in 0.1 steps, through the engine. */
        val VOICE_SPEEDS: List<Float> = (7..20).map { it / 10f }
        val VOICE_PRESETS = listOf(0.8f, 1.0f, 1.2f, 1.5f)
    }
}

/** "m:ss", or "h:mm:ss" from an hour up. */
fun formatTime(ms: Long): String {
    val s = (ms.coerceAtLeast(0L) / 1000)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    fun two(n: Long) = n.toString().padStart(2, '0')
    return if (h > 0) "$h:${two(m)}:${two(sec)}" else "$m:${two(sec)}"
}

/** One of the player's own lines ([PlayerNotices]) in the user's language; anything else as it came. */
fun playerNotice(line: String): UiText = when (line) {
    PlayerNotices.QUEUE_FAILED -> UiText.Res("player_notice_queue_failed")
    PlayerNotices.SONG_FAILED -> UiText.Res("player_notice_song_failed")
    PlayerNotices.BOOK_FAILED -> UiText.Res("player_notice_book_failed")
    PlayerNotices.PLACE_LOST -> UiText.Res("player_notice_place_lost")
    else -> UiText.Raw(line)
}

/** A chapter's own title, or "Chapter 3" when it has none ([ordinal] counts from 0). */
fun chapterName(title: String, ordinal: Int): UiText =
    if (title.isBlank()) UiText.Res("player_chapter_number", ordinal + 1) else UiText.Raw(title)

fun chapterName(book: NowPlaying.Book): UiText = chapterName(book.chapter.title, book.chapter.ordinal)

/** "Reading", with the section when the source has one; "Finished reading" once the voice ran out. */
fun voiceState(voice: NowPlaying.Voice): UiText = voiceState(voice.section, voice.ended)

fun voiceState(section: String?, ended: Boolean): UiText {
    val named = section?.takeIf { it.isNotBlank() }
    return when {
        named == null -> UiText.Res(if (ended) "player_finished_reading" else "player_reading")
        else -> UiText.Res(if (ended) "player_finished_reading_section" else "player_reading_section", named)
    }
}

/**
 * Plan G24: [voiceState] naming the voice when one other than the chosen voice reads, for the text's language
 * ("Reading · Act I · Spanish voice"); as [voiceState] otherwise. The mini player's line.
 */
fun voiceLine(voice: NowPlaying.Voice): UiText = voiceLine(voiceState(voice), voice.readsIn, voice.ended)

fun voiceLine(state: UiText, readsIn: String?, ended: Boolean): UiText =
    if (readsIn == null || ended) state else UiText.Res("g24_reading_with_voice", state, readsInWord(readsIn))

/** "Spanish voice" for Spanish text; "Phone voice" for any other language the phone's voice reads (call 2). */
fun readsInWord(language: String): UiText =
    UiText.Res(if (language == app.granger.core.speech.TextLanguage.SPANISH) "g24_voice_spanish" else "g24_voice_phone")

/** [positionMs] as a share of [durationMs], 0 to 1; 0 with no duration. */
fun fraction(positionMs: Long, durationMs: Long): Float =
    if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
