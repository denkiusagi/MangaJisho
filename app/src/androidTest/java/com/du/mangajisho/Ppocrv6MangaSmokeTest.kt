package com.du.mangajisho

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.ocr.Ppocrv6MangaOcrEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device smoke test for the PP-OCRv6 manga pipeline: copies the bundled
 * models, creates both ORT sessions (validates that the FP16 graphs load on the
 * Android CPU EP), and runs detection + recognition end to end. The synthetic
 * image's content is not asserted; completing without exception is the pass.
 */
@RunWith(AndroidJUnit4::class)
class Ppocrv6MangaSmokeTest {

    @Test
    fun ppocrv6MangaRunsEndToEnd() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = Ppocrv6MangaOcrEngine(context)
        try {
            runBlocking { engine.ensureInitialized() }
            assertTrue(engine.isReady)

            val bitmap = Bitmap.createBitmap(360, 240, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint().apply {
                color = Color.BLACK
                textSize = 44f
                isAntiAlias = true
            }
            canvas.drawText("日本語", 20f, 120f, paint)

            val text = runBlocking { engine.recognizeText(bitmap) }
            assertTrue(text.isNotEmpty())

            // Vertical text exercises the upright rotation path.
            val vertical = Bitmap.createBitmap(120, 360, Bitmap.Config.ARGB_8888)
            val vCanvas = Canvas(vertical)
            vCanvas.drawColor(Color.WHITE)
            val vPaint = Paint().apply {
                color = Color.BLACK
                textSize = 40f
                isAntiAlias = true
            }
            "これは縦書き".forEachIndexed { i, ch ->
                vCanvas.drawText(ch.toString(), 40f, 50f + i * 44f, vPaint)
            }
            val verticalText = runBlocking { engine.recognizeText(vertical) }
            assertTrue(verticalText.isNotEmpty())
        } finally {
            engine.close()
        }
    }
}
