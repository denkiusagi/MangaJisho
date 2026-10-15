package com.du.mangajisho.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
fun MangaJishoTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    appTheme: AppTheme = AppTheme.MONET,
    amoled: Boolean = false,
    customColor: Int = DefaultCustomSeedColor,
    customThemeStyle: CustomThemeStyle = CustomThemeStyle.TONAL_SPOT,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val colorScheme = remember(appTheme, darkTheme, amoled, customColor, customThemeStyle) {
        appColorScheme(appTheme, darkTheme, amoled, context, customColor, customThemeStyle)
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
