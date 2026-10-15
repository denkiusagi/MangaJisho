package com.du.mangajisho

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import com.du.mangajisho.ui.MainScreen
import com.du.mangajisho.ui.theme.MangaJishoTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appearanceManager = (application as MangaJishoApp).appearanceManager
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
}
