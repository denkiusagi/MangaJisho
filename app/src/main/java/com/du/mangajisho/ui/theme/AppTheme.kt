package com.du.mangajisho.ui.theme

/**
 * Selectable colour theme. [MONET] is Android's dynamic/wallpaper colour and
 * is the app default; the fixed schemes are ported 1:1 from Komikku
 * (`presentation/theme/colorscheme`, Apache-2.0 — see THIRD_PARTY_NOTICES), plus
 * [CUSTOM] which generates an M3 scheme from a user-picked seed colour and a
 * [CustomThemeStyle] (the same mechanism Komikku uses via `materialKolor`).
 */
enum class AppTheme(val displayName: String) {
    DEFAULT("Default"),
    MONET("Dynamic"),
    CUSTOM("Custom"),
    CATPPUCCIN("Catppuccin"),
    CLOUDFLARE("Cloudflare"),
    COTTONCANDY("Cottoncandy"),
    DOOM("Doom"),
    GREEN_APPLE("Green Apple"),
    LAVENDER("Lavender"),
    MATRIX("Matrix"),
    MIDNIGHT_DUSK("Midnight Dusk"),
    MOCHA("Mocha"),
    MONOCHROME("Monochrome"),
    NORD("Nord"),
    SAPPHIRE("Sapphire"),
    STRAWBERRY_DAIQUIRI("Strawberry Daiquiri"),
    TAKO("Tako"),
    TEAL_TURQUOISE("Teal Turquoise"),
    TIDAL_WAVE("Tidal Wave"),
    TOKYO_NIGHT("Tokyo Night"),
    TOKYO_NIGHT_PURPLE("Tokyo Night Purple"),
    YIN_YANG("Yin & Yang"),
    YOTSUBA("Yotsuba"),
}

/**
 * Palette style used to generate the [AppTheme.CUSTOM] scheme, mirroring the
 * `PaletteStyle` variants Komikku exposes. The names are the Material Design
 * "variant" names; changing one changes the character of every generated colour
 * while keeping the chosen seed hue.
 */
enum class CustomThemeStyle(val displayName: String) {
    TONAL_SPOT("Tonal spot"),
    NEUTRAL("Neutral"),
    VIBRANT("Vibrant"),
    EXPRESSIVE("Expressive"),
    RAINBOW("Rainbow"),
    FRUIT_SALAD("Fruit salad"),
    MONOCHROME("Monochrome"),
    FIDELITY("Fidelity"),
    CONTENT("Content"),
}

/** Default seed colour for [AppTheme.CUSTOM] (the app's own purple). */
val DefaultCustomSeedColor: Int = 0xFF6650A4.toInt()

/** Light/dark/system preference, mirroring Komikku's `ThemeMode`. */
enum class ThemeMode(val displayName: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}
