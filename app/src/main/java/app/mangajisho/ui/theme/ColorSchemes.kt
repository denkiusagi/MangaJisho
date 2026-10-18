package app.mangajisho.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.materialkolor.dynamiccolor.DynamicColor
import com.materialkolor.dynamiccolor.MaterialDynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.DynamicScheme
import com.materialkolor.scheme.SchemeContent
import com.materialkolor.scheme.SchemeExpressive
import com.materialkolor.scheme.SchemeFidelity
import com.materialkolor.scheme.SchemeFruitSalad
import com.materialkolor.scheme.SchemeMonochrome
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeRainbow
import com.materialkolor.scheme.SchemeTonalSpot
import com.materialkolor.scheme.SchemeVibrant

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

/**
 * Tokyo Night, ported from folke's `tokyonight.nvim` **Night** / **Day**
 * variants (the same palette the VS Code / terminal themes use): dark base
 * `#1A1B26`, foreground `#C0CAF5`, blue `#7AA2F7`, cyan `#7DCFFF`, magenta
 * `#BB9AF7`, red `#F7768E`. (Mihon ships the greyer Neovim "Moon" variant;
 * this is the canonical Night one.)
 */
internal object TokyoNightColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFF7AA2F7), // blue
        onPrimary = Color(0xFF1A1B26), // bg
        primaryContainer = Color(0xFF3D59A1), // blue0
        onPrimaryContainer = Color(0xFFC0CAF5), // fg
        inversePrimary = Color(0xFF3D59A1),
        secondary = Color(0xFF7DCFFF), // cyan
        onSecondary = Color(0xFF1A1B26),
        secondaryContainer = Color(0xFF3D59A1),
        onSecondaryContainer = Color(0xFFB4F9F8), // blue6
        tertiary = Color(0xFFBB9AF7), // magenta
        onTertiary = Color(0xFF1A1B26),
        tertiaryContainer = Color(0xFF3D59A1),
        onTertiaryContainer = Color(0xFFC0CAF5),
        error = Color(0xFFF7768E), // red
        onError = Color(0xFF1A1B26),
        errorContainer = Color(0xFFDB4B4B), // red1
        onErrorContainer = Color(0xFFFFDADB),
        background = Color(0xFF1A1B26), // bg
        onBackground = Color(0xFFC0CAF5),
        surface = Color(0xFF1A1B26),
        onSurface = Color(0xFFC0CAF5),
        surfaceVariant = Color(0xFF292E42), // bg_highlight
        onSurfaceVariant = Color(0xFFA9B1D6), // fg_dark
        surfaceTint = Color(0xFF7AA2F7),
        inverseSurface = Color(0xFFC0CAF5),
        inverseOnSurface = Color(0xFF1A1B26),
        outline = Color(0xFF565F89), // comment
        outlineVariant = Color(0xFF3B4261), // fg_gutter
        scrim = Color(0xFF16161E), // bg_dark
        surfaceDim = Color(0xFF1A1B26),
        surfaceBright = Color(0xFF2F334D),
        surfaceContainerLowest = Color(0xFF16161E), // bg_dark
        surfaceContainerLow = Color(0xFF1A1B26),
        surfaceContainer = Color(0xFF1E202E),
        surfaceContainerHigh = Color(0xFF24283B),
        surfaceContainerHighest = Color(0xFF292E42),
    )

    val light = lightColorScheme(
        primary = Color(0xFF2E7DE9),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFF92A6D5),
        onPrimaryContainer = Color(0xFF15386A),
        inversePrimary = Color(0xFF7890DD),
        secondary = Color(0xFF007197),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFA9C6D3),
        onSecondaryContainer = Color(0xFF006A83),
        tertiary = Color(0xFF9854F1),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFCFBFEA),
        onTertiaryContainer = Color(0xFF7847BD),
        background = Color(0xFFE1E2E7),
        onBackground = Color(0xFF3760BF),
        surface = Color(0xFFE1E2E7),
        onSurface = Color(0xFF3760BF),
        surfaceVariant = Color(0xFFC4C8DA),
        onSurfaceVariant = Color(0xFF6172B0),
        surfaceTint = Color(0xFF2E7DE9),
        inverseSurface = Color(0xFF3760BF),
        inverseOnSurface = Color(0xFFE1E2E7),
        outline = Color(0xFF68709A),
        outlineVariant = Color(0xFFA8AECB),
        error = Color(0xFFF52A65),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFE6B4C7),
        onErrorContainer = Color(0xFF6E132D),
        surfaceDim = Color(0xFF9195B1),
        surfaceBright = Color(0xFFE1E2E7),
        surfaceContainerLowest = Color(0xFFE4E5E9),
        surfaceContainerLow = Color(0xFFD0D5E3),
        surfaceContainer = Color(0xFFC1C9DF),
        surfaceContainerHigh = Color(0xFFC4C8DA),
        surfaceContainerHighest = Color(0xFFA1A6C5),
    )
}

/**
 * Tokyo Night **Purple** — the same Night / Day palettes as
 * [TokyoNightColorScheme] but with Tokyo Night's purple as the main highlight
 * instead of blue. The purple is `#9D7CD8` in Night and `#7847BD` in Day: that
 * is the colour `tokyonight.nvim` names `purple`, and the one the VS Code /
 * [tokyonight.org](https://tokyonight.org/palette/) palette labels the
 * **"Purple accent"** (the similarly-toned `#BB9AF7` is *magenta*, kept here as
 * the tertiary). `secondary` — the colour the Settings section headings use —
 * is the same purple, not the blue theme's cyan: the palette has no other
 * purple-family shade to spend on that slot. Containers are tinted to match
 * the purple primary.
 */
internal object TokyoNightPurpleColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFF9D7CD8), // purple
        onPrimary = Color(0xFF1A1B26), // bg
        primaryContainer = Color(0xFF4A3B7A), // purple, darkened for a container
        onPrimaryContainer = Color(0xFFC0CAF5), // fg
        inversePrimary = Color(0xFF4A3B7A), // purple container
        secondary = Color(0xFF9D7CD8), // purple — headings follow the purple accent
        onSecondary = Color(0xFF1A1B26),
        secondaryContainer = Color(0xFF4A3B7A), // purple; containers follow the primary hue
        onSecondaryContainer = Color(0xFFC0CAF5), // fg
        tertiary = Color(0xFFBB9AF7), // magenta
        onTertiary = Color(0xFF1A1B26),
        tertiaryContainer = Color(0xFF4A3B7A), // purple
        onTertiaryContainer = Color(0xFFC0CAF5), // fg
        error = Color(0xFFF7768E), // red
        onError = Color(0xFF1A1B26),
        errorContainer = Color(0xFFDB4B4B), // red1
        onErrorContainer = Color(0xFFFFDADB),
        background = Color(0xFF1A1B26), // bg
        onBackground = Color(0xFFC0CAF5),
        surface = Color(0xFF1A1B26),
        onSurface = Color(0xFFC0CAF5),
        surfaceVariant = Color(0xFF292E42), // bg_highlight
        onSurfaceVariant = Color(0xFFA9B1D6), // fg_dark
        surfaceTint = Color(0xFF9D7CD8),
        inverseSurface = Color(0xFFC0CAF5),
        inverseOnSurface = Color(0xFF1A1B26),
        outline = Color(0xFF565F89), // comment
        outlineVariant = Color(0xFF3B4261), // fg_gutter
        scrim = Color(0xFF16161E), // bg_dark
        surfaceDim = Color(0xFF1A1B26),
        surfaceBright = Color(0xFF2F334D),
        surfaceContainerLowest = Color(0xFF16161E), // bg_dark
        surfaceContainerLow = Color(0xFF1A1B26),
        surfaceContainer = Color(0xFF1E202E),
        surfaceContainerHigh = Color(0xFF24283B),
        surfaceContainerHighest = Color(0xFF292E42),
    )

    val light = lightColorScheme(
        primary = Color(0xFF7847BD), // day purple
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFCFBFEA), // light purple
        onPrimaryContainer = Color(0xFF3A1F63),
        inversePrimary = Color(0xFF9D7CD8),
        secondary = Color(0xFF7847BD), // day purple
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFCFBFEA), // light purple
        onSecondaryContainer = Color(0xFF3A1F63),
        tertiary = Color(0xFF9854F1), // magenta
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFCFBFEA),
        onTertiaryContainer = Color(0xFF7847BD),
        error = Color(0xFFF52A65),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFE6B4C7),
        onErrorContainer = Color(0xFF6E132D),
        background = Color(0xFFE1E2E7),
        onBackground = Color(0xFF3760BF),
        surface = Color(0xFFE1E2E7),
        onSurface = Color(0xFF3760BF),
        surfaceVariant = Color(0xFFC4C8DA),
        onSurfaceVariant = Color(0xFF6172B0),
        surfaceTint = Color(0xFF7847BD),
        inverseSurface = Color(0xFF3760BF),
        inverseOnSurface = Color(0xFFE1E2E7),
        outline = Color(0xFF68709A),
        outlineVariant = Color(0xFFA8AECB),
        surfaceDim = Color(0xFF9195B1),
        surfaceBright = Color(0xFFE1E2E7),
        surfaceContainerLowest = Color(0xFFE4E5E9),
        surfaceContainerLow = Color(0xFFD0D5E3),
        surfaceContainer = Color(0xFFC1C9DF),
        surfaceContainerHigh = Color(0xFFC4C8DA),
        surfaceContainerHighest = Color(0xFFA1A6C5),
    )
}

/**
 * Additional fixed schemes ported 1:1 from Komikku's
 * `presentation/theme/colorscheme` (Apache-2.0, `Copyright 2015 Javier Tomás`;
 * see THIRD_PARTY_NOTICES.md). Each object keeps Komikku's original credit.
 */

/** Colors for Cloudflare theme. Original color scheme by LuftVerbot. */
private object CloudflareColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFFF38020),
        onPrimary = Color(0xFF1B1B22),
        primaryContainer = Color(0xFFF38020),
        onPrimaryContainer = Color(0xFF1B1B22),
        inversePrimary = Color(0xFFD6BAFF),
        secondary = Color(0xFFF38020),
        onSecondary = Color(0xFF1B1B22),
        secondaryContainer = Color(0xFFF38020),
        onSecondaryContainer = Color(0xFF1B1B22),
        tertiary = Color(0xFF1B1B22),
        onTertiary = Color(0xFFF38020),
        tertiaryContainer = Color(0xFF1B1B22),
        onTertiaryContainer = Color(0xFFF38020),
        background = Color(0xFF1B1B22),
        onBackground = Color(0xFFEFF2F5),
        surface = Color(0xFF1B1B22),
        onSurface = Color(0xFFEFF2F5),
        surfaceVariant = Color(0xFF3F3F46),
        onSurfaceVariant = Color(0xFFD8FFFFFF),
        surfaceTint = Color(0xFFF38020),
        inverseSurface = Color(0xFFF3EFF4),
        inverseOnSurface = Color(0xFF313033),
        outline = Color(0xFFF38020),
    )

    val light = lightColorScheme(
        primary = Color(0xFFF38020),
        onPrimary = Color(0xFFEFF2F5),
        primaryContainer = Color(0xFFF38020),
        onPrimaryContainer = Color(0xFFEFF2F5),
        inversePrimary = Color(0xFFD6BAFF),
        secondary = Color(0xFFF38020),
        onSecondary = Color(0xFFEFF2F5),
        secondaryContainer = Color(0xFFF38020),
        onSecondaryContainer = Color(0xFFEFF2F5),
        tertiary = Color(0xFFEFF2F5),
        onTertiary = Color(0xFFF38020),
        tertiaryContainer = Color(0xFFEFF2F5),
        onTertiaryContainer = Color(0xFFF38020),
        background = Color(0xFFEFF2F5),
        onBackground = Color(0xFF1B1B22),
        surface = Color(0xFFEFF2F5),
        onSurface = Color(0xFF1B1B22),
        surfaceVariant = Color(0xFFB9B0CC),
        onSurfaceVariant = Color(0xFFD849454E),
        surfaceTint = Color(0xFFF38020),
        inverseSurface = Color(0xFF313033),
        inverseOnSurface = Color(0xFFF3EFF4),
        outline = Color(0xFFF38020),
    )
}

/** Colors for Cottoncandy theme. M3 colors generated by Material Theme Builder. */
private object CottoncandyColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFFFFB3B4),
        onPrimary = Color(0xFF561D21),
        primaryContainer = Color(0xFF733336),
        onPrimaryContainer = Color(0xFFFFDAD9),
        secondary = Color(0xFF80D4D8),
        onSecondary = Color(0xFF003739),
        secondaryContainer = Color(0xFF004F52),
        onSecondaryContainer = Color(0xFF9CF1F4),
        tertiary = Color(0xFFEBB5ED),
        onTertiary = Color(0xFF48204E),
        tertiaryContainer = Color(0xFF613766),
        onTertiaryContainer = Color(0xFFFFD6FE),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF1A1111),
        onBackground = Color(0xFFF0DEDE),
        surface = Color(0xFF1A1112),
        onSurface = Color(0xFFF0DEDF),
        surfaceVariant = Color(0xFF524343),
        onSurfaceVariant = Color(0xFFD7C1C1),
        outline = Color(0xFFA08C8C),
        outlineVariant = Color(0xFF524343),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFFF0DEDF),
        inverseOnSurface = Color(0xFF382E2F),
        inversePrimary = Color(0xFF8F4A4C),
        surfaceDim = Color(0xFF1A1112),
        surfaceBright = Color(0xFF413738),
        surfaceContainerLowest = Color(0xFF140C0D),
        surfaceContainerLow = Color(0xFF22191A),
        surfaceContainer = Color(0xFF261D1E),
        surfaceContainerHigh = Color(0xFF312828),
        surfaceContainerHighest = Color(0xFF3D3233),
    )

    val light = lightColorScheme(
        primary = Color(0xFF8F4A4C),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFDAD9),
        onPrimaryContainer = Color(0xFF3B080E),
        secondary = Color(0xFF00696D),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFF9CF1F4),
        onSecondaryContainer = Color(0xFF002021),
        tertiary = Color(0xFF7B4E7F),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFD6FE),
        onTertiaryContainer = Color(0xFF310938),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFFFF8F7),
        onBackground = Color(0xFF221919),
        surface = Color(0xFFFFF8F7),
        onSurface = Color(0xFF22191A),
        surfaceVariant = Color(0xFFF4DDDD),
        onSurfaceVariant = Color(0xFF524343),
        outline = Color(0xFF857373),
        outlineVariant = Color(0xFFD7C1C1),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFF382E2F),
        inverseOnSurface = Color(0xFFFEEDED),
        inversePrimary = Color(0xFFFFB3B4),
        surfaceDim = Color(0xFFE7D6D7),
        surfaceBright = Color(0xFFFFF8F7),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFFF0F1),
        surfaceContainer = Color(0xFFFBEAEB),
        surfaceContainerHigh = Color(0xFFF6E4E5),
        surfaceContainerHighest = Color(0xFFF0DEDF),
    )
}

/** Colors for Doom theme. Original color scheme by LuftVerbot. */
private object DoomColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFFFF0000),
        onPrimary = Color(0xFFFAFAFA),
        primaryContainer = Color(0xFFFF0000),
        onPrimaryContainer = Color(0xFFFAFAFA),
        secondary = Color(0xFFFF0000),
        onSecondary = Color(0xFFFAFAFA),
        secondaryContainer = Color(0xFFFF0000),
        onSecondaryContainer = Color(0xFFFAFAFA),
        tertiary = Color(0xFFBFBFBF),
        onTertiary = Color(0xFFFF0000),
        tertiaryContainer = Color(0xFFBFBFBF),
        onTertiaryContainer = Color(0xFFFF0000),
        background = Color(0xFF1B1B1B),
        onBackground = Color(0xFFFFFFFF),
        surface = Color(0xFF1B1B1B),
        onSurface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFF303030),
        onSurfaceVariant = Color(0xFFD8FFFFFF),
        surfaceTint = Color(0xFFFF0000),
        inverseSurface = Color(0xFFFAFAFA),
        inverseOnSurface = Color(0xFF313131),
        outline = Color(0xFFFF0000),
        inversePrimary = Color(0xFF6D0D0B),
    )

    val light = lightColorScheme(
        primary = Color(0xFFFF0000),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFF0000),
        onPrimaryContainer = Color(0xFFFFFFFF),
        inversePrimary = Color(0xFF6D0D0B),
        secondary = Color(0xFFFF0000),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFF0000),
        onSecondaryContainer = Color(0xFFFFFFFF),
        tertiary = Color(0xFFBFBFBF),
        onTertiary = Color(0xFFFF0000),
        tertiaryContainer = Color(0xFFBFBFBF),
        onTertiaryContainer = Color(0xFFFF0000),
        background = Color(0xFF212121),
        onBackground = Color(0xFFFFFFFF),
        surface = Color(0xFF212121),
        onSurface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFF4D4D4D),
        onSurfaceVariant = Color(0xFFD849454E),
        surfaceTint = Color(0xFFFF0000),
        inverseSurface = Color(0xFF424242),
        inverseOnSurface = Color(0xFFFAFAFA),
        outline = Color(0xFFFF0000),
    )
}

/** Colors for Green Apple theme. Original by CarlosEsco, Jays2Kings and CrepeTF. */
private object GreenAppleColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFF7ADB8F),
        onPrimary = Color(0xFF003917),
        primaryContainer = Color(0xFF017737),
        onPrimaryContainer = Color(0xFFFFFFFF),
        secondary = Color(0xFF7ADB8F),
        onSecondary = Color(0xFF003917),
        secondaryContainer = Color(0xFF017737),
        onSecondaryContainer = Color(0xFFFFFFFF),
        tertiary = Color(0xFFFFB3AC),
        onTertiary = Color(0xFF680008),
        tertiaryContainer = Color(0xFFC7282A),
        onTertiaryContainer = Color(0xFFFFFFFF),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF0F1510),
        onBackground = Color(0xFFDFE4DB),
        surface = Color(0xFF0F1510),
        onSurface = Color(0xFFDFE4DB),
        surfaceVariant = Color(0xFF3F493F),
        onSurfaceVariant = Color(0xFFBECABC),
        outline = Color(0xFF889487),
        outlineVariant = Color(0xFF3F493F),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFFDFE4DB),
        inverseOnSurface = Color(0xFF2C322C),
        inversePrimary = Color(0xFF006D32),
        surfaceDim = Color(0xFF0F1510),
        surfaceBright = Color(0xFF353B35),
        surfaceContainerLowest = Color(0xFF0A0F0B),
        surfaceContainerLow = Color(0xFF181D18),
        surfaceContainer = Color(0xFF1C211C),
        surfaceContainerHigh = Color(0xFF262B26),
        surfaceContainerHighest = Color(0xFF313630),
    )

    val light = lightColorScheme(
        primary = Color(0xFF005927),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFF188140),
        onPrimaryContainer = Color(0xFFFFFFFF),
        secondary = Color(0xFF005927),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFF97F7A9),
        onSecondaryContainer = Color(0xFF000000),
        tertiary = Color(0xFF9D0012),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFD33131),
        onTertiaryContainer = Color(0xFFFFFFFF),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFF6FBF2),
        onBackground = Color(0xFF181D18),
        surface = Color(0xFFF6FBF2),
        onSurface = Color(0xFF181D18),
        surfaceVariant = Color(0xFFDAE6D7),
        onSurfaceVariant = Color(0xFF3F493F),
        outline = Color(0xFF6F7A6E),
        outlineVariant = Color(0xFFBECABC),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFF2C322C),
        inverseOnSurface = Color(0xFFEDF2E9),
        inversePrimary = Color(0xFF7ADB8F),
        surfaceDim = Color(0xFFD6DCD3),
        surfaceBright = Color(0xFFF6FBF2),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF0F5EC),
        surfaceContainer = Color(0xFFEAEFE6),
        surfaceContainerHigh = Color(0xFFE4EAE1),
        surfaceContainerHighest = Color(0xFFDFE4DB),
    )
}

/** Colors for Lavender theme. Color scheme by Osyx. */
private object LavenderColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFFA177FF),
        onPrimary = Color(0xFF3D0090),
        primaryContainer = Color(0xFFA177FF),
        onPrimaryContainer = Color(0xFFFFFFFF),
        secondary = Color(0xFFA177FF),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFF423271),
        onSecondaryContainer = Color(0xFFA177FF),
        tertiary = Color(0xFFCDBDFF),
        onTertiary = Color(0xFF360096),
        tertiaryContainer = Color(0xFF5512D8),
        onTertiaryContainer = Color(0xFFEFE6FF),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF111129),
        onBackground = Color(0xFFE7E0EC),
        surface = Color(0xFF111129),
        onSurface = Color(0xFFE7E0EC),
        surfaceVariant = Color(0xFF3D2F6B),
        onSurfaceVariant = Color(0xFFCBC3D6),
        outline = Color(0xFF958E9F),
        outlineVariant = Color(0xFF4A4453),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFFE7E0EC),
        inverseOnSurface = Color(0xFF322F38),
        inversePrimary = Color(0xFF6D41C8),
        surfaceDim = Color(0xFF111129),
        surfaceBright = Color(0xFF3B3841),
        surfaceContainerLowest = Color(0xFF15132D),
        surfaceContainerLow = Color(0xFF171531),
        surfaceContainer = Color(0xFF1D193B),
        surfaceContainerHigh = Color(0xFF241F41),
        surfaceContainerHighest = Color(0xFF282446),
    )

    val light = lightColorScheme(
        primary = Color(0xFF6D41C8),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFF7B46AF),
        onPrimaryContainer = Color(0xFF130038),
        secondary = Color(0xFF7B46AF),
        onSecondary = Color(0xFFEDE2FF),
        secondaryContainer = Color(0xFFC9B0E6),
        onSecondaryContainer = Color(0xFF7B46AF),
        tertiary = Color(0xFFEDE2FF),
        onTertiary = Color(0xFF7B46AF),
        tertiaryContainer = Color(0xFF6D3BF0),
        onTertiaryContainer = Color(0xFFFFFFFF),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFEDE2FF),
        onBackground = Color(0xFF1D1A22),
        surface = Color(0xFFEDE2FF),
        onSurface = Color(0xFF1D1A22),
        surfaceVariant = Color(0xFFE4D5F8),
        onSurfaceVariant = Color(0xFF4A4453),
        outline = Color(0xFF7B7485),
        outlineVariant = Color(0xFFCBC3D6),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFF322F38),
        inverseOnSurface = Color(0xFFF5EEFA),
        inversePrimary = Color(0xFFA177FF),
        surfaceDim = Color(0xFFDED7E3),
        surfaceBright = Color(0xFFEDE2FF),
        surfaceContainerLowest = Color(0xFFDACCEC),
        surfaceContainerLow = Color(0xFFDED0F1),
        surfaceContainer = Color(0xFFE4D5F8),
        surfaceContainerHigh = Color(0xFFEADCFD),
        surfaceContainerHighest = Color(0xFFEEE2FF),
    )
}

/** Colors for Matrix theme. Original color scheme by LuftVerbot. */
private object MatrixColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFF00FF00),
        onPrimary = Color(0xFFFAFAFA),
        primaryContainer = Color(0xFF00FF00),
        onPrimaryContainer = Color(0xFFFAFAFA),
        secondary = Color(0xFF00FF00),
        onSecondary = Color(0xFFFAFAFA),
        secondaryContainer = Color(0xFF00FF00),
        onSecondaryContainer = Color(0xFFFAFAFA),
        tertiary = Color(0xFFFFFFFF),
        onTertiary = Color(0xFF00FF00),
        tertiaryContainer = Color(0xFFFFFFFF),
        onTertiaryContainer = Color(0xFF00FF00),
        background = Color(0xFF111111),
        onBackground = Color(0xFFFFFFFF),
        surface = Color(0xFF111111),
        onSurface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFF212121),
        onSurfaceVariant = Color(0xFFD8FFFFFF),
        surfaceTint = Color(0xFF00FF00),
        inverseSurface = Color(0xFFFAFAFA),
        inverseOnSurface = Color(0xFF313131),
        outline = Color(0xFF00FF00),
        inversePrimary = Color(0xFF007700),
    )

    val light = lightColorScheme(
        primary = Color(0xFF00FF00),
        onPrimary = Color(0xFF000000),
        primaryContainer = Color(0xFF00FF00),
        onPrimaryContainer = Color(0xFF000000),
        secondary = Color(0xFF00FF00),
        onSecondary = Color(0xFF000000),
        secondaryContainer = Color(0xFF00FF00),
        onSecondaryContainer = Color(0xFF000000),
        tertiary = Color(0xFF000000),
        onTertiary = Color(0xFF00FF00),
        tertiaryContainer = Color(0xFF000000),
        onTertiaryContainer = Color(0xFF00FF00),
        background = Color(0xFF000000),
        onBackground = Color(0xFFFFFFFF),
        surface = Color(0xFF000000),
        onSurface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFF111111),
        onSurfaceVariant = Color(0xFFD849454E),
        surfaceTint = Color(0xFF00FF00),
        inverseSurface = Color(0xFF424242),
        inverseOnSurface = Color(0xFFFAFAFA),
        outline = Color(0xFF00FF00),
        inversePrimary = Color(0xFF007700),
    )
}

/** Colors for Midnight Dusk theme. Original color scheme by CrepeTF. */
private object MidnightDuskColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFFF02475),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFBD1C5C),
        onPrimaryContainer = Color(0xFFFFFFFF),
        inversePrimary = Color(0xFFF02475),
        secondary = Color(0xFFF02475),
        onSecondary = Color(0xFF16151D),
        secondaryContainer = Color(0xFF66183C),
        onSecondaryContainer = Color(0xFFF02475),
        tertiary = Color(0xFF55971C),
        onTertiary = Color(0xFF16151D),
        tertiaryContainer = Color(0xFF386412),
        onTertiaryContainer = Color(0xFFE5E1E5),
        background = Color(0xFF16151D),
        onBackground = Color(0xFFE5E1E5),
        surface = Color(0xFF16151D),
        onSurface = Color(0xFFE5E1E5),
        surfaceVariant = Color(0xFF281624),
        onSurfaceVariant = Color(0xFFD6C1C4),
        surfaceTint = Color(0xFFF02475),
        inverseSurface = Color(0xFF333043),
        inverseOnSurface = Color(0xFFFFFFFF),
        outline = Color(0xFF9F8C8F),
        surfaceContainerLowest = Color(0xFF221320),
        surfaceContainerLow = Color(0xFF251522),
        surfaceContainer = Color(0xFF281624),
        surfaceContainerHigh = Color(0xFF2D1C2A),
        surfaceContainerHighest = Color(0xFF2F1F2C),
    )

    val light = lightColorScheme(
        primary = Color(0xFFBB0054),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFD9E1),
        onPrimaryContainer = Color(0xFF3F0017),
        inversePrimary = Color(0xFFFFB1C4),
        secondary = Color(0xFFBB0054),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFEFBAD4),
        onSecondaryContainer = Color(0xFFD1377C),
        tertiary = Color(0xFF006638),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFF00894B),
        onTertiaryContainer = Color(0xFF2D1600),
        background = Color(0xFFFFFBFF),
        onBackground = Color(0xFF1C1B1F),
        surface = Color(0xFFFFFBFF),
        onSurface = Color(0xFF1C1B1F),
        surfaceVariant = Color(0xFFF9E6F1),
        onSurfaceVariant = Color(0xFF524346),
        surfaceTint = Color(0xFFBB0054),
        inverseSurface = Color(0xFF313033),
        inverseOnSurface = Color(0xFFF4F0F4),
        outline = Color(0xFF847376),
        surfaceContainerLowest = Color(0xFFDAC0CD),
        surfaceContainerLow = Color(0xFFE8D1DD),
        surfaceContainer = Color(0xFFF9E6F1),
        surfaceContainerHigh = Color(0xFFFCF3F8),
        surfaceContainerHighest = Color(0xFFFEF9FC),
    )
}

/** Colors for Mocha theme. M3 colors generated by Material Theme Builder. */
private object MochaColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFFFFB77F),
        onPrimary = Color(0xFF4E2600),
        primaryContainer = Color(0xFF6C3A08),
        onPrimaryContainer = Color(0xFFFFDCC3),
        secondary = Color(0xFFF6BC70),
        onSecondary = Color(0xFF462B00),
        secondaryContainer = Color(0xFF643F00),
        onSecondaryContainer = Color(0xFFFFDDB6),
        tertiary = Color(0xFFAED18D),
        onTertiary = Color(0xFF1C3704),
        tertiaryContainer = Color(0xFF314E19),
        onTertiaryContainer = Color(0xFFC9EEA7),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF19120C),
        onBackground = Color(0xFFEFDFD6),
        surface = Color(0xFF19120D),
        onSurface = Color(0xFFF0DFD6),
        surfaceVariant = Color(0xFF52443C),
        onSurfaceVariant = Color(0xFFD7C3B8),
        outline = Color(0xFF9F8D83),
        outlineVariant = Color(0xFF52443C),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFFF0DFD6),
        inverseOnSurface = Color(0xFF382F28),
        inversePrimary = Color(0xFF89511F),
        surfaceDim = Color(0xFF19120D),
        surfaceBright = Color(0xFF413731),
        surfaceContainerLowest = Color(0xFF140D08),
        surfaceContainerLow = Color(0xFF221A14),
        surfaceContainer = Color(0xFF261E18),
        surfaceContainerHigh = Color(0xFF312822),
        surfaceContainerHighest = Color(0xFF3C332D),
    )

    val light = lightColorScheme(
        primary = Color(0xFF89511F),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFDCC3),
        onPrimaryContainer = Color(0xFF2F1500),
        secondary = Color(0xFF815511),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFFDDB6),
        onSecondaryContainer = Color(0xFF2A1800),
        tertiary = Color(0xFF48672E),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFC9EEA7),
        onTertiaryContainer = Color(0xFF0C2000),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFFFF8F5),
        onBackground = Color(0xFF221A14),
        surface = Color(0xFFFFF8F5),
        onSurface = Color(0xFF221A14),
        surfaceVariant = Color(0xFFF4DED3),
        onSurfaceVariant = Color(0xFF52443C),
        outline = Color(0xFF84746A),
        outlineVariant = Color(0xFFD7C3B8),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFF382F28),
        inverseOnSurface = Color(0xFFFEEEE4),
        inversePrimary = Color(0xFFFFB77F),
        surfaceDim = Color(0xFFE7D7CE),
        surfaceBright = Color(0xFFFFF8F5),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFFF1E9),
        surfaceContainer = Color(0xFFFBEBE1),
        surfaceContainerHigh = Color(0xFFF5E5DC),
        surfaceContainerHighest = Color(0xFFF0DFD6),
    )
}

/**
 * Colors for the Monochrome theme (black / white / grey). No external credit
 * in Komikku.
 */
private object MonochromeColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFFFFFFFF),
        onPrimary = Color(0xFF000000),
        primaryContainer = Color(0xFFFFFFFF),
        onPrimaryContainer = Color(0xFF000000),
        secondary = Color(0xFFFFFFFF),
        onSecondary = Color(0xFF000000),
        secondaryContainer = Color(0xFF777777),
        onSecondaryContainer = Color(0xFF000000),
        tertiary = Color(0xFF777777),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFFFFF),
        onTertiaryContainer = Color(0xFF000000),
        error = Color(0xFFFFFFFF),
        onError = Color(0xFF000000),
        errorContainer = Color(0xFFFFFFFF),
        onErrorContainer = Color(0xFF000000),
        background = Color(0xFF000000),
        onBackground = Color(0xFFFFFFFF),
        surface = Color(0xFF000000),
        onSurface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFF000000),
        onSurfaceVariant = Color(0xFFFFFFFF),
        outline = Color(0xFFFFFFFF),
        outlineVariant = Color(0xFFFFFFFF),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFFFFFFFF),
        inverseOnSurface = Color(0xFF000000),
        inversePrimary = Color(0xFF000000),
        surfaceDim = Color(0xFF000000),
        surfaceBright = Color(0xFFFFFFFF),
        surfaceContainerLowest = Color(0xFF000000),
        surfaceContainerLow = Color(0xFF000000),
        surfaceContainer = Color(0xFF000000),
        surfaceContainerHigh = Color(0xFF000000),
        surfaceContainerHighest = Color(0xFF000000),
    )

    val light = lightColorScheme(
        primary = Color(0xFF000000),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFF000000),
        onPrimaryContainer = Color(0xFFFFFFFF),
        secondary = Color(0xFF000000),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFF888888),
        onSecondaryContainer = Color(0xFFFFFFFF),
        tertiary = Color(0xFF888888),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFF000000),
        onTertiaryContainer = Color(0xFFFFFFFF),
        error = Color(0xFF000000),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFF000000),
        onErrorContainer = Color(0xFFFFFFFF),
        background = Color(0xFFFFFFFF),
        onBackground = Color(0xFF000000),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF000000),
        surfaceVariant = Color(0xFFFFFFFF),
        onSurfaceVariant = Color(0xFF000000),
        outline = Color(0xFF000000),
        outlineVariant = Color(0xFF000000),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFF000000),
        inverseOnSurface = Color(0xFFFFFFFF),
        inversePrimary = Color(0xFFFFFFFF),
        surfaceDim = Color(0xFFFFFFFF),
        surfaceBright = Color(0xFFFFFFFF),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFFFFFF),
        surfaceContainer = Color(0xFFFFFFFF),
        surfaceContainerHigh = Color(0xFFFFFFFF),
        surfaceContainerHighest = Color(0xFFFFFFFF),
    )
}

/** Colors for Nord theme. https://www.nordtheme.com/docs/colors-and-palettes */
private object NordColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFF88C0D0),
        onPrimary = Color(0xFF2E3440),
        primaryContainer = Color(0xFF88C0D0),
        onPrimaryContainer = Color(0xFF2E3440),
        inversePrimary = Color(0xFF397E91),
        secondary = Color(0xFF81A1C1),
        onSecondary = Color(0xFF2E3440),
        secondaryContainer = Color(0xFF506275),
        onSecondaryContainer = Color(0xFF88C0D0),
        tertiary = Color(0xFF5E81AC),
        onTertiary = Color(0xFF000000),
        tertiaryContainer = Color(0xFF5E81AC),
        onTertiaryContainer = Color(0xFF000000),
        background = Color(0xFF2E3440),
        onBackground = Color(0xFFECEFF4),
        surface = Color(0xFF2E3440),
        onSurface = Color(0xFFECEFF4),
        surfaceVariant = Color(0xFF414C5C),
        onSurfaceVariant = Color(0xFFECEFF4),
        surfaceTint = Color(0xFF88C0D0),
        inverseSurface = Color(0xFFD8DEE9),
        inverseOnSurface = Color(0xFF2E3440),
        outline = Color(0xFF6D717B),
        outlineVariant = Color(0xFF90939A),
        onError = Color(0xFF2E3440),
        errorContainer = Color(0xFFBF616A),
        onErrorContainer = Color(0xFF000000),
        surfaceContainerLowest = Color(0xFF373F4D),
        surfaceContainerLow = Color(0xFF3E4756),
        surfaceContainer = Color(0xFF414C5C),
        surfaceContainerHigh = Color(0xFF4E5766),
        surfaceContainerHighest = Color(0xFF505968),
    )

    val light = lightColorScheme(
        primary = Color(0xFF5E81AC),
        onPrimary = Color(0xFF000000),
        primaryContainer = Color(0xFF5E81AC),
        onPrimaryContainer = Color(0xFF000000),
        inversePrimary = Color(0xFF8CA8CD),
        secondary = Color(0xFF81A1C1),
        onSecondary = Color(0xFF2E3440),
        secondaryContainer = Color(0xFF91B4D7),
        onSecondaryContainer = Color(0xFF2E3440),
        tertiary = Color(0xFF88C0D0),
        onTertiary = Color(0xFF2E3440),
        tertiaryContainer = Color(0xFF88C0D0),
        onTertiaryContainer = Color(0xFF2E3440),
        background = Color(0xFFECEFF4),
        onBackground = Color(0xFF2E3440),
        surface = Color(0xFFE5E9F0),
        onSurface = Color(0xFF2E3440),
        surfaceVariant = Color(0xFFDAE0EA),
        onSurfaceVariant = Color(0xFF2E3440),
        surfaceTint = Color(0xFF5E81AC),
        inverseSurface = Color(0xFF3B4252),
        inverseOnSurface = Color(0xFFECEFF4),
        outline = Color(0xFF2E3440),
        onError = Color(0xFFECEFF4),
        errorContainer = Color(0xFFBF616A),
        onErrorContainer = Color(0xFF000000),
        surfaceContainerLowest = Color(0xFFD1D7E0),
        surfaceContainerLow = Color(0xFFD6DCE6),
        surfaceContainer = Color(0xFFDAE0EA),
        surfaceContainerHigh = Color(0xFFE9EDF3),
        surfaceContainerHighest = Color(0xFFF2F4F8),
    )
}

/** Colors for Sapphire theme. Original color scheme by LuftVerbot. */
private object SapphireColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFF1E88E5),
        onPrimary = Color(0xFFFAFAFA),
        primaryContainer = Color(0xFF1E88E5),
        onPrimaryContainer = Color(0xFFFAFAFA),
        inversePrimary = Color(0xFF2979FF),
        secondary = Color(0xFF1E88E5),
        onSecondary = Color(0xFFFAFAFA),
        secondaryContainer = Color(0xFF1E88E5),
        onSecondaryContainer = Color(0xFFFAFAFA),
        tertiary = Color(0xFF212121),
        onTertiary = Color(0xFF1E88E5),
        tertiaryContainer = Color(0xFF212121),
        onTertiaryContainer = Color(0xFF1E88E5),
        background = Color(0xFF212121),
        onBackground = Color(0xFFFFFFFF),
        surface = Color(0xFF212121),
        onSurface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFF424242),
        onSurfaceVariant = Color(0xFFD8FFFFFF),
        surfaceTint = Color(0xFF1E88E5),
        inverseSurface = Color(0xFFFAFAFA),
        inverseOnSurface = Color(0xFF313131),
        outline = Color(0xFF1E88E5),
    )

    val light = lightColorScheme(
        primary = Color(0xFF1E88E5),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFF1E88E5),
        onPrimaryContainer = Color(0xFFFFFFFF),
        inversePrimary = Color(0xFF2979FF),
        secondary = Color(0xFF1E88E5),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFF1E88E5),
        onSecondaryContainer = Color(0xFFFFFFFF),
        tertiary = Color(0xFFE1F5FE),
        onTertiary = Color(0xFF1E88E5),
        tertiaryContainer = Color(0xFFE1F5FE),
        onTertiaryContainer = Color(0xFF1E88E5),
        background = Color(0xFFFFFFFF),
        onBackground = Color(0xFF212121),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF212121),
        surfaceVariant = Color(0xFFB3E5FC),
        onSurfaceVariant = Color(0xFFD849454E),
        surfaceTint = Color(0xFF1E88E5),
        inverseSurface = Color(0xFF424242),
        inverseOnSurface = Color(0xFFFAFAFA),
        outline = Color(0xFF1E88E5),
    )
}

/** Colors for Strawberry Daiquiri theme. Original color scheme by Soitora. */
private object StrawberryColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFFFFB2B8),
        onPrimary = Color(0xFF67001D),
        primaryContainer = Color(0xFFD53855),
        onPrimaryContainer = Color(0xFFFFFFFF),
        secondary = Color(0xFFED4A65),
        onSecondary = Color(0xFF201A1A),
        secondaryContainer = Color(0xFF91002A),
        onSecondaryContainer = Color(0xFFFFFFFF),
        tertiary = Color(0xFFE8C08E),
        onTertiary = Color(0xFF201A1A),
        tertiaryContainer = Color(0xFF775930),
        onTertiaryContainer = Color(0xFFFFF7F1),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF201A1A),
        onBackground = Color(0xFFF7DCDD),
        surface = Color(0xFF201A1A),
        onSurface = Color(0xFFF7DCDD),
        surfaceVariant = Color(0xFF322727),
        onSurfaceVariant = Color(0xFFE1BEC0),
        outline = Color(0xFFA9898B),
        outlineVariant = Color(0xFF594042),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFFF7DCDD),
        inverseOnSurface = Color(0xFF3D2C2D),
        inversePrimary = Color(0xFFB61F40),
        surfaceDim = Color(0xFF1D1011),
        surfaceBright = Color(0xFF463536),
        surfaceContainerLowest = Color(0xFF2C2222),
        surfaceContainerLow = Color(0xFF302525),
        surfaceContainer = Color(0xFF322727),
        surfaceContainerHigh = Color(0xFF3C2F2F),
        surfaceContainerHighest = Color(0xFF463737),
    )

    val light = lightColorScheme(
        primary = Color(0xFFA10833),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFD53855),
        onPrimaryContainer = Color(0xFFFFFFFF),
        secondary = Color(0xFFA10833),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD53855),
        onSecondaryContainer = Color(0xFFF6EAED),
        tertiary = Color(0xFF5F441D),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFF87683D),
        onTertiaryContainer = Color(0xFFFFFFFF),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFFAFAFA),
        onBackground = Color(0xFF261819),
        surface = Color(0xFFFAFAFA),
        onSurface = Color(0xFF261819),
        surfaceVariant = Color(0xFFF6EAED),
        onSurfaceVariant = Color(0xFF594042),
        outline = Color(0xFF8D7071),
        outlineVariant = Color(0xFFE1BEC0),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFF3D2C2D),
        inverseOnSurface = Color(0xFFFFECED),
        inversePrimary = Color(0xFFFFB2B8),
        surfaceDim = Color(0xFFEED4D5),
        surfaceBright = Color(0xFFFFF8F7),
        surfaceContainerLowest = Color(0xFFF7DCDD),
        surfaceContainerLow = Color(0xFFFDE2E3),
        surfaceContainer = Color(0xFFF6EAED),
        surfaceContainerHigh = Color(0xFFFFF0F0),
        surfaceContainerHighest = Color(0xFFFFFFFF),
    )
}

/** Colors for Teal Turqoise theme. No external credit in Komikku. */
private object TealTurqoiseColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFF40E0D0),
        onPrimary = Color(0xFF000000),
        primaryContainer = Color(0xFF40E0D0),
        onPrimaryContainer = Color(0xFF000000),
        inversePrimary = Color(0xFF008080),
        secondary = Color(0xFF40E0D0),
        onSecondary = Color(0xFF000000),
        secondaryContainer = Color(0xFF18544E),
        onSecondaryContainer = Color(0xFF40E0D0),
        tertiary = Color(0xFFBF1F2F),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFF200508),
        onTertiaryContainer = Color(0xFFBF1F2F),
        background = Color(0xFF202125),
        onBackground = Color(0xFFDFDEDA),
        surface = Color(0xFF202125),
        onSurface = Color(0xFFDFDEDA),
        surfaceVariant = Color(0xFF233133),
        onSurfaceVariant = Color(0xFFDFDEDA),
        surfaceTint = Color(0xFF40E0D0),
        inverseSurface = Color(0xFFDFDEDA),
        inverseOnSurface = Color(0xFF202125),
        outline = Color(0xFF899391),
        surfaceContainerLowest = Color(0xFF202C2E),
        surfaceContainerLow = Color(0xFF222F31),
        surfaceContainer = Color(0xFF233133),
        surfaceContainerHigh = Color(0xFF28383A),
        surfaceContainerHighest = Color(0xFF2F4244),
    )

    val light = lightColorScheme(
        primary = Color(0xFF008080),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFF008080),
        onPrimaryContainer = Color(0xFFFFFFFF),
        inversePrimary = Color(0xFF40E0D0),
        secondary = Color(0xFF008080),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFCFE5E4),
        onSecondaryContainer = Color(0xFF008080),
        tertiary = Color(0xFFFF7F7F),
        onTertiary = Color(0xFF000000),
        tertiaryContainer = Color(0xFF2A1616),
        onTertiaryContainer = Color(0xFFFF7F7F),
        background = Color(0xFFFAFAFA),
        onBackground = Color(0xFF050505),
        surface = Color(0xFFFAFAFA),
        onSurface = Color(0xFF050505),
        surfaceVariant = Color(0xFFEBF3F1),
        onSurfaceVariant = Color(0xFF050505),
        surfaceTint = Color(0xFFBFDFDF),
        inverseSurface = Color(0xFF050505),
        inverseOnSurface = Color(0xFFFAFAFA),
        outline = Color(0xFF6F7977),
        surfaceContainerLowest = Color(0xFFE1E9E7),
        surfaceContainerLow = Color(0xFFE6EEEC),
        surfaceContainer = Color(0xFFEBF3F1),
        surfaceContainerHigh = Color(0xFFF0F8F6),
        surfaceContainerHighest = Color(0xFFF7FFFD),
    )
}

/** Colors for Tidal Wave theme. Original color scheme by NahutabDevelop. */
private object TidalWaveColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFF5ED4FC),
        onPrimary = Color(0xFF003544),
        primaryContainer = Color(0xFF004D61),
        onPrimaryContainer = Color(0xFFB8EAFF),
        inversePrimary = Color(0xFFA12B03),
        secondary = Color(0xFF5ED4FC),
        onSecondary = Color(0xFF003544),
        secondaryContainer = Color(0xFF004D61),
        onSecondaryContainer = Color(0xFFB8EAFF),
        tertiary = Color(0xFF92F7BC),
        onTertiary = Color(0xFF001C3B),
        tertiaryContainer = Color(0xFFC3FADA),
        onTertiaryContainer = Color(0xFF78FFD6),
        background = Color(0xFF001C3B),
        onBackground = Color(0xFFD5E3FF),
        surface = Color(0xFF001C3B),
        onSurface = Color(0xFFD5E3FF),
        surfaceVariant = Color(0xFF082B4B),
        onSurfaceVariant = Color(0xFFBFC8CC),
        surfaceTint = Color(0xFF5ED4FC),
        inverseSurface = Color(0xFFFFE3C4),
        inverseOnSurface = Color(0xFF001C3B),
        outline = Color(0xFF8A9296),
        surfaceContainerLowest = Color(0xFF072642),
        surfaceContainerLow = Color(0xFF072947),
        surfaceContainer = Color(0xFF082B4B),
        surfaceContainerHigh = Color(0xFF093257),
        surfaceContainerHighest = Color(0xFF0A3861),
    )

    val light = lightColorScheme(
        primary = Color(0xFF006780),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFB4D4DF),
        onPrimaryContainer = Color(0xFF001F28),
        inversePrimary = Color(0xFFFF987F),
        secondary = Color(0xFF006780),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFF9AE1FF),
        onSecondaryContainer = Color(0xFF001F28),
        tertiary = Color(0xFF92F7BC),
        onTertiary = Color(0xFF001C3B),
        tertiaryContainer = Color(0xFFC3FADA),
        onTertiaryContainer = Color(0xFF78FFD6),
        background = Color(0xFFFDFBFF),
        onBackground = Color(0xFF001C3B),
        surface = Color(0xFFFDFBFF),
        onSurface = Color(0xFF001C3B),
        surfaceVariant = Color(0xFFE8EFF5),
        onSurfaceVariant = Color(0xFF40484C),
        surfaceTint = Color(0xFF006780),
        inverseSurface = Color(0xFF020400),
        inverseOnSurface = Color(0xFFFFE3C4),
        outline = Color(0xFF70787C),
        surfaceContainerLowest = Color(0xFFE2E8EC),
        surfaceContainerLow = Color(0xFFE5ECF1),
        surfaceContainer = Color(0xFFE8EFF5),
        surfaceContainerHigh = Color(0xFFEDF4FA),
        surfaceContainerHighest = Color(0xFFF5FAFF),
    )
}

/** Colors for Yin & Yang theme. Original color scheme by Riztard. */
private object YinYangColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFFFFFFFF),
        onPrimary = Color(0xFF5A5A5A),
        primaryContainer = Color(0xFFFFFFFF),
        onPrimaryContainer = Color(0xFF000000),
        inversePrimary = Color(0xFFCECECE),
        secondary = Color(0xFFFFFFFF),
        onSecondary = Color(0xFF5A5A5A),
        secondaryContainer = Color(0xFF717171),
        onSecondaryContainer = Color(0xFFE4E4E4),
        tertiary = Color(0xFF000000),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFF00419E),
        onTertiaryContainer = Color(0xFFD8E2FF),
        background = Color(0xFF1E1E1E),
        onBackground = Color(0xFFE6E6E6),
        surface = Color(0xFF1E1E1E),
        onSurface = Color(0xFFE6E6E6),
        surfaceVariant = Color(0xFF313131),
        onSurfaceVariant = Color(0xFFD1D1D1),
        surfaceTint = Color(0xFFFFFFFF),
        inverseSurface = Color(0xFFE6E6E6),
        inverseOnSurface = Color(0xFF1E1E1E),
        outline = Color(0xFF999999),
        surfaceContainerLowest = Color(0xFF2A2A2A),
        surfaceContainerLow = Color(0xFF2D2D2D),
        surfaceContainer = Color(0xFF313131),
        surfaceContainerHigh = Color(0xFF383838),
        surfaceContainerHighest = Color(0xFF3F3F3F),
    )

    val light = lightColorScheme(
        primary = Color(0xFF000000),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFF000000),
        onPrimaryContainer = Color(0xFFFFFFFF),
        inversePrimary = Color(0xFFA6A6A6),
        secondary = Color(0xFF000000),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDDDDDD),
        onSecondaryContainer = Color(0xFF0C0C0C),
        tertiary = Color(0xFFFFFFFF),
        onTertiary = Color(0xFF000000),
        tertiaryContainer = Color(0xFFD8E2FF),
        onTertiaryContainer = Color(0xFF001947),
        background = Color(0xFFFDFDFD),
        onBackground = Color(0xFF222222),
        surface = Color(0xFFFDFDFD),
        onSurface = Color(0xFF222222),
        surfaceVariant = Color(0xFFE8E8E8),
        onSurfaceVariant = Color(0xFF515151),
        surfaceTint = Color(0xFF000000),
        inverseSurface = Color(0xFF333333),
        inverseOnSurface = Color(0xFFF4F4F4),
        outline = Color(0xFF838383),
        surfaceContainerLowest = Color(0xFFCFCFCF),
        surfaceContainerLow = Color(0xFFDADADA),
        surfaceContainer = Color(0xFFE8E8E8),
        surfaceContainerHigh = Color(0xFFECECEC),
        surfaceContainerHighest = Color(0xFFEFEFEF),
    )
}

/** Colors for Yotsuba theme. Original color scheme by ztimms73. */
private object YotsubaColorScheme {
    val dark = darkColorScheme(
        primary = Color(0xFFFFB59D),
        onPrimary = Color(0xFF5F1600),
        primaryContainer = Color(0xFF862200),
        onPrimaryContainer = Color(0xFFFFDBCF),
        inversePrimary = Color(0xFFAE3200),
        secondary = Color(0xFFFFB59D),
        onSecondary = Color(0xFF5F1600),
        secondaryContainer = Color(0xFF862200),
        onSecondaryContainer = Color(0xFFFFDBCF),
        tertiary = Color(0xFFD7C68D),
        onTertiary = Color(0xFF3A2F05),
        tertiaryContainer = Color(0xFF524619),
        onTertiaryContainer = Color(0xFFF5E2A7),
        background = Color(0xFF211A18),
        onBackground = Color(0xFFEDE0DD),
        surface = Color(0xFF211A18),
        onSurface = Color(0xFFEDE0DD),
        surfaceVariant = Color(0xFF332723),
        onSurfaceVariant = Color(0xFFD8C2BC),
        surfaceTint = Color(0xFFFFB59D),
        inverseSurface = Color(0xFFEDE0DD),
        inverseOnSurface = Color(0xFF211A18),
        outline = Color(0xFFA08C87),
        surfaceContainerLowest = Color(0xFF2E221F),
        surfaceContainerLow = Color(0xFF312521),
        surfaceContainer = Color(0xFF332723),
        surfaceContainerHigh = Color(0xFF413531),
        surfaceContainerHighest = Color(0xFF4C403D),
    )

    val light = lightColorScheme(
        primary = Color(0xFFAE3200),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFDBCF),
        onPrimaryContainer = Color(0xFF3B0A00),
        inversePrimary = Color(0xFFFFB59D),
        secondary = Color(0xFFAE3200),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFEBCDC2),
        onSecondaryContainer = Color(0xFF3B0A00),
        tertiary = Color(0xFF6B5E2F),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFF5E2A7),
        onTertiaryContainer = Color(0xFF231B00),
        background = Color(0xFFFCFCFC),
        onBackground = Color(0xFF211A18),
        surface = Color(0xFFFCFCFC),
        onSurface = Color(0xFF211A18),
        surfaceVariant = Color(0xFFF6EBE7),
        onSurfaceVariant = Color(0xFF53433F),
        surfaceTint = Color(0xFFAE3200),
        inverseSurface = Color(0xFF362F2D),
        inverseOnSurface = Color(0xFFFBEEEB),
        outline = Color(0xFF85736E),
        surfaceContainerLowest = Color(0xFFECE3E0),
        surfaceContainerLow = Color(0xFFF1E7E4),
        surfaceContainer = Color(0xFFF6EBE7),
        surfaceContainerHigh = Color(0xFFFAF4F2),
        surfaceContainerHighest = Color(0xFFFBF6F4),
    )
}

/** Shared [MaterialDynamicColors] accessor; the class is stateless per scheme. */
private val materialDynamicColors = MaterialDynamicColors()

/** Standard (design-as-specified) contrast; Komikku exposes no level control. */
private const val CUSTOM_CONTRAST_LEVEL = 0.0

/**
 * Generates the full M3 [ColorScheme] for [AppTheme.CUSTOM] from [seedArgb] and
 * [style], using the same Material Design algorithm Komikku's `materialKolor`
 * dependency wraps. Deterministic: the same seed + style + mode always yields
 * the same scheme.
 */
internal fun customColorScheme(
    seedArgb: Int,
    isDark: Boolean,
    style: CustomThemeStyle,
): ColorScheme {
    val hct = Hct.fromInt(seedArgb)
    val scheme: DynamicScheme = when (style) {
        CustomThemeStyle.TONAL_SPOT -> SchemeTonalSpot(hct, isDark, CUSTOM_CONTRAST_LEVEL)
        CustomThemeStyle.NEUTRAL -> SchemeNeutral(hct, isDark, CUSTOM_CONTRAST_LEVEL)
        CustomThemeStyle.VIBRANT -> SchemeVibrant(hct, isDark, CUSTOM_CONTRAST_LEVEL)
        CustomThemeStyle.EXPRESSIVE -> SchemeExpressive(hct, isDark, CUSTOM_CONTRAST_LEVEL)
        CustomThemeStyle.RAINBOW -> SchemeRainbow(hct, isDark, CUSTOM_CONTRAST_LEVEL)
        CustomThemeStyle.FRUIT_SALAD -> SchemeFruitSalad(hct, isDark, CUSTOM_CONTRAST_LEVEL)
        CustomThemeStyle.MONOCHROME -> SchemeMonochrome(hct, isDark, CUSTOM_CONTRAST_LEVEL)
        CustomThemeStyle.FIDELITY -> SchemeFidelity(hct, isDark, CUSTOM_CONTRAST_LEVEL)
        CustomThemeStyle.CONTENT -> SchemeContent(hct, isDark, CUSTOM_CONTRAST_LEVEL)
    }

    fun color(role: DynamicColor): Color = Color(role.getArgb(scheme))
    val d = materialDynamicColors
    return (if (isDark) darkColorScheme() else lightColorScheme()).copy(
        primary = color(d.primary()),
        onPrimary = color(d.onPrimary()),
        primaryContainer = color(d.primaryContainer()),
        onPrimaryContainer = color(d.onPrimaryContainer()),
        inversePrimary = color(d.inversePrimary()),
        secondary = color(d.secondary()),
        onSecondary = color(d.onSecondary()),
        secondaryContainer = color(d.secondaryContainer()),
        onSecondaryContainer = color(d.onSecondaryContainer()),
        tertiary = color(d.tertiary()),
        onTertiary = color(d.onTertiary()),
        tertiaryContainer = color(d.tertiaryContainer()),
        onTertiaryContainer = color(d.onTertiaryContainer()),
        background = color(d.background()),
        onBackground = color(d.onBackground()),
        surface = color(d.surface()),
        onSurface = color(d.onSurface()),
        surfaceVariant = color(d.surfaceVariant()),
        onSurfaceVariant = color(d.onSurfaceVariant()),
        surfaceTint = color(d.surfaceTint()),
        inverseSurface = color(d.inverseSurface()),
        inverseOnSurface = color(d.inverseOnSurface()),
        error = color(d.error()),
        onError = color(d.onError()),
        errorContainer = color(d.errorContainer()),
        onErrorContainer = color(d.onErrorContainer()),
        outline = color(d.outline()),
        outlineVariant = color(d.outlineVariant()),
        scrim = color(d.scrim()),
        surfaceBright = color(d.surfaceBright()),
        surfaceDim = color(d.surfaceDim()),
        surfaceContainer = color(d.surfaceContainer()),
        surfaceContainerHigh = color(d.surfaceContainerHigh()),
        surfaceContainerHighest = color(d.surfaceContainerHighest()),
        surfaceContainerLow = color(d.surfaceContainerLow()),
        surfaceContainerLowest = color(d.surfaceContainerLowest()),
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
    customSeed: Int = DefaultCustomSeedColor,
    customStyle: CustomThemeStyle = CustomThemeStyle.TONAL_SPOT,
): ColorScheme = appThemeScheme(appTheme, isDark, amoled, customSeed, customStyle) { dark ->
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (dark) DefaultColorScheme.dark else DefaultColorScheme.light
    }
}

/**
 * Context-free theme resolution. [dynamic] supplies the wallpaper-based scheme
 * for [AppTheme.MONET] (the only theme needing an Android `Context`), so tests
 * and non-Activity callers can resolve every other theme without one.
 */
internal fun appThemeScheme(
    appTheme: AppTheme,
    isDark: Boolean,
    amoled: Boolean,
    customSeed: Int = DefaultCustomSeedColor,
    customStyle: CustomThemeStyle = CustomThemeStyle.TONAL_SPOT,
    dynamic: (Boolean) -> ColorScheme = { dark ->
        if (dark) DefaultColorScheme.dark else DefaultColorScheme.light
    },
): ColorScheme {
    val scheme = when (appTheme) {
        AppTheme.DEFAULT -> if (isDark) DefaultColorScheme.dark else DefaultColorScheme.light

        AppTheme.MONET -> dynamic(isDark)

        AppTheme.CATPPUCCIN -> if (isDark) CatppuccinColorScheme.dark else CatppuccinColorScheme.light

        AppTheme.TAKO -> if (isDark) TakoColorScheme.dark else TakoColorScheme.light

        AppTheme.TOKYO_NIGHT -> if (isDark) TokyoNightColorScheme.dark else TokyoNightColorScheme.light

        AppTheme.TOKYO_NIGHT_PURPLE ->
            if (isDark) TokyoNightPurpleColorScheme.dark else TokyoNightPurpleColorScheme.light

        AppTheme.CLOUDFLARE -> if (isDark) CloudflareColorScheme.dark else CloudflareColorScheme.light

        AppTheme.COTTONCANDY -> if (isDark) CottoncandyColorScheme.dark else CottoncandyColorScheme.light

        AppTheme.DOOM -> if (isDark) DoomColorScheme.dark else DoomColorScheme.light

        AppTheme.GREEN_APPLE -> if (isDark) GreenAppleColorScheme.dark else GreenAppleColorScheme.light

        AppTheme.LAVENDER -> if (isDark) LavenderColorScheme.dark else LavenderColorScheme.light

        AppTheme.MATRIX -> if (isDark) MatrixColorScheme.dark else MatrixColorScheme.light

        AppTheme.MIDNIGHT_DUSK ->
            if (isDark) MidnightDuskColorScheme.dark else MidnightDuskColorScheme.light

        AppTheme.MOCHA -> if (isDark) MochaColorScheme.dark else MochaColorScheme.light

        AppTheme.MONOCHROME ->
            if (isDark) MonochromeColorScheme.dark else MonochromeColorScheme.light

        AppTheme.NORD -> if (isDark) NordColorScheme.dark else NordColorScheme.light

        AppTheme.SAPPHIRE -> if (isDark) SapphireColorScheme.dark else SapphireColorScheme.light

        AppTheme.STRAWBERRY_DAIQUIRI ->
            if (isDark) StrawberryColorScheme.dark else StrawberryColorScheme.light

        AppTheme.TEAL_TURQUOISE ->
            if (isDark) TealTurqoiseColorScheme.dark else TealTurqoiseColorScheme.light

        AppTheme.TIDAL_WAVE -> if (isDark) TidalWaveColorScheme.dark else TidalWaveColorScheme.light

        AppTheme.YIN_YANG -> if (isDark) YinYangColorScheme.dark else YinYangColorScheme.light

        AppTheme.YOTSUBA -> if (isDark) YotsubaColorScheme.dark else YotsubaColorScheme.light

        AppTheme.CUSTOM -> customColorScheme(customSeed, isDark, customStyle)
    }
    return if (isDark && amoled) scheme.toAmoled() else scheme
}
