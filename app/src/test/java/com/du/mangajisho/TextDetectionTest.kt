package com.du.mangajisho

import com.du.mangajisho.ocr.DbPostProcess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

/**
 * Unit tests for the PP-OCRv5 (DBNet) post-processing geometry: connected
 * components -> boxes, unclip expansion, thresholds, and reading-order sorting.
 * The ONNX inference itself is covered by the on-device smoke test.
 */
class TextDetectionTest {

    private fun probMap(w: Int, h: Int, fill: Float): FloatArray = FloatArray(w * h) { fill }

    private fun paintBar(
        map: FloatArray, w: Int,
        left: Int, top: Int, right: Int, bottom: Int, value: Float
    ) {
        for (y in top until bottom) {
            for (x in left until right) map[y * w + x] = value
        }
    }

    @Test
    fun findsSeparatedBarsAndFiltersLowConfidence() {
        val w = 100
        val h = 60
        val map = probMap(w, h, 0.01f)
        paintBar(map, w, 5, 5, 95, 20, 0.95f) // line 1
        paintBar(map, w, 5, 35, 60, 50, 0.90f) // line 2
        paintBar(map, w, 70, 50, 95, 58, 0.20f) // below threshold -> ignored

        val boxes = DbPostProcess.extractBoxes(map, w, h)
        assertEquals(2, boxes.size)
    }

    @Test
    fun readingOrderIsTopToBottomThenLeftToRight() {
        val right = DbPostProcess.Box(50f, 0f, 90f, 20f, 0.9f)
        val left = DbPostProcess.Box(0f, 0f, 40f, 20f, 0.9f)
        val below = DbPostProcess.Box(0f, 40f, 40f, 60f, 0.9f)

        val sorted = DbPostProcess.sortReadingOrder(listOf(right, below, left))
        assertEquals(listOf(left, right, below), sorted)
    }

    @Test
    fun unclipExpandsBoxAroundComponent() {
        val w = 40
        val h = 20
        val map = probMap(w, h, 0f)
        paintBar(map, w, 10, 5, 30, 15, 0.99f)

        val box = DbPostProcess.extractBoxes(map, w, h).single()
        assertTrue("left should expand past 10 but was ${box.left}", box.left < 10f)
        assertTrue("top should expand past 5 but was ${box.top}", box.top < 5f)
        assertTrue("right should expand past 30 but was ${box.right}", box.right > 30f)
        assertTrue("bottom should expand past 15 but was ${box.bottom}", box.bottom > 15f)
    }

    @Test
    fun resizeRoundsToMultipleOf32AndLimitsLongestSide() {
        assertEquals(640 to 192, DbPostProcess.resizeForLimit(633, 194, 960, 32))
        assertEquals(32 to 32, DbPostProcess.resizeForLimit(10, 10, 960, 32))

        val (w, h) = DbPostProcess.resizeForLimit(2000, 1000, 960, 32)
        assertEquals(960, w)
        assertEquals(0, h % 32)
        assertTrue(h in 1..960)
    }

    /**
     * Golden vectors: the real PP-OCRv5 probability maps for
     * `screenshots/example_crop_*.jpg` (captured from the PyTorch/ONNX reference
     * at `TextDetector`'s resize/normalization). Running them through the Kotlin
     * post-processor must reproduce the reference boxes.
     */
    @Test
    fun realProbabilityMapsProduceExpectedBoxes() {
        val crop1 = loadProb("det/crop1_prob_640x192.f32.gz")
        val boxes1 = DbPostProcess.sortReadingOrder(
            DbPostProcess.extractBoxes(crop1.first, crop1.second, crop1.third)
        )
        assertEquals(2, boxes1.size)
        assertBox(boxes1[0], 10.97f, 22.97f, 628.03f, 91.03f)
        assertBox(boxes1[1], 18.89f, 106.89f, 511.11f, 172.11f)

        val crop2 = loadProb("det/crop2_prob_672x352.f32.gz")
        val boxes2 = DbPostProcess.sortReadingOrder(
            DbPostProcess.extractBoxes(crop2.first, crop2.second, crop2.third)
        )
        assertEquals(3, boxes2.size)
        assertBox(boxes2[0], 20.31f, 71.31f, 627.69f, 141.69f)
        assertBox(boxes2[1], 29.59f, 156.59f, 512.41f, 226.41f)
        assertBox(boxes2[2], 26.83f, 262.83f, 398.17f, 311.17f)
    }

    private fun loadProb(name: String): Triple<FloatArray, Int, Int> {
        val bytes = javaClass.getResourceAsStream("/$name")!!.use { raw ->
            GZIPInputStream(raw).use { it.readBytes() }
        }
        val dims = Regex("_(\\d+)x(\\d+)\\.f32\\.gz").find(name)!!
        val w = dims.groupValues[1].toInt()
        val h = dims.groupValues[2].toInt()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val prob = FloatArray(buffer.remaining())
        buffer.get(prob)
        assertEquals(w * h, prob.size)
        return Triple(prob, w, h)
    }

    private fun assertBox(box: DbPostProcess.Box, left: Float, top: Float, right: Float, bottom: Float) {
        assertEquals(left, box.left, 0.05f)
        assertEquals(top, box.top, 0.05f)
        assertEquals(right, box.right, 0.05f)
        assertEquals(bottom, box.bottom, 0.05f)
    }
}
