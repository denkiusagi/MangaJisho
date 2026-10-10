package com.du.mangajisho

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.du.mangajisho.overlay.SourcePromptView
import com.du.mangajisho.ui.theme.popupPalette
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression guard for the Anki `{source}` prompt theming.
 *
 * The prompt was added after the app-wide theming pass and shipped with
 * hard-coded dark colours (`#2B2B2B` card, `#1E1E1E` input, white text), so it
 * stayed a dark sheet on a light theme — the one overlay that ignored
 * Settings → Appearance. It now takes a [com.du.mangajisho.ui.theme.PopupPalette]
 * built from the active Material scheme.
 *
 * Asserted by rendering the real view and sampling the pixels it actually
 * paints, rather than by reflecting over its fields: a colour that is computed
 * but never applied still fails this way.
 */
@RunWith(AndroidJUnit4::class)
class SourcePromptThemeTest {

    private fun render(palette: com.du.mangajisho.ui.theme.PopupPalette): Bitmap {
        val context = androidx.test.platform.app.InstrumentationRegistry
            .getInstrumentation().targetContext
        val view: View = SourcePromptView(context, palette)
        // A fixed size so the card is laid out around the centre point we sample.
        val width = (context.resources.displayMetrics.density * 400f).toInt()
        val height = (context.resources.displayMetrics.density * 300f).toInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap
    }

    /**
     * Mean colour over the middle of the card. A single centre pixel is not
     * usable here: the card's exact centre falls on the EditText's 1dp outline,
     * so it reports `outlineVariant` and tells you nothing about the fill.
     * Averaging a central block is dominated by the surface the assertion is
     * actually about, with text glyphs and strokes as a minority of samples.
     */
    private fun centreColour(bitmap: Bitmap): Int {
        val insetX = bitmap.width / 4
        val insetY = bitmap.height / 4
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0L
        var x = insetX
        while (x < bitmap.width - insetX) {
            var y = insetY
            while (y < bitmap.height - insetY) {
                val px = bitmap.getPixel(x, y)
                r += (px shr 16) and 0xFF
                g += (px shr 8) and 0xFF
                b += px and 0xFF
                n++
                y += 2
            }
            x += 2
        }
        return (0xFF shl 24) or
            ((r / n).toInt() shl 16) or
            ((g / n).toInt() shl 8) or
            (b / n).toInt()
    }

    private fun luminance(rgb: Int): Double {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        return (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
    }

    @Test
    fun lightThemeProducesALightCard() {
        val light = centreColour(render(popupPalette(lightColorScheme())))
        assertTrue(
            "source prompt card must be light on a light theme, was rgb=$light",
            luminance(light) > 0.6
        )
    }

    @Test
    fun darkThemeProducesADarkCard() {
        val dark = centreColour(render(popupPalette(darkColorScheme())))
        assertTrue(
            "source prompt card must be dark on a dark theme, was rgb=$dark",
            luminance(dark) < 0.35
        )
    }

    @Test
    fun theTwoThemesActuallyDiffer() {
        // Guards against both renders collapsing to the same hard-coded colour,
        // which is what the original bug looked like from one theme's side.
        val light = centreColour(render(popupPalette(lightColorScheme())))
        val dark = centreColour(render(popupPalette(darkColorScheme())))
        assertTrue(
            "card colour must track the theme (light=$light dark=$dark)",
            kotlin.math.abs(luminance(light) - luminance(dark)) > 0.25
        )
    }
}