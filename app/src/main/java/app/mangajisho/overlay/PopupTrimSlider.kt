package app.mangajisho.overlay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.material3.ColorScheme
import kotlin.math.roundToInt

/**
 * The popup's trim slider as the **real Material3 RangeSlider** — the same
 * component, style and theme the settings screens' sliders (audio timeout,
 * model unload) render from, so its look is theirs (thick pill track with
 * tick dots, tall handle) and tracks future Material updates for free.
 *
 * [scheme] is the popup host's resolved color scheme (identical to the app's
 * `appColorScheme`), so the default slider colors match the settings screens.
 *
 * The controls are computed from the kept window `[lead, count - trail)`:
 * each step is one character, the left thumb = characters chopped off the
 * start, the right thumb = characters chopped off the end. `onTrim` receives
 * the clamped counts ([TextTrimSliderMath] keeps at least one character);
 * when it rejects a collapse the state doesn't change and the thumb snaps
 * back — the slider is fully state-driven, so the rejection shows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PopupTrimSlider(
    scheme: ColorScheme?,
    count: Int,
    lead: Int,
    trail: Int,
    onTrim: (lead: Int, trail: Int) -> Unit,
) {
    // An empty unit has no range to drag; show the disabled control rather
    // than dividing by zero.
    val usable = count > 0
    val displayedCount = if (usable) count else 1
    MaterialTheme(colorScheme = scheme ?: darkColorScheme()) {
        Box(modifier = Modifier.fillMaxSize()) {
            RangeSlider(
                modifier = Modifier.fillMaxSize(),
                value = lead.toFloat()..(displayedCount - trail).toFloat(),
                onValueChange = { range ->
                    if (!usable) return@RangeSlider
                    val start = range.start.roundToInt().coerceIn(0, count)
                    val end = range.endInclusive.roundToInt().coerceIn(0, count)
                    val nextLead = TextTrimSliderMath.clampLead(start, count - end, count)
                    val nextTrail = TextTrimSliderMath.clampTrail(nextLead, count - end, count)
                    onTrim(nextLead, nextTrail)
                },
                valueRange = 0f..displayedCount.toFloat(),
                steps = (displayedCount - 1).coerceAtLeast(0),
                enabled = usable,
            )
        }
    }
}
