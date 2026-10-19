package app.mangajisho.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Master/detail split used by the tablet layout: a narrow start pane for the
 * list and a wider end pane for the detail, with a hairline divider.
 *
 * Width is a fraction of the window (not a fixed dp) so the detail pane always
 * gets the larger share and the split adapts to the screen. [startWidth] is the
 * cap, and [minStartWidth] a floor for very narrow two-pane windows.
 *
 * `references/komikku/presentation-core/.../components/TwoPanelBox.kt`.
 */
@Composable
fun TwoPanelBox(
    modifier: Modifier = Modifier,
    startWidth: Dp = 360.dp,
    minStartWidth: Dp = 280.dp,
    startContent: @Composable () -> Unit,
    endContent: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // A third of the width, kept between the floor and the cap, so the
        // detail pane is always the wider of the two. A narrow window forced
        // into two-pane (e.g. LANDSCAPE mode on a phone) instead splits so
        // neither pane drops below the floor.
        val paneWidth = if (maxWidth < 600.dp) {
            maxWidth * 0.42f
        } else {
            (maxWidth * 0.34f).coerceIn(minStartWidth, startWidth)
        }
        Row(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.width(paneWidth).fillMaxHeight()) { startContent() }
            VerticalDivider()
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) { endContent() }
        }
    }
}
