package com.du.mangajisho

import android.app.Application
import com.du.mangajisho.anki.AnkiManager
import com.du.mangajisho.anki.AnkiSettings
import com.du.mangajisho.audio.AudioManager
import com.du.mangajisho.dictionary.DictionaryFuriganaDictionary
import com.du.mangajisho.dictionary.DictionaryManager
import com.du.mangajisho.ocr.OcrEngineManager
import com.du.mangajisho.ocr.models.ModelRepository
import com.du.mangajisho.source.SourceManager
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

    val modelRepository: ModelRepository by lazy { ModelRepository(this) }

    val ocrEngineManager: OcrEngineManager by lazy {
        OcrEngineManager(
            context = this,
            prefs = getSharedPreferences(OcrEngineManager.PREFS_NAME, MODE_PRIVATE),
            furiganaDictionary = DictionaryFuriganaDictionary(dictionaryManager),
            modelRepository = modelRepository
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

    /**
     * Reads "which manga / which chapter" out of the foreground app via the
     * accessibility node tree (Settings → Integrations). Needs the
     * [com.du.mangajisho.overlay.SideTabAccessibilityService] to actually
     * run a detection, but lives here so settings and the service share one
     * registry and one enabled-state.
     */
    val sourceManager: SourceManager by lazy {
        SourceManager(
            context = this,
            prefs = getSharedPreferences(SourceManager.PREFS_NAME, MODE_PRIVATE)
        )
    }

    override fun onCreate() {
        super.onCreate()
        // Force the lazy model repository now. Constructing it is what kicks off
        // the background copy of the bundled weights in a dev build, so they land
        // on disk whether or not the user ever opens Settings or selects an
        // engine (it used to happen only on an engine's first initialise, which
        // left every unused pack looking undownloaded).
        modelRepository.preinstallBundledModels()

        // Parse the Anki settings and wire the singleton off the main thread so
        // the first visit to Settings → Anki does not pay for it mid-composition.
        Thread({ ankiManager }, "mj-anki-warmup").apply { isDaemon = true }.start()
    }

    companion object {
        const val PREFS_NAME = "mangajisho_dictionaries"
    }
}