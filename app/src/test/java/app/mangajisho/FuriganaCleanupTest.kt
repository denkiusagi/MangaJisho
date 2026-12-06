package app.mangajisho

import app.mangajisho.ocr.FuriganaBrackets
import app.mangajisho.ocr.FuriganaCleanup
import app.mangajisho.ocr.FuriganaDictionary
import app.mangajisho.ocr.OcrBox
import app.mangajisho.ocr.OcrLine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the post-OCR [FuriganaCleanup], driven by synthetic line
 * geometry (main lines + furigana boxes) and a fake dictionary. Cases are modelled
 * on the reference images under `app/src/androidTest/assets/OCR_Test_Images/`;
 * expected strings are compared with whitespace removed, because line joining
 * is a display choice and not part of the cleanup contract.
 */
class FuriganaCleanupTest {

    /** Fake dictionary: per-run word segmentation + per-word readings. */
    private class FakeDict(
        private val segments: Map<String, List<String>>,
        private val readings: Map<String, List<String>>
    ) : FuriganaDictionary {
        override suspend fun segmentKanjiRun(run: String): List<String> =
            segments[run] ?: listOf(run)

        override suspend fun readingsOf(word: String): List<String> = readings[word] ?: emptyList()
    }

    /**
     * Stands in for a **populated** dictionary that simply has no entry for the
     * run: [app.mangajisho.dictionary.DictionaryFuriganaDictionary]
     * falls back to one character per word on a lookup miss, so every word
     * boundary here is a single kanji. Whatever the cleanup does with that, it
     * must still be driven by the furigana box's geometry, not by the segmentation.
     */
    private class PerCharDict : FuriganaDictionary {
        override suspend fun segmentKanjiRun(run: String): List<String> = run.map { it.toString() }
        override suspend fun readingsOf(word: String): List<String> = emptyList()
    }

    // Vertical main line at x: each character is 100px tall; box is 60px wide.
    private fun vMain(text: String, x: Int = 0, char: Int = 100): OcrLine =
        OcrLine(OcrBox(x, 0, x + 60, char * text.length), text)

    // Vertical furigana covering characters [a, b): 30px wide, parked just right of x.
    private fun vFurigana(text: String, x: Int = 0, a: Int, b: Int, char: Int = 100): OcrLine =
        OcrLine(OcrBox(x + 65, char * a, x + 95, char * b), text)

    // Horizontal main line at x: each character is 100px wide; box is 60px tall.
    private fun hMain(text: String, x: Int = 0, char: Int = 100): OcrLine =
        OcrLine(OcrBox(x, 0, x + char * text.length, 60), text)

    // Horizontal furigana covering characters [a, b): parked just above the line.
    private fun hFurigana(text: String, x: Int = 0, a: Int, b: Int, char: Int = 100): OcrLine =
        OcrLine(OcrBox(x + char * a, -40, x + char * b, -5), text)

    private fun clean(
        lines: List<OcrLine>,
        vertical: Boolean,
        dict: FuriganaDictionary,
        brackets: FuriganaBrackets = FuriganaBrackets.DEFAULT
    ): String = runBlocking {
        FuriganaCleanup.clean(lines, vertical = vertical, dictionary = dict, brackets = brackets)
            .annotated.replace(" ", "")
    }

    @Test
    fun mergedFuriganaSplitsAcrossWords() {
        // 全校朝礼を + merged furigana ぜんこうちょうれい, and 始めます + はじ.
        val vMainText = "全校朝礼を"
        val dict = FakeDict(
            mapOf("全校朝礼" to listOf("全校", "朝礼"), "始" to listOf("始")),
            mapOf(
                "全校" to listOf("ぜんこう"),
                "朝礼" to listOf("ちょうれい"),
                "始" to listOf("はじ")
            )
        )
        val lines = listOf(
            vMain(vMainText, x = 0), vFurigana("ぜんこうちょうれい", x = 0, a = 0, b = 4),
            vMain("始めます", x = 200), vFurigana("はじ", x = 200, a = 0, b = 1)
        )
// Line 1 is 全校朝礼を (its trailing particle has no reading), line 2 is
        // 始めます with furigana over 始 only. Lines join with a space, which this
        // helper strips.
        assertEquals(
            "全校(ぜんこう)朝礼(ちょうれい)" + vMainText[4] + "始(はじ)めます",
            clean(lines, vertical = true, dict = dict)
        )
    }

    @Test
    fun mergedFuriganaAcrossFourWordsUsesOcrReadingForLast() {
        // 心拍呼吸正常値: dictionary says 値→ね, but the OCR furigana ends in ち.
        val dict = FakeDict(
            mapOf("心拍呼吸正常値" to listOf("心拍", "呼吸", "正常", "値")),
            mapOf(
                "心拍" to listOf("しんぱく"), "呼吸" to listOf("こきゅう"),
                "正常" to listOf("せいじょう"), "値" to listOf("ね", "ち")
            )
        )
        val lines = listOf(
            vMain("心拍呼吸正常値"), vFurigana("しんぱくこきゅうせいじょうち", a = 0, b = 7)
        )
        assertEquals(
            "心拍(しんぱく)呼吸(こきゅう)正常(せいじょう)値(ち)",
            clean(lines, vertical = true, dict = dict)
        )
    }

    @Test
    fun incompleteFuriganaLeavesTheUncoveredWordUnannotated() {
        // 度過剰値 where the `ど` over 度 was never detected, so the furigana is only
        // `かじょうち` (6) for three words. Splitting must not invent kana: it
        // should leave 度 bare and give 過剰/値 their real readings.
        val dict = FakeDict(
            mapOf("度過剰値" to listOf("度", "過剰", "値")),
            mapOf(
                "度" to listOf("たび", "ど"),
                "過剰" to listOf("かじょう"),
                "値" to listOf("ね", "ち")
            )
        )
        val lines = listOf(
            vMain("お人よし度過剰値…"), vFurigana("かじょうち", a = 4, b = 8)
        )
        // 度 is left bare; かじょう belongs to 過剰.
        assertEquals("お人よし度過剰(かじょう)値(ち)…", clean(lines, vertical = true, dict = dict))
    }

    @Test
    fun unplacedTrailingFuriganaGoesToTheFollowingWord() {
        // Furigana `かじょうち` detected over 度過剰 only (its box stops before 値);
        // the trailing ち must still reach the adjacent uncovered 値.
        val dict = FakeDict(
            mapOf("度過剰値" to listOf("度", "過剰", "値")),
            mapOf(
                "度" to listOf("たび", "ど"),
                "過剰" to listOf("かじょう"),
                "値" to listOf("ね", "ち")
            )
        )
        val lines = listOf(
            vMain("お人よし度過剰値…"), vFurigana("かじょうち", a = 4, b = 7)
        )
        assertEquals("お人よし度過剰(かじょう)値(ち)…", clean(lines, vertical = true, dict = dict))
    }

    @Test
    fun singleWordFuriganaUsesOcrReadingNotDictionary() {
        // 人前: dictionary's first reading is にんまえ, but the furigana says ひとまえ.
        val dict = FakeDict(
            mapOf("人前" to listOf("人前")),
            mapOf("人前" to listOf("にんまえ"))
        )
        val lines = listOf(vMain("人前では"), vFurigana("ひとまえ", a = 0, b = 2))
        assertEquals("人前(ひとまえ)では", clean(lines, vertical = true, dict = dict))
    }

    @Test
    fun horizontalPerCharacterFuriganaMergesIntoWord() {
        // 番外編: ばん over 番, がい over 外 (word 番外), 編 has no detected furigana.
        val dict = FakeDict(
            mapOf("番外編" to listOf("番外", "編")),
            mapOf("番外" to listOf("ばんがい"), "編" to listOf("へん"))
        )
        val lines = listOf(
            hMain("番外編"), hFurigana("ばん", a = 0, b = 1), hFurigana("がい", a = 1, b = 2)
        )
        assertEquals("番外(ばんがい)編", clean(lines, vertical = false, dict = dict))
    }

    @Test
    fun lineWithoutKanjiIsLeftAlone() {
        val dict = FakeDict(emptyMap(), emptyMap())
        val lines = listOf(vMain("やめてって", x = 0), vMain("ストップ!", x = 200))
        assertEquals("やめてってストップ!", clean(lines, vertical = true, dict = dict))
    }

    @Test
    fun noDictionaryKeepsMergedReadingOnFirstWord() {
        // Without a dictionary the furigana cannot be split, but it is still attached.
        val dict = FakeDict(emptyMap(), emptyMap())
        val lines = listOf(vMain("全校朝礼を"), vFurigana("ぜんこうちょうれい", a = 0, b = 4))
        assertEquals("全校朝礼(ぜんこうちょうれい)を", clean(lines, vertical = true, dict = dict))
    }

    @Test
    fun furiganaWithNoKanjiCoverageIsIgnoredWithoutBreakingOthers() {
        // A furigana box that overlaps no kanji (regression: previously threw when
        // the skipped furigana desynchronised the reading/range lists) must not
        // stop the neighbouring furigana from being applied.
        val dict = FakeDict(
            mapOf("全校朝礼" to listOf("全校", "朝礼")),
            mapOf("全校" to listOf("ぜんこう"), "朝礼" to listOf("ちょうれい"))
        )
        // First furigana sits over the trailing kana `を` (no kanji under it), the
        // second is the real one covering the whole kanji run.
        val lines = listOf(
            vMain("全校朝礼を"), vFurigana("をよ", a = 4, b = 5),
            vFurigana("ぜんこうちょうれい", a = 0, b = 4)
        )
        assertEquals("全校(ぜんこう)朝礼(ちょうれい)を", clean(lines, vertical = true, dict = dict))
    }

    @Test
    fun stripAnnotationsRemovesKanaReadings() {
        assertEquals(
            "全校朝礼を始めます",
            FuriganaCleanup.stripAnnotations("全校(ぜんこう)朝礼(ちょうれい)を始めます(はじ)")
        )
        // Non-kana parentheses are preserved.
        assertEquals("A(B)全校", FuriganaCleanup.stripAnnotations("A(B)全校(ぜんこう)"))
    }

    @Test
    fun stripAnnotationsHonoursTheChosenBrackets() {
        val text = "全校〔ぜんこう〕朝礼"
        assertEquals("全校朝礼", FuriganaCleanup.stripAnnotations(text, FuriganaBrackets.TORTOISE))
        // The default pair does not match this text at all.
        assertEquals(text, FuriganaCleanup.stripAnnotations(text))
        // No brackets in use -> nothing to strip.
        assertEquals(
            "全校ぜんこう",
            FuriganaCleanup.stripAnnotations("全校ぜんこう", FuriganaBrackets.NONE)
        )
    }

    @Test
    fun readingsRenderInTheChosenBrackets() {
        val dict = FakeDict(
            mapOf("人前" to listOf("人前")),
            mapOf("人前" to listOf("にんまえ"))
        )
        val lines = listOf(vMain("人前では"), vFurigana("ひとまえ", a = 0, b = 2))
        assertEquals(
            "人前〔ひとまえ〕では",
            clean(lines, vertical = true, dict = dict, brackets = FuriganaBrackets.TORTOISE)
        )
        assertEquals(
            "人前「ひとまえ」では",
            clean(lines, vertical = true, dict = dict, brackets = FuriganaBrackets.CORNER)
        )
        assertEquals(
            "人前ひとまえでは",
            clean(lines, vertical = true, dict = dict, brackets = FuriganaBrackets.NONE)
        )
    }

    /**
     * Regression for `人「ひとまえ」前では` (reported on ocr_example_3): when the
     * segmenter hands back only single-kanji words — which is what the real
     * adapter does for any word the dictionary lacks — the reading must still
     * land after the *last* kanji the furigana box covers, because that placement
     * comes from the box geometry, not from the segmentation.
     */
    @Test
    fun singleKanjiWordsStillGetTheReadingAfterTheWholeRun() {
        val lines = listOf(vMain("人前ではやめて"), vFurigana("ひとまえ", a = 0, b = 2))
        assertEquals(
            "人前(ひとまえ)ではやめて",
            clean(lines, vertical = true, dict = PerCharDict())
        )
    }

    /**
     * The Settings → Popup dictionary preview passage
     * (`SideTabAccessibilityService.showSamplePopup`): a vertical column with
     * its furigana beside it. Pinned because the preview fabricates those two boxes
     * and nothing else exercises them — if the geometry stops reading as a furigana
     * pair the popup silently loses the furigana the kana toggle exists to show,
     * with no failure anywhere else.
     */
    @Test
    fun thePopupPreviewPassageComesOutAnnotated() {
        val dict = FakeDict(
            segments = mapOf("漫画" to listOf("漫画")),
            readings = mapOf("漫画" to listOf("まんが"))
        )
        val lines = listOf(vMain("漫画"), vFurigana("まんが", a = 0, b = 2))
        assertEquals("漫画(まんが)", clean(lines, vertical = true, dict = dict))
        // The same two boxes with a dictionary that knows nothing about the run:
        // placement still comes from the box, so the reading lands identically.
        assertEquals(
            "漫画(まんが)",
            clean(lines, vertical = true, dict = PerCharDict())
        )
    }

    /**
     * Per-character furigana over a run the segmenter cannot resolve still ends up
     * merged, because the boxes abut and are re-joined before placement — the
     * DP then hands the whole reading to the last word, which is the only
     * placement the box geometry supports. `horizontalPerCharacterFuriganaMerges-
     * IntoWord` covers the same passage once the dictionary *does* know the
     * word, which is the only difference between the two.
     */
    @Test
    fun perCharacterFuriganaOverUnresolvedWordsMergesAndAnchorsLast() {
        val lines = listOf(
            hMain("番外編"), hFurigana("ばん", a = 0, b = 1), hFurigana("がい", a = 1, b = 2)
        )
        assertEquals(
            "番外(ばんがい)編",
            clean(lines, vertical = false, dict = PerCharDict())
        )
    }

    @Test
    fun aFuriganaBoxCoveringOneKanjiOfManyStaysOnThatKanji() {
        val lines = listOf(vMain("人前ではやめて"), vFurigana("ひと", a = 0, b = 1))
        assertEquals(
            "人(ひと)前ではやめて",
            clean(lines, vertical = true, dict = PerCharDict())
        )
    }

    /**
     * `ocr_example_4`'s 度過剰値, reproduced with the real boxes: the furigana
     * arrives as two stacked boxes (`かじょう` then `ち`) because the detector
     * split it arbitrarily, and the second one sits low enough to cover only
     * the trailing ASCII dots. Merged back into one furigana they land on 剰 and 値
     * as intended, and the dictionary — not the geometry — splits the reading
     * back into かじょう over 過剰 and ち over 値.
     */
    @Test
    fun contiguousFuriganaBoxesAreRejoinedBeforePlacement() {
        val dict = FakeDict(
            mapOf("度過剰値" to listOf("度", "過剰", "値")),
            mapOf(
                "度" to listOf("たび", "ど"),
                "過剰" to listOf("かじょう"),
                "値" to listOf("ね", "ち")
            )
        )
        val lines = listOf(
            // 11 characters over 466px, so the furigana box at y=280..405 really is
            // shifted low relative to 過剰値 - the failure being reproduced.
            OcrLine(OcrBox(0, 0, 60, 466), "お人よし度過剰値..."),
            OcrLine(OcrBox(65, 280, 95, 373), "かじょう"),
            OcrLine(OcrBox(66, 378, 96, 405), "ち")
        )
        assertEquals(
            "お人よし度過剰(かじょう)値(ち)...",
            clean(lines, vertical = true, dict = dict)
        )
    }

    /** Furigana over two clearly separate words must not be glued into one. */
    @Test
    fun distantFuriganaBoxesStayApart() {
        val dict = FakeDict(
            mapOf("全校朝礼" to listOf("全校", "朝礼")),
            mapOf("全校" to listOf("ぜんこう"), "朝礼" to listOf("ちょうれい"))
        )
        // 4 characters over 800px, so 全校 occupies y 0..400 and 朝礼 y 400..800.
        // One box sits over each word's first character and they are 300px apart.
        val lines = listOf(
            OcrLine(OcrBox(0, 0, 60, 800), "全校朝礼"),
            OcrLine(OcrBox(65, 0, 95, 100), "ぜんこう"),
            OcrLine(OcrBox(65, 400, 95, 500), "ちょうれい")
        )
        assertEquals("全校(ぜんこう)朝礼(ちょうれい)", clean(lines, vertical = true, dict = dict))
    }

    @Test
    fun bothFormsAreReturnedSoTheHostCanToggleThem() {
        val dict = FakeDict(
            mapOf("全校" to listOf("全校")),
            mapOf("全校" to listOf("ぜんこう"))
        )
        val lines = listOf(vMain("全校は"), vFurigana("ぜんこう", a = 0, b = 2))
        val sentence = runBlocking {
            FuriganaCleanup.clean(lines, vertical = true, dictionary = dict)
        }
        assertEquals("全校(ぜんこう)は", sentence.annotated)
        assertEquals("全校は", sentence.plain)
        assertTrue(sentence.hasFurigana)
        assertEquals("全校(ぜんこう)は", sentence.text(showFurigana = true))
        assertEquals("全校は", sentence.text(showFurigana = false))
    }

    /**
     * The index maps that [FuriganaSentence] hands the popup must be built from
     * the *real* annotated string, not just a hand-written fixture. A stray
     * leading entry in the annotated→plain map used to shift every offset, so a
     * plain word start mapped into the reading that followed it and the popup's
     * highlight and picker bar landed on the wrong characters whenever the
     * readings were shown.
     */
    @Test
    fun producedIndexMapsPointAtTheRightCharacters() {
        val dict = FakeDict(
            mapOf("全校朝礼" to listOf("全校", "朝礼")),
            mapOf("全校" to listOf("ぜんこう"), "朝礼" to listOf("ちょうれい"))
        )
        val lines = listOf(vMain("全校朝礼を"), vFurigana("ぜんこうちょうれい", a = 0, b = 4))
        val sentence = runBlocking {
            FuriganaCleanup.clean(lines, vertical = true, dictionary = dict)
        }
        assertEquals("全校(ぜんこう)朝礼(ちょうれい)を", sentence.annotated)
        assertEquals("全校朝礼を", sentence.plain)
        // A tap on a kana anchors the lookup on the word that reading annotates.
        assertEquals("kana over 全校", 0, sentence.plainIndexOf(3))
        assertEquals("kana over 朝礼", 2, sentence.plainIndexOf(11))
        // A plain word start maps to the leading kanji, never into its reading.
        assertEquals(0, sentence.annotatedIndexOf(0))
        assertEquals(8, sentence.annotatedIndexOf(2))
        // The highlight covers the word plus its reading, and stops there.
        assertEquals(0 until 8, sentence.annotatedSpanFor(0, 2))
        assertEquals(8 until 17, sentence.annotatedSpanFor(2, 4))
    }

    @Test
    fun aPassageWithoutFuriganaHasNothingToToggle() {
        val dict = FakeDict(emptyMap(), emptyMap())
        val lines = listOf(vMain("やめてって", x = 0), vMain("ストップ!", x = 200))
        val sentence = runBlocking {
            FuriganaCleanup.clean(lines, vertical = true, dictionary = dict)
        }
        // Lines are joined the way the un-cleaned path joins them (stitchOcrLines):
        // no separator between ordinary lines, a space only after sentence
        // punctuation. A line break is not a word break in Japanese.
        assertEquals("やめてってストップ!", sentence.annotated)
        assertEquals(sentence.annotated, sentence.plain)
        assertFalse(sentence.hasFurigana)
    }

    /**
     * A cleaned passage must read identically to the same lines without cleanup,
     * including where the lines meet. A blanket space join used to insert spaces
     * the raw OCR never had (`人前では やめてって`), which also breaks a popup
     * lookup of a word spanning the boundary.
     */
    @Test
    fun cleanedTextJoinsLinesLikeTheRawText() {
        val dict = FakeDict(emptyMap(), emptyMap())
        val lines = listOf(
            vMain("全校は", x = 0),
            vMain("別世界。", x = 0),
            vMain("もう帰る。", x = 0)
        )
        val sentence = runBlocking {
            FuriganaCleanup.clean(lines, vertical = false, dictionary = dict)
        }
        // Only the boundary after "。" gets a space; 全校は ends mid-clause, and in
        // Japanese a line break is not a word break.
        assertEquals("全校は別世界。 もう帰る。", sentence.annotated)
        assertEquals(sentence.annotated, sentence.plain)
    }

    /**
     * A split the dictionary does not support must be abandoned in favour of the
     * box: 四皇 is not in Jitendex so it segments to 四 + 皇, and the DP could
     * "match" よ to 四 (one of its readings) and hand the rest to 皇 as a pure
     * guess, producing 四(よ)皇(んこう). The reading belongs after the word the
     * furigana box actually covers.
     */
    @Test
    fun anUnsupportedSplitFallsBackToTheBox() {
        val dict = FakeDict(
            mapOf("四皇" to listOf("四", "皇")),
            mapOf("四" to listOf("し", "よん", "よ"), "皇" to listOf("すめ", "すべ"))
        )
        val lines = listOf(vMain("「四皇」の"), vFurigana("よんこう", a = 1, b = 3))
        assertEquals("「四皇(よんこう)」の", clean(lines, vertical = true, dict = dict))
    }

    /**
     * **No furigana is ever silently dropped.** Whatever the split, every kana the
     * detector read has to come back out of the rendered text: the readings in
     * the output must concatenate to exactly the readings that went in. This is
     * the invariant that catches the failure mode where the DP places part of a
     * reading, cannot place the rest, and quietly drops it — which renders a
     * half-reading as if it were a complete one.
     *
     * Checked across dictionaries that explain the reading well, explain it
     * badly, and explain it not at all.
     */
    @Test
    fun everyRecognisedKanaSurvivesIntoTheOutput() {
        data class Case(
            val segments: Map<String, List<String>>,
            val readings: Map<String, List<String>>,
            val furigana: String
        )

        val good = mapOf(
            "度" to listOf("たび", "ど"),
            "過 excess" to listOf("かじょう"),
            "値" to listOf("ね", "ち")
        )
        val poor = mapOf("度" to listOf("たび"), "過 excess" to listOf("か"), "値" to listOf("ね"))
        val segmented = mapOf("度過 excess値" to listOf("度", "過 excess", "値"))
        val cases = listOf(
            Case(segmented, good, "かじょうち"),
            Case(segmented, poor, "かじょうち"),
            Case(segmented, emptyMap(), "かじょうち"),
            Case(segmented, good, "ち"),
            Case(
                mapOf("度過 excess値" to listOf("度過 excess値")),
                mapOf("度過 excess値" to listOf("どかじょうち")),
                "どかじょうち"
            )
        )
        for (case in cases) {
            val dict = FakeDict(case.segments, case.readings)
            val out = clean(
                listOf(vMain("度過 excess値"), vFurigana(case.furigana, a = 0, b = 3)),
                vertical = true,
                dict = dict
            )
            val rendered = Regex("\\(([^)]*)\\)").findAll(out)
                .map { it.groupValues[1] }
                .joinToString("")
            assertEquals("furigana lost for ${case.furigana}", case.furigana, rendered)
        }
    }

    /**
     * The trusted path still splits: every slice is a real reading, so the DP's
     * boundaries are kept even though 度 ends up bare.
     */
    @Test
    fun aFullySupportedSplitIsStillApplied() {
        val dict = FakeDict(
            mapOf("心拍呼吸正常値" to listOf("心拍", "呼吸", "正常", "値")),
            mapOf(
                "心拍" to listOf("しんぱく"), "呼吸" to listOf("こきゅう"),
                "正常" to listOf("せいじょう"), "値" to listOf("ね", "ち")
            )
        )
        val lines =
            listOf(vMain("心拍呼吸正常値"), vFurigana("しんぱくこきゅうせいじょうち", a = 0, b = 7))
        assertEquals(
            "心拍(しんぱく)呼吸(こきゅう)正常(せいじょう)値(ち)",
            clean(lines, vertical = true, dict = dict)
        )
    }
}
