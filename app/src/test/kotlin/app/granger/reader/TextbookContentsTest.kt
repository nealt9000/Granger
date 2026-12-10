package app.granger.reader

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.granger.FakeLibrary
import app.granger.FakeReadingSessions
import app.granger.FakeZimArchive
import app.granger.core.library.ReadingTab
import app.granger.core.library.TextbookContents
import app.granger.core.library.TextbookContentsRow
import app.granger.core.zim.ZimResolver
import app.granger.core.zim.ZimUrls
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Plan LB3 round 2 (Neal's Pixel, 2026-12-10): on a textbook's page the reader's Contents showed nothing, or only the
 * page open (its own headings). It lists the book: chapters and sections, ✓ on read ones, the page open marked, and a
 * tap opens that page in the reader.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TextbookContentsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun row(id: String, title: String, depth: Int, read: Boolean = false, current: Boolean = false) =
        TextbookContentsRow(id, "index/page_$id", title, depth, read, current)

    private val algebra = TextbookContents(
        "book:kiwix:libretexts.org_en_test/Bookshelves/Mathematics/Algebra", "Algebra", 1,
        listOf(
            row("13", "1: Real Numbers", 0), row("14", "1.1: Integers", 1, read = true), row("15", "1.2: Fractions", 1, current = true),
            row("16", "1.2.1: Mixed numbers", 2), row("17", "2: Equations", 0), row("18", "2.1: Linear equations", 1),
        ),
    )
    private val page = "<html><head><title>Algebra · 1.2: Fractions</title></head><body><h1>1.2: Fractions</h1><h2>Parts</h2><p>A part.</p></body></html>"
    private val archive = FakeZimArchive("p", setOf("index"), contents = mapOf("index/page_15" to page, "index/page_14" to page, "Owl" to "<html><body><h2>Hoot</h2><p>Hoo.</p></body></html>"))
    private val library = FakeLibrary().apply {
        archives["p"] = archive
        textbooks["p" to "index/page_15"] = algebra
    }
    private val sessions = FakeReadingSessions().apply { tabs.value = listOf(ReadingTab(1, "p", "index/page_15", "Algebra · 1.2: Fractions", 1L, onRail = true)) }
    private val viewModel = ReaderViewModel(1, library, sessions, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)

    @Test fun onATextbookPageContentsReadsTheBookNotThePagesHeadings() {
        runBlocking { viewModel.onPageShown(ZimUrls.forEntry("p", "index/page_15"), "Algebra · 1.2: Fractions") }
        viewModel.open(ReaderViewModel.Panel.CONTENTS)
        assertThat(viewModel.state.value.book).isEqualTo(algebra)
        assertThat(viewModel.state.value.contents).isNull()
        // Another page forgets it; a page outside the books has its sections as before.
        runBlocking { viewModel.onPageShown(ZimUrls.forEntry("p", "Owl"), "Owl") }
        assertThat(viewModel.state.value.book).isNull()
        viewModel.open(ReaderViewModel.Panel.CONTENTS)
        assertThat(viewModel.state.value.book).isNull()
        assertThat(viewModel.state.value.contents!!.map { it.title }).containsExactly("Hoot")
    }

    @Test fun theSheetMarksReadAndCurrentPagesAndATapOpensThePageInTheReader() {
        compose.setContent {
            ReaderScreen(viewModel = viewModel, resolver = ZimResolver({ library.archives[it] }), onChromeVisibleChange = {}, onSearchText = {}, onBack = {})
        }
        compose.waitForIdle()
        runBlocking { viewModel.onPageShown(ZimUrls.forEntry("p", "index/page_15"), "Algebra · 1.2: Fractions") }
        compose.onNodeWithContentDescription("Contents").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(TEXTBOOK_CONTENTS).assertExists()
        compose.onNodeWithText("Algebra").assertExists()
        compose.onNodeWithText("1 of 6 pages read").assertExists()
        compose.onNodeWithText("2.1: Linear equations").assertExists()
        compose.onNodeWithText("Parts").assertDoesNotExist()   // the page's own headings aren't listed
        compose.onNodeWithTag(TEXTBOOK_ROW + "15").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Current page"))
        compose.onNodeWithTag(TEXTBOOK_ROW + "14").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Already read"))
        compose.onNodeWithTag(TEXTBOOK_ROW + "14").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(TEXTBOOK_CONTENTS).assertDoesNotExist()
        val web = compose.activity.window.decorView.findWebView()!!
        assertThat(shadowOf(web).lastLoadedUrl).isEqualTo(ZimUrls.forEntry("p", "index/page_14"))
    }

    @Config(qualifiers = "es")
    @Test fun spanishWordsInTheSheet() {
        compose.setContent { TextbookContentsPanel(algebra, onOpen = {}, onDismiss = {}) }
        compose.onNodeWithText("1 de 6 páginas leídas").assertExists()
        compose.onNodeWithTag(TEXTBOOK_ROW + "15").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Página actual"))
    }

    private fun View.findWebView(): ReaderWebView? {
        if (this is ReaderWebView) return this
        if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).findWebView()?.let { return it }
        return null
    }
}
