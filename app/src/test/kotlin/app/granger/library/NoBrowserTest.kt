package app.granger.library

import android.app.Activity
import app.granger.R
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** A web link on a phone with no browser says so instead of doing nothing (GRA-129). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NoBrowserTest {
    private val context = Robolectric.buildActivity(Activity::class.java).create().get()

    /** Starting an activity nothing answers throws, as on a phone; Robolectric lets it through otherwise. */
    private fun withoutABrowser() = shadowOf(context.application).checkActivities(true)

    @Test fun aBooksPageOnLibriVoxSaysThereIsNoBrowser() {
        withoutABrowser()
        app.granger.librivox.openPage(context, "https://librivox.org/the-time-machine-by-h-g-wells/")
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(context.getString(R.string.sources_no_browser))
    }

    @Test fun aLinkInABookSaysNoAppCanOpenIt() {
        withoutABrowser()
        app.granger.ebook.openInBrowser(context, "https://www.gutenberg.org/ebooks/35")
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(context.getString(R.string.reader_no_app_for_link))
    }

    @Test fun onlyWebAddressesOpenFromLibriVox() {
        app.granger.librivox.openPage(context, "file:///sdcard/x")
        assertThat(shadowOf(context).nextStartedActivity).isNull()
        assertThat(ShadowToast.getLatestToast()).isNull()
        app.granger.librivox.openPage(context, "https://librivox.org/x/")
        assertThat(shadowOf(context).nextStartedActivity.dataString).isEqualTo("https://librivox.org/x/")
    }
}
