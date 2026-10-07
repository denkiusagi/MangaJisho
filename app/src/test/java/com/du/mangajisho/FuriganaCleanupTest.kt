package com.du.mangajisho

import com.du.mangajisho.ocr.FuriganaCleanup
import com.du.mangajisho.ocr.FuriganaDictionary
import com.du.mangajisho.ocr.OcrBox
import com.du.mangajisho.ocr.OcrLine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for the post-OCR [FuriganaCleanup], driven by synthetic line
 * geometry (main lines + ruby boxes) and a fake dictionary. The cases mirror the
 * six images in `screenshots/OCR_Test_Images/expected_results.txt`; the expected
 * strings are compared with whitespace removed (line joining is a display
 * choice, not part of the cleanup contract).
 */
class FuriganaCleanupTest {

    /** Fake dictionary: per-run word segmentation + per-word readings. */
    private class FakeDict(
        private val segments: Map<String, List<String>>,
        private val readings: Map<String, List<String>>
    ) : FuriganaDictionary {
        override suspend fun segmentKanjiRun(run: String): List<String> = segments[run] ?: listOf(run)
        override suspend fun readingsOf(word: String): List<String> = readings[word] ?: emptyList()
    }

    // Vertical main line at x: each character is 100px tall; box is 60px wide.
    private fun vMain(text: String, x: Int = 0, char: Int = 100): OcrLine =
        OcrLine(OcrBox(x, 0, x + 60, char * text.length), text)

    // Vertical ruby covering characters [a, b): 30px wide, parked just right of x.
    private fun vRuby(text: String, x: Int = 0, a: Int, b: Int, char: Int = 100): OcrLine =
        OcrLine(OcrBox(x + 65, char * a, x + 95, char * b), text)

    // Horizontal main line at x: each character is 100px wide; box is 60px tall.
    private fun hMain(text: String, x: Int = 0, char: Int = 100): OcrLine =
        OcrLine(OcrBox(x, 0, x + char * text.length, 60), text)

    // Horizontal ruby covering characters [a, b): parked just above the line.
    private fun hRuby(text: String, x: Int = 0, a: Int, b: Int, char: Int = 100): OcrLine =
        OcrLine(OcrBox(x + char * a, -40, x + char * b, -5), text)

    private fun clean(
        lines: List<OcrLine>,
        vertical: Boolean,
        dict: FuriganaDictionary
    ): String = runBlocking {
        FuriganaCleanup.clean(lines, pagePortrait = vertical, vertical = vertical, dictionary = dict)
            .replace(" ", "")
    }

    @Test
    fun mergedRubySplitsAcrossWords() {
        // 全校朝礼を + merged ruby ぜんこうちょうれい, and 始めます + はじ.
        val dict = FakeDict(
            mapOf("全校朝礼" to listOf("全校", "朝礼"), "始" to listOf("始")),
            mapOf("全校" to listOf("ぜんこう"), "朝礼" to listOf("ちょうれい"), "始" to listOf("はじ"))
        )
        val lines = listOf(
            vMain("全校朝礼を", x = 0), vRuby("ぜんこうちょうれい", x = 0, a = 0, b = 4),
            vMain("始めます", x = 200), vRuby("はじ", x = 200, a = 0, b = 1)
        )
        assertEquals("(ぜんこう)全校(ちょうれい)朝礼を(はじ)始めます", clean(lines, vertical = true, dict = dict))
    }

    @Test
    fun mergedRubyAcrossFourWordsUsesOcrReadingForLast() {
        // 心拍呼吸正常値: dictionary says 値→ね, but the OCR ruby ends in ち.
        val dict = FakeDict(
            mapOf("心拍呼吸正常値" to listOf("心拍", "呼吸", "正常", "値")),
            mapOf(
                "心拍" to listOf("しんぱく"), "呼吸" to listOf("こきゅう"),
                "正常" to listOf("せいじょう"), "値" to listOf("ね", "ち")
            )
        )
        val lines = listOf(
            vMain("心拍呼吸正常値"), vRuby("しんぱくこきゅうせいじょうち", a = 0, b = 7)
        )
        assertEquals("(しんぱく)心拍(こきゅう)呼吸(せいじょう)正常(ち)値", clean(lines, vertical = true, dict = dict))
    }

    @Test
    fun singleWordRubyUsesOcrReadingNotDictionary() {
        // 人前: dictionary's first reading is にんまえ, but the ruby says ひとまえ.
        val dict = FakeDict(
            mapOf("人前" to listOf("人前")),
            mapOf("人前" to listOf("にんまえ"))
        )
        val lines = listOf(vMain("人前では"), vRuby("ひとまえ", a = 0, b = 2))
        assertEquals("(ひとまえ)人前では", clean(lines, vertical = true, dict = dict))
    }

    @Test
    fun horizontalPerCharacterRubyMergesIntoWord() {
        // 番外編: ばん over 番, がい over 外 (word 番外), 編 has no detected ruby.
        val dict = FakeDict(
            mapOf("番外編" to listOf("番外", "編")),
            mapOf("番外" to listOf("ばんがい"), "編" to listOf("へん"))
        )
        val lines = listOf(
            hMain("番外編"), hRuby("ばん", a = 0, b = 1), hRuby("がい", a = 1, b = 2)
        )
        assertEquals("(ばんがい)番外編", clean(lines, vertical = false, dict = dict))
    }

    @Test
    fun lineWithoutKanjiIsLeftAlone() {
        val dict = FakeDict(emptyMap(), emptyMap())
        val lines = listOf(vMain("やめてって", x = 0), vMain("ストップ!", x = 200))
        assertEquals("やめてってストップ!", clean(lines, vertical = true, dict = dict))
    }

    @Test
    fun noDictionaryKeepsMergedReadingOnFirstWord() {
        // Without a dictionary the ruby cannot be split, but it is still attached.
        val dict = FakeDict(emptyMap(), emptyMap())
        val lines = listOf(vMain("全校朝礼を"), vRuby("ぜんこうちょうれい", a = 0, b = 4))
        assertEquals("(ぜんこうちょうれい)全校朝礼を", clean(lines, vertical = true, dict = dict))
    }

    @Test
    fun stripAnnotationsRemovesKanaReadings() {
        assertEquals("全校朝礼を始めます", FuriganaCleanup.stripAnnotations("(ぜんこう)全校(ちょうれい)朝礼を(はじ)始めます"))
        // Non-kana parentheses are preserved.
        assertEquals("A(B)全校", FuriganaCleanup.stripAnnotations("A(B)(ぜんこう)全校"))
    }

    @Test
    fun firstWordIndexSkipsLeadingAnnotation() {
        val firstJapanese = { s: String -> s.indexOfFirst { it.code in 0x3040..0x30FF || it.code in 0x4E00..0x9FFF } }
        assertEquals(6, FuriganaCleanup.firstWordIndex("(ぜんこう)全校", firstJapanese))
        assertEquals(0, FuriganaCleanup.firstWordIndex("全校朝礼", firstJapanese))
    }
}
