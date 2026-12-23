package app.granger.home

import app.granger.resolve
import app.granger.invoke
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.granger.R
import app.granger.UiText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import app.granger.core.library.FeedKind
import app.granger.core.library.HomeFeed
import app.granger.readiness.Coverage
import app.granger.readiness.DomainCoverage
import app.granger.readiness.ReadinessReport
import app.granger.readiness.Signal
import app.granger.formatBytes
import app.granger.readiness.Source
import app.granger.readiness.StorageRow
import app.granger.shell.RailEntry
import app.granger.shell.RailTabUi
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
class HomeScreenTest {
    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private val ids = listOf("medicine", "food", "making", "science", "technology", "maps", "reference", "literature", "thought")
    private val report = ReadinessReport(
        domains = ids.mapIndexed { i, id -> DomainCoverage(id, id, if (i == 0) Coverage.BASIC else Coverage.NONE, 0, 100, 400, emptyList()) },
        signals = listOf(Signal.Unsearchable("p", app.granger.UiText.Raw("Owls can't be searched: the pack has no index."))),
        storage = emptyList(),
        needsCatalogRefresh = false,
    )
    private val owls = RailEntry.Tab(RailTabUi(1L, "Owls", app.granger.UiText.Raw("Birds of the world"), 'O', available = true, current = false), at = 5L)
    private val blue = RailEntry.Play("album:Blue", "Blue", at = 1L)
    private val dayFeed = FeedUi(
        HomeFeed(1, "family:wikipedia", FeedKind.ON_THIS_DAY, "", 0, 0), app.granger.UiText.Raw("Wikipedia"), app.granger.UiText.Raw("October 22"),
        Drawn(listOf(Card("794 – Kyoto founded.", "Events", CardTarget.Article("u1", "October_22", "Events")))),
    )
    private val drawing = FeedUi(HomeFeed(2, "collection:c:granger-classics", FeedKind.RANDOM, "", 1, 0), UiText.Raw("Granger Classics"), UiText.Raw("Random from Granger Classics"), null)

    private val actions = FeedActions(
        onAdd = { scope, kind, query -> calls += "add:${scope.text}:$kind:$query" },
        onRemove = { calls += "remove:$it" },
        onMove = { id, up -> calls += "move:$id:$up" },
    )

    private fun show(ui: HomeUi, crashNotice: CrashNotice? = null) = compose.setContent {
        HomeContent(
            ui,
            onReadiness = { calls += "readiness" },
            onOpenTab = { calls += "tab:$it" },
            onPlay = { calls += "play:${it.playKey}" },
            onOpenCard = { calls += "card:${it.title}" },
            actions = actions,
            crashNotice = crashNotice,
        )
    }

    /** Plan F1 part 2 Decision 3: after a crash Home asks once; Send opens Send feedback, Not now lets it be. */
    @Test fun afterACrashHomeOffersToSendAReport() {
        show(HomeUi(strip = report), CrashNotice(onSend = { calls += "send" }, onDismiss = { calls += "not now" }))
        compose.onNodeWithText("Granger closed unexpectedly. Send a report?").assertExists()
        compose.onNodeWithText("Send").performClick()
        compose.onNodeWithText("Not now").performClick()
        assertThat(calls).containsExactly("send", "not now").inOrder()
    }

    @Test fun withoutACrashHomeDoesNotAsk() {
        show(HomeUi(strip = report))
        compose.onAllNodesWithTag("crash-notice").assertCountEquals(0)
    }

    @Test fun theStripShowsNineDotsAndTheFirstSignalAndOpensReadiness() {
        show(HomeUi(strip = report))
        ids.forEach { compose.onAllNodes(hasTestTag("strip-dot-$it"), useUnmergedTree = true).assertCountEquals(1) }
        compose.onNodeWithText("Owls can't be searched: the pack has no index.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Outfitting").performClick()
        assertThat(calls).containsExactly("readiness")
    }

    @Test fun continueShowsTabsAndPlaysAndOpensThem() {
        show(HomeUi(strip = report, continueCards = listOf(owls, blue)))
        compose.onNodeWithContentDescription("Continue").assertIsDisplayed()
        compose.onNodeWithText("Owls").performClick()
        compose.onNodeWithText("Blue").performClick()
        assertThat(calls).containsExactly("tab:1", "play:album:Blue").inOrder()
    }

    @Test fun aPlaySaysWhatKindItIs() {
        val book = RailEntry.Play("audiobook:phone:1", "The Jungle Book", at = 2L)
        val page = RailEntry.Play("voice:u1/Cat", "Cat", at = 3L)
        show(HomeUi(strip = report, continueCards = listOf(blue, book, page)))
        compose.onNodeWithText("Album").assertExists()
        compose.onNodeWithText("Audiobook").assertExists()
        compose.onNodeWithText("Read aloud").assertExists()
        compose.onNodeWithText("Play again").assertDoesNotExist()
    }

    private fun showCard(card: DownloadsCard) = compose.setContent {
        HomeContent(
            HomeUi(strip = report, downloads = card), onReadiness = {}, onOpenTab = {}, onPlay = {}, onOpenDownloads = { calls += "downloads" },
            downloadsActions = DownloadsCardActions(
                onPause = { calls += "pause" }, onResume = { calls += "resume" },
                onRetry = { calls += "retry:${it.count}" }, onDismiss = { calls += "close:${it.count}" },
            ),
        )
    }

    @Test fun theDownloadsCardShowsTheRoundPausesAndOpensDownloads() {
        showCard(DownloadsCard.Active("Wikipedia Top", false, 3, 14, 1_200_000_000, 9_800_000_000, 10, 25 * 60_000L))
        compose.onNodeWithText("Downloading Wikipedia Top").assertExists()
        compose.onNodeWithText("3 of 14 · 1.2 GB of 9.8 GB · about 25 min left").performClick()
        compose.onNodeWithContentDescription("Pause downloads").performClick()
        assertThat(calls).containsExactly("downloads", "pause").inOrder()
    }

    @Test fun pausedTheCardResumes() {
        showCard(DownloadsCard.Active(null, true, 3, 14, 1, 2, 11))
        compose.onNodeWithText("Paused · 11 waiting").assertExists()
        compose.onNodeWithContentDescription("Resume downloads").performClick()
        assertThat(calls).containsExactly("resume")
    }

    @Test fun theStoppedCardRetriesOrCloses() {
        showCard(DownloadsCard.Stopped(2, listOf("a"), setOf("a@x", "b@x")))
        compose.onNodeWithText("2 stopped").assertExists()
        compose.onNodeWithText("Retry").performClick()
        compose.onNodeWithContentDescription("Close").performClick()
        assertThat(calls).containsExactly("retry:2", "close:2").inOrder()
    }

    @Test fun aStoppedCardWithNothingToRetryHasNoRetry() {
        showCard(DownloadsCard.Stopped(1, emptyList(), setOf("wikem@x")))
        compose.onNodeWithText("1 stopped").performClick()
        compose.onNodeWithText("Retry").assertDoesNotExist()
        assertThat(calls).containsExactly("downloads")
    }

    @Test fun theStatusLineCountsWhatThePhoneHoldsNotItsOwnMedia() {
        assertThat(stripStatus(report)).isNull()
        val held = report.copy(
            storage = listOf(
                StorageRow(Source.KIWIX, 11_100_000_000, 40),
                StorageRow(Source.GRANGER, 400_000_000, 3),
                StorageRow(Source.values().last(), 9_000_000_000, 900, referencedOnly = true),
            ),
        )
        assertThat(stripStatus(held)?.resolve(ApplicationProvider.getApplicationContext<Context>())).isEqualTo("> ${formatBytes(11_500_000_000)} here, ready offline.")
        show(HomeUi(strip = held))
        compose.onNodeWithText("> ${formatBytes(11_500_000_000)} here, ready offline.").assertIsDisplayed()
    }

    /** GRA-204: with online on and nothing read lately, a phone full of packs was told "nothing kept yet". */
    @Test fun nothingKeptYetIsOnlyForAnEmptyPhone() {
        var strip by mutableStateOf(report)
        compose.setContent {
            HomeContent(
                HomeUi(strip = strip), onReadiness = { calls += "readiness" }, onOpenTab = {}, onPlay = {}, onOpenCard = {}, actions = actions,
                onlineOn = true,
            )
        }
        compose.onNodeWithText("Everything online, nothing kept yet").assertIsDisplayed()
        strip = report.copy(storage = listOf(StorageRow(Source.KIWIX, 15_000_000_000, 9)))
        compose.onNodeWithText("Everything online, nothing kept yet").assertDoesNotExist()
        compose.onNodeWithText("> ${formatBytes(15_000_000_000)} here, ready offline.").performClick()
        assertThat(calls).containsExactly("readiness")
    }

    @Test fun anEmptyRailShowsNoContinue() {
        show(HomeUi(strip = report))
        compose.onAllNodes(hasTestTag("continue-row")).assertCountEquals(0)
    }

    @Test fun feedRowsShowTheirCardsAndOpenThem() {
        show(HomeUi(strip = report, feeds = listOf(dayFeed, drawing)))
        compose.onNodeWithText("October 22").assertIsDisplayed()
        compose.onNodeWithText("794 – Kyoto founded.").performClick()
        assertThat(calls).containsExactly("card:794 – Kyoto founded.")
        // A row still drawing shows its kind and scope and a note.
        compose.onNodeWithText("Random · Granger Classics").assertIsDisplayed()
        compose.onNodeWithText("Drawing…").assertIsDisplayed()
    }

    @Test fun addFeedTakesAScopeAKindAndAQuery() {
        val choices = listOf(ScopeChoice(FeedScope.Library, UiText.Res(R.string.home_scope_whole_library)), ScopeChoice(FeedScope.Pack("wikipedia_en_all"), UiText.Raw("Wikipedia")))
        show(HomeUi(strip = report, scopeChoices = choices))
        compose.onNodeWithContentDescription("Add feed").performClick()
        compose.onNodeWithText("Add feed").assertIsDisplayed()
        compose.onNodeWithText("Wikipedia").performClick()
        compose.onNodeWithText("Search").performClick()
        compose.onNodeWithText("Search for").performTextInput("owls")
        compose.onNodeWithText("Add").assertIsEnabled().performClick()
        assertThat(calls).containsExactly("add:pack:wikipedia_en_all:SEARCH:owls")
    }

    /** GRA-037: the panel opened above the list's place, so with Home scrolled down the button seemed to do nothing. */
    @Config(qualifiers = "w400dp-h320dp")
    @Test fun addFeedComesIntoViewWhenHomeIsScrolledDown() {
        val feeds = (1L..2L).map { id -> dayFeed.copy(feed = dayFeed.feed.copy(id = id), title = UiText.Raw("Feed $id")) }
        show(HomeUi(strip = report, feeds = feeds, scopeChoices = listOf(ScopeChoice(FeedScope.Library, UiText.Raw("Everything")))))
        val list = compose.onNodeWithTag("home-list")
        list.performScrollToNode(hasText("Feed 2"))
        compose.onNodeWithContentDescription("Add feed").performClick()
        compose.onNodeWithText("Everything").assertIsDisplayed()
        // Scrolled away with the panel still open, the button brings it back.
        list.performScrollToNode(hasText("Feed 2"))
        compose.onNodeWithText("Everything").assertDoesNotExist()
        compose.onNodeWithContentDescription("Add feed").performClick()
        compose.onNodeWithText("Everything").assertIsDisplayed()
    }

    private fun showPrivacy(updated: Boolean) = compose.setContent {
        HomeContent(
            HomeUi(strip = report), onReadiness = {}, onOpenTab = {}, onPlay = {},
            privacyNotice = PrivacyNotice(onOk = { calls += "ok" }, onSettings = {}, updated = updated),
        )
    }

    /** Plan O7 call 2: an older install hears "now reads online too"; a fresh one that skipped Welcome, "Before you read online". */
    @Test fun thePrivacyCardsTitleDependsOnTheInstall() {
        showPrivacy(updated = false)
        compose.onNodeWithText("Before you read online").assertExists()
        compose.onNodeWithText("Granger now reads online too").assertDoesNotExist()
    }

    @Test fun anOlderInstallKeepsTheUpdateTitle() {
        showPrivacy(updated = true)
        compose.onNodeWithText("Granger now reads online too").assertExists()
    }
}
