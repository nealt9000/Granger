package app.granger.core.research

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PhraseBonusTest {
    private fun passage(text: String, title: String = "T", heading: String = "") =
        Passage(SourceKind.ARTICLE, "p", title, heading = heading, text = text)

    @Test fun thePairsShareTheBonus() {
        val score = PhraseBonus.scorer("solar panel wiring")
        assertThat(score(passage("Solar panel wiring runs to the inverter."))).isWithin(1e-9).of(0.2)
        assertThat(score(passage("A solar panel makes current."))).isWithin(1e-9).of(0.1)
        assertThat(score(passage("The panel is solar; its wiring is copper."))).isEqualTo(0.0)
    }

    @Test fun aTitleOrAHeadingCountsAndTheyDontRunTogether() {
        val score = PhraseBonus.scorer("solar panel")
        assertThat(score(passage("It makes current.", title = "Solar panel"))).isWithin(1e-9).of(0.2)
        assertThat(score(passage("It makes current.", heading = "Solar-panel care"))).isWithin(1e-9).of(0.2)
        assertThat(score(passage("Panel made of silicon.", title = "Solar"))).isEqualTo(0.0)
    }

    @Test fun spacesAndHyphensAreOneSeparator() {
        val score = PhraseBonus.scorer("solar panel")
        for (text in listOf("solar-panel", "solar  panel", "solar\u00a0panel", "Solar - Panel")) {
            assertThat(score(passage("A $text here."))).isWithin(1e-9).of(0.2)
        }
        assertThat(score(passage("Solar panels."))).isEqualTo(0.0)
    }

    @Test fun smallWordsMakeNoPair() {
        assertThat(PhraseBonus.scorer("speed of light")(passage("The speed of light."))).isEqualTo(0.0)
        assertThat(PhraseBonus.scorer("light")(passage("Light."))).isEqualTo(0.0)
    }

    @Test fun aSpanishQuestionMeetsAccentsFolded() {
        val score = PhraseBonus.scorer("energia solar", listOf(ResearchLanguage.ES))
        assertThat(score(passage("La energía solar llega del Sol."))).isWithin(1e-9).of(0.2)
    }
}
