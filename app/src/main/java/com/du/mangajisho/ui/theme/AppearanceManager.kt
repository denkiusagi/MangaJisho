package com.du.mangajisho.ui.theme

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppearanceState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val appTheme: AppTheme = AppTheme.MONET,
    val amoled: Boolean = false,
    /** Search tab: paint the app theme background instead of the dictionary's. */
    val mainUseAppBackground: Boolean = true,
    /** OCR popup/bottom sheet: paint the app theme background instead of the dictionary's. */
    val popupUseAppBackground: Boolean = true,
    /** Draw a thin highlight-coloured outline around the popup / bottom sheet. */
    val dictionaryOutline: Boolean = false,
)

/**
 * Appearance settings (theme mode, colour theme, AMOLED) persisted in
 * `mangajisho_appearance` and exposed as a [StateFlow] so the root theme
 * recomposes the moment a value changes — no Activity recreate needed.
 */
class AppearanceManager(private val prefs: SharedPreferences) {
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppearanceState> = _state.asStateFlow()

    private fun load(): AppearanceState = AppearanceState(
        themeMode = enumOrDefault(prefs.getString(KEY_THEME_MODE, null), ThemeMode.SYSTEM),
        appTheme = enumOrDefault(prefs.getString(KEY_APP_THEME, null), AppTheme.MONET),
        amoled = prefs.getBoolean(KEY_AMOLED, false),
        mainUseAppBackground = prefs.getBoolean(KEY_MAIN_APP_BACKGROUND, true),
        popupUseAppBackground = prefs.getBoolean(KEY_POPUP_APP_BACKGROUND, true),
        dictionaryOutline = prefs.getBoolean(KEY_DICTIONARY_OUTLINE, false),
    )

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
        _state.value = _state.value.copy(themeMode = mode)
    }

    fun setAppTheme(theme: AppTheme) {
        prefs.edit().putString(KEY_APP_THEME, theme.name).apply()
        _state.value = _state.value.copy(appTheme = theme)
    }

    fun setAmoled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AMOLED, enabled).apply()
        _state.value = _state.value.copy(amoled = enabled)
    }

    fun setMainUseAppBackground(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_MAIN_APP_BACKGROUND, enabled).apply()
        _state.value = _state.value.copy(mainUseAppBackground = enabled)
    }

    fun setPopupUseAppBackground(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_POPUP_APP_BACKGROUND, enabled).apply()
        _state.value = _state.value.copy(popupUseAppBackground = enabled)
    }

    fun setDictionaryOutline(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DICTIONARY_OUTLINE, enabled).apply()
        _state.value = _state.value.copy(dictionaryOutline = enabled)
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, fallback: T): T =
        name?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: fallback

    companion object {
        const val PREFS_NAME = "mangajisho_appearance"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_APP_THEME = "app_theme"
        private const val KEY_AMOLED = "amoled"
        private const val KEY_MAIN_APP_BACKGROUND = "main_app_background"
        private const val KEY_POPUP_APP_BACKGROUND = "popup_app_background"
        private const val KEY_DICTIONARY_OUTLINE = "dictionary_outline"
    }
}
