package com.du.mangajisho.ocr

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Owns both OCR engines and routes recognition to the user-selected one.
 * The selection is persisted in [PREFS_NAME] under [KEY_OCR_ENGINE].
 */
class OcrEngineManager(
    context: Context,
    private val prefs: SharedPreferences
) {
    private val appContext = context.applicationContext

    val mangaEngine: MangaOcrEngine by lazy { MangaOcrEngine(appContext) }
    val baberuEngine: BaberuOcrEngine by lazy { BaberuOcrEngine(appContext) }
    val lensEngine: LensOcrEngine by lazy { LensOcrEngine() }

    private val _selected = MutableStateFlow(selectedId())
    val selected: StateFlow<String> = _selected.asStateFlow()

    fun engines(): List<OcrEngine> = listOf(mangaEngine, baberuEngine, lensEngine)

    fun engineById(id: String): OcrEngine = when (id) {
        ENGINE_BABERU -> baberuEngine
        ENGINE_LENS -> lensEngine
        else -> mangaEngine
    }

    fun activeEngine(): OcrEngine = engineById(_selected.value)

    fun setSelected(id: String) {
        val normalized = when (id) {
            ENGINE_BABERU -> ENGINE_BABERU
            ENGINE_LENS -> ENGINE_LENS
            else -> ENGINE_MANGA
        }
        prefs.edit().putString(KEY_OCR_ENGINE, normalized).apply()
        _selected.value = normalized
    }

    suspend fun recognizeText(image: Bitmap): String {
        val engine = activeEngine()
        // Debug/testing aid: persist the exact image handed to the engine when
        // the Debug setting is enabled.
        if (prefs.getBoolean(KEY_OCR_DEBUG_CAPTURE, false)) {
            withContext(Dispatchers.IO) { OcrDebugCapture.saveBitmap(appContext, image, engine.id) }
        }
        return engine.recognizeText(image)
    }

    private fun selectedId(): String =
        prefs.getString(KEY_OCR_ENGINE, ENGINE_MANGA) ?: ENGINE_MANGA

    companion object {
        const val PREFS_NAME = "mangajisho_prefs"
        const val KEY_OCR_ENGINE = "ocr_engine"
        /** Debug: save every OCR crop to Pictures/MangaJishoDebug. */
        const val KEY_OCR_DEBUG_CAPTURE = "ocr_debug_capture"
        const val ENGINE_MANGA = "manga_ocr"
        const val ENGINE_BABERU = "baberu"
        const val ENGINE_LENS = "lens"
    }
}

/**
 * Testing aid: writes every OCR crop to `Pictures/MangaJishoDebug` so the exact
 * image handed to the OCR engine can be inspected against a reference OCR app
 * (e.g. Google Lens). Enabled from Settings → Debug.
 */
internal object OcrDebugCapture {
    private const val TAG = "OcrDebugCapture"
    private const val ALBUM = "MangaJishoDebug"

    fun saveBitmap(context: Context, bitmap: Bitmap, label: String) {
        val name = "mj_ocr_${label}_${bitmap.width}x${bitmap.height}_${stamp()}.png"
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/" + ALBUM
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri == null) {
                    Log.w(TAG, "Could not create MediaStore entry for $name")
                    return
                }
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } else {
                val dir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                    ALBUM
                ).apply { mkdirs() }
                FileOutputStream(File(dir, name)).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
            Log.i(TAG, "Saved OCR debug image: $name")
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to save OCR debug image", t)
        }
    }

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
}
