package com.du.mangajisho

import com.du.mangajisho.ocr.OcrEngineManager
import com.du.mangajisho.ocr.clampIdleTimeoutMs
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Rules for the idle-unload timeout that releases OCR model memory.
 *
 * A model loaded for one lookup used to stay resident for the whole process;
 * these pin the range and default the Settings slider operates on.
 */
class OcrIdleTimeoutTest {

    @Test
    fun `default is thirty minutes`() {
        assertEquals(30L * 60_000L, OcrEngineManager.DEFAULT_IDLE_TIMEOUT_MS)
    }

    @Test
    fun `range is ten minutes to two hours`() {
        assertEquals(10L * 60_000L, OcrEngineManager.MIN_IDLE_TIMEOUT_MS)
        assertEquals(120L * 60_000L, OcrEngineManager.MAX_IDLE_TIMEOUT_MS)
    }

    @Test
    fun `default sits inside the range`() {
        assertEquals(
            OcrEngineManager.DEFAULT_IDLE_TIMEOUT_MS,
            clampIdleTimeoutMs(OcrEngineManager.DEFAULT_IDLE_TIMEOUT_MS)
        )
    }

    @Test
    fun `below the minimum clamps up`() {
        assertEquals(OcrEngineManager.MIN_IDLE_TIMEOUT_MS, clampIdleTimeoutMs(0L))
    }

    @Test
    fun `above the maximum clamps down`() {
        assertEquals(
            OcrEngineManager.MAX_IDLE_TIMEOUT_MS,
            clampIdleTimeoutMs(Long.MAX_VALUE)
        )
    }

    @Test
    fun `values inside the range are untouched`() {
        val fortyFive = 45L * 60_000L
        assertEquals(fortyFive, clampIdleTimeoutMs(fortyFive))
    }

    @Test
    fun `clamping is idempotent`() {
        for (ms in listOf(0L, 60_000L, 45L * 60_000L, Long.MAX_VALUE)) {
            assertEquals(clampIdleTimeoutMs(ms), clampIdleTimeoutMs(clampIdleTimeoutMs(ms)))
        }
    }
}
