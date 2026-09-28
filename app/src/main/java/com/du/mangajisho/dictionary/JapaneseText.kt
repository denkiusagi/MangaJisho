package com.du.mangajisho.dictionary

/**
 * Port of Yomitan's `ext/js/language/ja/japanese.js` kana/furigana/mora helpers
 * (plus the language guess from `ext/js/language/text-utilities.js`).
 *
 * Used to render headwords with furigana (ruby) and pitch accents exactly the
 * way Yomitan's display-generator does.
 */
object JapaneseText {

    data class FuriganaSegment(val text: String, val reading: String)

    // ---- Character classification (mirrors KANA_RANGES / CJK ranges) ----

    fun isCodePointKana(codePoint: Int): Boolean =
        codePoint in 0x3040..0x309F || codePoint in 0x30A0..0x30FF

    fun isCodePointKanji(codePoint: Int): Boolean =
        codePoint in 0x3400..0x4DBF || // CJK ext A
            codePoint in 0x4E00..0x9FFF || // CJK unified
            codePoint in 0x20000..0x2A6DF || // CJK ext B
            codePoint in 0xF900..0xFAFF || // CJK compatibility ideographs
            codePoint in 0x2F800..0x2FA1F // CJK compatibility supplement

    fun isCodePointJapanese(codePoint: Int): Boolean {
        if (isCodePointKana(codePoint) || isCodePointKanji(codePoint)) return true
        // Halfwidth katakana, kana punctuation, CJK punctuation, fullwidth forms.
        return codePoint in 0xFF66..0xFF9F ||
            codePoint == 0x30FB || codePoint == 0x30FC ||
            codePoint in 0xFF61..0xFF65 ||
            codePoint in 0x3000..0x303F ||
            codePoint in 0xFF00..0xFFEF
    }

    /**
     * Index of the first character that can start a dictionary word, mirroring
     * how Yomitan ignores leading non-Japanese when `removeNonJapaneseCharacters`
     * is on. Used to seed the popup's lookup anchor so OCR strings that begin
     * with punctuation/quotes still match. Falls back to 0.
     */
    fun firstJapaneseIndex(text: String): Int {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isCodePointJapanese(cp)) return i
            i += Character.charCount(cp)
        }
        return 0
    }

    /** Guess `ja` / `en` for a text, mirroring Yomitan's getLanguageFromText. */
    fun detectLanguage(text: String): String? {
        var hasAscii = false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isCodePointJapanese(cp)) return "ja"
            if ((cp in 0x41..0x5A) || (cp in 0x61..0x7A)) hasAscii = true
            i += Character.charCount(cp)
        }
        return if (hasAscii) "en" else null
    }

    fun isStringPartiallyJapanese(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isCodePointJapanese(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    // ---- Katakana -> hiragana (mirrors convertKatakanaToHiragana) ----

    private const val HIRAGANA_CONVERSION_MIN = 0x3041
    private const val HIRAGANA_CONVERSION_MAX = 0x3096
    private const val KATAKANA_CONVERSION_MIN = 0x30A1
    private const val KATAKANA_CONVERSION_MAX = 0x30F6
    private const val KATAKANA_SMALL_KA = 0x30F5
    private const val KATAKANA_SMALL_KE = 0x30F6
    private const val PROLONGED_SOUND_MARK = 0x30FC

    /** Vowel row for each hiragana, used to expand the prolonged sound mark. */
    private val kanaVowel: Map<Char, Char> by lazy {
        val map = HashMap<Char, Char>()
        fun row(vowel: Char, kana: String) {
            for (c in kana) map[c] = vowel
        }
        row('a', "あぁかがさざただなはばぱままゃやらわゎヵ")
        row('i', "いぃきぎしじちぢにひびぴみり")
        row('u', "うぅくぐすずっつづぬふぶぷむゆるうゔ")
        row('e', "えぇけげせぜてでねへべぺめれヶ")
        row('o', "おぉこごそぞとどのほぼぽもょよろを")
        map
    }

    private fun getProlongedHiragana(previous: Char): Char? = when (kanaVowel[previous]) {
        'a' -> 'あ'
        'i' -> 'い'
        'u' -> 'う'
        'e' -> 'え'
        'o' -> 'う'
        else -> null
    }

    fun convertKatakanaToHiragana(text: String, keepProlongedSoundMarks: Boolean = false): String {
        val result = StringBuilder()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charLen = Character.charCount(cp)
            var ch = text.substring(i, i + charLen)
            when (cp) {
                KATAKANA_SMALL_KA, KATAKANA_SMALL_KE -> { /* no change */ }
                PROLONGED_SOUND_MARK -> {
                    if (!keepProlongedSoundMarks && result.isNotEmpty()) {
                        val prolonged = getProlongedHiragana(result.last())
                        if (prolonged != null) ch = prolonged.toString()
                    }
                }
                else -> {
                    if (cp in KATAKANA_CONVERSION_MIN..KATAKANA_CONVERSION_MAX) {
                        val offset = HIRAGANA_CONVERSION_MIN - KATAKANA_CONVERSION_MIN
                        ch = String(Character.toChars(cp + offset))
                    }
                }
            }
            result.append(ch)
            i += charLen
        }
        return result.toString()
    }

    /** Mirrors `convertHiraganaToKatakana` (hiragana range shifted to katakana). */
    fun convertHiraganaToKatakana(text: String): String {
        val result = StringBuilder()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charLen = Character.charCount(cp)
            var ch = text.substring(i, i + charLen)
            if (cp in HIRAGANA_CONVERSION_MIN..HIRAGANA_CONVERSION_MAX) {
                val offset = KATAKANA_CONVERSION_MIN - HIRAGANA_CONVERSION_MIN
                ch = String(Character.toChars(cp + offset))
            }
            result.append(ch)
            i += charLen
        }
        return result.toString()
    }

    // ---- Furigana distribution (mirrors distributeFurigana) ----

    private data class FuriganaGroup(val isKana: Boolean, var text: String, var textNormalized: String?)

    fun distributeFurigana(term: String, reading: String): List<FuriganaSegment> {
        if (reading == term) return listOf(FuriganaSegment(term, ""))
        if (reading.isEmpty()) return listOf(FuriganaSegment(term, ""))

        val groups = mutableListOf<FuriganaGroup>()
        var groupPre: FuriganaGroup? = null
        var isKanaPre: Boolean? = null
        var i = 0
        while (i < term.length) {
            val cp = term.codePointAt(i)
            val charLen = Character.charCount(cp)
            val c = term.substring(i, i + charLen)
            val isKana = isCodePointKana(cp)
            val pre = groupPre
            if (isKana == isKanaPre && pre != null) {
                pre.text += c
            } else {
                val g = FuriganaGroup(isKana, c, null)
                groups.add(g)
                groupPre = g
                isKanaPre = isKana
            }
            i += charLen
        }
        for (group in groups) {
            if (group.isKana) group.textNormalized = convertKatakanaToHiragana(group.text)
        }

        val readingNormalized = convertKatakanaToHiragana(reading)
        return segmentizeFurigana(reading, readingNormalized, groups, 0)
            ?: listOf(FuriganaSegment(term, reading))
    }

    private fun segmentizeFurigana(
        reading: String,
        readingNormalized: String,
        groups: List<FuriganaGroup>,
        groupsStart: Int
    ): List<FuriganaSegment>? {
        val groupCount = groups.size - groupsStart
        if (groupCount <= 0) return if (reading.isEmpty()) emptyList() else null

        val group = groups[groupsStart]
        val text = group.text
        val textLength = text.length
        if (group.isKana) {
            val textNormalized = group.textNormalized
            if (textNormalized != null && readingNormalized.startsWith(textNormalized)) {
                val segments = segmentizeFurigana(
                    reading.substring(textLength),
                    readingNormalized.substring(textLength),
                    groups,
                    groupsStart + 1
                ) ?: return null
                val result = segments.toMutableList()
                if (reading.startsWith(text)) {
                    result.add(0, FuriganaSegment(text, ""))
                } else {
                    result.addAll(0, getFuriganaKanaSegments(text, reading))
                }
                return result
            }
            return null
        } else {
            var result: MutableList<FuriganaSegment>? = null
            var k = reading.length
            while (k >= textLength) {
                val segments = segmentizeFurigana(
                    reading.substring(k),
                    readingNormalized.substring(k),
                    groups,
                    groupsStart + 1
                )
                if (segments != null) {
                    if (result != null) return null // Ambiguous; fall back.
                    val segmentReading = reading.substring(0, k)
                    val combined = mutableListOf(FuriganaSegment(text, segmentReading))
                    combined.addAll(segments)
                    result = combined
                }
                if (groupCount == 1) break
                k--
            }
            return result
        }
    }

    private fun getFuriganaKanaSegments(text: String, reading: String): List<FuriganaSegment> {
        val textLength = text.length
        val segments = mutableListOf<FuriganaSegment>()
        var start = 0
        var state = reading[0] == text[0]
        for (k in 1 until textLength) {
            val newState = reading[k] == text[k]
            if (state == newState) continue
            segments.add(
                FuriganaSegment(
                    text.substring(start, k),
                    if (state) "" else reading.substring(start, k)
                )
            )
            state = newState
            start = k
        }
        segments.add(
            FuriganaSegment(
                text.substring(start, textLength),
                if (state) "" else reading.substring(start, textLength)
            )
        )
        return segments
    }

    /**
     * Codepoint-safe common-prefix length in UTF-16 units (port of Yomitan's
     * `getStemLength` in `japanese.js`).
     */
    fun getStemLength(text1: String, text2: String): Int {
        val minLength = minOf(text1.length, text2.length)
        if (minLength == 0) return 0
        var i = 0
        while (true) {
            val cp1 = text1.codePointAt(i)
            val cp2 = text2.codePointAt(i)
            if (cp1 != cp2) break
            val charLen = Character.charCount(cp1)
            i += charLen
            if (i >= minLength) {
                if (i > minLength) i -= charLen
                break
            }
        }
        return i
    }

    /**
     * Port of Yomitan's `distributeFuriganaInflected(term, reading, source)`:
     * distributes [reading] over the inflected surface [source] (e.g. term
     * 食べる + reading たべる + source 食べた → 食/た + べた/""). Used by the
     * scanning-parser path behind `{sentence-furigana}`.
     */
    fun distributeFuriganaInflected(term: String, reading: String, source: String): List<FuriganaSegment> {
        val termNormalized = convertKatakanaToHiragana(term)
        val readingNormalized = convertKatakanaToHiragana(reading)
        val sourceNormalized = convertKatakanaToHiragana(source)

        var mainText = term
        var stemLength = getStemLength(termNormalized, sourceNormalized)
        var readingVar = reading

        // Check if source is derived from the reading instead of the term.
        val readingStemLength = getStemLength(readingNormalized, sourceNormalized)
        if (readingStemLength > 0 && readingStemLength >= stemLength) {
            mainText = readingVar
            stemLength = readingStemLength
            readingVar = source.substring(0, stemLength.coerceAtMost(source.length)) +
                readingVar.substring(stemLength.coerceAtMost(readingVar.length))
        }

        val segments = mutableListOf<FuriganaSegment>()
        if (stemLength > 0) {
            mainText = source.substring(0, stemLength.coerceAtMost(source.length)) +
                mainText.substring(stemLength.coerceAtMost(mainText.length))
            val distributed = distributeFurigana(mainText, readingVar)
            var consumed = 0
            for (segment in distributed) {
                val start = consumed
                consumed += segment.text.length
                if (consumed < stemLength) {
                    segments.add(segment)
                } else if (consumed == stemLength) {
                    segments.add(segment)
                    break
                } else {
                    if (start < stemLength) {
                        segments.add(FuriganaSegment(mainText.substring(start, stemLength), ""))
                    }
                    break
                }
            }
        }

        if (stemLength < source.length) {
            val remainder = source.substring(stemLength)
            val last = segments.lastOrNull()
            if (last != null && last.reading.isEmpty()) {
                segments[segments.size - 1] = last.copy(text = last.text + remainder)
            } else {
                segments.add(FuriganaSegment(remainder, ""))
            }
        }

        return segments
    }

    // ---- Morae + pitch (mirrors getKanaMorae / isMoraPitchHigh) ----

    private val smallKana = "ぁぃぅぇぉゃゅょゎァィゥェォャュョヮ".toSet()

    fun getKanaMorae(text: String): List<String> {
        val morae = mutableListOf<String>()
        for (c in text) {
            if (c in smallKana && morae.isNotEmpty()) {
                morae[morae.size - 1] += c
            } else {
                morae.add(c.toString())
            }
        }
        return morae
    }

    /** Yomitan's isMoraPitchHigh for numeric positions: 0 = heiban, 1 = atamadaka. */
    fun isMoraPitchHigh(moraIndex: Int, position: Int): Boolean = when (position) {
        0 -> moraIndex > 0
        1 -> moraIndex < 1
        else -> moraIndex > 0 && moraIndex < position
    }

    /** Number of morae in a text (mirrors `getKanaMoraCount`). */
    fun getKanaMoraCount(text: String): Int = getKanaMorae(text).size

    /**
     * Pitch category name for a reading + downstep position (mirrors
     * `getPitchCategory` in `japanese.js`): heiban/atamadaka/nakadaka/odaka,
     * or kifuku for verbs/adjectives (null when indeterminable).
     */
    fun getPitchCategory(text: String, position: Int, isVerbOrAdjective: Boolean): String? {
        if (position == 0) return "heiban"
        if (isVerbOrAdjective) return if (position > 0) "kifuku" else null
        if (position == 1) return "atamadaka"
        if (position > 1) {
            return if (position >= getKanaMoraCount(text)) "odaka" else "nakadaka"
        }
        return null
    }

    /**
     * Whether word classes describe a verb/adjective that is not a
     * suru-verb-used-as-noun (mirrors `isNonNounVerbOrAdjective`).
     */
    fun isNonNounVerbOrAdjective(wordClasses: List<String>): Boolean {
        var isVerbOrAdjective = false
        var isSuruVerb = false
        var isNoun = false
        for (wordClass in wordClasses) {
            when (wordClass) {
                "v1", "v5", "vk", "vz", "adj-i" -> isVerbOrAdjective = true
                "vs" -> {
                    isVerbOrAdjective = true
                    isSuruVerb = true
                }
                "n" -> isNoun = true
            }
        }
        return isVerbOrAdjective && !(isSuruVerb && isNoun)
    }
}
