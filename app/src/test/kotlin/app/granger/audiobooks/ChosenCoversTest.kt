package app.granger.audiobooks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.granger.core.library.isChosenCover
import app.granger.core.media.CoverSweep
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChosenCoversTest {
    @get:Rule val tmp = TemporaryFolder()
    private val covers by lazy {
        ChosenCovers(
            ApplicationProvider.getApplicationContext<Context>().contentResolver,
            tmp.root,
            open = { ImageDecoder.createSource(ByteBuffer.wrap(File(it.path!!).readBytes())) },
        )
    }

    private fun picture(width: Int, height: Int, color: Int): String {
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val file = tmp.newFile()
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(file).toString()
    }

    @Test fun aLargePictureIsSavedAsASmallerJpegUnderANewNameEachTime() = runTest {
        val source = picture(3000, 1500, Color.RED)
        val first = covers.save(source)!!
        val second = covers.save(source)!!

        assertThat(first).isNotEqualTo(second)
        assertThat(isChosenCover(first)).isTrue()
        assertThat(first).endsWith(".jpg")
        val saved = BitmapFactory.decodeFile(first)
        assertThat(saved.width to saved.height).isEqualTo(1200 to 600)

        covers.delete(first)
        assertThat(File(first).exists()).isFalse()
        assertThat(File(second).exists()).isTrue()
    }

    @Test fun aSmallPictureKeepsItsSizeAndTransparencyTurnsWhite() = runTest {
        val saved = BitmapFactory.decodeFile(covers.save(picture(40, 60, Color.TRANSPARENT))!!)
        assertThat(saved.width to saved.height).isEqualTo(40 to 60)
        assertThat(Color.red(saved.getPixel(20, 30))).isGreaterThan(250)
    }

    @Test fun aFileThatIsNoPictureSavesNothing() = runTest {
        val file = tmp.newFile().apply { writeText("not a picture") }
        assertThat(covers.save(Uri.fromFile(file).toString())).isNull()
        assertThat(File(tmp.root, "media-covers/chosen").listFiles().orEmpty()).isEmpty()
    }

    @Test fun deleteLeavesFilesOutsideItsFolder() = runTest {
        val other = tmp.newFile("other.jpg")
        covers.delete(other.path)
        assertThat(other.exists()).isTrue()
    }

    @Test fun theSweepTakesOnlyOldChosenCoversNoBookNames() = runTest {
        val dir = File(tmp.root, "media-covers")
        val used = covers.save(picture(10, 10, Color.RED))!!
        val orphan = covers.save(picture(10, 10, Color.RED))!!
        val now = System.currentTimeMillis()

        // The ordinary sweep never reaches the folder, and a fresh file's row may be about to name it.
        assertThat(CoverSweep.sweep(dir, emptySet())).isEqualTo(0)
        assertThat(CoverSweep.sweepChosen(dir, setOf(used), now)).isEqualTo(0)

        assertThat(CoverSweep.sweepChosen(dir, setOf(used), now + 2 * 3_600_000L)).isEqualTo(1)
        assertThat(File(used).exists()).isTrue()
        assertThat(File(orphan).exists()).isFalse()
    }
}
