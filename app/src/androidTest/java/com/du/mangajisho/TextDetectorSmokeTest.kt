package com.du.mangajisho

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.ocr.DbDetectors
import com.du.mangajisho.ocr.DbTextDetector
import com.du.mangajisho.ocr.models.ModelRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device smoke tests for the DBNet detectors: resolves each model through
 * [ModelRepository], creates the ORT session (validates it runs on this CPU),
 * and detects a synthetic text line. The exact boxes are not asserted; finding
 * at least one line is the pass.
 *
 * Skipped in a download-only build, where the weights are not in the APK.
 */
@RunWith(AndroidJUnit4::class)
class TextDetectorSmokeTest {

    /** Skips the test unless this build can supply the weights itself. */
    private fun requireBundledModels() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(
            "detector models are not bundled in this build",
            ModelRepository(context).modelsAreBundled
        )
    }

    private fun syntheticLine(): Bitmap {
        val bitmap = Bitmap.createBitmap(400, 120, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply {
            color = Color.BLACK
            textSize = 64f
            isAntiAlias = true
        }
        canvas.drawText("こんにちは", 20f, 80f, paint)
        return bitmap
    }

    @Test
    fun ppocrv5DetectsSyntheticTextLine() {
        requireBundledModels()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val detector = DbTextDetector(context, DbDetectors.PPOCR_V5)
        try {
            runBlocking { detector.ensureInitialized() }
            assertTrue(detector.isReady)
            val boxes = runBlocking { detector.detect(syntheticLine()) }
            assertTrue("expected at least one detected line, got ${boxes.size}", boxes.isNotEmpty())
        } finally {
            detector.close()
        }
    }

    @Test
    fun ppocrv6MangaDetectsSyntheticTextLine() {
        requireBundledModels()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val detector = DbTextDetector(context, DbDetectors.PPOCR_V6_MANGA)
        try {
            runBlocking { detector.ensureInitialized() }
            assertTrue(detector.isReady)
            val boxes = runBlocking { detector.detect(syntheticLine()) }
            assertTrue("expected at least one detected line, got ${boxes.size}", boxes.isNotEmpty())
        } finally {
            detector.close()
        }
    }
}
