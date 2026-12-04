package app.granger.online

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.granger.explore.Plate
import app.granger.explore.PlateView
import app.granger.theme.GrangerTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import com.google.common.truth.Truth.assertThat
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size

/** Plan O2 Tasks 4 and 5: the marks (dot, ring, nothing) and the Keep button. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MarksTest {
    @get:Rule val compose = createComposeRule()

    private class FakeMarks(val states: Map<String, Availability>) : MarkSource {
        override val version = MutableStateFlow(0)
        var keptNow: Boolean? = null
        override suspend fun of(packId: String, path: String) = states[path] ?: Availability.Online
        override fun kept(packId: String, path: String) = keptNow
        override suspend fun keepSize(packId: String, path: String): Long? = 180_000
        override suspend fun keep(packId: String, path: String): Boolean { keptNow = true; version.value++; return true }
        override suspend fun remove(packId: String, path: String) { keptNow = null; version.value++ }
    }

    private val marks = FakeMarks(
        mapOf("Kept" to Availability.OnPhone(full = true), "Short" to Availability.OnPhone(full = false), "Read" to Availability.Saved),
    )

    private fun plate(path: String) = Plate("p/$path", path, article = "wikipedia_en_online" to path)

    @Test fun eachStateHasItsMarkAndOnlineHasNone() {
        compose.setContent {
            GrangerTheme {
                CompositionLocalProvider(LocalMarks provides marks) {
                    androidx.compose.foundation.layout.Column {
                        for (p in listOf("Kept", "Short", "Read", "Web")) PlateView(plate(p), 14.sp, null, androidx.compose.ui.Modifier.androidxSize()) {}
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onAllNodesWithTag(MarkTags.ON_PHONE, useUnmergedTree = true).assertCountEquals(2)
        compose.onAllNodesWithTag(MarkTags.SAVED, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test fun marksReadTheirStateForTalkBack() {
        compose.setContent {
            GrangerTheme {
                androidx.compose.foundation.layout.Column {
                    Mark(Availability.OnPhone(full = true)); Mark(Availability.OnPhone(full = false)); Mark(Availability.Saved); Mark(Availability.Online)
                }
            }
        }
        compose.onNodeWithContentDescription("On this phone").assertExists()
        compose.onNodeWithContentDescription("On this phone (shorter)").assertExists()
        compose.onNodeWithContentDescription("Saved for now").assertExists()
    }

    @Test fun keepShowsItsSizeThenRemove() {
        compose.setContent {
            GrangerTheme { CompositionLocalProvider(LocalMarks provides marks) { KeepButton("wikipedia_en_online", "Knowth") } }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Keep · ", substring = true).assertExists()
        compose.onNodeWithTag(KeepTags.KEEP).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Kept · Remove").assertExists().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(KeepTags.KEEP).assertExists()
    }

    /**
     * Walkthrough 1: an online Wikipedia article (`wikipedia_en_online`) with the starter's 100 articles on the phone, read
     * before the published catalog has loaded: Keep still offers the whole pack, named and sized. Plan LB2 (board E): the
     * offer is a line under Keep, in view, and Keep itself keeps the article.
     */
    @Test fun keepOffersTheWholePackForAnOnlineArticle() {
        val state = MutableStateFlow(app.granger.core.catalog.CatalogState())
        val lookup = app.granger.library.WholePackLookup(state, installedZims = { setOf("wikipedia_en_100") }, coming = { emptySet() }, waitMillis = 60_000)
        val answered = java.util.concurrent.atomic.AtomicBoolean(false)
        val got = mutableListOf<String>()
        val source = object : MarkSource by marks {
            override suspend fun wholePack(packId: String) = lookup.of(packId).also { answered.set(it != null) }
            override fun getPack(id: String) { got += id }
        }
        compose.setContent {
            GrangerTheme { CompositionLocalProvider(LocalMarks provides source) { KeepButton("wikipedia_en_online", "Moon") } }
        }
        compose.waitForIdle()
        state.value = app.granger.core.catalog.CatalogState(publishedCatalog())
        compose.waitUntil(10_000) { answered.get() }
        compose.waitForIdle()
        compose.onNodeWithTag(KeepTags.PACK_LINE).assertExists()
            .assert(androidx.compose.ui.test.hasText("or keep all of Wikipedia: Best 50,000 articles · ", substring = true))
            .assert(androidx.compose.ui.test.hasText(" GB", substring = true))
        compose.onNodeWithTag(KeepTags.CHOICE_PACK).assertDoesNotExist()
        compose.onNodeWithTag(KeepTags.PACK_LINE).performClick()
        compose.waitForIdle()
        assertThat(got).hasSize(1)
        compose.onNodeWithText("Coming to this phone").assertExists()
    }

    private fun publishedCatalog(): app.granger.core.catalog.Catalog {
        var dir: java.io.File? = java.io.File("").absoluteFile
        while (dir != null && !java.io.File(dir, "catalog/catalog.json").isFile) dir = dir.parentFile
        val root = dir ?: error("catalog/catalog.json not found")
        val key = java.util.Base64.getDecoder().decode(java.io.File(root, "catalog/public-key.txt").readText().trim())
        val parsed = app.granger.core.catalog.CatalogParser.parse(
            java.io.File(root, "catalog/catalog.json").readBytes(), java.io.File(root, "catalog/catalog.json.sig").readBytes(), key,
        )
        return (parsed as app.granger.core.catalog.ParseResult.Ok).catalog
    }

    @Test fun aPacksArticleHasNoKeepButton() {
        compose.setContent {
            GrangerTheme { CompositionLocalProvider(LocalMarks provides marks) { KeepButton("wikipedia_en_top_maxi", "Knowth") } }
        }
        compose.onAllNodesWithTag(KeepTags.KEEP).assertCountEquals(0)
    }
}

private fun androidx.compose.ui.Modifier.androidxSize() = this.size(120.dp)
