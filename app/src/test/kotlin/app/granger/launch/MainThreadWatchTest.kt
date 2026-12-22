package app.granger.launch

import android.os.Looper
import android.os.StrictMode
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainThreadWatchTest {
    private val before = StrictMode.getThreadPolicy()
    private val reports = mutableListOf<String>()

    @Before fun watch() = MainThreadWatch(executor = { it.run() }, report = { message, _ -> reports += message }).start()

    @After fun restore() = StrictMode.setThreadPolicy(before)

    @Test fun `disk reads, disk writes and network on the main thread are reported`() {
        blockGuard("onReadFromDisk")
        blockGuard("onWriteToDisk")
        blockGuard("onNetwork")
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(reports.map { it.substringBefore(" on the main thread") }).containsExactly("DiskRead", "DiskWrite", "Network")
        assertThat(reports.first()).contains("MainThreadWatchTest.blockGuard(MainThreadWatchTest.kt:")
    }

    @Test fun `one place is reported once`() {
        repeat(3) {
            blockGuard("onReadFromDisk")
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertThat(reports).hasSize(1)
    }

    @Test fun `other threads may read the disk`() {
        Thread { blockGuard("onReadFromDisk") }.apply { start(); join() }
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(reports).isEmpty()
    }

    @Test fun `a report names Granger's innermost frame, else the library's`() {
        val android = StackTraceElement("android.os.StrictMode\$AndroidBlockGuardPolicy", "onReadFromDisk", "StrictMode.java", 1)
        val library = StackTraceElement("com.example.Library", "read", "Library.java", 2)
        val granger = StackTraceElement("app.granger.home.Home", "load", "Home.kt", 3)
        val outer = StackTraceElement("app.granger.MainActivity", "onCreate", "MainActivity.kt", 4)
        assertThat(MainThreadWatch.siteOf(arrayOf(android, library, granger, outer))).isEqualTo("app.granger.home.Home.load(Home.kt:3)")
        assertThat(MainThreadWatch.siteOf(arrayOf(android, library))).isEqualTo("com.example.Library.read(Library.java:2)")
    }

    /** What Android's own file and socket code calls first; on the JVM those are the desktop's and don't. */
    private fun blockGuard(call: String) {
        val policy = Class.forName("dalvik.system.BlockGuard").getMethod("getThreadPolicy").invoke(null)
        Class.forName("dalvik.system.BlockGuard\$Policy").getMethod(call).invoke(policy)
    }
}
