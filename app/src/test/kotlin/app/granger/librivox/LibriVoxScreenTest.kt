package app.granger.librivox

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import app.granger.FakeDownloads
import app.granger.FakePrefs
import app.granger.FakeVolumes
import app.granger.core.archive.ArchiveOrgClient
import app.granger.core.archive.LibriVoxClient
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.ItemKind
import app.granger.core.library.MediaLibrary
import app.granger.core.media.DownloadedMediaScanner
import app.granger.core.media.FileTags
import app.granger.core.media.TagReader
import app.granger.media.MediaDownloader
import app.granger.media.MediaDownloads
import app.granger.media.MediaFixtures
import app.granger.music.FakeMediaLibrary
import app.granger.record
import app.granger.volume
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The LibriVox page over recorded answers: what it lists, and what each tap does. [LibriVoxViewModelTest] covers the model. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibriVoxScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val group = "media:librivox:817"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val downloads = FakeDownloads()
    private val mediaRoot by lazy { tmp.newFolder("media") }
    @Volatile private var offline = false

    private fun resource(name: String) = javaClass.classLoader!!.getResourceAsStream("archive/$name")!!.readBytes().decodeToString()

    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        if (offline) throw IOException("offline")
        val url = chain.request().url
        val (code, body) = when {
            url.host == "archive.org" -> 200 to resource("item-librivox-time-machine.json")
            url.queryParameter("id") == "817" -> 200 to resource("librivox-book-817.json")
            url.queryParameter("sort_field") != null -> 200 to resource("librivox-recent.json")
            url.queryParameter("title") == "Time Machine" -> 200 to resource("librivox-search-time-machine.json")
            else -> 404 to resource("librivox-not-found.json")
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("").code(code).body(body.toResponseBody()).build()
    }).build()

    @After fun stop() = scope.cancel()

    private fun show() {
        val library = object : MediaLibrary by FakeMediaLibrary() {
            override suspend fun forget(trackIds: Collection<String>, audiobookIds: Collection<String>) {}
        }
        val scanner = DownloadedMediaScanner({ listOf(mediaRoot) }, library, TagReader { _, _ -> FileTags(null, emptyList()) })
        val media = MediaDownloader(downloads, scanner, library, FakeVolumes(listOf(volume(mediaRoot.path, "Internal storage"))), FakePrefs(), scope)
        val vm = LibriVoxViewModel(
            LibriVoxClient(http, "Granger/1.0 (+test)", sleep = {}), ArchiveOrgClient(http, "Granger/1.0 (+test)"), media, downloads, appScope = scope,
        )
        compose.setContent { LibriVoxScreen(vm, onBack = {}) }
    }

    /** Waits for [text] in the page's list, scrolling to it. */
    private fun await(text: String) {
        compose.waitUntil(10_000) {
            runCatching { compose.onNode(hasScrollToNodeAction() and !hasText(text)).performScrollToNode(hasText(text)) }.isSuccess
        }
    }

    private fun awaitShown(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Waits for [done], running the main thread's queued work, where the app's scope does its downloads and removals. */
    private fun awaitIdle(done: () -> Boolean) = compose.waitUntil(10_000) {
        compose.waitForIdle()
        done()
    }

    /** The Time Machine, every chapter in. */
    private fun install() {
        downloads.list.value = MediaDownloads.specs(MediaFixtures.timeMachine()).map { spec ->
            record(
                spec.itemId, DownloadState.INSTALLED, kind = ItemKind.AUDIO, filePath = File(mediaRoot, spec.relativePath).path,
                sizeBytes = 100, bytesDone = 100, title = "Time Machine",
            ).copy(groupId = group)
        }
    }

    @Test fun opensOnRecentlyAddedWithTheShelvesAndTheFooter() {
        show()
        awaitShown("Spot")
        compose.onNodeWithText("Browse").assertIsSelected()
        compose.onNodeWithText("Recently added").assertIsSelected()
        await("LibriVox recordings are in the public domain. Files are served by the Internet Archive.")
    }

    @Test fun aSearchListsBooksHidesTheShelvesAndOneThatFindsNothingSaysSo() {
        show()
        awaitShown("Spot")
        compose.onNodeWithText("Search LibriVox by title or author").performTextInput("Time Machine")
        awaitShown("Time Machine (Version 4)")
        compose.onNodeWithText("Recently added").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput("zzz")
        awaitShown("Nothing matches that search.")
    }

    @Test fun offlineSaysSoAndRetryLoadsTheList() {
        offline = true
        show()
        awaitShown("Couldn't reach LibriVox. Check your connection and try again.")
        compose.onNodeWithText("Nothing matches that search.").assertDoesNotExist()
        offline = false
        compose.onNodeWithText("Retry").performClick()
        awaitShown("Spot")
    }

    @Test fun onThisPhoneIsEmptyUntilABookIsIn() {
        show()
        compose.onNodeWithText("On this phone").performClick()
        awaitShown("Nothing downloaded from LibriVox yet.")
        install()
        awaitShown("Time Machine")
        compose.onNodeWithText("Nothing downloaded from LibriVox yet.").assertDoesNotExist()
    }

    @Test fun removeAsksFirstAndKeepLeavesTheBook() {
        install()
        show()
        compose.onNodeWithText("On this phone").performClick()
        awaitShown("Time Machine")
        compose.onNodeWithText("Remove").performClick()
        compose.onNodeWithText("Remove Time Machine?").assertExists()
        compose.onNodeWithText("This deletes its files. Your place and bookmarks are kept.").assertExists()
        compose.onNodeWithText("Keep").performClick()
        compose.onNodeWithText("Remove Time Machine?").assertDoesNotExist()
        assertThat(downloads.calls).isEmpty()

        compose.onNodeWithText("Remove").performClick()
        compose.onAllNodesWithText("Remove")[1].performClick()      // the dialog's, over the row's
        awaitIdle { downloads.calls.isNotEmpty() }
        assertThat(downloads.calls.all { it.startsWith("remove") }).isTrue()
        compose.onNodeWithText("Remove Time Machine?").assertDoesNotExist()
    }

    @Test fun aRowOpensItsBookAndGetTakesEveryChapter() {
        show()
        awaitShown("Spot")
        compose.onNodeWithText("Search LibriVox by title or author").performTextInput("Time Machine")
        awaitShown("Time Machine (Version 4)")
        compose.onAllNodesWithText("Time Machine")[1].performClick()      // the row, under the search box
        awaitShown("View on LibriVox")
        assertThat(downloads.enqueuedGroups).isEmpty()
        // The sheet's, not a row's.
        compose.onNode(hasText("Keep") and hasAnyAncestor(hasAnyDescendant(hasText("View on LibriVox")))).performScrollTo().performClick()
        awaitIdle { downloads.enqueuedGroups.isNotEmpty() }
        val (queued, files) = downloads.enqueuedGroups.single()
        assertThat(queued).isEqualTo(group)
        assertThat(files.map { it.itemId }).isEqualTo(MediaDownloads.specs(MediaFixtures.timeMachine()).map { it.itemId })
    }
}
