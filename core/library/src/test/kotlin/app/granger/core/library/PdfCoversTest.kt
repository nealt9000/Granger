package app.granger.core.library

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Which page a PDF's cover is taken from. The rendering itself is the platform's, so it's checked on a phone. */
class PdfCoversTest {
    private val width = 200
    private val height = 300

    private fun grey(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    /** A page of [paper]'s tone, with [ink] where [marked] says. */
    private fun page(paper: (Int) -> Int = { 255 }, ink: Int = 20, marked: (x: Int, y: Int) -> Boolean = { _, _ -> false }) =
        IntArray(width * height) { i -> grey(if (marked(i % width, i / width)) ink else paper(i)) }

    @Test fun anEmptyPageIsBlankAndABareTitlePageIsnt() {
        assertThat(isBlankPage(page(), width)).isTrue()
        // A line of small type: half a percent of the page.
        assertThat(isBlankPage(page { x, y -> y in 100..104 && x in 60..139 && x % 2 == 0 }, width)).isFalse()
    }

    @Test fun aScansGrainAndDarkEdgesDontCountAsMarks() {
        val grain: (Int) -> Int = { 205 + it * 7 % 23 }
        assertThat(isBlankPage(page(grain) { x, y -> x < 12 || y > 285 }, width)).isTrue()
        assertThat(isBlankPage(page(grain) { x, y -> y in 100..110 && x in 60..140 }, width)).isFalse()
    }

    @Test fun whiteWordsOnADarkCoverAreMarks() {
        assertThat(isBlankPage(page({ 30 }, ink = 250) { x, y -> y in 100..110 && x in 60..140 }, width)).isFalse()
    }

    /** The page picked from [pages], where "" is blank and null won't render, with what was dropped on the way. */
    private fun pick(vararg pages: String?): Pair<String?, List<String>> {
        val dropped = mutableListOf<String>()
        val picked = coverPage(pages.size, render = { i -> pages[i]?.let { "$i$it" } ?: error("won't render") }, isBlank = { it.length == 1 }, drop = { dropped += it })
        return picked to dropped
    }

    @Test fun theCoverIsTheFirstPageThatIsntBlank() {
        assertThat(pick("cover", "title")).isEqualTo("0cover" to emptyList<String>())
        assertThat(pick("", "", "title", "text")).isEqualTo("2title" to listOf("1", "0"))
    }

    @Test fun withNothingInTheFirstPagesTheCoverIsPageOne() {
        assertThat(pick("", "", "")).isEqualTo("0" to listOf("1", "2"))
        assertThat(pick("", "", "", "", "", "text").first).isEqualTo("0")
        assertThat(pick("", null, "text").first).isEqualTo("0")
        assertThat(pick().first).isNull()
    }
}
