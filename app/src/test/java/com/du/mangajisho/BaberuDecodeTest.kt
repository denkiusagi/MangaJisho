package com.du.mangajisho

import com.du.mangajisho.ocr.BaberuDecode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaberuDecodeTest {

    @Test
    fun repetitionPenalty_scalesNegativeUpAndPositiveDown() {
        val logits = floatArrayOf(-2.0f, 3.0f, 0.5f)
        BaberuDecode.applyRepetitionPenalty(logits, setOf(0, 1, 2))
        assertEquals(-2.4f, logits[0], 1e-6f)
        assertEquals(2.5f, logits[1], 1e-6f)
        assertEquals(0.5f / 1.2f, logits[2], 1e-6f)
    }

    @Test
    fun repetitionPenalty_leavesUnseenAlone() {
        val logits = floatArrayOf(-2.0f, 3.0f)
        BaberuDecode.applyRepetitionPenalty(logits, setOf(0))
        assertEquals(-2.4f, logits[0], 1e-6f)
        assertEquals(3.0f, logits[1], 1e-6f)
    }

    @Test
    fun contentRun_capTriggersAtMaxRun() {
        // Token 7 is content; 12 trailing copies hit the cap.
        val content = BooleanArray(16).apply { this[7] = true }
        val logits = FloatArray(16) { 0.1f }
        logits[7] = 5.0f
        BaberuDecode.capContentRun(logits, List(12) { 7 }, content)
        assertEquals(Float.NEGATIVE_INFINITY, logits[7], 0.0f)
    }

    @Test
    fun contentRun_belowMaxRunUntouched() {
        val content = BooleanArray(16).apply { this[7] = true }
        val logits = FloatArray(16) { 0.1f }
        logits[7] = 5.0f
        BaberuDecode.capContentRun(logits, List(11) { 7 }, content)
        assertEquals(5.0f, logits[7], 0.0f)
    }

    @Test
    fun contentRun_brokenRunUntouched() {
        val content = BooleanArray(16).apply { this[7] = true }
        val logits = FloatArray(16) { 0.1f }
        val tokens = List(11) { 7 } + 8 + List(11) { 7 }
        BaberuDecode.capContentRun(logits, tokens, content)
        assertEquals(0.1f, logits[7], 0.0f)
    }

    @Test
    fun contentRun_nonContentNeverCapped() {
        val content = BooleanArray(16)
        val logits = FloatArray(16) { 0.1f }
        BaberuDecode.capContentRun(logits, List(50) { 7 }, content)
        assertEquals(0.1f, logits[7], 0.0f)
    }

    @Test
    fun argmax_picksLargest() {
        assertEquals(2, BaberuDecode.argmax(floatArrayOf(0.1f, -5.0f, 9.0f, 1.0f)))
    }

    @Test
    fun decodeIds_skipsSpecialsAndMapsCharset() {
        val charset = listOf("あ", "ア", "漢")
        // 0..3 special, 4 -> あ, 6 -> 漢, 999 out of range.
        assertEquals("あ漢", BaberuDecode.decodeIds(listOf(0, 1, 2, 3, 4, 6, 999), charset))
    }

    @Test
    fun isContentChar_classifiesLikeReference() {
        assertTrue(BaberuDecode.isContentChar("あ"))
        assertTrue(BaberuDecode.isContentChar("漢"))
        assertTrue(BaberuDecode.isContentChar("A"))
        assertTrue(BaberuDecode.isContentChar("5"))
        // Excluded run-cap chars.
        assertFalse(BaberuDecode.isContentChar("ー"))
        assertFalse(BaberuDecode.isContentChar("〜"))
        // Punctuation and multi-char strings are not content.
        assertFalse(BaberuDecode.isContentChar("！"))
        assertFalse(BaberuDecode.isContentChar("。"))
        assertFalse(BaberuDecode.isContentChar("ab"))
        assertFalse(BaberuDecode.isContentChar(""))
    }
}
