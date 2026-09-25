package com.du.mangajisho

import android.app.Application
import com.du.mangajisho.anki.AnkiManager
import com.du.mangajisho.anki.AnkiSettings
import com.du.mangajisho.dictionary.DictionaryManager
import com.du.mangajisho.ocr.MangaOcrEngine
import java.io.File

class MangaJishoApp : Application() {
    val dictionaryManager: DictionaryManager by lazy {
        DictionaryManager(
            storageDir = File(filesDir, "dictionaries"),
            prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        )
    }

    val ankiManager: AnkiManager by lazy {
        AnkiManager(
            context = this,
            dictionaryManager = dictionaryManager,
            prefs = getSharedPreferences(AnkiSettings.PREFS_NAME, MODE_PRIVATE)
        )
    }

    val ocrEngine: MangaOcrEngine by lazy {
        MangaOcrEngine(this)
    }

    companion object {
        const val PREFS_NAME = "mangajisho_dictionaries"
    }
}