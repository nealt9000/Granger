package app.granger.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpRect
import app.granger.theme.GrangerTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Plan LB walkthrough 1: Library's shelf tiles are all one height, at any text size and in Spanish. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h2000dp")
class ShelfTilesTest {
    @get:Rule val compose = createComposeRule()

    private val cards = LibraryShelves.ALL.mapIndexed { i, def -> ShelfCard(def, packs = 10 + i, bytes = 1_000_000_000L * (i + 1)) }

    private fun show() = compose.setContent {
        GrangerTheme { Column(Modifier.verticalScroll(rememberScrollState())) { ShelfTiles(cards, onOpen = {}) } }
    }

    private fun tile(id: String): DpRect = compose.onNodeWithTag(LbTags.tile(id), useUnmergedTree = true).getBoundsInRoot()

    /** Every tile the same height (not just per row), and each tile's count line (its last words) inside a tile. */
    private fun assertOneHeightNothingClipped(packWord: String) {
        val bounds = LibraryShelves.ALL.map { tile(it.id) }
        assertThat(bounds.map { it.bottom - it.top }.toSet()).hasSize(1)
        val counts = compose.onAllNodesWithText(" $packWord · ", substring = true, useUnmergedTree = true).fetchSemanticsNodes()
        assertThat(counts).hasSize(LibraryShelves.ALL.size)
        for (node in counts) {
            val r = node.boundsInRoot
            val density = node.layoutInfo.density.density
            val top = r.top / density
            val bottom = r.bottom / density
            assertThat(bounds.any { top >= it.top.value - 0.5f && bottom <= it.bottom.value + 0.5f }).isTrue()
        }
    }

    @Test fun everyTileIsOneHeight() {
        show()
        assertOneHeightNothingClipped("packs")
        // A two-line name ("Making, repair & engineering") and a one-line one ("Maps") side by side, still one size.
        assertThat(tile("making").bottom - tile("making").top).isEqualTo(tile("maps").bottom - tile("maps").top)
    }

    @Test fun aLargeFontGrowsThemAllTogether() {
        RuntimeEnvironment.setFontScale(2f)
        show()
        assertOneHeightNothingClipped("packs")
    }

    /** Walkthrough 1 (app language Español): Library's top in Spanish, the shelf names, card lines and counts. */
    @Config(qualifiers = "es-w400dp-h2000dp")
    @Test fun libraryTopInSpanish() {
        show()
        compose.onNodeWithText("Comida, agua y supervivencia").assertExists()
        compose.onNodeWithText("La semana después de la tormenta.").assertExists()
        compose.onNodeWithText("Food, water & survival").assertDoesNotExist()
        assertOneHeightNothingClipped("paquetes")
    }
}
