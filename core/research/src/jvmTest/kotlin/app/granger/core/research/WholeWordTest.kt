package app.granger.core.research

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.random.Random

/** Plan I8 G4: [WholeWord] gives the JVM regex's answers, which Android's scores were tuned on, for every input tried. */
class WholeWordTest {
    private fun regex(word: String) =
        Regex("(?<![\\p{L}\\p{N}])${Regex.escape(word)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)

    private fun assertSame(word: String, text: String) {
        val expected = regex(word).containsMatchIn(text)
        assertThat(WholeWord(word).containsMatchIn(text) to "\"$word\" in \"$text\"").isEqualTo(expected to "\"$word\" in \"$text\"")
    }

    @Test fun plainCases() {
        assertThat(WholeWord("cat").containsMatchIn("The Cat sat.")).isTrue()
        assertThat(WholeWord("cat").containsMatchIn("concatenate")).isFalse()
        assertThat(WholeWord("cat").containsMatchIn("cat2")).isFalse()
        assertThat(WholeWord("cat").containsMatchIn("2cat, cat")).isTrue()
        assertThat(WholeWord("bogota").containsMatchIn("BOGOTA!")).isTrue()
        assertThat(WholeWord("año").containsMatchIn("el AÑO pasado")).isTrue()
        assertThat(WholeWord("o'brien").containsMatchIn("Mr O'Brien")).isTrue()
    }

    /** Every BMP character before and after a word: the boundaries are exactly `[\p{L}\p{N}]`. */
    @Test fun everyCharacterAsABoundary() {
        for (code in 0..0xFFFF) {
            val c = code.toChar()
            assertSame("cat", "${c}cat")
            assertSame("cat", "cat$c")
            assertSame("ab", "x${c}ab${c}y")
        }
    }

    /** Every BMP character as a one-letter word, against its case relatives, and inside a longer word. */
    @Test fun everyCharacterCaseFolds() {
        for (code in 0..0xFFFF) {
            val c = code.toChar()
            val relatives = setOf(c, c.uppercaseChar(), c.lowercaseChar(), c.titlecaseChar(), WholeWord.fold(c), c.uppercaseChar().lowercaseChar().uppercaseChar())
            for (r in relatives) {
                assertSame("$c", " $r ")
                assertSame("a${c}b", " a${r}b ")
                assertSame("$c", "$r")
            }
        }
    }

    /** Known oddities: Turkish i's, the Kelvin sign, the long s, sharp s, Greek sigmas, ligatures, supplementary letters. */
    @Test fun oddCharacters() {
        val words = listOf("i", "ı", "İ", "k", "K", "s", "ſ", "ß", "ẞ", "ss", "σ", "ς", "Σ", "ﬁ", "fi", "ǅ", "ǆ", "Ǆ", "𝐀", "a𐐀")
        val texts = listOf("i", "I", "ı", "İ", "K", "k", "K", "ſ", "S", "ß", "ẞ", "SS", "Σ", "σ", "ς", "ﬁ", "FI", "ǅ", "Ǆ",
            "𝐀", "𝐀k", "k𝐀", "k𐐨", "a𐐨", "\uD801", "k\uDC00", "😀k😀")
        for (w in words) for (t in texts) {
            assertSame(w, t)
            assertSame(w, " $t ")
            assertSame(w, "x$t")
        }
    }

    /** Random words and texts from a mixed alphabet, regex characters and surrogates included. */
    @Test fun randomTexts() {
        val alphabet = "abcAB iIıİkKKſsSßẞσςΣéÉèñÑ0123²½Ⅻ'’-.,!?()[]{}*+\\^\$|\t\n ǅ" +
            "𝐀😀𐐀𐐨́ͅ"
        val random = Random(8)
        repeat(30_000) {
            val word = String(CharArray(1 + random.nextInt(4)) { alphabet[random.nextInt(alphabet.length)] })
            val text = String(CharArray(random.nextInt(24)) { alphabet[random.nextInt(alphabet.length)] })
            assertSame(word, text)
            assertSame(word, text + word + text.reversed())
        }
    }
}
