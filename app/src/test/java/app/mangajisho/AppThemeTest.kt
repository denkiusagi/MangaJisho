package app.mangajisho

import androidx.compose.ui.graphics.toArgb
import app.mangajisho.ui.theme.AppTheme
import app.mangajisho.ui.theme.CustomThemeStyle
import app.mangajisho.ui.theme.TokyoNightColorScheme
import app.mangajisho.ui.theme.appThemeScheme
import app.mangajisho.ui.theme.customColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM checks for the fixed themes (including the Komikku ports), the Tokyo
 * Night palette, and the seed-based Custom theme generator. `appColorScheme`
 * itself needs an Android `Context` for Monet; [appThemeScheme] is the
 * context-free path exercised here.
 */
class AppThemeTest {

    private val seed = 0xFF6750A4.toInt()

    @Test
    fun everyThemeAndStyleHasADisplayName() {
        assertEquals(23, AppTheme.entries.size)
        assertEquals(9, CustomThemeStyle.entries.size)
        AppTheme.entries.forEach { assertTrue(it.displayName.isNotBlank()) }
        CustomThemeStyle.entries.forEach { assertTrue(it.displayName.isNotBlank()) }
        assertEquals(
            AppTheme.entries.size,
            AppTheme.entries.map { it.displayName }.toSet().size,
        )
        assertEquals(
            CustomThemeStyle.entries.size,
            CustomThemeStyle.entries.map { it.displayName }.toSet().size,
        )
    }

    @Test
    fun everyThemeResolvesOpaqueDarkAndLightSchemes() {
        AppTheme.entries.forEach { theme ->
            val dark = appThemeScheme(theme, isDark = true, amoled = false)
            val light = appThemeScheme(theme, isDark = false, amoled = false)
            listOf(dark, light).forEach { scheme ->
                listOf(scheme.primary, scheme.background, scheme.onSurface, scheme.error)
                    .forEach { color ->
                        assertEquals("$theme produced a translucent colour", 0xFF, color.toArgb() ushr 24)
                    }
            }
            assertNotEquals(
                "$theme has the same background in dark and light",
                dark.background.toArgb(),
                light.background.toArgb(),
            )
        }
    }

    @Test
    fun customSchemeIsDeterministic() {
        val a = customColorScheme(seed, isDark = false, CustomThemeStyle.TONAL_SPOT)
        val b = customColorScheme(seed, isDark = false, CustomThemeStyle.TONAL_SPOT)
        assertEquals(a.primary.toArgb(), b.primary.toArgb())
        assertEquals(a.onSurface.toArgb(), b.onSurface.toArgb())
    }

    @Test
    fun customSchemeDarkAndLightDiffer() {
        val dark = customColorScheme(seed, isDark = true, CustomThemeStyle.TONAL_SPOT)
        val light = customColorScheme(seed, isDark = false, CustomThemeStyle.TONAL_SPOT)
        assertNotEquals(dark.background.toArgb(), light.background.toArgb())
        assertNotEquals(dark.onSurface.toArgb(), light.onSurface.toArgb())
    }

    @Test
    fun paletteStyleChangesTheScheme() {
        val tonal = customColorScheme(seed, isDark = true, CustomThemeStyle.TONAL_SPOT)
        val vibrant = customColorScheme(seed, isDark = true, CustomThemeStyle.VIBRANT)
        assertNotEquals(tonal.primary.toArgb(), vibrant.primary.toArgb())
    }

    @Test
    fun seedColourChangesTheScheme() {
        val purple = customColorScheme(0xFF6750A4.toInt(), isDark = true, CustomThemeStyle.TONAL_SPOT)
        val green = customColorScheme(0xFF2E7D32.toInt(), isDark = true, CustomThemeStyle.TONAL_SPOT)
        assertNotEquals(purple.primary.toArgb(), green.primary.toArgb())
    }

    @Test
    fun monochromeStyleProducesGreyscalePrimaries() {
        val dark = customColorScheme(seed, isDark = true, CustomThemeStyle.MONOCHROME)
        val light = customColorScheme(seed, isDark = false, CustomThemeStyle.MONOCHROME)
        listOf(dark.primary, light.primary).forEach { color ->
            val argb = color.toArgb()
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            assertEquals("$color is not grey", r, g)
            assertEquals("$color is not grey", g, b)
        }
    }

    @Test
    fun tokyoNightHasThePortedColours() {
        // Night variant: dark base #1a1b26, blue #7aa2f7, fg #c0caf5.
        assertEquals(0xFF1A1B26.toInt(), TokyoNightColorScheme.dark.background.toArgb())
        assertEquals(0xFF7AA2F7.toInt(), TokyoNightColorScheme.dark.primary.toArgb())
        assertEquals(0xFFC0CAF5.toInt(), TokyoNightColorScheme.dark.onBackground.toArgb())
        assertEquals(0xFF1A1B26.toInt(), TokyoNightColorScheme.dark.onPrimary.toArgb())
        // Day variant.
        assertEquals(0xFFE1E2E7.toInt(), TokyoNightColorScheme.light.background.toArgb())
        assertEquals(0xFF2E7DE9.toInt(), TokyoNightColorScheme.light.primary.toArgb())
        assertNotEquals(
            TokyoNightColorScheme.dark.background.toArgb(),
            TokyoNightColorScheme.light.background.toArgb(),
        )
    }

    @Test
    fun tokyoNightPurplePutsTokyoNightPurpleInTheHighlightSlot() {
        val dark = appThemeScheme(AppTheme.TOKYO_NIGHT_PURPLE, isDark = true, amoled = false)
        // Purple #9d7cd8 (the palette's "Purple accent") is primary, not blue.
        assertEquals(0xFF9D7CD8.toInt(), dark.primary.toArgb())
        assertEquals(0xFF9D7CD8.toInt(), dark.surfaceTint.toArgb())
        // Same Night background and foreground as the blue Tokyo Night theme.
        assertEquals(0xFF1A1B26.toInt(), dark.background.toArgb())
        assertEquals(0xFFC0CAF5.toInt(), dark.onBackground.toArgb())
        // Container fills (e.g. the nav-bar highlight) are purple, not blue0.
        assertEquals(0xFF4A3B7A.toInt(), dark.secondaryContainer.toArgb())
        // Headings (secondary) are the palette purple too, not the blue theme's cyan.
        assertEquals(0xFF9D7CD8.toInt(), dark.secondary.toArgb())
        assertEquals(0xFFBB9AF7.toInt(), dark.tertiary.toArgb())

        val light = appThemeScheme(AppTheme.TOKYO_NIGHT_PURPLE, isDark = false, amoled = false)
        // Day purple #7847bd is primary in the light scheme.
        assertEquals(0xFF7847BD.toInt(), light.primary.toArgb())
        assertEquals(0xFFE1E2E7.toInt(), light.background.toArgb())
        // ...and the light headings are day purple, not the blue theme's cyan.
        assertEquals(0xFF7847BD.toInt(), light.secondary.toArgb())

        // Distinct from the blue Tokyo Night theme in both modes.
        assertNotEquals(
            appThemeScheme(AppTheme.TOKYO_NIGHT, isDark = true, amoled = false).primary.toArgb(),
            dark.primary.toArgb(),
        )
    }

    @Test
    fun komikkuThemesKeepTheirPortedPalettes() {
        // A representative Komikku-only theme must survive the port unchanged.
        val nordDark = appThemeScheme(AppTheme.NORD, isDark = true, amoled = false)
        assertEquals(0xFF2E3440.toInt(), nordDark.background.toArgb())
        assertEquals(0xFF88C0D0.toInt(), nordDark.primary.toArgb())

        val strawberryLight = appThemeScheme(AppTheme.STRAWBERRY_DAIQUIRI, isDark = false, amoled = false)
        assertEquals(0xFFFAFAFA.toInt(), strawberryLight.background.toArgb())
        assertEquals(0xFFA10833.toInt(), strawberryLight.primary.toArgb())

        val matrixDark = appThemeScheme(AppTheme.MATRIX, isDark = true, amoled = false)
        assertEquals(0xFF111111.toInt(), matrixDark.background.toArgb())
        assertEquals(0xFF00FF00.toInt(), matrixDark.primary.toArgb())
    }

    @Test
    fun amoledOnlyAffectsDarkSchemesAndForcesBlackSurfaces() {
        AppTheme.entries.forEach { theme ->
            val light = appThemeScheme(theme, isDark = false, amoled = true)
            val lightPlain = appThemeScheme(theme, isDark = false, amoled = false)
            assertEquals(lightPlain.background.toArgb(), light.background.toArgb())

            val dark = appThemeScheme(theme, isDark = true, amoled = true)
            assertEquals(0xFF000000.toInt(), dark.background.toArgb())
            assertEquals(0xFFFFFFFF.toInt(), dark.onBackground.toArgb())
        }
    }
}
