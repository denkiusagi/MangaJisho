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
    val scheme = appColorScheme(
        appTheme = appearance.appTheme,
        isDark = dark,
        amoled = appearance.amoled,
        context = context,
        customSeed = appearance.customColor,
        customStyle = appearance.customThemeStyle,
    )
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
    /**
     * Dim drawn behind a modal overlay card (the source prompt). Derived from
     * the theme's scrim so it stays neutral in light mode — a hard-coded black
     * 0x66 over a light card reads as a dirty grey rather than a dim.
     */
    val scrim: Int,
    /**
     * Text/icon colour that sits **on** [accent]/[confirm]. Without this a
     * filled button has to hard-code its foreground, which is unreadable on
     * half the accent colours (a light accent needs dark text, a dark one
     * needs light text).
     */
    val onAccent: Int,
) {
    companion object {
        /**
         * Neutral dark fallback for overlay views constructed without a theme
         * (tests, debug entry points). Hosts must pass [popupPalette] so the
         * card follows Settings → Appearance.
         */
        val DEFAULT = PopupPalette(
            background = 0xFF1E1E1E.toInt(),
            outline = 0xFF7FB77E.toInt(),
            grabber = 0xFF6E6E6E.toInt(),
            icon = 0xFFE8E6E3.toInt(),
            text = 0xFFE8E6E3.toInt(),
            hint = 0xFFB0B0B0.toInt(),
            boxFill = 0xFF1E1E1E.toInt(),
            boxStroke = 0xFF555555.toInt(),
            accent = 0xFFB6E3B0.toInt(),
            highlight = 0x66B6E3B0,
            actionBackground = 0xFF2B2B2B.toInt(),
            confirm = 0xFFB6E3B0.toInt(),
            scrim = 0x99000000.toInt(),
            onAccent = 0xFF0B0B0B.toInt(),
        )
    }
}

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
    scrim = scheme.scrim.copy(alpha = 0.6f).toArgb(),
    onAccent = scheme.onPrimary.toArgb(),
)
