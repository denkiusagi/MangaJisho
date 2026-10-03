package com.du.mangajisho.overlay

import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

/**
 * Quick Settings tile that toggles the side tab without opening the app.
 *
 * The tile flips the same `KEY_SIDE_TAB` preference the Settings screen and
 * the drag-to-remove target use. When the accessibility service is connected
 * the change is applied live through [SideTabAccessibilityService]; otherwise
 * the preference is written and picked up the next time the service connects.
 */
class SideTabTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        val enabled = !prefs().getBoolean(SideTabAccessibilityService.KEY_SIDE_TAB, false)
        val service = SideTabAccessibilityService.instance
        if (service != null) {
            service.setSideTabEnabled(enabled)
        } else {
            prefs().edit()
                .putBoolean(SideTabAccessibilityService.KEY_SIDE_TAB, enabled)
                .apply()
        }
        updateTile()
        if (enabled && !SideTabAccessibilityService.isEnabled(this)) {
            Toast.makeText(
                this,
                "Enable MangaJisho accessibility to show the side tab",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val enabled = prefs().getBoolean(SideTabAccessibilityService.KEY_SIDE_TAB, false)
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    private fun prefs() =
        getSharedPreferences(SideTabAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE)
}
