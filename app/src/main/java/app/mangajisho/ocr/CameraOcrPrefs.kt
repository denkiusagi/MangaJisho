package app.mangajisho.ocr

import android.content.SharedPreferences

/**
 * Camera OCR (photo reading) user settings. Lives in the app's shared
 * `mangajisho_prefs` file next to the other OCR settings; read directly by
 * the OCR tab (which re-reads on every entry to the tab, so changes from
 * Settings apply the moment the user returns).
 */
object CameraOcrPrefs {

    val PREFS_NAME = OcrEngineManager.PREFS_NAME

    /** Draw the numbered reading-order badges over block outlines. */
    const val KEY_SHOW_BADGES = "camera_show_badges"

    /**
     * Hide block outlines that are too small to read on screen (small text or
     * false positives). A UI-level filter only: a box reappears when zooming
     * makes it bigger than the threshold.
     */
    const val KEY_HIDE_SMALL_BOXES = "camera_hide_small_boxes"

    /**
     * Where tapping a block sends its text: [DEST_POPUP] (the floating
     * dictionary popup, so the user can keep tapping balloons) or
     * [DEST_DICTIONARY] (the Dictionary tab's full result page).
     */
    const val KEY_RESULT_DEST = "camera_result_destination"

    const val DEST_POPUP = "popup"
    const val DEST_DICTIONARY = "dictionary"

    /**
     * After a tapped balloon opened the Dictionary tab, OS back returns to
     * the image (still on screen) instead of leaving the app. Applies to the
     * Dictionary destination and to the fallback when the popup could not
     * open for lack of the accessibility permission.
     */
    const val KEY_RETURN_ON_BACK = "camera_return_on_back"

    fun showBadges(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_SHOW_BADGES, true)

    fun hideSmallBoxes(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_HIDE_SMALL_BOXES, false)

    fun resultDestination(prefs: SharedPreferences): String =
        prefs.getString(KEY_RESULT_DEST, DEST_POPUP) ?: DEST_POPUP

    fun returnOnBack(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_RETURN_ON_BACK, true)
}
