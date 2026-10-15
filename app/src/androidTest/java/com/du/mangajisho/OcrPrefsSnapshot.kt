package com.du.mangajisho

import android.content.SharedPreferences
import com.du.mangajisho.ocr.OcrEngineManager

/**
 * Exact snapshot/restore of the OCR preferences an instrumentation test writes.
 *
 * Several tests change the selected engine or detector to exercise a code path,
 * and each one is supposed to put the user's settings back afterwards. They did
 * not, in a way that mattered.
 *
 * The old hand-rolled version read each key with a default —
 * `prefs.getBoolean(KEY_TEXT_DETECTION_ENABLED, false)` — and wrote that value
 * back unconditionally. The default makes an **absent** key indistinguishable from
 * one explicitly set to `false`, so on a device where the user had never opened
 * the detection setting, running the suite *created* `ocr_detect_lines=false` and
 * left it there. The app's own default for a missing key is "detection on", so the
 * test suite silently switched text detection off — which also makes furigana
 * impossible, since it needs line geometry.
 *
 * That is invisible in the run that causes it and only shows up later: a test in a
 * *following* run asserted that Hayai needs the shared detector, read the gate,
 * and failed because detection had been turned off by a previous invocation. The
 * suite was non-reproducible, which is the worst failure mode for a test suite.
 *
 * This snapshots [SharedPreferences.all], which distinguishes absent from present,
 * and removes keys that were absent instead of writing a guessed value.
 */
internal class OcrPrefsSnapshot private constructor(
    private val prefs: SharedPreferences,
    private val saved: Map<String, Any?>
) {

    companion object {
        /** The keys an OCR test may write. Restoring anything else is a bug. */
        val KEYS = listOf(
            OcrEngineManager.KEY_OCR_ENGINE,
            OcrEngineManager.KEY_TEXT_DETECTOR,
            OcrEngineManager.KEY_TEXT_DETECTION_ENABLED,
        )

        /** Capture the current value of every key in [KEYS]. */
        fun take(prefs: SharedPreferences): OcrPrefsSnapshot {
            val all = prefs.all
            return OcrPrefsSnapshot(prefs, KEYS.associateWith { all[it] })
        }
    }

    /**
     * Put the preferences back exactly as they were, removing anything that was
     * not there.
     *
     * Uses `commit()` rather than `apply()`: test classes run in sequence in one
     * process, so the next class can read these keys before an asynchronous write
     * has landed. A half-restored preference is a flaky failure.
     */
    fun restore() {
        val editor = prefs.edit()
        for ((key, value) in saved) {
            when (value) {
                null -> editor.remove(key)
                is Boolean -> editor.putBoolean(key, value)
                is String -> editor.putString(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                else -> editor.remove(key)
            }
        }
        editor.commit()
    }
}