package com.du.mangajisho.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/** Yomitan's built-in page backgrounds, used when the app background is off. */
private val DictionaryDarkBackground = Color(0xFF1E1E1E)
private val DictionaryLightBackground = Color(0xFFFFFFFF)

/**
 * Resolved appearance for a dictionary host (the Search tab or the OCR popup).
 * [background] is what the rendered page paints and what the WebView canvas is
 * set to, so the two never flash a different colour while loading.
 */
data class DictionaryPageTheme(
    val dark: Boolean,
    val scheme: ColorScheme,
    val background: Color,
) {
    val backgroundHex: String get() = hex(background)
    val textHex: String get() = hex(scheme.onSurface)
    val mutedHex: String get() = hex(scheme.onSurfaceVariant)

    private fun hex(color: Color): String = "#%06X".format(color.toArgb() and 0xFFFFFF)
}

/**
 * Resolves the dictionary page theme from the user's appearance settings.
 * [useAppBackground] true paints the app theme background; false falls back to
 * the dictionary's own (Yomitan default) background.
 */
fun resolveDictionaryPageTheme(
    context: Context,
    appearance: AppearanceState,
    useAppBackground: Boolean,
): DictionaryPageTheme {
    val dark = when (appearance.themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM ->
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
    }
    val scheme = appColorScheme(appearance.appTheme, dark, appearance.amoled, context)
    val background = if (useAppBackground) {
        scheme.background
    } else if (dark) {
        DictionaryDarkBackground
    } else {
        DictionaryLightBackground
    }
    return DictionaryPageTheme(dark, scheme, background)
}

/**
 * Colour palette for the Android-view popup overlay (header, OCR field,
 * selection bar), derived from the active Material theme so the popup matches
 * the rest of the app instead of a hard-coded dark scheme.
 */
data class PopupPalette(
    val background: Int,
    /** Thin window outline, based on the theme's highlight (primary) colour. */
    val outline: Int,
    val grabber: Int,
    val icon: Int,
    val text: Int,
    val hint: Int,
    val boxFill: Int,
    val boxStroke: Int,
    val accent: Int,
    val highlight: Int,
    val actionBackground: Int,
    val confirm: Int,
)

fun popupPalette(scheme: ColorScheme): PopupPalette = PopupPalette(
    background = scheme.background.toArgb(),
    outline = scheme.primary.toArgb(),
    grabber = scheme.onSurfaceVariant.copy(alpha = 0.5f).toArgb(),
    icon = scheme.onSurface.toArgb(),
    text = scheme.onSurface.toArgb(),
    hint = scheme.onSurfaceVariant.toArgb(),
    boxFill = scheme.surfaceContainerHighest.toArgb(),
    boxStroke = scheme.outlineVariant.toArgb(),
    accent = scheme.primary.toArgb(),
    highlight = scheme.primary.copy(alpha = 0.35f).toArgb(),
    actionBackground = scheme.surfaceContainerHighest.toArgb(),
    confirm = scheme.primary.toArgb(),
)
