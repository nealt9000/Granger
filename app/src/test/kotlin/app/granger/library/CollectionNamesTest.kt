package app.granger.library

import app.granger.resolve
import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import app.granger.core.library.CollectionRow
import app.granger.core.library.MediaType
import app.granger.core.library.Shelf
import app.granger.core.library.ShelfCollection
import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The app-made collections' names in the app's language (Plan L3 Task 8). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CollectionNamesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun collection(name: String, key: String?, userCreated: Boolean = false) = ShelfCollection("c:$key", name, "literature", userCreated, key)
    private fun ShelfCollection.shown() = shownName().resolve(context)

    @Test fun inEnglishTheNamesAreAsStored() {
        assertThat(collection("My books", "my-books").shown()).isEqualTo("My books")
        assertThat(collection("Granger Classics", "granger-classics").shown()).isEqualTo("Granger Classics")
    }

    @Config(qualifiers = "es")
    @Test fun inSpanishTheDefaultNamesAreTheAppsOwn() {
        assertThat(collection("My books", "my-books").shown()).isEqualTo("Mis libros")
        assertThat(collection("Other", "other").shown()).isEqualTo("Otros")
        assertThat(ShelfCollection("c:music:on-this-phone", "On this phone", "music", false, "music:on-this-phone").shown()).isEqualTo("En este teléfono")
        // Names, not words: as stored.
        assertThat(collection("Granger Classics", "granger-classics").shown()).isEqualTo("Granger Classics")
        assertThat(collection("Clásicos Granger", "clasicos-granger").shown()).isEqualTo("Clásicos Granger")
        assertThat(collection("Archive.org", "archive-org").shown()).isEqualTo("Archive.org")
        // Renamed, or the user's own: as the user wrote it.
        assertThat(collection("Mis cosas", "my-books").shown()).isEqualTo("Mis cosas")
        assertThat(collection("My books", null, userCreated = true).shown()).isEqualTo("My books")
    }

    private fun type(id: String, name: String, builtIn: Boolean = true) = MediaType(id, name, builtIn, 0)
    private val builtIns = listOf(
        type("literature", "Literature"), type("audiobooks", "Audiobooks"), type("music", "Music"), type("video", "Video"), type("maps", "Maps"),
    )

    @Test fun inEnglishTheBuiltInTypesAreAsStored() {
        assertThat(builtIns.map { it.shownName().resolve(context) }).isEqualTo(builtIns.map { it.name })
    }

    @Config(qualifiers = "es")
    @Test fun inSpanishTheBuiltInTypesAreTheAppsOwnAndTheUsersAreTheirs() {
        assertThat(builtIns.map { it.shownName().resolve(context) }).containsExactly("Literatura", "Audiolibros", "Música", "Video", "Mapas").inOrder()
        assertThat(type("u-1", "Music", builtIn = false).shownName().resolve(context)).isEqualTo("Music")
    }

    /** Saved in English, then the app's language changes: the same stored shelves, in the new language everywhere. */
    @Test fun shelvesSavedInEnglishFollowTheAppsLanguage() {
        val mine = collection("My books", "my-books")
        val named = ShelfCollection("c:u", "Music", "literature", true, null)
        val shelves = listOf(Shelf(type("literature", "Literature"), listOf(CollectionRow(mine, emptyList()), CollectionRow(named, emptyList()))))
        val choices = moveChoices(shelves, currentCollectionId = null, allowNewMediaType = false)
        fun names(c: Context) = choices.mapNotNull {
            when (it) {
                is MoveChoice.Header -> it.name
                is MoveChoice.Existing -> it.name
                else -> null
            }?.resolve(c)
        }
        assertThat(names(context)).containsExactly("Literature", "My books", "Music").inOrder()
        val spanish = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale("es")) })
        assertThat(names(spanish)).containsExactly("Literatura", "Mis libros", "Music").inOrder()
    }
}
