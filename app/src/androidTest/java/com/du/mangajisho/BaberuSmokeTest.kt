package com.du.mangajisho

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.ocr.BaberuOcrEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device smoke test for the Baberu OCR pipeline: copies the bundled
 * models, creates all three ORT sessions (validates MatMulNBits/int8 support
 * on this CPU), and runs vision + prefill + step decode end to end. Content
 * is not asserted (synthetic image); completion without exception is the pass.
 */
@RunWith(AndroidJUnit4::class)
class BaberuSmokeTest {

    @Test
    fun baberuRecognizesSyntheticText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = BaberuOcrEngine(context)
        try {
            runBlocking { engine.ensureInitialized() }
            assertTrue(engine.isReady)

            val bitmap = Bitmap.createBitmap(224, 224, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint().apply {
                color = Color.BLACK
                textSize = 64f
                isAntiAlias = true
            }
            canvas.drawText("あいう", 20f, 120f, paint)

            val text = runBlocking { engine.recognizeText(bitmap) }
            assertTrue(text != null)
        } finally {
            engine.close()
        }
    }
}
