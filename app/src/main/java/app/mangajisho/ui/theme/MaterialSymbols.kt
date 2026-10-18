package app.mangajisho.ui.theme

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.mangajisho.R

/**
 * The bundled [Material Symbols Outlined](https://github.com/google/material-design-icons)
 * font (Apache-2.0), instanced at regular weight (wght 400 — no fill, no grade,
 * 24dp optical size) and subset to the code points below, so a glyph can never
 * render bold and the APK carries only the shapes it draws.
 */
val MaterialSymbolsFont = FontFamily(Font(R.font.material_symbols_outlined))

/** Code points of the Material Symbols glyphs the app renders from the font. */
object MaterialSymbols {
    /** `download` (Material Symbols Outlined, regular weight). */
    const val DOWNLOAD = 0xF090
}

/**
 * Draws a [Material Symbols][MaterialSymbolsFont] glyph by [codePoint], the
 * font-rendered counterpart of a 24dp [androidx.compose.material3.Icon]: it
 * inherits the ambient content colour, is centred in its line box by the
 * font's own metrics, and announces [contentDescription] instead of the
 * private-use character under TalkBack.
 */
@Composable
fun MaterialSymbol(
    codePoint: Int,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 24.sp,
    tint: Color = Color.Unspecified,
) {
    // The font's ascent/descent pad the glyph symmetrically, so the Text line
    // box centers the icon — no alignment fudge, and no bold anywhere.
    val description = contentDescription
    Text(
        text = String(Character.toChars(codePoint)),
        modifier = if (description != null) {
            modifier.semantics { this.contentDescription = description }
        } else {
            modifier
        },
        color = tint,
        fontSize = fontSize,
        fontFamily = MaterialSymbolsFont,
    )
}
