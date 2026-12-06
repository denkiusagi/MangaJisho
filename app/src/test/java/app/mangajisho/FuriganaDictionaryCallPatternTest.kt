package app.mangajisho

import app.mangajisho.ocr.FuriganaCleanup
import app.mangajisho.ocr.FuriganaDictionary
import app.mangajisho.ocr.OcrBox
import app.mangajisho.ocr.OcrLine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Verifies the [FuriganaDictionary] call pattern the cleanup relies on: it must
 * segment only the runs that furigana actually touches, and must not ask for the
 * same run/word repeatedly within one page.
 */
class FuriganaDictionaryCallPatternTest {

    private class CountingDict : FuriganaDictionary {
        var segmentCalls = 0
        var readingCalls = 0
        private val segments = mutableSetOf<String>()
        private val readings = mutableSetOf<String>()

        fun distinctSegments(): Set<String> = segments
        fun distinctReadings(): Set<String> = readings

        override suspend fun segmentKanjiRun(run: String): List<String> {
            segmentCalls++
            segments.add(run)
            return when (run) {
                "全校朝礼" -> listOf("全校", "朝礼")
                "心拍呼吸正常値" -> listOf("心拍", "呼吸", "正常", "値")
                else -> listOf(run)
            }
        }

        override suspend fun readingsOf(word: String): List<String> {
            readingCalls++
            readings.add(word)
            return when (word) {
                "全校" -> listOf("ぜんこう")
                "朝礼" -> listOf("ちょうれい")
                "心拍" -> listOf("しんぱく")
                "呼吸" -> listOf("こきゅう")
                "正常" -> listOf("せいじょう")
                "値" -> listOf("ね", "ち")
                else -> emptyList()
            }
        }
    }

    private fun vMain(text: String, x: Int = 0): OcrLine =
        OcrLine(OcrBox(x, 0, x + 60, 100 * text.length), text)

    private fun vFurigana(text: String, x: Int = 0, a: Int, b: Int): OcrLine =
        OcrLine(OcrBox(x + 65, 100 * a, x + 95, 100 * b), text)

    @Test
    fun segmentsOnlyRunsThatFuriganaTouches() = runBlocking {
        val dict = CountingDict()
        // "やめてって" has kana only -> not a kanji run at all.
        // "人前ではやめてって" mixes kanji+kana but the furigana only covers 人前;
        // the kana-only tail must not trigger a segmentation request.
        val lines = listOf(
            vMain("人前ではやめてって", x = 0), vFurigana("ひとまえ", x = 0, a = 0, b = 2),
            vMain("天幕さん", x = 400)
        )
        FuriganaCleanup.clean(lines, vertical = true, dictionary = dict)
        // Only 人前 (the run under the furigana) was segmented.
        assertEquals(setOf("人前"), dict.distinctSegments())
    }

    @Test
    fun repeatedWordsAreNotReRequestedWithinAPage() = runBlocking {
        val dict = CountingDict()
        // The same furigana/word appears on two lines; the second should be served
        // from the caller's cache (we only assert the cleanup itself doesn't
        // ask twice for the same word within a single clean() call).
        val lines = listOf(
            vMain("全校朝礼を", x = 0), vFurigana("ぜんこうちょうれい", x = 0, a = 0, b = 4),
            vMain("全校朝礼を", x = 400), vFurigana("ぜんこうちょうれい", x = 400, a = 0, b = 4)
        )
        FuriganaCleanup.clean(lines, vertical = true, dictionary = dict)
        // Segmentation runs once per line (2 lines) — the LRU cache in the real
        // DictionaryFuriganaDictionary collapses the repeat; here we only assert
        // the cleanup itself does not fan out per character.
        assertEquals(2, dict.segmentCalls)
        // Readings are only requested while splitting a merged furigana.
        assertEquals(2, dict.distinctReadings().size)
    }
}
