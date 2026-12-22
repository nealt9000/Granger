package app.granger.core.library

import app.granger.core.research.ResearchLanguage
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class BookNamesTest {
    private fun book(id: String, title: String, author: String) = Book(
        id = id, origin = BookOrigin.GRANGER, sourceRef = id, filePath = "/$id.epub", title = title, author = author, translator = "",
        date = "", language = "en", subjects = "", description = "", coverPath = null, sizeBytes = 1, status = PackStatus.OK, indexedAt = null, addedAt = 0,
    )

    private val shelf = listOf(
        book("zenda", "The Prisoner of Zenda", "Anthony Hope"),
        book("jekyll", "The Strange Case of Dr. Jekyll and Mr. Hyde", "Robert Louis Stevenson"),
        book("nature", "Nature", "Ralph Waldo Emerson"),
        book("dracula", "Dracula", "Bram Stoker"),
        book("wealth", "The Wealth of Nations", "Adam Smith"),
        book("oliver", "Oliver Twist", "Charles Dickens"),
        book("cities", "A Tale of Two Cities", "Charles Dickens"),
        book("meta", "Metamorphoses, Books VIII-XV", "Ovid"),
        book("gita", "The Bhagavad Gita (The Song Celestial)", "Unknown"),
        book("poems", "Complete Works", "Various"),
    )

    private suspend fun named(query: String, rare: Set<String> = setOf("jekyll", "dracula", "dickens", "ovid", "bhagavad", "zenda", "metamorphoses", "unknown", "various")) =
        BookNames.named(query, shelf, listOf(ResearchLanguage.EN), setOf("complete", "works", "books")) { word, _ -> word in rare }

    @Test fun aTitleNamesItsBook() = runTest {
        assertThat(named("why does he pose as king in the prisoner of zenda", rare = emptySet())).containsExactly("zenda")
        assertThat(named("what does Dracula fear")).containsExactly("dracula")
        assertThat(named("which part of ovid\u2019s metamorphoses argues for vegetarianism")).containsExactly("meta")
    }

    @Test fun aRareWordOfATitleNamesItsBook() = runTest {
        assertThat(named("where does jekyll talk about a split personality")).containsExactly("jekyll")
        assertThat(named("who is arjuna's charioteer in the gita")).containsExactly("gita")
    }

    @Test fun anAuthorNamesTheirBooks() = runTest {
        assertThat(named("where does adam smith say markets regulate themselves")).containsExactly("wealth")
        assertThat(named("what does dickens say about workhouses")).containsExactly("oliver", "cities")
        assertThat(named("did a smith make horseshoes")).isEmpty()
    }

    @Test fun commonWordsNameNothing() = runTest {
        assertThat(named("what is the nature of light")).isEmpty()
        assertThat(named("the wealth of a king")).isEmpty()
        assertThat(named("who is the unknown soldier in various works")).isEmpty()
        assertThat(named("")).isEmpty()
    }

    @Test fun rarityIsJudgedOutsideTheBooksThatHoldTheWord() = runTest {
        val asked = HashMap<String, Set<String>>()
        BookNames.named("dickens on dracula", shelf, listOf(ResearchLanguage.EN), emptySet()) { word, except -> asked[word] = except; true }
        assertThat(asked).containsExactly("dickens", setOf("oliver", "cities"), "dracula", setOf("dracula"))
    }
}
