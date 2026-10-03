package com.du.mangajisho

import com.du.mangajisho.ocr.stitchOcrLines
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for [stitchOcrLines]: multi-line OCR output is concatenated
 * without a space (Japanese has no word spacing), and only gets a joining
 * space when the previous line ends with punctuation.
 */
class OcrStitchTest {

    @Test
    fun singleLineUnchanged() {
        assertEquals("こんにちは世界", stitchOcrLines("こんにちは世界"))
    }

    @Test
    fun linesWithoutPunctuationJoinWithoutSpace() {
        assertEquals(
            "氷の姫は小さな陽だまりでとかされたい",
            stitchOcrLines("氷の姫は小さな陽だまり\nでとかされたい")
        )
    }

    @Test
    fun japanesePeriodGetsSpace() {
        assertEquals("おはよう。 元気ですか", stitchOcrLines("おはよう。\n元気ですか"))
    }

    @Test
    fun commaGetsSpace() {
        assertEquals("りんご、 みかん", stitchOcrLines("りんご、\nみかん"))
        assertEquals("one, two", stitchOcrLines("one,\ntwo"))
    }

    @Test
    fun asciiSentencePunctuationGetsSpace() {
        assertEquals("Hello. World", stitchOcrLines("Hello.\nWorld"))
        assertEquals("Really? Yes", stitchOcrLines("Really?\nYes"))
        assertEquals("Stop! Now", stitchOcrLines("Stop!\nNow"))
    }

    @Test
    fun closingQuoteGetsSpace() {
        assertEquals("「やめて」 といった", stitchOcrLines("「やめて」\nといった"))
    }

    @Test
    fun blankLinesAreDroppedAndEdgeSpacesTrimmed() {
        assertEquals("こんにちは世界", stitchOcrLines("  こんにちは  \n\n  世界  "))
    }

    @Test
    fun crlfIsHandled() {
        assertEquals("こんにちは世界", stitchOcrLines("こんにちは\r\n世界"))
    }
}
