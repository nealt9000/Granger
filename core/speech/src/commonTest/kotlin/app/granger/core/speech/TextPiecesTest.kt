package app.granger.core.speech

import app.granger.core.speech.TextPieces.Cut
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextPiecesTest {
    private val clause = "the committee, which had met in the old library for some years, considered the river tolls; "
    private val long = "It was agreed that " + clause.repeat(8) + "and no more was said."

    /** Every piece is its own slice of the input, within the cap, and only whitespace lies between them. */
    private fun check(text: String, max: Int = TextPieces.MAX_CHARS, min: Int = TextPieces.MIN_CHARS): List<TextPieces.Piece> {
        val pieces = TextPieces.split(text, max, min)
        var at = 0
        for (p in pieces) {
            assertEquals(text.substring(p.start, p.end), p.text)
            assertTrue(p.text.length in 1..max, "${p.text.length}: ${p.text}")
            assertTrue(text.substring(at, p.start).isBlank(), "lost: ${text.substring(at, p.start)}")
            at = p.end
        }
        assertTrue(text.substring(at).isBlank())
        if (pieces.isNotEmpty()) assertEquals(Cut.END, pieces.last().cut)
        return pieces
    }

    @Test fun aShortSentenceIsLeftWhole() {
        assertEquals(listOf("The boats came in, at noon."), check("The boats came in, at noon.").map { it.text })
        assertEquals(1, check("a".repeat(TextPieces.MAX_CHARS)).size)
        assertEquals(emptyList(), check("   "))
    }

    @Test fun aLongSentenceIsCutAtCommasAndSemicolons() {
        val pieces = check(long)
        assertTrue(pieces.size >= long.length / TextPieces.MAX_CHARS)
        for (p in pieces.dropLast(1)) {
            assertEquals(Cut.CLAUSE, p.cut)
            assertTrue(p.text.last() == ',' || p.text.last() == ';', p.text)
            assertTrue(p.text.length >= TextPieces.MIN_CHARS)
        }
    }

    @Test fun withNoPunctuationItCutsBetweenWords() {
        val text = "the boats came in ".repeat(40).trim()
        val pieces = check(text)
        for (p in pieces.dropLast(1)) assertEquals(Cut.WORD, p.cut)
        assertEquals(text.split(' '), pieces.flatMap { it.text.split(' ') })
    }

    @Test fun numbersAreNeverCut() {
        for (number in listOf("1,000,000", "10 000 000", "3.14159", "10:30", "12 - 15")) {
            for (lead in 0..30) {
                val text = "x".repeat(lead + 1) + " some words of no matter " + "$number people came ".repeat(12)
                val pieces = check(text, max = 60, min = 10)
                assertEquals(12, pieces.sumOf { p -> p.text.windowed(number.length).count { it == number } }, "$number after $lead")
            }
        }
    }

    @Test fun dashesAreClauses() {
        assertEquals("one two three four five—", check("one two three four five—six seven eight nine ten", 30, 5).first().text)
        assertEquals("one two three four five –", check("one two three four five – six seven eight nine ten", 30, 5).first().text)
    }

    @Test fun noScrapIsLeftAtTheEnd() {
        val pieces = check("word ".repeat(39) + "and so, on.")
        assertTrue(pieces.last().text.length >= TextPieces.MIN_CHARS, pieces.last().text)
    }

    @Test fun textWithNoSpacesIsStillCapped() {
        check("a".repeat(950))
        val pieces = check("a".repeat(195) + "1234567890" + "b".repeat(30))
        assertTrue(pieces.any { "1234567890" in it.text })
        for (p in check("😀".repeat(300), max = 201)) assertEquals(0, p.text.length % 2)
    }

    @Test fun joinsDropTheVoicesQuietAndKeepASetRest() {
        val rate = 1000
        // 150 ms of quiet, 100 ms of sound, 150 ms of quiet.
        val piece = FloatArray(400) { if (it in 150 until 250) 0.5f else 0f }
        // The first piece keeps its start; the last keeps its end.
        assertEquals(150 + 100 + 10 + 160, PieceAudio.fit(piece, rate, first = true, cut = Cut.CLAUSE).size)
        assertEquals(10 + 100 + 10 + 10, PieceAudio.fit(piece, rate, first = false, cut = Cut.WORD).size)
        assertEquals(10 + 100 + 150, PieceAudio.fit(piece, rate, first = false, cut = Cut.END).size)
        assertContentEquals(piece, PieceAudio.fit(piece, rate, first = true, cut = Cut.END))
        assertEquals(160, PieceAudio.fit(FloatArray(400), rate, first = false, cut = Cut.CLAUSE).size)
    }
}
