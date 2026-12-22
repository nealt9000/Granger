package app.granger.shell

import app.granger.invoke
import app.granger.FakeBookshelf
import app.granger.FakeLibrary
import app.granger.FakeRailHidden
import app.granger.FakeRailOrder
import app.granger.FakeRailPins
import app.granger.book
import app.granger.core.library.BookPosition
import app.granger.core.library.ChatSummary
import app.granger.core.library.RecentSearch
import app.granger.FakeReadingSessions
import app.granger.MainDispatcherRule
import app.granger.core.library.PackStatus
import app.granger.core.library.ReadingTab
import app.granger.pack
import app.granger.research.FakeChats
import app.granger.core.library.Audiobook
import app.granger.core.library.MediaOrigin
import app.granger.core.library.RecentPlay
import app.granger.media.PlayResumer
import app.granger.music.FakeMediaLibrary
import app.granger.music.FakePlaylists
import app.granger.music.song
import app.granger.player.FakePlayerHub
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class RailViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val sessions = FakeReadingSessions()
    private val library = FakeLibrary()
    private val bookshelf = FakeBookshelf()
    private val chats = FakeChats()
    private val current = MutableStateFlow<Long?>(null)
    private val plays = MutableStateFlow<List<RecentPlay>>(emptyList())
    private val media = FakeMediaLibrary()
    private val playlists = FakePlaylists(media)
    private val shelves = app.granger.FakeShelves()
    private val hub = FakePlayerHub()
    private val pins = FakeRailPins()
    private val hidden = FakeRailHidden()
    private val order = FakeRailOrder()
    private val playRows = mutableMapOf<String, RecentPlay>()

    private val voice = MutableStateFlow<app.granger.core.player.NowPlaying.Voice?>(null)

    private fun vm() = RailViewModel(
        sessions, library, bookshelf, chats, current, pins, hidden, order, plays,
        recentPlay = { playRows[it] }, resumer = PlayResumer(media, playlists, shelves, hub), voice = voice,
    )

    @Test fun aLiveReadingHeadsTheListAndLeavesWithTheVoice() = runTest(main.dispatcher) {
        sessions.tabs.value = listOf(tab(1, "p", "Photosynthesis"))
        val vm = vm()
        val collecting = backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.entries.filterIsInstance<RailEntry.Reading>()).isEmpty()
        voice.value = app.granger.core.player.NowPlaying.Voice("book:b", "Hamlet", "Act I", "", 0, 1f, app.granger.core.speech.VoiceId.Granger("v"))
        testScheduler.advanceUntilIdle()
        val first = vm.ui.value.entries.first()
        assertThat(first).isInstanceOf(RailEntry.Reading::class.java)
        assertThat((first as RailEntry.Reading).title).isEqualTo("Hamlet")
        assertThat(first.pinned).isFalse()
        assertThat(vm.ui.value.tabs).hasSize(1)                       // the rest of the list is unchanged under it
        voice.value = null
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.entries.filterIsInstance<RailEntry.Reading>()).isEmpty()
        collecting.cancel()
    }

    private fun tab(id: Long, packId: String, title: String, openedAt: Long = id) =
        ReadingTab(id, packId, title, title, openedAt, onRail = true)

    private val RailUi.tabs get() = entries.filterIsInstance<RailEntry.Tab>().map { it.tab }

    @Test fun tabsShowPackTitleAndAvailability() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a", "Classics"), pack("b", "WikiMed", PackStatus.MISSING))
        sessions.tabs.value = listOf(tab(1, "gone", "x-ray"), tab(2, "b", "Aspirin"), tab(3, "a", "Hamlet"))
        val ui = vm().ui.first { it.entries.isNotEmpty() }
        assertThat(ui.tabs).containsExactly(
            RailTabUi(3, "Hamlet", app.granger.UiText.Raw("Classics"), 'H', available = true, current = false, coverPath = null, packId = "a", path = "Hamlet"),
            RailTabUi(2, "Aspirin", app.granger.UiText.Raw("WikiMed"), 'A', available = false, current = false, coverPath = null, packId = "b", path = "Aspirin"),
            RailTabUi(1, "x-ray", RailViewModel.REMOVED_PACK, 'X', available = false, current = false, coverPath = null, packId = "gone", path = "x-ray"),
        ).inOrder()
    }

    @Test fun aChatStorageErrorEmptiesChatsAndKeepsTheRest() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a", "Classics"))
        sessions.tabs.value = listOf(tab(3, "a", "Hamlet"))
        chats.flowFailure = IllegalStateException("disk")
        val ui = vm().ui.first { it.entries.isNotEmpty() }
        assertThat(ui.tabs.map { it.title }).containsExactly("Hamlet")
    }

    @Test fun currentTabIsMarked() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a"))
        sessions.tabs.value = listOf(tab(1, "a", "One"), tab(2, "a", "Two"))
        val vm = vm()
        current.value = 2
        assertThat(vm.ui.first { it.tabs.any { t -> t.current } }.tabs.single { it.current }.tabId).isEqualTo(2)
        current.value = 1
        assertThat(vm.ui.first { it.tabs.any { t -> t.current && t.tabId == 1L } }.tabs.count { it.current }).isEqualTo(1)
    }

    @Test fun theFirstRunSeedsTheFourWithTheNewestOfAllKinds() = runTest(main.dispatcher) {
        sessions.tabs.value = listOf(tab(9, "a", "Owls", openedAt = 250))
        sessions.searchRows.value = listOf(RecentSearch("aspirin", 300), RecentSearch("hamlet", 100))
        chats.chats.value = listOf(ChatSummary(1, "Why tides?", 200), ChatSummary(2, "Who was Emma?", 400))
        plays.value = listOf(RecentPlay("album:artist|abbey road|music/", "Abbey Road", 350))
        val ui = vm().ui.first { it.entries.isNotEmpty() }
        assertThat(ui.entries.map { it.key }).containsExactly(
            "chat:2", "play:album:artist|abbey road|music/", "search:aspirin", "tab:9",
        ).inOrder()
        assertThat(ui.entries.none { it.pinned }).isTrue()
        assertThat(ui.entries[1]).isEqualTo(RailEntry.Play("album:artist|abbey road|music/", "Abbey Road", 350))
        assertThat(order.four.value).isEqualTo(RailFour(ui.entries.map { it.key }, 400))
        // Home's Continue isn't cut to four.
        assertThat(ui.recent.map { it.key }).containsExactly(
            "chat:2", "play:album:artist|abbey road|music/", "search:aspirin", "tab:9", "chat:1", "search:hamlet",
        ).inOrder()
    }

    private fun searches(vararg queries: Pair<String, Long>) {
        sessions.searchRows.value = queries.map { (q, at) -> RecentSearch(q, at) }.sortedByDescending { it.searchedAt }
    }

    private val RailUi.keys get() = entries.map { it.key.removePrefix(RailEntry.SEARCH) }

    @Test fun openingAnItemAlreadyInTheFourDoesntMoveIt() = runTest(main.dispatcher) {
        searches("a" to 1, "b" to 2, "c" to 3, "d" to 4)
        val vm = vm()
        assertThat(vm.ui.first { it.entries.size == 4 }.keys).containsExactly("d", "c", "b", "a").inOrder()
        searches("a" to 10, "b" to 2, "c" to 3, "d" to 4)
        val ui = vm.ui.first { it.recent.first().at == 10L }
        assertThat(ui.keys).containsExactly("d", "c", "b", "a").inOrder()
    }

    @Test fun aFifthEntersAtTheTopAndPushesTheOldestOut() = runTest(main.dispatcher) {
        searches("a" to 1, "b" to 2, "c" to 3, "d" to 4)
        val vm = vm()
        vm.ui.first { it.entries.size == 4 }
        // b opened again first: it stays put, so a is still the oldest to arrive.
        searches("a" to 1, "b" to 5, "c" to 3, "d" to 4)
        vm.ui.first { it.recent.first().at == 5L }
        searches("a" to 1, "b" to 5, "c" to 3, "d" to 4, "e" to 6)
        assertThat(vm.ui.first { "e" in it.keys }.keys).containsExactly("e", "d", "c", "b").inOrder()
        // One pushed out comes back at the top when it's opened again.
        searches("a" to 7, "b" to 5, "c" to 3, "d" to 4, "e" to 6)
        assertThat(vm.ui.first { "a" in it.keys }.keys).containsExactly("a", "e", "d", "c").inOrder()
    }

    @Test fun pinsAreUnaffectedByTheFour() = runTest(main.dispatcher) {
        searches("a" to 1, "b" to 2, "c" to 3, "d" to 4, "e" to 5)
        val vm = vm()
        vm.ui.first { it.entries.size == 4 }
        assertThat(vm.pin(RailEntry.Search("c", 3))).isNull()
        // c goes up with the pins; a fills its slot at the bottom, so the rest don't move.
        assertThat(vm.ui.first { it.entries.any { e -> e.pinned } }.keys).containsExactly("c", "e", "d", "b", "a").inOrder()
        searches("a" to 1, "b" to 2, "c" to 3, "d" to 4, "e" to 5, "f" to 6, "g" to 7)
        val ui = vm.ui.first { "g" in it.keys }
        assertThat(ui.keys).containsExactly("c", "g", "f", "e", "d").inOrder()
        assertThat(ui.entries.first().pinned).isTrue()
    }

    @Test fun aRemovedEntryIsReplacedByTheNextNewestAtTheBottom() = runTest(main.dispatcher) {
        searches("a" to 1, "b" to 2, "c" to 3, "d" to 4, "e" to 5)
        val vm = vm()
        assertThat(vm.ui.first { it.entries.size == 4 }.keys).containsExactly("e", "d", "c", "b").inOrder()
        vm.remove(RailEntry.Search("d", 4))
        assertThat(vm.ui.first { "d" !in it.keys }.keys).containsExactly("e", "c", "b", "a").inOrder()
    }

    @Test fun aHiddenEntryLeavesTheFourAndComesBackAtTheTopWhenUsedAgain() = runTest(main.dispatcher) {
        chats.chats.value = listOf(ChatSummary(1, "Tides", 10))
        searches("a" to 1, "b" to 2, "c" to 3, "d" to 4)
        val vm = vm()
        assertThat(vm.ui.first { it.entries.size == 4 }.keys).containsExactly("chat:1", "d", "c", "b").inOrder()
        vm.remove(RailEntry.Chat(1, "Tides", 10))
        assertThat(vm.ui.first { "chat:1" !in it.keys }.keys).containsExactly("d", "c", "b", "a").inOrder()
        chats.chats.value = listOf(ChatSummary(1, "Tides", 20))
        assertThat(vm.ui.first { "chat:1" in it.keys }.keys).containsExactly("chat:1", "d", "c", "b").inOrder()
    }

    /**
     * Plan U3b, Neal's walkthrough: after Clear history nothing from before it shows, not even to fill a slot a remove
     * left; chats stay in Ask but leave the rail. Something opened after it does show.
     */
    @Test fun afterClearingNothingOlderShowsOrBackfills() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a"))
        val current = sessions.openTab("a", "Owls", "Owls")
        sessions.openTab("a", "Bats", "Bats")
        searches("a" to 1)
        chats.chats.value = listOf(ChatSummary(1, "Tides", 1), ChatSummary(2, "Rivers", 2))
        plays.value = listOf(RecentPlay("songs", "", 3))       // as if its delete hadn't landed yet
        val vm = vm()
        vm.ui.first { it.entries.size == 4 }
        hidden.clear(at = 2_000)
        sessions.clearHistory(keepTabIds = setOf(current))
        // The tab Clear kept stays; the chats and the play are off the rail and out of Continue.
        val ui = vm.ui.first { it.entries.size == 1 }
        assertThat(ui.keys).containsExactly("tab:$current")
        assertThat(ui.recent.map { it.key }).containsExactly("tab:$current")
        assertThat(chats.chats.value).hasSize(2)
        vm.remove(ui.entries.single())
        val empty = vm.ui.first { it.entries.isEmpty() }
        assertThat(empty.recent).isEmpty()
        chats.chats.value = listOf(ChatSummary(1, "Tides", 3_000), ChatSummary(2, "Rivers", 2))
        val after = vm.ui.first { it.entries.isNotEmpty() }
        assertThat(after.keys).containsExactly("chat:1")
        assertThat(after.recent.map { it.key }).containsExactly("chat:1")
    }

    /** Plan U3b, Neal's walkthrough: a book read aloud is one entry, its tab with a badge; no Reading or voice Play row. */
    @Test fun aBookReadAloudShowsOnceAsItsBadgedTab() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a"))
        bookshelf.bookList.value = listOf(book("book:granger:1", "Emma"))
        sessions.tabs.value = listOf(tab(4, "book:granger:1", "Emma", openedAt = 10).copy(path = ""), tab(5, "a", "Owls", openedAt = 20))
        plays.value = listOf(RecentPlay("voice:book:book:granger:1", "Emma", 50), RecentPlay("voice:pack:a/Owls", "Owls", 40))
        val vm = vm()
        val collecting = backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        // A past reading of a book whose tab is on the rail isn't listed again.
        assertThat(vm.ui.value.entries.map { it.key }).containsExactly("tab:5", "tab:4").inOrder()
        assertThat(vm.ui.value.recent.none { it is RailEntry.Play }).isTrue()

        voice.value = app.granger.core.player.NowPlaying.Voice("book:book:granger:1", "Emma", null, "", 0, 1f, app.granger.core.speech.VoiceId.Granger("v"))
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.entries.filterIsInstance<RailEntry.Reading>()).isEmpty()
        assertThat(vm.ui.value.tabs.map { it.tabId to it.readingAloud }).containsExactly(5L to false, 4L to true).inOrder()

        // An article's tab is matched by its pack and page.
        voice.value = voice.value!!.copy(sourceKey = "pack:a/Owls", title = "Owls")
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.tabs.map { it.tabId to it.readingAloud }).containsExactly(5L to true, 4L to false).inOrder()
        collecting.cancel()
    }

    @Test fun aVoiceSourceWithoutATabKeepsItsReadingRow() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a"))
        sessions.tabs.value = listOf(tab(5, "a", "Owls", openedAt = 20))
        plays.value = listOf(RecentPlay("voice:pack:b/Tides", "Tides", 50))
        val vm = vm()
        val collecting = backgroundScope.launch { vm.ui.collect {} }
        voice.value = app.granger.core.player.NowPlaying.Voice("pack:b/Tides", "Tides", null, "", 0, 1f, app.granger.core.speech.VoiceId.Granger("v"))
        testScheduler.advanceUntilIdle()
        // The Reading row heads the list; its own "Play again" waits until the voice is done.
        assertThat(vm.ui.value.entries.map { it.key }).containsExactly("reading:pack:b/Tides", "tab:5").inOrder()
        assertThat(vm.ui.value.tabs.single().readingAloud).isFalse()
        voice.value = null
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.entries.map { it.key }).containsExactly("play:voice:pack:b/Tides", "tab:5").inOrder()
        collecting.cancel()
    }

    @Test fun aSpokenAskReplyHasNoReadingRowAndNoPlayAgain() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a"))
        sessions.tabs.value = listOf(tab(5, "a", "Owls", openedAt = 20))
        // A play an older build kept for a reply.
        plays.value = listOf(RecentPlay("voice:text:answer:1", "Why tides?", 50))
        val vm = vm()
        val collecting = backgroundScope.launch { vm.ui.collect {} }
        voice.value = app.granger.core.player.NowPlaying.Voice("text:answer:1", "Why tides?", null, "", 0, 1f, app.granger.core.speech.VoiceId.Granger("v"))
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.entries.map { it.key }).containsExactly("tab:5")
        voice.value = null
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.entries.map { it.key }).containsExactly("tab:5")
        collecting.cancel()
    }

    @Test fun aSavedOrderIsKeptAcrossLaunches() = runTest(main.dispatcher) {
        order.four.value = RailFour(listOf("search:b", "search:a"), seenAt = 10)
        searches("a" to 1, "b" to 2, "c" to 3)
        assertThat(vm().ui.first { it.entries.size == 3 }.keys).containsExactly("b", "a", "c").inOrder()
    }

    @Test fun pinnedComeFirstInPinOrder() = runTest(main.dispatcher) {
        sessions.tabs.value = listOf(tab(1, "a", "Owls", openedAt = 10))
        sessions.searchRows.value = listOf(RecentSearch("cats", 30))
        chats.chats.value = listOf(ChatSummary(4, "Tides", 20))
        val vm = vm()
        val tabEntry = vm.ui.first { it.entries.size == 3 }.entries.single { it is RailEntry.Tab }
        assertThat(vm.pin(tabEntry)).isNull()
        assertThat(vm.pin(RailEntry.Chat(4, "Tides", 20))).isNull()
        val ui = vm.ui.first { it.entries.count { e -> e.pinned } == 2 }
        // Newest pin on top, then the four.
        assertThat(ui.entries.map { it.key to it.pinned }).containsExactly(
            "chat:4" to true, "tab:1" to true, "search:cats" to false,
        ).inOrder()

        vm.unpin(ui.entries.first())
        assertThat(vm.ui.first { it.entries.count { e -> e.pinned } == 1 }.entries.map { it.key })
            .containsExactly("tab:1", "search:cats", "chat:4").inOrder()
    }

    @Test fun pinnedItemSurvivesNewerItems() = runTest(main.dispatcher) {
        sessions.searchRows.value = listOf(RecentSearch("holst", 1))
        val vm = vm()
        vm.ui.first { it.entries.isNotEmpty() }
        vm.pin(RailEntry.Search("holst", 1))
        sessions.searchRows.value = (2..20).map { RecentSearch("q$it", it.toLong()) } + RecentSearch("holst", 1)
        val ui = vm.ui.first { it.entries.size == 1 + RailViewModel.UNPINNED }
        assertThat(ui.entries.first()).isEqualTo(RailEntry.Search("holst", 1, pinned = true))
        assertThat(pins.dropped).isEmpty()
    }

    @Test fun pinnedItemsOlderThanTheWatchedListsAreLookedUp() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a"))
        sessions.tabs.value = listOf(tab(1, "a", "Oldest"))
        chats.chats.value = listOf(ChatSummary(1, "First chat", 1))
        playRows["songs"] = RecentPlay("songs", "", 1)
        plays.value = listOf(playRows.getValue("songs"))
        val vm = vm()
        val first = vm.ui.first { it.entries.size == 3 }.entries
        first.forEach { vm.pin(it) }
        // Far more newer ones than the rail watches of each kind.
        sessions.tabs.value += (2L..80L).map { tab(it, "a", "T$it") }
        chats.chats.value += (2L..80L).map { ChatSummary(it, "c$it", it) }
        plays.value = (2..80).map { RecentPlay("album:$it", "A$it", it.toLong()) }
        val ui = vm.ui.first { it.entries.size == 3 + RailViewModel.UNPINNED && it.entries.any { e -> e.key == "tab:80" } }
        assertThat(ui.entries.take(3).map { it.key }).containsExactly("tab:1", "chat:1", "play:songs")
        assertThat(ui.entries.take(3).all { it.pinned }).isTrue()
        assertThat(pins.dropped).isEmpty()
    }

    @Test fun goneItemsDropTheirPins() = runTest(main.dispatcher) {
        sessions.tabs.value = listOf(tab(1, "a", "Owls"), tab(2, "a", "Bats"))
        sessions.searchRows.value = listOf(RecentSearch("cats", 5))
        chats.chats.value = listOf(ChatSummary(3, "Tides", 6))
        plays.value = listOf(RecentPlay("songs", "", 7))
        playRows["songs"] = plays.value.single()
        val vm = vm()
        vm.ui.first { it.recent.size == 5 }.recent.forEach { vm.pin(it) }
        vm.ui.first { it.entries.size == 5 && it.entries.all { e -> e.pinned } }

        sessions.closeTab(1) // closed elsewhere, e.g. its pack was removed
        sessions.forgetSearch("cats")
        chats.chats.value = emptyList()
        plays.value = emptyList()
        playRows.clear()
        val ui = vm.ui.first { it.entries.size == 1 }
        assertThat(ui.entries.single().key).isEqualTo("tab:2")
        testScheduler.advanceUntilIdle()
        assertThat(pins.dropped.toSet()).containsExactly("tab:1", "search:cats", "chat:3", "play:songs")
        assertThat(pins.pinList.value.map { it.key }).containsExactly("tab:2")
    }

    @Test fun pinThatCantBeReadNowIsKept() = runTest(main.dispatcher) {
        chats.chats.value = listOf(ChatSummary(1, "Tides", 1))
        val vm = vm()
        vm.ui.first { it.entries.isNotEmpty() }
        vm.pin(RailEntry.Chat(1, "Tides", 1))
        chats.failure = IllegalStateException("database closed")
        chats.chats.value = (2L..60L).map { ChatSummary(it, "c$it", it) } + ChatSummary(1, "Tides", 1)
        vm.ui.first { it.entries.size == RailViewModel.UNPINNED && it.entries.none { e -> e.pinned } }
        testScheduler.advanceUntilIdle()
        assertThat(pins.dropped).isEmpty()
        assertThat(pins.pinList.value.map { it.key }).containsExactly("chat:1")
    }

    @Test fun seventhPinShowsTheLimitNotice() = runTest(main.dispatcher) {
        sessions.searchRows.value = (1..7).map { RecentSearch("q$it", it.toLong()) }
        val vm = vm()
        vm.ui.first { it.recent.size == 7 }
        for (i in 1..6) assertThat(vm.pin(RailEntry.Search("q$i", i.toLong()))).isNull()
        assertThat(vm.pin(RailEntry.Search("q7", 7))).isEqualTo(RailViewModel.PINS_FULL)
        assertThat(RailViewModel.PINS_FULL).isEqualTo(app.granger.UiText.Plural(app.granger.R.plurals.shell_pins_full, app.granger.core.library.MAX_RAIL_PINS, app.granger.core.library.MAX_RAIL_PINS))
        assertThat(vm.ui.first { it.entries.count { e -> e.pinned } == 6 }.entries.last()).isEqualTo(RailEntry.Search("q7", 7))
    }

    @Test fun removeTabClosesItButHistoryKeepsIt() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a"))
        val id = sessions.openTab("a", "Owl", "Owl")
        val vm = vm()
        val entry = vm.ui.first { it.entries.isNotEmpty() }.entries.single()
        vm.pin(entry)
        vm.remove(entry)
        testScheduler.advanceUntilIdle()
        assertThat(sessions.closed).containsExactly(id)
        assertThat(sessions.historyList.value.map { it.path }).containsExactly("Owl")
        assertThat(pins.pinList.value).isEmpty()
        assertThat(vm.ui.first { it.entries.isEmpty() }.entries).isEmpty()
    }

    /**
     * Plan U3c walkthrough: removing the tab on screen left it on the rail. Its page had been read aloud, and that
     * play's "Read aloud" row, kept off while the tab was there, took its place under the same title.
     */
    @Test fun removingATabReadAloudTakesItsPlayOffTooUntilReadAgain() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a"))
        sessions.tabs.value = listOf(tab(5, "a", "Owls", openedAt = 20).copy(path = "Owls"))
        plays.value = listOf(RecentPlay("voice:pack:a/Owls", "Owls", 40))
        current.value = 5
        val vm = RailViewModel(
            sessions, library, bookshelf, chats, current, pins, hidden, order, plays, voice = voice, now = { 100L },
        )
        val collecting = backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.entries.map { it.key }).containsExactly("tab:5")
        vm.remove(vm.ui.value.entries.single())
        current.value = null
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.entries).isEmpty()
        assertThat(vm.ui.value.recent).isEmpty()
        // Read aloud again: the play comes back.
        plays.value = listOf(RecentPlay("voice:pack:a/Owls", "Owls", 150))
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.entries.map { it.key }).containsExactly("play:voice:pack:a/Owls")
        collecting.cancel()
    }

    private val stops = mutableListOf<String>()

    /** The voice reading [sourceKey]; a stop takes it off, as the hub does. */
    private fun reading(sourceKey: String, title: String) {
        voice.value = app.granger.core.player.NowPlaying.Voice(sourceKey, title, null, "", 0, 1f, app.granger.core.speech.VoiceId.Granger("v"))
    }

    private val stopVoice = { stops += voice.value?.sourceKey.orEmpty(); voice.value = null }

    private fun voiceVm() = RailViewModel(
        sessions, library, bookshelf, chats, current, pins, hidden, order, plays, voice = voice, now = { 100L }, stopVoice = stopVoice,
    )

    /**
     * Plan U3c walkthrough (b): "Remove from rail" on the open tab whose page was being read aloud left an "Owls" on
     * the rail: the voice went on, and its Reading row took the tab's place. Removing it stops the voice.
     */
    @Test fun removingATabWhosePageIsReadAloudStopsTheVoiceAndLeavesNothingOfIt() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a"))
        sessions.tabs.value = listOf(tab(5, "a", "Owls", openedAt = 20), tab(6, "a", "Bats", openedAt = 10))
        plays.value = listOf(RecentPlay("voice:pack:a/Owls", "Owls", 40))
        current.value = 5
        reading("pack:a/Owls", "Owls")
        val vm = voiceVm()
        val collecting = backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.entries.map { it.key }).containsExactly("tab:5", "tab:6").inOrder()
        vm.remove(vm.ui.value.entries.first())
        current.value = null
        testScheduler.advanceUntilIdle()
        assertThat(stops).containsExactly("pack:a/Owls")
        assertThat(vm.ui.value.entries.map { it.key }).containsExactly("tab:6")
        assertThat(vm.ui.value.recent.map { it.key }).containsExactly("tab:6")
        collecting.cancel()
    }

    @Test fun removingAnotherTabOrTheReadingRowStopsOnlyForItsOwnVoice() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a"))
        sessions.tabs.value = listOf(tab(6, "a", "Bats", openedAt = 10))
        plays.value = listOf(RecentPlay("voice:pack:b/Tides", "Tides", 40))
        reading("pack:b/Tides", "Tides")
        val vm = voiceVm()
        val collecting = backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.entries.map { it.key }).containsExactly("reading:pack:b/Tides", "tab:6").inOrder()
        vm.remove(vm.ui.value.entries.last())                   // a tab the voice isn't reading: it reads on
        testScheduler.advanceUntilIdle()
        assertThat(stops).isEmpty()
        assertThat(vm.ui.value.entries.map { it.key }).containsExactly("reading:pack:b/Tides")
        vm.remove(vm.ui.value.entries.single())                 // the Reading row: the voice stops, its play stays off
        testScheduler.advanceUntilIdle()
        assertThat(stops).containsExactly("pack:b/Tides")
        assertThat(vm.ui.value.entries).isEmpty()
        collecting.cancel()
    }

    /**
     * Plan U3c walkthrough (a): Clear history with the voice reading left two items, the kept page and the voice's
     * Reading row. Clear stops the voice unless it reads the kept page, and the rail shows that page alone.
     */
    @Test fun clearHistoryStopsTheVoiceUnlessItReadsTheKeptPage() = runTest(main.dispatcher) {
        library.packList.value = listOf(pack("a"))
        val owls = sessions.openTab("a", "Owls", "Owls")
        sessions.openTab("a", "Bats", "Bats")
        plays.value = listOf(RecentPlay("voice:pack:a/Bats", "Bats", 40))
        reading("pack:a/Bats", "Bats")
        val rail = voiceVm()
        val history = HistoryViewModel(
            sessions, library, bookshelf, pins, hidden, forgetPlays = { plays.value = emptyList() }, now = { 2_000L },
            readingAloud = { voice.value?.sourceKey }, stopVoice = stopVoice,
        )
        val collecting = backgroundScope.launch { rail.ui.collect {} }
        testScheduler.advanceUntilIdle()
        history.clear(keepTabIds = setOf(owls))
        testScheduler.advanceUntilIdle()
        assertThat(stops).containsExactly("pack:a/Bats")
        assertThat(rail.ui.value.entries.map { it.key }).containsExactly("tab:$owls")

        // Reading the kept page: it reads on, and the page is one entry, badged.
        reading("pack:a/Owls", "Owls")
        history.clear(keepTabIds = setOf(owls))
        testScheduler.advanceUntilIdle()
        assertThat(stops).containsExactly("pack:a/Bats")
        assertThat(rail.ui.value.entries.map { it.key }).containsExactly("tab:$owls")
        assertThat(rail.ui.value.tabs.single().readingAloud).isTrue()
        collecting.cancel()
    }

    @Test fun removeSearchDeletesTheRecentSearch() = runTest(main.dispatcher) {
        sessions.searchRows.value = listOf(RecentSearch("cats", 2), RecentSearch("dogs", 1))
        val vm = vm()
        vm.ui.first { it.entries.size == 2 }
        vm.remove(RailEntry.Search("cats", 2))
        assertThat(vm.ui.first { it.entries.size == 1 }.entries.single().key).isEqualTo("search:dogs")
        assertThat(sessions.searchRows.value.map { it.query }).containsExactly("dogs")
    }

    @Test fun removeChatOrPlayHidesItUntilUsedAgain() = runTest(main.dispatcher) {
        chats.chats.value = listOf(ChatSummary(1, "Tides", 10))
        plays.value = listOf(RecentPlay("songs", "", 20))
        val vm = vm()
        vm.ui.first { it.entries.size == 2 }.entries.forEach(vm::remove)
        vm.ui.first { it.entries.isEmpty() }
        // The chat is still there for Research.
        assertThat(chats.chats.value).hasSize(1)
        // Answered again: back on the rail.
        chats.chats.value = listOf(ChatSummary(1, "Tides", 30))
        assertThat(vm.ui.first { it.entries.isNotEmpty() }.entries.map { it.key }).containsExactly("chat:1")
    }

    @Test fun bookTabShowsCoverChapterAndPercent() = runTest(main.dispatcher) {
        bookshelf.bookList.value = listOf(book("book:granger:1", "Emma", author = "Jane Austen", coverPath = "/covers/a.jpg"))
        bookshelf.positionMap.value = mapOf("book:granger:1" to BookPosition("book:granger:1", "{}", 0.426, "Chapter 3", 1L))
        sessions.tabs.value = listOf(tab(4, "book:granger:1", "Emma").copy(path = ""))
        val ui = vm().ui.first { it.entries.isNotEmpty() }
        assertThat(ui.tabs.single()).isEqualTo(
            RailTabUi(4, "Emma", app.granger.UiText.Res(app.granger.R.string.shell_chapter_percent, "Chapter 3", 43), 'E', available = true, current = false, coverPath = "/covers/a.jpg"),
        )
    }

    @Test fun bookTabWithoutPositionShowsAuthor() = runTest(main.dispatcher) {
        bookshelf.bookList.value = listOf(book("book:granger:1", "Emma", author = "Jane Austen"))
        sessions.tabs.value = listOf(tab(4, "book:granger:1", "Emma"))
        val ui = vm().ui.first { it.entries.isNotEmpty() }
        assertThat(ui.tabs.single().subtitle).isEqualTo(app.granger.UiText.Raw("Jane Austen"))
    }

    @Test fun missingBookTabIsUnavailable() = runTest(main.dispatcher) {
        bookshelf.bookList.value = listOf(book("book:granger:1", "Emma", status = PackStatus.MISSING))
        sessions.tabs.value = listOf(tab(4, "book:granger:1", "Emma"), tab(5, "book:granger:gone", "Lost"))
        val ui = vm().ui.first { it.entries.size == 2 }
        assertThat(ui.tabs.map { it.available }).containsExactly(false, false)
    }

    @Test fun recentPlayForRemovedSourceOpensLibraryWithNotice() = runTest(main.dispatcher) {
        val vm = vm()
        // The album is gone, the playlist was deleted, and the folder's only song is MISSING.
        media.trackList.value = listOf(song("a", folder = "Old/", status = PackStatus.MISSING))
        for (key in listOf("album:nobody|gone|music/", "playlist:42", "folder:Old/", "artist:Nobody", "audiobook:phone:gone", "nonsense")) {
            val notice = vm.resume(RailEntry.Play(key, "Gone thing", 1))
            assertThat(notice).isEqualTo(app.granger.launch.LibraryNotice.CANT_PLAY)
        }
        assertThat(hub.calls).isEmpty()
    }

    @Test fun recentPlayRebuildsTheListWithPlayableTracksOnly() = runTest(main.dispatcher) {
        val one = song("1", title = "One", album = "Help", trackNo = 1)
        val two = song("2", title = "Two", album = "Help", trackNo = 2, status = PackStatus.MISSING)
        val three = song("3", title = "Three", album = "Help", trackNo = 3)
        media.trackList.value = listOf(three, two, one)
        val vm = vm()
        assertThat(vm.resume(RailEntry.Play("album:${one.albumKey}", "Help", 1))).isNull()
        assertThat(hub.plays.single()).isEqualTo(
            FakePlayerHub.Play(listOf(one.id, three.id), 0, false, app.granger.core.player.PlaySource("album:${one.albumKey}", "Help")),
        )
        val id = playlists.create("Mix", listOf(three.id, two.id, one.id))
        assertThat(vm.resume(RailEntry.Play("playlist:$id", "Mix", 1))).isNull()
        assertThat(hub.plays.last().trackIds).containsExactly(three.id, one.id).inOrder()
        assertThat(vm.resume(RailEntry.Play("songs", "All music", 1))).isNull()
        assertThat(hub.plays.last().trackIds).containsExactly(one.id, three.id).inOrder()
        assertThat(vm.resume(RailEntry.Play("folder:Music/", "Music", 1))).isNull()
        assertThat(hub.plays.last().trackIds).containsExactly(one.id, three.id).inOrder()
        assertThat(vm.resume(RailEntry.Play("artist:artist", "Artist", 1))).isNull()
        assertThat(hub.plays.last().trackIds).containsExactly(one.id, three.id).inOrder()
    }

    @Test fun aListPlayedInsideACollectionResumesInsideIt() = runTest(main.dispatcher) {
        val studio = song("s", title = "So What", album = "Kind of Blue", folder = "Miles/")
        val live = song("l", title = "Agharta", album = "Agharta", folder = "Miles/")
        media.trackList.value = listOf(studio, live)
        fun shelf(vararg tracks: app.granger.core.library.Track) = listOf(
            app.granger.core.library.Shelf(
                app.granger.core.library.MediaType("music", "Music", true, 1),
                listOf(
                    app.granger.core.library.CollectionRow(
                        app.granger.core.library.ShelfCollection("c-live", "Live", "music", userCreated = true, defaultKey = null),
                        packs = emptyList(), albums = app.granger.core.library.Albums.summaries(tracks.toList()),
                    ),
                ),
            ),
        )
        shelves.shelfList.value = shelf(live)
        val vm = vm()
        for (list in listOf("songs", "artist:Artist", "folder:Miles/")) {
            val source = app.granger.music.MusicSources.inCollection(app.granger.core.player.PlaySource(list, "Live"), "c-live")
            assertThat(vm.resume(RailEntry.Play(source.key, "Live", 1))).isNull()
            assertThat(hub.plays.last()).isEqualTo(FakePlayerHub.Play(listOf(live.id), 0, false, source))   // recorded with it again
        }
        // Played outside any collection, or before the key recorded one: all music, as before.
        assertThat(vm.resume(RailEntry.Play("songs", "All music", 1))).isNull()
        assertThat(hub.plays.last().trackIds).containsExactly(live.id, studio.id).inOrder()
        // The collection was emptied, then deleted: never the rest of the music instead.
        val played = hub.plays.size
        val key = app.granger.music.MusicSources.inCollection(app.granger.core.player.PlaySource("songs", "Live"), "c-live").key
        for (gone in listOf(shelf(), emptyList())) {
            shelves.shelfList.value = gone
            assertThat(vm.resume(RailEntry.Play(key, "Live", 1))).isEqualTo(app.granger.launch.LibraryNotice.CANT_PLAY)
        }
        assertThat(hub.plays).hasSize(played)
    }

    @Test fun recentAudiobookResumesThroughTheHub() = runTest(main.dispatcher) {
        media.bookList.value = listOf(
            Audiobook("audiobook:phone:e", MediaOrigin.PHONE, "e", "Emma", "Jane Austen", "", "", null, 1_000L, PackStatus.OK, 0L),
        )
        val vm = vm()
        assertThat(vm.resume(RailEntry.Play("audiobook:phone:e", "Emma", 1))).isNull()
        assertThat(hub.bookPlays).containsExactly("audiobook:phone:e" to null)
    }
}
