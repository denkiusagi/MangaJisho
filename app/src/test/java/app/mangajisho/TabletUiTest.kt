package app.mangajisho

import app.mangajisho.ui.TABLET_UI_MIN_SCREEN_WIDTH_DP
import app.mangajisho.ui.isTabletUi
import app.mangajisho.ui.theme.TabletUiMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decision-table coverage for the phone/tablet layout switch. Deliberately
 * exercised through the pure `isTabletUi(mode, smallestScreenWidthDp)`
 * overload so no Android `Configuration` is needed on the JVM.
 */
class TabletUiTest {

    @Test
    fun automaticUsesTheScreenWidthBreakpoint() {
        assertFalse(
            isTabletUi(TabletUiMode.AUTOMATIC, TABLET_UI_MIN_SCREEN_WIDTH_DP - 1)
        )
        assertTrue(
            isTabletUi(TabletUiMode.AUTOMATIC, TABLET_UI_MIN_SCREEN_WIDTH_DP)
        )
        assertTrue(
            isTabletUi(TabletUiMode.AUTOMATIC, TABLET_UI_MIN_SCREEN_WIDTH_DP + 200)
        )
    }

    @Test
    fun onForcesTabletEvenOnANarrowPhone() {
        assertTrue(isTabletUi(TabletUiMode.ON, 360))
    }

    @Test
    fun offForcesPhoneEvenOnAWideTablet() {
        assertFalse(isTabletUi(TabletUiMode.OFF, 1000))
    }

    @Test
    fun breakpointMatchesKomikku() {
        // Komikku's TABLET_UI_REQUIRED_SCREEN_WIDTH_DP.
        assertTrue(TABLET_UI_MIN_SCREEN_WIDTH_DP == 720)
    }

    @Test
    fun optionsAreAutoOnOff() {
        assertTrue(TabletUiMode.entries.map { it.displayName } == listOf("Auto", "On", "Off"))
    }
}
