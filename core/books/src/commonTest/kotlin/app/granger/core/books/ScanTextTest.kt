package app.granger.core.books

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** GRA-128: archive.org's OCR text without its page heads and line-end hyphens, and with everything else as it was. */
class ScanTextTest {
    /** A page's worth of prose with no hyphens and no short lines. */
    private fun prose(page: Int): String = (1..24).joinToString("\n") { line ->
        "Line $line of leaf $page tells of the river and the long road beside it."
    }

    /** Pages [first]..[last] as archive.org writes them, each with the head [head] gives it and [body] for its text. */
    private fun book(first: Int = 10, last: Int = 40, body: (Int) -> String = ::prose, head: (Int) -> String?): String =
        (first..last).joinToString("\n\n\n") { page -> listOfNotNull(head(page), body(page)).joinToString("\n\n") }

    private fun runningHead(page: Int) = if (page % 2 == 0) "$page  THE   RIVER   ROAD." else "THE   RIVER   ROAD.  $page"

    private fun joined(text: String) = ScanText.clean(text)

    // ---- Heads and page numbers ----

    @Test fun runningHeadsWithPageNumbersGo() {
        val text = ScanText.cleaned(book(head = ::runningHead))
        assertFalse(text.text.contains("RIVER"), text.text.take(300))
        assertEquals(31, text.removed.size)
        for (page in 10..40) assertContains(text.text, prose(page))
    }

    @Test fun aHeadAndItsNumberOnLinesOfTheirOwnGo() {
        val text = joined(book { "$it\n\nThe River Road" })
        assertFalse(Regex("(?m)^\\d+$").containsMatchIn(text))
        // The first may be the title itself, so it stays.
        assertEquals(1, Regex("The River Road").findAll(text).count())
    }

    @Test fun loneNumbersAtPageEndsGo() {
        val text = (10..40).joinToString("\n\n\n") { prose(it) + "\n\n" + it }
        val clean = ScanText.cleaned(text)
        assertEquals((10..40).map { "$it" }, clean.removed)
    }

    @Test fun aMisreadHeadGoesWithTheRest() {
        val clean = ScanText.cleaned(book { if (it == 20) "20 THE RIVFR ROAD." else if (it == 23) "THE RIVER ROAD. 2S" else runningHead(it) })
        assertContains(clean.removed, "20 THE RIVFR ROAD.")
        assertContains(clean.removed, "THE RIVER ROAD. 2S")
    }

    @Test fun aPrefacesRomanNumbersGo() {
        val roman = listOf("v", "vi", "vii", "viii", "ix", "x", "xi", "xii", "xiii", "xiv")
        val text = roman.mapIndexed { i, n -> "$n  PREFACE.\n\n" + prose(i) }.joinToString("\n\n\n")
        assertFalse(joined(text).contains("PREFACE"))
    }

    @Test fun chapterHeadingsStay() {
        val clean = ScanText.cleaned(book(body = { if (it % 5 == 0) "CHAPTER ${it / 5}\n\nTHE FORD AT ${"ABCDEFGHI"[it / 5]}\n\n" + prose(it) else prose(it) }, head = ::runningHead))
        assertTrue(clean.removed.all { it.contains("RIVER ROAD") }, clean.removed.toString())
        for (n in 2..8) assertContains(clean.text, "CHAPTER $n\n")
    }

    @Test fun aChapterNumberedLikeItsPageStays() {
        val clean = joined(book(first = 1, last = 30, body = { "CHAPTER $it\n\n" + prose(it) }, head = { null }))
        for (n in 1..30) assertContains(clean, "CHAPTER $n\n")
    }

    @Test fun aChaptersTitleStaysWhereItIsAlsoTheRunningHead() {
        val clean = joined(book { if (it == 10) "THE FORD" else "$it\n\nTHE FORD" })
        assertTrue(clean.startsWith("THE FORD\n\n"))
        assertEquals(1, Regex("THE FORD").findAll(clean).count())
    }

    @Test fun aPoemsSectionNumbersStay() {
        // Sections come one to a page too, but out of step with the numbers in the heads.
        val clean = joined(book(body = { "${it - 7}\n\n" + prose(it) }, head = ::runningHead))
        for (page in 10..40) assertContains(clean, "${page - 7}\n\nLine 1 of leaf $page ")
    }

    @Test fun aRefrainStays() {
        val verse = { page: Int -> (1..4).joinToString("\n\n") { "The boat went out on tide $page\nAnd no one saw it go,\n\nRow, sailors, row!" } }
        val clean = ScanText.cleaned(book(body = verse, head = { null }))
        assertEquals(emptyList(), clean.removed)
    }

    @Test fun listsYearsAndIndexEntriesStay() {
        val kept = listOf("1. Mouth.", "2. Nostrils.", "Beccles, 1779.", "Power, Knowledge is, 24")
        val clean = joined(book(body = { if (it == 24) kept.joinToString("\n\n") + "\n\n" + prose(it) else prose(it) }, head = ::runningHead))
        for (line in kept) assertContains(clean, line)
    }

    @Test fun textWithNoPagesIsUntouched() {
        val text = "A TITLE\n\n\nBy Someone\n\n\n1\n\nIt was a dark night.\n\n\n2\n\nThen it was day.\n"
        assertEquals(text, joined(text))
        assertEquals("", joined(""))
    }

    // ---- Words broken at a line's end ----

    @Test fun aBrokenWordIsJoinedOnItsFirstLine() {
        assertEquals("with great determination,\nhe went on", joined("with great deter-\nmination, he went on"))
        assertEquals("the inhabitants\nof\nthe town", joined("the inhab\u00ac\nitants of\nthe town"))
        assertEquals("a remarkable\nday", joined("a remark-  \nable day"))
    }

    @Test fun aWordBrokenOverAPageIsJoinedPastTheHead() {
        val text = book(body = { if (it == 20) prose(it) + "\nand the inhab-" else if (it == 21) "itants came out\n" + prose(it) else prose(it) }, head = ::runningHead)
        assertContains(joined(text), "and the inhabitants\ncame out\nLine 1 of leaf 21 ")
    }

    @Test fun aCompoundTheBookWritesElsewhereKeepsItsHyphen() {
        assertContains(joined("The drawing-room was cold. They left the drawing-\nroom at once."), "left the drawing-room\nat once.")
        assertContains(joined("An Anglo-Saxon word, and an Anglo-\nSaxon king."), "an Anglo-Saxon\nking.")
    }

    @Test fun compoundsOfTheBooksOwnWordsKeepTheirHyphen() {
        assertContains(joined("The mill stood by the powder store. The powder-\nmill burned."), "The powder-mill\nburned.")
        for (word in listOf("mother-in-|law", "self-|denying", "twenty-|seven", "well-|furnished", "simple-|minded", "a-|shooting")) {
            assertEquals("the " + word.replace("|", "") + "\nthing", joined("the " + word.replace("|", "\n") + " thing"))
        }
    }

    @Test fun aHyphenThatIsNotABrokenWordStays() {
        for (text in listOf("the first- \nand second-class cars", "from 1812-\n1815 he served", "He said -\nand then stopped", "Mr. Smith-\nJones came", "It is certain, quite certain-\nthat he went")) {
            assertEquals(text, joined(text))
        }
    }

    @Test fun aParagraphsEndIsNotJoinedToTheNext() {
        val text = "the end of the para-\n\ngraph here"
        assertEquals(text, joined(text))
    }

    @Test fun verseKeepsItsLines() {
        val text = "O Captain! my Captain! our fearful trip is done,\n  The ship has weather'd every rack,\n    the prize we sought is won,\n\nThe port is near, the bells I hear,\n  the people all exult-\n  ing loud"
        assertEquals(text.replace("exult-\n  ing loud", "exulting\nloud"), joined(text))
    }

    @Test fun aWordBrokenTwiceDoesNotFail() {
        assertEquals("an incomprehen-\nsible thing", joined("an incom-\nprehen-\nsible thing"))
    }
}
