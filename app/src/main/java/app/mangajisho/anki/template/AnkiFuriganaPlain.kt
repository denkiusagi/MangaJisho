package app.mangajisho.anki.template

import app.mangajisho.dictionary.JapaneseText

/**
 * The Yomitan `furigana-plain` markup format (`kanji[reading]`) — one joiner
 * shared by both emitters, plus the field-level cleanup that keeps it intact.
 *
 * Anki's `{{furigana:Field}}` filter takes everything contiguously before
 * `[` as the ruby base; it does not infer where the kanji starts. Plain text
 * glued directly onto an annotated segment therefore renders the wrong base:
 * `まぁ俺[おれ]` puts the reading over `まぁ俺`, not `俺`. Yomitan's
 * `createFuriganaPlain` (`ext/js/data/anki-note-builder.js`) inserts a space
 * boundary before every annotated segment, and Anki's filter absorbs that
 * space instead of the preceding text. Both Mangajisho emitters —
 * `{sentence-furigana-plain}` (Sentence) and `{furigana-plain}` (WordReading)
 * — route through [formatFuriganaPlain] so the two fields cannot drift apart.
 *
 * Bases are emitted exactly as the distributor produced them: Yomitan's
 * `distributeFurigana` already limits a bracket base to the annotated kanji
 * run (e.g. お茶/おちゃ becomes `お` + `茶[ちゃ]`, never `お茶[おちゃ]`), and
 * its whole-term fallback (e.g. `何か[なにか]`) or an all-kana base (e.g.
 * `コーヒー[こーひー]`) is legitimate output where the reading deliberately
 * covers the full base.
 */
fun formatFuriganaPlain(segments: List<JapaneseText.FuriganaSegment>): String = buildString {
    segments.forEach { seg ->
        if (seg.reading.isNotEmpty()) {
            if (isNotEmpty() && !last().isWhitespace()) append(' ')
            append(seg.text).append('[').append(seg.reading).append(']')
        } else {
            append(seg.text)
        }
    }
}

/**
 * Final cleanup for a rendered Anki field value: removes whitespace
 * accidentally inserted between Japanese characters (OCR artefacts) while
 * preserving the boundary spaces of `kanji[reading]` furigana markup.
 *
 * A blanket [removeJapaneseIntercharacterWhitespace] pass eats exactly those
 * boundaries — both sides of `は 今回` are Japanese — which glued
 * `は今回[こんかい]` into a single ruby base on every exported note. Annotated
 * segments are therefore carved out first, the stray-space cleanup runs only
 * on the plain text between them, and exactly one boundary space is
 * re-inserted before each annotated base. Non-furigana brackets such as
 * `[sound:...]` or `[1]` are left alone (readings are kana only).
 */
internal fun cleanAnkiFieldValue(text: String): String {
    val out = StringBuilder(text.length)
    val plain = StringBuilder()
    var i = 0
    while (i < text.length) {
        if (text[i] == '[') {
            val close = text.indexOf(']', i + 1)
            if (close > i + 1 && isKanaReading(text.substring(i + 1, close))) {
                val baseStart = annotatedBaseStart(text, i)
                if (baseStart < i) {
                    // The base characters sit at the tail of the pending
                    // plain chunk; drop them so only the text before the
                    // base is whitespace-cleaned.
                    plain.setLength(plain.length - (i - baseStart))
                    flushPlainChunk(out, plain)
                    if (out.isNotEmpty() && !out.last().isWhitespace()) out.append(' ')
                    out.append(text, baseStart, close + 1)
                    i = close + 1
                    continue
                }
            }
        }
        plain.append(text[i])
        i++
    }
    flushPlainChunk(out, plain)
    return out.toString()
}

private fun flushPlainChunk(out: StringBuilder, plain: StringBuilder) {
    if (plain.isNotEmpty()) {
        out.append(removeJapaneseIntercharacterWhitespace(plain.toString()).trim())
        plain.setLength(0)
    }
}

/** Start of the contiguous non-whitespace, non-bracket run ending at [bracket]. */
private fun annotatedBaseStart(text: String, bracket: Int): Int {
    var start = bracket
    while (start > 0) {
        val c = text[start - 1]
        if (c.isWhitespace() || c == '[' || c == ']') break
        start--
    }
    // Never split a surrogate pair.
    if (start > 0 && Character.isLowSurrogate(text[start]) &&
        Character.isHighSurrogate(text[start - 1])
    ) {
        start--
    }
    return start
}

/** Anki furigana readings are kana only (hiragana, katakana, prolonged mark). */
private fun isKanaReading(reading: String): Boolean {
    if (reading.isEmpty()) return false
    var i = 0
    while (i < reading.length) {
        val cp = reading.codePointAt(i)
        if (!JapaneseText.isCodePointKana(cp) && cp !in 0xFF66..0xFF9D) return false
        i += Character.charCount(cp)
    }
    return true
}
