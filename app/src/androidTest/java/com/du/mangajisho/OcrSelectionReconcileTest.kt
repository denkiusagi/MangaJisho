package com.du.mangajisho

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.ocr.OcrEngineManager
import com.du.mangajisho.ocr.models.ModelCatalogue
import com.du.mangajisho.ocr.models.ModelRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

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
 *
 * 🚩 **This test used to destroy every OCR model on the device.** It faked packs
 * in place, inside the real `filesDir/models`, by writing sparse files of the
 * expected length — and since `isInstalled()` only checks length, those
 * placeholders were indistinguishable from real weights. The `@After` cleanup then
 * deleted every pack in the catalogue to remove "its" placeholders, which took the
 * user's ~250 MB of models with it. Worse, a model-backed smoke test run afterwards
 * in the same `am instrument` invocation silently `assumeTrue`-skipped (because the
 * models were now gone) and reported as passing, so the run looked green.
 *
 * It now works on a **scratch repository** rooted in `cacheDir`, so the real model
 * directory is never read or written. [assertRealModelsUntouched] pins that: every
 * test in this class snapshots the real tree in `@Before` and re-checks it in
 * `@After`, so any future edit that reaches for `filesDir/models` fails the suite
 * instead of quietly deleting the user's downloads.
 */
@RunWith(AndroidJUnit4::class)
class OcrSelectionReconcileTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs by lazy {
        context.getSharedPreferences(OcrEngineManager.PREFS_NAME, 0)
    }

    /**
     * Disposable model root. `cacheDir` is the one place an app may wipe, and this
     * directory holds nothing but the sparse placeholders [installEverything] writes.
     */
    private val scratchRoot: File get() = File(context.cacheDir, "mj_reconcile_scratch")

    private val manager by lazy {
        OcrEngineManager(
            context = context,
            prefs = prefs,
            modelRepository = ModelRepository(context, scratchRoot)
        )
    }
    private val models by lazy { manager.modelRepository }

    private lateinit var snapshot: OcrPrefsSnapshot

    /** Fingerprint of the real model tree, taken before and re-checked after. */
    private lateinit var realModelsBefore: Map<String, Long>

    @Before
    fun capturePrefs() {
        realModelsBefore = fingerprintRealModels()
        // Start from a known-empty scratch tree so the class is order-independent
        // and a crashed previous run cannot leak state into the next test.
        scratchRoot.deleteRecursively()
        snapshot = OcrPrefsSnapshot.take(prefs)
    }

    @After
    fun restorePrefs() {
        // Only the scratch tree. The real one is asserted untouched below.
        scratchRoot.deleteRecursively()

        assertRealModelsUntouched()

        snapshot.restore()
    }

    /**
     * Records every file under the real model directory with its length.
     *
     * Length rather than content: hashing 250 MB on every test would be absurd, and
     * the damage being guarded against is deletion or truncation, both of which
     * change the path set or a size.
     */
    private fun fingerprintRealModels(): Map<String, Long> {
        val root = File(context.filesDir, "models")
        if (!root.isDirectory) return emptyMap()
        return root.walkTopDown().filter { it.isFile }
            .associate { it.relativeTo(root).path to it.length() }
    }

    private fun assertRealModelsUntouched() {
        val after = fingerprintRealModels()
        if (after != realModelsBefore) {
            val removed = realModelsBefore.keys - after.keys
            val added = after.keys - realModelsBefore.keys
            val resized = realModelsBefore.keys.intersect(after.keys)
                .filter { realModelsBefore[it] != after[it] }
            throw AssertionError(
                "This test must not touch the user's real OCR models. " +
                    "removed=$removed added=$added resized=$resized"
            )
        }
    }

    /**
     * Makes every pack look installed, without copying 250 MB of real weights.
     *
     * `isPackInstalled` only checks that each file exists with the expected length,
     * and `RandomAccessFile.setLength` creates a sparse file instantly, so this is
     * effectively free. These land in [scratchRoot], so nothing real is overwritten
     * even though the paths are otherwise identical to the real ones.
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
    fun deletingTheSelectedEnginePrefersTheRecommendedOne() = runBlocking {
        installEverything()
        manager.setSelected(OcrEngineManager.ENGINE_BABERU)
        assertEquals(OcrEngineManager.ENGINE_BABERU, manager.activeEngine().id)

        models.delete(ModelCatalogue.BABERU)
        val fix = manager.reconcileAfterModelChange()

        // Hayai is the recommended recogniser, so it takes over. Note it is
        // *not* the first row left in the picker — Manga OCR Lite comes earlier —
        // so this proves the recommendation outranks picker order.
        //
        // The equally important half is that it is not Lens: Lens is always
        // available and sits at the top of the picker, so a fallback that just
        // took the first available engine would upload the user's screen to
        // Google while four working local models sat right there.
        assertEquals(OcrEngineManager.ENGINE_HAYAI, fix.engineId)
        assertEquals(OcrEngineManager.ENGINE_HAYAI, manager.activeEngine().id)
        assertTrue(
            "the new engine must actually be usable",
            manager.isEngineAvailable(manager.activeEngine().id)
        )
    }

    /**
     * The recommended engine is preferred when it survives, and it is the one the
     * Settings picker badges "Recommended" — so the row the user saw and the model
     * they land on cannot disagree.
     */
    @Test
    fun deletingTheSelectedEngineMovesToAnInstalledLocalOne() = runBlocking {
        installEverything()
        manager.setSelected(OcrEngineManager.ENGINE_HAYAI)
        assertEquals(OcrEngineManager.ENGINE_HAYAI, manager.activeEngine().id)

        models.delete(ModelCatalogue.HAYAI)
        val fix = manager.reconcileAfterModelChange()

        // Hayai was the only remaining *recommended* local engine, so the fallback
        // is "any installed local model, in picker order" — Manga OCR Lite.
        assertEquals(OcrEngineManager.ENGINE_MANGA, fix.engineId)
        assertEquals(OcrEngineManager.ENGINE_MANGA, manager.activeEngine().id)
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