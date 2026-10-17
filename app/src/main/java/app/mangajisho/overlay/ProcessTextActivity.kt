package app.mangajisho.overlay

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import app.mangajisho.R

/**
 * Receiver for Android's text-selection toolbar (`ACTION_PROCESS_TEXT`).
 *
 * Android only exposes a selection-toolbar action through an Activity, so this
 * exists purely to catch the selected text and hand it to
 * [SideTabAccessibilityService], which draws the dictionary popup as an
 * accessibility overlay. It runs with a translucent theme, hands off and
 * finishes immediately, so nothing of it is visible: the selection toolbar
 * closes and the popup appears over the app the text came from. There is no OCR
 * and no screen capture — the string arrives ready-made.
 */
class ProcessTextActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The activity is exported (it has to be, to appear in the selection
        // toolbar) and carries no permission, so any app can start it. Only act
        // on a genuine PROCESS_TEXT delivery: without this check an arbitrary
        // intent could force the dictionary overlay in front of the foreground
        // app. The text itself is handed to the service as untrusted data.
        if (intent?.action != Intent.ACTION_PROCESS_TEXT) {
            finish()
            return
        }
        val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        if (!text.isNullOrBlank()) {
            val service = SideTabAccessibilityService.instance
            if (service != null) {
                // A selection is a word or a sentence; cap it so a hostile caller
                // cannot hand the overlay an unbounded string to render.
                service.processSelectedText(text.take(MAX_TEXT_LENGTH))
            } else {
                promptEnableAccessibility()
            }
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private companion object {
        /** Far above any real text selection, far below a memory hazard. */
        const val MAX_TEXT_LENGTH = 100_000
    }

    /**
     * The popup is drawn by the accessibility service, so with it disabled there
     * is nothing this activity can do — send the user straight to the toggle
     * instead of silently closing and looking broken.
     */
    private fun promptEnableAccessibility() {
        Toast.makeText(
            this,
            getString(R.string.process_text_enable_accessibility),
            Toast.LENGTH_LONG
        ).show()
        runCatching {
            startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
