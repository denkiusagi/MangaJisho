package com.du.mangajisho

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.du.mangajisho.ui.MainScreen
import com.du.mangajisho.ui.theme.MangaJishoTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MangaJishoTheme {
                MainScreen()
            }
        }
    }
}