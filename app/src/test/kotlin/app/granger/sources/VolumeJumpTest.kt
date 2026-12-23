package app.granger.sources

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import app.granger.FakeBookshelf
import app.granger.FakeCatalogSource
import app.granger.FakeDownloads
import app.granger.FakeLibrary
import app.granger.FakePrefs
import app.granger.FakeVolumes
import app.granger.bookEntry
import app.granger.catalogOf
import app.granger.core.ai.DeviceTier
import app.granger.core.catalog.CatalogState
import app.granger.core.catalog.Preset
import app.granger.packEntry
import app.granger.theme.GrangerTheme
import app.granger.volume
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Classics volumes spec 5.3: on Granger's screen a tap on a volume's row goes to its books further down. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
class VolumeJumpTest {
    @get:Rule val compose = createComposeRule()

    private val downloads = FakeDownloads()

    /** Books of three volumes, the first two folded at eight with a Show all row, after a pack category named like the last. */
    private fun books(category: String, count: Int) = (1..count).map { bookEntry("$category $it", category).copy(title = "$category book $it") }
    private val novels = books("Novels", 12)
    private val poetry = books("Poetry", 12)
    private val drama = books("Drama", 9)

    @Before fun screen() {
        val all = novels + poetry + drama
        fun volume(title: String, books: List<app.granger.core.catalog.BookEntry>) =
            Preset("granger-classics-${title.lowercase()}", "Granger Classics: $title", books.map { it.id }, setOf = "granger-classics")
        val catalog = FakeCatalogSource()
        catalog.mutable.value = CatalogState(
            catalog = catalogOf(
                packs = listOf(packEntry("plays", category = "Drama")), books = all,
                presets = listOf(
                    Preset("granger-classics", "Granger Classics: all books", all.map { it.id }),
                    volume("Novels", novels), volume("Poetry", poetry), volume("Drama", drama),
                ),
            ),
        )
        val vm = SourceViewModel(
            CatalogScope.GRANGER, catalog, downloads, FakeLibrary(), FakeBookshelf(), FakeVolumes(listOf(volume("/internal", "Phone"))), FakePrefs(),
            DeviceTier.ASK, CoroutineScope(Dispatchers.Main), io = Dispatchers.Main,
        )
        compose.setContent { GrangerTheme(night = false) { SourceScreen(vm, title = "Granger", onBack = {}) } }
        compose.waitForIdle()
    }

    private fun showVolume(name: String) = compose.onNode(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        .performScrollToNode(hasText("$name set"))

    @Test fun aTapOnAVolumeGoesToItsBooks() {
        showVolume("Poetry")
        compose.onNodeWithText("Poetry book 1").assertDoesNotExist()
        compose.onNodeWithText("Poetry set").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Poetry").assertIsDisplayed()
        compose.onNodeWithText("Poetry book 1").assertIsDisplayed()
        compose.onNodeWithText("Novels book 8").assertDoesNotExist()
        // Going there gets nothing.
        assertThat(downloads.enqueued).isEmpty()
    }

    @Test fun aNameSharedWithAPackCategoryStillGoesToTheBooks() {
        showVolume("Drama")
        compose.onNodeWithText("Drama set").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Drama book 1").assertIsDisplayed()
    }

    @Test fun keepAllOnAVolumeStillGetsItAndStaysPut() {
        showVolume("Poetry")
        compose.onNodeWithContentDescription("Keep all of Poetry set").performClick()
        compose.waitForIdle()
        assertThat(downloads.enqueued).hasSize(12)
        compose.onNodeWithText("Poetry set").assertIsDisplayed()
    }

    @Test fun aVolumeWithNoBooksListedIsNotATap() {
        compose.onNode(hasSetTextAction()).performTextInput("Novels book")
        compose.waitForIdle()
        showVolume("Poetry")
        compose.onNode(hasText("Poetry set") and hasClickAction()).assertDoesNotExist()
        showVolume("Novels")
        compose.onNode(hasText("Novels set") and hasClickAction()).assertExists()
    }
}
