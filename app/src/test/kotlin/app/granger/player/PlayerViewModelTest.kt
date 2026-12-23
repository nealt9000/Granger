package app.granger.player

import app.granger.invoke
import app.granger.MainDispatcherRule
import app.granger.R
import app.granger.UiText
import app.granger.core.player.NowPlaying
import app.granger.core.player.PlayerUi
import app.granger.core.player.SavedModes
import app.granger.core.player.SavedMusic
import app.granger.core.speech.VoiceId
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class PlayerViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test fun secondaryButtonCallsNextForMusicAndSkipBackForBooks() {
        val hub = FakePlayerHub(musicUi())
        val vm = PlayerViewModel(hub)
        vm.secondary()
        assertThat(hub.calls).containsExactly("next")

        val book = audiobook("b")
        hub.ui.value = bookUi(book, chapter(book, 0, 60_000L), chapterCount = 1)
        hub.calls.clear()
        vm.secondary()
        assertThat(hub.calls).containsExactly("skipBack")

        hub.ui.value = voiceUi()
        hub.calls.clear()
        vm.secondary()
        assertThat(hub.calls).containsExactly("previousSentence")
        assertThat(vm.voiceNow()?.title).isEqualTo("Rosetta Stone")
        assertThat(modeOf(hub.ui.value.now)).isNull()                 // not a media mode: the voice's tab is Reader

        hub.ui.value = app.granger.core.player.PlayerUi.IDLE
        hub.calls.clear()
        vm.secondary()
        assertThat(hub.calls).isEmpty()
        assertThat(vm.voiceNow()).isNull()
    }

    @Test fun aVoicePickedInReaderIsKeptAsTheChoiceForTheNextRead() {
        // The walkthrough's switch: the professor picked in Reader read only this text; the next one went back to the
        // Settings voice, because the pick never reached it.
        val hub = FakePlayerHub(voiceUi())
        val chosen = mutableListOf<VoiceId>()
        val vm = PlayerViewModel(hub, chooseVoice = { chosen += it })
        val professor = VoiceId.Granger("vits-piper-en_GB-granger_professor-medium")
        vm.setVoice(professor)
        assertThat(chosen).containsExactly(professor)
        assertThat(hub.calls).containsExactly("setVoice:${professor.encode()}")
    }

    @Test fun aSpeedPickedInReaderIsKeptForTheNextRead() {
        // Neal, 2026-10-31: the speed set in Reader applied to that text only; the next read started at Settings' speed.
        val hub = FakePlayerHub(voiceUi())
        val chosen = mutableListOf<Float>()
        val vm = PlayerViewModel(hub, chooseVoiceSpeed = { chosen += it })
        vm.setVoiceSpeed(0.9f)
        assertThat(chosen).containsExactly(0.9f)
        assertThat(hub.calls).containsExactly("speed:0.9")
        // The audiobook's speed is the book's own.
        vm.setSpeed(1.5f)
        assertThat(chosen).containsExactly(0.9f)
        assertThat(hub.calls).containsExactly("speed:0.9", "bookSpeed:1.5").inOrder()
    }

    @Test fun bookProgressAddsEarlierChaptersToThePositionInThisOne() = runTest(main.dispatcher) {
        val book = audiobook("b", durationMs = 999_000L)
        // Given out of order on purpose: the offset is by ordinal, not list position.
        val chapters = listOf(chapter(book, 2, 30_000L), chapter(book, 0, 60_000L), chapter(book, 1, 90_000L))
        fun ch(ordinal: Int) = chapters.first { it.ordinal == ordinal }
        val source = MutableStateFlow(chapters)
        val hub = FakePlayerHub(bookUi(book, ch(2), chapterCount = 3, positionMs = 10_000L))
        val vm = PlayerViewModel(hub, chapters = { id -> assertThat(id).isEqualTo(book.id); source })
        backgroundScope.launch { vm.progress.collect {} }
        testScheduler.advanceUntilIdle()

        // Chapter 3 at 0:10: chapters 1 and 2 (60 s + 90 s) before it, out of 180 s.
        assertThat(vm.progress.value).isEqualTo(BookProgress(positionMs = 160_000L, durationMs = 180_000L))
        assertThat(vm.bookChapters.value.map { it.ordinal }).containsExactly(0, 1, 2).inOrder()

        // Chapter 2 at its start: chapter 1's 60 s before it.
        hub.ui.value = bookUi(book, ch(1), chapterCount = 3, positionMs = 0L)
        testScheduler.advanceUntilIdle()
        assertThat(vm.progress.value).isEqualTo(BookProgress(60_000L, 180_000L))

        hub.ui.value = musicUi()
        testScheduler.advanceUntilIdle()
        assertThat(vm.progress.value).isNull()
    }

    @Test fun bookProgressWithoutChapterDurationsFallsBackToTheBook() {
        val book = audiobook("b", durationMs = 500_000L)
        val c = chapter(book, 0, durationMs = 0L)
        assertThat(bookProgress(emptyList(), c, 20_000L, book.durationMs)).isEqualTo(BookProgress(20_000L, 500_000L))
    }

    /** GRA-136: the shelf's place in a book comes from the players' ChapterMap, chapters given in any order. */
    @Test fun bookProgressAtFollowsThePlayersChapterRule() {
        val book = audiobook("b", durationMs = 500_000L)
        fun ch(ordinal: Int, file: String, startMs: Long, ms: Long) = chapter(book, ordinal, ms).copy(trackId = file, startMs = startMs)
        val chapters = listOf(ch(2, "f2", 0L, 30_000L), ch(0, "f1", 0L, 60_000L), ch(1, "f1", 60_000L, 90_000L))
        fun at(file: String, ms: Long) = bookProgressAt(chapters, file, ms, book.durationMs)
        assertThat(at("f1", 59_999L)).isEqualTo(BookProgress(59_999L, 180_000L))
        assertThat(at("f1", 70_000L)).isEqualTo(BookProgress(70_000L, 180_000L))
        assertThat(at("f2", 5_000L)).isEqualTo(BookProgress(155_000L, 180_000L))
        assertThat(at("gone", 5_000L)).isEqualTo(BookProgress(0L, 180_000L))
        assertThat(bookProgressAt(emptyList(), "f1", 5_000L, book.durationMs)).isEqualTo(BookProgress(0L, 500_000L))
    }

    @Test fun chapterStepsStopAtEitherEnd() = runTest(main.dispatcher) {
        val book = audiobook("b")
        val chapters = listOf(chapter(book, 0, 60_000L), chapter(book, 1, 60_000L))
        val hub = FakePlayerHub(bookUi(book, chapters[0], chapterCount = 2))
        val vm = PlayerViewModel(hub, chapters = { MutableStateFlow(chapters) })
        backgroundScope.launch { vm.bookChapters.collect {} }
        testScheduler.advanceUntilIdle()

        vm.previousChapter()
        vm.nextChapter()
        hub.ui.value = bookUi(book, chapters[1], chapterCount = 2)
        vm.nextChapter()
        assertThat(hub.calls).containsExactly("seekToChapter:1")
    }

    @Test fun tappingAQueueRowPlaysIt() = runTest(main.dispatcher) {
        val hub = FakePlayerHub(musicUi())
        val vm = PlayerViewModel(hub)
        vm.playQueueItem(2)
        assertThat(hub.calls).containsExactly("playQueueItem:2")
    }

    @Test fun queueAndBookActionsGoToTheHub() = runTest(main.dispatcher) {
        val hub = FakePlayerHub(musicUi())
        val vm = PlayerViewModel(hub)
        vm.moveInQueue(1, 1)
        vm.moveInQueue(2, 0)
        vm.removeFromQueue(1)
        vm.toggleShuffle()
        vm.setVolumeBoost(true)
        vm.setVolumeBoost(false)
        assertThat(hub.calls).containsExactly("move:2>0", "remove:1", "shuffle:true", "boost:600", "boost:0").inOrder()

        // A bookmark only with a book loaded, titled with the chapter and the time in it.
        hub.calls.clear()
        val resolved = mutableListOf<UiText>()
        val resolve = { it: UiText -> resolved += it; "The Storm · 2:05" }
        vm.addBookmark(resolve)
        assertThat(resolved).isEmpty()
        val book = audiobook("b")
        hub.ui.value = bookUi(book, chapter(book, 2, 600_000L, title = "The Storm"), chapterCount = 5, positionMs = 125_000L)
        val notice = async { vm.notices.first() }
        testScheduler.advanceUntilIdle()
        vm.addBookmark(resolve)
        testScheduler.advanceUntilIdle()
        assertThat(hub.calls).containsExactly("bookmark:The Storm · 2:05")
        // It says so (clean-up list: adding a bookmark gave no feedback).
        assertThat(notice.await()).isEqualTo(UiText.Res("player_bookmarked", "The Storm · 2:05"))
        assertThat(resolved).containsExactly(UiText.Res("player_bookmark_title", UiText.Raw("The Storm"), "2:05"))
    }

    private fun musicUnderVoiceUi() = voiceUi().let {
        it.copy(now = (it.now as NowPlaying.Voice).copy(music = NowPlaying.Music(track("a", "Song A"), 0, 3, shuffle = true, repeat = 0), musicPlaying = true))
    }

    @Test fun theMusicTabsControlsDriveTheMusicUnderTheVoice() {
        val hub = FakePlayerHub(musicUnderVoiceUi())
        val vm = PlayerViewModel(hub)
        vm.musicPrevious()
        vm.musicNext()
        vm.toggleShuffle()
        vm.cycleRepeat()
        assertThat(hub.calls).containsExactly("previousMusic", "nextMusic", "shuffle:false", "cycleRepeat").inOrder()
        hub.calls.clear()
        hub.ui.value = voiceUi()                                      // the voice alone: no music to shuffle
        vm.toggleShuffle()
        assertThat(hub.calls).isEmpty()
    }

    @Test fun theSongUnderTheVoiceGoesToAPlaylist() = runTest(main.dispatcher) {
        val lists = app.granger.music.FakePlaylists(app.granger.music.FakeMediaLibrary())
        val road = lists.create("Road trip")
        val vm = PlayerViewModel(FakePlayerHub(musicUnderVoiceUi()), playlists = lists)
        vm.addNowPlayingToPlaylist(road)
        vm.newPlaylistWithNowPlaying("Mornings")
        testScheduler.advanceUntilIdle()
        assertThat(lists.entries.value[road]).containsExactly(track("a").id)
        assertThat(lists.lists.value.map { it.name }).containsExactly("Road trip", "Mornings")
    }

    @Test fun theFullPlayerAddsTheSongThatsOnToAPlaylist() = runTest(main.dispatcher) {
        val lists = app.granger.music.FakePlaylists(app.granger.music.FakeMediaLibrary())
        val road = lists.create("Road trip")
        val hub = FakePlayerHub(musicUi(track("a", "Song A")))
        val vm = PlayerViewModel(hub, playlists = lists)
        val collecting = backgroundScope.launch { vm.allPlaylists.collect {} }
        testScheduler.advanceUntilIdle()
        vm.addNowPlayingToPlaylist(road)
        testScheduler.advanceUntilIdle()
        assertThat(lists.entries.value[road]).containsExactly(track("a").id)
        vm.newPlaylistWithNowPlaying("  Mornings ")
        testScheduler.advanceUntilIdle()
        assertThat(lists.lists.value.map { it.name }).containsExactly("Road trip", "Mornings")
        assertThat(lists.entries.value.values.last()).containsExactly(track("a").id)
        assertThat(PlayerViewModel(hub).canAddToPlaylist).isFalse()
        collecting.cancel()
    }

    /** GRA-200: on the inactive Music tab the song shown is the saved queue's; Add to playlist did nothing there. */
    @Test fun theSavedSongOnTheInactiveMusicTabGoesToAPlaylist() = runTest(main.dispatcher) {
        val book = audiobook("b")
        val savedMusic = SavedMusic(listOf(track("a"), track("b")), index = 1, positionMs = 42_000L, shuffle = false, repeat = 0)
        for (ui in listOf(bookUi(book, chapter(book, 0, 60_000L), chapterCount = 1), voiceUi(), PlayerUi.IDLE)) {
            val lists = app.granger.music.FakePlaylists(app.granger.music.FakeMediaLibrary())
            val road = lists.create("Road trip")
            val hub = FakePlayerHub(ui).apply { saved.value = SavedModes(savedMusic, null, null) }
            val vm = PlayerViewModel(hub, playlists = lists)
            vm.addNowPlayingToPlaylist(road)
            vm.newPlaylistWithNowPlaying("Mornings")
            testScheduler.advanceUntilIdle()
            assertThat(lists.entries.value[road]).containsExactly(track("b").id)
            assertThat(lists.lists.value.map { it.name }).containsExactly("Road trip", "Mornings")
            assertThat(lists.entries.value.values.last()).containsExactly(track("b").id)
            assertThat(hub.calls).isEmpty()                           // nothing starts playing
        }
    }

    @Test fun aSongInTheQueueGoesOnAPlaylistWhateverIsOn() = runTest(main.dispatcher) {
        val lists = app.granger.music.FakePlaylists(app.granger.music.FakeMediaLibrary())
        val road = lists.create("Road trip")
        val vm = PlayerViewModel(FakePlayerHub(musicUi(track("a", "Song A"))), playlists = lists)
        val notices = mutableListOf<UiText>()
        val collecting = backgroundScope.launch { vm.allPlaylists.collect {} }
        val listening = backgroundScope.launch { vm.notices.collect { notices += it } }
        testScheduler.advanceUntilIdle()
        vm.addQueuedToPlaylist(road, track("c", "Song C"))
        testScheduler.advanceUntilIdle()
        assertThat(lists.entries.value[road]).containsExactly(track("c").id)
        vm.createPlaylistWithQueued("  Mornings ", track("b", "Song B"))
        vm.createPlaylistWithQueued("  ", track("b", "Song B"))
        testScheduler.advanceUntilIdle()
        testScheduler.runCurrent()
        assertThat(lists.lists.value.map { it.name }).containsExactly("Road trip", "Mornings")
        assertThat(lists.entries.value.values.last()).containsExactly(track("b").id)
        assertThat(notices).containsExactly(UiText.Res("player_added_to", "Road trip"), UiText.Res("player_added_to", "Mornings")).inOrder()
        collecting.cancel()
        listening.cancel()
    }

    @Test fun thePlayersOwnLinesAreShownInTheUsersLanguage() {
        assertThat(playerNotice(app.granger.core.player.PlayerNotices.BOOK_FAILED)).isEqualTo(UiText.Res("player_notice_book_failed"))
        assertThat(playerNotice("Something else")).isEqualTo(UiText.Raw("Something else"))
    }

    @Test fun speedsAndSleepChoicesMatchTheSpec() {
        assertThat(PlayerViewModel.SPEEDS.first()).isEqualTo(0.5f)
        assertThat(PlayerViewModel.SPEEDS.last()).isEqualTo(3.0f)
        assertThat(PlayerViewModel.SPEEDS).hasSize(26)
        assertThat(snapSpeed(1.26f)).isEqualTo(1.3f)
        assertThat(snapSpeed(9f)).isEqualTo(3.0f)
        assertThat(PlayerViewModel.SLEEP_MINUTES).containsExactly(5, 10, 15, 30, 45, 60).inOrder()
        assertThat(formatTime(3_725_000L)).isEqualTo("1:02:05")
    }

    @Test fun skipLabelsFollowTheSettings() {
        var back = 15
        val vm = PlayerViewModel(FakePlayerHub(), skipBackSeconds = { back }, skipForwardSeconds = { 60 })
        assertThat(vm.skipBackS()).isEqualTo(15)
        back = 0 // unset or nonsense: the default
        assertThat(vm.skipBackS()).isEqualTo(30)
        assertThat(vm.skipForwardS()).isEqualTo(60)
    }

    @Test fun tabsFollowWhatsLiveUntilPickedAndPickingCallsNothing() {
        val hub = FakePlayerHub(musicUi())
        val vm = PlayerViewModel(hub)
        assertThat(vm.tab()).isEqualTo(ListenTab.MEDIA)
        assertThat(vm.mediaMode()).isEqualTo(app.granger.core.player.PlayerMode.MUSIC)
        vm.selectTab(ListenTab.READER)
        assertThat(vm.tab()).isEqualTo(ListenTab.READER)
        vm.resetTab()
        assertThat(vm.tab()).isEqualTo(ListenTab.MEDIA)
        hub.ui.value = voiceUi()
        assertThat(vm.tab()).isEqualTo(ListenTab.READER)
        assertThat(hub.calls).isEmpty()

        // Idle: the tab last used, and the media mode last played.
        hub.ui.value = app.granger.core.player.PlayerUi.IDLE
        hub.saved.value = app.granger.core.player.SavedModes(null, null, app.granger.core.player.PlayerMode.AUDIOBOOK)
        assertThat(vm.tab()).isEqualTo(ListenTab.MEDIA)
        assertThat(vm.mediaMode()).isEqualTo(app.granger.core.player.PlayerMode.AUDIOBOOK)
        hub.saved.value = app.granger.core.player.SavedModes(null, null, null, lastWasVoice = true)
        assertThat(vm.tab()).isEqualTo(ListenTab.READER)
        assertThat(vm.mediaMode()).isEqualTo(app.granger.core.player.PlayerMode.MUSIC)
    }

    @Test fun activatingSwitchesThenDoesThePressedControl() {
        val hub = FakePlayerHub(musicUi())
        val vm = PlayerViewModel(hub)
        vm.activate(app.granger.core.player.PlayerMode.AUDIOBOOK) { seekTo(5_000L) }
        assertThat(hub.calls).containsExactly("activate:AUDIOBOOK", "seekTo:5000").inOrder()
    }
}
