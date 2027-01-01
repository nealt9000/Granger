package app.granger.online

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h1600dp")
class RoomKeepSheetTest {
    @get:Rule val compose = createComposeRule()

    /** GRA-241: with the best-known all on the phone the sheet says so, rather than only offering packs. */
    @Test fun aSheetWithNoArticlesLeftSaysTheyreOnThePhone() {
        val source = object : RoomKeepSource {
            override suspend fun offer(subjectId: String, facetId: String?) =
                RoomOffer(emptyList(), 0, PackOffer("p", "A pack", 1_000), onPhone = 60)
            override fun keep(roomKey: String, name: String, articles: List<Pair<String, String>>) = Unit
            override fun cancel(roomKey: String) = Unit
            override fun getPack(id: String) = Unit
            override fun progress(roomKey: String) = flowOf<KeepProgress?>(null)
        }
        compose.setContent { CompositionLocalProvider(LocalRoomKeep provides source) { KeepRoomRow("history", "ancient", "Ancient") } }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag(RoomKeepTags.KEEP).assertExists() }.isSuccess }
        compose.onNodeWithTag(RoomKeepTags.KEEP).performClick()
        compose.onNodeWithText("The 60 best-known articles here are already on this phone.").assertExists()
        compose.onNodeWithTag(RoomKeepTags.ARTICLES).assertDoesNotExist()
    }
}
