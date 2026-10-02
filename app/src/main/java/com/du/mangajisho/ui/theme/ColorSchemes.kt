package com.du.mangajisho.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Fixed colour schemes. Catppuccin and Tako are ported 1:1 from Komikku's
 * `presentation/theme/colorscheme` (MIT / original authors), M3 colours
 * generated with Material Theme Builder. Default is MangaJisho's purple.
 */
private object DefaultColorScheme {
    val dark = darkColorScheme(
        primary = Purple80,
        secondary = PurpleGrey80,
        tertiary = Pink80,
    )

    val light = lightColorScheme(
        primary = Purple40,
        secondary = PurpleGrey40,
        tertiary = Pink40,
    )
}

private object CatppuccinColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFFCBA6F7),
        onPrimary = Color(0xFF11111B),
        primaryContainer = Color(0xFFCBA6F7),
        onPrimaryContainer = Color(0xFF11111B),
        secondary = Color(0xFFCBA6F7),
        onSecondary = Color(0xFF11111B),
        secondaryContainer = Color(0xFF313244),
        onSecondaryContainer = Color(0xFFCBA6F7),
        tertiary = Color(0xFFCBA6F7),
        onTertiary = Color(0xFF11111B),
        tertiaryContainer = Color(0xFF1E1E2E),
        onTertiaryContainer = Color(0xFFCDD6F4),
        error = Color(0xFFF38BA8),
        onError = Color(0xFF11111B),
        errorContainer = Color(0xFFFF0558),
        onErrorContainer = Color(0xFFEF9FB4),
        background = Color(0xFF181825),
        onBackground = Color(0xFFCDD6F4),
        surface = Color(0xFF181825),
        onSurface = Color(0xFFCDD6F4),
        surfaceVariant = Color(0xFF1E1E2E),
        onSurfaceVariant = Color(0xFFCDD6F4),
        outline = Color(0xFFCBA6F7),
        outlineVariant = Color(0xFF585B70),
        scrim = Color(0xFF11111B),
        inverseSurface = Color(0xFFEFF1F5),
        inverseOnSurface = Color(0xFF4C4F69),
        inversePrimary = Color(0xFF8839EF),
        surfaceDim = Color(0xFF181825),
        surfaceBright = Color(0xFF313244),
        surfaceContainerLowest = Color(0xFF181825),
        surfaceContainerLow = Color(0xFF1E1E2E),
        surfaceContainer = Color(0xFF1E1E2E),
        surfaceContainerHigh = Color(0xFF1E1E2E),
        surfaceContainerHighest = Color(0xFF313244),
    )

    val light = lightColorScheme(
        primary = Color(0xFF8839EF),
        onPrimary = Color(0xFFDCE0E8),
        primaryContainer = Color(0xFF8839EF),
        onPrimaryContainer = Color(0xFFDCE0E8),
        secondary = Color(0xFF8839EF),
        onSecondary = Color(0xFFDCE0E8),
        secondaryContainer = Color(0xFFCDD0DA),
        onSecondaryContainer = Color(0xFF8839EF),
        tertiary = Color(0xFF8839EF),
        onTertiary = Color(0xFFDCE0E8),
        tertiaryContainer = Color(0xFFEFF1F5),
        onTertiaryContainer = Color(0xFF4C4F69),
        error = Color(0xFFD20F39),
        onError = Color(0xFFDCE0E8),
        errorContainer = Color(0xFF68001C),
        onErrorContainer = Color(0xFFD61C41),
        background = Color(0xFFE6E9EF),
        onBackground = Color(0xFF4C4F69),
        surface = Color(0xFFE6E9EF),
        onSurface = Color(0xFF4C4F69),
        surfaceVariant = Color(0xFFEFF1F5),
        onSurfaceVariant = Color(0xFF4C4F69),
        outline = Color(0xFF8839EF),
        outlineVariant = Color(0xFFACB0BE),
        scrim = Color(0xFFDCE0E8),
        inverseSurface = Color(0xFF1E1E2E),
        inverseOnSurface = Color(0xFFCDD6F4),
        inversePrimary = Color(0xFFCBA6F7),
        surfaceDim = Color(0xFFE6E9EF),
        surfaceBright = Color(0xFFCDD0DA),
        surfaceContainerLowest = Color(0xFFE6E9EF),
        surfaceContainerLow = Color(0xFFEFF1F5),
        surfaceContainer = Color(0xFFEFF1F5),
        surfaceContainerHigh = Color(0xFFEFF1F5),
        surfaceContainerHighest = Color(0xFFCDD0DA),
    )
}

private object TakoColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFFF3B375),
        onPrimary = Color(0xFF38294E),
        primaryContainer = Color(0xFFF3B375),
        onPrimaryContainer = Color(0xFF38294E),
        inversePrimary = Color(0xFF84531E),
        secondary = Color(0xFFF3B375),
        onSecondary = Color(0xFF38294E),
        secondaryContainer = Color(0xFF5C4D4B),
        onSecondaryContainer = Color(0xFFF3B375),
        tertiary = Color(0xFF66577E),
        onTertiary = Color(0xFFF3B375),
        tertiaryContainer = Color(0xFF4E4065),
        onTertiaryContainer = Color(0xFFEDDCFF),
        background = Color(0xFF21212E),
        onBackground = Color(0xFFE3E0F2),
        surface = Color(0xFF21212E),
        onSurface = Color(0xFFE3E0F2),
        surfaceVariant = Color(0xFF2A2A3C),
        onSurfaceVariant = Color(0xFFCBC4CE),
        surfaceTint = Color(0xFF66577E),
        inverseSurface = Color(0xFFE5E1E6),
        inverseOnSurface = Color(0xFF1B1B1E),
        outline = Color(0xFF958F99),
        surfaceContainerLowest = Color(0xFF20202E),
        surfaceContainerLow = Color(0xFF262636),
        surfaceContainer = Color(0xFF2A2A3C),
        surfaceContainerHigh = Color(0xFF303044),
        surfaceContainerHighest = Color(0xFF36364D),
    )

    val light = lightColorScheme(
        primary = Color(0xFF66577E),
        onPrimary = Color(0xFFF3B375),
        primaryContainer = Color(0xFF66577E),
        onPrimaryContainer = Color(0xFFF3B375),
        inversePrimary = Color(0xFFD6BAFF),
        secondary = Color(0xFF66577E),
        onSecondary = Color(0xFFF3B375),
        secondaryContainer = Color(0xFFC8BED0),
        onSecondaryContainer = Color(0xFF66577E),
        tertiary = Color(0xFFF3B375),
        onTertiary = Color(0xFF574360),
        tertiaryContainer = Color(0xFFFDD6B0),
        onTertiaryContainer = Color(0xFF221437),
        background = Color(0xFFF7F5FF),
        onBackground = Color(0xFF1B1B22),
        surface = Color(0xFFF7F5FF),
        onSurface = Color(0xFF1B1B22),
        surfaceVariant = Color(0xFFE8E0EB),
        onSurfaceVariant = Color(0xFF49454E),
        surfaceTint = Color(0xFF66577E),
        inverseSurface = Color(0xFF313033),
        inverseOnSurface = Color(0xFFF3EFF4),
        outline = Color(0xFF7A757E),
        surfaceContainerLowest = Color(0xFFD7D0DA),
        surfaceContainerLow = Color(0xFFDFD8E2),
        surfaceContainer = Color(0xFFE8E0EB),
        surfaceContainerHigh = Color(0xFFEEE6F1),
        surfaceContainerHighest = Color(0xFFF7EEFA),
    )
}

// AMOLED containers are dark grey, not pure black: content scrolls behind the
// navigation bar. Same values as Komikku's `BaseColorScheme`.
private val AmoledContainer = Color(0xFF0C0C0C)
private val AmoledContainerHigh = Color(0xFF131313)
private val AmoledContainerHighest = Color(0xFF1B1B1B)

private fun ColorScheme.toAmoled(): ColorScheme = copy(
    background = Color.Black,
    onBackground = Color.White,
    surface = Color.Black,
    onSurface = Color.White,
    surfaceVariant = AmoledContainer,
    surfaceContainerLowest = AmoledContainer,
    surfaceContainerLow = AmoledContainer,
    surfaceContainer = AmoledContainer,
    surfaceContainerHigh = AmoledContainerHigh,
    surfaceContainerHighest = AmoledContainerHighest,
)

/** Resolves the [ColorScheme] for a theme, mode and AMOLED flag. */
fun appColorScheme(
    appTheme: AppTheme,
    isDark: Boolean,
    amoled: Boolean,
    context: Context,
): ColorScheme {
    val scheme = when (appTheme) {
        AppTheme.DEFAULT -> if (isDark) DefaultColorScheme.dark else DefaultColorScheme.light

        AppTheme.MONET -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            if (isDark) DefaultColorScheme.dark else DefaultColorScheme.light
        }

        AppTheme.CATPPUCCIN -> if (isDark) CatppuccinColorScheme.dark else CatppuccinColorScheme.light

        AppTheme.TAKO -> if (isDark) TakoColorScheme.dark else TakoColorScheme.light
    }
    return if (isDark && amoled) scheme.toAmoled() else scheme
}
