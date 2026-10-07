package com.du.mangajisho

import android.app.Application
import com.du.mangajisho.anki.AnkiManager
import com.du.mangajisho.anki.AnkiSettings
import com.du.mangajisho.audio.AudioManager
import com.du.mangajisho.dictionary.DictionaryFuriganaDictionary
import com.du.mangajisho.dictionary.DictionaryManager
import com.du.mangajisho.ocr.OcrEngineManager
import com.du.mangajisho.ui.theme.AppearanceManager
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

    val ocrEngineManager: OcrEngineManager by lazy {
        OcrEngineManager(
            this,
            getSharedPreferences(OcrEngineManager.PREFS_NAME, MODE_PRIVATE),
            DictionaryFuriganaDictionary(dictionaryManager)
        )
    }

    val audioManager: AudioManager by lazy {
        AudioManager(
            context = this,
            prefs = getSharedPreferences(AudioManager.PREFS_NAME, MODE_PRIVATE)
        )
    }

    val appearanceManager: AppearanceManager by lazy {
        AppearanceManager(getSharedPreferences(AppearanceManager.PREFS_NAME, MODE_PRIVATE))
    }

    companion object {
        const val PREFS_NAME = "mangajisho_dictionaries"
    }
}