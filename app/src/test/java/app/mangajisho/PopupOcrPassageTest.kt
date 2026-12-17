package app.mangajisho

import app.mangajisho.ocr.FuriganaSentence
import app.mangajisho.ocr.OcrBlock
import app.mangajisho.ocr.OcrBox
import app.mangajisho.ocr.OcrResult
import app.mangajisho.ocr.popupSentenceRanges
import app.mangajisho.ocr.toPopupPassage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupOcrPassageTest {

    @Test
    fun popupPassageUsesAllBlocksAndKeepsTheJoinedFuriganaMaps() {
        val firstBlock = FuriganaSentence.of(
            annotated = "全校(ぜんこう)",
            plain = "全校",
            furiganaRanges = listOf(2..7),
            plainOfAnnotated = listOf(0, 1, 0, 0, 0, 0, 0, 0, 2)
        )
        val joined = FuriganaSentence.joinLines(
            listOf(firstBlock, FuriganaSentence.plain("頼むぞ。"))
        )
        val result = OcrResult.Success(
            text = joined.annotated,
            furigana = joined,
            blocks = listOf(
                OcrBlock(OcrBox(0, 0, 10, 10), emptyList(), firstBlock.annotated, firstBlock),
                OcrBlock(OcrBox(10, 0, 20, 10), emptyList(), "頼むぞ。")
            )
        )

        val passage = result.toPopupPassage()

        assertSame(joined, passage)
        assertEquals("全校頼むぞ。", passage.plain)
        assertEquals("全校(ぜんこう)頼むぞ。", passage.annotated)
        assertTrue(passage.hasFurigana)
    }

    @Test
    fun popupCanKeepAWholePassageWhileCameraBlocksKeepSentenceNavigation() {
        val passage = FuriganaSentence.plain("一文。二文！")

        assertEquals(listOf(0..5), popupSentenceRanges(passage, enableSentenceNavigation = false))
        assertEquals(
            listOf(0..2, 3..5),
            popupSentenceRanges(passage, enableSentenceNavigation = true)
        )
    }

    @Test
    fun popupPassageFallsBackToTheCompleteRawResultWithoutFurigana() {
        val result = OcrResult.Success(
            text = "頼むぞ。後半も読む。",
            blocks = listOf(
                OcrBlock(OcrBox(0, 0, 10, 10), emptyList(), "頼むぞ。"),
                OcrBlock(OcrBox(10, 0, 20, 10), emptyList(), "後半も読む。")
            )
        )

        assertEquals(result.text, result.toPopupPassage().plain)
    }
}
