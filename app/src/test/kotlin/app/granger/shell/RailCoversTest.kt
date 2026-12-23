package app.granger.shell

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "mdpi")
class RailCoversTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private fun cover(file: File, side: Int = 100): File = file.apply {
        outputStream().use { Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun sampleSizeKeepsAtLeastTheTargetOnTheShorterSide() {
        assertThat(RailCovers.sampleSize(1000, 1500, 100)).isEqualTo(8)
        assertThat(RailCovers.sampleSize(90, 90, 100)).isEqualTo(1)
    }

    @Test fun theCacheFollowsTheHeapWithinBounds() {
        val mb = 1024 * 1024
        assertThat(RailCovers.cacheBytes(256L * mb)).isEqualTo(32 * mb)
        assertThat(RailCovers.cacheBytes(16L * mb)).isEqualTo(4 * mb)
        assertThat(RailCovers.cacheBytes(8_192L * mb)).isEqualTo(48 * mb)
    }

    @Test fun aLongGridsCoversStayDecoded() {
        // 24 covers of about 1 MB: six times the old 4 MB cache.
        val files = (1..24).map { cover(folder.newFile("grid$it.png"), side = 512) }
        val first = files.map { RailCovers.load(it.path, 512) }
        assertThat(first).doesNotContain(null)
        files.zip(first).forEach { (file, bitmap) -> assertThat(RailCovers.cached(file.path, 512)).isSameInstanceAs(bitmap) }
        // In the background only the old 4 MB is kept.
        RailCovers.trim()
        assertThat(files.count { RailCovers.cached(it.path, 512) != null }).isEqualTo(4)
    }

    @Test fun aCoverRewrittenAtItsPathIsDecodedAgain() {
        val file = cover(folder.newFile("rewritten.png"), side = 100)
        assertThat(RailCovers.load(file.path, 100)!!.width).isEqualTo(100)
        cover(file, side = 150)
        assertThat(RailCovers.load(file.path, 100)!!.width).isEqualTo(150)
        // A bad file is remembered as bad only until it changes.
        file.writeText("not an image")
        assertThat(RailCovers.load(file.path, 100)).isNull()
        assertThat(RailCovers.cached(file.path, 100)).isNull()
        cover(file, side = 120)
        assertThat(RailCovers.load(file.path, 100)!!.width).isEqualTo(120)
    }

    @Test fun aDecodedCoverShowsFromTheFirstFrame() {
        val file = cover(folder.newFile("seen.png"))
        RailCovers.load(file.path, 100)
        val shown = mutableListOf<ImageBitmap?>()
        compose.setContent { shown += rememberRailCover(file.path, 100.dp) }
        compose.waitForIdle()
        assertThat(shown.first()).isNotNull()
        assertThat(shown.distinct()).hasSize(1)
    }

    @Test fun aNewCoverLoadsAfterTheFirstFrame() {
        val file = cover(folder.newFile("unseen.png"))
        val shown = mutableListOf<ImageBitmap?>()
        compose.setContent { shown += rememberRailCover(file.path, 100.dp) }
        compose.waitUntil(5_000) { shown.last() != null }
        assertThat(shown.first()).isNull()
    }
}
