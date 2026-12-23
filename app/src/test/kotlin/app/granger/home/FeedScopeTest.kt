package app.granger.home

import app.granger.UiText
import app.granger.catalogOf
import app.granger.core.library.AlbumSummary
import app.granger.core.library.CollectionRow
import app.granger.core.library.MediaType
import app.granger.core.library.PackStatus
import app.granger.core.library.Shelf
import app.granger.core.library.ShelfCollection
import app.granger.pack
import app.granger.packEntry
import app.granger.resolve
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FeedScopeTest {
    private val wikipedia = pack("u1", "Wikipedia").copy(name = "wikipedia_en_all")
    private val wikiquote = pack("u2", "Wikiquote").copy(name = "wikiquote_en_all")
    private val ifixit = pack("u3", "iFixit").copy(name = "ifixit_en_all")
    private val missing = pack("u4", "Gone", status = PackStatus.MISSING).copy(name = "wikivoyage_en_all")
    private val classics = ShelfCollection("c:granger-classics", "Granger Classics", "literature", userCreated = false, defaultKey = "granger-classics")
    private val shelf = Shelf(
        MediaType("literature", "Literature", builtIn = true, sortOrder = 0),
        listOf(CollectionRow(classics, packs = emptyList(), books = listOf(app.granger.book("book:granger:1", "Hamlet")))),
    )
    private val album = AlbumSummary("album:Blue", "Blue", "Joni", "1971", "", 10, 60_000, null, PackStatus.OK)

    private fun snapshot(catalog: app.granger.core.catalog.Catalog? = null) =
        LibrarySnapshot(listOf(wikipedia, wikiquote, ifixit, missing), shelf.allCollections.flatMap { it.books }, listOf(shelf), listOf(album), emptyList(), catalog)

    @Test fun parsesTheGrammarAndRoundTrips() {
        val scopes = listOf("library", "pack:wikipedia_en_all", "family:wikiquote", "collection:c:granger-classics", "music", "audiobooks")
        for (text in scopes) assertThat(FeedScope.parse(text)?.text).isEqualTo(text)
        assertThat(FeedScope.parse("pack:")).isNull()
        assertThat(FeedScope.parse("digest:research")).isNull()
        assertThat(FeedScope.parse("")).isNull()
    }

    @Test fun aPackByNameAndAFamilyByPrefixWhenTheCatalogIsNotThere() {
        assertThat(FeedScope.parse("pack:ifixit_en_all")!!.resolve(snapshot())!!.packs).containsExactly(ifixit)
        assertThat(FeedScope.parse("family:wikiquote")!!.resolve(snapshot())!!.name).isEqualTo(UiText.Raw("Wikiquote"))
        assertThat(FeedScope.parse("family:wikivoyage")!!.resolve(snapshot())).isNull() // Only whole packs count.
        assertThat(FeedScope.parse("family:gutenberg")!!.resolve(snapshot())).isNull()
    }

    @Test fun theCatalogsFamilyWinsOverThePrefix() {
        val catalog = catalogOf(packs = listOf(packEntry("ifixit_en_all", zimName = "ifixit_en_all").copy(family = "repair")))
        assertThat(familyOf(ifixit, catalog)).isEqualTo("repair")
        assertThat(familyOf(wikipedia, catalog)).isEqualTo("wikipedia")
        assertThat(FeedScope.Family("repair").resolve(snapshot(catalog))!!.packs).containsExactly(ifixit)
    }

    @Test fun collectionsMusicAndTheLibraryResolveToTheirItems() {
        val classics = FeedScope.parse("collection:c:granger-classics")!!.resolve(snapshot())!!
        assertThat(classics.name).isEqualTo(UiText.Raw("Granger Classics"))
        assertThat(classics.books.map { it.title }).containsExactly("Hamlet")
        assertThat(FeedScope.parse("collection:c:nope")!!.resolve(snapshot())).isNull()
        assertThat(FeedScope.Music.resolve(snapshot())!!.albums).containsExactly(album)
        assertThat(FeedScope.Audiobooks.resolve(snapshot())).isNull()
        val library = FeedScope.Library.resolve(snapshot())!!
        assertThat(library.packs).containsExactly(wikipedia, wikiquote, ifixit)
        assertThat(library.books).hasSize(1)
    }

    /** GRA-037: Public Domain Recipes was listed twice, as the pack and as the collection made for it alone. */
    @Test fun aPacksOwnCollectionIsNotOfferedBesideThePack() {
        val recipes = pack("u5", "Public Domain Recipes").copy(name = "publicdomainrecipes.com_en_all")
        fun filed(vararg packs: app.granger.core.library.Pack) = LibrarySnapshot(
            listOf(recipes, ifixit), emptyList(),
            listOf(shelf.copy(collections = listOf(CollectionRow(classics.copy(id = "c:r", name = recipes.title, defaultKey = "pack:${recipes.name}"), packs.toList())))),
            emptyList(), emptyList(), null,
        )
        fun offered(snap: LibrarySnapshot) = HomeFeedsModel.scopeChoices(snap).drop(1).map { it.scope to it.label }
        val alone = listOf(FeedScope.Pack("ifixit_en_all") to UiText.Raw("iFixit"), FeedScope.Pack(recipes.name) to UiText.Raw("Public Domain Recipes"))
        assertThat(offered(filed(recipes))).containsExactlyElementsIn(alone).inOrder()
        // With another pack put in, it draws from both: offered, and told apart by its shelf.
        assertThat(offered(filed(recipes, ifixit))).containsExactlyElementsIn(
            alone + (FeedScope.Collection("c:r") to UiText.Res("library_dotted", UiText.Raw("Public Domain Recipes"), UiText.Res("library_media_type_literature"))),
        ).inOrder()
    }

    /** GRA-037: Music and Audiobooks each have an "On this phone". */
    @Test fun collectionsOfOneNameSayTheirShelf() {
        fun onThisPhone(type: String, name: String) = ShelfCollection("c:$type", "On this phone", type, userCreated = false, defaultKey = "$type:on-this-phone") to
            MediaType(type, name, builtIn = true, sortOrder = 0)
        val (songs, music) = onThisPhone("music", "Music")
        val (listened, audiobooks) = onThisPhone("audiobooks", "Audiobooks")
        val book = app.granger.player.audiobook("a1")
        val snap = LibrarySnapshot(
            emptyList(), emptyList(),
            listOf(
                shelf,
                Shelf(music, listOf(CollectionRow(songs, emptyList(), albums = listOf(album)))),
                Shelf(audiobooks, listOf(CollectionRow(listened, emptyList(), audiobooks = listOf(book)))),
            ),
            listOf(album), listOf(book), null,
        )
        val labels = HomeFeedsModel.scopeChoices(snap).map { it.label.resolve(ApplicationProvider.getApplicationContext()) }
        assertThat(labels).containsExactly("Whole library", "Granger Classics", "On this phone · Music", "On this phone · Audiobooks", "Music", "Audiobooks").inOrder()
    }
}
