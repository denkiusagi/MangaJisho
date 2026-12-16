package app.mangajisho

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import app.mangajisho.ui.MainScreen
import app.mangajisho.ui.theme.MangaJishoTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        intent?.removeExtra(EXTRA_OPEN_CAMERA_OCR)
        val app = application as MangaJishoApp
        val appearanceManager = app.appearanceManager
        app.updateManager.onAppStart()
        setContent {
            val appearance by appearanceManager.state.collectAsState()
            MangaJishoTheme(
                themeMode = appearance.themeMode,
                appTheme = appearance.appTheme,
                amoled = appearance.amoled,
                customColor = appearance.customColor,
                customThemeStyle = appearance.customThemeStyle
            ) {
                MainScreen()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Single-top relaunch while the app is already foreground: the OCR
        // overlay's full-screenshot handoff arrives here too. The handoff
        // itself rides CameraOcrBridge's StateFlows (which replay to a cold
        // MainScreen and notify a warm one); the extra is consumed so an
        // activity recreation never re-runs its handling.
        intent.removeExtra(EXTRA_OPEN_CAMERA_OCR)
    }

    override fun onResume() {
        super.onResume()
        (application as MangaJishoApp).updateManager.onResume()
    }

    override fun onStop() {
        super.onStop()
        val ankiManager = (application as MangaJishoApp).ankiManager
        // Anki may have changed while we were in the background, so re-read it
        // the next time the Anki tab is shown instead of serving the stale list.
        ankiManager.browser.markStale()
        // Settings writes are coalesced off the UI thread; flush the pending one
        // so an edit made just before backgrounding cannot be lost.
        lifecycleScope.launch { ankiManager.awaitSettingsPersisted() }
    }

    companion object {
        /** Intent extra: foreground the app on the OCR tab (full-screenshot OCR). */
        const val EXTRA_OPEN_CAMERA_OCR = "app.mangajisho.OPEN_CAMERA_OCR"
    }
}
