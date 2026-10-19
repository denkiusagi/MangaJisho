package app.mangajisho.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import app.mangajisho.ui.theme.TabletUiMode

/**
 * Smallest screen width (dp) at or above which a device counts as a tablet.
 * Mirrors Komikku's `TABLET_UI_REQUIRED_SCREEN_WIDTH_DP` (see
 * `references/komikku/.../util/system/DisplayExtensions.kt`).
 */
const val TABLET_UI_MIN_SCREEN_WIDTH_DP = 720

/**
 * Pure decision for the tablet layout (side navigation rail + two-pane
 * master/detail). Kept free of Android/Compose types so it is unit-testable
 * on the JVM: [mode] forces the result, while [smallestScreenWidthDp] is only
 * consulted for [TabletUiMode.AUTOMATIC].
 */
fun isTabletUi(
    mode: TabletUiMode,
    smallestScreenWidthDp: Int,
): Boolean = when (mode) {
    TabletUiMode.ON -> true
    TabletUiMode.OFF -> false
    TabletUiMode.AUTOMATIC -> smallestScreenWidthDp >= TABLET_UI_MIN_SCREEN_WIDTH_DP
}

/**
 * Current tablet-layout decision from the Appearance setting + the device
 * configuration. Reactive: flipping the setting or rotating recomposes.
 *
 * Unlike Komikku this is a Compose-level check rather than an
 * `attachBaseContext` configuration override — the app ships no
 * `sw600dp`-qualified resources, so overriding `smallestScreenWidthDp` would
 * buy nothing beyond what this reads directly (and would need an Activity
 * restart).
 */
@Composable
fun rememberIsTabletUi(): Boolean {
    val mode = rememberAppearanceState().tabletUiMode
    return isTabletUi(
        mode = mode,
        smallestScreenWidthDp = LocalConfiguration.current.smallestScreenWidthDp,
    )
}
