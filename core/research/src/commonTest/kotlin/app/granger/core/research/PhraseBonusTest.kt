package app.granger.core.research

import kotlin.test.Test
import kotlin.test.assertEquals

class PhraseBonusTest {
    private fun passage(text: String, title: String = "T", heading: String = "") =
        Passage(SourceKind.ARTICLE, "p", title, heading = heading, text = text)

    @Test fun thePairsShareTheBonus() {
        val score = PhraseBonus.scorer("solar panel wiring")
        assertEquals(0.2, score(passage("Solar panel wiring runs to the inverter.")), 1e-9)
        assertEquals(0.1, score(passage("A solar panel makes current.")), 1e-9)
        assertEquals(0.0, score(passage("The panel is solar; its wiring is copper.")))
    }

    @Test fun aTitleOrAHeadingCountsAndTheyDontRunTogether() {
        val score = PhraseBonus.scorer("solar panel")
        assertEquals(0.2, score(passage("It makes current.", title = "Solar panel")), 1e-9)
        assertEquals(0.2, score(passage("It makes current.", heading = "Solar-panel care")), 1e-9)
        assertEquals(0.0, score(passage("Panel made of silicon.", title = "Solar")))
    }

    @Test fun spacesAndHyphensAreOneSeparator() {
        val score = PhraseBonus.scorer("solar panel")
        for (text in listOf("solar-panel", "solar  panel", "solar\u00a0panel", "Solar - Panel")) {
            assertEquals(0.2, score(passage("A $text here.")), 1e-9)
        }
        assertEquals(0.0, score(passage("Solar panels.")))
    }

    @Test fun smallWordsMakeNoPair() {
        assertEquals(0.0, PhraseBonus.scorer("speed of light")(passage("The speed of light.")))
        assertEquals(0.0, PhraseBonus.scorer("light")(passage("Light.")))
    }

    @Test fun aSpanishQuestionMeetsAccentsFolded() {
        val score = PhraseBonus.scorer("energia solar", listOf(ResearchLanguage.ES))
        assertEquals(0.2, score(passage("La energía solar llega del Sol.")), 1e-9)
    }
}
