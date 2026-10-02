package com.du.mangajisho

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.du.mangajisho.ui.MainScreen
import com.du.mangajisho.ui.theme.MangaJishoTheme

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
                amoled = appearance.amoled
            ) {
                MainScreen()
            }
        }
    }
}