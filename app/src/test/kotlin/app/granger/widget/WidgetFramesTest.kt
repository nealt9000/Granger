package app.granger.widget

import android.graphics.Bitmap
import app.granger.UiText
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** GRA-155: covers are decoded off the thread that draws, and reach it together with their model. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WidgetFramesTest {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "cover-io") }.asCoroutineDispatcher()
    private fun bitmap() = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
    private fun model(title: String, cover: String?) =
        WidgetModel(UiText.Raw(title), UiText.Raw(""), cover, playing = true, secondary = Secondary.NEXT, progress = null, empty = false)

    @After fun close() = io.close()

    @Test fun coversAreDecodedOnTheIoDispatcher() = runBlocking {
        val threads = mutableListOf<String>()
        val covers = CoverCache { threads += Thread.currentThread().name; bitmap() }
        val a = model("A", "/covers/a.jpg")
        val frames = flowOf(a, a.copy(playing = false), model("B", "/covers/b.jpg"), model("C", null)).withCovers(covers, io).toList()

        assertThat(frames.map { it.model.title }).containsExactly(UiText.Raw("A"), UiText.Raw("A"), UiText.Raw("B"), UiText.Raw("C")).inOrder()
        // Play/pause keeps the same Bitmap: one decode per cover.
        assertThat(threads).hasSize(2)
        threads.forEach { assertThat(it).startsWith("cover-io") }
        assertThat(frames[1].cover).isSameInstanceAs(frames[0].cover)
        assertThat(frames[2].cover).isNotSameInstanceAs(frames[0].cover)
        assertThat(frames[3].cover).isNull()
    }

    @Test fun aSlowDecodeSkipsToTheNewestModel() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val decoded = mutableListOf<String>()
        val covers = CoverCache { path ->
            decoded += path
            if (path == "/covers/a.jpg") { started.countDown(); release.await(5, TimeUnit.SECONDS) }
            bitmap()
        }
        val models = MutableStateFlow(model("A", "/covers/a.jpg"))
        val seen = mutableListOf<UiText>()
        val collecting = launch { models.withCovers(covers, io).first { seen += it.model.title; it.model.title == UiText.Raw("C") } }
        // Decoding A holds only the io thread; this one goes on.
        withTimeout(5_000) { while (started.count > 0) kotlinx.coroutines.delay(5) }
        models.value = model("B", "/covers/b.jpg")
        models.value = model("C", "/covers/c.jpg")
        release.countDown()
        withTimeout(5_000) { collecting.join() }

        assertThat(seen).containsExactly(UiText.Raw("A"), UiText.Raw("C")).inOrder()
        assertThat(decoded).containsExactly("/covers/a.jpg", "/covers/c.jpg").inOrder()
    }
}
