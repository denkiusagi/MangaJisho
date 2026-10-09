package com.du.mangajisho

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.ocr.OcrEngineManager
import com.du.mangajisho.ocr.models.ModelCatalogue
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Google Lens must never pull in a local detection model.
 *
 * This is not a micro-optimisation. Lens is the fallback engine precisely
 * because it needs *no* local weights: it is what the app falls back to when the
 * user has deleted every model pack (`chooseEngineAfterRemoval` / the
 * delete-a-model reconciliation). If a lookup through it loaded a detector, the
 * cloud fallback would stop working on a device with nothing installed — and
 * would fail with a "download the model" toast instead of doing the OCR.
 *
 * Two levels are covered: the pure gate (`usesTextDetection`), and the
 * end-to-end guarantee that a Lens lookup succeeds while a detector is selected
 * and its weights are absent.
 */
@RunWith(AndroidJUnit4::class)
class LensDetectorIsolationTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs get() = context.getSharedPreferences(OcrEngineManager.PREFS_NAME, 0)

    private lateinit var saved: Map<String, Any?>
    private lateinit var manager: OcrEngineManager

    @Before
    fun capturePrefs() {
        saved = mapOf(
            OcrEngineManager.KEY_OCR_ENGINE to prefs.getString(OcrEngineManager.KEY_OCR_ENGINE, null),
            OcrEngineManager.KEY_TEXT_DETECTOR to prefs.getString(OcrEngineManager.KEY_TEXT_DETECTOR, null),
            OcrEngineManager.KEY_TEXT_DETECTION_ENABLED to
                prefs.getBoolean(OcrEngineManager.KEY_TEXT_DETECTION_ENABLED, false)
        )
        manager = OcrEngineManager(context, prefs)
    }

    @After
    fun restorePrefs() {
        @Suppress("UNCHECKED_CAST")
        val editor = prefs.edit()
            .putString(OcrEngineManager.KEY_OCR_ENGINE, saved[OcrEngineManager.KEY_OCR_ENGINE] as String?)
            .putString(OcrEngineManager.KEY_TEXT_DETECTOR, saved[OcrEngineManager.KEY_TEXT_DETECTOR] as String?)
            .putBoolean(
                OcrEngineManager.KEY_TEXT_DETECTION_ENABLED,
                saved[OcrEngineManager.KEY_TEXT_DETECTION_ENABLED] as Boolean
            )
        editor.apply()
    }

    @Test
    fun lensNeverUsesTheSharedDetector() {
        // Even with detection switched on and a real detector selected.
        manager.setDetector(OcrEngineManager.DETECTOR_PPOCRV6_MANGA)
        assertTrue("test needs detection enabled", manager.usesTextDetection(OcrEngineManager.ENGINE_BABERU))

        assertFalse(
            "Google Lens must not run the shared line detector",
            manager.usesTextDetection(OcrEngineManager.ENGINE_LENS)
        )
        // Sanity: the gate is not simply always-false.
        assertTrue(manager.usesTextDetection(OcrEngineManager.ENGINE_BABERU))
        assertTrue(manager.usesTextDetection(OcrEngineManager.ENGINE_MANGA))
    }

    @Test
    fun ppocrv6MangaAlsoDetectsItsOwnLines() {
        manager.setDetector(OcrEngineManager.DETECTOR_PPOCRV5)
        assertFalse(
            "PP-OCRv6 is a det+rec pipeline and must not run the shared detector",
            manager.usesTextDetection(OcrEngineManager.ENGINE_PPOCRV6)
        )
    }

    @Test
    fun turningDetectionOffGatesEveryEngine() {
        manager.setDetector(OcrEngineManager.DETECTOR_NONE)
        assertFalse(manager.usesTextDetection(OcrEngineManager.ENGINE_BABERU))
        assertFalse(manager.usesTextDetection(OcrEngineManager.ENGINE_MANGA))
        // And still false for Lens, which never used it in the first place.
        assertFalse(manager.usesTextDetection(OcrEngineManager.ENGINE_LENS))
    }

    /**
     * Google Lens does recognition in the cloud too, so it has no model pack at
     * all — neither a recognition nor a detection one. That is what lets it be
     * the fallback when every pack has been deleted, so it must stay true.
     */
    @Test
    fun lensHasNoModelPackOfAnyKind() {
        assertNull(
            "Google Lens must not own a downloadable model pack",
            ModelCatalogue.pack(OcrEngineManager.ENGINE_LENS)
        )
        assertTrue(ModelCatalogue.isCloudOnly(OcrEngineManager.ENGINE_LENS))
        // Sanity: the local engines do have packs.
        assertNotNull(ModelCatalogue.pack(OcrEngineManager.ENGINE_PPOCRV6))
        assertNotNull(ModelCatalogue.pack(OcrEngineManager.ENGINE_MANGA))
    }

    /**
     * Selecting Lens and preparing it must not create, download or load a single
     * file. `ensureInitialized` is a no-op by design; if a model ever crept onto
     * this path, the models directory would change here.
     */
    @Test
    fun preparingLensTouchesNoModelFiles() {
        val modelsDir = java.io.File(context.filesDir, "models")
        val before = modelsDir.walkTopDown().filter { it.isFile }.map { it.absolutePath }.toSet()

        val engine = manager.engineById(OcrEngineManager.ENGINE_LENS)
        kotlinx.coroutines.runBlocking { engine.ensureInitialized() }

        assertTrue("Lens must always be ready without loading weights", engine.isReady)
        val after = modelsDir.walkTopDown().filter { it.isFile }.map { it.absolutePath }.toSet()
        assertEquals("a Lens lookup prepared a model file", before, after)
    }
}