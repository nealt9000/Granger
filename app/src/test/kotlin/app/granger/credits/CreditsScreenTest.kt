package app.granger.credits

import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Sources and licences opens short (GRA-227): closed groups, and every attribution still there once opened. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CreditsScreenTest {
    @get:Rule val compose = createComposeRule()

    private val groups = listOf(
        CreditGroup(
            CreditSection.VOICES,
            listOf(CreditItem("v", "Amy", "Hugging Face (rhasspy)", "Voice by Amy", "CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/")),
        ),
    )
    private val details = listOf("From Hugging Face (rhasspy)", "Voice by Amy", "Licence: CC BY 4.0", "Read the licence")

    @Test fun aGroupAndThenAnItemOpenAndClose() {
        compose.setContent { CreditsScreen(groups, onBack = {}) }
        compose.onNodeWithText("Amy").assertDoesNotExist()
        compose.onNodeWithTag(CreditsTags.SOFTWARE).assertExists()

        compose.onNodeWithText("Voices").performClick()
        details.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText("Amy").performClick()
        details.forEach { compose.onNodeWithText(it).assertExists() }

        compose.onNodeWithText("Voices").performClick()
        compose.onNodeWithText("Amy").assertDoesNotExist()
    }

    @Test fun whatIsOpenSurvivesBeingRestored() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { CreditsScreen(groups, onBack = {}) }
        compose.onNodeWithText("Voices").performClick()
        compose.onNodeWithText("Amy").performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Voice by Amy").assertExists()
    }
}
