package app.mangajisho

import android.app.Application
import app.mangajisho.anki.AnkiManager
import app.mangajisho.anki.AnkiSettings
import app.mangajisho.audio.AudioManager
import app.mangajisho.dictionary.DictionaryFuriganaDictionary
import app.mangajisho.dictionary.DictionaryManager
import app.mangajisho.ocr.OcrEngineManager
import app.mangajisho.ocr.models.ModelRepository
import app.mangajisho.overlay.AppToast
import app.mangajisho.source.SourceManager
import app.mangajisho.ui.theme.AppearanceManager
import app.mangajisho.update.UpdateManager
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
     * [app.mangajisho.overlay.SideTabAccessibilityService] to actually
     * run a detection, but lives here so settings and the service share one
     * registry and one enabled-state.
     */
    val sourceManager: SourceManager by lazy {
        SourceManager(
            context = this,
            prefs = getSharedPreferences(SourceManager.PREFS_NAME, MODE_PRIVATE)
        )
    }

    val updateManager: UpdateManager by lazy { UpdateManager.create(this) }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        // Force the lazy model repository now. Constructing it is what kicks off
        // the background copy of the bundled weights in a dev build, so they land
        // on disk whether or not the user ever opens Settings or selects an
        // engine (it used to happen only on an engine's first initialise, which
        // left every unused pack looking undownloaded).
        modelRepository.preinstallBundledModels()

        // Parse the Anki settings and wire the singleton off the main thread so
        // the first visit to Settings  Anki does not pay for it mid-composition.
        Thread({ ankiManager }, "mj-anki-warmup").apply { isDaemon = true }.start()

        // One app-wide feedback channel for Anki actions, so the confirmation
        // appears whether the action came from the app or the overlay popup.
        // AppToast uses the accessibility overlay chip when the service is
        // connected (works over other apps) and falls back to a system toast.
        appScope.launch {
            val anki = withContext(Dispatchers.IO) { ankiManager }
            anki.lastResult.collect { message ->
                if (message != null) {
                    AppToast.show(this@MangaJishoApp, message)
                    anki.clearResult()
                }
            }
        }
    }

    companion object {
        const val PREFS_NAME = "mangajisho_dictionaries"
    }
}