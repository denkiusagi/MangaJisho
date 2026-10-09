package com.du.mangajisho

import com.du.mangajisho.ocr.DbPostProcess
import com.du.mangajisho.ocr.Ppocrv6Decode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Unit tests for the PP-OCRv6 manga engine's pure-JVM pieces: vocabulary
 * construction, greedy CTC decoding, the detector resize rule, DB
 * post-processing with the manga parameters, and manga reading order. The ONNX
 * inference itself is covered by the on-device smoke test.
 */
class Ppocrv6MangaTest {

    // --- vocabulary -------------------------------------------------------

    @Test
    fun buildVocabWrapsDictWithBlankAndSpace() {
        val vocab = Ppocrv6Decode.buildVocab(listOf("!", "#", "あ"))
        assertEquals(5, vocab.size)
        assertEquals("blank", vocab[0])
        assertEquals("!", vocab[1])
        assertEquals("#", vocab[2])
        assertEquals("あ", vocab[3])
        assertEquals(" ", vocab[4])
    }

    @Test
    fun bundledDictHasExpectedVocabSize() {
        // Lives in the optional-models source set, which only the bundled dev
        // build packages (see the mjBundleModels flag in build.gradle.kts).
        val dict = File("src/models/assets/ocr_ppocrv6/ppocrv6_dict.txt")
        assertTrue("dict not found from ${File(".").absolutePath}", dict.isFile)
        val lines = dict.bufferedReader(Charsets.UTF_8).use { it.readLines() }
        val vocab = Ppocrv6Decode.buildVocab(lines)
        // 18,708 symbols + blank + space, matching the model's 18,710 logits.
        assertEquals(18710, vocab.size)
        assertEquals("blank", vocab[0])
        assertEquals(" ", vocab[18709])
    }

    // --- CTC decoding -----------------------------------------------------

    @Test
    fun ctcGreedySkipsBlanksAndCollapsesRepeats() {
        val vocab = listOf("blank", "あ", "い", " ")
        // argmax path: blank, あ, あ, い, blank, space
        val logits = floatArrayOf(
            // t0 -> blank
            2f, -1f, -1f, -1f,
            // t1 -> あ
            -1f, 2f, -1f, -1f,
            // t2 -> あ (repeat, collapsed)
            -1f, 2f, -1f, -1f,
            // t3 -> い
            -1f, -1f, 2f, -1f,
            // t4 -> blank
            2f, -1f, -1f, -1f,
            // t5 -> space
            -1f, -1f, -1f, 2f
        )
        assertEquals("あい ", Ppocrv6Decode.ctcGreedyDecode(logits, 6, 4, vocab))
    }

    @Test
    fun ctcGreedyCollapseIsResetByBlankBetweenRepeats() {
        val vocab = listOf("blank", "a", "b")
        // a, blank, a -> both a's are emitted (blank breaks the run).
        val logits = floatArrayOf(
            0f, 2f, -1f,
            2f, -1f, -1f,
            0f, 2f, -1f
        )
        assertEquals("aa", Ppocrv6Decode.ctcGreedyDecode(logits, 3, 3, vocab))
    }

    @Test
    fun ctcGreedyStopsOnTruncatedLogits() {
        val vocab = listOf("blank", "x")
        assertEquals("x", Ppocrv6Decode.ctcGreedyDecode(floatArrayOf(-1f, 2f), 2, 2, vocab))
        assertEquals("", Ppocrv6Decode.ctcGreedyDecode(floatArrayOf(), 4, 2, vocab))
    }

    // --- detector resize --------------------------------------------------

    @Test
    fun resizeCapsLongSideAndKeepsMultiplesOf32() {
        val (rw, rh) = DbPostProcess.resizeForDetection(1000, 500, 960, 32)
        assertEquals(960, rw)
        assertEquals(480, rh)
        assertEquals(0, rw % 32)
        assertEquals(0, rh % 32)
    }

    @Test
    fun resizeUpscalesSmallImages() {
        val (rw, rh) = DbPostProcess.resizeForDetection(100, 50, 960, 32)
        assertEquals(960, rw)
        assertEquals(480, rh)
    }

    @Test
    fun resizeUsesAreaBudgetForLongStrips() {
        // 1080x2400 is 2.2:1, so the 3:4-page area budget applies; the result
        // must not be squashed to a 960-long-side thumbnail.
        val (rw, rh) = DbPostProcess.resizeForDetection(1080, 2400, 960, 32)
        assertEquals(544, rw)
        assertEquals(1248, rh)
        assertTrue(rh > 960)
    }

    @Test
    fun resizeDegenerateIsNonZero() {
        val (rw, rh) = DbPostProcess.resizeForDetection(0, 0, 960, 32)
        assertEquals(32, rw)
        assertEquals(32, rh)
    }

    // --- DB post-processing with manga params -----------------------------

    @Test
    fun mangaParamsKeepWeakerTextThatDefaultThresholdWouldDrop() {
        val w = 80
        val h = 40
        val map = FloatArray(w * h) { 0.02f }
        // A line whose mean confidence sits between the default box threshold
        // (0.6) and the manga one (0.25).
        for (y in 10 until 25) for (x in 5 until 70) map[y * w + x] = 0.4f

        val manga = DbPostProcess.extractBoxes(
            map, w, h, thresh = 0.15f, boxThresh = 0.25f, unclipRatio = 1.4f, minSize = 3
        )
        val defaults = DbPostProcess.extractBoxes(map, w, h)
        assertEquals(1, manga.size)
        assertEquals(0, defaults.size)
    }

    // --- manga reading order ----------------------------------------------

    private fun box(l: Float, t: Float, r: Float, b: Float) = DbPostProcess.Box(l, t, r, b, 1f)

    @Test
    fun orientationVoteRecognizesVerticalColumns() {
        val column = box(0f, 0f, 20f, 100f)
        assertTrue(DbPostProcess.isVerticalOrientation(listOf(column, column), pagePortrait = false))

        val row = box(0f, 0f, 100f, 20f)
        assertFalse(DbPostProcess.isVerticalOrientation(listOf(row, row), pagePortrait = false))
    }

    @Test
    fun verticalLinesReadRightToLeft() {
        val left = box(0f, 0f, 20f, 100f)
        val right = box(40f, 0f, 60f, 100f)

        val ordered = DbPostProcess.sortMangaReadingOrder(listOf(left, right), pagePortrait = true)
        assertEquals(listOf(right, left), ordered)
    }

    @Test
    fun horizontalLinesReadTopToBottom() {
        val top = box(0f, 0f, 100f, 20f)
        val bottom = box(0f, 40f, 100f, 60f)

        val ordered = DbPostProcess.sortMangaReadingOrder(listOf(bottom, top), pagePortrait = false)
        assertEquals(listOf(top, bottom), ordered)
    }
}
