package app.granger.core.archive

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class ArchiveQueryTest {
    @Test fun filteredSearchAddsThePublicDomainClause() = assertThat(ArchiveQuery.build("steam engine", null, filtered = true))
        .isEqualTo("mediatype:texts AND ((title:(steam) OR creator:(steam)) AND (title:(engine) OR creator:(engine))) AND year:[* TO 1930]")

    @Test fun unfilteredShelfHasNoRightsClause() = assertThat(ArchiveQuery.build("", ArchiveShelf.MANUALS, filtered = false))
        .isEqualTo("mediatype:texts AND collection:manuals")

    @Test fun mostDownloadedFilteredIsJustTextsAndRights() = assertThat(ArchiveQuery.build("  ", ArchiveShelf.MOST_DOWNLOADED, filtered = true))
        .isEqualTo("mediatype:texts AND year:[* TO 1930]")

    @Test fun unbalancedQuotesAndParensAreStripped() = assertThat(ArchiveQuery.build("\"steam (engine", null, false))
        .isEqualTo("mediatype:texts AND ((title:(steam) OR creator:(steam)) AND (title:(engine) OR creator:(engine)))")

    @Test fun balancedQuotesSurvive() = assertThat(ArchiveQuery.build("\"steam engine\"", null, false))
        .isEqualTo("mediatype:texts AND ((title:(\"steam engine\") OR creator:(\"steam engine\")))")

    @Test fun parenthesesInsideQuotesCannotEscapeTheGroup() =
        // Counted naively these balance, and would close the group early: `texts AND ("(" x) OR (y ")") AND …`.
        assertThat(ArchiveQuery.build("\"(\" x) OR (y \")\"", null, filtered = true))
            .isEqualTo("mediatype:texts AND ((title:(x) OR creator:(x)) OR (title:(y) OR creator:(y))) AND year:[* TO 1930]")

    @Test fun balancedParenthesesAreRemovedToo() = assertThat(ArchiveQuery.build("steam (engine OR boiler)", null, false))
        .isEqualTo("mediatype:texts AND (((title:(steam) OR creator:(steam)) AND (title:(engine) OR creator:(engine))) OR (title:(boiler) OR creator:(boiler)))")

    @Test fun identifiersAreValidated() {
        assertThat(ArchiveQuery.isValidIdentifier("lbg.vol.xviii.p.1.x_b7i9")).isTrue()
        for (bad in listOf("../x", ".x", "a/b", "a b", "")) assertThat(ArchiveQuery.isValidIdentifier(bad)).isFalse()
    }

    @Test fun filteredMusicUsesTheRollingRange() = assertThat(ArchiveQuery.build("", ArchiveShelf.MUSIC_MOST_DOWNLOADED, true, ArchiveKind.MUSIC, LocalDate.of(2026, 10, 19)))
        .isEqualTo("mediatype:audio AND collection:audio_music AND year:[1860 TO 1925]")

    @Test fun filteredMusicCutoffRollsOverOnJanuaryFirst() {
        assertThat(ArchiveQuery.build("waltz", ArchiveShelf.MUSIC_78, true, ArchiveKind.MUSIC, LocalDate.of(2026, 12, 31)))
            .isEqualTo("mediatype:audio AND collection:audio_music AND ((title:(waltz) OR creator:(waltz))) AND collection:78rpm AND year:[1860 TO 1925]")
        assertThat(ArchiveQuery.build("waltz", ArchiveShelf.MUSIC_78, true, ArchiveKind.MUSIC, LocalDate.of(2027, 1, 1)))
            .isEqualTo("mediatype:audio AND collection:audio_music AND ((title:(waltz) OR creator:(waltz))) AND collection:78rpm AND year:[1860 TO 1926]")
    }

    @Test fun unfilteredMusicHasNoDateClause() = assertThat(ArchiveQuery.build("", ArchiveShelf.MUSIC_CLASSICAL, false, ArchiveKind.MUSIC))
        .isEqualTo("mediatype:audio AND collection:audio_music AND subject:classical")

    // A search with the waiver accepted covers all archive.org audio (Pixel 6: "John Williams" found only 78s, "wicked audiobook"
    // found Plato), matching titles and creators only (every field, ranked by downloads, put AMSCO AP World History first).
    @Test fun spokenWordSearchIsWideAndLeavesLibriVoxOut() = assertThat(ArchiveQuery.build("wicked audiobook", null, false, ArchiveKind.SPOKEN_WORD))
        .isEqualTo(
            "mediatype:audio AND NOT collection:podcasts* AND NOT collection:librivoxaudio AND NOT collection:audio_music" +
                " AND ((title:(wicked) OR creator:(wicked)) AND (title:(audiobook) OR creator:(audiobook)))",
        )

    @Test fun unfilteredMusicSearchIsWide() = assertThat(ArchiveQuery.build("john williams", null, false, ArchiveKind.MUSIC))
        .isEqualTo(
            "mediatype:audio AND NOT collection:podcasts* AND NOT collection:librivoxaudio AND NOT collection:audio_bookspoetry" +
                " AND NOT collection:*audiobooks* AND ((title:(john) OR creator:(john)) AND (title:(williams) OR creator:(williams)))",
        )

    @Test fun filteredMusicSearchStaysCurated() = assertThat(ArchiveQuery.build("holst", null, true, ArchiveKind.MUSIC, LocalDate.of(2026, 10, 19)))
        .isEqualTo("mediatype:audio AND collection:audio_music AND ((title:(holst) OR creator:(holst))) AND year:[1860 TO 1925]")

    // Every word may be in either field: with all of them in one, Darwin's own book was missing.
    @Test fun aTitleAndItsAuthorTogetherFindTheBook() = assertThat(words("origin darwin"))
        .isEqualTo("(title:(origin) OR creator:(origin)) AND (title:(darwin) OR creator:(darwin))")

    @Test fun punctuationArchiveOrgReadsAsSyntaxIsDropped() {
        // archive.org answered each of these with an error, asked as typed inside title:(…).
        assertThat(words("Emma: a novel")).isEqualTo(words("Emma a novel"))
        assertThat(words("rock & roll")).isEqualTo(words("rock roll"))
        assertThat(words("rock - roll")).isEqualTo(words("rock roll"))
        assertThat(words("AC/DC")).isEqualTo(words("AC DC"))
        assertThat(words("emma [1815];")).isEqualTo(words("emma 1815"))
        assertThat(words("what is art?")).isEqualTo(words("what is art"))
        assertThat(words("a\\b^c~d{e}")).isEqualTo(words("a b c d e"))
        assertThat(words("50% `x`")).isEqualTo(words("50 x"))
        assertThat(words("steam-engine")).isEqualTo("(title:(steam-engine) OR creator:(steam-engine))")
        assertThat(words("don't quij*")).isEqualTo("(title:(don’t) OR creator:(don’t)) AND (title:(quij*) OR creator:(quij*))")
    }

    @Test fun operatorsKeepTheirMeaningAndDanglingOnesAreDropped() {
        val steam = "(title:(steam) OR creator:(steam))"
        val engine = "(title:(engine) OR creator:(engine))"
        assertThat(words("steam OR engine")).isEqualTo("$steam OR $engine")
        assertThat(words("steam AND engine")).isEqualTo("$steam AND $engine")
        for (without in listOf("steam NOT engine", "steam AND NOT engine", "steam -engine")) {
            assertThat(words(without)).isEqualTo("$steam AND NOT $engine")
        }
        assertThat(words("steam -\"jane austen\"")).isEqualTo("$steam AND NOT (title:(\"jane austen\") OR creator:(\"jane austen\"))")
        for (dangling in listOf("steam OR", "OR steam", "steam AND NOT", "steam \"\"")) assertThat(words(dangling)).isEqualTo(steam)
    }

    @Test fun wordsComeByRelevanceAndShelvesByDownloads() {
        assertThat(ArchiveQuery.sortFor("steam engine")).isEqualTo(ArchiveSort.RELEVANCE)
        for (wordless in listOf("", "  ", "?!", "\"\"")) {
            assertThat(ArchiveQuery.sortFor(wordless)).isEqualTo(ArchiveSort.DOWNLOADS)
            assertThat(ArchiveQuery.build(wordless, null, false)).isEqualTo("mediatype:texts")
        }
    }

    /** What [text] adds to a texts search, inside its group. */
    private fun words(text: String) = ArchiveQuery.build(text, null, false).removePrefix("mediatype:texts AND (").removeSuffix(")")

    @Test fun aShelfOfAnotherKindIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { ArchiveQuery.build("", ArchiveShelf.MANUALS, true, ArchiveKind.MUSIC) }
        assertThrows(IllegalArgumentException::class.java) { ArchiveQuery.build("", ArchiveShelf.MUSIC_78, false, ArchiveKind.TEXTS) }
    }

    @Test fun filteredSpokenWordIsNeverSearched() {
        assertThat(ArchiveKind.SPOKEN_WORD.datedRecordings).isFalse()
        assertThat(ArchiveKind.MUSIC.datedRecordings).isTrue()
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveQuery.build("", ArchiveShelf.SPOKEN_MOST_DOWNLOADED, true, ArchiveKind.SPOKEN_WORD)
        }
        assertThrows(IllegalArgumentException::class.java) { ArchiveQuery.build("poems", null, true, ArchiveKind.SPOKEN_WORD) }
        assertThat(ArchiveQuery.build("", ArchiveShelf.SPOKEN_DRAMA, false, ArchiveKind.SPOKEN_WORD))
            .isEqualTo("mediatype:audio AND collection:audio_bookspoetry AND NOT collection:librivoxaudio AND subject:(drama OR plays)")
    }

    @Test fun shelvesBelongToTheirKind() {
        assertThat(ArchiveShelf.of(ArchiveKind.MUSIC).first()).isEqualTo(ArchiveShelf.MUSIC_MOST_DOWNLOADED)
        assertThat(ArchiveShelf.first(ArchiveKind.MUSIC)).isEqualTo(ArchiveShelf.MUSIC_MOST_DOWNLOADED)
        assertThat(ArchiveShelf.of(ArchiveKind.TEXTS))
            .containsExactly(ArchiveShelf.MOST_DOWNLOADED, ArchiveShelf.MANUALS, ArchiveShelf.SCIENCE, ArchiveShelf.LITERATURE).inOrder()
        assertThat(ArchiveShelf.of(ArchiveKind.SPOKEN_WORD))
            .containsExactly(ArchiveShelf.SPOKEN_MOST_DOWNLOADED, ArchiveShelf.SPOKEN_POETRY, ArchiveShelf.SPOKEN_DRAMA).inOrder()
        assertThat(ArchiveShelf.first(ArchiveKind.TEXTS)).isEqualTo(ArchiveShelf.MOST_DOWNLOADED)
    }

    @Test fun textsIgnoreTheDate() = assertThat(ArchiveQuery.build("x", null, true, ArchiveKind.TEXTS, LocalDate.of(2099, 1, 1)))
        .isEqualTo("mediatype:texts AND ((title:(x) OR creator:(x))) AND year:[* TO 1930]")

    // Plan L3: the library's languages.
    @Test fun anEnglishLibraryAsksAsBefore() = assertThat(ArchiveQuery.build("steam", ArchiveShelf.SCIENCE, filtered = true, languages = listOf("en")))
        .isEqualTo("mediatype:texts AND ((title:(steam) OR creator:(steam))) AND subject:(science OR engineering OR mechanics OR chemistry OR physics) AND year:[* TO 1930]")

    @Test fun aSpanishLibraryAsksForSpanish() = assertThat(ArchiveQuery.build("quijote", null, filtered = true, languages = listOf("es")))
        .isEqualTo("mediatype:texts AND ((title:(quijote) OR creator:(quijote))) AND language:(spa OR Spanish) AND year:[* TO 1930]")

    @Test fun aBilingualLibraryAsksForBothInItsOrder() {
        assertThat(ArchiveQuery.build("", null, filtered = false, languages = listOf("en", "es")))
            .isEqualTo("mediatype:texts AND language:(eng OR English OR spa OR Spanish)")
        assertThat(ArchiveQuery.languageClause(listOf("es", "en"))).isEqualTo("language:(spa OR Spanish OR eng OR English)")
    }

    @Test fun aSpanishLibrarysShelvesAddSpanishSubjects() {
        assertThat(ArchiveQuery.build("", ArchiveShelf.LITERATURE, filtered = true, languages = listOf("es")))
            .isEqualTo(
                "mediatype:texts AND subject:(fiction OR literature OR poetry OR drama OR literatura OR novela OR cuentos OR poesía OR teatro)" +
                    " AND language:(spa OR Spanish) AND year:[* TO 1930]",
            )
        assertThat(ArchiveShelf.SPOKEN_POETRY.clause(listOf("es"))).isEqualTo("subject:(poetry OR poesía)")
        assertThat(ArchiveShelf.MANUALS.clause(listOf("es"))).isEqualTo("collection:manuals")
    }

    @Test fun musicHasNoLanguageClause() =
        assertThat(ArchiveQuery.languageClause(listOf("es"), ArchiveKind.MUSIC)).isNull()
}
