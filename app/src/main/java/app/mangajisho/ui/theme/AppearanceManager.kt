package app.mangajisho.ui.theme

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How every screen transition animates when [AppearanceState.animationsEnabled]
 * is on — both the bottom-nav tab swaps and push/pop navigation.
 */
enum class ScreenTransition(val displayName: String) {
    FADE("Fade"),
    SLIDE("Slide"),
}

/**
 * How the app chooses between the phone layout (floating bottom bar) and the
 * tablet layout (side navigation rail + two-pane master/detail).
 *
 * [AUTOMATIC] keys off [android.content.res.Configuration.smallestScreenWidthDp];
 * the other modes force the choice (e.g. to get the tablet layout on a large
 * phone, or the phone layout on a small tablet).
 */
enum class TabletUiMode(val displayName: String) {
    AUTOMATIC("Auto"),
    ON("On"),
    OFF("Off"),
}

data class AppearanceState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val appTheme: AppTheme = AppTheme.MONET,
    /** Seed colour (ARGB) for [AppTheme.CUSTOM]. */
    val customColor: Int = DefaultCustomSeedColor,
    /** Palette style used to generate [AppTheme.CUSTOM]'s scheme. */
    val customThemeStyle: CustomThemeStyle = CustomThemeStyle.TONAL_SPOT,
    val amoled: Boolean = false,
    /** Search tab: paint the app theme background instead of the dictionary's. */
    val mainUseAppBackground: Boolean = true,
    /** OCR popup/bottom sheet: paint the app theme background instead of the dictionary's. */
    val popupUseAppBackground: Boolean = true,
    /** Draw a thin highlight-coloured outline around the popup / bottom sheet. */
    val dictionaryOutline: Boolean = false,
    /** Master switch for view/tab transition animations. */
    val animationsEnabled: Boolean = true,
    /** Transition used for every screen swap (tabs and push/pop alike). */
    val transition: ScreenTransition = ScreenTransition.FADE,
    /** Phone (bottom bar) vs tablet (side rail + two-pane) layout selection. */
    val tabletUiMode: TabletUiMode = TabletUiMode.AUTOMATIC,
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
        customColor = prefs.getInt(KEY_CUSTOM_COLOR, DefaultCustomSeedColor),
        customThemeStyle = enumOrDefault(
            prefs.getString(KEY_CUSTOM_STYLE, null),
            CustomThemeStyle.TONAL_SPOT,
        ),
        amoled = prefs.getBoolean(KEY_AMOLED, false),
        mainUseAppBackground = prefs.getBoolean(KEY_MAIN_APP_BACKGROUND, true),
        popupUseAppBackground = prefs.getBoolean(KEY_POPUP_APP_BACKGROUND, true),
        dictionaryOutline = prefs.getBoolean(KEY_DICTIONARY_OUTLINE, false),
        animationsEnabled = prefs.getBoolean(KEY_ANIMATIONS_ENABLED, true),
        // The key was `tab_transition` while this only drove the bottom nav;
        // read it so an existing choice survives the rename to a global setting.
        transition = enumOrDefault(
            prefs.getString(KEY_TRANSITION, null) ?: prefs.getString(KEY_LEGACY_TAB_TRANSITION, null),
            ScreenTransition.FADE,
        ),
        tabletUiMode = enumOrDefault(
            prefs.getString(KEY_TABLET_UI_MODE, null),
            TabletUiMode.AUTOMATIC,
        ),
    )

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
        _state.value = _state.value.copy(themeMode = mode)
    }

    fun setAppTheme(theme: AppTheme) {
        prefs.edit().putString(KEY_APP_THEME, theme.name).apply()
        _state.value = _state.value.copy(appTheme = theme)
    }

    fun setCustomColor(argb: Int) {
        prefs.edit().putInt(KEY_CUSTOM_COLOR, argb).apply()
        _state.value = _state.value.copy(customColor = argb)
    }

    fun setCustomThemeStyle(style: CustomThemeStyle) {
        prefs.edit().putString(KEY_CUSTOM_STYLE, style.name).apply()
        _state.value = _state.value.copy(customThemeStyle = style)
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

    fun setAnimationsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ANIMATIONS_ENABLED, enabled).apply()
        _state.value = _state.value.copy(animationsEnabled = enabled)
    }

    fun setTransition(transition: ScreenTransition) {
        prefs.edit().putString(KEY_TRANSITION, transition.name).apply()
        _state.value = _state.value.copy(transition = transition)
    }

    fun setTabletUiMode(mode: TabletUiMode) {
        prefs.edit().putString(KEY_TABLET_UI_MODE, mode.name).apply()
        _state.value = _state.value.copy(tabletUiMode = mode)
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, fallback: T): T =
        name?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: fallback

    companion object {
        const val PREFS_NAME = "mangajisho_appearance"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_APP_THEME = "app_theme"
        private const val KEY_CUSTOM_COLOR = "custom_theme_color"
        private const val KEY_CUSTOM_STYLE = "custom_theme_style"
        private const val KEY_AMOLED = "amoled"
        private const val KEY_MAIN_APP_BACKGROUND = "main_app_background"
        private const val KEY_POPUP_APP_BACKGROUND = "popup_app_background"
        private const val KEY_DICTIONARY_OUTLINE = "dictionary_outline"
        private const val KEY_ANIMATIONS_ENABLED = "animations_enabled"
        private const val KEY_TRANSITION = "screen_transition"
        private const val KEY_LEGACY_TAB_TRANSITION = "tab_transition"
        private const val KEY_TABLET_UI_MODE = "tablet_ui_mode"
    }
}
