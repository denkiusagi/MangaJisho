package com.du.mangajisho.ocr

import kotlin.math.max
import kotlin.math.min

/** A rectangle in image coordinates (plain, so the cleanup is JVM-testable). */
data class OcrBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** One recognized text line: the box it came from and its recognized text. */
data class OcrLine(val box: OcrBox, val text: String)

/**
 * Dictionary hooks the [FuriganaCleanup] needs: segmenting a run of kanji into
 * words, and looking up a word's readings. Backed by the app's dictionaries at
 * runtime and by a fake in unit tests. Both are suspend because the real
 * implementation queries hoshidicts.
 */
interface FuriganaDictionary {
    /** Longest-match segmentation of a run of kanji into words, left to right. */
    suspend fun segmentKanjiRun(run: String): List<String>

    /** All known readings (kana) of [word]; empty when unknown. */
    suspend fun readingsOf(word: String): List<String>
}

/**
 * Post-OCR furigana cleanup: the raw OCR lines contain the main text and the
 * small furigana (ruby) lines next to it. This re-associates the ruby with the
 * kanji it annotates and emits `(reading)word` in place of the ruby line, giving
 * e.g. `(ぜんこう)全校(ちょうれい)朝礼を`.
 *
 * The reading is taken from the OCR'd ruby (the true reading, which often
 * differs from the dictionary's preferred one, e.g. 人前 → ひとまえ not
 * にんまえ). The dictionary is used only to split one merged ruby string across
 * several kanji words (e.g. `ぜんこうちょうれい` → 全校 + 朝礼) and to know the
 * word boundaries inside a run of kanji.
 *
 * Ruby lines are matched to a main line by the geometry rules in
 * [isFuriganaPair] (kana-only, thinner, adjacent, right/above), then to word
 * spans by interpolating the ruby box's position along the line's reading axis.
 */
object FuriganaCleanup {

    private val DIALOGUE_PUNCTUATION = setOf(
        '「', '」', '『', '』', '！', '？', '!', '?', '…', '。', '、', '—', '―', 'ー'
    )

    private class Span(val start: Int, val end: Int, val text: String)

    suspend fun clean(
        lines: List<OcrLine>,
        pagePortrait: Boolean,
        vertical: Boolean,
        dictionary: FuriganaDictionary?
    ): String {
        if (lines.isEmpty()) return ""
        val texts = lines.map { it.text }
        val n = lines.size
        val isRuby = BooleanArray(n)
        for (i in 0 until n) {
            if (isRuby[i]) continue
            for (j in 0 until n) {
                if (i == j) continue
                if (isFuriganaPair(lines[i].box, lines[j].box, texts[i], texts[j], vertical)) {
                    isRuby[i] = true
                    break
                }
            }
        }

        // Associate each ruby line with the closest main line it annotates.
        val assoc = HashMap<Int, MutableList<Int>>()
        for (i in 0 until n) {
            if (!isRuby[i]) continue
            var best = -1
            var bestDistance = Float.MAX_VALUE
            for (j in 0 until n) {
                if (j == i || isRuby[j]) continue
                if (!isFuriganaPair(lines[i].box, lines[j].box, texts[i], texts[j], vertical)) continue
                val d = if (vertical) {
                    max(0f, lines[i].box.left - lines[j].box.right.toFloat())
                } else {
                    max(0f, lines[j].box.top - lines[i].box.bottom.toFloat())
                }
                if (d < bestDistance) {
                    bestDistance = d
                    best = j
                }
            }
            if (best >= 0) assoc.getOrPut(best) { mutableListOf() }.add(i)
        }

        val out = ArrayList<String>(n)
        for (j in 0 until n) {
            if (isRuby[j]) continue
            val mainText = texts[j]
            val ruby = assoc[j]
            if (!hasKanji(mainText) || ruby.isNullOrEmpty()) {
                out.add(mainText)
                continue
            }
            val box = lines[j].box
            val spans = wordSpans(mainText, dictionary)
            val wordReadings = HashMap<Int, String>()
            for (f in ruby.sortedBy { if (vertical) lines[it].box.top else lines[it].box.left }) {
                val reading = toHiragana(texts[f])
                val idxs = coveredKanji(mainText, box, lines[f].box, vertical)
                if (idxs.isEmpty()) continue
                val lo = idxs.min()
                val hi = idxs.max()
                val covered = spans.indices.filter { !(spans[it].end <= lo || spans[it].start > hi) }
                if (covered.isEmpty()) continue
                when {
                    covered.size == 1 ->
                        wordReadings[covered[0]] = wordReadings.getOrDefault(covered[0], "") + reading

                    covered.any { spans[it].text.length >= 2 } -> {
                        val parts = splitReading(covered.map { spans[it].text }, reading, dictionary)
                        covered.forEachIndexed { k, wi ->
                            wordReadings[wi] = wordReadings.getOrDefault(wi, "") + parts[k]
                        }
                    }

                    else ->
                        wordReadings[covered[0]] = wordReadings.getOrDefault(covered[0], "") + reading
                }
            }
            out.add(annotate(mainText, spans, wordReadings))
        }
        return out.joinToString(" ")
    }

    private fun annotate(mainText: String, spans: List<Span>, wordReadings: Map<Int, String>): String {
        val byStart = spans.withIndex()
            .filter { wordReadings.containsKey(it.index) }
            .associateBy({ it.value.start }, { it })
        val sb = StringBuilder(mainText.length + wordReadings.size * 4)
        var i = 0
        while (i < mainText.length) {
            val indexed = byStart[i]
            if (indexed != null) {
                val span = indexed.value
                sb.append('(').append(wordReadings[indexed.index]).append(')').append(span.text)
                i = span.end
            } else {
                sb.append(mainText[i])
                i++
            }
        }
        return sb.toString()
    }

    /** Splits [reading] across [words] using dictionary readings as a guide. */
    private suspend fun splitReading(
        words: List<String>,
        reading: String,
        dictionary: FuriganaDictionary?
    ): List<String> {
        val n = words.size
        if (n == 1) return listOf(reading)
        val parts = ArrayList<String>(n)
        var pos = 0
        for (i in 0 until n) {
            val remaining = reading.substring(pos)
            if (i == n - 1) {
                parts.add(remaining)
                break
            }
            val match = matchReading(words[i], remaining, dictionary)
            if (match != null) {
                parts.add(remaining.substring(0, match))
                pos += match
            } else {
                val remainingWords = words.subList(i, n)
                val total = remainingWords.sumOf { it.length }
                var take = (remaining.length * words[i].length + total / 2) / total
                take = take.coerceIn(1, max(1, remaining.length - (n - 1 - i)))
                parts.add(remaining.substring(0, take))
                pos += take
            }
        }
        return parts
    }

    /** Longest dictionary reading of [word] that is a prefix of [remaining], or null. */
    private suspend fun matchReading(
        word: String,
        remaining: String,
        dictionary: FuriganaDictionary?
    ): Int? {
        if (dictionary == null) return null
        val normalized = toHiragana(remaining)
        var best = 0
        for (reading in dictionary.readingsOf(word)) {
            val hira = toHiragana(reading)
            if (hira.isNotEmpty() && normalized.startsWith(hira) && hira.length > best) {
                best = hira.length
            }
        }
        return if (best > 0) best else null
    }

    /** Words annotatable in [text]: each maximal kanji run segmented into words. */
    private suspend fun wordSpans(text: String, dictionary: FuriganaDictionary?): List<Span> {
        val spans = ArrayList<Span>()
        var i = 0
        while (i < text.length) {
            if (!isKanji(text[i])) {
                i++
                continue
            }
            var j = i
            while (j < text.length && isKanji(text[j])) j++
            val run = text.substring(i, j)
            val words = dictionary?.segmentKanjiRun(run)
                ?.filter { it.isNotEmpty() }
                ?.takeIf { it.isNotEmpty() }
                ?: listOf(run)
            var off = i
            for (w in words) {
                spans.add(Span(off, off + w.length, w))
                off += w.length
            }
            i = j
        }
        return spans
    }

    /**
     * Kanji character indices of [mainText] whose interpolated centre along the
     * reading axis falls inside [rubyBox].
     */
    private fun coveredKanji(mainText: String, mainBox: OcrBox, rubyBox: OcrBox, vertical: Boolean): List<Int> {
        val n = mainText.length
        if (n == 0) return emptyList()
        val a0 = if (vertical) mainBox.top.toFloat() else mainBox.left.toFloat()
        val a1 = if (vertical) mainBox.bottom.toFloat() else mainBox.right.toFloat()
        val length = a1 - a0
        if (length <= 0f) return emptyList()
        val f0 = if (vertical) rubyBox.top.toFloat() else rubyBox.left.toFloat()
        val f1 = if (vertical) rubyBox.bottom.toFloat() else rubyBox.right.toFloat()
        val idxs = ArrayList<Int>()
        for (i in 0 until n) {
            if (!isKanji(mainText[i])) continue
            val c = a0 + (i + 0.5f) * length / n
            if (c >= f0 && c <= f1) idxs.add(i)
        }
        if (idxs.isEmpty()) {
            val kanji = (0 until n).filter { isKanji(mainText[it]) }
            if (kanji.isNotEmpty()) {
                val mid = (f0 + f1) / 2f
                val best = kanji.minByOrNull { kotlin.math.abs(a0 + (it + 0.5f) * length / n - mid) }!!
                if (kotlin.math.abs(a0 + (best + 0.5f) * length / n - mid) < length / n) idxs.add(best)
            }
        }
        return idxs
    }

    /**
     * Port of the PP-OCRv6 manga demo's `is_furigana_pair`: a kana-only line that
     * is thinner than, adjacent to (right for vertical / above for horizontal)
     * and overlapping a kanji-containing main line.
     */
    fun isFuriganaPair(sub: OcrBox, main: OcrBox, subText: String, mainText: String, vertical: Boolean): Boolean {
        val tSub = subText.trim()
        val tMain = mainText.trim()
        if (tSub.isEmpty() || tMain.isEmpty()) return false
        if (tSub == tMain) return false
        if (hasKanji(tSub)) return false
        if (tSub.any { it in DIALOGUE_PUNCTUATION }) return false
        if (tSub.length > 24) return false
        if (!hasKanji(tMain)) return false
        val subW = (sub.right - sub.left).toFloat()
        val subH = (sub.bottom - sub.top).toFloat()
        val mainW = (main.right - main.left).toFloat()
        val mainH = (main.bottom - main.top).toFloat()
        if (min(subW, subH) > min(mainW, mainH) * 0.70f) return false
        if (max(subW, subH) > max(mainW, mainH) * 1.05f) return false
        if (tSub.length >= 3) {
            if (max(subW, subH) / tSub.length >= max(mainW, mainH) / tMain.length * 0.85f) return false
        }
        val prox = min(16f, max(8f, min(mainW, mainH) * 0.35f))
        return if (vertical) {
            if ((sub.left + sub.right) / 2f <= (main.left + main.right) / 2f) return false
            val overlap = max(0f, (min(sub.bottom, main.bottom) - max(sub.top, main.top)).toFloat())
            if (overlap / max(0.001f, min(subH, mainH)) < 0.05f) return false
            max(0f, sub.left - main.right.toFloat()) <= prox
        } else {
            if ((sub.top + sub.bottom) / 2f >= (main.top + main.bottom) / 2f) return false
            val overlap = max(0f, (min(sub.right, main.right) - max(sub.left, main.left)).toFloat())
            if (overlap / max(0.001f, min(subW, mainW)) < 0.05f) return false
            max(0f, main.top - sub.bottom.toFloat()) <= prox
        }
    }

    /** Removes `(kana)` furigana annotations, leaving the plain main text. */
    fun stripAnnotations(text: String): String {
        if (!text.contains('(')) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (text[i] == '(') {
                val close = text.indexOf(')', i + 1)
                if (close > i) {
                    val inner = text.substring(i + 1, close)
                    if (inner.isNotEmpty() && inner.all { isKana(it) }) {
                        i = close + 1
                        continue
                    }
                }
            }
            sb.append(text[i])
            i++
        }
        return sb.toString()
    }

    /**
     * Index of the first character worth starting a dictionary lookup at: same
     * as skipping a leading `(kana)` annotation group, so the lookup starts on
     * the annotated word rather than inside its reading.
     */
    fun firstWordIndex(text: String, firstJapaneseIndex: (String) -> Int): Int {
        var i = 0
        while (i < text.length && text[i] == '(') {
            val close = text.indexOf(')', i + 1)
            if (close <= i) break
            val inner = text.substring(i + 1, close)
            if (inner.isEmpty() || !inner.all { isKana(it) }) break
            i = close + 1
        }
        return i + firstJapaneseIndex(text.substring(i))
    }

    fun hasKanji(text: String): Boolean = text.any { isKanji(it) }

    private fun isKanji(ch: Char): Boolean {
        val c = ch.code
        return (c in 0x4E00..0x9FFF) || (c in 0x3400..0x4DBF) || (c in 0xF900..0xFAFF)
    }

    private fun isKana(ch: Char): Boolean {
        val c = ch.code
        return (c in 0x3040..0x309F) || (c in 0x30A0..0x30FF) || (c in 0x31F0..0x31FF)
    }

    private fun toHiragana(text: String): String {
        if (text.none { it.code in 0x30A1..0x30F6 }) return text
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val c = ch.code
            sb.append(if (c in 0x30A1..0x30F6) (c - 0x60).toChar() else ch)
        }
        return sb.toString()
    }
}
