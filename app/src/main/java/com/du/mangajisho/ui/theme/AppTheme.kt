package com.du.mangajisho.ui.theme

/**
 * Selectable colour theme. [MONET] is Android's dynamic/wallpaper colour and
 * is the app default; the others are fixed schemes ported from Komikku.
 */
enum class AppTheme(val displayName: String) {
    DEFAULT("Default"),
    MONET("Dynamic"),
    CATPPUCCIN("Catppuccin"),
    TAKO("Tako"),
}

/** Light/dark/system preference, mirroring Komikku's `ThemeMode`. */
enum class ThemeMode(val displayName: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}
