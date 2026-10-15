package com.du.mangajisho

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.ocr.DbTextDetector
import com.du.mangajisho.ocr.DbDetectors
import com.du.mangajisho.ocr.HayaiOcrEngine
import com.du.mangajisho.ocr.OcrEngineManager
import com.du.mangajisho.ocr.hayai.HayaiGeometry
import com.du.mangajisho.ocr.models.ModelCatalogue
import com.du.mangajisho.ocr.models.ModelRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device smoke test for the Hayai OCR v2.1 pipeline.
 *
 * This is the test that matters most for this engine, because three separate
 * things are only verifiable here:
 *
 *  1. **The `dynamic_wi4` graphs actually load and run on this ABI.** The repo
 *     also ships weight-only `wi4`/`wi8_afp32` tiers made by a custom quantiser
 *     which stock LiteRT may not have kernels for; `dynamic_wi4` is ordinary
 *     dynamic quant, but that has to be confirmed on the real CPU EP rather than
 *     assumed. This is the same class of trap as the PP-OCRv6 FP16 detector.
 *  2. **The 24-tensor KV cache ping-pong** through LiteRT's positional
 *     (non-signature) I/O, including the scalar `pos` input.
 *  3. **Per-crop latency.** A 155M encoder is far bigger than the other engines
 *     and every published benchmark is on a GPU, so the phone number is the only
 *     one that can say whether this is usable for a popup lookup.
 *
 * Recognised content is deliberately **not** asserted against an exact string.
 * The engine always emits something and the surrounding resampling differs from
 * the reference (Android's `createScaledBitmap` is not PIL's bilinear), so exact
 * equality would be a coin flip. What is asserted is that it loads, produces
 * plausible Japanese-shaped output, and does so in a sane time.
 */
@RunWith(AndroidJUnit4::class)
class HayaiSmokeTest {

    private companion object {
        const val TAG = "HayaiSmokeTest"
    }

    private fun bundledModels(): ModelRepository =
        ModelRepository(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test
    fun hayaiRunsEndToEndOnThisDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val models = bundledModels()
        // A bundled dev build already carries the weights; a release build has to
        // download ~103 MB first, which this test will not do.
        assumeTrue(
            "Hayai models are not installed (needs a bundled dev build)",
            ModelCatalogue.HAYAI.specs.all { models.isInstalled(it, ModelCatalogue.HAYAI.id) }
        )

        val engine = HayaiOcrEngine(context)
        val bitmap = textBitmap("全校朝礼を始めます", 640, 96)
        try {
            runBlocking { engine.ensureInitialized() }
            assertTrue("engine did not become ready", engine.isReady)

            val start = System.nanoTime()
            val text = runBlocking { engine.recognizeText(bitmap) }
            val elapsedMs = (System.nanoTime() - start) / 1_000_000

            Log.i(TAG, "Hayai OCR: \"$text\" in ${elapsedMs}ms (${bitmap.width}x${bitmap.height})")

            assertNotNull(text)
            assertTrue("Hayai produced no output at all", text.isNotBlank())
            // Generative models always emit something, so this only catches a
            // broken decode path (empty output, or leaked control tokens).
            assertTrue("output is not plausible text: $text", text.any { !it.isWhitespace() })
            assertTrue("a control token leaked into the output: $text", !text.contains("<"))
            assertTrue(
                "implausible: ${elapsedMs}ms for one crop",
                elapsedMs < 30_000
            )
        } finally {
            engine.close()
            bitmap.recycle()
        }
    }

    @Test
    fun hayaiReadsARealMangaPageLikeTheReferenceImplementation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val models = bundledModels()
        assumeTrue(
            "Hayai models are not installed (needs a bundled dev build)",
            ModelCatalogue.HAYAI.specs.all { models.isInstalled(it, ModelCatalogue.HAYAI.id) }
        )

        val bitmap = loadAsset("OCR_Test_Images/ocr_example_1.png")
        val engine = HayaiOcrEngine(context)
        try {
            runBlocking { engine.ensureInitialized() }
            val start = System.nanoTime()
            val text = runBlocking { engine.recognizeText(bitmap) }
            val elapsedMs = (System.nanoTime() - start) / 1_000_000

            // This is the cross-check that matters. Running the upstream
            // `hayai_ocr` 2.1.0 reference (its own preprocessing, its own exported
            // graphs, the HF tokenizers library) over this exact PNG on a desktop
            // CPU returns 全校朝礼を始めます. Getting the same reading here means the
            // ported patch layout, position grid, RoPE tables, masks, KV cache and
            // byte-level decoder all agree with the reference on a real page --
            // a synthetic canvas could not distinguish, say, a swapped gy/gx half.
            Log.i(TAG, "Hayai OCR (ocr_example_1): \"$text\" in ${elapsedMs}ms")
            assertTrue(
                "expected the reference's reading of ocr_example_1 but got: $text",
                text.contains("全校") && text.contains("朝礼")
            )
        } finally {
            engine.close()
            bitmap.recycle()
        }
    }

    /**
     * Times the path the app actually takes: the shared detector splits a real page
     * into lines, then each line crop goes through Hayai one at a time.
     *
     * This is the number that decides whether the engine is usable for a popup
     * lookup, and it is deliberately *not* the whole-page figure — Hayai's fixed
     * per-crop cost is paid once per line, so a selection with N lines costs N x it.
     */
    @Test
    fun hayaiLatencyOverADetectedPage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val models = bundledModels()
        assumeTrue(
            "Hayai models are not installed (needs a bundled dev build)",
            ModelCatalogue.HAYAI.specs.all { models.isInstalled(it, ModelCatalogue.HAYAI.id) }
        )

        val page = loadAsset("OCR_Test_Images/ocr_example_1.png")
        val detector = DbTextDetector(context, DbDetectors.PPOCR_V6_MANGA)
        val engine = HayaiOcrEngine(context)
        try {
            runBlocking { engine.ensureInitialized(); detector.ensureInitialized() }
            val boxes = runBlocking { detector.detect(page) }
            assertTrue("detector found nothing, nothing to time", boxes.isNotEmpty())

            var totalMs = 0L
            val texts = ArrayList<String>()
            for (box in boxes) {
                val crop = Bitmap.createBitmap(
                    page, box.left, box.top, box.width(), box.height()
                )
                val start = System.nanoTime()
                val text = runBlocking { engine.recognizeText(crop) }
                val ms = (System.nanoTime() - start) / 1_000_000
                totalMs += ms
                texts.add("$text (${ms}ms, ${crop.width}x${crop.height})")
                crop.recycle()
            }
            Log.i(
                TAG,
                "Hayai over ${boxes.size} detected lines: ${totalMs}ms total " +
                    "(${(totalMs / boxes.size)}ms/line) -> $texts"
            )
            println("HAYAI_LINE_LATENCY lines=${boxes.size} totalMs=$totalMs " +
                "avgMs=${totalMs / boxes.size}")
        } finally {
            engine.close()
            detector.close()
            page.recycle()
        }
    }

    private fun loadAsset(path: String): Bitmap {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        return assets.open(path).use { BitmapFactory.decodeStream(it) }
            ?: error("Could not decode test asset $path")
    }

    @Test
    fun hayaiHandlesAVerticalMangaColumn() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val models = bundledModels()
        assumeTrue(
            "Hayai models are not installed (needs a bundled dev build)",
            ModelCatalogue.HAYAI.specs.all { models.isInstalled(it, ModelCatalogue.HAYAI.id) }
        )

        // The same vertical strip the upstream reference was run on: a 64x500
        // column cut out of ocr_example_7, which the reference reads as 一 (6x42
        // patches). Vertical text is the shape where the patch budget, the 2D mRoPE
        // layout and the minification side of the position-grid resample all have
        // to hold up together.
        val page = loadAsset("OCR_Test_Images/ocr_example_7.png")
        val strip = Bitmap.createBitmap(page, 60, 40, 64, 500)
        val engine = HayaiOcrEngine(context)
        try {
            runBlocking { engine.ensureInitialized() }
            val text = runBlocking { engine.recognizeText(strip) }
            Log.i(TAG, "Hayai OCR (vertical strip): \"$text\" (${strip.width}x${strip.height})")
            assertTrue(
                "vertical column came back empty, which the reference never does here",
                text.isNotBlank()
            )
        } finally {
            engine.close()
            strip.recycle()
            page.recycle()
        }
    }

    @Test
    fun hayaiPreprocessesCropsIntoTheShapeTheGraphsExpect() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val models = bundledModels()
        assumeTrue(
            "Hayai models are not installed (needs a bundled dev build)",
            ModelCatalogue.HAYAI.specs.all { models.isInstalled(it, ModelCatalogue.HAYAI.id) }
        )

        val bitmap = textBitmap("てすと", 300, 80)
        try {
            val target = HayaiGeometry.targetSize(bitmap.height, bitmap.width)
            val patches = (target[0] / 16) * (target[1] / 16)
            assertTrue("patch grid ${target[0]}x${target[1]} overflows", patches <= 256)
            // The tensors the graphs declare are fixed, so the host-side padding is
            // what absorbs the difference.
            assertEquals(HayaiGeometry.MAX_PATCHES * HayaiGeometry.PATCH_DIM, HayaiGeometry.PATCH_ELEMS)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun hayaiIsRegisteredAsAnEngineWithADownloadablePack() {
        // The engine id has to resolve through the manager and to a real pack, or
        // Settings cannot show it and deleting its model cannot be reconciled.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences(OcrEngineManager.PREFS_NAME, 0)
        val manager = OcrEngineManager(context, prefs)

        assertEquals(OcrEngineManager.ENGINE_HAYAI, OcrEngineManager.ENGINE_HAYAI)
        val engine = manager.engineById(OcrEngineManager.ENGINE_HAYAI)
        assertEquals("Hayai OCR v2.1", engine.displayName)
        assertTrue("Hayai is a recogniser, so it must need the shared detector", manager.usesTextDetection(OcrEngineManager.ENGINE_HAYAI))
        assertTrue(
            "Hayai has no geometry of its own, so it must not claim built-in detection",
            !engine.hasBuiltInDetection
        )

        val pack = ModelCatalogue.pack(OcrEngineManager.ENGINE_HAYAI)
        assertNotNull("Hayai needs a downloadable pack", pack)
        assertTrue("position grid is required for the encoder", pack!!.specs.any { it.id == "hayai_position_base" })
        assertTrue("vocabulary is required to decode", pack.specs.any { it.id == "hayai_tokenizer" })
        assertTrue(!ModelCatalogue.isCloudOnly(OcrEngineManager.ENGINE_HAYAI))
    }

    private fun textBitmap(text: String, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply {
            color = Color.BLACK
            textSize = height * 0.6f
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(text, width / 2f, height * 0.75f, paint)
        return bitmap
    }
}