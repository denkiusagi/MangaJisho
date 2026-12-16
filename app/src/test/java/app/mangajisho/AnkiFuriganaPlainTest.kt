package app.mangajisho

import app.mangajisho.anki.AnkiCardFormat
import app.mangajisho.anki.AnkiField
import app.mangajisho.anki.AnkiNoteBuilder
import app.mangajisho.anki.AnkiNoteContext
import app.mangajisho.anki.CardFormatType
import app.mangajisho.anki.template.SentenceFuriganaResolver
import app.mangajisho.anki.template.cleanAnkiFieldValue
import app.mangajisho.anki.template.formatFuriganaPlain
import app.mangajisho.dictionary.JapaneseText
import de.manhhao.hoshi.GlossaryEntry
import de.manhhao.hoshi.LookupResult
import de.manhhao.hoshi.TermResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the Anki furigana-plain format (`kanji[reading]`).
 *
 * Anki's `{{furigana:Field}}` filter takes everything contiguously before
 * `[` as the ruby base, so a plain-text segment glued onto an annotated one
 * renders the reading over `まぁ俺`, `は今回` or `を抜` instead of `俺`,
 * `今回`, `抜`. The serializer already emitted Yomitan's boundary spaces,
 * but the final field cleanup (`removeJapaneseIntercharacterWhitespace`)
 * ate exactly those spaces (both sides are Japanese), gluing every base on
 * both `{sentence-furigana-plain}` (Sentence) and `{furigana-plain}`
 * (WordReading) fields. See `references/bugfix.md`.
 */
class AnkiFuriganaPlainTest {

    // ---- formatFuriganaPlain (the shared joiner) ----

    @Test
    fun plainTextBeforeAnnotatedSegmentGetsASpaceBoundary() {
        assertEquals(
            "なんか 梟[ふくろう]",
            formatFuriganaPlain(
                listOf(
                    JapaneseText.FuriganaSegment("なんか", ""),
                    JapaneseText.FuriganaSegment("梟", "ふくろう")
                )
            )
        )
    }

    @Test
    fun multipleAnnotationsEachKeepTheirOwnBoundary() {
        assertEquals(
            "まぁ 俺[おれ]は 今回[こんかい]",
            formatFuriganaPlain(
                listOf(
                    JapaneseText.FuriganaSegment("まぁ", ""),
                    JapaneseText.FuriganaSegment("俺", "おれ"),
                    JapaneseText.FuriganaSegment("は", ""),
                    JapaneseText.FuriganaSegment("今回", "こんかい")
                )
            )
        )
    }

    @Test
    fun plainSegmentBetweenAnnotationsKeepsOneBoundaryOnly() {
        assertEquals(
            "手[て]を 抜[ぬ]く",
            formatFuriganaPlain(
                listOf(
                    JapaneseText.FuriganaSegment("手", "て"),
                    JapaneseText.FuriganaSegment("を", ""),
                    JapaneseText.FuriganaSegment("抜", "ぬ"),
                    JapaneseText.FuriganaSegment("く", "")
                )
            )
        )
        assertEquals(
            "打[う]ち 明[あ]ける",
            formatFuriganaPlain(
                listOf(
                    JapaneseText.FuriganaSegment("打", "う"),
                    JapaneseText.FuriganaSegment("ち", ""),
                    JapaneseText.FuriganaSegment("明", "あ"),
                    JapaneseText.FuriganaSegment("ける", "")
                )
            )
        )
    }

    @Test
    fun kanaBeforeKanjiCompoundKeepsBoundary() {
        assertEquals(
            "バッテリーの 故障[こしょう]",
            formatFuriganaPlain(
                listOf(
                    JapaneseText.FuriganaSegment("バッテリーの", ""),
                    JapaneseText.FuriganaSegment("故障", "こしょう")
                )
            )
        )
    }

    @Test
    fun annotatedSegmentAtStartHasNoLeadingSpace() {
        assertEquals(
            "今回[こんかい]",
            formatFuriganaPlain(listOf(JapaneseText.FuriganaSegment("今回", "こんかい")))
        )
    }

    @Test
    fun pureKanaTokenEmitsNoBrackets() {
        assertEquals(
            "ねこ",
            formatFuriganaPlain(
                listOf(
                    JapaneseText.FuriganaSegment("ね", ""),
                    JapaneseText.FuriganaSegment("こ", "")
                )
            )
        )
    }

    @Test
    fun contiguousKanjiCompoundWithOneReadingIsUnchanged() {
        assertEquals(
            "全校[ぜんこう]",
            formatFuriganaPlain(listOf(JapaneseText.FuriganaSegment("全校", "ぜんこう")))
        )
    }

    @Test
    fun adjacentAnnotatedSegmentsAreSpaceSeparated() {
        // Yomitan reference shape (知[し]り 合[あ]い): both annotated, one space.
        assertEquals(
            "知[し]り 合[あ]い",
            formatFuriganaPlain(
                listOf(
                    JapaneseText.FuriganaSegment("知", "し"),
                    JapaneseText.FuriganaSegment("り", ""),
                    JapaneseText.FuriganaSegment("合", "あ"),
                    JapaneseText.FuriganaSegment("い", "")
                )
            )
        )
    }

    // ---- cleanAnkiFieldValue (the furigana-aware field cleanup) ----

    @Test
    fun fieldCleanupPreservesFuriganaBoundaries() {
        assertEquals(
            "まぁ 俺[おれ]は 今回[こんかい]",
            cleanAnkiFieldValue("まぁ 俺[おれ]は 今回[こんかい]")
        )
        assertEquals(
            "手[て]を 抜[ぬ]く",
            cleanAnkiFieldValue("手[て]を 抜[ぬ]く")
        )
        // Idempotent: cleaning twice changes nothing.
        assertEquals(
            "まぁ 俺[おれ]は 今回[こんかい]",
            cleanAnkiFieldValue(cleanAnkiFieldValue("まぁ 俺[おれ]は 今回[こんかい]"))
        )
    }

    @Test
    fun fieldCleanupStillStripsStrayOcrSpaces() {
        assertEquals("陽だまりでとかされたい", cleanAnkiFieldValue("陽 だまり で とかされたい"))
        assertEquals("日本語 and English", cleanAnkiFieldValue("日本 語 and English"))
    }

    @Test
    fun fieldCleanupStripsStraySpacesOnlyOutsideAnnotations() {
        // A stray OCR space inside the plain text is removed; the boundary
        // space before the annotated base survives.
        assertEquals("猫と 犬[けん]", cleanAnkiFieldValue("猫 と 犬[けん]"))
        assertEquals("にゃんが 猫[ねこ]", cleanAnkiFieldValue("にゃん が 猫[ねこ]"))
        // A doubled boundary collapses to the single space Anki absorbs.
        assertEquals("猫 はん[かん]", cleanAnkiFieldValue("猫  はん[かん]"))
    }

    @Test
    fun nonFuriganaBracketsAreUntouched() {
        assertEquals("[sound:neko.mp3]", cleanAnkiFieldValue("[sound:neko.mp3]"))
        assertEquals("猫[sound:neko.mp3]", cleanAnkiFieldValue("猫[sound:neko.mp3]"))
        assertEquals("文字[1]", cleanAnkiFieldValue("文字[1]"))
        assertEquals("note[abc]", cleanAnkiFieldValue("note[abc]"))
    }

    @Test
    fun legitimateKanaBasesPassThrough() {
        // Whole-term fallback and all-kana bases: reading covers the full base,
        // they must never be rewritten.
        assertEquals("何か[なにか]", cleanAnkiFieldValue("何か[なにか]"))
        assertEquals("コーヒー[こーひー]", cleanAnkiFieldValue("コーヒー[こーひー]"))
    }

    @Test
    fun rubyHtmlHasNoBracketMarkupToProtect() {
        assertEquals(
            "<ruby>食<rt>た</rt></ruby>べる",
            cleanAnkiFieldValue("<ruby>食<rt>た</rt></ruby>べる")
        )
    }

    // ---- end-to-end through the note builder + real template ----

    private fun defaultSource(): String {
        val candidates = listOf(
            File("src/main/assets/anki/default-field-templates.handlebars"),
            File("app/src/main/assets/anki/default-field-templates.handlebars")
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError("default template asset not found")
    }

    private fun fakeHit(surface: String, reading: String) = LookupResult(
        matched = surface,
        deinflected = surface,
        process = emptyArray(),
        term = TermResult(surface, reading, "", 0, emptyArray(), emptyArray(), emptyArray()),
        preprocessorSteps = 0
    )

    private fun fakeResolver(vararg pairs: Pair<String, String>) = SentenceFuriganaResolver { remainder ->
        val key = pairs.map { it.first }
            .filter { remainder.startsWith(it) }
            .maxByOrNull { it.length }
        key?.let { fakeHit(it, pairs.first { p -> p.first == it }.second) }
    }

    /**
     * Anki's `{{furigana:Field}}` filter: one optional leading space is
     * absorbed into the match, everything else contiguously before `[`
     * becomes the ruby base.
     */
    private fun ankiFuriganaHtml(field: String): String =
        Regex(" ?([^\\s\\[\\]]+)\\[([^\\[\\]]*)\\]").replace(field) { m ->
            "<ruby><rb>${m.groupValues[1]}</rb><rt>${m.groupValues[2]}</rt></ruby>"
        }

    @Test
    fun exportedFieldsCarryBoundarySpaces() = runBlocking {
        val entry = fakeHit("手を抜く", "てをぬく")
        val format = AnkiCardFormat(
            type = CardFormatType.TERM,
            name = "t",
            fields = linkedMapOf(
                "Sentence" to AnkiField("{sentence-furigana-plain}"),
                "WordReading" to AnkiField("{furigana-plain}")
            )
        )
        val context = AnkiNoteContext(
            fullQuery = "まぁ俺は今回だ",
            sentence = "まぁ俺は今回だ"
        )
        val build = AnkiNoteBuilder.createNote(
            entry = entry,
            format = format,
            context = context,
            extraTags = emptyList(),
            templateSource = defaultSource(),
            furiganaResolver = fakeResolver("俺" to "おれ", "今回" to "こんかい")
        )

        assertEquals("まぁ 俺[おれ]は 今回[こんかい]だ", build.note.fields["Sentence"])
        assertEquals("手[て]を 抜[ぬ]く", build.note.fields["WordReading"])
    }

    @Test
    fun ankiFuriganaFilterRendersKanjiOnlyBases() = runBlocking {
        val entry = fakeHit("打ち明ける", "うちあける")
        val format = AnkiCardFormat(
            type = CardFormatType.TERM,
            name = "t",
            fields = linkedMapOf(
                "Sentence" to AnkiField("{sentence-furigana-plain}"),
                "WordReading" to AnkiField("{furigana-plain}")
            )
        )
        val context = AnkiNoteContext(fullQuery = "打ち明ける", sentence = "打ち明ける")
        val build = AnkiNoteBuilder.createNote(
            entry = entry,
            format = format,
            context = context,
            extraTags = emptyList(),
            templateSource = defaultSource(),
            furiganaResolver = fakeResolver("打ち明ける" to "うちあける")
        )

        val wordReading = build.note.fields["WordReading"]
        assertEquals("打[う]ち 明[あ]ける", wordReading)
        val html = ankiFuriganaHtml(wordReading!!)
        assertTrue(html.contains("<ruby><rb>打</rb><rt>う</rt></ruby>"))
        assertTrue(html.contains("<ruby><rb>明</rb><rt>あ</rt></ruby>"))
        // Never a ruby base with leading kana.
        listOf("まぁ俺", "は今回", "を抜", "ち明", "なんか梟").forEach { bad ->
            assertFalse("ruby base must never be $bad", html.contains("<rb>$bad</rb>"))
        }

        val sentence = build.note.fields["Sentence"]
        val sentenceHtml = ankiFuriganaHtml(sentence!!)
        assertTrue(sentenceHtml.contains("<ruby><rb>打</rb><rt>う</rt></ruby>"))
        assertFalse(sentenceHtml.contains("<rb>ち明</rb>"))
    }
}
