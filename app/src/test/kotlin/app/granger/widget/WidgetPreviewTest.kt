package app.granger.widget

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import app.granger.R
import app.granger.theme.FieldColors
import app.granger.theme.FieldKit
import app.granger.theme.NightColors
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** GRA-155: the widget picker's preview layout. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WidgetPreviewTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun theWidgetNamesThePreview() {
        val receiver = context.packageManager.getReceiverInfo(ComponentName(context, PlayerWidgetReceiver::class.java), PackageManager.GET_META_DATA)
        val xml = context.resources.getXml(receiver.metaData.getInt("android.appwidget.provider"))
        while (xml.name != "appwidget-provider") xml.next()
        val android = "http://schemas.android.com/apk/res/android"
        assertThat(xml.getAttributeResourceValue(android, "previewLayout", 0)).isEqualTo(R.layout.player_widget_preview)
    }

    /** RemoteViews refuses views it doesn't allow, which the picker would show as an error. */
    @Test fun thePreviewInflatesAsRemoteViews() {
        val view = RemoteViews(context.packageName, R.layout.player_widget_preview).apply(context, FrameLayout(context))
        assertThat(view.findViewById<TextView>(R.id.widget_preview_title).text.toString()).isEqualTo("Kaa's Hunting")
        assertThat(view.findViewById<TextView>(R.id.widget_preview_subtitle).text.toString()).isEqualTo("The Jungle Book")
        assertThat(view.findViewById<View>(R.id.widget_preview_cover)).isNotNull()
    }

    @Test fun fieldColoursMatchTheTheme() = assertColours(FieldColors)

    @Config(qualifiers = "night")
    @Test fun nightColoursMatchTheTheme() = assertColours(NightColors)

    private fun assertColours(theme: ColorScheme) {
        fun check(id: Int, color: Color) =
            assertThat(Integer.toHexString(context.getColor(id))).isEqualTo(Integer.toHexString(color.toArgb()))
        check(R.color.widget_background, theme.surfaceContainer)
        check(R.color.widget_on_surface, theme.onSurface)
        check(R.color.widget_on_surface_variant, theme.onSurfaceVariant)
        check(R.color.widget_cover_ground, FieldKit.Gunmetal)
        check(R.color.widget_cover_glyph, FieldKit.Lantern)
    }
}
