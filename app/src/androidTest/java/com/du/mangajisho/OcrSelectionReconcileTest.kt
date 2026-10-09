package com.du.mangajisho

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.ocr.OcrEngineManager
import com.du.mangajisho.ocr.models.ModelCatalogue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end check of what happens to the OCR configuration when a model is
 * deleted, using real on-disk state.
 *
 * Deleting the selected engine used to leave OCR pointing at weights that no
 * longer exist: the per-line `recognizeText` errors were swallowed, so a lookup
 * reported "No text detected" and the user saw nothing happen. The manager must
 * now repair the configuration: prefer the recommended engine, fall back to Lens,
 * and switch detection off when no local weights remain.
 *
 * Every preference this touches is saved and restored, so running the suite
 * cannot leave the user's OCR settings changed.
 */
@RunWith(AndroidJUnit4::class)
class OcrSelectionReconcileTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs by lazy {
        context.getSharedPreferences(OcrEngineManager.PREFS_NAME, 0)
    }
    private val manager by lazy { OcrEngineManager(context, prefs) }
    private val models by lazy { manager.modelRepository }

    private lateinit var saved: Map<String, Any?>

    @Before
    fun capturePrefs() {
        saved = mapOf(
            OcrEngineManager.KEY_OCR_ENGINE to
                    prefs.getString(OcrEngineManager.KEY_OCR_ENGINE, null),
            OcrEngineManager.KEY_TEXT_DETECTOR to
                    prefs.getString(OcrEngineManager.KEY_TEXT_DETECTOR, null),
            OcrEngineManager.KEY_TEXT_DETECTION_ENABLED to
                    prefs.getBoolean(OcrEngineManager.KEY_TEXT_DETECTION_ENABLED, false)
        )
    }

    @After
    fun restorePrefs() {
        // Remove the sparse placeholder files this test created. Leaving them behind
        // poisons every later test: they are zero-filled but have the *right length*,
        // so isInstalled() reports them present and a smoke test happily loads a
        // corrupt model instead of re-copying the real weights from the assets.
        removeEveryLocalPack()

        val editor = prefs.edit()
        @Suppress("UNCHECKED_CAST")
        (saved[OcrEngineManager.KEY_OCR_ENGINE] as String?)
            ?.let { editor.putString(OcrEngineManager.KEY_OCR_ENGINE, it) }
            ?: editor.remove(OcrEngineManager.KEY_OCR_ENGINE)
        @Suppress("UNCHECKED_CAST")
        (saved[OcrEngineManager.KEY_TEXT_DETECTOR] as String?)
            ?.let { editor.putString(OcrEngineManager.KEY_TEXT_DETECTOR, it) }
            ?: editor.remove(OcrEngineManager.KEY_TEXT_DETECTOR)
        editor.putBoolean(
            OcrEngineManager.KEY_TEXT_DETECTION_ENABLED,
            saved[OcrEngineManager.KEY_TEXT_DETECTION_ENABLED] as Boolean
        )
        editor.apply()
    }

    /**
     * Makes every pack look installed, without copying 152 MB of real weights.
     *
     * `isPackInstalled` only checks that each file exists with the expected length,
     * and `RandomAccessFile.setLength` creates a sparse file instantly, so this is
     * effectively free. The actual bytes are irrelevant here — this test is about the
     * selection logic, and real model integrity is covered by `ModelDownloadTest`.
     */
    private fun installEverything() {
        for (spec in ModelCatalogue.allSpecs) {
            val owner = ModelCatalogue.packs.first { pack ->
                pack.specs.any { it.id == spec.id }
            }
            val file = models.fileFor(owner.id, spec)
            file.parentFile?.mkdirs()
            java.io.RandomAccessFile(file, "rw").use { it.setLength(spec.sizeBytes) }
        }
    }

    private fun removeEveryLocalPack() {
        for (pack in ModelCatalogue.packs) {
            runBlocking { models.delete(pack) }
        }
    }

    @Test
    fun deletingTheSelectedEngineMovesToTheRecommendedOne() = runBlocking {
        installEverything()
        manager.setSelected(OcrEngineManager.ENGINE_BABERU)
        assertEquals(OcrEngineManager.ENGINE_BABERU, manager.activeEngine().id)

        models.delete(ModelCatalogue.BABERU)
        val fix = manager.reconcileAfterModelChange()

        // PP-OCRv6 Manga carries the "Recommended" tag, so it wins.
        assertEquals(OcrEngineManager.ENGINE_PPOCRV6, fix.engineId)
        assertEquals(OcrEngineManager.ENGINE_PPOCRV6, manager.activeEngine().id)
        assertTrue(
            "the new engine must actually be usable", manager.isEngineAvailable(
                manager.activeEngine().id
            )
        )
    }

    @Test
    fun deletingAnUnselectedEngineLeavesTheSelectionAlone() = runBlocking {
        installEverything()
        manager.setSelected(OcrEngineManager.ENGINE_MANGA)

        models.delete(ModelCatalogue.BABERU)
        val fix = manager.reconcileAfterModelChange()

        assertEquals("an unrelated delete must not move the user's choice", null, fix.engineId)
        assertEquals(OcrEngineManager.ENGINE_MANGA, manager.activeEngine().id)
    }

    @Test
    fun deletingTheSelectedDetectorMovesToTheRecommendedOne() = runBlocking {
        installEverything()
        manager.setDetector(OcrEngineManager.DETECTOR_PPOCRV5)
        prefs.edit().putBoolean(OcrEngineManager.KEY_TEXT_DETECTION_ENABLED, true).apply()
        // Deleting PP-OCRv5 must not take PP-OCRv6's detector with it.
        models.delete(ModelCatalogue.PPOCRV5)

        val fix = manager.reconcileAfterModelChange()

        assertEquals(
            "the recommended detector should take over",
            OcrEngineManager.DETECTOR_PPOCRV6_MANGA,
            fix.detectorId
        )
        assertEquals(OcrEngineManager.DETECTOR_PPOCRV6_MANGA, manager.detector.value)
    }

    @Test
    fun deletingTheRecommendedDetectorLeavesNoRecommendedModelSoDetectionGoesToNone() =
        runBlocking {
            installEverything()
            manager.setDetector(OcrEngineManager.DETECTOR_PPOCRV6_MANGA)
            prefs.edit().putBoolean(OcrEngineManager.KEY_TEXT_DETECTION_ENABLED, true).apply()
            // The PP-OCRv6 pack carries both the recommended engine and its detector.
            models.delete(ModelCatalogue.PPOCRV6_MANGA)

            val fix = manager.reconcileAfterModelChange()

            assertEquals(OcrEngineManager.DETECTOR_NONE, fix.detectorId)
            assertEquals(OcrEngineManager.DETECTOR_NONE, manager.detector.value)
            assertFalse(
                "detection must be off, not silently swapped for PP-OCRv5",
                manager.usesTextDetection(OcrEngineManager.ENGINE_MANGA)
            )
        }

    @Test
    fun anUnchangedDetectorIsLeftAlone() = runBlocking {
        installEverything()
        manager.setDetector(OcrEngineManager.DETECTOR_PPOCRV5)

        val fix = manager.reconcileAfterModelChange()

        assertEquals(null, fix.detectorId)
        assertEquals(OcrEngineManager.DETECTOR_PPOCRV5, manager.detector.value)
    }

    @Test
    fun selectingNoneKeepsDetectionOff() {
        manager.setDetector(OcrEngineManager.DETECTOR_NONE)

        assertEquals(OcrEngineManager.DETECTOR_NONE, manager.detector.value)
        assertFalse(
            "detection must be off",
            manager.usesTextDetection(OcrEngineManager.ENGINE_MANGA)
        )
        // Picking a real detector turns it back on, with no separate toggle.
        manager.setDetector(OcrEngineManager.DETECTOR_PPOCRV5)
        assertTrue(manager.usesTextDetection(OcrEngineManager.ENGINE_MANGA))
    }

    @Test
    fun deletingTheLastLocalModelFallsBackToLensAndTurnsOffDetection() {
        removeEveryLocalPack()
        manager.setSelected(OcrEngineManager.ENGINE_PPOCRV6)
        manager.setDetector(OcrEngineManager.DETECTOR_PPOCRV6_MANGA)

        val fix = manager.reconcileAfterModelChange()

        assertEquals(OcrEngineManager.ENGINE_LENS, manager.activeEngine().id)
        assertEquals(OcrEngineManager.ENGINE_LENS, fix.engineId)
        assertEquals(OcrEngineManager.DETECTOR_NONE, manager.detector.value)
        assertTrue(fix.fellBackToCloud)
    }

    @Test
    fun reconcileIsIdempotentWhenNothingChanged() = runBlocking {
        installEverything()
        manager.setSelected(OcrEngineManager.ENGINE_PPOCRV6)
        manager.setDetector(OcrEngineManager.DETECTOR_PPOCRV6_MANGA)

        val fix = manager.reconcileAfterModelChange()

        assertEquals("nothing to change", null, fix.engineId)
        assertEquals(null, fix.detectorId)
        assertFalse(fix.changed)
        assertEquals(OcrEngineManager.ENGINE_PPOCRV6, manager.activeEngine().id)
    }
}