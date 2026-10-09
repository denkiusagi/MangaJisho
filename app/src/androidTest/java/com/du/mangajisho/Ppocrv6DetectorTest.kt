package com.du.mangajisho

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.ocr.DbDetectors
import com.du.mangajisho.ocr.DbTextDetector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression test for the PP-OCRv6 manga detector on arm64: the published FP16
 * weights ran natively in FP16 on arm64 and returned an all-zero probability map
 * for the detector's large (~960px) inputs (no lines detected), while working on
 * x86_64. The detector is now bundled FP32 (see [DbDetectors.PPOCR_V6_MANGA]),
 * which must find lines on large inputs on every ABI.
 */
@RunWith(AndroidJUnit4::class)
class Ppocrv6DetectorTest {

    private fun loadAsset(name: String): Bitmap {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        return assets.open("OCR_Test_Images/$name").use { BitmapFactory.decodeStream(it) }
    }

    @Test
    fun detectsLargeInputOnArm64() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        // Skipped in a download-only build, where the detector is not in the APK.
        assumeTrue(
            "PP-OCRv6 detector is not bundled in this build",
            com.du.mangajisho.ocr.models.ModelRepository(ctx).modelsAreBundled
        )
        val detector = DbTextDetector(ctx, DbDetectors.PPOCR_V6_MANGA)
        try {
            detector.ensureInitialized()

            // 960x960 exercises the large-input path that overflowed in FP16.
            val synth = Bitmap.createBitmap(960, 960, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(synth)
            canvas.drawColor(Color.WHITE)
            canvas.drawText(
                "日本語テスト", 60f, 500f,
                Paint().apply {
                    color = Color.BLACK
                    textSize = 160f
                    isAntiAlias = true
                }
            )
            assertTrue("v6 detector found no lines on a 960x960 input", detector.detect(synth).isNotEmpty())

            // And a real reference image (vertical text).
            assertTrue(
                "v6 detector found no lines on ocr_example_1.png",
                detector.detect(loadAsset("ocr_example_1.png")).isNotEmpty()
            )
        } finally {
            detector.close()
        }
    }
}
