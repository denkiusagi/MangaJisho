package app.mangajisho

import app.mangajisho.ui.ocr.calculateInSampleSize
import app.mangajisho.ui.ocr.fitDecodeDimensions
import org.junit.Assert.assertEquals
import org.junit.Test

class BitmapDecodeSizingTest {
    @Test
    fun sampleSizeUsesLongSideForLandscapeAndPortraitStrips() {
        assertEquals(8, calculateInSampleSize(16_000, 500, 2_048))
        assertEquals(8, calculateInSampleSize(500, 16_000, 2_048))
        assertEquals(1, calculateInSampleSize(2_048, 1_000, 2_048))
    }

    @Test
    fun finalDimensionsNeverExceedCapAndPreserveAspectRatio() {
        assertEquals(
            2_048 to 64,
            fitDecodeDimensions(32_000, 1_000, 2_048).let { it.width to it.height }
        )
        assertEquals(
            64 to 2_048,
            fitDecodeDimensions(1_000, 32_000, 2_048).let { it.width to it.height }
        )
        assertEquals(
            1 to 2_048,
            fitDecodeDimensions(1, 10_000, 2_048).let { it.width to it.height }
        )
    }
}
