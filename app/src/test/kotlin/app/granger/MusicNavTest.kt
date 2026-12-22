package app.granger

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.granger.music.MusicNav
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Pages opened from a Music collection carry it; a playlist, which spans collections, doesn't. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MusicNavTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pagesStayInTheCollectionTheyWereOpenedFrom() {
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = MusicRoute()) {
                composable<MusicRoute> {}
                composable<AlbumRoute> {}
                composable<ArtistRoute> {}
                composable<GenreRoute> {}
                composable<PlaylistRoute> {}
                composable<FolderRoute> {}
            }
        }
        for (id in listOf("c:rock", null)) {
            fun opened(open: MusicNav.() -> Unit) = compose.runOnIdle { musicNav(nav, id).open(); nav.currentBackStackEntry!! }
            assertThat(opened { onAlbum("a|b|Music/") }.toRoute<AlbumRoute>()).isEqualTo(AlbumRoute("a|b|Music/", null, id))
            assertThat(opened { onArtist("AC/DC") }.toRoute<ArtistRoute>()).isEqualTo(ArtistRoute("AC/DC", id))
            assertThat(opened { onGenre("Rock") }.toRoute<GenreRoute>()).isEqualTo(GenreRoute("Rock", id))
            assertThat(opened { onFolder("Music/Rock/") }.toRoute<FolderRoute>()).isEqualTo(FolderRoute("Music/Rock/", id))
            assertThat(opened { onPlaylist(7) }.toRoute<PlaylistRoute>()).isEqualTo(PlaylistRoute(7))
        }
    }
}
