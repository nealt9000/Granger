package app.granger.search

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.granger.FakeReadingSessions
import app.granger.MainDispatcherRule
import app.granger.core.library.BookHit
import app.granger.core.library.LibrarySearch
import app.granger.core.library.SearchHit
import app.granger.core.library.TitleResults
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Plan GX, G23: little found in what's kept, Search names the packs that would answer, with their size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
class SearchPointersTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val compose = createComposeRule()

    private fun searchOf(titles: Int) = object : LibrarySearch {
        override suspend fun titles(query: String) = TitleResults(List(titles) { SearchHit("p", "Pack", "A$it", "A$it") })
        override suspend fun fullText(query: String) = emptyList<SearchHit>()
        override suspend fun books(query: String) = emptyList<BookHit>()
    }

    private val wikimed = app.granger.packEntry("wikipedia_en_medicine_nopic", size = 1_047_708_415)
    private val pointer = PackPointer("wikipedia_en_medicine", wikimed, "WikiMed", 1_047_708_415, "https://library.kiwix.org/content/wikipedia_en_medicine_nopic_2026-10/", PointerWhy.MEDICAL)

    private class Source(val found: List<PackPointer>) : PackPointerSource {
        val asked = mutableListOf<Pair<String, String?>>()
        val dismissed = mutableListOf<String>()
        val kept = mutableListOf<String>()
        override suspend fun pointers(query: String, topOnline: SearchHit?): List<PackPointer> { asked += query to topOnline?.title; return found }
        override fun dismiss(pointer: PackPointer) { dismissed += pointer.key }
        override suspend fun keep(pointer: PackPointer) { kept += pointer.entry.id }
    }

    @Test fun littleKeptAsksForPointersWithTheTopOnlineHit() = runTest(main.dispatcher) {
        val source = Source(listOf(pointer))
        val online = OnlineSearch { listOf(SearchHit("wikipedia_en_online", "Wikipedia", "Asthma", "Asthma")) to emptyList() }
        val vm = SearchViewModel(searchOf(1), FakeReadingSessions(), "asthma", matching = main.dispatcher, online = online, pointerSource = source)
        testScheduler.advanceUntilIdle()
        assertThat(source.asked).containsExactly("asthma" to "Asthma")
        assertThat(vm.state.value.pointers).containsExactly(pointer)
    }

    @Test fun enoughKeptNamesNone() = runTest(main.dispatcher) {
        val source = Source(listOf(pointer))
        val vm = SearchViewModel(searchOf(3), FakeReadingSessions(), "moon", matching = main.dispatcher, pointerSource = source)
        testScheduler.advanceUntilIdle()
        assertThat(source.asked).isEmpty()
        assertThat(vm.state.value.pointers).isEmpty()
    }

    @Test fun dismissAndKeepAreRememberedAndTheRowGoes() = runTest(main.dispatcher) {
        val other = pointer.copy(key = "wikipedia_en", title = "Wikipedia: Best 50,000 articles", why = PointerWhy.WIKIPEDIA)
        val source = Source(listOf(pointer, other))
        val vm = SearchViewModel(searchOf(0), FakeReadingSessions(), "asthma", matching = main.dispatcher, pointerSource = source)
        testScheduler.advanceUntilIdle()
        vm.dismissPointer(other)
        vm.keepPointer(pointer)
        testScheduler.advanceUntilIdle()
        assertThat(source.dismissed).containsExactly("wikipedia_en")
        assertThat(source.kept).containsExactly(wikimed.id)
        assertThat(vm.state.value.pointers).isEmpty()
    }

    @Test fun aPointerRowShowsItsSizeReadOnlineKeepAndDismiss() {
        val calls = mutableListOf<String>()
        compose.setContent { LazyColumn { packPointers(listOf(pointer), { calls += "keep:${it.key}" }, { calls += "dismiss:${it.key}" }) } }
        compose.onNodeWithText("These packs would answer this").assertIsDisplayed()
        compose.onNodeWithText("WikiMed").assertIsDisplayed()
        compose.onNodeWithText("Read online").assertIsDisplayed()
        compose.onNodeWithText("Keep · 1.0 GB").performClick()
        compose.onNodeWithContentDescription("Don't suggest WikiMed again").performClick()
        assertThat(calls).containsExactly("keep:wikipedia_en_medicine", "dismiss:wikipedia_en_medicine").inOrder()
    }
}
