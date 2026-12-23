package app.granger.library

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the dialog says while a book of an online pack is fetched. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpeningTextTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun beforeTheFirstBytesOnlyTheSizeShows() {
        val texts = mutableListOf<String?>()
        compose.setContent {
            texts.clear()
            for ((done, total) in listOf(0L to 1_000L, 500L to 1_000L, 500L to 0L, 0L to 0L)) {
                texts += openingText(Opening("k", "Knots", done, total, thenKeep = false))
            }
        }
        compose.waitForIdle()
        assertThat(texts).containsExactly(app.granger.formatBytes(1_000), "500 B of ${app.granger.formatBytes(1_000)}", "500 B", null).inOrder()
    }
}
