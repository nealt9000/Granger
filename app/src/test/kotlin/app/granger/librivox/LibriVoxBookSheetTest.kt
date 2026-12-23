package app.granger.librivox

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.granger.UiText
import app.granger.core.archive.LibriVoxOffer
import app.granger.formatBytes
import app.granger.media.MediaFixtures
import app.granger.sources.ItemStatus
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The book sheet: its details, and which buttons each status offers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibriVoxBookSheetTest {
    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val offer = MediaFixtures.timeMachineOffer

    private fun sheet(status: ItemStatus = ItemStatus.NotInstalled, offer: LibriVoxOffer? = this.offer) = LibriVoxSheet(
        id = "817", loading = false, book = MediaFixtures.timeMachineBook, offer = offer,
        sizeBytes = (offer as? LibriVoxOffer.Files)?.totalBytes, error = null, status = status,
    )

    private fun show(sheet: LibriVoxSheet, fallbackTitle: String? = null) = compose.setContent {
        LibriVoxBookSheet(
            sheet, fallbackTitle, onGet = { calls += "get" }, onCancel = { calls += "cancel" }, onRetry = { calls += "retry" },
            onRemove = { calls += "remove" }, onOpenPage = { calls += it }, onDismiss = {},
        )
    }

    private fun tap(text: String) { compose.onNodeWithText(text).performScrollTo().performClick() }

    private fun offersOnly(vararg buttons: String) {
        for (b in listOf("Keep", "Cancel", "Retry", "Remove", "Keep the rest")) {
            if (b in buttons) compose.onNodeWithText(b).assertExists() else compose.onNodeWithText(b).assertDoesNotExist()
        }
    }

    @Test fun aBookShowsItsChaptersAndSizeThenGetAndItsPage() {
        show(sheet())
        compose.onNodeWithText("Time Machine").assertExists()
        compose.onNodeWithText("H. G. Wells").assertExists()
        compose.onNodeWithText("${offer.files.size} chapters · ${formatBytes(offer.totalBytes)}").assertExists()
        offersOnly("Keep")
        tap("Keep")
        tap("View on LibriVox")
        assertThat(calls).containsExactly("get", MediaFixtures.timeMachineBook.pageUrl).inOrder()
    }

    @Test fun aBookWithoutAllItsFilesSaysWhyAndHasNoGet() {
        show(sheet(offer = LibriVoxOffer.Incomplete(missingSections = 2)))
        compose.onNodeWithText("This book's files aren't all on archive.org.").assertExists()
        offersOnly()
        compose.onNodeWithText("View on LibriVox").assertExists()
    }

    @Test fun aBookNotOnArchiveYetSaysSo() {
        show(sheet(offer = LibriVoxOffer.NotOnArchive))
        compose.onNodeWithText("This book isn't on archive.org yet.").assertExists()
        offersOnly()
    }

    @Test fun aDownloadingBookCountsItsChaptersAndCancels() {
        show(sheet(ItemStatus.Downloading(0.25f)).copy(filesDone = 3, filesTotal = 13))
        compose.onNodeWithText("Downloading: 3 of 13 chapters").assertExists()
        offersOnly("Cancel")
        tap("Cancel")
        assertThat(calls).containsExactly("cancel")
    }

    @Test fun aPartialBookOffersTheRestOrRemove() {
        show(sheet(ItemStatus.Partial(3, 13)))
        compose.onNodeWithText("Partly downloaded: 3 of 13").assertExists()
        offersOnly("Keep the rest", "Remove")
        tap("Keep the rest")
        tap("Remove")
        assertThat(calls).containsExactly("get", "remove").inOrder()
    }

    @Test fun anInstalledBookOffersOnlyRemove() {
        show(sheet(ItemStatus.Installed))
        offersOnly("Remove")
        tap("Remove")
        assertThat(calls).containsExactly("remove")
    }

    @Test fun aBookThatCouldNotBeReadShowsTheErrorUnderItsRowsTitle() {
        show(LibriVoxSheet("817", loading = false, book = null, offer = null, sizeBytes = null, error = UiText.Raw("No answer"), status = ItemStatus.NotInstalled), fallbackTitle = "Time Machine")
        compose.onNodeWithText("Time Machine").assertExists()
        compose.onNodeWithText("No answer").assertExists()
        offersOnly()
        compose.onNodeWithText("View on LibriVox").assertDoesNotExist()
    }
}
