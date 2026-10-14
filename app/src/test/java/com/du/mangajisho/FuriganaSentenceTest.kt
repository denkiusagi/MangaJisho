package com.du.mangajisho

import com.du.mangajisho.ocr.FuriganaBrackets
import com.du.mangajisho.ocr.FuriganaSentence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [FuriganaSentence] is what lets the popup show and hide readings, keep the
 * picked word highlighted across the switch, and hand the dictionary only the
 * bare text. All of that rests on the two index maps, so they are pinned here.
 */
class FuriganaSentenceTest {

    /**
     * 全校(ぜんこう)朝礼(ちょうれい)を over 全校朝礼を.
     *
     * Offsets: 0 全 / 1 校 / 2..7 the reading / 8 朝 / 9 礼 / 10..16 the
     * second reading / 17 を / 18 end. Every offset inside a reading maps back
     * to the start of the word it annotates (`0` or `2`), which is what lets a
     * tap on the kana anchor the lookup on the kanji.
     */
    private val sentence = FuriganaSentence.of(
        annotated = "全校(ぜんこう)朝礼(ちょうれい)を",
        plain = "全校朝礼を",
        rubyRanges = listOf(2..7, 10..16),
        plainOfAnnotated = buildList {
            add(0) // 全
            add(1) // 校
            repeat(6) { add(0) } // (ぜんこう) -> word start 全校
            add(2) // 朝
            add(3) // 礼
            repeat(7) { add(2) } // (ちょうれい) -> word start 朝礼
            add(4) // を
            add(5) // end
        }
    )

    @Test
    fun annotatedOffsetsInsideAReadingMapBackToTheWord() {
        // Tapping the kana must anchor on 全校, not on a position that only
        // exists in the annotated string.
        for (offset in 2..7) {
            assertEquals("offset $offset", 0, sentence.plainIndexOf(offset))
        }
        for (offset in 10..16) {
            assertEquals("offset $offset", 2, sentence.plainIndexOf(offset))
        }
        assertEquals(0, sentence.plainIndexOf(0))
        assertEquals(3, sentence.plainIndexOf(9))
        assertEquals(5, sentence.plainIndexOf(18))
    }

    @Test
    fun plainOffsetsMapOntoTheKanjiNotOntoItsReading() {
        // "First wins" inversion: the word's own character is emitted before its
        // reading, so 2 must land on 朝, not on a kana of `(ちょうれい)`.
        assertEquals(0, sentence.annotatedIndexOf(0))
        assertEquals(1, sentence.annotatedIndexOf(1))
        assertEquals(8, sentence.annotatedIndexOf(2))
        assertEquals(9, sentence.annotatedIndexOf(3))
        assertEquals(17, sentence.annotatedIndexOf(4))
        assertEquals(18, sentence.annotatedIndexOf(5))
    }

    @Test
    fun highlightSpanSwallowsTheReadingThatFollowsTheWord() {
        // 全校 alone -> 全校(ぜんこう)
        assertEquals(0, sentence.annotatedSpanFor(0, 2).first)
        assertEquals(8, sentence.annotatedSpanFor(0, 2).last + 1)
        // 朝礼 alone -> 朝礼(ちょうれい)
        assertEquals(8, sentence.annotatedSpanFor(2, 4).first)
        assertEquals(17, sentence.annotatedSpanFor(2, 4).last + 1)
        // Both words -> both readings, but not the trailing を.
        assertEquals(0, sentence.annotatedSpanFor(0, 4).first)
        assertEquals(17, sentence.annotatedSpanFor(0, 4).last + 1)
        // The whole sentence.
        assertEquals(0, sentence.annotatedSpanFor(0, 5).first)
        assertEquals(18, sentence.annotatedSpanFor(0, 5).last + 1)
    }

    @Test
    fun aWordWithoutAReadingIsNotExtended() {
        assertEquals(0, sentence.annotatedSpanFor(0, 1).first)
        assertEquals(1, sentence.annotatedSpanFor(0, 1).last + 1)
        // を has no reading of its own.
        assertEquals(17, sentence.annotatedSpanFor(4, 5).first)
        assertEquals(18, sentence.annotatedSpanFor(4, 5).last + 1)
    }

    @Test
    fun clampingKeepsOutOfRangeOffsetsUsable() {
        assertEquals(0, sentence.plainIndexOf(-5))
        assertEquals(sentence.plain.length, sentence.plainIndexOf(9_999))
        assertEquals(0, sentence.annotatedIndexOf(-1))
        assertEquals(sentence.annotated.length, sentence.annotatedIndexOf(9_999))
    }

    @Test
    fun textPicksTheRequestedForm() {
        assertTrue(sentence.hasFurigana)
        assertEquals(sentence.annotated, sentence.text(true))
        assertEquals(sentence.plain, sentence.text(false))
        assertEquals(8, sentence.annotatedSpanFor(0, 2).count())
    }

    @Test
    fun plainPassageHasOneSharedFormAndNoReadings() {
        val plain = FuriganaSentence.plain("全校朝礼を")
        assertFalse(plain.hasFurigana)
        assertEquals("全校朝礼を", plain.annotated)
        assertEquals("全校朝礼を", plain.plain)
        // Offsets are the identity mapping, so a host needs no special case.
        assertEquals(3, plain.plainIndexOf(3))
        assertEquals(3, plain.annotatedIndexOf(3))
    }

    @Test
    fun joinRebasesEveryIndexOntoTheJoinedString() {
        val joined = FuriganaSentence.join(
            listOf(sentence, FuriganaSentence.plain("止める。"), sentence),
            separator = " "
        )
        assertEquals(
            "全校(ぜんこう)朝礼(ちょうれい)を 止める。 全校(ぜんこう)朝礼(ちょうれい)を",
            joined.annotated
        )
        assertEquals("全校朝礼を 止める。 全校朝礼を", joined.plain)
        // The separator is one-for-one in both forms: annotated 19 is 止, which
        // is plain offset 6 (5 chars of sentence + the space).
        assertEquals(6, joined.plainIndexOf(19))
        // The third sentence starts at plain 11 -> annotated 24.
        assertEquals(24, joined.annotatedIndexOf(11))
        assertEquals(11, joined.plainIndexOf(24))
        // Readings re-based too, so the third 全校 still highlights as a unit.
        assertEquals(24, joined.annotatedSpanFor(11, 13).first)
        assertEquals(32, joined.annotatedSpanFor(11, 13).last + 1)
        // The middle, reading-free line maps 1:1.
        assertEquals(21, joined.annotatedIndexOf(8))
        assertEquals(8, joined.plainIndexOf(21))
    }

    @Test
    fun joinOfASingleSentenceIsThatSentence() {
        assertTrue(FuriganaSentence.join(listOf(sentence)) === sentence)
        assertEquals("", FuriganaSentence.join(emptyList()).annotated)
    }

    @Test
    fun bracketChoiceOnlyChangesTheWrapper() {
        val wrapped = FuriganaBrackets.entries.associate { it.id to it.wrap("ぜんこう") }
        assertEquals("(ぜんこう)", wrapped["parentheses"])
        assertEquals("〔ぜんこう〕", wrapped["tortoise"])
        assertEquals("【ぜんこう】", wrapped["black_lenticular"])
        // No brackets -> the reading stands alone.
        assertEquals("ぜんこう", wrapped["none"])
        assertTrue(FuriganaBrackets.fromId(null) == FuriganaBrackets.DEFAULT)
        assertTrue(FuriganaBrackets.fromId("nonsense") == FuriganaBrackets.DEFAULT)
        assertTrue(FuriganaBrackets.fromId("tortoise") == FuriganaBrackets.TORTOISE)
        // Ids must be unique and non-empty: they are what the pref stores.
        assertEquals(FuriganaBrackets.entries.size, FuriganaBrackets.entries.map { it.id }.toSet().size)
        assertEquals(
            emptyList<String>(),
            FuriganaBrackets.entries.filter { it.id.isBlank() }.map { it.id }
        )
    }
}