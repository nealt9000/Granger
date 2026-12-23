package app.granger.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Badge
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/** The most a badge counts to; above it, "99+". */
private const val BADGE_MAX = 99

/** What a badge shows for [count]. */
fun badgeText(count: Int): String = if (count > BADGE_MAX) "$BADGE_MAX+" else "$count"

/**
 * An icon button with [count] on a badge at its top right, none at 0. The badge is drawn over the button, not in it: a
 * button clips what's inside to its circle, which cut a three-digit count (GRA-204). TalkBack hears the whole count as
 * the button's state.
 */
@Composable
fun CountedIconButton(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier, icon: @Composable () -> Unit) {
    Box(modifier) {
        IconButton(onClick, if (count > 0) Modifier.semantics { stateDescription = "$count" } else Modifier) { icon() }
        if (count > 0) {
            Badge(
                Modifier
                    // Where Material's BadgedBox puts it on a 24 dp icon in the middle of a 48 dp button, pulled back when wide.
                    .layout { measurable, constraints ->
                        val badge = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                        layout(0, 0) { badge.placeRelative(minOf(24.dp.roundToPx(), 52.dp.roundToPx() - badge.width), 10.dp.roundToPx()) }
                    }
                    .semantics { hideFromAccessibility() },
            ) { Text(badgeText(count), maxLines = 1, softWrap = false) }
        }
    }
}
