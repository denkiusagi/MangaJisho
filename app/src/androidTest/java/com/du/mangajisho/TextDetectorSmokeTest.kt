package com.du.mangajisho

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.ocr.TextDetector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device smoke test for the PP-OCRv5 text detector: copies the bundled
 * model, creates the ORT session (validates it runs on this CPU), and detects
 * a synthetic text line. The exact boxes are not asserted; finding at least
 * one line is the pass.
 */
@RunWith(AndroidJUnit4::class)
class TextDetectorSmokeTest {

    @Test
    fun detectsSyntheticTextLine() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val detector = TextDetector(context)
        try {
            runBlocking { detector.ensureInitialized() }
            assertTrue(detector.isReady)

            val bitmap = Bitmap.createBitmap(400, 120, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint().apply {
                color = Color.BLACK
                textSize = 64f
                isAntiAlias = true
            }
            canvas.drawText("こんにちは", 20f, 80f, paint)

            val boxes = runBlocking { detector.detect(bitmap) }
            assertTrue("expected at least one detected line, got ${boxes.size}", boxes.isNotEmpty())
        } finally {
            detector.close()
        }
    }
}
